package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.*;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.*;
import com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.Session;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Run inside RemittanceIssuerFixture with real PostgreSQL and signed Courier and FINANCE sessions. */
public final class CodCaseProofChecks {
    private CodCaseProofChecks() {}

    public static void verify(Session session) throws Exception {
        var realm = new JdbcTemplate(session.source()).queryForObject("SELECT identity.workforce_realm('TEST')", UUID.class);
        var org = randomUUID();
        var key = randomUUID();
        var caseId = randomUUID();
        var start = Instant.now().minusSeconds(5);
        var end = start.plusSeconds(180);
        for (var action : Action.values()) {
            boolean courier = action == Action.COD_CORRECTION_COURIER;
            boolean station = courier || action == Action.COD_CORRECTION_CASHIER;
            var actor = courier ? session.courier() : session.cashier();
            var scope = station ? session.station() : org;
            var other = courier ? session.cashier() : session.courier();
            var parties = station ? List.of(other) : List.of(other, randomUUID(), randomUUID());
            var originals = new HashMap<UUID,UUID>();
            originals.put(actor, randomUUID());
            parties.forEach(id -> originals.put(id, randomUUID()));
            var read = new Duty(randomUUID(), 1, realm, org, actor, start, end,
                    Set.of(Permission.COD_RECONCILIATION_READ), false);
            for (var operation : Operation.values()) {
                if (!station && operation == Operation.PREVIEW) continue;
                var binding = new Binding(action, operation, scope, caseId, 3, operation == Operation.PREVIEW ? null : key);
                var assignment = new Assignment(actor, randomUUID(), 2, binding);
                var duty = new CaseDuty(realm, assignment, start, end, Set.copyOf(parties));
                var issuer = new IsolatedReconciliationIssuer(session.source(), originals);
                if (!station) issuer.append(read);
                assertThrows(SecurityException.class, () -> issuer.issueCase(session, binding, p -> fail("no duty")));
                issuer.assignCase(duty);
                assertThrows(SecurityException.class, () -> issuer.assignCase(duty));
                assertThrows(SecurityException.class, () -> issuer.revokeCase(assignment.assignmentId(), 1));
                var otherScope = new Binding(action, operation, randomUUID(), caseId, 3, binding.originalKey());
                var otherRevision = new Binding(action, operation, scope, caseId, 4, binding.originalKey());
                var otherCase = new Binding(action, operation, scope, randomUUID(), 3, binding.originalKey());
                for (var wrong : List.of(otherScope, otherRevision, otherCase))
                    assertThrows(SecurityException.class, () -> issuer.issueCase(session, wrong, p -> fail("cross case")));
                if (operation != Operation.PREVIEW) {
                    var changedKey = new Binding(action, operation, scope, caseId, 3, randomUUID());
                    var swapped = operation == Operation.RECEIPT ? Operation.CONFIRM : Operation.RECEIPT;
                    var changedOperation = new Binding(action, swapped, scope, caseId, 3, key);
                    for (var wrong : List.of(changedKey, changedOperation))
                        assertThrows(SecurityException.class, () -> issuer.issueCase(session, wrong, p -> fail("wrong key or operation")));
                }
                assertThrows(SecurityException.class, () -> issuer.issueCase(session, binding, p -> true));
                assertThrows(SecurityException.class, () -> issuer.issueCase(session, binding, p -> {
                    p.requireDistinct(resource(session), binding, parties.subList(1, parties.size()));
                    return true;
                }));
                assertThrows(SecurityException.class, () -> issuer.issueCase(session, binding, p -> {
                    p.requireDistinct(resource(session), binding, parties);
                    assertThrows(SecurityException.class, () -> p.requireCurrent(new Object(), binding));
                    return true;
                }));
                var escaped = issuer.issueCase(session, binding, proof -> {
                    var tx = resource(session);
                    assertEquals(assignment, proof.requireCurrent(tx, binding));
                    CompletableFuture.runAsync(() -> assertThrows(SecurityException.class,
                            () -> proof.requireCurrent(tx, binding))).join();
                    proof.requireDistinct(tx, binding, parties);
                    return proof;
                });
                assertThrows(SecurityException.class, () -> escaped.requireCurrent(null, binding));
                issuer.revokeCase(assignment.assignmentId(), 2);
                assertThrows(SecurityException.class, () -> issuer.issueCase(session, binding, p -> fail("revoked")));
            }

            var receipt = new Binding(action, Operation.RECEIPT, scope, caseId, 3, key);
            for (String mode : List.of("wrong_actor", "alias", "missing", "expired", "revoke", "last_revoke",
                    "withdraw", "last_withdraw", "other_permission", "no_read")) {
                if (station && mode.equals("no_read")) continue;
                var people = new HashMap<>(originals);
                if (mode.equals("alias")) people.put(other, originals.get(actor));
                if (mode.equals("missing")) people.remove(other);
                var issuer = new IsolatedReconciliationIssuer(session.source(), people);
                if (!station && !mode.equals("no_read")) issuer.append(read);
                var granted = mode.equals("other_permission") ? new Binding(
                        switch (action) {
                            case COD_CONTROL_RECORD -> Action.COD_DISCREPANCY_RESOLVE;
                            case COD_DISCREPANCY_RESOLVE -> Action.COD_CONTROL_RECORD;
                            case COD_CORRECTION_COURIER -> Action.COD_CORRECTION_CASHIER;
                            case COD_CORRECTION_CASHIER -> Action.COD_CORRECTION_COURIER;
                        }, Operation.RECEIPT, scope, caseId, 3, key) : receipt;
                var id = randomUUID();
                var assignment = new Assignment(mode.equals("wrong_actor") ? other : actor, id, 1, granted);
                issuer.assignCase(new CaseDuty(realm, assignment, start, mode.equals("expired") ? start.plusMillis(1) : end,
                        Set.copyOf(parties)));
                var status = new AtomicInteger(-1);
                assertThrows(SecurityException.class, () -> issuer.issueCase(session, receipt, p -> {
                    p.requireDistinct(resource(session), receipt, parties);
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        public int getOrder() { return mode.startsWith("last_") ? Integer.MAX_VALUE : Integer.MIN_VALUE; }
                        public void beforeCommit(boolean ignored) {
                            if (mode.endsWith("revoke")) issuer.revokeCase(id, 1);
                            else if (mode.endsWith("withdraw")) issuer.withdrawPerson(other);
                            else fail("unexpected admission " + mode);
                        }
                        public void afterCompletion(int result) { status.set(result); }
                    });
                    return true;
                }), action + " " + mode);
                if (mode.endsWith("revoke") || mode.endsWith("withdraw"))
                    assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, status.get());
                else assertEquals(-1, status.get());
            }
        }
    }

    /** Called from a signed Courier request before entering a transaction. */
    public static void verifyPreview(Session session, RemittanceWorkflow workflow, StaffRequestContext.Request current) {
        var source = session.source();
        var realm = new JdbcTemplate(source).queryForObject("SELECT identity.workforce_realm('TEST')", UUID.class);
        var actor = session.courier();
        var other = session.cashier();
        var binding = new Binding(Action.COD_CORRECTION_COURIER, Operation.PREVIEW, session.station(), randomUUID(), 1, null);
        var assigned = new Assignment(actor, randomUUID(), 1, binding);
        var now = Instant.now();
        var duty = new CaseDuty(realm, assigned, now.minusSeconds(5), now.plusSeconds(120), Set.of(other));
        var issuer = new IsolatedReconciliationIssuer(source, Map.of(actor, randomUUID(), other, randomUUID()));
        assertThrows(SecurityException.class, () -> issuer.issueCourierPreview(workflow, current, binding, p -> fail()));
        issuer.assignCase(duty);
        var foreign = new StaffRequestContext.Request(randomUUID(), current.encodedAccess());
        assertThrows(IdentityCommandFailure.class, () -> issuer.issueCourierPreview(workflow, foreign, binding, p -> fail()));
        for (var wrong : List.of(
                new Binding(binding.action(), Operation.CONFIRM, session.station(), binding.caseId(), 1, randomUUID()),
                new Binding(Action.COD_CORRECTION_CASHIER, Operation.PREVIEW, session.station(), binding.caseId(), 1, null),
                new Binding(binding.action(), Operation.PREVIEW, session.station(), binding.caseId(), 2, null)))
            assertThrows(SecurityException.class, () -> issuer.issueCourierPreview(workflow, current, wrong, p -> fail()));
        assertThrows(SecurityException.class, () -> issuer.issueCourierPreview(workflow, current, binding, p -> true));
        var proof = issuer.issueCourierPreview(workflow, current, binding, p -> {
            assertEquals(assigned, p.requireCurrent(resource(session), binding));
            p.requireDistinct(resource(session), binding, List.of(other));
            assertThrows(SecurityException.class, () -> issuer.issueCourierPreview(workflow, current, binding, nested -> fail()));
            return p;
        });
        assertThrows(SecurityException.class, () -> proof.requireCurrent(null, binding));
        var status = new AtomicInteger(-1);
        assertThrows(SecurityException.class, () -> issuer.issueCourierPreview(workflow, current, binding, p -> {
            p.requireDistinct(resource(session), binding, List.of(other));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                public int getOrder() { return Integer.MIN_VALUE; }
                public void beforeCommit(boolean ignored) { issuer.revokeCase(assigned.assignmentId(), 1); }
                public void afterCompletion(int result) { status.set(result); }
            });
            return true;
        }));
        assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, status.get());
        assertThrows(SecurityException.class, () -> issuer.issueCourierPreview(workflow, current, binding, p -> fail()));
    }

    private static Object resource(Session session) {
        return Objects.requireNonNull(TransactionSynchronizationManager.getResource(session.source()));
    }
}
