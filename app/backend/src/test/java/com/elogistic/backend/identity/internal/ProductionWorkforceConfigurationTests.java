package com.elogistic.backend.identity.internal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
class ProductionWorkforceConfigurationTests {
    @Test void workforceIsDefaultOffAndRequiresEveryExistingPurposeInSameLocalTestBinding(){
        assertFalse(ProductionWorkforceConfiguration.enabled(new MockEnvironment()));
        assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.enabled(new MockEnvironment().withProperty("identity.workforce-management.enabled","TRUE")));
        for(String flag:new String[]{"identity.staff.enabled","identity.operations.enabled","identity.courier-native.enabled","identity.admin-dashboard.enabled","server.ssl.enabled"})assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.enabled(valid().withProperty(flag,"false")));
        for(String key:new String[]{"identity.staff.environment","identity.operations.environment","identity.courier-native.environment"})assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.enabled(valid().withProperty(key,"LOCAL")));
        for(String profile:new String[]{"prod","production","demo","migration"}){var env=valid();env.setActiveProfiles("identity","postgres","customer",profile);assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.enabled(env));}
        assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.enabled(valid().withProperty("server.forward-headers-strategy","NATIVE")));
        assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.enabled(valid().withProperty("customer.rollout","PUBLIC")));
        assertTrue(ProductionWorkforceConfiguration.enabled(valid()));
    }
    @Test void exceptionGrantsRequireTheirOwnExplicitTestOptIn() {
        assertFalse(ProductionWorkforceConfiguration.exceptionGrants(valid()));
        var accepted=valid().withProperty("identity.workforce-management.exceptions-enabled","true")
            .withProperty("identity.cashier-roster.enabled","true").withProperty("shipping.pilot.environment","TEST");
        accepted.addActiveProfile("test");assertTrue(ProductionWorkforceConfiguration.exceptionGrants(accepted));
        for(String key:new String[]{"identity.workforce-management.exceptions-enabled","identity.cashier-roster.enabled",
                "identity.workforce-management.enabled","shipping.pilot.environment","identity.admin-dashboard.environment"}) {
            var bad=valid().withProperty("identity.workforce-management.exceptions-enabled","true")
                .withProperty("identity.cashier-roster.enabled","true").withProperty("shipping.pilot.environment","TEST");
            bad.addActiveProfile("test");bad.withProperty(key,"INVALID");
            assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.exceptionGrants(bad),key);
        }
        assertFalse(ProductionWorkforceConfiguration.returnGrants(valid()));
        assertFalse(ProductionWorkforceConfiguration.returnGrants(accepted));
        var returns=returnAccepted();assertTrue(ProductionWorkforceConfiguration.returnGrants(returns));
        for(String key:new String[]{"identity.workforce-management.exceptions-enabled","shipping.pilot.courier-failure-enabled",
                "identity.operations.enabled","shipping.pilot.environment","identity.admin-dashboard.environment"}) {
            assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.returnGrants(returnAccepted().withProperty(key,"false")),key);
        }
        assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.returnGrants(returnAccepted().withProperty("shipping.pilot.return-handover-enabled","TRUE")));
        for(String profile:new String[]{"prod","production","demo","migration"}) {
            var bad=returnAccepted();bad.addActiveProfile(profile);
            assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.returnGrants(bad),profile);
        }
        returns.setActiveProfiles("identity","postgres","customer");
        assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.returnGrants(returns));
        accepted.setActiveProfiles("identity","postgres","customer");
        assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.exceptionGrants(accepted));
    }
    private MockEnvironment returnAccepted() {
        var env=valid().withProperty("identity.workforce-management.exceptions-enabled","true")
            .withProperty("identity.cashier-roster.enabled","true").withProperty("shipping.pilot.environment","TEST")
            .withProperty("shipping.pilot.courier-failure-enabled","true").withProperty("shipping.pilot.return-handover-enabled","true");
        env.addActiveProfile("test");return env;
    }
    private MockEnvironment valid(){var env=new MockEnvironment().withProperty("identity.workforce-management.enabled","true").withProperty("identity.admin-dashboard.enabled","true").withProperty("identity.admin-dashboard.environment","TEST").withProperty("server.ssl.enabled","true").withProperty("customer.rollout","SANDBOX");env.setActiveProfiles("identity","postgres","customer");for(String purpose:new String[]{"staff","operations","courier-native"}){env.withProperty("identity."+purpose+".enabled","true").withProperty("identity."+purpose+".environment","TEST");}return env;}
}
