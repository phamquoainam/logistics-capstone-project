package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.internal.PilotFinanceConfiguration;
import com.elogistic.backend.finance.internal.infrastructure.JdbcBusinessCodBookings;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.internal.DeliveryRestrictionConfiguration;
import com.elogistic.backend.pricing.api.BusinessQuotes.CodSelection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.util.ReflectionTestUtils.getField;

class CodDispatchConfigurationTests {
    private static final String PREFIX = "shipping.pilot.";
    private static final String ENABLED = PREFIX + "cod-dispatch-enabled";
    private static final Instant FROM = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant UNTIL = Instant.parse("2027-01-01T00:00:00Z");
    private final MockEnvironment env = new MockEnvironment();
    private final DataSource db = mock(DataSource.class);

    private AnnotationConfigApplicationContext setup() {
        env.setActiveProfiles("customer", "identity");
        env.withProperty("customer.rollout", "SANDBOX")
            .withProperty(PREFIX + "environment", "TEST")
            .withProperty(PREFIX + "delivery-restrictions-enabled", "true")
            .withProperty(PREFIX + "delivery-restrictions-policy-reference", "M3-OPS09A-LOCAL-20261204")
            .withProperty(PREFIX + "delivery-restrictions-policy-version", "1")
            .withProperty(PREFIX + "current-delivery-facts-enabled", "true")
            .withProperty(PREFIX + "current-delivery-facts-policy-reference", "M4-CURRENT-DELIVERY-FACTS-20261206")
            .withProperty(PREFIX + "current-delivery-facts-policy-version", "1");
        var ctx = new AnnotationConfigApplicationContext();
        ctx.setEnvironment(env);
        ctx.registerBean("identityHttpClock", Clock.class, () -> Clock.fixed(FROM, ZoneOffset.UTC));
        ctx.registerBean(DataSource.class, () -> db);
        ctx.registerBean(DestinationDeliveryFacts.class, () -> mock(DestinationDeliveryFacts.class));
        ctx.registerBean(DeliveryAssignments.class, () -> mock(DeliveryAssignments.class));
        ctx.registerBean(StationDeliveryRelease.class, () -> mock(StationDeliveryRelease.class));
        ctx.registerBean(StationParcelReads.class, () -> mock(StationParcelReads.class));
        ctx.registerBean(StationParcelRoutingReads.class, () -> mock(StationParcelRoutingReads.class));
        ctx.registerBean(TerminalDeliveryFacts.class, () -> mock(TerminalDeliveryFacts.class));
        return ctx;
    }

    private void start(AnnotationConfigApplicationContext ctx) {
        ctx.register(DeliveryRestrictionConfiguration.class, PilotFinanceConfiguration.class, CodDispatchConfiguration.class,
                DestinationDeliveryEligibilityConfiguration.class, DeliveryAssignmentWorkflowConfiguration.class,
                StationDeliveryReleaseWorkflowConfiguration.class);
        ctx.refresh();
    }

    private void enable() {
        env.withProperty(ENABLED, "true").withProperty(PREFIX + "cod-policy-reference", "BUSINESS_COD_CASH_V1")
            .withProperty(PREFIX + "cod-policy-from", FROM.toString())
            .withProperty(PREFIX + "cod-policy-until", UNTIL.toString());
    }

    @Test void managerAndClosingRequireIndependentTestIssuers() {
        for (var mode : java.util.List.of("off", "assign", "close", "missing-orders", "missing-issuer", "production"))
            new CodDispatchConfigurationTests().verifyShiftComposition(mode);
    }

    private void verifyShiftComposition(String mode) {
        try (var ctx = setup()) {
            env.addActiveProfile("postgres");
            env.addActiveProfile("test");
            if ("production".equals(mode)) env.addActiveProfile("production");
            boolean roster = java.util.Set.of("assign","missing-issuer","production").contains(mode);
            boolean closing = java.util.Set.of("close","missing-orders","production").contains(mode);
            if (roster) env.withProperty(PREFIX + "cashier-assignment-enabled","true");
            if (closing) env.withProperty(PREFIX + "cashier-closing-enabled","true");
            env.withProperty("customer.security.origin","https://test.invalid");
            for (var realm : java.util.List.of("operations","finance-charges")) {
                env.withProperty("identity." + realm + ".environment","TEST");
                env.withProperty("identity." + realm + ".enabled","true");
            }
            for (var port : java.util.List.of("operationsRequests","financeRequests"))
                ctx.registerBean(port, com.elogistic.backend.identity.api.staff.StaffRequestContext.class,
                        () -> mock(com.elogistic.backend.identity.api.staff.StaffRequestContext.class));
            if (!"missing-issuer".equals(mode)) ctx.registerBean(CashierAssignmentWorkflow.class,
                    () -> mock(CashierAssignmentWorkflow.class));
            ctx.registerBean(CashierClosingWorkflow.class, () -> mock(CashierClosingWorkflow.class));
            if (!"missing-orders".equals(mode)) ctx.registerBean(
                    com.elogistic.backend.finance.api.RemittanceDeliveryEvidence.class,
                    () -> mock(com.elogistic.backend.finance.api.RemittanceDeliveryEvidence.class));
            ctx.register(com.elogistic.backend.workflow.internal.web.CashierAssignmentHttp.class,
                    com.elogistic.backend.workflow.internal.web.CashierClosingHttp.class);
            if (mode.startsWith("missing-")) {
                assertThrows(BeansException.class, () -> start(ctx));
            } else {
                start(ctx);
                assertEquals("assign".equals(mode), ctx.getBeanProvider(
                        com.elogistic.backend.workflow.internal.web.CashierAssignmentHttp.class).getIfAvailable() != null);
                assertEquals("close".equals(mode), ctx.getBeanProvider(
                        com.elogistic.backend.workflow.internal.web.CashierClosingHttp.class).getIfAvailable() != null);
            }
            verifyNoInteractions(db);
        }
    }

    @Test void remittanceRequiresTestHostAndVerifiedOrdersSource() {
        for (var mode : java.util.List.of("missing-source", "missing-policy", "enabled"))
            new CodDispatchConfigurationTests().verifyRemittanceHost(mode);
    }

    private void verifyRemittanceHost(String mode) {
        try (var ctx = setup()) {
            enable();
            env.addActiveProfile("postgres");
            env.addActiveProfile("test");
            env.withProperty(PREFIX + "courier-remittance-history-enabled", "true")
                    .withProperty(PREFIX + "courier-remittance-submission-enabled", "true")
                    .withProperty(PREFIX + "courier-remittance-selection-enabled", "true")
                    .withProperty(PREFIX + "courier-pod-evidence-policy-reference", "M4-COURIER-POD-LOCAL-20261206")
                    .withProperty(PREFIX + "courier-pod-evidence-policy-version", "1")
                    .withProperty("identity.courier-native.enabled", "true")
                    .withProperty("identity.courier-native.environment", "TEST");
            if (!mode.equals("missing-source")) env.withProperty(PREFIX + "delivery-completed-source-enabled", "true");
            if (!mode.equals("missing-policy")) env.withProperty(PREFIX + "cashier-denomination-policy", "SIMULATED_VND_1");
            ctx.registerBean("courierRequests", com.elogistic.backend.identity.api.staff.StaffRequestContext.class,
                    () -> mock(com.elogistic.backend.identity.api.staff.StaffRequestContext.class));
            ctx.registerBean(RemittanceWorkflow.class, () -> mock(RemittanceWorkflow.class));
            ctx.register(com.elogistic.backend.orders.internal.CourierDeliveryCompletionConfiguration.class,
                    com.elogistic.backend.workflow.internal.web.CourierRemittanceReceiptHttp.class,
                    com.elogistic.backend.workflow.internal.web.CourierRemittanceSubmissionHttp.class,
                    com.elogistic.backend.workflow.internal.web.CourierRemittanceSelectionHttp.class);
            if (!mode.equals("enabled")) {
                assertThrows(BeansException.class, () -> start(ctx), mode);
                verifyNoInteractions(db);
                return;
            }
            start(ctx);
            assertNotNull(ctx.getBean(com.elogistic.backend.finance.api.CourierRemittanceSelections.class));
            assertNotNull(ctx.getBean(com.elogistic.backend.finance.api.CourierRemittanceSubmissions.class));
            assertNotNull(ctx.getBean(com.elogistic.backend.finance.api.CourierRemittanceHistory.class));
            assertNotNull(ctx.getBean(com.elogistic.backend.workflow.internal.web.CourierRemittanceSelectionHttp.class));
            assertNotNull(ctx.getBean(com.elogistic.backend.workflow.internal.web.CourierRemittanceSubmissionHttp.class));
            assertNotNull(ctx.getBean(com.elogistic.backend.workflow.internal.web.CourierRemittanceReceiptHttp.class));
        }
        verifyNoInteractions(db);
    }

    @Test void defaultOffKeepsLegacyConsumers() {
        try (var ctx = setup()) {
            start(ctx);
            assertTrue(ctx.getBeansOfType(CodDispatchChecks.class).isEmpty());
            assertTrue(ctx.getBeansOfType(BusinessObligations.CodDispatch.class).isEmpty());
            assertTrue(ctx.getBeansOfType(DeliveryAssignmentGroups.class).isEmpty());
            assertEquals(Optional.empty(), getField(ctx.getBean(DeliveryAssignmentCommands.class), "groups"));
            assertNull(getField(ctx.getBean(DestinationDeliveryEligibility.class), "cod"));
            assertNull(getField(ctx.getBean(StationDeliveryReleaseCommands.class), "cod"));
            verifyNoInteractions(db);
        }
    }

    @Test void bindsOneProducerToThreeConsumersWithoutOpeningDatabase() {
        try (var ctx = setup()) {
            enable();
            start(ctx);
            var checks = ctx.getBean(CodDispatchChecks.class);
            assertSame(ctx.getBean(PendingCodBookings.BeforeRelease.class), getField(checks, "orders"));
            assertSame(ctx.getBean(BusinessObligations.CodDispatch.class), getField(checks, "finance"));
            assertSame(checks, getField(ctx.getBean(DestinationDeliveryEligibility.class), "cod"));
            assertSame(checks, getField(ctx.getBean(StationDeliveryReleaseCommands.class), "cod"));
            var groups = ctx.getBean(DeliveryAssignmentGroups.class);
            assertEquals(Optional.of(groups), getField(ctx.getBean(DeliveryAssignmentCommands.class), "groups"));
            var binding = new StationParcelReads.Binding(java.util.UUID.randomUUID(), java.util.UUID.randomUUID());
            assertThrows(IllegalStateException.class, () -> groups.requiredGroup().apply(mock(StationParcelReads.Access.class), binding));
            verifyNoInteractions(db);
        }
    }

    @Test void rejectsUnpersistablePolicyTimesBeforePublishingCodAvailability() {
        for (String boundary : new String[]{"cod-policy-from", "cod-policy-until"}) {
            try (var ctx = setup()) {
                enable();
                // Both windows include the test clock. Only the timestamp precision is invalid.
                Instant invalid = boundary.endsWith("from") ? FROM.minusNanos(1) : UNTIL.plusNanos(1);
                env.setProperty(PREFIX + boundary, invalid.toString());
                assertThrows(BeansException.class, () -> start(ctx), boundary);
            }
        }
        try (var ctx = setup()) {
            enable();
            env.setProperty(PREFIX + "cod-policy-from", FROM.minusNanos(1_000).toString());
            env.setProperty(PREFIX + "cod-policy-until", UNTIL.plusNanos(1_000).toString());
            start(ctx);
            assertNotNull(ctx.getBean(CodDispatchChecks.class));
        }
        verifyNoInteractions(db);
    }

    @Test void rejectsWrongEnvironmentDisabledSourceAndInvalidPolicy() {
        try (var ctx=setup()) {
            enable();
            env.addActiveProfile("postgres");
            env.setProperty(PREFIX + "cod-booking-enabled","true");
            env.setProperty(PREFIX + "cod-review-coverage-enabled","true");
            ctx.register(PilotFinanceConfiguration.class);
            var denied=assertThrows(BeansException.class,ctx::refresh,"E needs a unique coverage issuer");
            assertEquals("COD_REVIEW_COVERAGE_REQUIRED",denied.getMostSpecificCause().getMessage());
        }
        for (int count: new int[]{1,2}) {
            try (var ctx=setup()) {
                env.addActiveProfile("postgres");
                ctx.register(PilotFinanceConfiguration.class);
                for (int index=0;index<count;index++)
                    ctx.registerBean("issuer"+index,JdbcBusinessCodBookings.FreshCoverage.class,
                            ()->mock(JdbcBusinessCodBookings.FreshCoverage.class));
                if (count==1) {
                    ctx.refresh();
                    assertEquals(1,ctx.getBeansOfType(BusinessObligations.CodBookings.class).size());
                    assertEquals(Optional.of(ctx.getBean(JdbcBusinessCodBookings.FreshCoverage.class)),
                            getField(ctx.getBean(BusinessObligations.CodBookings.class),"coverage"));
                } else {
                    var denied=assertThrows(BeansException.class,ctx::refresh);
                    assertEquals("COD_REVIEW_COVERAGE_REQUIRED",denied.getMostSpecificCause().getMessage());
                }
            }
        }
        env.setProperty(PREFIX + "cod-review-coverage-enabled","false");
        env.setProperty(PREFIX + "cod-booking-enabled","false");
        for (String key : new String[]{"environment", "current-delivery-facts-enabled", "delivery-restrictions-enabled",
                "cod-policy-reference", "cod-policy-from", "cod-policy-until", "rollout", "prod"}) {
            try (var ctx = setup()) {
                enable();
                switch (key) {
                    case "prod" -> env.addActiveProfile("prod");
                    case "rollout" -> env.setProperty("customer.rollout", "OFF");
                    case "cod-policy-from" -> env.setProperty(PREFIX + key, FROM.plusSeconds(1).toString());
                    case "cod-policy-until" -> {
                        env.setProperty(PREFIX + "cod-policy-from", FROM.minusSeconds(1).toString());
                        env.setProperty(PREFIX + key, FROM.toString());
                    }
                    default -> env.setProperty(PREFIX + key, "false");
                }
                assertThrows(BeansException.class, () -> start(ctx), key);
            }
        }
        verifyNoInteractions(db);
    }

    @Test @SuppressWarnings("unchecked")
    void ordersRechecksExactPolicyAndRejectsLateDeactivation() {
        try (var ctx = setup()) {
            enable();
            start(ctx);
            var policies = (Function<CodSelection, Optional<DeliveryRestrictionReads.Policy>>)
                    getField(ctx.getBean(PendingCodBookings.BeforeRelease.class), "codPolicies");
            var terms = new CodSelection(1000, "VND", "BUSINESS_COD_CASH_V1", "TEST", FROM, UNTIL);
            assertEquals("BUSINESS_COD_CASH_V1", policies.apply(terms).orElseThrow().reference());
            assertTrue(policies.apply(new CodSelection(1000, "VND", terms.policyVersion(),
                    "TEST", FROM, UNTIL.plusSeconds(1))).isEmpty());
            env.setProperty(ENABLED, "false");
            assertThrows(IllegalStateException.class, () -> policies.apply(terms));
        }
    }

    @Test void receiptLookupRequiresPostgresIndependentFlagAndStationAuthority() {
        try (var ctx = setup()) {
            enable();
            env.addActiveProfile("postgres");
            start(ctx);
            assertTrue(ctx.getBeansOfType(CourierCodReceiptLookup.class).isEmpty());
        }
        try (var ctx = setup()) {
            enable();
            env.addActiveProfile("postgres");
            env.withProperty(PREFIX + "cod-recovery-enabled", "true");
            ctx.registerBean(OriginalCodDeliveryReads.class, () -> mock(OriginalCodDeliveryReads.class));
            assertThrows(BeansException.class, () -> start(ctx));
        }
        try (var ctx = setup()) {
            enable();
            env.addActiveProfile("postgres");
            env.withProperty(PREFIX + "cod-recovery-enabled", "true");
            ctx.registerBean(CourierSites.CodStations.class, () -> mock(CourierSites.CodStations.class));
            ctx.registerBean(OriginalCodDeliveryReads.class, () -> mock(OriginalCodDeliveryReads.class));
            start(ctx);
            var lookup = ctx.getBean(CourierCodReceiptLookup.class);
            env.withProperty(PREFIX + "cod-recovery-enabled", "false");
            assertThrows(IllegalStateException.class, () -> lookup.find(null, null, null, null));
            verifyNoInteractions(db);
        }
    }

    @Test void collectionRequiresIndependentOptInCurrentPolicyAndAllIssuers() {
        for (int state = 0; state < 3; state++) try (var ctx = setup()) {
            enable();
            env.addActiveProfile("postgres");
            env.withProperty(PREFIX + "cod-recovery-enabled", "true")
                    .withProperty(PREFIX + "courier-delivery-completions-enabled", "true")
                    .withProperty(PREFIX + "delivery-completed-source-enabled", "true");
            ctx.registerBean(CourierSites.CodStations.class, () -> mock(CourierSites.CodStations.class));
            ctx.registerBean(OriginalCodDeliveryReads.class, () -> mock(OriginalCodDeliveryReads.class));
            if (state > 0) env.withProperty(PREFIX + "cod-collection-enabled", "true");
            if (state == 1) {
                assertThrows(BeansException.class, () -> start(ctx));
                continue;
            }
            ctx.registerBean(ReleasedCodLoads.class, () -> mock(ReleasedCodLoads.class));
            ctx.registerBean(CourierDeliveryCompletionCommands.class, () -> mock(CourierDeliveryCompletionCommands.class));
            ctx.registerBean(CodDeliveryAttempts.class, () -> mock(CodDeliveryAttempts.class));
            start(ctx);
            assertEquals(state == 0 ? 0 : 1, ctx.getBeansOfType(CourierCodOperations.class).size());
            if (state == 2) {
                var ops = ctx.getBean(CourierCodOperations.class);
                assertThrows(IllegalStateException.class, () -> ops.read(null, null, null));
                env.withProperty(PREFIX + "cod-recovery-enabled", "false");
                var disabled = assertThrows(IllegalStateException.class, () -> ops.confirm(null, null, null, null));
                assertEquals("COD_POLICY_UNAVAILABLE", disabled.getMessage());
            }
        }
        verifyNoInteractions(db);
    }
    @Test void exactStationRecoveryAndCollectionUseTheSameStationProof() {
        try(var ctx=setup()) {
            enable();
            env.addActiveProfile("postgres");
            env.withProperty("identity.courier-native.enabled","true")
                .withProperty("identity.courier-native.environment","TEST")
                .withProperty(PREFIX+"cod-recovery-enabled","true")
                .withProperty(PREFIX+"cod-collection-enabled","true")
                .withProperty(PREFIX+"courier-delivery-completions-enabled","true")
                .withProperty(PREFIX+"delivery-completed-source-enabled","true");
            ctx.register(com.elogistic.backend.dispatch.internal.CodStationConfiguration.class);
            ctx.registerBean(OriginalCodDeliveryReads.class, () -> mock(OriginalCodDeliveryReads.class));
            ctx.registerBean(ReleasedCodLoads.class, () -> mock(ReleasedCodLoads.class));
            ctx.registerBean(CourierDeliveryCompletionCommands.class, () -> mock(CourierDeliveryCompletionCommands.class));
            ctx.registerBean(CodDeliveryAttempts.class, () -> mock(CodDeliveryAttempts.class));
            start(ctx);
            assertEquals(1,ctx.getBeansOfType(CourierSites.CodStations.class).size());
            assertEquals(1,ctx.getBeansOfType(CourierCodReceiptLookup.class).size());
            assertEquals(1,ctx.getBeansOfType(CourierCodOperations.class).size());
            assertTrue(ctx.getBean(CourierSites.CodStations.class).getClass().getName().contains("JdbcStationReceivingScope"));
            verifyNoInteractions(db);
        }
    }

}
