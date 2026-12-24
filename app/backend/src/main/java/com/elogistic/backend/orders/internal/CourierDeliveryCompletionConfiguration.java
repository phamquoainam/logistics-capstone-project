package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.internal.infrastructure.*;
import java.time.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

/** Existing approved LOCAL/TEST policy; independent default-off read/write activation.
 * Bean registration performs no schema, file, scanner or authority operation. */
@Configuration @Profile("customer & identity")
public class CourierDeliveryCompletionConfiguration {
    private static final String WRITER="shipping.pilot.courier-delivery-completions-enabled";
    private static final String SOURCE="shipping.pilot.delivery-completed-source-enabled";
    static boolean active(Environment env,String captured,boolean writer){
        return activated(env,captured,writer?WRITER:SOURCE,writer);
    }
    private static boolean activated(Environment env,String captured,String flag,boolean writer){
        if(!env.getProperty(flag,Boolean.class,false))return false;
        var profiles=Set.of(env.getActiveProfiles());
        if(!profiles.containsAll(Set.of("customer","identity","postgres"))
            ||profiles.stream().anyMatch(p->Set.of("production","prod","demo","migration").contains(p.toLowerCase(Locale.ROOT)))
            ||!Set.of("LOCAL","TEST").contains(captured)||!captured.equals(env.getProperty("shipping.pilot.environment","DISABLED"))
            ||!"SANDBOX".equals(env.getProperty("customer.rollout"))
            ||!"M4-COURIER-POD-LOCAL-20261206".equals(env.getProperty("shipping.pilot.courier-pod-evidence-policy-reference"))
            ||!"1".equals(env.getProperty("shipping.pilot.courier-pod-evidence-policy-version")))throw new IllegalStateException("COURIER_COMPLETION_POLICY_UNAVAILABLE");
        // Historical retained events remain readable when new physical writes stop.
        if(writer&&(!env.getProperty("shipping.pilot.station-delivery-release-enabled",Boolean.class,false)
            ||!"M4-STATION-DELIVERY-RELEASE-LOCAL-20261206".equals(env.getProperty("shipping.pilot.station-delivery-release-policy-reference"))
            ||!"1".equals(env.getProperty("shipping.pilot.station-delivery-release-policy-version"))
            ||!env.getProperty("shipping.pilot.current-delivery-facts-enabled",Boolean.class,false)
            ||!"M4-CURRENT-DELIVERY-FACTS-20261206".equals(env.getProperty("shipping.pilot.current-delivery-facts-policy-reference"))
            ||!"1".equals(env.getProperty("shipping.pilot.current-delivery-facts-policy-version"))
            ||!env.getProperty("shipping.pilot.delivery-restrictions-enabled",Boolean.class,false)
            ||!"M3-OPS09A-LOCAL-20261204".equals(env.getProperty("shipping.pilot.delivery-restrictions-policy-reference"))
            ||!"1".equals(env.getProperty("shipping.pilot.delivery-restrictions-policy-version"))))throw new IllegalStateException("COURIER_COMPLETION_POLICY_UNAVAILABLE");
        return true;
    }
    private static BooleanSupplier live(Environment env,String captured,boolean writer){
        return ()->{try{return active(env,captured,writer);}catch(IllegalStateException invalid){return false;}};
    }
    @Bean
    @Profile("postgres & test & !production & !prod & !migration & !demo")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = {"shipping.pilot.courier-remittance-history-enabled",
                    "shipping.pilot.courier-remittance-submission-enabled"}, havingValue = "true")
    com.elogistic.backend.orders.api.OriginalCodDeliveryReads.Remittance remittanceDeliveryReads(
            DataSource source, Environment env) {
        if (!active(env, "TEST", false)) throw new IllegalStateException("REMITTANCE_DELIVERY_UNAVAILABLE");
        return JdbcOriginalCodDeliveryReads.forRemittance(source, "TEST", live(env, "TEST", false));
    }

    @Bean JdbcCourierPodExpiryReads courierPodExpiryReads(DataSource source,Environment env){
        String environment=env.getProperty("shipping.pilot.environment","DISABLED");
        String flag="shipping.pilot.courier-pod-retention-source-enabled";activated(env,environment,flag,false);
        BooleanSupplier live=()->{try{return activated(env,environment,flag,false);}catch(IllegalStateException invalid){return false;}};
        return new JdbcCourierPodExpiryReads(source,environment,live,Clock.systemUTC());
    }
    @Bean JdbcCourierDeliveryCompletions courierDeliveryCompletions(DataSource source,Environment env,
            org.springframework.beans.factory.ObjectProvider<JdbcFailedDelivery> failureSource){
        String environment=env.getProperty("shipping.pilot.environment","DISABLED");active(env,environment,true);
        long millis=env.getProperty("shipping.pilot.courier-pod-reservation-ttl-ms",Long.class,300000L);
        var failures=failureSource.getIfAvailable();
        if(env.getProperty("shipping.pilot.courier-failure-enabled",Boolean.class,false)&&failures==null)
            throw new IllegalStateException("FAILED_DELIVERY_SOURCE_REQUIRED");
        return new JdbcCourierDeliveryCompletions(source,environment,
                ()->!(env.getProperty("shipping.pilot.courier-failure-enabled",Boolean.class,false)&&failures==null)
                    &&live(env,environment,true).getAsBoolean(),Clock.systemUTC(),Duration.ofMillis(millis),failures);
    }
    @Bean JdbcCompletedDeliveryOccurrences completedDeliveryOccurrences(DataSource source,Environment env){
        String environment=env.getProperty("shipping.pilot.environment","DISABLED");active(env,environment,false);
        return new JdbcCompletedDeliveryOccurrences(source,environment,live(env,environment,false));
    }

    @Bean
    @Profile("postgres & !prod & !production & !migration & !demo")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = {"shipping.pilot.cod-dispatch-enabled", "shipping.pilot.cod-recovery-enabled"}, havingValue = "true")
    JdbcOriginalCodDeliveryReads originalCodDeliveryReads(DataSource source, Environment env) {
        String environment = env.getRequiredProperty("shipping.pilot.environment");
        if (!active(env, environment, false)) throw new IllegalStateException("COD_RECEIPT_UNAVAILABLE");
        return new JdbcOriginalCodDeliveryReads(source, environment, live(env, environment, false));
    }

    @Bean
    @Profile("postgres & !prod & !production & !migration & !demo")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = {"shipping.pilot.cod-dispatch-enabled", "shipping.pilot.cod-recovery-enabled",
                    "shipping.pilot.cod-collection-enabled"}, havingValue = "true")
    JdbcCodDeliveryAttempts codDeliveryAttempts(DataSource source, Environment env) {
        String environment = env.getRequiredProperty("shipping.pilot.environment");
        if (!active(env, environment, true) || !active(env, environment, false))
            throw new IllegalStateException("COD_POLICY_UNAVAILABLE");
        return new JdbcCodDeliveryAttempts(source, environment,
                () -> active(env, environment, true) && active(env, environment, false));
    }
}
