package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.dispatch.internal.CashierJournalConfiguration;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CashierJournalWorkflowConfigurationTests {
    @Test void createsExactlyOneWorkflowOnlyOnExplicitSandboxTestProfile() {
        var env = new MockEnvironment().withProperty("customer.rollout", "SANDBOX")
                .withProperty("shipping.pilot.environment", "TEST")
                .withProperty("identity.finance-charges.environment", "TEST")
                .withProperty("identity.finance-charges.enabled", "true");
        env.setActiveProfiles("customer", "identity", "postgres", "test");
        verifyBeans(env, 0);
        env.withProperty("shipping.pilot.cashier-journal-enabled", "true");
        verifyBeans(env, 1);
        env.setActiveProfiles("customer", "identity", "postgres");
        verifyBeans(env, 0);
        env.setActiveProfiles("customer", "identity", "postgres", "test", "production");
        verifyBeans(env, 0);
    }

    @Test void countAndJournalShareOnlyTheStationIssuer() {
        var env = new MockEnvironment().withProperty("shipping.pilot.cashier-count-enabled", "true");
        env.setActiveProfiles("customer", "identity", "postgres", "test");
        verifyBeans(env, 0, 1);
        env.withProperty("shipping.pilot.cashier-journal-enabled", "true");
        verifyBeans(env, 1, 1);
        env.addActiveProfile("prod");
        verifyBeans(env, 0, 0);
    }

    private static void verifyBeans(MockEnvironment env, int expected) {
        verifyBeans(env, expected, 0);
    }

    @Test void openingCannotEnableJournalOrCountAndAllThreeCanCoexist() {
        var env = new MockEnvironment().withProperty("shipping.pilot.cashier-opening-enabled", "true");
        env.setActiveProfiles("customer", "identity", "postgres", "test");
        verifyBeans(env, 0, 0, 1);
        env.withProperty("shipping.pilot.cashier-journal-enabled", "true")
                .withProperty("shipping.pilot.cashier-count-enabled", "true");
        verifyBeans(env, 1, 1, 1);
        env.addActiveProfile("migration");
        verifyBeans(env, 0, 0, 0);
    }

    private static void verifyBeans(MockEnvironment env, int expected, int count) {
        verifyBeans(env, expected, count, 0);
    }

    private static void verifyBeans(MockEnvironment env, int expected, int count, int opening) {
        try (var ctx = new AnnotationConfigApplicationContext()) {
            ctx.setEnvironment(env);
            var source = mock(DataSource.class);
            ctx.registerBean(DataSource.class, () -> source);
            ctx.registerBean(CourierAdmission.class, () -> mock(CourierAdmission.class));
            ctx.registerBean(CashierAdmission.Journal.class, () -> mock(CashierAdmission.Journal.class));
            ctx.registerBean(CashierAdmission.Count.class, () -> mock(CashierAdmission.Count.class));
            var people = com.elogistic.backend.identity.api.finance.CashierShiftPeople.class;
            ctx.registerBean(people, () -> mock(people));
            ctx.registerBean(CashierAdmission.Opening.class, () -> mock(CashierAdmission.Opening.class));
            ctx.register(CashierOpeningConfiguration.class, CashierJournalConfiguration.class, CashierJournalWorkflowConfiguration.class,
                    CashierCountConfiguration.class);
            ctx.refresh();
            assertEquals(Math.max(expected, count), ctx.getBeansOfType(RemittanceStations.class).size());
            assertEquals(count, ctx.getBeansOfType(CashierCountWorkflow.class).size());
            assertEquals(opening, ctx.getBeansOfType(CashierOpeningWorkflow.class).size());
            assertEquals(opening, ctx.getBeansOfType(com.elogistic.backend.dispatch.api.CashierShiftStations.class).size());
            assertEquals(expected, ctx.getBeansOfType(RemittanceWorkflow.class).size());
            verifyNoInteractions(source);
        }
    }
}
