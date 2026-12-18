package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.CodSettlementAccess.*;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.SettlementDuty;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.SettlementPermission;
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
}
