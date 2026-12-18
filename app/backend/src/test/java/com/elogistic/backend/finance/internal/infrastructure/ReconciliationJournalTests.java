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
import java.util.Optional;
import java.util.Set;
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
    private final UUID org = randomUUID(), courier = randomUUID(), cashier = randomUUID();
    private final UUID due = randomUUID(), cash = randomUUID(), request = randomUUID();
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
    public static java.sql.Timestamp fixtureClock() {
        return java.sql.Timestamp.from(java.time.Instant.parse("2026-12-18T17:00:00Z"));
    }

    private final Closer closing = new Closer();
    private final UUID parcel = randomUUID();
    private final JdbcReconciliationJournal.Sources stableChecks = (scope,period,items) ->
        items.stream().map(o -> {
            var id=o.id().equals(due) ? parcel : o.id();
            return new Checks(o,Set.of(id),Map.of(id,o.time()),Optional.of(o.time()),Restriction.CLEAR,o.time());
        }).toList();
    private final JdbcReconciliationClose close = new JdbcReconciliationClose(source,"TEST",day.zone(),stableChecks);

    private void closeSchema() {
        tx.setReadOnly(false);
        String owner = ReconciliationJournalTests.class.getName();
        db.execute("CREATE ALIAS pg_catalog.hashtextextended FOR \"" + owner + ".fixtureHash\"");
        db.execute("CREATE ALIAS pg_catalog.pg_advisory_xact_lock FOR \"" + owner + ".fixtureLock\"");
        db.execute("CREATE ALIAS clock_timestamp FOR \"" + owner + ".fixtureClock\"");
        db.execute("CREATE ALIAS pg_current_xact_id_if_assigned FOR \"" + owner + ".fixtureXid\"");
        db.execute("CREATE DOMAIN xid AS bigint");
        db.execute("""
            ALTER TABLE finance.cod_remittance_request ADD shift_id UUID DEFAULT random_uuid();
            ALTER TABLE finance.cod_reconciliation_period ADD (
                zone_id text, starts_at timestamp with time zone, ends_at timestamp with time zone, policy_version text,
                assignment_id uuid,assignment_version bigint,revision bigint,snapshot_digest binary(32),
                line_count integer,matched_vnd bigint,actor_id uuid,original_key uuid,audit_id uuid,
                closed_at timestamp with time zone default clock_timestamp(),xmin bigint default 1);
            ALTER TABLE finance.cod_reconciliation_line ADD (
                shipment_id uuid, collection_id uuid,request_id uuid,count_receipt_id uuid,discrepancy_id uuid,
                evidence_digest binary(32),expected_vnd bigint,collected_vnd bigint,accepted_vnd bigint,exclusion_reason text);
            CREATE TABLE finance.cod_discrepancy_revision(
                id uuid,case_id uuid,revision bigint,obligation_id uuid,source_ref uuid,source_version bigint,
                reason_code text,decision text,actor_id uuid,original_key uuid,audit_id uuid);
            """);
    }

    private Original reviewed() {
        var proof = closing.issued;
        var reader = new Reader() {
            @Override public Assignment requireCurrent(Object resource, UUID organization) {
                super.requireCurrent(resource,organization);
                return new Assignment(proof.actorId(),proof.assignmentId(),proof.version(),org,Action.READ);
            }
        };
        var preview = journal.previews(day.zone(),stableChecks);
        var result = tx.execute(s -> preview.preview(reader,org,day.date()));
        return new Original(org,day.date(),randomUUID(),result.digest());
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
        closing.participants = null;
        assertEquals(receipt,tx.execute(s -> close.close(closing,cmd)));
        assertEquals(List.of(courier,cashier).stream().sorted().toList(),closing.participants);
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
                    Restriction.CLEAR, item.time());
        }).toList();
    };

    private final UUID left = randomUUID(), right = randomUUID(), group = randomUUID();

    private void collectedPair() {
        collect();
        submit(request,null,day.start());
        count(request,100,cashier);
        db.execute("ALTER TABLE finance.cod_collection ADD attempt_id UUID");
        db.update("UPDATE finance.cod_collection SET attempt_id=?",group);
        db.execute("""
            CREATE TABLE finance.cod_collection_item(collection_id UUID,parcel_id UUID,
                delivery_attempt_id UUID,pod_id UUID)
            """);
        for (var parcel : List.of(left,right))
            db.update("INSERT INTO finance.cod_collection_item VALUES(?,?,?,?)",cash,parcel,randomUUID(),randomUUID());
    }

    private final JdbcReconciliationSources.Controls controls = new JdbcReconciliationSources.Controls() {
        public JdbcReconciliationSources.Control requireCurrent(Object resource,CodReconciliationDay period,Obligation item) {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            assertEquals(due,item.id());
            return new JdbcReconciliationSources.Control(Restriction.CLEAR,item.time());
        }

    };

    private final ReconciliationDeliveryEvidence.PendingReads noPending = access -> { throw new Unavailable(); };

    @Test void requiresOrdersProofBeforeReportingAnUncollectedShipment() {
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
        }, controls);
        var preview = journal.previews(day.zone(),checks);
        var result = tx.execute(s -> preview.preview(new Reader(),org,day.date()));
        assertEquals(1,result.lineCount());
        assertEquals(0,result.matchedCount());
        var missing = new JdbcReconciliationSources(source, access -> fail(), access -> List.of(left,right),controls);
        assertThrows(Unavailable.class, () -> tx.execute(s ->
                journal.previews(day.zone(),missing).preview(new Reader(),org,day.date())));
        var changed = new JdbcReconciliationSources(source, access -> fail(), access -> {
            access.requireCurrent(TransactionSynchronizationManager.getResource(source));
            collect();
            return List.of(left,right);
        }, controls);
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
        }, noPending, controls);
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
            }, noPending, controls);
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
            }, noPending, controls);
            assertThrows(Unavailable.class, () -> tx.execute(s ->
                    journal.previews(day.zone(),sources).preview(new Reader(),org,day.date())));
        }
        var noAccess = new JdbcReconciliationSources(source, access -> List.of(timing(left),timing(right)), noPending, controls);
        assertThrows(Unavailable.class, () -> tx.execute(s ->
                journal.previews(day.zone(),noAccess).preview(new Reader(),org,day.date())));
        var foreign = new JdbcReconciliationSources(source, access -> {
            access.requireCurrent(new Object());
            return List.of(timing(left),timing(right));
        }, noPending, controls);
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                journal.previews(day.zone(),foreign).preview(new Reader(),org,day.date())));
        var changed = new JdbcReconciliationSources(source, access -> {
            access.requireCurrent(TransactionSynchronizationManager.getResource(source));
            db.update("UPDATE finance.cod_collection_item SET pod_id=? WHERE parcel_id=?",randomUUID(),left);
            return List.of(timing(left),timing(right));
        }, noPending, controls);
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
                    Restriction.CLEAR, item.time());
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
        assertEquals(2,closer.participants.size());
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
        assertEquals(List.of(courier,cashier).stream().sorted().toList(),closer.participants);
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
        assertEquals(List.of(courier),revoked.participants);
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
