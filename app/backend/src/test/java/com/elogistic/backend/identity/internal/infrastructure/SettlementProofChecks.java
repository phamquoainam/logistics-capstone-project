package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.CodSettlementAccess.*;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.SettlementDuty;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.SettlementPermission;
import com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.Session;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.PayoutRoster;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** With the signed FINANCE session from RemittanceIssuerFixture. No settlement or money movement. */
public final class SettlementProofChecks {
    private SettlementProofChecks() {}

    public static void verify(Session session) throws Exception {
        var realm = new JdbcTemplate(session.source()).queryForObject("SELECT identity.workforce_realm('TEST')", UUID.class);
        var org = randomUUID();
        var actor = session.cashier();
        var approver = session.courier();
        var other = randomUUID();
        var start = Instant.now().minusSeconds(3);
        var people = Map.of(actor, randomUUID(), approver, randomUUID(), other, randomUUID());
        verifyPlannedPayout(session, realm, start);
        for (var action : List.of(Action.PREPARE, Action.APPROVE))
            verifyPlannedCommand(session, realm, start, people, action);
        for (var action : Action.values()) {
            var op = new Operation(org, action, action == Action.READ ? null : randomUUID());
            var grants = EnumSet.of(SettlementPermission.COD_SETTLEMENT_READ);
            switch (action) {
                case PREPARE -> grants.add(SettlementPermission.COD_SETTLEMENT_PREPARE);
                case APPROVE -> grants.add(SettlementPermission.COD_SETTLEMENT_APPROVE);
                case PAYOUT -> grants.add(SettlementPermission.COD_PAYOUT_EXECUTE);
                case READ -> {}
            }
            var duty = new Assignment(actor, randomUUID(), 2, op);
            var issuer = new IsolatedReconciliationIssuer(session.source(), people);
            var assignment = new SettlementDuty(realm, duty, start, start.plusSeconds(150), grants);
            assertThrows(SecurityException.class, () -> session.settle(issuer, op, p -> fail("missing duty")));
            assertThrows(SecurityException.class, () -> issuer.assignSettlement(
                    new SettlementDuty(randomUUID(), duty, start, start.plusSeconds(150), grants)));
            issuer.assignSettlement(assignment);
            assertThrows(SecurityException.class, () -> issuer.revokeSettlement(duty.assignmentId(), 1));
            assertThrows(SecurityException.class, () -> session.settle(issuer, op, p -> true));
            var wrong = new Operation(randomUUID(), action, op.key());
            assertThrows(SecurityException.class, () -> session.settle(issuer, wrong, p -> fail("foreign")));
            if (action != Action.READ) assertThrows(SecurityException.class, () -> session.settle(issuer,
                    new Operation(org, action, randomUUID()), p -> fail("key drift")));
            for (int attempt = 0; attempt < 2; attempt++) {
                var escaped = session.settle(issuer, op, proof -> {
                    var resource = TransactionSynchronizationManager.getResource(session.source());
                    assertEquals(duty, proof.requireCurrent(resource, op));
                    CompletableFuture.runAsync(() -> assertThrows(SecurityException.class,
                            () -> proof.requireCurrent(resource, op))).join();
                    if (action == Action.PAYOUT) proof.requireDistinct(resource, op, approver);
                    return proof;
                });
                assertThrows(SecurityException.class, () -> escaped.requireCurrent(null, op));
            }
            issuer.revokeSettlement(duty.assignmentId(), 2);
            assertThrows(SecurityException.class, () -> session.settle(issuer, op, p -> fail("revoked")));
            for (var mode : List.of("no_read", "no_write", "foreign_actor", "expired", "wrong_resource",
                    "wrong_operation", "revoke", "last_revoke", "withdraw", "last_withdraw",
                    "missing_proof", "alias", "unknown", "changed_approver")) {
                if (action != Action.PAYOUT && Set.of("missing_proof","alias","unknown","changed_approver").contains(mode)) continue;
                if (action == Action.READ && mode.equals("no_write")) continue;
                var permissions = grants.clone();
                if (mode.equals("no_read")) permissions.remove(SettlementPermission.COD_SETTLEMENT_READ);
                if (mode.equals("no_write")) permissions.retainAll(Set.of(SettlementPermission.COD_SETTLEMENT_READ));
                var identities = new HashMap<>(people);
                if (mode.equals("alias")) identities.put(approver, people.get(actor));
                if (mode.equals("unknown")) identities.remove(approver);
                var candidate = new IsolatedReconciliationIssuer(session.source(), identities);
                candidate.assignSettlement(new SettlementDuty(realm, mode.equals("foreign_actor")
                        ? new Assignment(other, duty.assignmentId(), 2, op) : duty, start,
                        start.plusSeconds(mode.equals("expired") ? 1 : 150), permissions));
                var status = new AtomicInteger(-1);
                assertThrows(SecurityException.class, () -> session.settle(candidate, op, p -> {
                    var resource = TransactionSynchronizationManager.getResource(session.source());
                    assertEquals(duty, p.requireCurrent(resource, op));
                    if (mode.equals("wrong_resource")) assertThrows(SecurityException.class, () -> p.requireCurrent(new Object(), op));
                    if (mode.equals("wrong_operation")) assertThrows(SecurityException.class, () -> p.requireCurrent(resource, wrong));
                    if (action == Action.PAYOUT && !mode.equals("missing_proof")) {
                        p.requireDistinct(resource, op, approver);
                        if (mode.equals("changed_approver")) assertThrows(SecurityException.class,
                                () -> p.requireDistinct(resource, op, other));
                    }
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        public int getOrder() { return mode.startsWith("last_") ? Integer.MAX_VALUE : Integer.MIN_VALUE; }
                        public void beforeCommit(boolean readOnly) {
                            if (mode.endsWith("revoke")) candidate.revokeSettlement(duty.assignmentId(), 2);
                            else if (mode.endsWith("withdraw")) candidate.withdrawPerson(action == Action.PAYOUT ? approver : actor);
                            else fail("unexpected admission " + mode);
                        }
                        public void afterCompletion(int result) { status.set(result); }
                    });
                    return true;
                }), action + " " + mode);
                if (mode.endsWith("revoke") || mode.endsWith("withdraw"))
                    assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, status.get());
            }
        }
    }

    private static void verifyPlannedCommand(Session session, UUID realm, Instant start,
                                             Map<UUID, UUID> people, Action action) throws Exception {
        var actor = session.cashier();
        var id = randomUUID();
        var org = randomUUID();
        var end = start.plusSeconds(150);
        var op = new Operation(org, action, randomUUID());
        var otherKey = new Operation(org, action, randomUUID());
        var rights = Set.of(SettlementPermission.COD_SETTLEMENT_READ, action == Action.PREPARE
                ? SettlementPermission.COD_SETTLEMENT_PREPARE : SettlementPermission.COD_SETTLEMENT_APPROVE);
        var issuer = new IsolatedReconciliationIssuer(session.source(), people);
        for (var only : rights) assertThrows(SecurityException.class, () ->
                issuer.planSettlement(realm, org, actor, id, 2, action, start, end, Set.of(only)));
        assertThrows(SecurityException.class, () ->
                issuer.planSettlement(realm, org, actor, id, 2, action, start, Instant.MAX, rights));
        issuer.planSettlement(realm, org, actor, id, 2, action, start, end, rights);
        assertThrows(SecurityException.class, () ->
                issuer.planSettlement(realm, org, actor, id, 2, action, start, end.plusSeconds(1), rights));
        assertThrows(SecurityException.class, () -> issuer.revokeSettlement(id, 1));
        var other = action == Action.PREPARE ? Action.APPROVE : Action.PREPARE;
        for (var wrong : List.of(new Operation(org, other, randomUUID()), new Operation(randomUUID(), action, randomUUID()),
                new Operation(org, Action.READ, null), new Operation(org, Action.PAYOUT, randomUUID())))
            assertThrows(SecurityException.class, () -> session.settle(issuer, wrong, p -> fail("wrong scope")));

        var expected = new Assignment(actor, id, 2, op);
        // Losing the response after admission must never allow a new key.
        assertThrows(IllegalStateException.class, () -> session.settle(issuer, op, proof -> {
            assertEquals(expected, proof.requireCurrent(TransactionSynchronizationManager.getResource(session.source()), op));
            throw new IllegalStateException("unknown outcome");
        }));
        assertThrows(SecurityException.class, () -> session.settle(issuer, otherKey, p -> fail("replacement")));
        for (int i = 0; i < 2; i++)
            assertEquals(expected, session.settle(issuer, op, proof ->
                    proof.requireCurrent(TransactionSynchronizationManager.getResource(session.source()), op)));
        issuer.revokeSettlement(id, 2);
        assertThrows(SecurityException.class, () -> session.settle(issuer, op, p -> fail("revoked")));
        for (var mode : List.of("actor", "expired", "future", "revoked", "withdrawn", "commit")) {
            var candidate = new IsolatedReconciliationIssuer(session.source(), people);
            candidate.planSettlement(realm, org, mode.equals("actor") ? session.courier() : actor, id, 2, action,
                    mode.equals("future") ? start.plusSeconds(120) : start,
                    mode.equals("expired") ? start.plusSeconds(1) : end, rights);
            if (mode.equals("revoked")) candidate.revokeSettlement(id, 2);
            if (mode.equals("withdrawn")) candidate.withdrawPerson(actor);
            var status = new AtomicInteger(-1);
            assertThrows(SecurityException.class, () -> session.settle(candidate, op, proof -> {
                assertEquals("commit", mode);
                var result = proof.requireCurrent(TransactionSynchronizationManager.getResource(session.source()), op);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    public int getOrder() { return Integer.MIN_VALUE; }
                    public void beforeCommit(boolean readOnly) { candidate.revokeSettlement(id, 2); }
                    public void afterCompletion(int outcome) { status.set(outcome); }
                });
                return result;
            }), mode);
            if (mode.equals("commit")) assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, status.get());
        }
    }

    private static void verifyPlannedPayout(Session session, UUID realm, Instant start) throws Exception {
        var org = randomUUID();
        var reviewer = randomUUID();
        var alias = randomUUID();
        var approver = session.courier();
        var actor = session.cashier();
        var rights = Set.of(SettlementPermission.COD_SETTLEMENT_READ, SettlementPermission.COD_PAYOUT_EXECUTE);
        var r = new PayoutRoster(org, reviewer, alias, randomUUID(), randomUUID(), randomUUID(),
                randomUUID(), randomUUID(), actor, randomUUID(), 3);
        var people = new HashMap<UUID, UUID>();
        var roles = List.of(r.collector(), r.submitter(), r.cashier(), r.closer(), r.deductionApprover(), r.payer());
        roles.forEach(id -> people.put(id, randomUUID()));
        people.put(reviewer, randomUUID());
        people.put(alias, people.get(reviewer));
        people.put(approver, randomUUID());
        var tx = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(session.source()));
        var issuer = new IsolatedReconciliationIssuer(session.source(), people);
        for (var only : rights) assertThrows(SecurityException.class, () ->
                issuer.planPayout(realm, r, start, start.plusSeconds(150), Set.of(only)));
        issuer.planPayout(realm, r, start, start.plusSeconds(150), rights);
        assertThrows(SecurityException.class, () -> issuer.requirePayoutReview(new Object(), r, Optional.empty()));
        tx.executeWithoutResult(status -> issuer.requirePayoutReview(
                TransactionSynchronizationManager.getResource(session.source()), r, Optional.empty()));
        var operation = new Operation(org, Action.PAYOUT, randomUUID());
        var duty = new Assignment(actor, r.assignmentId(), r.version(), operation);
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(status ->
                issuer.requirePayoutReview(TransactionSynchronizationManager.getResource(session.source()), r, Optional.of(duty))));
        assertThrows(SecurityException.class, () -> session.settle(issuer,
                new Operation(randomUUID(), Action.PAYOUT, randomUUID()), proof -> fail("wrong organization")));
        for (int attempt = 0; attempt < 2; attempt++) {
            session.settle(issuer, operation, proof -> {
                var resource = TransactionSynchronizationManager.getResource(session.source());
                assertEquals(duty, proof.requireCurrent(resource, operation));
                proof.requireDistinct(resource, operation, approver);
                issuer.requirePayoutReview(resource, r, Optional.of(duty));
                return true;
            });
        }
        assertThrows(SecurityException.class, () -> session.settle(issuer,
                new Operation(org, Action.PAYOUT, randomUUID()), proof -> fail("rebound key")));
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(status ->
                issuer.requirePayoutReview(TransactionSynchronizationManager.getResource(session.source()), r,
                        Optional.of(new Assignment(actor, r.assignmentId(), 4, operation)))));
        issuer.revokeSettlement(r.assignmentId(), r.version());
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(status ->
                issuer.requirePayoutReview(TransactionSynchronizationManager.getResource(session.source()), r, Optional.of(duty))));
        for (var id : roles) {
            var collision = new HashMap<>(people);
            collision.put(id, people.get(alias));
            var rejected = new IsolatedReconciliationIssuer(session.source(), collision);
            rejected.planPayout(realm, r, start, start.plusSeconds(150), rights);
            assertThrows(SecurityException.class, () -> tx.executeWithoutResult(status ->
                    rejected.requirePayoutReview(TransactionSynchronizationManager.getResource(session.source()), r, Optional.empty())));
        }
        for (var mode : List.of("different", "unknown", "withdraw", "revoke", "expired", "resource")) {
            var ids = new HashMap<>(people);
            if (mode.equals("different")) ids.put(alias, randomUUID());
            if (mode.equals("unknown")) ids.remove(reviewer);
            var candidate = new IsolatedReconciliationIssuer(session.source(), ids);
            candidate.planPayout(realm, r, start, start.plusSeconds(mode.equals("expired") ? 1 : 150), rights);
            var outcome = new AtomicInteger(-1);
            assertThrows(SecurityException.class, () -> tx.executeWithoutResult(status -> {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    public void afterCompletion(int result) { outcome.set(result); }
                });
                candidate.requirePayoutReview(mode.equals("resource") ? new Object()
                        : TransactionSynchronizationManager.getResource(session.source()), r, Optional.empty());
                if (mode.equals("withdraw")) candidate.withdrawPerson(alias);
                if (mode.equals("revoke")) candidate.revokeSettlement(r.assignmentId(), r.version());
            }), mode);
            assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, outcome.get(), mode);
        }
    }
}
