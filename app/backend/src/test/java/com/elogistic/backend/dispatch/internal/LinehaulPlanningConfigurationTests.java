package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.LinehaulPlanning;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LinehaulPlanningConfigurationTests {
    private static Map<String,Object> settings(String mode){var p=new HashMap<String,Object>();
        for(String flag:List.of("identity.operations.enabled","shipping.pilot.station-inventory-enabled","merchant.network-coverage-write.enabled","shipping.pilot.station-sorting-enabled","shipping.pilot.station-manifest-enabled","shipping.pilot.linehaul-planning-enabled","identity.courier-native.enabled"))p.put(flag,true);
        p.put("shipping.pilot.environment",mode);p.put("identity.admin-dashboard.environment",mode);p.put("identity.courier-native.environment",mode);p.put("customer.rollout","SANDBOX");return p;
    }
    private static void gate(Map<String,Object> properties,boolean enabled,String...profiles){var source=mock(DataSource.class);
        try(var c=new AnnotationConfigApplicationContext()){c.getEnvironment().setActiveProfiles(profiles);c.getEnvironment().getPropertySources().addFirst(new MapPropertySource("owned-test",properties));
            c.registerBean(DataSource.class,()->source);c.register(LinehaulPlanningConfiguration.class);c.refresh();
            var e=assertThrows(LinehaulPlanning.Failure.class,()->c.getBean(LinehaulPlanning.class).list(null,UUID.randomUUID(),null,null,null,25));
            assertEquals(enabled?LinehaulPlanning.Code.VALIDATION_FAILED:LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,e.code());verifyNoInteractions(source);
        }
    }
    @Test void defaultOffAndEachExistingNativeM2GateRemainMandatory(){
        for(String mode:List.of("LOCAL","TEST")){var complete=settings(mode);gate(complete,true,"identity","customer","postgres");
            for(String key:complete.keySet())if(key.endsWith("enabled")){var missing=settings(mode);missing.remove(key);gate(missing,false,"identity","customer","postgres");var off=settings(mode);off.put(key,false);gate(off,false,"identity","customer","postgres");}}
    }
    @Test void mismatchedEnvironmentProductionLiveOrMissingPostgresNeverEnable(){
        gate(settings("TEST"),false,"identity","customer");
        for(String profile:List.of("production","prod"))gate(settings("TEST"),false,"identity","customer","postgres",profile);
        var courierMismatch=settings("TEST");courierMismatch.put("identity.courier-native.environment","LOCAL");gate(courierMismatch,false,"identity","customer","postgres");
        var adminMismatch=settings("TEST");adminMismatch.put("identity.admin-dashboard.environment","LOCAL");gate(adminMismatch,false,"identity","customer","postgres");
        var live=settings("TEST");live.put("customer.rollout","LIVE");gate(live,false,"identity","customer","postgres");
        for(String mode:List.of("PRODUCTION","STAGING","DISABLED"))gate(settings(mode),false,"identity","customer","postgres");
    }
}
