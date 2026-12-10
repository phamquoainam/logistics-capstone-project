package com.elogistic.backend.dispatch.internal;

import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;
import com.elogistic.backend.dispatch.api.LinehaulPlanning;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulIncidentReports;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LinehaulIncidentReportsConfigurationTests {
    private static MockEnvironment env(){var e=new MockEnvironment();e.setActiveProfiles("identity","customer","postgres");var p=new HashMap<String,Object>();
        for(String flag:List.of("identity.operations.enabled","shipping.pilot.station-inventory-enabled","merchant.network-coverage-write.enabled","shipping.pilot.station-sorting-enabled","shipping.pilot.station-manifest-enabled","shipping.pilot.linehaul-planning-enabled","identity.courier-native.enabled"))p.put(flag,true);
        p.put("shipping.pilot.environment","TEST");p.put("identity.admin-dashboard.environment","TEST");p.put("identity.courier-native.environment","TEST");p.put("customer.rollout","SANDBOX");e.getPropertySources().addFirst(new MapPropertySource("owned",p));return e;
    }
    private static Map<String,Object> properties(MockEnvironment env){return ((MapPropertySource)env.getPropertySources().get("owned")).getSource();}
    @Test void handlingRequiresItsOwnDefaultOffFlagAndNeverOpensAnUnavailableConnection(){
        var e=env();properties(e).put("shipping.pilot.linehaul-incident-reports-enabled",true);
        assertTrue(LinehaulIncidentReportsConfiguration.enabled(e));assertFalse(LinehaulIncidentReportsConfiguration.handlingEnabled(e));
        var source=mock(DataSource.class);var handling=new LinehaulIncidentReportsConfiguration().linehaulIncidentHandling(source,e);
        assertEquals(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,assertThrows(LinehaulPlanning.Failure.class,()->handling.inbox(null,UUID.randomUUID(),null,25,v->null)).code());verifyNoInteractions(source);
        properties(e).put("shipping.pilot.linehaul-incident-handling-enabled",true);assertTrue(LinehaulIncidentReportsConfiguration.handlingEnabled(e));
        properties(e).remove("shipping.pilot.linehaul-incident-reports-enabled");assertFalse(LinehaulIncidentReportsConfiguration.handlingEnabled(e));verifyNoInteractions(source);
    }
    @Test void reportNeedsItsOwnFlagAndCannotInheritTransportOrHandoverActivation(){
        var e=env();properties(e).put("shipping.pilot.linehaul-handover-enabled",true);properties(e).put("shipping.pilot.linehaul-transport-enabled",true);
        assertFalse(LinehaulIncidentReportsConfiguration.enabled(e));properties(e).put("shipping.pilot.linehaul-incident-reports-enabled",true);assertTrue(LinehaulIncidentReportsConfiguration.enabled(e));
        properties(e).remove("shipping.pilot.linehaul-handover-enabled");properties(e).remove("shipping.pilot.linehaul-transport-enabled");assertTrue(LinehaulIncidentReportsConfiguration.enabled(e));
        for(String flag:List.of("identity.operations.enabled","shipping.pilot.station-inventory-enabled","merchant.network-coverage-write.enabled","shipping.pilot.station-sorting-enabled","shipping.pilot.station-manifest-enabled","shipping.pilot.linehaul-planning-enabled","identity.courier-native.enabled")){
            var missing=env();properties(missing).put("shipping.pilot.linehaul-incident-reports-enabled",true);properties(missing).remove(flag);assertFalse(LinehaulIncidentReportsConfiguration.enabled(missing),flag);
        }
    }
    @Test void currentEnvironmentProductionAndUnknownPolicyCannotOpenAConnection(){
        var source=mock(DataSource.class);var e=env();var bean=new LinehaulIncidentReportsConfiguration().linehaulIncidentReports(source,e);
        assertEquals(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,assertThrows(LinehaulPlanning.Failure.class,()->bean.courierHistory(null,UUID.randomUUID(),null,1,v->v.snapshot())).code());
        assertEquals(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,assertThrows(LinehaulPlanning.Failure.class,()->bean.courierContexts(null,null,1,v->v.snapshot())).code());
        properties(e).put("shipping.pilot.linehaul-incident-reports-enabled",true);properties(e).put("shipping.pilot.environment","LOCAL");properties(e).put("identity.courier-native.environment","LOCAL");properties(e).put("identity.admin-dashboard.environment","LOCAL");
        assertEquals(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,assertThrows(LinehaulPlanning.Failure.class,()->bean.courierHistory(null,UUID.randomUUID(),null,1,v->v.snapshot())).code());
        for(String profile:List.of("prod","production")){var prod=env();properties(prod).put("shipping.pilot.linehaul-incident-reports-enabled",true);prod.setActiveProfiles("identity","customer","postgres",profile);assertFalse(LinehaulIncidentReportsConfiguration.enabled(prod));}
        var broken=new JdbcLinehaulIncidentReports(source,()->{throw new IllegalStateException("No policy");},"TEST");
        assertEquals(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,assertThrows(LinehaulPlanning.Failure.class,()->broken.courierHistory(null,UUID.randomUUID(),null,1,v->v.snapshot())).code());verifyNoInteractions(source);
    }
}
