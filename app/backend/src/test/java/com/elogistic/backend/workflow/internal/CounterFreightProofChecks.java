package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CounterIntakeReview.Selection;
import com.elogistic.backend.dispatch.api.CounterIntakeReview.Verification;
import com.elogistic.backend.finance.api.CounterFeeReceipts;
import com.elogistic.backend.finance.api.CounterFeeReceipts.CommittedCash;
import com.elogistic.backend.finance.api.CounterFreightPayments;
import com.elogistic.backend.finance.api.CounterFreightPayments.Command;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.orders.api.CounterBookingReads;
import com.elogistic.backend.orders.api.CounterBookingReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.pricing.api.CounterQuoteReads;
import com.elogistic.backend.workflow.internal.IsolatedCounterFreightIssuer.*;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated PG18 OPS admission and Network. Document providers are contract doubles, never Finance evidence. */
public final class CounterFreightProofChecks {
    private CounterFreightProofChecks() {}

    public interface Session {
        CommittedCash execute(Function<Context, CommittedCash> operation) throws Exception;
    }

    public static void verify(DataSource source, OperationalStaffAdmission identity, Session session,
                              UUID actor, UUID station) throws Exception {
        var site = new Revision(station, 1);
        var txn = new Revision(randomUUID(), 2);
        var cash = new Command(randomUUID(), randomUUID(), 53000);
        var selected = new Selection(txn, new Station(site), actor, cash.originalKey());
        var at = Instant.now().minusSeconds(10);
        var until = at.plusSeconds(120);
        var proof = new Verification(selected, true, true, at);
        var quote = randomUUID();
        var shipment = randomUUID();
        var paid = new CommittedCash(randomUUID(), cash.originalKey(), txn.id(), txn.version(), station,
                Optional.empty(), quote, shipment, 53000, at.plusSeconds(3));
        var writes = new AtomicInteger();
        var reads = new AtomicInteger();
        class Fixture {
            Object resource() { return TransactionSynchronizationManager.getResource(source); }
            final CounterBookingReads orders = (access, scope) -> {
                access.requireBooking(resource(), scope);
                return new Booking(scope, quote, shipment, 53000, true, true,
                        at.plusSeconds(2), List.of(new Binding(randomUUID(), shipment)));
            };
            final CounterQuoteReads pricing = (access, id) -> {
                access.requireQuote(resource(), id);
                return new CounterQuoteReads.Consumed(txn.id(), txn.version(), station, Optional.empty(),
                        quote, shipment, 53000, at.plusSeconds(1), at.plusSeconds(4));
            };
            final CounterFeeReceipts receipts = (access, id, version, key) -> {
                access.requireReceipt(resource(), id, version, key);
                reads.incrementAndGet();
                return paid;
            };
            final CounterFreightPayments writer = (access, command) -> {
                writes.incrementAndGet();
                assertEquals(new CounterFreightPayments.Binding(actor, txn.id(), txn.version(), station,
                        quote, shipment, 53000), access.requireCurrent(resource(), command));
                return paid;
            };
            IsolatedCounterFreightIssuer issuer(Duty duty) {
                return new IsolatedCounterFreightIssuer(source, identity, duty, proof, cash);
            }
            CommittedCash collect(IsolatedCounterFreightIssuer issuer) throws Exception {
                return session.execute(ctx -> issuer.collect(ctx, cash, orders, pricing, receipts, writer));
            }
            CommittedCash recover(IsolatedCounterFreightIssuer issuer) throws Exception {
                return session.execute(ctx -> issuer.recover(ctx, cash, orders, pricing, receipts));
            }
        }
        var f = new Fixture();
        var clerk = Role.CLERK;
        var valid = new Duty(actor, clerk, site, txn, true, true, at, until);
        for (var bad : List.of(
                new Duty(actor, clerk, site, txn, true, false, at, until),
                new Duty(actor, clerk, site, txn, false, true, at, until),
                new Duty(actor, clerk, site, txn, true, true, at, at.plusSeconds(1)),
                new Duty(actor, clerk, site, txn, true, true, at, Instant.MAX),
                new Duty(actor, clerk, new Revision(randomUUID(), 1), txn, true, true, at, until),
                new Duty(actor, clerk, site, new Revision(txn.id(), 1), true, true, at, until),
                new Duty(randomUUID(), clerk, site, txn, true, true, at, until))) {
            assertThrows(SecurityException.class, () -> f.collect(f.issuer(bad)));
        }
        // A signed-in staff member must not recover a receipt against a post-booking verification.
        var invalid = new IsolatedCounterFreightIssuer(source, identity, valid,
                new Verification(selected, true, true, at.plusSeconds(3)), cash);
        assertThrows(SecurityException.class, () -> f.recover(invalid));
        assertEquals(0, reads.get());
        var issuer = f.issuer(valid);
        assertEquals(0, writes.get());
        assertSame(paid, f.collect(issuer));
        assertThrows(IllegalStateException.class, () -> f.collect(issuer));
        assertThrows(IllegalStateException.class, () -> session.execute(ctx -> issuer.recover(ctx,
                new Command(randomUUID(), cash.originalKey(), 53000), f.orders, f.pricing, f.receipts)));
        assertSame(paid, f.recover(issuer));
        issuer.withdraw();
        assertThrows(SecurityException.class, () -> f.recover(issuer));
        assertEquals(1, writes.get());
        assertEquals(1, reads.get());

        var late = f.issuer(new Duty(actor, Role.CASHIER, site, txn, true, true, at, until));
        var completion = new AtomicInteger(-1);
        assertThrows(SecurityException.class, () -> session.execute(ctx -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { late.withdraw(); }
                @Override public void afterCompletion(int status) { completion.set(status); }
            });
            return late.collect(ctx, cash, f.orders, f.pricing, f.receipts, f.writer);
        }));
        assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, completion.get());
        assertEquals(2, writes.get());
    }
}
