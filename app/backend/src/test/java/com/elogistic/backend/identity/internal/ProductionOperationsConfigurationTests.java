package com.elogistic.backend.identity.internal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class ProductionOperationsConfigurationTests {
    @Test void cashierAssignmentNeedsAnIsolatedTestProfileAndIndependentSwitch() {
        var env = valid().withProperty("shipping.pilot.environment", "TEST")
                .withProperty("identity.operations.environment", "TEST");
        var enabled = ProductionOperationsConfiguration.cashierAssignment(env);
        assertFalse(enabled.getAsBoolean());
        env.setProperty("shipping.pilot.cashier-assignment-enabled", "true");
        env.setActiveProfiles("customer", "identity", "postgres");
        assertFalse(enabled.getAsBoolean());
        env.addActiveProfile("test");
        assertTrue(enabled.getAsBoolean());
        for (String key : new String[]{"identity.operations.environment", "shipping.pilot.environment"}) {
            env.setProperty(key, "LOCAL");
            assertFalse(enabled.getAsBoolean());
            env.setProperty(key, "TEST");
        }
        env.setProperty("shipping.pilot.cashier-assignment-enabled", "false");
        assertFalse(enabled.getAsBoolean());
    }
    @Test void dedicatedOpsDefaultsOffAndCannotEnableInProductionOrCustomerRollout(){
        assertFalse(ProductionOperationsConfiguration.enabled(new MockEnvironment()));
        for(String profile:new String[]{"production","prod","demo","migration","PRODUCTION"}){
            var e=valid();e.setActiveProfiles("customer","identity","postgres",profile);
            assertThrows(IllegalStateException.class,()->ProductionOperationsConfiguration.enabled(e));
        }
        for(String environment:new String[]{"PRODUCTION","DISABLED","","local"})assertThrows(IllegalStateException.class,()->ProductionOperationsConfiguration.enabled(valid().withProperty("identity.operations.environment",environment)));
        assertThrows(IllegalStateException.class,()->ProductionOperationsConfiguration.enabled(valid().withProperty("customer.rollout","PUBLIC")));
        assertThrows(IllegalStateException.class,()->ProductionOperationsConfiguration.enabled(valid().withProperty("server.forward-headers-strategy","NATIVE")));
        assertTrue(ProductionOperationsConfiguration.enabled(valid()));
    }
    @Test void stationPickupNeedsBothSwitchesAndMatchingSandboxPolicy() {
        assertFalse(ProductionOperationsConfiguration.pickupReceiving(valid()));
        var e = valid().withProperty("shipping.pilot.pickup-receiving-enabled", "true");
        assertThrows(IllegalStateException.class, () -> ProductionOperationsConfiguration.pickupReceiving(e));
        e.setProperty("shipping.pilot.pickup-enabled", "true");
        e.setProperty("shipping.pilot.environment", "TEST");
        assertThrows(IllegalStateException.class, () -> ProductionOperationsConfiguration.pickupReceiving(e));
        e.setProperty("shipping.pilot.pickup-policy-version", "test-version");
        assertTrue(ProductionOperationsConfiguration.pickupReceiving(e));
        e.setProperty("shipping.pilot.environment", "LOCAL");
        assertThrows(IllegalStateException.class, () -> ProductionOperationsConfiguration.pickupReceiving(e));
        e.setProperty("shipping.pilot.environment", "TEST");
        e.setActiveProfiles("customer", "identity", "postgres", "prod");
        assertThrows(IllegalStateException.class, () -> ProductionOperationsConfiguration.pickupReceiving(e));
    }
    @Test void pickupAssignmentNeedsCurrentBookingPolicyAndOperationsIndependentlyOfReceiving() {
        String flag = "shipping.pilot.pickup-assignment-enabled";
        String version = "shipping.pilot.pickup-policy-version";
        var e = valid().withProperty("identity.admin-dashboard.environment", "TEST")
                .withProperty("shipping.pilot.environment", "TEST").withProperty(version, "policy-1");
        var disabled = ProductionOperationsConfiguration.pickupAssignment(e);
        assertFalse(disabled.getAsBoolean());
        e.setProperty(flag, "true");
        assertThrows(IllegalStateException.class, () -> ProductionOperationsConfiguration.pickupAssignment(e));
        e.setProperty("shipping.pilot.pickup-enabled", "true");
        var active = ProductionOperationsConfiguration.pickupAssignment(e);
        assertTrue(active.getAsBoolean());
        assertFalse(disabled.getAsBoolean());
        assertFalse(ProductionOperationsConfiguration.pickupReceiving(e));
        e.setProperty(version, "policy-2");
        assertFalse(active.getAsBoolean());
        for (var policy : new String[]{"", " test", "x".repeat(65)}) {
            e.setProperty(version, policy);
            assertThrows(IllegalStateException.class, () -> ProductionOperationsConfiguration.pickupAssignment(e));
        }
        e.setProperty(version, "policy-1");
        for (var key : new String[]{"identity.admin-dashboard.environment","shipping.pilot.environment","identity.operations.environment"}) {
            e.setProperty(key, "LOCAL");
            assertFalse(active.getAsBoolean());
            assertThrows(IllegalStateException.class, () -> ProductionOperationsConfiguration.pickupAssignment(e));
            e.setProperty(key, "TEST");
        }
        e.setProperty(flag, "TRUE");
        assertThrows(IllegalStateException.class, () -> ProductionOperationsConfiguration.pickupAssignment(e));
        e.setProperty(flag, "true");
        e.setActiveProfiles("customer","identity","postgres","prod");
        assertThrows(IllegalStateException.class, () -> ProductionOperationsConfiguration.pickupAssignment(e));
    }
    @Test void reassignmentRequiresOptInAndCurrentAssignmentPolicy() {
        String flag = "shipping.pilot.pickup-reassignment-enabled";
        var env = valid().withProperty("identity.admin-dashboard.environment", "TEST")
                .withProperty("shipping.pilot.environment", "TEST")
                .withProperty("shipping.pilot.pickup-policy-version", "policy-1")
                .withProperty("shipping.pilot.pickup-enabled", "true");
        var off = ProductionOperationsConfiguration.pickupAssignment(env);
        var disabled = ProductionOperationsConfiguration.pickupReassignment(env, off);
        env.setProperty(flag, "true");
        assertThrows(IllegalStateException.class, () -> ProductionOperationsConfiguration.pickupReassignment(env, off));
        env.setProperty("shipping.pilot.pickup-assignment-enabled", "true");
        var assignment = ProductionOperationsConfiguration.pickupAssignment(env);
        var enabled = ProductionOperationsConfiguration.pickupReassignment(env, assignment);
        assertTrue(enabled.getAsBoolean());
        assertFalse(disabled.getAsBoolean());
        env.setProperty(flag, "TRUE");
        assertFalse(enabled.getAsBoolean());
        assertThrows(IllegalStateException.class, () -> ProductionOperationsConfiguration.pickupReassignment(env, assignment));
        env.setProperty(flag, "false");
        var initialOnly = ProductionOperationsConfiguration.pickupReassignment(env, assignment);
        assertFalse(enabled.getAsBoolean());
        assertTrue(assignment.getAsBoolean());
        env.setProperty(flag, "true");
        assertFalse(initialOnly.getAsBoolean());
        env.setProperty("shipping.pilot.pickup-policy-version", "policy-2");
        assertFalse(enabled.getAsBoolean());
    }
    private MockEnvironment valid(){var e=new MockEnvironment().withProperty("identity.operations.enabled","true").withProperty("identity.operations.environment","TEST").withProperty("customer.rollout","SANDBOX");e.setActiveProfiles("customer","identity","postgres");return e;}
}
