package com.elogistic.backend.pricing.internal;
import com.elogistic.backend.pricing.api.PilotQuotes;
import com.elogistic.backend.pricing.api.PublicPilotEstimates;
import com.elogistic.backend.pricing.internal.application.PilotEstimateApplication;
import com.elogistic.backend.pricing.api.BusinessQuotes;
import com.elogistic.backend.pricing.api.PickupPolicy;
import com.elogistic.backend.platform.api.TestOperationsCalendar;
import com.elogistic.backend.pricing.api.RoadService;
import com.elogistic.backend.pricing.internal.domain.PickupPricing;
import com.elogistic.backend.pricing.internal.domain.QuoteSnapshotPolicy.PickupFee;
import com.elogistic.backend.pricing.internal.domain.QuoteSnapshotPolicy.PickupRate;
import java.time.Instant;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcBusinessQuotes;
import com.elogistic.backend.pricing.internal.application.PilotQuoteApplication;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcPilotQuoteStore;
import java.time.Clock;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.StreamReadFeature;
@Configuration @Profile("customer")
public class PilotPricingConfiguration {
    @Bean @DependsOnDatabaseInitialization JdbcPilotQuoteStore pilotQuoteStore(DataSource source,Environment env){Map<String,byte[]> keys=new HashMap<>();try{var root=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build().readTree(env.getRequiredProperty("merchant.customer-profile.receipt-keys"));if(!root.isObject()||root.isEmpty()||root.size()>16)throw new IllegalArgumentException();for(var e:root.properties()){if(!e.getValue().isString())throw new IllegalArgumentException();String encoded=e.getValue().asString();byte[] key=Base64.getDecoder().decode(encoded);if(!Base64.getEncoder().encodeToString(key).equals(encoded))throw new IllegalArgumentException();keys.put(e.getKey(),key);}return new JdbcPilotQuoteStore(source,keys,env.getRequiredProperty("merchant.customer-profile.current-receipt-key"),
            enabled(env) && "TEST".equals(env.getProperty("shipping.pilot.environment"))
            && env.getProperty("shipping.pilot.service-booking-enabled",Boolean.class,false));}catch(Exception invalid){throw new IllegalStateException("PILOT_PRICING_CONFIGURATION_INVALID");}finally{keys.values().forEach(k->Arrays.fill(k,(byte)0));}}
    private static boolean enabled(Environment env){return Set.of("LOCAL","TEST").contains(env.getProperty("shipping.pilot.environment","DISABLED"))&&"SANDBOX".equals(env.getProperty("customer.rollout"))&&!env.acceptsProfiles(Profiles.of("production","prod"));}
    @Bean
    @ConditionalOnProperty(name="shipping.pilot.pickup-enabled", havingValue="true")
    PickupPolicy pickupPolicy(Environment env) {
        var mode = env.getProperty("shipping.pilot.environment");
        if (!enabled(env) || !env.acceptsProfiles(Profiles.of("customer & identity"))
                || !env.getProperty("shipping.pilot.pickup-enabled",Boolean.class,false)
                || !mode.equals(env.getProperty("identity.admin-dashboard.environment"))
                || !env.getProperty("shipping.pilot.current-delivery-facts-enabled",Boolean.class,false)
                || !env.getProperty("shipping.pilot.delivery-restrictions-enabled",Boolean.class,false)
                || !"M3-OPS09A-LOCAL-20261204".equals(env.getProperty("shipping.pilot.delivery-restrictions-policy-reference"))
                || !"1".equals(env.getProperty("shipping.pilot.delivery-restrictions-policy-version")))
            throw new IllegalStateException("PICKUP_POLICY_UNAVAILABLE");
        var policy = new PickupPolicy(mode, env.getRequiredProperty("shipping.pilot.pickup-policy-version"),
                "ROAD_STANDARD", env.getRequiredProperty("shipping.pilot.pickup-tariff-version"),
                env.getRequiredProperty("shipping.pilot.pickup-surcharge-vnd",Long.class),
                Instant.parse(env.getRequiredProperty("shipping.pilot.pickup-effective-from")),
                Instant.parse(env.getRequiredProperty("shipping.pilot.pickup-effective-to")),
                env.getProperty("shipping.pilot.service-booking-enabled",Boolean.class,false)
                && env.getProperty("shipping.pilot.road-options-enabled",Boolean.class,false));
        // The V88 LOCAL/TEST contract authorizes only this amount. Never default a missing rate.
        if (policy.surchargeVnd()!=0) throw new IllegalStateException("PICKUP_RATE_UNAPPROVED");
        return policy;
    }

    private static PickupPricing pricing(PickupPolicy policy, Environment env) {
        if (policy == null) return PickupPricing.disabled();
        var rate = new PickupRate(policy.service(),policy.tariffVersion(),
                new PickupFee(policy.version(),policy.surchargeVnd()),policy.startsAt(),policy.endsAt());
        var rates = new ArrayList<>(List.of(rate));
        if (policy.roadOptions()) for (var service : List.of(RoadService.ROAD_ECO, RoadService.ROAD_EXPRESS))
            rates.add(new PickupRate(service.name(),service.pilotVersion(),
                    new PickupFee(policy.version(),policy.surchargeVnd()),policy.startsAt(),policy.endsAt()));
        return new PickupPricing(policy.environment(), rates, policy.roadOptions(), TestOperationsCalendar.enabled(env));
    }

    @Bean PilotQuotes pilotQuotes(JdbcPilotQuoteStore store,Environment env,
                                   @Qualifier("identityHttpClock") Clock clock, ObjectProvider<PickupPolicy> policy,
                                   ObjectProvider<PilotQuotes.CodPolicy> cod) {
        return new PilotQuoteApplication(store,clock,enabled(env),pricing(policy.getIfAvailable(),env),cod.getIfAvailable());
    }
    @Bean BusinessQuotes businessQuotes(DataSource source,JdbcPilotQuoteStore store,Environment env,
                                       @Qualifier("identityHttpClock") Clock clock, ObjectProvider<PickupPolicy> policy,
                                       ObjectProvider<BusinessQuotes.CodPolicy> cod) {
        return new JdbcBusinessQuotes(source,store,clock,enabled(env),pricing(policy.getIfAvailable(),env),cod.getIfAvailable());
    }
    @Bean PublicPilotEstimates publicPilotEstimates(JdbcPilotQuoteStore store, Environment env,
                                                   @Qualifier("identityHttpClock") Clock clock) {
        // Estimate-only price cards. Neither authenticated quote writer receives these rates.
        boolean pilot = enabled(env);
        var comparisons = pilot && env.getProperty("shipping.pilot.comparison-enabled", Boolean.class, false)
            ? List.of(new PilotEstimateApplication.Rate("ROAD_ECO", "ARGO-ROAD-ECO-1", 20000, 2500, 30000, 4000),
                      new PilotEstimateApplication.Rate("ROAD_EXPRESS", "ARGO-ROAD-EXPRESS-1", 33000, 4000, 50000, 6500))
            : List.<PilotEstimateApplication.Rate>of();
        boolean published=pilot && "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && env.getProperty("shipping.pilot.service-booking-enabled",Boolean.class,false);
        return new PilotEstimateApplication(store,clock,pilot,comparisons,published);
    }
}
