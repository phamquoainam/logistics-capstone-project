package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CounterFeeReceipts.CommittedCash;
import com.elogistic.backend.finance.api.CounterFreightPayments.Binding;
import com.elogistic.backend.finance.api.CounterFreightPayments.Command;
import com.elogistic.backend.finance.internal.domain.SimulatedFreightEntries.Obligation;
import com.elogistic.backend.finance.internal.domain.SimulatedFreightEntries.RefundApproval;
import com.elogistic.backend.finance.internal.infrastructure.JdbcSimulatedFreightRefunds.Decision;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Adapter tests only. No runtime grant, paid cancellation or genuine issuer implied. */
class JdbcSimulatedFreightRefundsTests {
    private final JdbcDataSource source = new JdbcDataSource();
    private final UUID key = randomUUID(), executor = randomUUID();
    private final Obligation due = new Obligation(randomUUID(),randomUUID(),randomUUID(),53000);
    private final Binding binding = new Binding(randomUUID(),randomUUID(),1,randomUUID(),due.quote(),due.shipment(),53000);
    private final Command payment = new Command(due.id(),randomUUID(),53000);
    private final CommittedCash paid = new CommittedCash(randomUUID(),payment.originalKey(),binding.transaction(),
            1,binding.station(),Optional.empty(),due.quote(),due.shipment(),53000,Instant.now());
    private final RefundApproval approval = new RefundApproval(randomUUID(),randomUUID(),due.id(),paid.receiptId(),
            randomUUID(),randomUUID(),53000);
    private final Decision approved = decision(approval,executor);

    private Decision decision(RefundApproval a, UUID actor) {
        return new Decision(a,actor,"BEFORE_SERVICE",due,binding,payment,paid);
    }

    @BeforeEach void setup() {
        source.setURL("jdbc:h2:mem:"+randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        new JdbcTemplate(source).execute("""
                CREATE SCHEMA finance;
                CREATE TABLE finance.freight_refund(
                receipt_id uuid PRIMARY KEY,operation_key uuid UNIQUE,payment_id uuid UNIQUE,
                obligation_id uuid,site_id uuid,amount_vnd bigint,approval_id uuid UNIQUE,
                approver_id uuid,executor_id uuid,cancellation_id uuid,execution_proof uuid UNIQUE,
                reason_code varchar,recorded_at timestamp with time zone DEFAULT current_timestamp)
                """);
    }

    private int count() {
        return new JdbcTemplate(source).queryForObject("SELECT count(*) FROM finance.freight_refund",Integer.class);
    }

    @Test void deniedRevokedOrSelfApprovedExecutionNeverPosts() {
        assertThrows(IllegalStateException.class, () -> new JdbcSimulatedFreightRefunds("PRODUCTION",source,(id,k)->approved));
        var calls = new AtomicInteger();
        var revoked = new JdbcSimulatedFreightRefunds("TEST",source,(id,k)->calls.incrementAndGet()==1 ? approved : null);
        assertThrows(IllegalStateException.class, () -> revoked.record(approval.id(),key));
        assertEquals(2,calls.get());
        assertThrows(IllegalStateException.class, () -> revoked.byOriginalKey(approval.id(),key));
        var self = new JdbcSimulatedFreightRefunds("TEST",source,(id,k)->decision(approval,approval.approver()));
        assertThrows(IllegalArgumentException.class, () -> self.record(approval.id(),key));
        assertEquals(0,count());
    }

    @Test void exactRecoveryCannotReverseTwiceOrExceedOriginalCash() {
        var refunds = new JdbcSimulatedFreightRefunds("TEST",source,(id,k)->approved);
        var id = approval.id();
        assertTrue(refunds.byOriginalKey(id,key).isEmpty());
        var excess = new RefundApproval(id,approval.approver(),due.id(),paid.receiptId(),
                approval.cancellation(),approval.executionProof(),53001);
        var wrong = new JdbcSimulatedFreightRefunds("TEST",source,(i,k)->decision(excess,executor));
        assertThrows(IllegalArgumentException.class, () -> wrong.record(id,key));
        assertEquals(0,count());
        var result = refunds.record(id,key);
        assertEquals(53000,result.amountVnd());
        assertEquals(result,refunds.byOriginalKey(id,key).orElseThrow());
        assertEquals(result,refunds.record(id,key));
        assertThrows(IllegalStateException.class, () -> refunds.record(id,randomUUID()));
        assertThrows(IllegalStateException.class, () -> refunds.record(randomUUID(),key));
        assertEquals(1,count());
    }

    @Test void concurrentRefundsCommitOneReceiptAndRejectAnotherApproval() throws Exception {
        var gate = new CyclicBarrier(2);
        var calls = new AtomicInteger();
        var refunds = new JdbcSimulatedFreightRefunds("TEST",source,(id,k)->{
            if (calls.incrementAndGet()<=2) {
                try { gate.await(5,TimeUnit.SECONDS); }
                catch (Exception failure) { throw new AssertionError(failure); }
            }
            return approved;
        });
        try (var pool=Executors.newFixedThreadPool(2)) {
            var left=pool.submit(()->refunds.record(approval.id(),key));
            var right=pool.submit(()->refunds.record(approval.id(),key));
            assertEquals(left.get(10,TimeUnit.SECONDS),right.get(10,TimeUnit.SECONDS));
        }
        var second = new RefundApproval(randomUUID(),randomUUID(),due.id(),paid.receiptId(),
                approval.cancellation(),randomUUID(),53000);
        var other = new JdbcSimulatedFreightRefunds("TEST",source,(i,k)->decision(second,executor));
        assertThrows(IllegalStateException.class, () -> other.record(second.id(),randomUUID()));
        assertEquals(1,count());
    }
}
