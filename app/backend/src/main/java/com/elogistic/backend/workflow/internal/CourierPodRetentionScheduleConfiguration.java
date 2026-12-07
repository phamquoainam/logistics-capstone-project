package com.elogistic.backend.workflow.internal;

import java.time.Clock;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration @Profile("customer & identity & !prod & !production")
@ConditionalOnProperty(name="shipping.pilot.courier-pod-retention-worker-enabled",havingValue="true")
public class CourierPodRetentionScheduleConfiguration {
    private static boolean policy(Environment env,String captured){
        if(!env.getProperty("shipping.pilot.courier-pod-retention-worker-enabled",Boolean.class,false))return false;
        var profiles=Set.of(env.getActiveProfiles());
        if(!profiles.containsAll(Set.of("customer","identity","postgres"))
            ||profiles.stream().anyMatch(p->Set.of("production","prod","demo","migration").contains(p.toLowerCase(Locale.ROOT)))
            ||!Set.of("LOCAL","TEST").contains(captured)||!captured.equals(env.getProperty("shipping.pilot.environment","DISABLED"))
            ||!"SANDBOX".equals(env.getProperty("customer.rollout"))
            ||!env.getProperty("shipping.pilot.courier-pod-retention-source-enabled",Boolean.class,false)
            ||!env.getProperty("shipping.pilot.courier-pod-evidence-enabled",Boolean.class,false)
            ||!"M4-COURIER-POD-LOCAL-20261206".equals(env.getProperty("shipping.pilot.courier-pod-evidence-policy-reference"))
            ||!"1".equals(env.getProperty("shipping.pilot.courier-pod-evidence-policy-version")))throw new IllegalStateException("COURIER_POD_RETENTION_POLICY_UNAVAILABLE");
        return true;
    }
    @Bean CourierPodRetentionSchedule courierPodRetentionSchedule(CourierPodRetention processor,Environment env){
        String captured=env.getProperty("shipping.pilot.environment","DISABLED");policy(env,captured);
        return new CourierPodRetentionSchedule(processor,()->{try{return policy(env,captured);}catch(IllegalStateException unavailable){return false;}},Clock.systemUTC());
    }
}
