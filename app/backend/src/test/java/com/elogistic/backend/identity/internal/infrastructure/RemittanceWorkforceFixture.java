package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.GrantInput;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcWorkforceSiteAssignments;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.identity.api.IdentitySessionCommands;
import com.elogistic.backend.identity.api.StaffAdministration;
import com.elogistic.backend.identity.api.WorkforceCommands;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.elogistic.backend.identity.internal.infrastructure.StationSortingCommandPostgresCases.grantAccess;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated Task C TEST only. Caller owns the database, SYSTEM admission and receiving Station. */
public final class RemittanceWorkforceFixture {
    private RemittanceWorkforceFixture() {}
    private record Grant(UUID account, UUID id, String permission) {}

    public static void verify(DataSource source, StaffAdministration admin, InvitationProtection protection,
                              UUID request, UUID station, RemittanceIssuerFixture.Scenario scenario) throws Exception {
        run(source, admin, protection, request, station, Objects.requireNonNull(scenario), false, null);
    }

    /** Run separately from a Finance scenario. Owns only the isolated actors it creates. */
    public static void verifyCashierRevocation(DataSource source, StaffAdministration admin,
                                                InvitationProtection protection, UUID request, UUID station)
            throws Exception {
        run(source, admin, protection, request, station, session -> {}, true, null);
    }

    /** Requires a fresh V91.1 --task-c --remittance --shift profile. No Finance writes. */
    public static void verifyCashierAssignment(DataSource source, StaffAdministration admin,
            InvitationProtection protection, UUID request, UUID station, UUID hub, UUID notReceiving)
            throws Exception {
        requireTaskC(source, admin, request);
        var legacy = JdbcWorkforceCommands.forRemittance(source, admin, protection);
        var commands = JdbcWorkforceCommands.forCashierShift(source, admin, protection);
        var assignments = JdbcWorkforceSiteAssignments.forCashierShift(source);
        var invitations = new JdbcWorkforceCommands(source, admin, protection, () -> true);
        var manager = activate(source, protection, invitations, request, "manager-" + randomUUID() + "@example.invalid",
                PostgresTestcontainersSupport.password(), WorkforceCommands.Purpose.OPERATIONS);
        var start = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var end = start.plusSeconds(300);
        String permission = "COD_CASHIER_ASSIGN";
        var key = randomUUID();
        class Attempt {
            UUID grant(JdbcWorkforceCommands issuer, UUID actor, UUID site, Instant until, UUID operation,
                       boolean replay) {
                return admin.execute(request, actor, context -> {
                    var input = new WorkforceCommands.ScopeMutation(actor, 2, "GRANT_SITE", site,
                            null, permission, start, until, "Isolated shift assignment");
                    var plan = issuer.prepareScope(context, operation, input);
                    var grant = new GrantInput(site, permission, start, until);
                    assertEquals(replay, plan.receipt().replayed());
                    if (replay) assignments.verifyStationReplay(grantAccess(context, plan), grant);
                    else assignments.grant(grantAccess(context, plan), grant);
                    return plan.assignmentId();
                });
            }
        }
        var attempt = new Attempt();
        assertThrows(StaffAdministration.Failure.class,
                () -> attempt.grant(legacy, manager, station, end, randomUUID(), false));
        assertThrows(StaffAdministration.Failure.class,
                () -> attempt.grant(commands, manager, station, Instant.MAX, randomUUID(), false));
        for (var purpose : List.of(WorkforceCommands.Purpose.COURIER, WorkforceCommands.Purpose.FINANCE)) {
            var wrong = activate(source, protection, invitations, request, "other-" + randomUUID() + "@example.invalid",
                    PostgresTestcontainersSupport.password(), purpose);
            assertThrows(StaffAdministration.Failure.class,
                    () -> attempt.grant(commands, wrong, station, end, randomUUID(), false));
        }
        for (var wrong : List.of(hub, notReceiving)) {
            assertThrows(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Failure.class,
                    () -> attempt.grant(commands, manager, wrong, end, randomUUID(), false));
        }
        var id = attempt.grant(commands, manager, station, end, key, false);
        try {
            assertEquals(id, attempt.grant(commands, manager, station, end, key, true));
        } finally {
            admin.execute(request, manager, context -> {
                var input = new WorkforceCommands.ScopeMutation(manager, 1, "REVOKE_SITE",
                        null, id, null, null, null, "Isolated manager cleanup");
                var plan = commands.prepareScope(context, randomUUID(), input);
                return assignments.revoke(grantAccess(context, plan), 1);
            });
        }
        assertThrows(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Failure.class,
                () -> attempt.grant(commands, manager, station, end, key, true));
        assertEquals(0, new JdbcTemplate(source).queryForObject("""
                SELECT count(*) FROM dispatch.operational_site_assignment
                WHERE permission='COD_CASHIER_ASSIGN' AND state='ACTIVE'
                """, Integer.class));
    }

    private static void requireTaskC(DataSource source, StaffAdministration admin, UUID request) {
        var jdbc = new JdbcTemplate(source);
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || !Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT current_database() ~ '^argopost_admin_uat_[a-f0-9]{12}$'
                      AND current_user ~ '^runtime_[a-f0-9]{32}$'
                      AND identity.local_staff_environment_matches('TEST')
                      AND identity.local_admin_environment_matches('TEST')
                    """, Boolean.class))) throw new IllegalStateException("ISOLATED_TASK_C_REQUIRED");
        admin.execute(request, null, context -> {
            context.requireCurrent();
            if (!"TEST".equals(context.environment())) throw new IllegalStateException("TEST_REQUIRED");
            return true;
        });
    }

    public static void verifyShift(DataSource source, StaffAdministration admin,
            InvitationProtection protection, UUID request, UUID station,
            RemittanceIssuerFixture.ShiftScenario scenario) throws Exception {
        run(source, admin, protection, request, station, null, false, Objects.requireNonNull(scenario));
    }

    private static void run(DataSource source, StaffAdministration admin, InvitationProtection protection,
                            UUID request, UUID station, RemittanceIssuerFixture.Scenario scenario,
                            boolean race, RemittanceIssuerFixture.ShiftScenario shift) throws Exception {
        run(source, admin, protection, request, station, scenario, race, shift, Browser.NONE);
    }

    /** Only a finite Station COD_CASHIER_READ. No charges, COUNT, CLOSE or shift writes. */
    public static void verifyReconciliation(DataSource source, StaffAdministration admin,
            InvitationProtection protection, UUID request, UUID station) throws Exception {
        run(source, admin, protection, request, station, null, false, null, Browser.RECONCILIATION);
    }

    public static void verifyJournal(DataSource source, StaffAdministration admin, InvitationProtection protection,
                                     UUID request, UUID station) throws Exception {
        run(source, admin, protection, request, station, null, false, null, Browser.JOURNAL);
    }

    private enum Browser { NONE, RECONCILIATION, JOURNAL, COUNT, OPENING, CLOSING, CLOSING_READ, HOLDER, HOLDER_READ }

    public static void verifyClosing(DataSource source, StaffAdministration admin, InvitationProtection protection,
                                     UUID request, UUID station, boolean canClose) throws Exception {
        run(source, admin, protection, request, station, null, false, null,
                canClose ? Browser.CLOSING : Browser.CLOSING_READ);
    }

    public static void verifyHolder(DataSource source, StaffAdministration admin, InvitationProtection protection,
                                     UUID request, UUID station, boolean canClose) throws Exception {
        run(source, admin, protection, request, station, null, false, null,
                canClose ? Browser.HOLDER : Browser.HOLDER_READ);
    }

    public static void verifyOpening(DataSource source, StaffAdministration admin, InvitationProtection protection,
                                     UUID request, UUID station) throws Exception {
        run(source, admin, protection, request, station, null, false, null, Browser.OPENING);
    }

    public static void verifyCount(DataSource source, StaffAdministration admin, InvitationProtection protection,
                                   UUID request, UUID station) throws Exception {
        run(source, admin, protection, request, station, null, false, null, Browser.COUNT);
    }

    private static void run(DataSource source, StaffAdministration admin, InvitationProtection protection,
                            UUID request, UUID station, RemittanceIssuerFixture.Scenario scenario,
                            boolean race, RemittanceIssuerFixture.ShiftScenario shift, Browser browser) throws Exception {
        boolean browserOnly = browser != Browser.NONE;
        var jdbc = new JdbcTemplate(source);
        requireTaskC(source, admin, request);
        var invitations = new JdbcWorkforceCommands(source, admin, protection, () -> true);
        var commands = shift == null ? JdbcWorkforceCommands.forRemittance(source, admin, protection)
                : JdbcWorkforceCommands.forCashierShift(source, admin, protection);
        var assignments = shift == null ? JdbcWorkforceSiteAssignments.forRemittance(source)
                : JdbcWorkforceSiteAssignments.forCashierShift(source);
        String nativeEmail = "courier-" + randomUUID() + "@example.invalid";
        String staffEmail = "cashier-" + randomUUID() + "@example.invalid";
        String nativePassword = PostgresTestcontainersSupport.password();
        String staffPassword = PostgresTestcontainersSupport.password();
        var courier = browserOnly ? null : activate(source, protection, invitations, request, nativeEmail, nativePassword, WorkforceCommands.Purpose.COURIER);
        var cashier = activate(source, protection, invitations, request, staffEmail, staffPassword, WorkforceCommands.Purpose.FINANCE);
        String managerEmail = "manager-" + randomUUID() + "@example.invalid";
        String managerPassword = PostgresTestcontainersSupport.password();
        var manager = shift == null && browser != Browser.COUNT && browser != Browser.OPENING ? null : activate(source, protection, invitations, request, managerEmail,
                managerPassword, WorkforceCommands.Purpose.OPERATIONS);
        var grants = new ArrayList<Grant>();
        var start = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var end = start.plusSeconds(300);
        try {
            if (browser == Browser.RECONCILIATION) {
                com.elogistic.backend.identity.internal.web.CashierJournalPostgresCases.verifyReconciliation(
                        source, protection, cashier, staffEmail, staffPassword);
                return;
            }
            for (var actor : browserOnly ? List.of(cashier) : manager == null ? List.of(courier, cashier) : List.of(courier, cashier, manager)) {
                long version = 2;
                var permissions = actor.equals(courier)
                        ? List.of("SITE_READ", "COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT")
                        : actor.equals(manager) ? List.of("SITE_READ", "COD_CASHIER_ASSIGN")
                        : browser == Browser.CLOSING || browser == Browser.HOLDER ? List.of("COD_CASHIER_READ", "COD_CASHIER_CLOSE")
                        : browser == Browser.CLOSING_READ || browser == Browser.HOLDER_READ ? List.of("COD_CASHIER_READ")
                        : browser == Browser.COUNT ? List.of("COD_CASHIER_READ", "COD_CASHIER_COUNT")
                        : browser == Browser.JOURNAL ? List.of("COD_CASHIER_READ") : List.of("COD_CASHIER_READ", "COD_CASHIER_COUNT", "COD_CASHIER_CLOSE");
                for (String permission : permissions) {
                    var input = new WorkforceCommands.ScopeMutation(actor, version, "GRANT_SITE", station,
                            null, permission, start, end, "Isolated FIN-03 verification");
                    var grant = admin.execute(request, actor, context -> {
                        var plan = commands.prepareScope(context, randomUUID(), input);
                        assignments.grant(grantAccess(context, plan), new GrantInput(station, permission, start, end));
                        return new Grant(actor, plan.assignmentId(), permission);
                    });
                    grants.add(grant);
                    version++;
                }
            }
            if (browser == Browser.CLOSING || browser == Browser.CLOSING_READ) {
                com.elogistic.backend.identity.internal.web.CashierJournalPostgresCases.verifyClosing(
                        source, protection, station, cashier, staffEmail, staffPassword, browser == Browser.CLOSING);
                return;
            }
            if (browser == Browser.HOLDER || browser == Browser.HOLDER_READ) {
                com.elogistic.backend.identity.internal.web.CashierJournalPostgresCases.verifyHolder(
                        source, protection, station, cashier, staffEmail, staffPassword, browser == Browser.HOLDER);
                return;
            }
            if (browser == Browser.OPENING) {
                com.elogistic.backend.identity.internal.web.CashierJournalPostgresCases.verifyOpening(
                        source, protection, station, cashier, manager, staffEmail, staffPassword, start, end, true);
                return;
            }
            if (browser == Browser.COUNT) {
                // Same two finite grants as the existing count scenario. No CLOSE, so even current is denied.
                com.elogistic.backend.identity.internal.web.CashierJournalPostgresCases.verifyOpening(
                        source, protection, station, cashier, manager, staffEmail, staffPassword, start, end, false);
                com.elogistic.backend.identity.internal.web.CashierJournalPostgresCases.verifyCount(
                        source, protection, station, cashier, manager, staffEmail, staffPassword, start, end);
                return;
            }
            if (browser == Browser.JOURNAL) {
                com.elogistic.backend.identity.internal.web.CashierJournalPostgresCases.verify(
                        source, protection, station, cashier, staffEmail, staffPassword);
                return;
            }
            try (var n = login(source, IdentitySessionStorage.COURIER, nativeEmail, nativePassword);
                 var f = login(source, IdentitySessionStorage.FINANCE, staffEmail, staffPassword)) {
                if (!courier.equals(n.access().accountId()) || !cashier.equals(f.access().accountId()))
                    throw new IllegalStateException("ACTOR_MISMATCH");
                if (shift != null) {
                    try (var ops = login(source, IdentitySessionStorage.OPS, managerEmail, managerPassword)) {
                        assertEquals(manager, ops.access().accountId());
                        RemittanceIssuerFixture.verifyShift(source, ops.access(), f.access(), station, shift);
                    }
                    return;
                }
                if (!race) {
                    RemittanceIssuerFixture.verify(source, n.access(), f.access(), station, scenario);
                    return;
                }
                class Withdrawal {
                    RemittanceRevocationChecks.Revoke of(String permission) {
                        var grant = grants.stream().filter(g -> g.account().equals(cashier)
                                && permission.equals(g.permission())).findFirst().orElseThrow();
                        return staged -> {
                            admin.execute(request, cashier, context -> {
                                var input = new WorkforceCommands.ScopeMutation(cashier, 1, "REVOKE_SITE",
                                        null, grant.id(), null, null, null, "Concurrent FIN-03 revocation");
                                var plan = commands.prepareScope(context, randomUUID(), input);
                                var receipt = assignments.revoke(grantAccess(context, plan), 1);
                                staged.run();
                                return receipt;
                            });
                            // The worker joins before the next scenario or finally block.
                            grants.remove(grant);
                        };
                    }
                }
                var withdrawal = new Withdrawal();
                RemittanceIssuerFixture.verify(source, n.access(), f.access(), station, session ->
                        RemittanceRevocationChecks.countFirst(session, withdrawal.of("COD_CASHIER_COUNT")));
                try (var fresh = login(source, IdentitySessionStorage.FINANCE, staffEmail, staffPassword)) {
                    RemittanceIssuerFixture.verify(source, n.access(), fresh.access(), station, session -> {
                        RemittanceRevocationChecks.assertFresh(session, Action.COUNT);
                        RemittanceRevocationChecks.revokeFirst(session, withdrawal.of("COD_CASHIER_CLOSE"));
                    });
                }
                try (var last = login(source, IdentitySessionStorage.FINANCE, staffEmail, staffPassword)) {
                    RemittanceIssuerFixture.verify(source, n.access(), last.access(), station, session ->
                            RemittanceRevocationChecks.assertFresh(session, Action.COUNT, Action.CLOSE));
                }
            }
        } finally {
            var failures = new ArrayList<RuntimeException>();
            for (var grant : grants.reversed()) {
                try {
                    admin.execute(request, grant.account(), context -> {
                        var input = new WorkforceCommands.ScopeMutation(grant.account(), 1, "REVOKE_SITE",
                                null, grant.id(), null, null, null, "Isolated FIN-03 cleanup");
                        var plan = commands.prepareScope(context, randomUUID(), input);
                        return assignments.revoke(grantAccess(context, plan), 1);
                    });
                } catch (RuntimeException failure) { failures.add(failure); }
            }
            if (!failures.isEmpty() || !Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT NOT EXISTS (SELECT FROM dispatch.operational_site_assignment
                        WHERE account_id IN (?,?,?) AND state='ACTIVE')
                       AND NOT EXISTS (SELECT FROM identity.auth_session
                        WHERE account_id IN (?,?,?) AND revoked_at IS NULL)
                    """, Boolean.class, courier, cashier, manager, courier, cashier, manager)))
                throw new IllegalStateException("FIN03_FIXTURE_CLEANUP_FAILED");
        }
    }

    private static IdentitySessionCommands.Result login(DataSource source, IdentitySessionStorage storage,
                                                         String email, String password) {
        var sessions = IdentitySessions.staff(new JdbcIdentitySessionStore(source, storage),
                new ProtectedSessionCredentials(), (op, req, session, present) -> {}, Clock.systemUTC());
        return sessions.loginIdentity(new IdentitySessionCommands.Login(email, password, randomUUID()));
    }

    private static UUID activate(DataSource source, InvitationProtection protection, JdbcWorkforceCommands invitations,
                                 UUID request, String email, String password, WorkforceCommands.Purpose purpose) throws Exception {
        boolean courier = purpose == WorkforceCommands.Purpose.COURIER;
        var account = invitations.invite(request, randomUUID(), new WorkforceCommands.Invitation(
                "Synthetic FIN-03 Staff", email, purpose, "Isolated verification")).targetId();
        var policy = new JdbcInvitationOutbox.Policy(3, Duration.ofSeconds(30), Duration.ofSeconds(2));
        var clock = Clock.systemUTC();
        var outbox = courier ? JdbcInvitationOutbox.courier(source, protection, policy, clock)
                : purpose == WorkforceCommands.Purpose.OPERATIONS ? JdbcInvitationOutbox.operations(source, protection, policy, clock)
                : JdbcInvitationOutbox.finance(source, protection, policy, clock);
        var lease = outbox.claim().orElseThrow();
        byte[] token;
        UUID proof;
        try (var message = outbox.open(lease)) {
            if (!email.equals(message.destination())) throw new IllegalStateException("UNEXPECTED_TEST_INVITATION");
            token = message.token().clone();
            proof = message.proofId();
        }
        try {
            outbox.complete(lease, JdbcInvitationOutbox.Outcome.SENT);
            var activation = courier ? JdbcStaffInvitationActivation.courier(source, protection, clock)
                    : purpose == WorkforceCommands.Purpose.OPERATIONS ? new JdbcStaffInvitationActivation(source, protection, clock, true)
                    : JdbcStaffInvitationActivation.finance(source, protection, clock);
            activation.accept(proof, token, password, randomUUID(), randomUUID());
        } finally { Arrays.fill(token, (byte) 0); }
        return account;
    }
}
