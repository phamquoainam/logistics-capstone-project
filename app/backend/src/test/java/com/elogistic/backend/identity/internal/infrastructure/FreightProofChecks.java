package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess.*;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.FreightDuty;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.FreightPermission;
import com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.Session;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

public final class FreightProofChecks {
    private FreightProofChecks() {}

    public static void verify(Session session) throws Exception {
        var db = new JdbcTemplate(session.source());
        var realm = db.queryForObject("SELECT identity.workforce_realm('TEST')", UUID.class);
        var now = db.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class).toInstant();
        var people = Map.of(session.cashier(), randomUUID(), session.courier(), randomUUID());
        for (var action : Action.values()) {
            var key = action == Action.PREVIEW ? null : randomUUID();
            var op = new Binding(randomUUID(), randomUUID(), randomUUID(), action, key);
            var duty = new Assignment(session.cashier(), randomUUID(), 2, op);
            var permissions = EnumSet.of(FreightPermission.FREIGHT_ADJUSTMENT_READ);
            if (action == Action.APPROVE) permissions.add(FreightPermission.FREIGHT_ADJUSTMENT_APPROVE);
            var issuer = new IsolatedReconciliationIssuer(session.source(), people);
            var start = now.minusSeconds(3);
            var end = now.plusSeconds(120);
            if (action == Action.PREVIEW) {
                // Even with a live document duty this signed cashier has no V57 obligation grant.
                issuer.assignFreight(new FreightDuty(realm, duty, start, end, permissions));
                var denied = assertThrows(FinanceChargesAdmission.Failure.class,
                        () -> session.freight(issuer, op, p -> fail("cashier is not a charge reader")));
                assertEquals(FinanceChargesAdmission.Code.AUTHORITY_REQUIRED, denied.code());
                continue;
            }
            assertThrows(SecurityException.class, () -> session.freight(issuer, op, p -> fail("no duty")));
            assertThrows(SecurityException.class, () -> issuer.assignFreight(
                    new FreightDuty(randomUUID(), duty, start, end, permissions)));
            issuer.assignFreight(new FreightDuty(realm, duty, start, end, permissions));
            assertThrows(SecurityException.class, () -> issuer.revokeFreight(duty.assignmentId(), 1));
            assertThrows(SecurityException.class, () -> session.freight(issuer, op, p -> true));
            for (var other : List.of(new Binding(randomUUID(),op.shipment(),op.obligation(),action,key),
                    new Binding(op.organization(),randomUUID(),op.obligation(),action,key),
                    new Binding(op.organization(),op.shipment(),randomUUID(),action,key),
                    new Binding(op.organization(),op.shipment(),op.obligation(),
                            action == Action.RECEIPT ? Action.APPROVE : Action.RECEIPT,randomUUID()))) {
                assertThrows(SecurityException.class, () -> session.freight(issuer, other, p -> fail("drift")));
            }
            if (key != null) assertThrows(SecurityException.class, () -> session.freight(issuer,
                    new Binding(op.organization(),op.shipment(),op.obligation(),action,randomUUID()), p -> fail("key")));
            FreightAdjustmentAccess expired = session.freight(issuer, op, p -> {
                var holder = TransactionSynchronizationManager.getResource(session.source());
                assertEquals(duty, p.requireCurrent(holder, op));
                CompletableFuture.runAsync(() -> assertThrows(SecurityException.class,
                        () -> p.requireCurrent(holder, op))).join();
                assertEquals(duty, p.requireCurrent(holder, op));
                return p;
            });
            assertThrows(SecurityException.class, () -> expired.requireCurrent(null, op));
            issuer.revokeFreight(duty.assignmentId(), duty.version());
            assertThrows(SecurityException.class, () -> session.freight(issuer, op, p -> fail("revoked")));
            for (var mode : List.of("actor","expired","noRead","noApproval","resource","early","last")) {
                if (mode.equals("noApproval") && action != Action.APPROVE) continue;
                var candidate = new IsolatedReconciliationIssuer(session.source(), people);
                var grants = EnumSet.copyOf(permissions);
                if (mode.equals("noRead")) grants.remove(FreightPermission.FREIGHT_ADJUSTMENT_READ);
                if (mode.equals("noApproval")) grants.remove(FreightPermission.FREIGHT_ADJUSTMENT_APPROVE);
                candidate.assignFreight(new FreightDuty(realm, mode.equals("actor")
                        ? new Assignment(session.courier(),duty.assignmentId(),2,op) : duty, start,
                        mode.equals("expired") ? now : end, grants));
                var status = new AtomicInteger(-1);
                assertThrows(SecurityException.class, () -> session.freight(candidate, op, p -> {
                    var holder = TransactionSynchronizationManager.getResource(session.source());
                    assertEquals(duty,p.requireCurrent(holder,op));
                    if (mode.equals("resource")) {
                        assertThrows(SecurityException.class, () -> p.requireCurrent(new Object(),op));
                        return true;
                    }
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        public int getOrder() { return mode.equals("last") ? Integer.MAX_VALUE : Integer.MIN_VALUE; }
                        public void beforeCommit(boolean readOnly) {
                            if (!mode.equals("early") && !mode.equals("last")) fail(mode);
                            candidate.revokeFreight(duty.assignmentId(),duty.version());
                        }
                        public void afterCompletion(int result) { status.set(result); }
                    });
                    return true;
                }),mode);
                if (mode.equals("early") || mode.equals("last"))
                    assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, status.get());
            }
        }
    }
}
