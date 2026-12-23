package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcDeliveryRestrictionReads;
import com.elogistic.backend.pricing.api.BusinessQuotes;
import java.util.function.Function;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import java.util.Optional;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Environment activation is separate from the shared owning reader/writer. */
@Configuration @Profile("customer")
public class DeliveryRestrictionConfiguration {
    private static boolean permitted(Environment env){
        return Set.of("LOCAL","TEST").contains(env.getProperty("shipping.pilot.environment","DISABLED"))
            &&"SANDBOX".equals(env.getProperty("customer.rollout"))&&!env.acceptsProfiles(Profiles.of("production","prod"));
    }
    private static Optional<DeliveryRestrictionReads.Policy> current(Environment env){
        if(!permitted(env)||!env.getProperty("shipping.pilot.delivery-restrictions-enabled",Boolean.class,false))return Optional.empty();
        String reference=env.getProperty("shipping.pilot.delivery-restrictions-policy-reference","");
        String version=env.getProperty("shipping.pilot.delivery-restrictions-policy-version","");
        // Only this Owner-approved deployment policy is active in this release.
        // Future environment/policy approval changes this activation catalog,
        // not the shared source or existing Shipment lifecycle engine.
        if(!"M3-OPS09A-LOCAL-20261204".equals(reference)||!"1".equals(version))return Optional.empty();
        return Optional.of(new DeliveryRestrictionReads.Policy(reference,version));
    }
    // Non-Spring compatibility constructors have no COD policy provider.
    JdbcDeliveryRestrictionReads deliveryRestrictionReads(DataSource source, Environment env) {
        return reader(source, env, ignored -> Optional.empty());
    }

    @Bean("deliveryRestrictionReads")
    JdbcDeliveryRestrictionReads configuredRestrictionReads(DataSource source, Environment env,
            @Qualifier("codRestrictionPolicy") ObjectProvider<Function<BusinessQuotes.CodSelection,
                    Optional<DeliveryRestrictionReads.Policy>>> codPolicy) {
        return reader(source, env, codPolicy.getIfAvailable(() -> ignored -> Optional.empty()));
    }

    private JdbcDeliveryRestrictionReads reader(DataSource source, Environment env,
            Function<BusinessQuotes.CodSelection, Optional<DeliveryRestrictionReads.Policy>> resolver) {
        boolean enabled=permitted(env)&&env.getProperty("shipping.pilot.delivery-restrictions-enabled",Boolean.class,false);
        return new JdbcDeliveryRestrictionReads(source,enabled,()->current(env),env.getProperty("shipping.pilot.delivery-restrictions-query-timeout-seconds",Integer.class,5), resolver);
    }
}
