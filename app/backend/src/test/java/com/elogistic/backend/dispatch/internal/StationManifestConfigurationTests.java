package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.StationManifest;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StationManifestConfigurationTests {
    private static Map<String,Object> properties(String mode){return new HashMap<>(Map.of(
        "shipping.pilot.environment",mode,"identity.admin-dashboard.environment",mode,"customer.rollout","SANDBOX",
        "identity.operations.enabled",true,"shipping.pilot.station-inventory-enabled",true,"merchant.network-coverage-write.enabled",true,
        "shipping.pilot.station-sorting-enabled",true,"shipping.pilot.station-manifest-enabled",true));}
    private static void assertGate(Map<String,Object> values,boolean enabled,String...extraProfiles){
        var source=mock(DataSource.class);
        try(var context=new AnnotationConfigApplicationContext()){
            var profiles=new ArrayList<>(List.of("customer","identity"));profiles.addAll(List.of(extraProfiles));context.getEnvironment().setActiveProfiles(profiles.toArray(String[]::new));
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("owned-test",values));context.registerBean(DataSource.class,()->source);context.register(StationManifestConfiguration.class);context.refresh();
            var failure=assertThrows(StationManifest.Failure.class,()->context.getBean(StationManifest.class).routes(null,UUID.randomUUID(),null,25));
            // Enabled reaches closed argument validation; disabled refuses before any JDBC/admission.
            assertEquals(enabled?StationManifest.Code.VALIDATION_FAILED:StationManifest.Code.MANIFEST_UNAVAILABLE,failure.code());verifyNoInteractions(source);
        }
    }
    @Test void ownerBeanRequiresExplicitManifestAndAllExistingSortingGates(){
        for(String mode:List.of("LOCAL","TEST"))assertGate(properties(mode),true);
        for(String flag:List.of("identity.operations.enabled","shipping.pilot.station-inventory-enabled","merchant.network-coverage-write.enabled","shipping.pilot.station-sorting-enabled","shipping.pilot.station-manifest-enabled")){
            var missing=properties("TEST");missing.remove(flag);assertGate(missing,false);
            var disabled=properties("TEST");disabled.put(flag,false);assertGate(disabled,false);
        }
    }
    @Test void productionMismatchedEnvironmentAndNonSandboxNeverEnableManifest(){
        for(String profile:List.of("production","prod"))assertGate(properties("TEST"),false,profile);
        for(String mode:List.of("DISABLED","PRODUCTION","STAGING"))assertGate(properties(mode),false);
        var mismatch=properties("TEST");mismatch.put("identity.admin-dashboard.environment","LOCAL");assertGate(mismatch,false);
        var live=properties("TEST");live.put("customer.rollout","LIVE");assertGate(live,false);
    }
}
