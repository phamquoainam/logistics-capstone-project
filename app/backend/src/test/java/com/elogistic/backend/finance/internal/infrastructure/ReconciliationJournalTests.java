package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Scoped query tests only. They cannot establish real delivery, a closed period or payment. */
class ReconciliationJournalTests {
    private final UUID org = randomUUID(), courier = randomUUID(), cashier = randomUUID();
    private final UUID due = randomUUID(), cash = randomUUID(), request = randomUUID();
    private final CodReconciliationDay day = new CodReconciliationDay(LocalDate.of(2026,12,18),
            ZoneId.of("Asia/Ho_Chi_Minh"));
    private final JdbcDataSource source = new JdbcDataSource();
    private final JdbcTemplate db = new JdbcTemplate(source);
    private TransactionTemplate tx;
    private JdbcReconciliationJournal journal;

    private class Reader implements CodReconciliationAccess {
        private final Assignment issued = new Assignment(randomUUID(),randomUUID(),1,org,Action.READ);
        private int calls;
        private boolean revoked;
        public Assignment requireCurrent(Object resource, UUID organization) {
            assertSame(TransactionSynchronizationManager
                    .getResource(source),resource);
            if (++calls > 1 && revoked) throw new SecurityException();
            return issued;
        }
        public void requireDistinct(Object resource, UUID organization, List<UUID> participants) {
            fail("A read must not authorize a close");
        }
    }

    @BeforeEach void before() {
        source.setURL("jdbc:h2:mem:" + randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setReadOnly(true);
        journal = new JdbcReconciliationJournal(source,"TEST");
        db.execute("create schema finance");
        db.execute("""
            create table finance.cod_obligation(id uuid, shipment_id uuid, organization_id uuid,
                environment text, created_at timestamp with time zone, amount_vnd bigint, policy_version text, currency text);
            create table finance.cod_collection(id uuid,obligation_id uuid,environment text,courier_id uuid,
                received_vnd bigint,collected_at timestamp with time zone,cash_confirmed boolean,method text);
            create table finance.cod_remittance_item(request_id uuid,collection_id uuid,previous_request_id uuid,
                due_vnd bigint,declared_vnd bigint);
            create table finance.cod_remittance_request(id uuid,environment text,courier_id uuid,
                recorded_at timestamp with time zone);
            create table finance.cod_count_receipt(id uuid,request_id uuid,environment text,cashier_id uuid,
                recorded_at timestamp with time zone);
            create table finance.cod_count_item(request_id uuid,collection_id uuid,counted_vnd bigint,
                accepted_vnd bigint,discrepancy_id uuid);
            create table finance.cod_reconciliation_period(organization_id uuid,business_date date);
            create table finance.cod_reconciliation_line(obligation_id uuid,outcome text);
            """);
        obligation(due,org);
    }

    private void obligation(UUID id, UUID owner) {
        db.update("insert into finance.cod_obligation values(?,?,?,'TEST',?,100,'BUSINESS_COD_CASH_V1','VND')",
                id,randomUUID(),owner,day.start());
    }
    private void collect() {
        db.update("insert into finance.cod_collection values(?,?,'TEST',?,100,?,true,'SIMULATED_CASH')",
                cash,due,courier,day.start());
    }
    private void submit(UUID id, UUID prior, java.time.Instant at) {
        db.update("insert into finance.cod_remittance_request values(?,'TEST',?,?)",id,courier,at);
        db.update("insert into finance.cod_remittance_item values(?,?,?,100,100)",id,cash,prior);
    }
    private void count(UUID id, long amount, UUID actor) {
        db.update("insert into finance.cod_count_receipt values(?,?,'TEST',?,?)",randomUUID(),id,actor,day.start().plusSeconds(90));
        db.update("insert into finance.cod_count_item values(?,?,?,?,?)",id,cash,amount,Math.min(100,amount),
                amount == 100 ? null : randomUUID());
    }
    @Test void keepsOutstandingAmountsSeparateAndSkipsAllocatedOrForeignItems() {
        obligation(randomUUID(),randomUUID());
        var paid = randomUUID();
        obligation(paid,org);
        db.update("insert into finance.cod_reconciliation_line values(?,'MATCHED')",paid);
        db.update("insert into finance.cod_reconciliation_line values(?,'EXCLUDED')",due);
        obligation(randomUUID(),org);
        collect();
        submit(request,null,day.start());
        count(request,0,cashier);
        var reader = new Reader();
        var totals = tx.execute(status -> journal.read(reader,org,day));
        assertNotNull(totals);
        assertEquals(200,totals.expectedVnd());
        assertEquals(1,totals.awaitingCollection());
        assertEquals(100,totals.shortageVnd());
        assertEquals(1,totals.discrepancies());
        assertEquals(0,totals.awaitingCount());
        assertEquals(2,reader.calls);
    }
    @Test void followsOnlyOneRequestAtCutoffAcrossShifts() {
        collect();
        submit(request,null,day.start());
        var other = randomUUID();
        submit(other,request,day.start().plusSeconds(10));
        count(other,100,cashier);
        var totals = tx.execute(status -> journal.read(new Reader(),org,day));
        assertEquals(1,totals.amountsAgreed());
        assertEquals(100,totals.acceptedVnd());
        assertEquals(0,totals.awaitingCount());
    }
    @Test void midnightHandoverDoesNotReplaceTheOriginalPendingClaim() {
        collect();
        submit(request,null,day.start());
        submit(randomUUID(),request,day.cutoff());
        var totals = tx.execute(status -> journal.read(new Reader(),org,day));
        assertEquals(1,totals.awaitingCount());
        assertEquals(0,totals.awaitingSubmission());
        assertEquals(0,totals.shortageVnd());
        assertEquals(0,totals.amountsAgreed());
    }
    @Test void rejectsUnscopedStaleAndClosedPeriodReads() {
        assertThrows(Unavailable.class, () -> new JdbcReconciliationJournal(source,"LOCAL"));
        assertThrows(Unavailable.class, () -> journal.read(new Reader(),org,day));
        assertThrows(SecurityException.class, () -> tx.execute(s -> journal.read(new Reader(),randomUUID(),day)));
        var reader = new Reader();
        reader.revoked = true;
        assertThrows(SecurityException.class, () -> tx.execute(s -> journal.read(reader,org,day)));
        db.update("insert into finance.cod_reconciliation_period values(?,?)",org,day.date());
        assertThrows(Unavailable.class, () -> tx.execute(s -> journal.read(new Reader(),org,day)));
    }
    @Test void rejectsSelfCountAndIncompleteCountEvidence() {
        collect();
        submit(request,null,day.start());
        count(request,100,courier);
        assertThrows(Unavailable.class, () -> tx.execute(s -> journal.read(new Reader(),org,day)));
        db.update("update finance.cod_count_receipt set cashier_id=?",cashier);
        db.update("delete from finance.cod_count_item");
        assertThrows(Unavailable.class, () -> tx.execute(s -> journal.read(new Reader(),org,day)));
    }
}
