package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.internal.infrastructure.*;
import com.elogistic.backend.pricing.api.HistoricalTariffServices;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import tools.jackson.databind.json.JsonMapper;

/** Explicit owner-provided TEST source declaration. Does not capture coverage at startup. */
@Configuration(proxyBeanMethods=false)
@Profile("customer & identity & postgres & test & !prod & !production & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.return-handover-enabled",havingValue="true")
public class ReturnSourceConfiguration {
    private static final String PREFIX="shipping.pilot.return-source-";
    private static final Set<String> FIELDS=Set.of("database","firstTransaction","organization","facility","booking");

    @Bean JdbcBusinessReturnEligibility returnEligibility(DataSource source,ReturnHandoverReads.RequesterAccess requesters,
            Environment env) {
        var path=Path.of(env.getRequiredProperty(PREFIX+"checkpoint"));
        var digest=env.getRequiredProperty(PREFIX+"sha256");
        if(personal(env)) {
            var review=personalReview(path,digest);
            return new JdbcBusinessReturnEligibility(source,requesters,review,
                    ()->current(env) && personal(env) && review.equals(personalReview(path,digest)));
        }
        var original=checkpoint(path,digest);
        return JdbcBusinessReturnEligibility.restore(source,requesters,original,
                ()->current(env) && !personal(env) && original.equals(checkpoint(path,digest)));
    }
    @Bean ReturnApprovals returnApprovals(DataSource source,Environment env) {
        return new JdbcReturnApprovals(source,"TEST",()->current(env));
    }
    @Bean RequestedReturns requestedReturns(DataSource source,Environment env) {
        return new JdbcRequestedReturns(source,"TEST",()->current(env));
    }
    @Bean ReturnRoutingReads.Services returnRoutingServices(DataSource source,HistoricalTariffServices tariffs,Environment env) {
        return new JdbcBusinessReturnService(source,"TEST",()->current(env),tariffs);
    }
    static boolean current(Environment env) {
        var profiles=Set.of(env.getActiveProfiles());
        return profiles.containsAll(Set.of("customer","identity","postgres","test"))
                && profiles.stream().noneMatch(p->Set.of("prod","production","demo","migration").contains(p.toLowerCase(Locale.ROOT)))
                && "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "TEST".equals(env.getProperty("identity.operations.environment"))
                && env.getProperty("identity.operations.enabled",Boolean.class,false)
                && "SANDBOX".equals(env.getProperty("customer.rollout"))
                && env.getProperty("shipping.pilot.return-handover-enabled",Boolean.class,false)
                && (env.getProperty(PREFIX+"exclusive-v38",Boolean.class,false) ^ personal(env));
    }
    private static boolean personal(Environment env) {
        return env.getProperty(PREFIX+"personal-review",Boolean.class,false);
    }
    static JdbcBusinessReturnEligibility.PersonalReview personalReview(Path path,String digest) {
        try {
            var json=read(path,digest);
            if(!json.propertyNames().equals(Set.of("database","firstTransaction","owner","shipment","booking",
                    "parcels","reviewer","evidenceSha256","disputes")) || !"CLEAR".equals(json.path("disputes").asString())
                    || !json.path("parcels").isArray() || json.path("parcels").size()!=2)throw invalid();
            for(String key:List.of("database","owner","shipment","booking","reviewer","evidenceSha256"))
                if(!json.path(key).isString())throw invalid();
            return new JdbcBusinessReturnEligibility.PersonalReview(json.path("database").asString(),
                    json.path("firstTransaction").asLong(),UUID.fromString(json.path("owner").asString()),
                    UUID.fromString(json.path("shipment").asString()),UUID.fromString(json.path("booking").asString()),
                    Set.of(UUID.fromString(json.path("parcels").get(0).asString()),
                           UUID.fromString(json.path("parcels").get(1).asString())),
                    UUID.fromString(json.path("reviewer").asString()),json.path("evidenceSha256").asString());
        } catch(Exception failure){throw invalid();}
    }
    private static tools.jackson.databind.JsonNode read(Path path,String digest) {
        try {
            if(digest==null || !digest.matches("[a-f0-9]{64}") || !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)
                    || Files.size(path)>4096)throw invalid();
            byte[] input=Files.readAllBytes(path);
            if(input.length>4096 || !HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input)).equals(digest))throw invalid();
            var json=JsonMapper.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build().readTree(input);
            if(!json.isObject() || !json.path("firstTransaction").isIntegralNumber()
                    || !json.path("firstTransaction").canConvertToLong())throw invalid();
            return json;
        } catch(Exception failure){throw invalid();}
    }
    static JdbcBusinessReturnEligibility.Checkpoint checkpoint(Path path,String digest) {
        try {
            var json=read(path,digest);
            if(!json.propertyNames().equals(FIELDS))throw invalid();
            for(String key:List.of("database","organization","facility","booking"))if(!json.path(key).isString())throw invalid();
            return new JdbcBusinessReturnEligibility.Checkpoint(json.path("database").asString(),json.path("firstTransaction").asLong(),
                    UUID.fromString(json.path("organization").asString()),UUID.fromString(json.path("facility").asString()),
                    UUID.fromString(json.path("booking").asString()));
        } catch(Exception failure) {throw invalid();}
    }
    private static IllegalStateException invalid(){return new IllegalStateException("RETURN_SOURCE_CONFIGURATION_INVALID");}
}
