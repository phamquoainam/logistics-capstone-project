package com.elogistic.backend.platform.internal.infrastructure;

import com.elogistic.backend.platform.api.*;
import java.nio.file.Path;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

/** Accepted LOCAL/TEST photo policy only; no directory, scanner request, feature or IAM authority by default. */
@Configuration @Profile("customer & identity")
public class PodPrivateEvidenceConfiguration {
    private static boolean enabled(Environment env){
        if(!env.getProperty("shipping.pilot.courier-pod-evidence-enabled",Boolean.class,false))return false;
        var profiles=Set.of(env.getActiveProfiles());
        if(!profiles.containsAll(Set.of("customer","identity","postgres"))
            ||profiles.stream().anyMatch(p->Set.of("production","prod","demo","migration").contains(p.toLowerCase(Locale.ROOT)))
            ||!"SANDBOX".equals(env.getProperty("customer.rollout"))
            ||!Set.of("LOCAL","TEST").contains(env.getProperty("shipping.pilot.environment","DISABLED"))
            ||!"M4-COURIER-POD-LOCAL-20261206".equals(env.getProperty("shipping.pilot.courier-pod-evidence-policy-reference"))
            ||!"1".equals(env.getProperty("shipping.pilot.courier-pod-evidence-policy-version")))throw new IllegalStateException("COURIER_POD_EVIDENCE_POLICY_UNAVAILABLE");
        return true;
    }
    @Bean("courierPodEvidencePolicy") java.util.function.BooleanSupplier policy(Environment env){enabled(env);return ()->enabled(env);}
    @Bean("courierPodEvidenceStore") PrivateEvidenceStore store(Environment env){
        if(!enabled(env))return new PrivateEvidenceStore(){public Blob put(java.io.InputStream in){throw new Unavailable();}public Content read(Blob b){throw new Unavailable();}};
        var excluded=new ArrayList<Path>();excluded.add(Path.of(env.getRequiredProperty("public.media.local-root")));
        for(String item:env.getRequiredProperty("shipping.pilot.courier-pod-excluded-roots").split(";",-1)){
            if(item.isBlank())throw new IllegalStateException("COURIER_POD_EXCLUDED_ROOTS_REQUIRED");excluded.add(Path.of(item));
        }
        String other=env.getProperty("support.claim-evidence.private-root","");
        if(!other.isBlank())excluded.add(Path.of(other));
        else if(env.getProperty("support.claim-evidence.enabled",Boolean.class,false)||env.getProperty("merchant.application-workflow.enabled",Boolean.class,false))throw new IllegalStateException("COURIER_POD_OTHER_FEATURE_NAMESPACE_REQUIRED");
        return FileSystemPrivateEvidenceStore.withDedicatedRetention(Path.of(env.getRequiredProperty("shipping.pilot.courier-pod-private-root")),excluded);
    }
    @Bean("courierPodEvidenceScreening") PrivateEvidenceScreening scanner(Environment env){
        if(!enabled(env))return (b,m)->{throw new PrivateEvidenceScreening.Unavailable();};
        return new ClamAvEvidenceScreening(env.getProperty("shipping.pilot.courier-pod-clamav-host","127.0.0.1"),env.getProperty("shipping.pilot.courier-pod-clamav-port",Integer.class,3310),env.getProperty("shipping.pilot.courier-pod-scan-timeout-ms",Integer.class,5000));
    }
    @Bean("courierPodEvidenceRetention") PrivateEvidenceRetention retention(@Qualifier("courierPodEvidenceStore")PrivateEvidenceStore store,Environment env){
        var retained=store.retention();
        return due->{
            if(due==null || !enabled(env))throw new PrivateEvidenceStore.Unavailable();
            return retained.purge(new PrivateEvidenceRetention.DueBlob(){
                public PrivateEvidenceStore.Blob expected(){return due.expected();}
                public java.time.Instant notBefore(){return due.notBefore();}
                public void requireCurrent(){if(!enabled(env))throw new PrivateEvidenceStore.Unavailable();due.requireCurrent();}
            });
        };
    }
}
