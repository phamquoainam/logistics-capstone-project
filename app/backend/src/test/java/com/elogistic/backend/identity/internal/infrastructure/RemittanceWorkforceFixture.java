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

/** Isolated Task C TEST only. Caller owns the database, SYSTEM admission and receiving Station. */
public final class RemittanceWorkforceFixture {
    private RemittanceWorkforceFixture() {}
    private record Grant(UUID account, UUID id, String permission) {}

    public static void verify(DataSource source, StaffAdministration admin, InvitationProtection protection,
                              UUID request, UUID station, RemittanceIssuerFixture.Scenario scenario) throws Exception {
        run(source, admin, protection, request, station, Objects.requireNonNull(scenario), false);
    }

    /** Run separately from a Finance scenario. Owns only the isolated actors it creates. */
    public static void verifyCashierRevocation(DataSource source, StaffAdministration admin,
                                                InvitationProtection protection, UUID request, UUID station)
            throws Exception {
        run(source, admin, protection, request, station, session -> {}, true);
    }

    private static void run(DataSource source, StaffAdministration admin, InvitationProtection protection,
                            UUID request, UUID station, RemittanceIssuerFixture.Scenario scenario,
                            boolean race) throws Exception {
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
        var invitations = new JdbcWorkforceCommands(source, admin, protection, () -> true);
        var commands = JdbcWorkforceCommands.forRemittance(source, admin, protection);
        var assignments = JdbcWorkforceSiteAssignments.forRemittance(source);
        String nativeEmail = "courier-" + randomUUID() + "@example.invalid";
        String staffEmail = "cashier-" + randomUUID() + "@example.invalid";
        String nativePassword = PostgresTestcontainersSupport.password();
        String staffPassword = PostgresTestcontainersSupport.password();
        var courier = activate(source, protection, invitations, request, nativeEmail, nativePassword, true);
        var cashier = activate(source, protection, invitations, request, staffEmail, staffPassword, false);
        var grants = new ArrayList<Grant>();
        var start = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var end = start.plusSeconds(300);
        try {
            for (var actor : List.of(courier, cashier)) {
                long version = 2;
                var permissions = actor.equals(courier)
                        ? List.of("SITE_READ", "COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT")
                        : List.of("COD_CASHIER_READ", "COD_CASHIER_COUNT", "COD_CASHIER_CLOSE");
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
            try (var n = login(source, IdentitySessionStorage.COURIER, nativeEmail, nativePassword);
                 var f = login(source, IdentitySessionStorage.FINANCE, staffEmail, staffPassword)) {
                if (!courier.equals(n.access().accountId()) || !cashier.equals(f.access().accountId()))
                    throw new IllegalStateException("ACTOR_MISMATCH");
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
                        WHERE account_id IN (?,?) AND state='ACTIVE')
                       AND NOT EXISTS (SELECT FROM identity.auth_session
                        WHERE account_id IN (?,?) AND revoked_at IS NULL)
                    """, Boolean.class, courier, cashier, courier, cashier)))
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
                                 UUID request, String email, String password, boolean courier) throws Exception {
        var purpose = courier ? WorkforceCommands.Purpose.COURIER : WorkforceCommands.Purpose.FINANCE;
        var account = invitations.invite(request, randomUUID(), new WorkforceCommands.Invitation(
                "Synthetic FIN-03 Staff", email, purpose, "Isolated verification")).targetId();
        var policy = new JdbcInvitationOutbox.Policy(3, Duration.ofSeconds(30), Duration.ofSeconds(2));
        var clock = Clock.systemUTC();
        var outbox = courier ? JdbcInvitationOutbox.courier(source, protection, policy, clock)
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
                    : JdbcStaffInvitationActivation.finance(source, protection, clock);
            activation.accept(proof, token, password, randomUUID(), randomUUID());
        } finally { Arrays.fill(token, (byte) 0); }
        return account;
    }
}
