package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.Binding;
import com.elogistic.backend.finance.api.CodCaseAccess.Operation;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Checks;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Restriction;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Result;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.Time;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.Obligation;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Original;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Conflict;
import java.util.Map;
import com.elogistic.backend.finance.api.CodCorrections;
import com.elogistic.backend.finance.api.CodDiscrepancyResolutions;
import com.elogistic.backend.finance.api.CodCorrections.Offer;
import java.util.Optional;
import java.util.Set;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Review;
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
public class ReconciliationJournalTests {
    @Test void batchSourceNeedsCompleteIndependentOpening() throws Exception {
        var rows=java.nio.file.Files.readAllLines(java.nio.file.Path.of(getClass().getResource("/bl501-opening.csv").toURI()));
        BatchOpeningRegister.requireOpening(rows);
        var unavailable=com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable.class;
        assertThrows(unavailable,()->BatchOpeningRegister.requireOpening(rows.subList(0,4)));
        for(var item:java.util.List.of("0_DISPUTES","1_HOLD","0_PAID","0_ADJUSTED","0_DEDUCTED")){
            var changed=rows.stream().map(line->line.replace(item,"UNKNOWN")).toList();
            assertThrows(unavailable,()->BatchOpeningRegister.requireOpening(changed));
        }
    }
    private final UUID org = randomUUID(), courier = randomUUID(), cashier = randomUUID();
    private final UUID due = randomUUID(), cash = randomUUID(), request = randomUUID();
    private final UUID reviewer = randomUUID();
    private final Review orgReview = new Review(randomUUID(),reviewer);
    private final Review itemReview = new Review(randomUUID(),reviewer);
    private final CodReconciliationDay day = new CodReconciliationDay(LocalDate.of(2026,12,18),
            ZoneId.of("Asia/Ho_Chi_Minh"));
    private final JdbcDataSource source = new JdbcDataSource();
    private final JdbcTemplate db = new JdbcTemplate(source);
    private TransactionTemplate tx;
    private JdbcReconciliationJournal journal;

    @Test void caseAccessBindsPermissionScopeRevisionAndOriginalCommand() {
        var id = randomUUID();
        var key = randomUUID();
        for (var action : CodCaseAccess.Action.values()) {
            var command = new Binding(action,Operation.CONFIRM,org,id,1,key);
            var recovery = new Binding(action,Operation.RECEIPT,org,id,1,key);
            assertNotEquals(command,recovery);
            assertFalse(command.toString().contains(key.toString()));
            assertThrows(SecurityException.class, () -> new Binding(action,Operation.CONFIRM,org,id,1,null));
            assertThrows(SecurityException.class, () -> new Binding(action,Operation.RECEIPT,org,id,1,new UUID(0,0)));
            assertThrows(SecurityException.class, () -> new Binding(action,Operation.CONFIRM,null,id,1,key));
            assertThrows(SecurityException.class, () -> new Binding(action,Operation.CONFIRM,org,null,1,key));
            assertThrows(SecurityException.class, () -> new Binding(action,Operation.CONFIRM,org,id,0,key));
            assertThrows(SecurityException.class, () -> new Binding(action,Operation.PREVIEW,org,id,1,key));
            if (action == CodCaseAccess.Action.COD_CONTROL_RECORD || action == CodCaseAccess.Action.COD_DISCREPANCY_RESOLVE)
                assertThrows(SecurityException.class, () -> new Binding(action,Operation.PREVIEW,org,id,1,null));
            else assertNull(new Binding(action,Operation.PREVIEW,org,id,1,null).originalKey());
            var proof = new CodCaseAccess.Assignment(courier,randomUUID(),1,command);
            assertEquals(command,proof.binding());
            assertThrows(SecurityException.class, () -> new CodCaseAccess.Assignment(courier,randomUUID(),0,command));
        }
    }

    private class Reader implements CodReconciliationAccess {
        private final Assignment issued;
        Reader() { this(randomUUID()); }
        Reader(UUID actor) { issued = new Assignment(actor,randomUUID(),1,org,Action.READ); }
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
                accepted_vnd bigint,discrepancy_id uuid,outstanding_vnd bigint,excess_vnd bigint);
            create table finance.cod_reconciliation_period(organization_id uuid,business_date date,id uuid DEFAULT random_uuid() NOT NULL);
            create table finance.cod_reconciliation_line(obligation_id uuid,outcome text,period_id uuid DEFAULT random_uuid() NOT NULL);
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
        db.update("insert into finance.cod_count_item values(?,?,?,?,?,?,?)",id,cash,amount,Math.min(100,amount),
                amount == 100 ? null : randomUUID(), Math.max(0,100-amount), Math.max(0,amount-100));
    }
    @Test void unifiedJournalExcludesConfirmedCancellationsAndRejectsConflictingCash() {
        var shipment=db.queryForObject("SELECT shipment_id FROM finance.cod_obligation WHERE id=?",UUID.class,due);
        obligation(randomUUID(),org);
        db.update("UPDATE finance.cod_obligation SET policy_version='PERSONAL_COD_CASH_V1'");
        var unified=new JdbcReconciliationJournal(source,"TEST",(holder,ids)->{
            assertSame(TransactionSynchronizationManager.getResource(source),holder);
            assertTrue(ids.contains(shipment));
            return Set.of(shipment);
        });
        assertThrows(Unavailable.class,()->tx.execute(s->journal.read(new Reader(),org,day)));
        assertEquals(100,tx.execute(s->unified.read(new Reader(),org,day)).expectedVnd());
        db.update("UPDATE finance.cod_obligation SET amount_vnd=5000001 WHERE id<>?",due);
        assertThrows(Unavailable.class,()->tx.execute(s->unified.read(new Reader(),org,day)));
        db.update("UPDATE finance.cod_obligation SET amount_vnd=100");
        collect();
        assertThrows(Unavailable.class,()->tx.execute(s->unified.read(new Reader(),org,day)));
    }

    @Test void keepsOutstandingAmountsSeparateAndSkipsAllocatedOrForeignItems() {
        obligation(randomUUID(),randomUUID());
        var paid = randomUUID();
        obligation(paid,org);
        db.update("insert into finance.cod_reconciliation_line(obligation_id,outcome) values(?,'MATCHED')",paid);
        db.update("insert into finance.cod_reconciliation_line(obligation_id,outcome) values(?,'EXCLUDED')",due);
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
        db.update("insert into finance.cod_reconciliation_period(organization_id,business_date) values(?,?)",org,day.date());
        assertThrows(Unavailable.class, () -> tx.execute(s -> journal.read(new Reader(),org,day)));
    }
    private final class Closer implements CodReconciliationAccess {
        private final Assignment issued = new Assignment(randomUUID(),randomUUID(),1,org,Action.CLOSE);
        private List<UUID> participants;
        private boolean revokeAfterCheck;

        public Assignment requireCurrent(Object resource, UUID organization) {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            if (!org.equals(organization) || revokeAfterCheck && participants != null) throw new SecurityException();
            return issued;
        }
        public void requireDistinct(Object resource, UUID organization, List<UUID> accounts) {
            requireCurrent(resource, organization);
            assertFalse(accounts.isEmpty());
            participants = accounts;
        }
    }

    // Syntax-only H2 shims. Real xid visibility, trigger enforcement and contention require PostgreSQL.
    public static long fixtureHash(String label,long seed) { return label.hashCode()+seed; }
    public static int fixtureLock(long key) { return 0; }
    public static long fixtureXid() { return 2; }
    private static final ThreadLocal<java.time.Instant> testClock = new ThreadLocal<>();
    public static java.sql.Timestamp fixtureClock() {
        return java.sql.Timestamp.from(testClock.get()==null ? java.time.Instant.parse("2026-12-18T17:00:00Z") : testClock.get());
    }

    private final Closer closing = new Closer();
    private final UUID parcel = randomUUID();
    private final JdbcReconciliationJournal.Sources stableChecks = (scope,period,items) ->
        items.stream().map(o -> {
            var id=o.id().equals(due) ? parcel : o.id();
            return new Checks(o,Set.of(id),Map.of(id,o.time()),Optional.of(o.time()),Restriction.CLEAR,o.time(),orgReview,itemReview);
        }).toList();
    private final JdbcReconciliationClose close = new JdbcReconciliationClose(source,"TEST",day.zone(),stableChecks);

    private void closeSchema() {
        tx.setReadOnly(false);
        String owner = ReconciliationJournalTests.class.getName();
        db.execute("CREATE ALIAS pg_catalog.hashtextextended FOR \"" + owner + ".fixtureHash\"");
        db.execute("CREATE ALIAS pg_catalog.pg_advisory_xact_lock FOR \"" + owner + ".fixtureLock\"");
        reviewSchema();
        review(null,1,reviewer,false,false,false);
        for (var item : db.queryForList("SELECT id FROM finance.cod_obligation WHERE organization_id=?",UUID.class,org))
            review(item,1,reviewer,false,false,false);
        db.execute("""
            ALTER TABLE finance.cod_remittance_request ADD shift_id UUID DEFAULT random_uuid();
            ALTER TABLE finance.cod_reconciliation_period ADD (
                zone_id text, starts_at timestamp with time zone, ends_at timestamp with time zone, policy_version text,
                assignment_id uuid,assignment_version bigint,revision bigint,snapshot_digest binary(32),
                line_count integer,matched_vnd bigint,actor_id uuid,original_key uuid,audit_id uuid,
                closed_at timestamp with time zone default clock_timestamp(),xmin bigint default 1);
            ALTER TABLE finance.cod_reconciliation_line ADD (
                shipment_id uuid, collection_id uuid,request_id uuid,count_receipt_id uuid,discrepancy_id uuid,
                evidence_digest binary(32),expected_vnd bigint,collected_vnd bigint,accepted_vnd bigint,exclusion_reason text,
                xmin bigint default 1);
            CREATE TABLE finance.cod_discrepancy_revision(
                id uuid,case_id uuid,revision bigint,obligation_id uuid,source_ref uuid,source_version bigint,
                reason_code text,decision text,actor_id uuid,original_key uuid,audit_id uuid);
            """);
        correctionTables();
    }

    private Original reviewed() {
        return reviewed(stableChecks);
    }

    private Original reviewed(JdbcReconciliationJournal.Sources checks) {
        var proof = closing.issued;
        var reader = new Reader() {
            @Override public Assignment requireCurrent(Object resource, UUID organization) {
                super.requireCurrent(resource,organization);
                return new Assignment(proof.actorId(),proof.assignmentId(),proof.version(),org,Action.READ);
            }
        };
        var preview = journal.previews(day.zone(),checks);
        var result = tx.execute(s -> preview.preview(reader,org,day.date()));
        return new Original(org,day.date(),randomUUID(),result.digest());
    }

    private UUID countedShipment(UUID obligation,UUID parcel) {
        UUID otherCash=randomUUID();
        obligation(obligation,org);
        db.update("insert into finance.cod_collection values(?,?,'TEST',?,100,?,true,'SIMULATED_CASH',random_uuid())",
                otherCash,obligation,courier,day.start());
        db.update("insert into finance.cod_remittance_item values(?,?,null,100,100)",request,otherCash);
        db.update("insert into finance.cod_count_item values(?,?,100,100,null,0,0)",request,otherCash);
        db.update("insert into finance.cod_collection_item values(?,?,?,?)",otherCash,parcel,randomUUID(),randomUUID());
        return otherCash;
    }

    @Test void closesEligibleLinesWhenAnotherShipmentIsOnHold() {
        collect();
        submit(request,null,day.start());
        count(request,100,cashier);
        attachPair();
        UUID second=randomUUID(), secondParcel=randomUUID(), held=randomUUID(), heldParcel=randomUUID();
        var secondCash=countedShipment(second,secondParcel);
        var heldCash=countedShipment(held,heldParcel);
        closeSchema();
        review(second,2,reviewer,false,true,false);
        var checks=new JdbcReconciliationSources(source,access->{
            var receipt=access.requireCurrent(TransactionSynchronizationManager.getResource(source));
            if(receipt.collection().equals(cash))return List.of(timing(left),timing(right));
            if(receipt.collection().equals(secondCash))return List.of(timing(secondParcel));
            assertEquals(heldCash,receipt.collection());
            return List.of(timing(heldParcel));
        },noPending);
        var writer=new JdbcReconciliationClose(source,"TEST",day.zone(),checks);
        var previews=journal.previews(day.zone(),checks);
        review(null,2,reviewer,false,true,false);
        var frozen=tx.execute(s->previews.preview(new Reader(),org,day.date()));
        assertEquals(3,frozen.lineCount());
        assertEquals(0,frozen.matchedCount());
        assertEquals(0,frozen.matchedVnd());
        review(null,3,reviewer,false,false,false);
        // The same matched total must not authorize a different set of shipments.
        assertEquals(200,tx.execute(s->previews.preview(new Reader(),org,day.date())).matchedVnd());
        var stale=reviewed(checks);
        review(second,3,reviewer,false,false,false);
        review(held,2,reviewer,false,true,false);
        assertThrows(Conflict.class,()->tx.execute(s->writer.close(closing,stale)));
        assertEquals(0,db.queryForObject("select count(*) from finance.cod_reconciliation_period",Integer.class));
        var cmd=reviewed(checks);
        assertNotEquals(stale.digest(),cmd.digest());
        testClock.set(day.cutoff().minusMillis(1));
        try {
            assertThrows(Conflict.class,()->tx.execute(s->writer.close(closing,cmd)));
            assertEquals(0,db.queryForObject("select count(*) from finance.cod_reconciliation_period",Integer.class));
            assertEquals(0,db.queryForObject("select count(*) from finance.cod_reconciliation_line",Integer.class));
        } finally {
            testClock.remove();
        }
        assertThrows(Unavailable.class,()->tx.executeWithoutResult(s->{
            writer.close(closing,cmd);
            review(due,2,reviewer,true,false,false);
        }));
        assertEquals(0,db.queryForObject("select count(*) from finance.cod_reconciliation_period",Integer.class));
        assertEquals(0,db.queryForObject("select count(*) from finance.cod_reconciliation_line",Integer.class));
        var receipt=tx.execute(s->writer.close(closing,cmd));
        assertEquals(day.cutoff(),receipt.closedAt());
        assertEquals(3,receipt.lines());
        assertEquals(200,receipt.matchedVnd());
        assertEquals(receipt,tx.execute(s->writer.close(closing,cmd)));
        assertEquals("FINANCIAL_HOLD",db.queryForObject(
                "select exclusion_reason from finance.cod_reconciliation_line where obligation_id=?",String.class,held));
        assertEquals("MATCHED",db.queryForObject(
                "select outcome from finance.cod_reconciliation_line where obligation_id=?",String.class,due));
        // Read the actual FIN-04 journal with the FIN-05 reader on the same database.
        var accepted=tx.execute(s->JdbcSettlementPeriod.closed(db,day.zone(),org,day.date()));
        assertEquals(receipt.period(),accepted.id());
        assertEquals(receipt.matchedVnd(),accepted.total());
        assertEquals(cmd.digest(),accepted.digest());
        assertEquals(Set.of(due,second),accepted.lines().stream().map(line->line.obligation())
                .collect(java.util.stream.Collectors.toSet()));
        // A later clearance cannot change a closed period.
        review(held,3,reviewer,false,false,false);
        assertEquals(accepted,tx.execute(s->JdbcSettlementPeriod.closed(db,day.zone(),org,day.date())));
    }

    @Test void earlyCutoffRequiresBothExactOriginsAndTheUnifiedTestComposition() {
        var env=new org.springframework.mock.env.MockEnvironment();
        assertFalse(UnifiedCodConfiguration.demoCutoff(env));
        String demo="https://localhost:44443";
        env.setProperty("finance.unified.demo-cutoff-origin",demo);
        env.setProperty("G4_ORIGIN",demo);
        assertThrows(IllegalStateException.class,()->UnifiedCodConfiguration.demoCutoff(env));
        env.setProperty("shipping.pilot.unified-cod-enabled","true");
        env.setProperty("shipping.pilot.cod-review-coverage-enabled","true");
        env.setProperty("shipping.pilot.environment","TEST");
        env.setProperty("identity.finance-charges.environment","TEST");
        env.setProperty("identity.finance-charges.enabled","true");
        env.setProperty("customer.rollout","SANDBOX");
        assertTrue(UnifiedCodConfiguration.demoCutoff(env));
        String isolated="https://localhost:45443";
        env.setProperty("G4_ORIGIN",isolated);
        assertThrows(IllegalStateException.class,()->UnifiedCodConfiguration.demoCutoff(env));
        env.setProperty("finance.unified.demo-cutoff-origin",isolated);
        assertTrue(UnifiedCodConfiguration.demoCutoff(env));
        for (String invalid:List.of("https://localhost:*","https://localhost:45443/","http://localhost:45443",
                "https://localhost:45444","https://127.0.0.1:45443","https://localhost:24443")) {
            env.setProperty("G4_ORIGIN",invalid);
            env.setProperty("finance.unified.demo-cutoff-origin",invalid);
            assertThrows(IllegalStateException.class,()->UnifiedCodConfiguration.demoCutoff(env));
        }
        env.setProperty("G4_ORIGIN","https://localhost:34443");
        assertThrows(IllegalStateException.class,()->UnifiedCodConfiguration.demoCutoff(env));
        env.setProperty("finance.unified.demo-cutoff-origin","https://localhost:34443");
        assertThrows(IllegalStateException.class,()->UnifiedCodConfiguration.demoCutoff(env));
    }

    @Test void earlyPreviewBindsExactDatabaseTimeAndReplaysOnlyAfterACommittedClose() {
        collect();
        submit(request,null,day.start());
        count(request,100,cashier);
        closeSchema();
        db.execute("ALTER TABLE finance.cod_reconciliation_period ADD demo_cutoff boolean default true");
        journal=new JdbcReconciliationJournal(source,"TEST",null,new ReconciliationCutoffs(true));
        var writer=new JdbcReconciliationClose(source,"TEST",day.zone(),stableChecks,journal);
        var at=day.start().plusSeconds(3600).plusNanos(123456000);
        try {
            testClock.set(at.minusSeconds(1));
            var stale=reviewed();
            testClock.set(at);
            var cmd=reviewed();
            assertNotEquals(stale.digest(),cmd.digest());
            assertThrows(Conflict.class,()->tx.execute(s->writer.close(closing,stale)));
            assertThrows(Conflict.class,()->tx.execute(s->close.close(closing,cmd)));
            testClock.set(at.plusSeconds(10));
            // The query must retain new obligations exactly at the boundary for the next close.
            var late=randomUUID();
            obligation(late,org);
            db.update("UPDATE finance.cod_obligation SET created_at=? WHERE id=?",at,late);
            var receipt=tx.execute(s->writer.close(closing,cmd));
            assertEquals(1,receipt.lines());
            assertEquals(100,receipt.matchedVnd());
            assertEquals(at.plusSeconds(10),receipt.closedAt());
            assertEquals(at,db.queryForObject("SELECT ends_at FROM finance.cod_reconciliation_period",
                    java.sql.Timestamp.class).toInstant());
            assertEquals(receipt,tx.execute(s->close.close(closing,cmd)));
            assertEquals(receipt.period(),tx.execute(s->JdbcSettlementPeriod.closed(db,day.zone(),org,day.date())).id());
            var next=new CodReconciliationDay(day.date().plusDays(1),day.zone());
            var resumed=new ReconciliationCutoffs(false).window(db,closing.issued,next,null);
            assertEquals(at,resumed.start());
            assertEquals(next.cutoff(),resumed.cutoff());
            var summary=tx.execute(s->journal.previews(day.zone(),stableChecks).preview(new Reader(),org,next.date()));
            assertEquals(1,summary.lineCount());
            assertEquals(0,summary.matchedCount());
            assertNull(summary.demoCutoff());
        } finally { testClock.remove(); }
    }

    @Test void midnightInvalidatesAnEarlyPreviewAndRequiresANewDailySnapshot() {
        collect();
        submit(request,null,day.start());
        count(request,100,cashier);
        closeSchema();
        journal=new JdbcReconciliationJournal(source,"TEST",null,new ReconciliationCutoffs(true));
        var writer=new JdbcReconciliationClose(source,"TEST",day.zone(),stableChecks,journal);
        try {
            testClock.set(day.cutoff().minusSeconds(1));
            var early=reviewed();
            testClock.set(day.cutoff());
            assertThrows(Conflict.class,()->tx.execute(s->writer.close(closing,early)));
            var daily=reviewed();
            assertNotEquals(early.digest(),daily.digest());
            var receipt=tx.execute(s->writer.close(closing,daily));
            assertEquals(day.cutoff(),receipt.closedAt());
            assertEquals(day.cutoff(),db.queryForObject("SELECT ends_at FROM finance.cod_reconciliation_period",
                    java.sql.Timestamp.class).toInstant());
        } finally { testClock.remove(); }
    }

    @Test void exactCutoffExcludesLatePodRecordingAndRolledBackPreviewCannotClose() {
        collect();
        submit(request,null,day.start());
        count(request,100,cashier);
        closeSchema();
        journal=new JdbcReconciliationJournal(source,"TEST",null,new ReconciliationCutoffs(true));
        var writer=new JdbcReconciliationClose(source,"TEST",day.zone(),stableChecks,journal);
        var at=day.start().plusSeconds(3600);
        var pod=new CodReconciliationDay.EvidenceTime(day.start(),at);
        JdbcReconciliationJournal.Sources checks=(scope,period,items)->items.stream()
                .map(o->new Checks(o,Set.of(parcel),Map.of(parcel,pod),Optional.of(o.time()),
                        Restriction.CLEAR,o.time(),orgReview,itemReview)).toList();
        try {
            testClock.set(at);
            var preview=journal.previews(day.zone(),checks);
            var summary=tx.execute(s->preview.preview(new Reader(),org,day.date()));
            assertEquals(at,summary.demoCutoff());
            assertEquals(0,summary.matchedCount());
            testClock.set(at.plusSeconds(1));
            assertEquals(1,tx.execute(s->preview.preview(new Reader(),org,day.date())).matchedCount());
            var rolledBack=tx.execute(s->{ var cmd=reviewed(); s.setRollbackOnly(); return cmd; });
            assertThrows(Conflict.class,()->tx.execute(s->writer.close(closing,rolledBack)));
            assertEquals(0,db.queryForObject("SELECT count(*) FROM finance.cod_reconciliation_period",Integer.class));
        } finally { testClock.remove(); }
    }

    @Test void closesOnePeriodAndRecoversOnlyTheOriginalReceipt() {
        collect();
        submit(request,null,day.start());
        count(request,100,cashier);
        obligation(randomUUID(),org);
        closeSchema();
        var cmd = reviewed();
        var receipt = tx.execute(s -> close.close(closing,cmd));
        assertEquals(2,receipt.lines());
        assertEquals(100,receipt.matchedVnd());
        assertEquals(day.cutoff(),receipt.closedAt());
        assertEquals(Set.of(courier,cashier,reviewer),Set.copyOf(closing.participants));
        var receipts = new JdbcReconciliationReceipts(source,"TEST");
        var actor = closing.issued.actorId();
        assertEquals(receipt,tx.execute(s -> receipts.lookup(new Reader(actor),cmd)));
        var mismatch = new Original(org,day.date(),cmd.key(),"00".repeat(32));
        assertThrows(Conflict.class, () -> tx.execute(s -> receipts.lookup(new Reader(actor),mismatch)));
        var revoked = new Reader(actor);
        revoked.revoked = true;
        assertThrows(SecurityException.class, () -> tx.execute(s -> receipts.lookup(revoked,mismatch)));
        assertEquals(2,revoked.calls);
        // A later decision by another reviewer must not rewrite original participants.
        review(null,2,randomUUID(),false,true,false);
        db.update("update finance.cod_control_revision set recorded_at=?,valid_until=? where revision=2",
                day.cutoff().plusSeconds(1),day.cutoff().plusSeconds(60));
        closing.participants = null;
        assertEquals(receipt,tx.execute(s -> close.close(closing,cmd)));
        assertEquals(List.of(courier,cashier,reviewer).stream().sorted().toList(),closing.participants);
        closing.revokeAfterCheck = true;
        closing.participants = null;
        assertThrows(SecurityException.class, () -> tx.execute(s -> close.close(closing,cmd)));
        closing.revokeAfterCheck = false;
        assertEquals(1,db.queryForObject("""
                SELECT count(*) FROM finance.cod_reconciliation_line WHERE outcome='EXCLUDED'
                AND exclusion_reason='COLLECTION_PENDING' AND collected_vnd IS NULL AND accepted_vnd IS NULL
                """,Integer.class));
        assertEquals(receipt,tx.execute(s -> close.close(closing,cmd)));
        assertThrows(Conflict.class, () -> tx.execute(s -> close.close(closing,
                new Original(org,day.date(),cmd.key(),"00".repeat(32)))));
        assertThrows(Conflict.class, () -> tx.execute(s -> close.close(closing,
                new Original(org,day.date(),randomUUID(),cmd.digest()))));
        assertThrows(SecurityException.class, () -> tx.execute(s -> close.close(new Reader(),cmd)));
        assertEquals(1,db.queryForObject("SELECT count(*) FROM finance.cod_reconciliation_period",Integer.class));
        assertEquals(2,db.queryForObject("SELECT count(*) FROM finance.cod_reconciliation_line",Integer.class));
    }

    @Test void opensOneLinkedCaseAndNeverAllocatesAShortPayment() {
        collect();
        submit(request,null,day.start());
        count(request,60,cashier);
        closeSchema();
        var cmd = reviewed();
        var receipt = tx.execute(s -> close.close(closing,cmd));
        assertEquals(0,receipt.matchedVnd());
        assertEquals(receipt,tx.execute(s -> close.close(closing,cmd)));
        assertEquals(1,db.queryForObject("""
            SELECT count(*) FROM finance.cod_reconciliation_line l
              JOIN finance.cod_discrepancy_revision d ON d.id=l.discrepancy_id
              JOIN finance.cod_count_item i ON i.discrepancy_id=d.source_ref
             WHERE l.accepted_vnd=60 AND l.expected_vnd=100 AND l.exclusion_reason='DISCREPANCY'
               AND l.outcome='EXCLUDED' AND d.decision='OPEN' AND d.obligation_id=l.obligation_id
            """,Integer.class));
    }

    @Test void refusesFutureOrStalePreviewAndRollsBackAnInterruptedClose() {
        collect();
        submit(request,null,day.start());
        closeSchema();
        var stale = reviewed();
        assertThrows(Conflict.class, () -> tx.execute(s -> close.close(closing,
                new Original(org,day.date().plusDays(1),stale.key(),stale.digest()))));
        count(request,60,cashier);
        assertThrows(Conflict.class, () -> tx.execute(s -> close.close(closing,stale)));
        var fresh = reviewed();
        db.execute("ALTER TABLE finance.cod_reconciliation_line ADD CONSTRAINT simulated_failure CHECK (accepted_vnd>60)");
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> tx.execute(s -> close.close(closing,fresh)));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM finance.cod_discrepancy_revision",Integer.class));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM finance.cod_reconciliation_period",Integer.class));
    }

    @Test void rechecksOutstandingItemsAfterWriteAndRejectsLateRevocation() {
        collect();
        submit(request,null,day.start());
        closeSchema();
        var original = reviewed();
        assertThrows(Unavailable.class, () -> tx.executeWithoutResult(s -> {
            close.close(closing,original);
            count(request,100,cashier);
        }));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM finance.cod_reconciliation_period",Integer.class));
        closing.revokeAfterCheck=true;
        assertThrows(SecurityException.class, () -> tx.execute(s -> close.close(closing,original)));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM finance.cod_reconciliation_line",Integer.class));
    }

    private final JdbcReconciliationJournal.Sources complete = (resource, period, obligations) -> {
        assertSame(TransactionSynchronizationManager.getResource(source), resource.resource());
        assertEquals(day, period);
        assertThrows(UnsupportedOperationException.class, obligations::clear);
        return obligations.stream().map(item -> {
            var parcel = randomUUID();
            return new Checks(item, Set.of(parcel), Map.of(parcel,item.time()), Optional.of(item.time()),
                    Restriction.CLEAR, item.time(),orgReview,itemReview);
        }).toList();
    };

    private final UUID left = randomUUID(), right = randomUUID(), group = randomUUID();

    private final UUID controlCase = randomUUID(), evidenceId = randomUUID(), controlKey = randomUUID();

    private JdbcControlRevisions.Command control(Operation op, UUID key, long version) {
        return new JdbcControlRevisions.Command(new Binding(CodCaseAccess.Action.COD_CONTROL_RECORD,
                op,org,controlCase,3,key),evidenceId,version);
    }

    private final UUID station = randomUUID(), dutyShift = randomUUID();
    private UUID discrepancy;
    private UUID correctionDesk = cashier;
    private UUID correctionShift = dutyShift;

    private List<UUID> correctionParties(UUID actor) {
        return java.util.stream.Stream.of(courier,cashier,correctionDesk)
                .distinct().filter(id -> !id.equals(actor)).sorted().toList();
    }

    private final class CorrectionProof implements CodCaseAccess, JdbcCodCorrections.Evidence {
        final UUID duty = randomUUID();
        final UUID actor;
        boolean stale, revoke;
        int checks;
        Optional<UUID> excess = Optional.empty();

        CorrectionProof(UUID actor) { this.actor = actor; }
        public Assignment requireCurrent(Object holder, Binding b) {
            assertSame(TransactionSynchronizationManager.getResource(source),holder);
            if (++checks==3 && revoke) throw new SecurityException();
            return new Assignment(actor,duty,1,b);
        }
        public void requireDistinct(Object holder, Binding b, List<UUID> people) {
            assertSame(TransactionSynchronizationManager.getResource(source),holder);
            assertEquals(correctionParties(actor),people);
        }
        public JdbcCodCorrections.Scope locate(Object holder, Binding binding) {
            assertSame(TransactionSynchronizationManager.getResource(source),holder);
            return new JdbcCodCorrections.Scope(org,due,correctionShift,1,excess);
        }
        public JdbcCodCorrections.Scope verify(Object holder, Binding binding, Offer item, boolean recovery) {
            return stale ? null : locate(holder,binding);
        }
        Binding bind(Operation op, UUID key) {
            var action = actor.equals(courier) ? CodCaseAccess.Action.COD_CORRECTION_COURIER
                    : CodCaseAccess.Action.COD_CORRECTION_CASHIER;
            return new Binding(action,op,station,discrepancy,1,key);
        }
        JdbcCodCorrections service() { return new JdbcCodCorrections(source,"TEST",this); }
        Offer preview() { return tx.execute(s -> service().preview(this,bind(Operation.PREVIEW,null))); }
        CodCorrections.Receipt confirm(Offer item, UUID key) {
            return tx.execute(s -> service().confirm(this,new CodCorrections.Command(bind(Operation.CONFIRM,key),item)));
        }
        CodCorrections.Receipt recover(Offer item, UUID key) {
            return tx.execute(s -> service().receipt(this,new CodCorrections.Command(bind(Operation.RECEIPT,key),item)));
        }
    }

    private void correctionSchema(long amount) {
        collect();
        submit(request,null,day.start());
        count(request,amount,cashier);
        closeSchema();
        var cmd = reviewed();
        tx.execute(s -> close.close(closing,cmd));
        discrepancy = db.queryForObject("select case_id from finance.cod_discrepancy_revision",UUID.class);
        correctionShiftFixture(cashier,dutyShift);
    }

    private void correctionShiftFixture(UUID cashier,UUID dutyShift) {
        db.update("update finance.cod_remittance_request set shift_id=?",dutyShift);
        db.update("""
            insert into finance.cod_cashier_shift_revision(shift_id,revision,station_id,cashier_id,starts_at,ends_at)
            values(?,1,?,?,?,?)
            """,dutyShift,station,cashier,day.start(),day.cutoff().plusSeconds(3600));
    }

    private void correctionTables() {
        db.execute("""
            ALTER TABLE finance.cod_discrepancy_revision ADD (xmin BIGINT DEFAULT 1,
                correcting_receipt_id uuid, recorded_at timestamp with time zone default clock_timestamp());
            ALTER TABLE finance.cod_remittance_request ADD shift_version BIGINT DEFAULT 1;
            CREATE TABLE finance.cod_cashier_shift_revision(shift_id uuid,revision bigint,station_id uuid,
                cashier_id uuid,starts_at timestamp with time zone,ends_at timestamp with time zone,
                environment text default 'TEST',shift_action text default 'OPEN',closed boolean default false);
            CREATE TABLE finance.cod_discrepancy_correction(id uuid,case_id uuid,source_revision bigint,
                request_id uuid,collection_id uuid,organization_id uuid,station_id uuid,shift_id uuid,
                shift_version bigint,action text,actor_id uuid,amount_vnd bigint,original_key uuid,
                content_digest binary(32),audit_id uuid,previous_id uuid,
                recorded_at timestamp with time zone default clock_timestamp(),xmin bigint default 1);
            """);
    }

    @Test void collectionPreviewSelectsOnlyAnOpenCaseForTheOriginalCourierAndStation() {
        correctionSchema(70);
        var sender = new CorrectionProof(courier);
        var service = sender.service();
        var binding = sender.bind(Operation.PREVIEW,null);
        var item = tx.execute(s -> service.previewCollection(sender,binding,cash));
        assertEquals(new Offer(discrepancy,1,cash,30,CodCorrections.Step.SUBMIT_SHORTAGE),item);
        var foreign = randomUUID();
        db.update("insert into finance.cod_collection values(?,?,'TEST',?,100,?,true,'SIMULATED_CASH')",
                foreign,randomUUID(),courier,day.start());
        assertThrows(Unavailable.class, () -> tx.execute(s -> service.previewCollection(sender,binding,foreign)));
        var wrongSite = new Binding(binding.action(),binding.operation(),randomUUID(),discrepancy,1,null);
        assertThrows(Unavailable.class, () -> tx.execute(s -> service.previewCollection(sender,wrongSite,cash)));
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                service.previewCollection(new CorrectionProof(randomUUID()),binding,cash)));
        var desk = new CorrectionProof(cashier);
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                service.previewCollection(desk,desk.bind(Operation.PREVIEW,null),cash)));
        assertEquals(0,db.queryForObject("select count(*) from finance.cod_discrepancy_correction",Integer.class));
        sender.confirm(item,randomUUID());
        assertThrows(Unavailable.class, () -> tx.execute(s -> service.previewCollection(sender,binding,cash)));
        assertEquals(1,db.queryForObject("select count(*) from finance.cod_discrepancy_revision",Integer.class));
    }

    @Test void recoversBothShortageReceiptsAfterClosureWithoutReopeningCount() {
        correctionSchema(60);
        var sender = new CorrectionProof(courier);
        var desk = new CorrectionProof(cashier);
        var key = randomUUID();
        var offer = sender.preview();
        assertEquals(40,offer.differenceVnd());
        assertThrows(SecurityException.class,desk::preview);
        assertThrows(Unavailable.class, () -> sender.recover(offer,key));
        var first = sender.confirm(offer,key);
        assertEquals(first,sender.confirm(offer,key));
        assertThrows(Conflict.class, () -> sender.confirm(new Offer(discrepancy,1,cash,39,offer.step()),key));
        var acceptance = desk.preview();
        var deskKey = randomUUID();
        var second = desk.confirm(acceptance,deskKey);
        db.update("insert into finance.cod_cashier_shift_revision(shift_id,revision,closed) values(?,2,true)",dutyShift);
        assertEquals(first,sender.recover(offer,key));
        assertEquals(second,desk.recover(acceptance,deskKey));
        db.update("update finance.cod_discrepancy_correction set shift_version=3 where id=?",first.receiptId());
        assertThrows(Unavailable.class, () -> sender.recover(offer,key));
        assertEquals(2,db.queryForObject("select count(*) from finance.cod_discrepancy_correction",Integer.class));
        assertEquals(first.receiptId(),db.queryForObject(
                "select previous_id from finance.cod_discrepancy_correction where id=?",UUID.class,second.receiptId()));
        assertEquals(60,db.queryForObject("select accepted_vnd from finance.cod_count_item",Integer.class));
        assertEquals("OPEN",db.queryForObject("select decision from finance.cod_discrepancy_revision",String.class));
    }

    @Test void excessNeedsOwnershipAndCommittedCashierEvidenceBeforeAcknowledgement() {
        correctionSchema(120);
        var desk = new CorrectionProof(cashier);
        var sender = new CorrectionProof(courier);
        assertThrows(IllegalArgumentException.class,desk::preview);
        desk.excess = sender.excess = Optional.of(courier);
        var item = desk.preview();
        assertEquals(20,item.differenceVnd());
        desk.confirm(item,randomUUID());
        db.update("update finance.cod_discrepancy_correction set xmin=2");
        assertThrows(Unavailable.class,sender::preview);
        db.update("update finance.cod_discrepancy_correction set xmin=1");
        var preview = tx.execute(s -> sender.service().previewCollection(sender,sender.bind(Operation.PREVIEW,null),cash));
        assertEquals(CodCorrections.Step.ACK_EXCESS,sender.confirm(preview,randomUUID()).item().step());
        assertEquals(100,db.queryForObject("select accepted_vnd from finance.cod_count_item",Integer.class));
        assertEquals(0,db.queryForObject("select matched_vnd from finance.cod_reconciliation_period",Integer.class));
    }

    @Test void staleCorrectionProofShiftExpiryAndRevocationRollBackTheCommand() {
        correctionSchema(80);
        var sender = new CorrectionProof(courier);
        var offer = sender.preview();
        var key = randomUUID();
        sender.stale = true;
        assertThrows(Unavailable.class, () -> sender.confirm(offer,key));
        sender.stale = false;
        sender.checks = 0;
        sender.revoke = true;
        assertThrows(SecurityException.class, () -> sender.confirm(offer,key));
        sender.revoke = false;
        db.update("update finance.cod_cashier_shift_revision set ends_at=clock_timestamp()");
        assertThrows(Unavailable.class, () -> sender.confirm(offer,key));
        assertEquals(0,db.queryForObject("select count(*) from finance.cod_discrepancy_correction",Integer.class));
    }

    private final JdbcDiscrepancyResolutions resolver = new JdbcDiscrepancyResolutions(source,"TEST");
    private CodDiscrepancyResolutions.Command resolution(Operation operation, UUID key, UUID correction) {
        return new CodDiscrepancyResolutions.Command(new Binding(CodCaseAccess.Action.COD_DISCREPANCY_RESOLVE,
                operation,org,discrepancy,1,key),correction);
    }

    private UUID correctAndResolve(long amount, UUID deskActor) {
        correctionSchema(amount);
        attachPair();
        return resolvePair(amount,deskActor);
    }

    private UUID resolvePair(long amount, UUID deskActor) {
        if (!deskActor.equals(cashier)) {
            correctionDesk = deskActor;
            correctionShift = randomUUID();
            db.update("""
                insert into finance.cod_cashier_shift_revision(shift_id,revision,station_id,cashier_id,starts_at,ends_at)
                values(?,1,?,?,?,?)
                """,correctionShift,station,deskActor,day.cutoff(),day.cutoff().plusSeconds(3600));
        }
        var sender = new CorrectionProof(courier);
        var desk = new CorrectionProof(deskActor);
        if (amount>100) desk.excess = sender.excess = Optional.of(courier);
        var first = amount>100 ? desk : sender;
        var second = amount>100 ? sender : desk;
        first.confirm(first.preview(),randomUUID());
        var pair = second.confirm(second.preview(),randomUUID());
        var cmd = resolution(Operation.CONFIRM,randomUUID(),pair.receiptId());
        return tx.execute(s -> resolver.resolve(new Authority(),cmd)).receiptId();
    }

    private final CodReconciliationDay next = new CodReconciliationDay(day.date().plusDays(1),day.zone());

    @Test void shortageCannotReopenEarlyPeriodAfterCorrection() { earlyCorrection(70); }
    @Test void excessCannotReopenEarlyPeriodAfterCorrection() { earlyCorrection(120); }

    private void earlyCorrection(long counted) {
        collect();
        submit(request,null,day.start());
        count(request,counted,cashier);
        attachPair();
        closeSchema();
        review(due,2,reviewer,false,true,false);
        db.execute("ALTER TABLE finance.cod_reconciliation_period ADD demo_cutoff boolean default true");
        journal=new JdbcReconciliationJournal(source,"TEST",null,new ReconciliationCutoffs(true));
        var writer=new JdbcReconciliationClose(source,"TEST",day.zone(),withEvidence(),journal);
        var at=day.cutoff().minusSeconds(600);
        try {
            testClock.set(at);
            var original=reviewed(withEvidence());
            var first=tx.execute(s -> writer.close(closing,original));
            assertEquals(0,first.matchedVnd());
            assertEquals("EXCLUDED",db.queryForObject("select outcome from finance.cod_reconciliation_line",String.class));
            assertEquals("FINANCIAL_HOLD",db.queryForObject("select exclusion_reason from finance.cod_reconciliation_line",String.class));
            discrepancy=db.queryForObject("select case_id from finance.cod_discrepancy_revision",UUID.class);
            correctionShiftFixture(cashier,dutyShift);
            testClock.set(at.plusSeconds(60));
            var resolution=resolvePair(counted,cashier);
            assertThrows(Conflict.class,()->tx.execute(s -> writer.close(closing,
                    new Original(org,day.date(),randomUUID(),original.digest()))));
            assertEquals(first,tx.execute(s -> writer.close(closing,original)));
            assertEquals(1,db.queryForObject("select count(*) from finance.cod_reconciliation_period",Integer.class));
            testClock.set(next.start().plusSeconds(5));
            for (UUID item : new UUID[]{null,due})
                db.update("insert into finance.cod_control_revision values(?,?,?,?,?,?,?,?,?,?,'TEST','DEC-19',1)",
                        randomUUID(),reviewer,org,item,item==null?2:3,next.start(),next.cutoff().plusSeconds(1),false,false,false);
            testClock.set(next.cutoff());
            var daily=new JdbcReconciliationJournal(source,"TEST",null,new ReconciliationCutoffs(false));
            var window=daily.window(closing.issued,next,null);
            assertEquals(at,window.start());
            var snapshot=tx.execute(s -> daily.reviewForClose(closing,org,window,withEvidence()));
            assertEquals(Result.MATCHED,snapshot.entries().getFirst().result());
            var cmd=new Original(org,next.date(),randomUUID(),snapshot.digest());
            var secondWriter=new JdbcReconciliationClose(source,"TEST",day.zone(),withEvidence(),daily);
            var second=tx.execute(s -> secondWriter.close(closing,cmd));
            assertEquals(100,second.matchedVnd());
            assertEquals(second,tx.execute(s -> secondWriter.close(closing,cmd)));
            assertEquals(resolution,db.queryForObject("select discrepancy_id from finance.cod_reconciliation_line where period_id=?",
                    UUID.class,second.period()));
            assertEquals(100,db.queryForObject("select sum(matched_vnd) from finance.cod_reconciliation_period",Integer.class));
        } finally { testClock.remove(); }
    }

    @Test void matchesOnlyTheCorrectedShortageInTheNextPeriodAndReplaysTheSameRoster() {
        var relief = randomUUID();
        var resolved = correctAndResolve(70,relief);
        var writer = new JdbcReconciliationClose(source,"TEST",day.zone(),withEvidence());
        db.update("update finance.cod_control_revision set valid_until=?",next.cutoff().plusSeconds(60));
        testClock.set(next.cutoff());
        try {
            var snapshot = tx.execute(s -> journal.reviewForClose(closing,org,next,withEvidence()));
            assertEquals(Result.MATCHED,snapshot.entries().getFirst().result());
            assertEquals(100,snapshot.matchedVnd());
            var command = new Original(org,next.date(),randomUUID(),snapshot.digest());
            var receipt = tx.execute(s -> writer.close(closing,command));
            assertEquals(100,receipt.matchedVnd());
            assertEquals(Set.of(courier,cashier,relief,reviewer),Set.copyOf(closing.participants));
            closing.participants = null;
            assertEquals(receipt,tx.execute(s -> writer.close(closing,command)));
            assertEquals(Set.of(courier,cashier,relief,reviewer),Set.copyOf(closing.participants));
            assertEquals(resolved,db.queryForObject("""
                    select discrepancy_id from finance.cod_reconciliation_line
                    where accepted_vnd=100 and outcome='MATCHED' and period_id=?
                    """,UUID.class,receipt.period()));
            assertEquals(70,db.queryForObject("select accepted_vnd from finance.cod_count_item",Integer.class));
            assertEquals(70,db.queryForObject("""
                    select accepted_vnd from finance.cod_reconciliation_line where outcome='EXCLUDED'
                    """,Integer.class));
            assertEquals(100,db.queryForObject("select sum(matched_vnd) from finance.cod_reconciliation_period",Integer.class));
        } finally {
            testClock.remove();
        }
    }

    @Test void excessRequiresCommittedResolutionBeforeCutoffAndCurrentControls() {
        var resolved = correctAndResolve(120,cashier);
        java.util.function.Supplier<Result> current = () -> tx.execute(s ->
                journal.reviewForClose(closing,org,next,withEvidence()).entries().getFirst().result());
        assertEquals(Result.MATCHED,current.get());
        db.update("update finance.cod_discrepancy_revision set recorded_at=? where id=?",next.cutoff(),resolved);
        assertEquals(Result.DISCREPANCY,current.get());
        db.update("update finance.cod_discrepancy_revision set recorded_at=?,xmin=2 where id=?",day.cutoff(),resolved);
        assertEquals(Result.DISCREPANCY,current.get());
        db.update("update finance.cod_discrepancy_revision set xmin=1 where id=?",resolved);
        assertThrows(Unavailable.class, () -> tx.execute(s -> {
            journal.reviewForClose(closing,org,next,withEvidence());
            db.update("update finance.cod_discrepancy_correction set xmin=2 where previous_id is null");
            return null;
        }));
        assertEquals(Result.MATCHED,current.get());
        review(due,2,reviewer,false,true,false);
        assertEquals(Result.FINANCIAL_HOLD,current.get());
    }

    @Test void resolverNeedsBothCommittedStepsAndAnIndependentCurrentReviewer() {
        correctionSchema(60);
        var key = randomUUID();
        var sender = new CorrectionProof(courier);
        var desk = new CorrectionProof(cashier);
        var first = sender.confirm(sender.preview(),randomUUID());
        var incomplete = resolution(Operation.CONFIRM,key,first.receiptId());
        assertThrows(Unavailable.class, () -> tx.execute(s -> resolver.resolve(new Authority(),incomplete)));
        var second = desk.confirm(desk.preview(),randomUUID());
        var command = resolution(Operation.CONFIRM,key,second.receiptId());
        var recovery = resolution(Operation.RECEIPT,key,second.receiptId());
        db.update("update finance.cod_discrepancy_correction set xmin=2 where id=?",second.receiptId());
        assertThrows(Unavailable.class, () -> tx.execute(s -> resolver.resolve(new Authority(),command)));
        db.update("update finance.cod_discrepancy_correction set xmin=1");
        assertThrows(SecurityException.class, () -> tx.execute(s -> resolver.resolve(sender,command)));
        assertThrows(SecurityException.class, () -> tx.execute(s -> resolver.resolve(desk,command)));
        var revoked = new Authority();
        revoked.revoke = true;
        assertThrows(SecurityException.class, () -> tx.execute(s -> resolver.resolve(revoked,command)));
        assertThrows(Unavailable.class, () -> tx.execute(s -> resolver.receipt(new Authority(),recovery)));
        assertEquals(1,db.queryForObject("select count(*) from finance.cod_discrepancy_revision",Integer.class));
        var result = tx.execute(s -> resolver.resolve(new Authority(),command));
        assertEquals(result,tx.execute(s -> resolver.receipt(new Authority(),recovery)));
        assertEquals(result,tx.execute(s -> resolver.resolve(new Authority(),command)));
        assertThrows(Conflict.class, () -> tx.execute(s -> resolver.resolve(new Authority(),incomplete)));
        assertThrows(Conflict.class, () -> tx.execute(s -> resolver.resolve(new Authority(),
                resolution(Operation.CONFIRM,randomUUID(),second.receiptId()))));
        assertEquals(2,db.queryForObject("select count(*) from finance.cod_discrepancy_revision",Integer.class));
        assertEquals(second.receiptId(),db.queryForObject("""
             select correcting_receipt_id from finance.cod_discrepancy_revision
             where revision=2 and decision='RESOLVED' and id=?
             """,UUID.class,result.receiptId()));
        assertEquals(60,db.queryForObject("select accepted_vnd from finance.cod_count_item",Integer.class));
        assertEquals(0,db.queryForObject("select matched_vnd from finance.cod_reconciliation_period",Integer.class));
    }

    @Test void resolvingExcessRequiresExactOriginalPartiesAmountAndOrganization() {
        correctionSchema(120);
        var sender = new CorrectionProof(courier);
        var desk = new CorrectionProof(cashier);
        desk.excess = sender.excess = Optional.of(courier);
        var first = desk.confirm(desk.preview(),randomUUID());
        var second = sender.confirm(sender.preview(),randomUUID());
        var command = resolution(Operation.CONFIRM,randomUUID(),second.receiptId());
        var wrong = new CodDiscrepancyResolutions.Command(new Binding(CodCaseAccess.Action.COD_DISCREPANCY_RESOLVE,
                Operation.CONFIRM,randomUUID(),discrepancy,1,randomUUID()),second.receiptId());
        assertThrows(Unavailable.class, () -> tx.execute(s -> resolver.resolve(new Authority(),wrong)));
        db.update("update finance.cod_discrepancy_correction set actor_id=? where id=?",randomUUID(),first.receiptId());
        assertThrows(Unavailable.class, () -> tx.execute(s -> resolver.resolve(new Authority(),command)));
        db.update("update finance.cod_discrepancy_correction set actor_id=?,amount_vnd=21 where id=?",cashier,first.receiptId());
        assertThrows(Unavailable.class, () -> tx.execute(s -> resolver.resolve(new Authority(),command)));
        db.update("update finance.cod_discrepancy_correction set amount_vnd=20");
        assertEquals(2,tx.execute(s -> resolver.resolve(new Authority(),command)).revision());
        assertEquals(100,db.queryForObject("select accepted_vnd from finance.cod_count_item",Integer.class));
        assertEquals(0,db.queryForObject("select matched_vnd from finance.cod_reconciliation_period",Integer.class));
    }

    private final class Authority implements CodCaseAccess {
        final UUID duty = randomUUID();
        int calls;
        boolean revoke;
        public Assignment requireCurrent(Object holder,Binding b) {
            assertSame(TransactionSynchronizationManager.getResource(source),holder);
            if (++calls == 3 && revoke) throw new SecurityException();
            return new Assignment(reviewer,duty,1,b);
        }
        public void requireDistinct(Object holder, Binding b, List<UUID> participants) {
            assertSame(TransactionSynchronizationManager.getResource(source),holder);
            assertEquals(correctionParties(reviewer),participants);
        }
    }

    private JdbcControlRevisions.Decision decision(UUID organization, UUID party, long evidenceVersion,
                                                   long previous, long seconds) {
        return decisionFor(reviewer,organization,party,evidenceVersion,previous,seconds);
    }

    private JdbcControlRevisions.Decision decisionFor(UUID witness, UUID organization, UUID party,
                                                       long evidenceVersion, long previous, long seconds) {
        return new JdbcControlRevisions.Decision(organization,controlCase,3,witness,evidenceId,evidenceVersion,
                Optional.of(due),previous,day.cutoff().plusSeconds(seconds),true,true,false,Set.of(party,cashier));
    }

    private void controlSchema() {
        closeSchema();
        db.execute("""
            ALTER TABLE finance.cod_control_revision ALTER COLUMN recorded_at SET DEFAULT clock_timestamp();
            ALTER TABLE finance.cod_control_revision ALTER COLUMN xmin SET DEFAULT 1;
            ALTER TABLE finance.cod_control_revision ADD (
                assignment_id uuid,assignment_version bigint,evidence_id uuid,evidence_version bigint,
                content_digest binary(32),original_key uuid,audit_id uuid);
            """);
    }

    @Test void controlRecoveryReturnsOnlyTheOriginalVerifiedDecision() {
        controlSchema();
        var record = control(Operation.CONFIRM,controlKey,4);
        var lookup = control(Operation.RECEIPT,controlKey,4);
        var writer = new JdbcControlRevisions(source,"TEST",(resource,cmd) -> {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            return decision(org,courier,cmd.evidenceVersion(),1,60);
        });
        assertThrows(Unavailable.class, () -> tx.execute(s -> writer.receipt(new Authority(),lookup)));
        var revokedBeforeMissing = new Authority();
        revokedBeforeMissing.revoke = true;
        assertThrows(SecurityException.class, () -> tx.execute(s -> writer.receipt(revokedBeforeMissing,lookup)));
        assertThrows(SecurityException.class, () -> tx.execute(s -> writer.record(new Authority(),lookup)));
        assertThrows(SecurityException.class, () -> tx.execute(s -> writer.receipt(new Authority(),record)));
        var receipt = tx.execute(s -> writer.record(new Authority(),record));
        assertNotNull(receipt);
        assertTrue(receipt.blocked());
        assertEquals(2,receipt.revision());
        assertEquals(receipt,tx.execute(s -> writer.receipt(new Authority(),lookup)));
        var conflicting = control(Operation.RECEIPT,controlKey,5);
        assertThrows(Conflict.class, () -> tx.execute(s -> writer.receipt(new Authority(),conflicting)));
        for (var original : List.of(lookup,conflicting)) {
            var revoked = new Authority();
            revoked.revoke = true;
            assertThrows(SecurityException.class, () -> tx.execute(s -> writer.receipt(revoked,original)));
        }
        assertEquals(receipt,tx.execute(s -> writer.record(new Authority(),record)));
        assertThrows(Conflict.class, () -> tx.execute(s -> writer.record(new Authority(),
                control(Operation.CONFIRM,controlKey,5))));
        assertThrows(Conflict.class, () -> tx.execute(s -> writer.record(new Authority(),
                control(Operation.CONFIRM,randomUUID(),4))));
        assertEquals(1,db.queryForObject("""
            SELECT count(*) FROM finance.cod_control_revision
            WHERE obligation_id=? AND disputed AND held AND NOT restricted AND audit_id IS NOT NULL
            """,Integer.class,due));
    }

    @Test void controlRecordingRequiresCurrentIndependentEvidenceThroughCommit() {
        controlSchema();
        var request = control(Operation.CONFIRM,controlKey,4);
        for (var proof : List.of(decision(randomUUID(),courier,4,1,60),
                decision(org,courier,5,1,60),decision(org,courier,4,1,0))) {
            var invalid = new JdbcControlRevisions(source,"TEST",(resource,cmd) -> proof);
            assertThrows(Unavailable.class, () -> tx.execute(s -> invalid.record(new Authority(),request)));
        }
        var missing = new JdbcControlRevisions(source,"TEST",(resource,cmd) -> null);
        assertThrows(Unavailable.class, () -> tx.execute(s -> missing.record(new Authority(),request)));
        var self = new JdbcControlRevisions(source,"TEST",(resource,cmd) -> decision(org,reviewer,4,1,60));
        assertThrows(SecurityException.class, () -> tx.execute(s -> self.record(new Authority(),request)));
        var writer = new JdbcControlRevisions(source,"TEST",(resource,cmd) -> decision(org,courier,4,1,60));
        for (var missingReviewer : java.util.Arrays.asList(null,new UUID(0,0))) {
            assertThrows(Unavailable.class, () -> decisionFor(missingReviewer,org,courier,4,1,60));
        }
        var other = new JdbcControlRevisions(source,"TEST",(resource,cmd) ->
                decisionFor(randomUUID(),org,courier,4,1,60));
        assertThrows(SecurityException.class, () -> tx.execute(s -> other.record(new Authority(),request)));
        var revoked = new Authority();
        revoked.revoke = true;
        assertThrows(Unavailable.class, () -> writer.record(revoked,request));
        assertThrows(org.springframework.transaction.UnexpectedRollbackException.class,
                () -> tx.executeWithoutResult(s -> {
                    assertThrows(SecurityException.class, () -> writer.record(revoked,request));
                    assertTrue(s.isRollbackOnly());
                }));
        var withdrawn = new JdbcControlRevisions(source,"TEST",(resource,cmd) -> {
            TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) { throw new Unavailable(); }
                });
            return decision(org,courier,4,1,60);
        });
        assertThrows(Unavailable.class, () -> tx.execute(s -> withdrawn.record(new Authority(),request)));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM finance.cod_control_revision WHERE revision>1",Integer.class));
    }

    private void reviewSchema() {
        String owner = ReconciliationJournalTests.class.getName();
        db.execute("CREATE ALIAS clock_timestamp FOR \"" + owner + ".fixtureClock\"");
        db.execute("CREATE ALIAS pg_current_xact_id_if_assigned FOR \"" + owner + ".fixtureXid\"");
        db.execute("CREATE DOMAIN xid AS bigint");
        db.execute("""
            CREATE TABLE finance.cod_control_revision(
              id UUID,actor_id UUID,organization_id UUID,obligation_id UUID,revision bigint,
              recorded_at timestamp with time zone,valid_until timestamp with time zone,
              disputed boolean,held boolean,restricted boolean,environment text,policy_version text,xmin bigint)
            """);
    }

    private void review(UUID item, long revision, UUID actor, boolean dispute, boolean hold, boolean restriction) {
        db.update("insert into finance.cod_control_revision values(?,?,?,?,?,?,?,?,?,?,'TEST','DEC-19',1)",
                randomUUID(),actor,org,item,revision,day.start(),day.cutoff().plusSeconds(1),dispute,hold,restriction);
    }

    private void reviewFixtures() {
        reviewSchema();
        review(null,1,reviewer,false,false,false);
        review(due,1,reviewer,false,false,false);
    }

    private void collectedPair() {
        reviewFixtures();
        collect();
        submit(request,null,day.start());
        count(request,100,cashier);
        attachPair();
    }

    private void attachPair() {
        db.execute("ALTER TABLE finance.cod_collection ADD attempt_id UUID");
        db.update("UPDATE finance.cod_collection SET attempt_id=?",group);
        db.execute("""
            CREATE TABLE finance.cod_collection_item(collection_id UUID,parcel_id UUID,
                delivery_attempt_id UUID,pod_id UUID)
            """);
        for (var parcel : List.of(left,right))
            db.update("INSERT INTO finance.cod_collection_item VALUES(?,?,?,?)",cash,parcel,randomUUID(),randomUUID());
    }

    private final ReconciliationDeliveryEvidence.PendingReads noPending = access -> { throw new Unavailable(); };

    private JdbcReconciliationSources withEvidence() {
        return new JdbcReconciliationSources(source, access -> {
            access.requireCurrent(TransactionSynchronizationManager.getResource(source));
            return List.of(timing(left),timing(right));
        }, noPending);
    }

    private org.springframework.context.annotation.AnnotationConfigApplicationContext previewHost(
            String coverage, int issuers) {
        var host=new org.springframework.context.annotation.AnnotationConfigApplicationContext();
        var env=new org.springframework.mock.env.MockEnvironment()
                .withProperty("customer.rollout","SANDBOX")
                .withProperty("shipping.pilot.environment","TEST")
                .withProperty("identity.finance-charges.environment","TEST")
                .withProperty("identity.finance-charges.enabled","true")
                .withProperty("finance.reconciliation.preview.enabled","true")
                .withProperty("shipping.pilot.cod-review-coverage-enabled",coverage);
        env.setActiveProfiles("customer","identity","postgres");
        host.setEnvironment(env);
        host.registerBean(javax.sql.DataSource.class,()->source);
        host.registerBean(ReconciliationDeliveryEvidence.class,()->access->{
            access.requireCurrent(TransactionSynchronizationManager.getResource(source));
            return List.of(timing(left),timing(right));
        });
        host.registerBean(ReconciliationDeliveryEvidence.PendingReads.class,()->noPending);
        for (int i=0;i<issuers;i++) host.registerBean("evidence"+i,JdbcCodReviewEvidence.class,
                ()->new JdbcCodReviewEvidence(source,"TEST",new JdbcCodReviewEvidence.Source() {
                    public JdbcCodReviewEvidence.Document booking(Object resource,JdbcCodReviewEvidence.Scope scope) {
                        return fail("Preview cannot issue coverage");
                    }
                    public JdbcCodReviewEvidence.Review verified(Object resource,Binding b,UUID document,long version) {
                        return fail("Preview cannot issue a review");
                    }
                }));
        host.register(ReconciliationPreviewTestConfiguration.class);
        return host;
    }

    @Test void newBookingPreviewRequiresOneExplicitEvidenceStore() {
        for (int issuers:List.of(0,2)) try (var host=previewHost("true",issuers)) {
            var error=assertThrows(org.springframework.beans.BeansException.class,host::refresh);
            assertEquals("COD_REVIEW_COVERAGE_REQUIRED",error.getMostSpecificCause().getMessage());
        }
        for (String mode:List.of("false","invalid")) try (var host=previewHost(mode,1)) {
            assertThrows(org.springframework.beans.BeansException.class,host::refresh);
        }
    }

    @Test void previewUsesCommittedSourceAndSeesRevocationThroughCompletion() {
        collectedPair();
        String owner=ReconciliationJournalTests.class.getName();
        db.execute("CREATE ALIAS pg_catalog.hashtextextended FOR \""+owner+".fixtureHash\"");
        db.execute("CREATE ALIAS pg_catalog.pg_advisory_xact_lock FOR \""+owner+".fixtureLock\"");
        db.execute("""
                ALTER TABLE finance.cod_control_revision ADD (evidence_id uuid DEFAULT random_uuid(),
                    evidence_version bigint DEFAULT 1);
                CREATE TABLE finance.cod_review_evidence (
                    source_id uuid,source_version bigint,actor_id uuid,organization_id uuid,obligation_id uuid,
                    kind text,valid_until timestamp with time zone,disputed boolean,held boolean,restricted boolean,
                    shipment_id uuid,business_date date,xmin bigint,revision bigint)
                """);
        try (var host=previewHost("true",1)) {
            host.refresh();
            var preview=host.getBean(com.elogistic.backend.finance.api.CodReconciliationPreview.class);
            Runnable read=()->tx.execute(s->preview.preview(new Reader(),org,day.date()));
            assertThrows(Unavailable.class,read::run);
            db.update("""
                    INSERT INTO finance.cod_review_evidence
                    SELECT c.evidence_id,c.evidence_version,c.actor_id,c.organization_id,c.obligation_id,
                           'CONTROL',c.valid_until,c.disputed,c.held,c.restricted,o.shipment_id,?,1,2
                    FROM finance.cod_control_revision c JOIN finance.cod_obligation o ON o.id=c.obligation_id
                    """,day.date());
            read.run();
            String revoke="insert into finance.cod_review_evidence(obligation_id,kind,revision) values(?,'REVOKE',3)";
            tx.setReadOnly(false);
            assertThrows(Unavailable.class,()->tx.executeWithoutResult(s->{
                preview.preview(new Reader(),org,day.date());
                db.update(revoke,due);
            }));
            assertEquals(1,db.queryForObject("select count(*) from finance.cod_review_evidence",Integer.class));
            read.run();
            db.update(revoke,due);
            assertThrows(Unavailable.class,read::run);
        }
    }

    @Test void requiresBothControlLevelsAndNeverFallsBackToAnOlderDecision() {
        collectedPair();
        var preview = journal.previews(day.zone(),withEvidence());
        Runnable read = () -> tx.execute(s -> preview.preview(new Reader(),org,day.date()));
        read.run();
        // A row for another obligation cannot cover this one.
        db.update("update finance.cod_control_revision set obligation_id=? where obligation_id=?",randomUUID(),due);
        assertThrows(Unavailable.class,read::run);
        review(due,2,reviewer,false,false,false);
        db.update("update finance.cod_control_revision set organization_id=? where obligation_id is null",randomUUID());
        assertThrows(Unavailable.class,read::run);
        review(null,2,reviewer,false,false,false);
        read.run();
        review(due,3,reviewer,false,false,false);
        db.update("update finance.cod_control_revision set valid_until=? where revision=3",day.cutoff());
        assertThrows(Unavailable.class,read::run);
        review(due,4,reviewer,false,false,false);
        db.update("update finance.cod_control_revision set xmin=2 where revision=4");
        assertThrows(Unavailable.class,read::run);
        review(due,5,reviewer,false,false,false);
        db.update("update finance.cod_control_revision set policy_version='other' where revision=5");
        assertThrows(Unavailable.class,read::run);
    }

    @Test void controlVersionsBindDigestIncludingWhenTimeAndAmountAreUnchanged() {
        collectedPair();
        var reader = new Reader();
        var preview = journal.previews(day.zone(),withEvidence());
        var first = tx.execute(s -> preview.preview(reader,org,day.date()));
        review(due,2,reviewer,false,false,false);
        var second = tx.execute(s -> preview.preview(reader,org,day.date()));
        assertEquals(first.matchedVnd(),second.matchedVnd());
        assertNotEquals(first.digest(),second.digest());
        review(null,2,reviewer,false,false,false);
        var third = tx.execute(s -> preview.preview(reader,org,day.date()));
        assertNotEquals(second.digest(),third.digest());
        tx.setReadOnly(false);
        assertThrows(Unavailable.class, () -> tx.executeWithoutResult(s -> {
            preview.preview(reader,org,day.date());
            review(due,3,reviewer,false,true,false);
        }));
        assertEquals(third,tx.execute(s -> preview.preview(reader,org,day.date())));
        // No fallback when a corrupt source produces two candidates at the highest revision.
        review(due,2,reviewer,false,false,false);
        assertThrows(Unavailable.class, () -> tx.execute(s -> preview.preview(reader,org,day.date())));
    }

    @Test void honorsSimultaneousBlocksAndTheLastClearanceAtMidnight() {
        collectedPair();
        tx.setReadOnly(false);
        java.util.function.Supplier<Result> result = () -> tx.execute(s ->
                journal.reviewForClose(closing,org,day,withEvidence()).entries().getFirst().result());
        review(null,2,reviewer,false,true,false);
        review(due,2,reviewer,true,false,true);
        assertEquals(Result.DISPUTE,result.get());
        review(due,3,reviewer,false,false,true);
        assertEquals(Result.FINANCIAL_HOLD,result.get());
        review(null,3,reviewer,false,false,false);
        assertEquals(Result.RESTRICTED,result.get());
        review(due,4,reviewer,false,false,false);
        db.update("update finance.cod_control_revision set recorded_at=? where revision=4",day.cutoff());
        assertEquals(Result.AFTER_CUTOFF,result.get());
    }

    @Test void controlReviewersAreIndependentOfCashAndClosingActors() {
        collectedPair();
        tx.setReadOnly(false);
        Runnable approve = () -> tx.execute(s -> journal.reviewForClose(closing,org,day,withEvidence()));
        approve.run();
        assertEquals(Set.of(cashier,courier,reviewer),Set.copyOf(closing.participants));
        review(null,2,closing.issued.actorId(),false,false,false);
        assertThrows(SecurityException.class,approve::run);
        review(null,3,cashier,false,false,false);
        assertThrows(SecurityException.class,approve::run);
        review(null,4,reviewer,false,false,false);
        review(due,2,courier,false,false,false);
        assertThrows(SecurityException.class,approve::run);
    }

    @Test void requiresOrdersProofBeforeReportingAnUncollectedShipment() {
        reviewFixtures();
        UUID quote = randomUUID(), key = randomUUID();
        db.execute("ALTER TABLE finance.cod_obligation ADD quote_id UUID");
        db.execute("ALTER TABLE finance.cod_obligation ADD booking_operation_key UUID");
        db.execute("ALTER TABLE finance.cod_obligation ADD revision BIGINT DEFAULT 1");
        db.update("UPDATE finance.cod_obligation SET quote_id=?,booking_operation_key=?",quote,key);
        var checks = new JdbcReconciliationSources(source, access -> fail("no receipt"), access -> {
            var binding = access.requireCurrent(TransactionSynchronizationManager.getResource(source));
            assertEquals(key,binding.bookingKey());
            assertEquals(quote,binding.quote());
            assertEquals(due,binding.obligation());
            return List.of(left,right);
        });
        var preview = journal.previews(day.zone(),checks);
        var result = tx.execute(s -> preview.preview(new Reader(),org,day.date()));
        assertEquals(1,result.lineCount());
        assertEquals(0,result.matchedCount());
        var missing = new JdbcReconciliationSources(source, access -> fail(), access -> List.of(left,right));
        assertThrows(Unavailable.class, () -> tx.execute(s ->
                journal.previews(day.zone(),missing).preview(new Reader(),org,day.date())));
        var changed = new JdbcReconciliationSources(source, access -> fail(), access -> {
            access.requireCurrent(TransactionSynchronizationManager.getResource(source));
            collect();
            return List.of(left,right);
        });
        tx.setReadOnly(false);
        assertThrows(Unavailable.class, () -> tx.execute(s ->
                journal.previews(day.zone(),changed).preview(new Reader(),org,day.date())));
    }

    private Time timing(UUID parcel) {
        return new Time(parcel,day.start(),day.start(),day.start(),day.start());
    }

    @Test void comparesEveryReceiptMemberAndExpiresTheDeliveryCallback() {
        collectedPair();
        var escaped = new java.util.concurrent.atomic.AtomicReference<ReconciliationDeliveryEvidence.Access>();
        var sources = new JdbcReconciliationSources(source, access -> {
            escaped.set(access);
            var binding = access.requireCurrent(TransactionSynchronizationManager.getResource(source));
            assertEquals(cash,binding.collection());
            assertEquals(group,binding.group());
            assertEquals(courier,binding.courier());
            assertEquals(Set.of(left,right), Set.copyOf(binding.items().stream()
                    .map(ReconciliationDeliveryEvidence.Item::parcel).toList()));
            return List.of(timing(left),timing(right));
        }, noPending);
        var preview = journal.previews(day.zone(),sources);
        tx.executeWithoutResult(status -> {
            assertEquals(100,preview.preview(new Reader(),org,day.date()).matchedVnd());
            var resource = TransactionSynchronizationManager.getResource(source);
            assertThrows(SecurityException.class, () -> escaped.get().requireCurrent(resource));
        });
        tx.setReadOnly(false);
        var snapshot = tx.execute(s -> journal.reviewForClose(new Closer(),org,day,sources));
        assertEquals(100,snapshot.matchedVnd());
        assertEquals(Result.MATCHED,snapshot.entries().getFirst().result());
    }

    @Test void excludesTheWholeReceiptWhenOnePodOrDeliveryIsRecordedAtCutoff() {
        collectedPair();
        for (var late : List.of(new Time(left,day.start(),day.cutoff(),day.start(),day.start()),
                new Time(left,day.start(),day.start(),day.start(),day.cutoff()))) {
            var sources = new JdbcReconciliationSources(source, access -> {
                access.requireCurrent(TransactionSynchronizationManager.getResource(source));
                return List.of(late,timing(right));
            }, noPending);
            tx.setReadOnly(false);
            var snapshot = tx.execute(s -> journal.reviewForClose(new Closer(),org,day,sources));
            assertEquals(Result.AFTER_CUTOFF,snapshot.entries().getFirst().result());
            assertEquals(0,snapshot.matchedVnd());
        }
    }

    @Test void stopsOnIncompleteOrSubstitutedReceiptsAndUnverifiedSources() {
        collectedPair();
        for (var rows : List.of(List.of(timing(left)),List.of(timing(left),timing(left)),
                List.of(timing(left),timing(randomUUID())))) {
            var sources = new JdbcReconciliationSources(source, access -> {
                access.requireCurrent(TransactionSynchronizationManager.getResource(source));
                return rows;
            }, noPending);
            assertThrows(Unavailable.class, () -> tx.execute(s ->
                    journal.previews(day.zone(),sources).preview(new Reader(),org,day.date())));
        }
        var noAccess = new JdbcReconciliationSources(source, access -> List.of(timing(left),timing(right)), noPending);
        assertThrows(Unavailable.class, () -> tx.execute(s ->
                journal.previews(day.zone(),noAccess).preview(new Reader(),org,day.date())));
        var foreign = new JdbcReconciliationSources(source, access -> {
            access.requireCurrent(new Object());
            return List.of(timing(left),timing(right));
        }, noPending);
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                journal.previews(day.zone(),foreign).preview(new Reader(),org,day.date())));
        var changed = new JdbcReconciliationSources(source, access -> {
            access.requireCurrent(TransactionSynchronizationManager.getResource(source));
            db.update("UPDATE finance.cod_collection_item SET pod_id=? WHERE parcel_id=?",randomUUID(),left);
            return List.of(timing(left),timing(right));
        }, noPending);
        tx.setReadOnly(false);
        assertThrows(Unavailable.class, () -> tx.execute(s ->
                journal.reviewForClose(new Closer(),org,day,changed)));
    }

    @Test void previewAndCloseSeeSameInputsButOnlyCloseChecksIndependence() {
        collect();
        submit(request,null,day.start());
        count(request,100,cashier);
        obligation(randomUUID(),org);
        var closer = new Closer();
        var reader = new Reader() {
            @Override public Assignment requireCurrent(Object resource, UUID organization) {
                super.requireCurrent(resource,organization);
                return new Assignment(closer.issued.actorId(),closer.issued.assignmentId(),1,org,Action.READ);
            }
        };
        var parcel = randomUUID();
        JdbcReconciliationJournal.Sources stable = (holder, currentDay, items) -> items.stream().map(item -> {
            assertSame(TransactionSynchronizationManager.getResource(source), holder.resource());
            var id = item.id().equals(due) ? parcel : item.id();
            return new Checks(item, Set.of(id), Map.of(id,item.time()), Optional.of(item.time()),
                    Restriction.CLEAR, item.time(),orgReview,itemReview);
        }).toList();
        var previews = journal.previews(day.zone(),stable);
        var first = tx.execute(s -> previews.preview(reader,org,day.date()));
        assertNotNull(first);
        assertEquals(2,first.lineCount());
        assertEquals(1,first.matchedCount());
        assertEquals(100,first.matchedVnd());
        assertFalse(first.toString().contains(first.digest()));
        assertNull(closer.participants);
        tx.setReadOnly(false);
        assertEquals(first,tx.execute(s -> previews.preview(reader,org,day.date())));
        assertThrows(SecurityException.class, () -> tx.execute(s -> previews.preview(closer,org,day.date())));
        assertThrows(SecurityException.class, () -> tx.execute(s -> journal.reviewForClose(reader,org,day,stable)));
        var checked = tx.execute(s -> journal.reviewForClose(closer,org,day,stable));
        assertEquals(first.digest(),checked.digest());
        assertEquals(Set.of(courier,cashier,reviewer),Set.copyOf(closer.participants));
        assertEquals(0,db.queryForObject("select count(*) from finance.cod_reconciliation_period",Integer.class));
        assertEquals(0,db.queryForObject("select count(*) from finance.cod_reconciliation_line",Integer.class));
    }

    @Test void previewRejectsMissingControlsLateRevocationAndConcurrentReceipts() {
        var reader = new Reader();
        var missing = journal.previews(day.zone(),(resource,period,items) -> List.of());
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s -> missing.preview(reader,org,day.date())));
        var available = journal.previews(day.zone(),complete);
        var pending = tx.execute(s -> available.preview(reader,org,day.date()));
        assertEquals(0,pending.matchedCount());
        assertEquals(0,pending.matchedVnd());
        assertThrows(SecurityException.class, () -> tx.execute(s -> available.preview(reader,randomUUID(),day.date())));
        var revoked = journal.previews(day.zone(),(resource,period,items) -> {
            reader.revoked = true;
            return complete.verify(resource,period,items);
        });
        assertThrows(SecurityException.class, () -> tx.execute(s -> revoked.preview(reader,org,day.date())));
        collect();
        submit(request,null,day.start());
        var other = new TransactionTemplate(new DataSourceTransactionManager(source));
        other.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
        var changed = journal.previews(day.zone(),(resource,period,items) -> {
            other.executeWithoutResult(s -> count(request,100,cashier));
            return complete.verify(resource,period,items);
        });
        assertThrows(Unavailable.class, () -> tx.execute(s -> changed.preview(new Reader(),org,day.date())));
        var updated = tx.execute(s -> available.preview(new Reader(),org,day.date()));
        assertEquals(1,updated.matchedCount());
        assertEquals(100,updated.matchedVnd());
    }

    @Test void bindsExactCashParticipantsAndRetainsIndependentPendingLinesWithoutClosing() {
        collect();
        submit(request,null,day.start());
        count(request,100,cashier);
        obligation(randomUUID(),org);
        obligation(randomUUID(),randomUUID());
        var closer = new Closer();
        tx.setReadOnly(false);
        var review = tx.execute(s -> journal.reviewForClose(closer,org,day,complete));
        assertNotNull(review);
        assertEquals(List.of(courier,cashier,reviewer).stream().sorted().toList(),closer.participants);
        assertEquals(2,review.entries().size());
        assertEquals(100,review.matchedVnd());
        var paid = review.entries().stream().filter(e -> e.obligation().id().equals(due)).findFirst().orElseThrow();
        assertEquals(Result.MATCHED,paid.result());
        assertTrue(review.entries().stream().anyMatch(e -> e.result() == Result.COLLECTION_PENDING));
        assertEquals(0,db.queryForObject("select count(*) from finance.cod_reconciliation_period",Integer.class));
        assertEquals(0,db.queryForObject("select count(*) from finance.cod_reconciliation_line",Integer.class));
    }

    @Test void forbidsReadAdmissionMissingSourcesEmptyActorsAndRevocationDuringCloseReview() {
        assertThrows(Unavailable.class, () -> tx.execute(s -> journal.reviewForClose(new Closer(),org,day,complete)));
        tx.setReadOnly(false);
        assertThrows(SecurityException.class, () -> tx.execute(s -> journal.reviewForClose(new Reader(),org,day,
                (r,d,items) -> fail("READ must not acquire checks"))));
        assertThrows(SecurityException.class, () -> tx.execute(s -> journal.reviewForClose(new Closer(),org,day,complete)));
        collect();
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s -> journal.reviewForClose(
                new Closer(),org,day,(r,d,items) -> List.of())));
        var revoked = new Closer();
        revoked.revokeAfterCheck = true;
        assertThrows(SecurityException.class, () -> tx.execute(s -> journal.reviewForClose(revoked,org,day,complete)));
        assertEquals(List.of(courier,reviewer).stream().sorted().toList(),revoked.participants);
    }

    @Test void rejectsSameAmountReceiptSubstitutionAndRollsBackEvenWhenCaught() {
        collect();
        submit(request,null,day.start());
        count(request,100,cashier);
        var original = db.queryForObject("select id from finance.cod_count_receipt",UUID.class);
        tx.setReadOnly(false);
        assertThrows(org.springframework.transaction.UnexpectedRollbackException.class, () -> tx.execute(s -> {
            assertThrows(Unavailable.class, () -> journal.reviewForClose(new Closer(),org,day,(r,d,items) -> {
                db.update("update finance.cod_count_receipt set id=?",randomUUID());
                return complete.verify(r,d,items);
            }));
            assertTrue(s.isRollbackOnly());
            return null;
        }));
        assertEquals(original,db.queryForObject("select id from finance.cod_count_receipt",UUID.class));
    }

    @Test void rejectsContradictoryCashierBalancesInsteadOfReconstructingThem() {
        collect();
        submit(request,null,day.start());
        count(request,120,cashier);
        var totals = tx.execute(s -> journal.read(new Reader(),org,day));
        assertEquals(20, totals.excessVnd());
        db.update("update finance.cod_count_item set excess_vnd=0");
        assertThrows(Unavailable.class, () -> tx.execute(s -> journal.read(new Reader(),org,day)));
        db.update("update finance.cod_count_item set excess_vnd=20, outstanding_vnd=1");
        assertThrows(Unavailable.class, () -> tx.execute(s -> journal.read(new Reader(),org,day)));
        db.update("update finance.cod_count_item set outstanding_vnd=null");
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
