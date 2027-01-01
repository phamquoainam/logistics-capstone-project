package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementReceipts;
import com.elogistic.backend.finance.api.CodSettlementReceipts.Original;
import com.elogistic.backend.finance.api.SettlementFreight;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess.Binding;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess.Assignment;
import com.elogistic.backend.finance.api.MerchantCodStatement.Payment;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation;
import com.elogistic.backend.finance.internal.domain.SettlementStatement;
import com.elogistic.backend.finance.api.CodSettlementAccess.Action;
import com.elogistic.backend.finance.api.CodSettlementAccess.Operation;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.*;
import com.elogistic.backend.finance.internal.infrastructure.JdbcSettlementPeriod.Ledger;
import com.elogistic.backend.finance.internal.infrastructure.JdbcFreightDeductionApproval.Balance;
import com.elogistic.backend.finance.internal.infrastructure.JdbcFreightDeductionApproval.Roster;
import java.time.*;
import java.util.*;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated V97 query contract. H2 aliases do not prove PostgreSQL locking or signed admission. */
public class SettlementPeriodTests {
    @Test void unifiedFinanceUsesOneJournalAndRequiresExplicitTestActivation() {
        for (boolean enabled : List.of(false,true)) {
            try (var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
                var env=context.getEnvironment();
                env.setActiveProfiles("customer","identity","postgres","test");
                TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                        "shipping.pilot.unified-cod-enabled="+enabled,"shipping.pilot.cod-review-coverage-enabled=true",
                        "identity.finance-charges.enabled=true","identity.finance-charges.environment=TEST",
                        "shipping.pilot.environment=TEST","customer.rollout=SANDBOX");
                context.registerBean(javax.sql.DataSource.class,()->source);
                context.registerBean(com.elogistic.backend.finance.api.CodBeneficiaryScope.PayoutPlan.class,
                        ()->(a,b,c,d,e,f,g)->{ throw new SecurityException(); });
                context.registerBean(com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.class,
                        ()->a->{ throw new SecurityException(); });
                context.registerBean(com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.PendingReads.class,
                        ()->a->{ throw new SecurityException(); });
                context.registerBean(com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.Cancellations.class,
                        ()->(a,b)->{ throw new SecurityException(); });
                context.register(UnifiedCodConfiguration.class);
                context.refresh();
                for (var port : List.of(JdbcReconciliationJournal.class,JdbcControlRevisions.class,
                        JdbcDiscrepancyResolutions.class,JdbcFreightDeductionApproval.class,JdbcSettlementPeriod.class,
                        JdbcSettlementApproval.class,JdbcSettlementPayout.class,JdbcSettlementHistory.class,
                        JdbcSimulatedPayoutReceipts.class)) {
                    assertEquals(enabled?1:0,context.getBeanNamesForType(port).length,port.getName());
                }
            }
        }
    }

    private final JdbcDataSource source = new JdbcDataSource();
    private final JdbcTemplate db = new JdbcTemplate(source);
    private final UUID org=randomUUID(), period=randomUUID(), first=randomUUID(), second=randomUUID();
    private final UUID reviewer=randomUUID(), controlsReceipt=randomUUID(), closer=randomUUID();
    private final UUID courier=randomUUID(), cashier=randomUUID(), payoutDuty=randomUUID();
    private final ZoneId zone = ZoneId.of("Asia/Ho_Chi_Minh");
    private final LocalDate date = LocalDate.of(2026,12,18);
    private final Instant end = date.plusDays(1).atStartOfDay(zone).toInstant();
    private final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    private final Proof proof = new Proof();
    private Ledger ledger = new Ledger(Map.of(first,Allocation.UNALLOCATED,second,Allocation.UNALLOCATED),
            new Deductions(org,period,List.of()));
    private int reads;
    private final JdbcSettlementPeriod reader = new JdbcSettlementPeriod(source,"TEST",zone,(resource,snapshot) -> {
        assertSame(TransactionSynchronizationManager.getResource(source),resource);
        assertEquals(period,snapshot.id());
        assertEquals(org,snapshot.organization());
        assertEquals(2,snapshot.matched().size());
        reads++;
        return ledger;
    });

    private final class Proof implements CodSettlementAccess {
        final Assignment assignment;
        Proof() { this(new Operation(org,Action.READ,null)); }
        Proof(Operation operation) { assignment = new Assignment(randomUUID(),randomUUID(),1,operation); }
        Proof(UUID actor,Operation operation) { assignment = new Assignment(actor,randomUUID(),1,operation); }
        int calls;
        boolean revoke;
        public Assignment requireCurrent(Object resource,Operation operation) {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            if (++calls==3 && revoke) throw new SecurityException();
            return assignment;
        }
        public void requireDistinct(Object resource,Operation operation,UUID approval) {
            fail("Read is not payout");
        }
    }

    public static long hash(String name,long seed) { return name.hashCode()+seed; }
    public static int lock(long key) { return 0; }
    public static long xid() { return 2; }
    public static java.sql.Timestamp clock() {
        return java.sql.Timestamp.from(Instant.parse("2026-12-19T01:00:00Z"));
    }

    @BeforeEach void fixture() {
        source.setURL("jdbc:h2:mem:"+randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var owner = getClass().getName();
        db.execute("create alias pg_catalog.hashtextextended for \""+owner+".hash\"");
        db.execute("create alias pg_catalog.pg_advisory_xact_lock_shared for \""+owner+".lock\"");
        db.execute("create alias pg_catalog.pg_advisory_xact_lock for \""+owner+".lock\"");
        db.execute("create alias clock_timestamp for \""+owner+".clock\"");
        db.execute("create alias pg_current_xact_id_if_assigned for \""+owner+".xid\"");
        db.execute("""
            create domain xid as bigint;
            create schema finance;
            create table finance.cod_reconciliation_period(id uuid,organization_id uuid,business_date date,zone_id text,
                revision bigint,policy_version text,starts_at timestamp with time zone,ends_at timestamp with time zone,
                closed_at timestamp with time zone,snapshot_digest binary(32),line_count int,matched_vnd bigint,xmin bigint,actor_id uuid);
            create table finance.cod_reconciliation_line(period_id uuid,obligation_id uuid,shipment_id uuid,
                expected_vnd bigint,outcome text,exclusion_reason text,collected_vnd bigint,accepted_vnd bigint,
                collection_id uuid,request_id uuid,count_receipt_id uuid,xmin bigint);
            create table finance.cod_obligation(id uuid,shipment_id uuid,organization_id uuid,quote_id uuid,booking_operation_key uuid,amount_vnd bigint,
                currency text,environment text,policy_version text);
            create table finance.cod_collection(id uuid primary key,obligation_id uuid,environment text,courier_id uuid);
            create table finance.cod_remittance_request(id uuid primary key,environment text,courier_id uuid);
            create table finance.cod_count_receipt(id uuid primary key,request_id uuid,environment text,cashier_id uuid);
            create table finance.cod_control_revision(id uuid,organization_id uuid,obligation_id uuid,revision bigint,
                disputed boolean,held boolean,restricted boolean,recorded_at timestamp with time zone,
                valid_until timestamp with time zone,xmin bigint,environment text,policy_version text,
                evidence_id uuid,evidence_version bigint,actor_id uuid not null);
            """);
        db.update("insert into finance.cod_reconciliation_period values(?,?,?,?,1,'DEC-19',?,?,?,?,3,150,1,?)",
                period,org,date,zone.getId(),date.atStartOfDay(zone).toInstant(),end,end,new byte[32],closer);
        line(first,100,true);
        line(second,50,true);
        line(randomUUID(),30,false);
        control(null,1,false);
        control(first,1,false);
        control(second,1,false);
    }

    private final UUID originalBookingQuote = randomUUID();
    private final Binding freight = new Binding(org,randomUUID(),randomUUID(),
            FreightAdjustmentAccess.Action.PREVIEW,null);
    private final Assignment assignment = new Assignment(randomUUID(),randomUUID(),1,freight);

    private UUID originalFreight() {
        db.execute("""
                create table finance.pilot_shipping_obligation(id uuid,shipment_id uuid,organization_id uuid,
                    quote_id uuid,amount_vnd bigint,owner_type text,policy_version text,currency text,payer text,
                    method text,state text,created_at timestamp with time zone,xmin bigint)
                """);
        var quote = originalBookingQuote;
        db.update("""
                insert into finance.pilot_shipping_obligation values(?,?,?,?,53000,'BUSINESS','BR13-BUSINESS-LOCAL-01',
                    'VND','SENDER','CASH_ON_HANDOVER','UNPAID',?,1)
                """, freight.obligation(),freight.shipment(),org,quote,end);
        return quote;
    }

    @Test void freightReviewReturnsOnlyTheCommittedOriginalAndNeverAuthorizesADeduction() {
        var quote = originalFreight();
        var review = new JdbcFreightDeductionReview(source,"TEST");
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        var original = tx.execute(status -> review.preview((resource,binding) -> {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            assertEquals(freight,binding);
            checks.incrementAndGet();
            return assignment;
        },freight));
        assertEquals(3,checks.get());
        assertEquals(new JdbcFreightDeductionReview.Original(quote,53000),original);
        assertFalse(original.toString().contains("53000"));
        assertEquals("UNPAID",db.queryForObject("select state from finance.pilot_shipping_obligation",String.class));
    }

    @Test void freightReviewDeniesForeignOrUncommittedChargesAndIncompatiblePolicies() {
        originalFreight();
        var review = new JdbcFreightDeductionReview(source,"TEST");
        for (var change : List.of("organization_id=random_uuid()","shipment_id=random_uuid()","id=random_uuid()",
                "owner_type='PERSONAL'","policy_version='other'","xmin=2","amount_vnd=0","created_at=clock_timestamp()+1",
                "state='PAID'","currency='USD'","quote_id=null")) {
            tx.executeWithoutResult(status -> {
                db.update("update finance.pilot_shipping_obligation set "+change);
                assertThrows(IllegalStateException.class,() -> review.preview((r,b) -> assignment,freight),change);
                status.setRollbackOnly();
            });
        }
    }

    @Test void freightReviewRequiresCurrentExactAssignmentAcrossLockAndRead() {
        originalFreight();
        var review = new JdbcFreightDeductionReview(source,"TEST");
        assertThrows(IllegalStateException.class,() -> new JdbcFreightDeductionReview(source,"PRODUCTION"));
        assertThrows(IllegalStateException.class,() -> review.preview((r,b) -> assignment,freight));
        var altered = new Binding(org,freight.shipment(),randomUUID(),freight.action(),null);
        tx.executeWithoutResult(status -> {
            assertThrows(SecurityException.class,() -> review.preview((r,b) -> assignment,altered));
            for (int revokeAt : List.of(2,3)) {
                var counter = new java.util.concurrent.atomic.AtomicInteger();
                assertThrows(SecurityException.class,() -> review.preview((r,b) ->
                        counter.incrementAndGet()<revokeAt ? assignment :
                        new Assignment(assignment.actorId(),assignment.assignmentId(),2,freight),freight));
            }
            assertThrows(SecurityException.class,() -> review.preview((r,b) -> null,freight));
        });
    }

    @Test void freightPreviewDoesNotAdmitApprovalOrReceiptKeys() {
        assertThrows(IllegalArgumentException.class,() ->
                new Binding(org,first,second,freight.action(),randomUUID()));
        var review = new JdbcFreightDeductionReview(source,"TEST");
        for (var action : List.of(FreightAdjustmentAccess.Action.APPROVE,FreightAdjustmentAccess.Action.RECEIPT)) {
            assertThrows(IllegalArgumentException.class,() -> new Binding(org,first,second,action,null));
            var original = new Binding(org,first,second,action,randomUUID());
            assertFalse(original.toString().contains(original.originalKey().toString()));
            assertThrows(SecurityException.class,() -> review.preview((r,b) -> fail(),original));
        }
    }

    private void line(UUID id,long amount,boolean matched) {
        var shipment = id.equals(first) ? freight.shipment() : randomUUID();
        db.update("insert into finance.cod_obligation values(?,?,?,?,random_uuid(),?,'VND','TEST','BUSINESS_COD_CASH_V1')",
                id,shipment,org,id.equals(first) ? originalBookingQuote : randomUUID(),amount);
        var cash=randomUUID();
        var request=randomUUID();
        var count=randomUUID();
        db.update("insert into finance.cod_collection values(?,?,'TEST',?)",cash,id,courier);
        db.update("insert into finance.cod_remittance_request values(?,'TEST',?)",request,courier);
        db.update("insert into finance.cod_count_receipt values(?,?,'TEST',?)",count,request,cashier);
        db.update("insert into finance.cod_reconciliation_line values(?,?,?,?,?,?,?,?,?,?,?,1)",
                period,id,shipment,amount,matched?"MATCHED":"EXCLUDED",matched?null:"DISCREPANCY",
                amount,matched?amount:10L,cash,request,count);
    }

    private void control(UUID item,long revision,boolean held) {
        db.update("insert into finance.cod_control_revision values(?,?,?,?,false,?,false,?,?,1,'TEST','DEC-19',?,?,?)",
                randomUUID(),org,item,revision,held,end,end.plusSeconds(86400),first.equals(item)?controlsReceipt:randomUUID(),revision,reviewer);
    }

    private Preview preview() { return tx.execute(s -> reader.preview(proof,org,date)); }

    // Query contract only. PostgreSQL guards and actual privileges run in CodSettlementPostgresCases.
    private void settlementTables() {
        db.execute("""
            create table finance.cod_settlement(settlement_id uuid primary key, period_id uuid, organization_id uuid,
                merchant_control_id uuid, policy_version text, currency text, environment text, source_digest binary(32),
                item_count int, deduction_count int, gross_vnd bigint, deductions_vnd bigint, xmin bigint default 1);
            create table finance.cod_settlement_item(settlement_id uuid,period_id uuid,obligation_id uuid,
                shipment_id uuid,control_id uuid,amount_vnd bigint,included boolean);
            create table finance.cod_settlement_deduction(settlement_id uuid,charge_id uuid,evidence_id uuid unique,
                evidence_version bigint,charge_vnd bigint,paid_vnd bigint,deducted_vnd bigint,approved_vnd bigint,
                xmin bigint default 1);
            create table finance.cod_settlement_event(id uuid primary key,settlement_id uuid,revision bigint,kind text,
                actor_id uuid,assignment_id uuid,assignment_version bigint,original_key uuid,content_digest binary(32),
                audit_id uuid,xmin bigint default 1,previous_id uuid,result_receipt_id uuid,
                recorded_at timestamp with time zone default CURRENT_TIMESTAMP not null,
                command_key uuid generated always as (case when revision<4 then original_key end),
                unique(actor_id,command_key),unique(settlement_id,revision));
            """);
    }

    private JdbcSettlementPeriod.Prepared batch() {
        var request=review(preview());
        var writer=new Proof(new Operation(org,Action.PREPARE,request.key()));
        return tx.execute(s -> reader.prepare(writer,request));
    }

    // H2 only. Exercise the projection from a known event chain without authorizing payment.
    private UUID event(UUID batch,int revision,String kind,UUID previous,UUID actor,UUID key,UUID receipt) {
        UUID id=randomUUID();
        assertEquals(1,db.update("""
            insert into finance.cod_settlement_event(id,settlement_id,revision,kind,previous_id,actor_id,
                assignment_id,assignment_version,original_key,content_digest,audit_id,result_receipt_id)
            select ?,settlement_id,?,?,?,?,?,1,?,source_digest,?,? from finance.cod_settlement where settlement_id=?
            """,id,revision,kind,previous,actor,randomUUID(),key,randomUUID(),receipt,batch));
        return id;
    }

    private final JdbcMerchantStatementReads statements = new JdbcMerchantStatementReads(source,"TEST",zone,
            (owner,attempt,receipt) -> fail("No payout result expected"));

    private JdbcSettlementApproval.Request approvalRequest() {
        var periodReview=review(preview());
        var writer=new Proof(new Operation(org,Action.PREPARE,periodReview.key()));
        var batch=tx.execute(s -> reader.prepare(writer,periodReview));
        return new JdbcSettlementApproval.Request(org,batch.settlement(),batch.receipt(),1,
                periodReview.digest(),randomUUID());
    }

    private final JdbcSettlementApproval approvals=new JdbcSettlementApproval(source,"TEST",zone,
            (resource,snapshot,reservedBy,payer) -> {
                assertSame(TransactionSynchronizationManager.getResource(source),resource);
                assertEquals(period,snapshot.id());
                assertEquals(reservedBy,db.queryForObject("select settlement_id from finance.cod_settlement",UUID.class));
                return ledger==null ? null : ledger.deductions();
            });

    @Test void journalBalancesReadTheVerifiedPeriodAndRefuseDuplicatePreparationEvenBeforePayout() {
        settlementTables();
        var live=JdbcSettlementPeriod.withJournal(source,"TEST",zone,(holder,current) -> {
            assertSame(TransactionSynchronizationManager.getResource(source),holder);
            assertEquals(period,current.id());
            return ledger.deductions();
        });
        var request=review(tx.execute(s -> live.preview(proof,org,date)));
        var actor=new Proof(new Operation(org,Action.PREPARE,request.key()));
        var receipt=tx.execute(s -> live.prepare(actor,request));
        assertEquals(receipt,tx.execute(s -> live.prepare(actor,request)));
        var blocked=assertThrows(IllegalStateException.class,() -> tx.execute(s -> live.preview(proof,org,date)));
        assertEquals("SETTLEMENT_ALREADY_ALLOCATED",blocked.getMessage());
        assertEquals(1,journalSize());
    }

    @Test void journalBalancesRejectMissingOrChangedSourceAndNeverAssumeZeroDeductions() {
        settlementTables();
        var snapshot=preview().period();
        var unavailable=JdbcSettlementPeriod.withJournal(source,"TEST",zone,(holder,current) -> null);
        assertThrows(IllegalStateException.class,() -> tx.execute(s -> unavailable.preview(proof,org,date)));
        for (String sql:List.of("delete from finance.cod_reconciliation_line where obligation_id=?",
                "update finance.cod_reconciliation_line set accepted_vnd=45 where obligation_id=?",
                "update finance.cod_reconciliation_line set xmin=2 where obligation_id=?")) {
            tx.executeWithoutResult(status -> {
                db.update(sql,first);
                assertThrows(IllegalStateException.class,() -> JdbcSettlementJournal.allocations(db,snapshot));
                status.setRollbackOnly();
            });
        }
        assertEquals(0,journalSize());
    }

    @Test void journalBalancesCatchEitherReservedIdentifierAndIgnoreHeldReviewRows() {
        settlementTables();
        var snapshot=preview().period();
        var shipment=snapshot.matched().stream().filter(l -> l.obligation().equals(first)).findFirst().orElseThrow().shipment();
        for (boolean sameShipment:List.of(false,true)) {
            tx.executeWithoutResult(status -> {
                db.update("insert into finance.cod_settlement_item values(?,?,?,?,?,100,false)",
                        randomUUID(),period,sameShipment?randomUUID():first,sameShipment?shipment:randomUUID(),randomUUID());
                assertEquals(Allocation.UNALLOCATED,JdbcSettlementJournal.allocations(db,snapshot).get(first));
                db.update("update finance.cod_settlement_item set included=true");
                assertEquals(Allocation.ALLOCATED,JdbcSettlementJournal.allocations(db,snapshot).get(first));
                assertEquals(Allocation.UNALLOCATED,JdbcSettlementJournal.allocations(db,snapshot).get(second));
                status.setRollbackOnly();
            });
        }
    }

    private final UUID approver=randomUUID(),executor=randomUUID();
    private final class ExecutorProof implements CodSettlementAccess {
        private final Assignment issued;
        boolean revoked, samePerson, revokeAfterInsert;
        ExecutorProof(UUID actor, JdbcSettlementPayout.Request request) {
            issued=new Assignment(actor,payoutDuty,1,new Operation(org,Action.PAYOUT,request.key()));
        }
        public Assignment requireCurrent(Object resource,Operation operation) {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            if (revoked || !issued.operation().equals(operation) || (revokeAfterInsert && journalSize()>2))
                throw new SecurityException();
            return issued;
        }
        public void requireDistinct(Object resource,Operation operation,UUID other) {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            assertEquals(approver,other);
            assertEquals(issued.operation(),operation);
            if (samePerson || other.equals(issued.actorId())) throw new SecurityException();
        }
    }

    private final class Results implements JdbcSettlementPayout.Evidence {
        SettlementStatement.Result byKey,byId;
        int lookups;
        public Optional<SettlementStatement.Result> original(UUID owner,UUID attempt,UUID key) {
            assertEquals(org,owner);
            lookups++;
            return Optional.ofNullable(byKey);
        }
        public SettlementStatement.Result lookup(UUID owner,UUID attempt,UUID receipt) {
            assertEquals(org,owner);
            return byId;
        }
    }
    private final Results results=new Results();
    private final JdbcSettlementPayout payouts=new JdbcSettlementPayout(source,"TEST",zone,
            (resource,snapshot,batch,payer) -> ledger==null ? null : ledger.deductions(),results);
    private int journalSize() {
        return db.queryForObject("select count(*) from finance.cod_settlement_event",Integer.class);
    }
    private JdbcSettlementPayout.Request authorizePayout() {
        settlementTables();
        if (!ledger.deductions().entries().isEmpty()) freightApproval(ledger.deductions().entries().getFirst());
        var request=approvalRequest();
        var proof=new Proof(approver,new Operation(org,Action.APPROVE,request.key()));
        var approved=tx.execute(s -> approvals.approve(proof,request));
        return new JdbcSettlementPayout.Request(org,request.settlement(),approved.approval(),2,request.digest(),randomUUID());
    }

    // Query contract only. The isolated PG18 suite enforces actual transaction status, FK and ACL.
    public static String xactStatus(long id) { return id==1 ? "committed" : "in progress"; }
    private JdbcSimulatedPayoutReceipts simulator(JdbcSimulatedPayoutReceipts.Mode mode,
                                                  java.util.function.BooleanSupplier enabled) {
        simulatedReceiptTable();
        return new JdbcSimulatedPayoutReceipts(source,"TEST",zone,enabled,mode,
                (resource,snapshot,batch,payer)->ledger.deductions());
    }

    private void simulatedReceiptTable() {
        db.execute("create domain xid8 as bigint");
        db.execute("create alias pg_catalog.pg_xact_status for \""+getClass().getName()+".xactStatus\"");
        db.execute("""
                create table finance.cod_simulated_payout_receipt(
                  id uuid primary key,organization_id uuid,settlement_id uuid unique,attempt_id uuid unique,
                  original_key uuid,actor_id uuid,assignment_id uuid,assignment_version bigint,
                  amount_vnd bigint,outcome varchar,audit_id uuid unique,xmin bigint default 1)
                """);
    }

    private org.springframework.mock.env.MockEnvironment testPolicy() {
        var env = new org.springframework.mock.env.MockEnvironment()
                .withProperty("customer.rollout", "SANDBOX")
                .withProperty("shipping.pilot.environment", "TEST")
                .withProperty("identity.finance-charges.environment", "TEST")
                .withProperty("identity.finance-charges.enabled", "true")
                .withProperty("finance.settlement.payout.enabled", "true");
        env.setActiveProfiles("customer", "identity", "postgres");
        return env;
    }

    @Test void collectionMustMatchEveryBookedParcelRegardlessOfOrder() {
        var batch=new FreshCodReviewCoverage(source,org,3);
        var missing=com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable.class;
        var parcels=List.of(randomUUID(),randomUUID(),randomUUID(),randomUUID());
        for(int count : List.of(1,2,4)) {
            var ids=parcels.subList(0,count);
            var booked=Set.copyOf(ids);
            batch.requireMatchingParcels(booked,ids.reversed());
            assertThrows(missing,()->batch.requireMatchingParcels(booked,ids.subList(1,ids.size())));
            var changed=new ArrayList<>(ids);
            changed.add(randomUUID());
            assertThrows(missing,()->batch.requireMatchingParcels(booked,changed));
            changed.removeFirst();
            assertThrows(missing,()->batch.requireMatchingParcels(booked,changed));
        }
        var pair=parcels.subList(0,2);
        assertThrows(missing,()->batch.requireMatchingParcels(Set.of(),pair));
        assertThrows(missing,()->batch.requireMatchingParcels(Set.copyOf(pair),List.of(pair.getFirst(),pair.getLast(),pair.getFirst())));
        assertThrows(missing,()->batch.requireMatchingParcels(Set.copyOf(pair),List.of(pair.getFirst(),pair.getFirst())));
        assertThrows(missing,()->batch.requireMatchingParcels(Set.copyOf(pair),Arrays.asList(pair.getFirst(),null)));
        new FreshCodReviewCoverage(source,org).requireMatchingParcels(Set.of(),pair);
    }

    @Test void isolatedHostRequiresUniqueFreightCoverageAndExplicitTestActivation() {
        var env = testPolicy();
        var batch=new FreshCodReviewCoverage(source,org,3);
        var missing=com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable.class;
        try(var host=new org.springframework.context.support.GenericApplicationContext()){
            host.setEnvironment(env);
            host.getBeanFactory().registerSingleton("dataSource",source);
            batch.install(host);
            assertThrows(missing,()->batch.installReviewedBatch(host,List.of(),this::checkParticipants));
            assertThrows(missing,()->tx.execute(t->batch.originalBatch()));
            assertThrows(missing,()->tx.execute(t->batch.countedBatch()));
            assertEquals(0,host.getBeanFactory().getBeanNamesForType(
                    com.elogistic.backend.finance.api.CodReviewRecords.class,true,false).length);
        }
        JdbcSettlementApproval.Charges provider = (resource, snapshot, reservation,payer) -> fail();
        assertThrows(IllegalStateException.class, () -> new SettlementTestConfiguration(env, List.of()));
        assertThrows(IllegalStateException.class, () -> new SettlementTestConfiguration(env, List.of(provider, provider)));
        env.withProperty("finance.settlement.payout.enabled", "false");
        assertThrows(IllegalStateException.class, () -> new SettlementTestConfiguration(env, List.of(provider)));
        env.withProperty("finance.settlement.payout.enabled", "true");
        env.addActiveProfile("prod");
        assertThrows(IllegalStateException.class, () -> new SettlementTestConfiguration(env, List.of(provider)));
    }

    @Test void isolatedHostUsesStoredDigestOneFreightDeductionAndOneCommittedPayoutAcrossSessions() {
        verifySettlementHost(false);
    }

    @Test void singleShipmentHostUsesCommittedFreightApprovalAndRechecksTheSameBalanceThroughPosting() {
        verifySettlementHost(true);
    }

    @Test void reviewedSettlementPaysTwoDistinctFreightsOnceAndExcludesHeldShipment() {
        verifySettlementHost(true,true,false);
    }

    @Test void paysOnlyClearShipmentsFromOneThreeItemRemittance() {
        verifySettlementHost(true,true,true);
    }

    @Test void reviewedFreightRequiresExactCurrentCoverageEvenAfterApproval() {
        settlementTables();
        var quote=freightTables();
        var original=balance(quote,0,0,53000,Control.CLEAR);
        var current=new java.util.concurrent.atomic.AtomicReference<>(original);
        JdbcFreightDeductionApproval.Balances owner=(resource,document,review) -> current.get();
        var env=testPolicy();
        ReviewedFreightCharges.PayoutReview identity=this::checkParticipants;
        assertThrows(IllegalStateException.class,()->new ReviewedFreightCharges(source,env,List.of(),List.of(identity)));
        assertThrows(IllegalStateException.class,()->new ReviewedFreightCharges(source,env,List.of(owner,owner),List.of(identity)));
        assertThrows(IllegalStateException.class,()->new ReviewedFreightCharges(source,env,List.of(owner),List.of()));
        assertThrows(IllegalStateException.class,()->new ReviewedFreightCharges(source,env,List.of(owner),List.of(identity,identity)));
        var charges=new ReviewedFreightCharges(source,env,List.of(owner),List.of(identity));
        var periods=JdbcSettlementPeriod.withJournal(source,"TEST",zone,
                (resource,snapshot) -> charges.current(resource,snapshot,null,Optional.empty()));
        var service=new JdbcFreightDeductionApproval(source,"TEST",results,this::checkDuty,owner);
        singleMatchedShipment();
        var receipt=tx.execute(s -> service.approve(assigned,approveFreight,evidence));
        Runnable read=() -> tx.execute(s -> periods.summarize(proof,org,date));
        current.set(null);
        assertThrows(IllegalStateException.class,read::run);
        for (var invalid:List.of(balance(randomUUID(),0,0,53000,Control.CLEAR),
                balance(quote,1,0,52999,Control.CLEAR),
                new Balance(randomUUID(),freight.shipment(),freight.obligation(),quote,evidence,
                        period,date,zone,53000,0,0,53000,original.reason(),Control.CLEAR,checks),
                new Balance(org,freight.shipment(),freight.obligation(),quote,evidence,
                        randomUUID(),date,zone,53000,0,0,53000,original.reason(),Control.CLEAR,checks))) {
            current.set(invalid);
            assertThrows(IllegalStateException.class,read::run);
        }
        current.set(original);
        for (var change:List.of("xmin=2","paid_vnd=null","source_receipt_ref=random_uuid()",
                "revision=2","reason_code='OTHER'")) {
            tx.executeWithoutResult(s -> {
                db.update("update finance.freight_transaction set "+change);
                assertThrows(IllegalStateException.class,()->periods.summarize(proof,org,date),change);
                s.setRollbackOnly();
            });
        }
        tx.executeWithoutResult(s -> {
            db.update("update finance.freight_transaction set actor_id=?",reviewer);
            assertThrows(SecurityException.class,()->periods.summarize(proof,org,date));
            s.setRollbackOnly();
        });
        for (var change:List.of("actor_id=random_uuid()","organization_id=random_uuid()","shipment_id=random_uuid()",
                "obligation_id=random_uuid()","id=random_uuid()","valid_until=clock_timestamp()","business_date=null",
                "charge_vnd=53001","paid_vnd=1","deducted_vnd=1","xmin=2","revision=5","source_version=2")) {
            tx.executeWithoutResult(s -> {
                db.update("update finance.cod_review_evidence set "+change+" where kind='BALANCE'");
                assertThrows(IllegalStateException.class,()->periods.summarize(proof,org,date),change);
                s.setRollbackOnly();
            });
        }
        for (var change:List.of("delete from finance.cod_review_evidence where kind='COVERAGE'",
                "update finance.cod_review_evidence set held=true where kind='CONTROL'",
                "update finance.cod_review_evidence set source_version=2 where kind='CONTROL'",
                "update finance.cod_review_evidence set valid_until=clock_timestamp() where kind='CONTROL'",
                "insert into finance.cod_review_evidence(obligation_id,kind,revision) select obligation_id,'REVOKE',4 from finance.cod_review_evidence where kind='BALANCE'")) {
            tx.executeWithoutResult(s -> {
                db.update(change);
                assertThrows(IllegalStateException.class,()->periods.summarize(proof,org,date),change);
                s.setRollbackOnly();
            });
        }
        var verified=tx.execute(s -> periods.preview(proof,org,date));
        assertEquals(receipt.id(),verified.deductions().getFirst().evidence());
        assertEquals(97000,verified.netVnd());
        assertEquals(0,journalSize());
        assertEquals(1,freightCount());
        verifyCommittedReviewReader();
    }

    private void verifyCommittedReviewReader(){
        var roles=new ReviewedFreightCharges.Participants(org,reviewer,reviewer,courier,courier,cashier,
                closer,assignment.actorId(),executor,payoutDuty,1);
        var roster=java.util.Map.of(freight.shipment(),roles);
        ReviewedFreightCharges.PayoutReview review=this::checkParticipants;
        JdbcFreightDeductionApproval.Balances reader;
        try(var host=new org.springframework.context.support.GenericApplicationContext()){
            host.setEnvironment(testPolicy());host.getBeanFactory().registerSingleton("dataSource",source);
            assertThrows(IllegalStateException.class,()->ReviewedFreightCharges.installCommittedBalances(host,roster,null));
            ReviewedFreightCharges.installCommittedBalances(host,roster,review);
            assertThrows(IllegalStateException.class,()->ReviewedFreightCharges.installCommittedBalances(host,roster,review));
            host.refresh();
            reader=host.getBean("committedEReviewBalances",JdbcFreightDeductionApproval.Balances.class);
            assertSame(review,host.getBean(ReviewedFreightCharges.PayoutReview.class));
            assertThrows(IllegalStateException.class,()->ReviewedFreightCharges.installCommittedBalances(host,roster,review));
        }
        try(var host=new org.springframework.context.support.GenericApplicationContext()){
            host.setEnvironment(testPolicy());
            host.getBeanFactory().registerSingleton("dataSource",source);
            var batch=java.util.Map.of(freight.shipment(),roles,UUID.randomUUID(),roles,UUID.randomUUID(),roles);
            ReviewedFreightCharges.installCommittedBalances(host,batch,review);
            host.registerBean(ReviewedFreightCharges.class);
            host.refresh();
            assertSame(review,host.getBean(ReviewedFreightCharges.PayoutReview.class));
            assertNotNull(host.getBean(ReviewedFreightCharges.class));
        }
        try(var disabled=new org.springframework.context.support.GenericApplicationContext()){
            disabled.getBeanFactory().registerSingleton("dataSource",source);
            assertThrows(IllegalStateException.class,()->ReviewedFreightCharges.installCommittedBalances(disabled,roster,review));
        }
        java.util.function.Supplier<Balance> read=()->tx.execute(s->reader.locked(
                TransactionSynchronizationManager.getResource(source),freight,evidence));
        var value=read.get();
        assertEquals(53000,value.chargeVnd());
        assertEquals(0,value.paidVnd());assertEquals(0,value.deductedVnd());
        assertEquals(53000,value.requestedVnd());assertEquals(period,value.period());
        assertEquals(checks,value.checks());assertEquals(evidence,value.review());
        assertThrows(IllegalStateException.class,()->reader.locked(new Object(),freight,evidence));
        assertThrows(SecurityException.class,()->tx.execute(s->reader.locked(
                TransactionSynchronizationManager.getResource(source),new Binding(randomUUID(),freight.shipment(),
                freight.obligation(),freight.action(),null),evidence)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->reader.locked(
                TransactionSynchronizationManager.getResource(source),freight,
                new JdbcFreightDeductionApproval.Review(randomUUID(),1))));
        // UNPAID is only the original binding. The independent BALANCE supplies the amount.
        tx.executeWithoutResult(s->{
            db.update("update finance.cod_review_evidence set paid_vnd=100 where kind='BALANCE'");
            var observed=reader.locked(TransactionSynchronizationManager.getResource(source),freight,evidence);
            assertEquals(100,observed.paidVnd());assertEquals(52900,observed.requestedVnd());
            s.setRollbackOnly();
        });
        for(String change:List.of("delete from finance.cod_review_evidence where kind='COVERAGE'",
                "update finance.cod_review_evidence set held=true where kind='CONTROL'",
                "update finance.cod_review_evidence set source_version=2 where kind='BALANCE'",
                "update finance.cod_review_evidence set valid_until=clock_timestamp() where kind='BALANCE'",
                "update finance.cod_count_receipt set cashier_id=random_uuid()")){
            tx.executeWithoutResult(s->{db.update(change);assertThrows(IllegalStateException.class,read::get,change);s.setRollbackOnly();});
        }
        assertThrows(IllegalStateException.class,()->tx.execute(s->{
            var observed=reader.locked(TransactionSynchronizationManager.getResource(source),freight,evidence);
            db.update("update finance.cod_review_evidence set deducted_vnd=1 where kind='BALANCE'");
            return observed;
        }));
        assertEquals(value,read.get());
    }

    private void verifySettlementHost(boolean reviewedFreight) {
        verifySettlementHost(reviewedFreight,false,false);
    }

    private void verifySettlementHost(boolean reviewedFreight,boolean multiple,boolean sharedReceipt) {
        settlementTables();
        simulatedReceiptTable();
        var env = testPolicy();
        long expectedFreight=multiple ? 79000 : reviewedFreight ? 53000 : 15;
        long expectedNet=sharedReceipt ? 612_356 : multiple ? 141000 : reviewedFreight ? 97000 : 135;
        var secondCharge=randomUUID();
        var secondReview=new JdbcFreightDeductionApproval.Review(randomUUID(),1);
        var another=db.queryForObject("select shipment_id from finance.cod_obligation where id=?",UUID.class,second);
        var secondApproval=new Binding(org,another,secondCharge,FreightAdjustmentAccess.Action.APPROVE,randomUUID());
        var active = new java.util.concurrent.atomic.AtomicReference<Balance>();
        var denyReview = new java.util.concurrent.atomic.AtomicBoolean();
        var issued = new java.util.ArrayList<CodSettlementAccess.Assignment>();
        try (var host = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            host.setEnvironment(env);
            host.registerBean(javax.sql.DataSource.class, () -> source);
            if (reviewedFreight) {
                if (multiple) reviewedLines(another,secondReview);
                else singleMatchedShipment();
                if (sharedReceipt) sharedCountReceipt();
                active.set(balance(freightTables(),0,0,53000,Control.CLEAR));
                if (multiple) db.update("""
                    insert into finance.pilot_shipping_obligation
                    select ?,shipment_id,organization_id,quote_id,26000,'BUSINESS','BR13-BUSINESS-LOCAL-01',
                        'VND','SENDER','CASH_ON_HANDOVER','UNPAID',?,1 from finance.cod_obligation where id=?
                    """,secondCharge,end,second);
                var planned=new ReviewedFreightCharges.Participants(org,reviewer,reviewer,courier,courier,cashier,
                        closer,assignment.actorId(),executor,payoutDuty,1);
                var other=ReviewedFreightCharges.committedBalances(source,another,planned);
                host.registerBean(JdbcFreightDeductionApproval.Balances.class, () -> (resource, document, review) -> {
                    assertSame(TransactionSynchronizationManager.getResource(source), resource);
                    if (multiple && document.shipment().equals(another)) return other.locked(resource,document,review);
                    assertTrue(document.equals(approveFreight) || document.equals(freight));
                    assertEquals(evidence,review);
                    return active.get();
                });
                host.registerBean(ReviewedFreightCharges.PayoutReview.class, () -> (holder, roles, payer) -> {
                    checkParticipants(holder,roles,payer);
                    if (denyReview.get()) throw new SecurityException();
                    payer.ifPresent(issued::add);
                });
                host.register(ReviewedFreightCharges.class);
            } else {
                var fee = new Deduction(org, freight.obligation(), randomUUID(), 1, 15, 53000, 52985, 0,
                        Control.CLEAR, Allocation.UNALLOCATED);
                freightApproval(fee);
                host.registerBean(JdbcSettlementApproval.Charges.class, () -> (resource, snapshot, reservation,payer) -> {
                    assertSame(TransactionSynchronizationManager.getResource(source), resource);
                    assertEquals(period, snapshot.id());
                    return new Deductions(org, period, List.of(fee));
                });
            }
            host.registerBean(JdbcSimulatedPayoutReceipts.Mode.class, () -> JdbcSimulatedPayoutReceipts.Mode.CREDIT);
            host.register(SettlementTestConfiguration.class);
            host.refresh();
            var periods = host.getBean(JdbcSettlementPeriod.class);
            var histories = host.getBean(JdbcSettlementHistory.class);
            var approvals = host.getBean(JdbcSettlementApproval.class);
            var gateway = host.getBean(JdbcSettlementPayout.class);
            var posting = host.getBean(JdbcSimulatedPayoutReceipts.class);
            var merchant = host.getBean(JdbcMerchantStatementReads.class);
            if (reviewedFreight) {
                var freightService=host.getBean(JdbcFreightDeductionApproval.class);
                assertThrows(IllegalStateException.class,()->tx.execute(s -> periods.summarize(proof,org,date)));
                denyReview.set(true);
                assertThrows(SecurityException.class,()->tx.execute(s -> freightService.approve(assigned,approveFreight,evidence)));
                assertEquals(0,freightCount());
                denyReview.set(false);
                var receipt=tx.execute(s -> freightService.approve(assigned,approveFreight,evidence));
                assertEquals(receipt,tx.execute(s -> freightService.receipt(assigned,findFreight,evidence)).orElseThrow());
                assertEquals(1,freightCount());
                if (multiple) {
                    assertThrows(IllegalStateException.class,()->tx.execute(s -> periods.summarize(proof,org,date)));
                    // Late HOLD excludes this shipment alone. Missing evidence on a clear shipment still blocks.
                    tx.executeWithoutResult(s -> {
                        control(second,2,true);
                        var partial=periods.preview(proof,org,date);
                        assertEquals(sharedReceipt ? 292_678 : 97000,partial.netVnd());
                        assertEquals(List.of(first),partial.items().stream().map(item->item.obligation()).toList());
                        s.setRollbackOnly();
                    });
                    var secondReceipt=tx.execute(s -> freightService.approve(assigned,secondApproval,secondReview));
                    assertEquals(26000,secondReceipt.approvedVnd());
                    assertEquals(2,freightCount());
                }
            }
            var preview = tx.execute(s -> periods.summarize(proof, org, date));
            assertEquals(new SettlementFreight(expectedFreight, 0, 0, expectedFreight), SettlementFreight.preview(preview));
            var prepare = new Original(new Operation(org, Action.PREPARE, randomUUID()),
                    period, date, null, 0, preview.sourceDigest());
            var prepared = tx.execute(s -> periods.prepareReviewed(new Proof(prepare.command()), prepare));
            var read = new Operation(org, Action.READ, null);
            var stored = tx.execute(s -> histories.onDate(new Proof(approver, read), org, date)).orElseThrow();
            var reserved = new SettlementFreight(expectedFreight, expectedFreight, 0, 0);
            assertEquals(reserved, SettlementFreight.history(stored));
            assertEquals(preview.sourceDigest(), stored.sourceDigest());
            var approve = new Original(new Operation(org, Action.APPROVE, randomUUID()),
                    prepared.reference(), null, prepared.settlement(), 1, stored.sourceDigest());
            var approved = tx.execute(s -> approvals.approvePrepared(new Proof(approver, approve.command()), approve));
            var ready = tx.execute(s -> histories.onDate(new Proof(executor, read), org, date)).orElseThrow();
            assertEquals(reserved, SettlementFreight.history(ready));
            var request = new JdbcSettlementPayout.Request(org, ready.settlement(), approved.reference(),
                    2, ready.sourceDigest(), randomUUID());
            var signer = new ExecutorProof(executor, request);
            var original = new Original(signer.issued.operation(), approved.reference(), null,
                    ready.settlement(), 2, ready.sourceDigest());
            if (reviewedFreight) {
                var replacement=new ExecutorProof(randomUUID(),request);
                assertThrows(SecurityException.class,()->tx.execute(s -> gateway.requestApproved(replacement,original)));
                assertTrue(issued.isEmpty());
                denyReview.set(true);
                assertThrows(SecurityException.class,()->tx.execute(s -> gateway.requestApproved(signer,original)));
                denyReview.set(false);
                assertEquals(2,journalSize());
            }
            var intent = tx.execute(s -> gateway.requestApproved(signer, original));
            assertEquals(expectedNet, intent.netVnd());
            assertEquals(JdbcSettlementPayout.Status.AWAITING_RESULT,
                    tx.execute(s -> gateway.recover(signer, request)).status());
            assertEquals(0, db.queryForObject("select count(*) from finance.cod_simulated_payout_receipt", Integer.class));
            if (reviewedFreight) {
                assertEquals(Collections.nCopies(multiple ? 2 : 1,signer.issued),issued);
                denyReview.set(true);
                assertThrows(SecurityException.class,()->tx.execute(s -> posting.post(signer,original,intent.reference())));
                assertEquals(0,db.queryForObject("select count(*) from finance.cod_simulated_payout_receipt",Integer.class));
                denyReview.set(false);
                // The live balance may be unchanged when its supporting proof is revoked.
                assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s -> {
                    posting.post(signer,original,intent.reference());
                    db.update("insert into finance.cod_review_evidence(obligation_id,kind,revision) values(?,'REVOKE',4)",first);
                }));
                assertEquals(0,db.queryForObject("select count(*) from finance.cod_simulated_payout_receipt",Integer.class));
                assertEquals(0,db.queryForObject("select count(*) from finance.cod_review_evidence where kind='REVOKE'",Integer.class));
                assertEquals(Collections.nCopies(multiple ? 4 : 2,signer.issued),issued);
                var before=active.get();
                assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s -> {
                    posting.post(signer, original, intent.reference());
                    active.set(balance(before.quote(),1,0,52999,Control.CLEAR));
                }));
                assertEquals(0,db.queryForObject("select count(*) from finance.cod_simulated_payout_receipt",Integer.class));
                assertEquals(JdbcSettlementPayout.Status.AWAITING_RESULT,tx.execute(s -> gateway.recover(signer,request)).status());
                active.set(before);
            }
            var result = tx.execute(s -> posting.post(signer, original, intent.reference()));
            // Request, revoked proof, changed balance and final posting all check the same payer.
            if (reviewedFreight) assertEquals(Collections.nCopies(multiple ? 8 : 4,signer.issued),issued);
            // A posting without a reconciled result event cannot discharge the reserved freight.
            assertEquals(reserved, SettlementFreight.history(tx.execute(s ->
                    histories.onDate(new Proof(executor, read), org, date)).orElseThrow()));
            var paid = tx.execute(s -> gateway.recover(signer, request));
            assertEquals(result.receipt(), paid.resultReceipt());
            assertEquals(paid, tx.execute(s -> gateway.recover(signer, request)));
            var reloaded = new JdbcSettlementHistory(source, "TEST", zone, posting);
            assertEquals(new SettlementFreight(0, 0, expectedFreight, 0), SettlementFreight.history(tx.execute(s ->
                    reloaded.onDate(new Proof(approver, read), org, date)).orElseThrow()));
            var statement = tx.execute(s -> merchant.onDate(() -> org, date)).orElseThrow();
            assertEquals(Payment.PAID, statement.payment());
            assertEquals(expectedNet, statement.netVnd());
            assertEquals(multiple ? 2 : 1, db.queryForObject("select count(*) from finance.cod_settlement_deduction", Integer.class));
            if (multiple) {
                assertEquals(sharedReceipt ? 691_356 : 220000,statement.grossVnd());
                assertEquals(79000,statement.deductionsVnd());
                assertEquals(2,statement.shipments().size());
                if (sharedReceipt) statement.shipments().forEach(item -> assertEquals(345_678,item.amountVnd()));
                assertEquals(Set.of(another,freight.shipment()),statement.shipments().stream()
                        .map(item->item.shipment()).collect(java.util.stream.Collectors.toSet()));
                var foreign=randomUUID();
                assertTrue(tx.execute(s -> merchant.onDate(()->foreign, date)).isEmpty());
            }
            assertEquals(1, db.queryForObject("select count(*) from finance.cod_simulated_payout_receipt", Integer.class));
        }
    }

    // H2 closed-period fixture. One request and one count cover three distinct collections, including the held one.
    private void sharedCountReceipt() {
        db.update("update finance.cod_reconciliation_period set matched_vnd=691356 where id=?",period);
        assertEquals(3,db.update("update finance.cod_obligation set amount_vnd=345678 where organization_id=?",org));
        assertEquals(3,db.update("""
            update finance.cod_reconciliation_line
               set expected_vnd=345678, collected_vnd=345678, accepted_vnd=345678,
                   (request_id,count_receipt_id)=(select request_id,count_receipt_id
                       from finance.cod_reconciliation_line where obligation_id=?)
             where period_id=?
            """,first,period));
        assertTrue(db.queryForObject("""
            select count(distinct collection_id)=3 and count(distinct request_id)=1
               and count(distinct count_receipt_id)=1 and sum(accepted_vnd)=1037034
              from finance.cod_reconciliation_line where period_id=?
            """,Boolean.class,period));
    }

    // H2 query fixture only. Two eligible shipments and one excluded from the closed period.
    private void reviewedLines(UUID another,JdbcFreightDeductionApproval.Review secondReview) {
        singleMatchedShipment();
        db.update("update finance.cod_reconciliation_period set matched_vnd=220000");
        db.update("update finance.cod_obligation set amount_vnd=70000 where id=?",second);
        db.update("update finance.cod_reconciliation_line set outcome='MATCHED',exclusion_reason=null,expected_vnd=70000,collected_vnd=70000,accepted_vnd=70000 where obligation_id=?",second);
        db.update("update finance.cod_reconciliation_line set exclusion_reason='FINANCIAL_HOLD',accepted_vnd=expected_vnd where outcome='EXCLUDED'");
        var control=db.queryForObject("select evidence_id from finance.cod_control_revision where obligation_id=?",UUID.class,second);
        db.update("""
            insert into finance.cod_review_evidence
            (id,organization_id,shipment_id,obligation_id,revision,kind,source_id,source_version,actor_id,
             business_date,valid_until,disputed,held,restricted,charge_vnd,paid_vnd,deducted_vnd)
            values (random_uuid(),?,?,?,1,'COVERAGE',random_uuid(),1,null,null,null,null,null,null,null,null,null),
                   (random_uuid(),?,?,?,2,'CONTROL',?,1,?,?,?,false,false,false,null,null,null),
                   (?,?,?,?,3,'BALANCE',random_uuid(),1,?,?,?,null,null,null,26000,0,0)
            """,org,another,second,org,another,second,control,reviewer,date,
            end.plusSeconds(86400),secondReview.sourceReceipt(),org,another,second,reviewer,date,end.plusSeconds(86400));
    }

    // H2 query fixture only. One eligible shipment and no allocation of excluded lines.
    private void singleMatchedShipment() {
        db.execute("""
                create table finance.cod_review_evidence(
                    id uuid, organization_id uuid, shipment_id uuid, obligation_id uuid,
                    revision bigint, kind varchar, source_id uuid, source_version bigint, actor_id uuid,
                    business_date date, valid_until timestamp with time zone, disputed boolean, held boolean,
                    restricted boolean, charge_vnd bigint, paid_vnd bigint, deducted_vnd bigint,
                    xmin bigint default 1, environment varchar default 'TEST', policy_version varchar default 'DEC-19')
                """);
        db.update("""
                insert into finance.cod_review_evidence
                    (id,organization_id,shipment_id,obligation_id,revision,kind,source_id,source_version,actor_id,
                     business_date,valid_until,disputed,held,restricted,charge_vnd,paid_vnd,deducted_vnd)
                values (random_uuid(),?,?,?,1,'COVERAGE',random_uuid(),1,null,null,null,null,null,null,null,null,null),
                       (random_uuid(),?,?,?,2,'CONTROL',?,1,?,?,?,false,false,false,null,null,null),
                       (?,?,?,?,3,'BALANCE',random_uuid(),1,?,?,?,null,null,null,53000,0,0)
                """,org,freight.shipment(),first,org,freight.shipment(),first,controlsReceipt,reviewer,date,
                end.plusSeconds(86400),evidence.sourceReceipt(),org,freight.shipment(),first,reviewer,date,end.plusSeconds(86400));
        db.update("update finance.cod_reconciliation_period set matched_vnd=150000 where id=?",period);
        db.update("update finance.cod_obligation set amount_vnd=150000 where id=?",first);
        db.update("update finance.cod_reconciliation_line set expected_vnd=150000,collected_vnd=150000,accepted_vnd=150000 where obligation_id=?",first);
        db.update("update finance.cod_reconciliation_line set outcome='EXCLUDED',exclusion_reason='DISCREPANCY',accepted_vnd=10 where obligation_id=?",second);
    }

    private void verifyPostingViews(JdbcSimulatedPayoutReceipts posting,Original input,UUID attempt,
                                    String stage,Payment payment,UUID receipt) {
        var history=new JdbcSettlementHistory(source,"TEST",zone,posting);
        var statement=new JdbcMerchantStatementReads(source,"TEST",zone,posting);
        var read=new Operation(org,Action.READ,null);
        var own=tx.execute(s->history.lookup(new Proof(executor,read),input)).orElseThrow();
        assertEquals(attempt,own.reference());
        assertEquals(stage,own.stage().name());
        assertEquals(receipt,own.resultReceipt());
        assertTrue(tx.execute(s->history.lookup(new Proof(approver,read),input)).isEmpty());
        var event=tx.execute(s->history.onDate(new Proof(approver,read),org,date))
                .orElseThrow().events().getLast();
        assertEquals(stage,event.stage().name());
        assertEquals(receipt,event.resultReceipt());
        var merchant=tx.execute(s->statement.detail(()->org,input.settlement())).orElseThrow();
        assertEquals(payment,merchant.payment());
        assertEquals(own.netVnd(),merchant.netVnd());
        var foreign=randomUUID();
        assertTrue(tx.execute(s->statement.detail(()->foreign,input.settlement())).isEmpty());
    }

    @Test void simulatedPostingRequiresTheOriginalIntentAndRecoversOnceAfterResponseLoss() {
        var request=authorizePayout();
        var signer=new ExecutorProof(executor,request);
        var input=new Original(signer.issued.operation(),request.approval(),null,request.settlement(),2,request.digest());
        var posting=simulator(JdbcSimulatedPayoutReceipts.Mode.CREDIT,()->true);
        var gateway=new JdbcSettlementPayout(source,"TEST",zone,(resource,snapshot,batch,payer)->ledger.deductions(),posting);
        assertThrows(IllegalStateException.class,()->tx.execute(s->posting.post(signer,input,randomUUID())));
        var intent=tx.execute(s->gateway.request(signer,request));
        assertThrows(IllegalStateException.class,()->tx.execute(s->posting.post(signer,input,randomUUID())));
        var wrong=new Original(input.command(),input.reference(),null,input.settlement(),2,"0".repeat(64));
        assertThrows(IllegalStateException.class,()->tx.execute(s->posting.post(signer,wrong,intent.attempt())));
        signer.samePerson=true;
        assertThrows(SecurityException.class,()->tx.execute(s->posting.post(signer,input,intent.attempt())));
        signer.samePerson=false;
        tx.executeWithoutResult(s->{
            posting.post(signer,input,intent.attempt());
            s.setRollbackOnly();
        });
        assertTrue(tx.execute(s->posting.original(org,intent.attempt(),request.key())).isEmpty());
        var receipt=tx.execute(s->posting.post(signer,input,intent.attempt()));
        assertTrue(receipt.succeeded());
        assertEquals(intent.amountVnd(),receipt.amountVnd());
        verifyPostingViews(posting,input,intent.attempt(),"PAYOUT_REQUESTED",Payment.AWAITING_RESULT,null);
        tx.executeWithoutResult(s->{
            assertEquals(receipt.receipt(),gateway.recover(signer,request).resultReceipt());
            s.setRollbackOnly();
        });
        verifyPostingViews(posting,input,intent.attempt(),"PAYOUT_REQUESTED",Payment.AWAITING_RESULT,null);
        assertEquals(3,journalSize());
        assertEquals(receipt,tx.execute(s->posting.original(org,intent.attempt(),request.key()).orElseThrow()));
        assertThrows(IllegalStateException.class,()->tx.execute(s->posting.original(randomUUID(),intent.attempt(),request.key())));
        assertThrows(IllegalStateException.class,()->tx.execute(s->posting.original(org,intent.attempt(),randomUUID())));
        assertThrows(IllegalStateException.class,()->tx.execute(s->posting.lookup(org,intent.attempt(),randomUUID())));
        var paid=tx.execute(s->gateway.recover(signer,request));
        assertEquals("PAID",paid.status().name());
        assertEquals(receipt.receipt(),paid.resultReceipt());
        assertEquals(paid,tx.execute(s->gateway.recover(signer,request)));
        assertEquals(receipt,tx.execute(s->posting.post(signer,input,intent.attempt())));
        verifyPostingViews(posting,input,intent.attempt(),"SUCCEEDED",Payment.PAID,receipt.receipt());
        assertEquals(4,journalSize());
        assertEquals(1,db.queryForObject("select count(*) from finance.cod_simulated_payout_receipt",Integer.class));
    }

    @Test void disabledOrRevokedPostingRollsBackAndDeclineCannotBecomePaid() {
        ledger = new Ledger(ledger.allocations(), new Deductions(org, period, List.of(
                new Deduction(org, freight.obligation(), randomUUID(), 1, 15, 15, 0, 0,
                        Control.CLEAR, Allocation.UNALLOCATED))));
        var request=authorizePayout();
        var signer=new ExecutorProof(executor,request);
        var input=new Original(signer.issued.operation(),request.approval(),null,request.settlement(),2,request.digest());
        var enabled=new java.util.concurrent.atomic.AtomicBoolean(true);
        var posting=simulator(JdbcSimulatedPayoutReceipts.Mode.DECLINE,enabled::get);
        var gateway=new JdbcSettlementPayout(source,"TEST",zone,(resource,snapshot,batch,payer)->ledger.deductions(),posting);
        var intent=tx.execute(s->gateway.request(signer,request));
        signer.revoked=true;
        assertThrows(SecurityException.class,()->tx.execute(s->posting.post(signer,input,intent.attempt())));
        signer.revoked=false;
        assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
            posting.post(signer,input,intent.attempt());
            enabled.set(false);
        }));
        assertFalse(enabled.get());
        enabled.set(true);
        assertEquals(0,db.queryForObject("select count(*) from finance.cod_simulated_payout_receipt",Integer.class));
        assertEquals(intent,tx.execute(s->gateway.recover(signer,request)));
        var receipt=tx.execute(s->posting.post(signer,input,intent.attempt()));
        assertFalse(receipt.succeeded());
        verifyPostingViews(posting,input,intent.attempt(),"PAYOUT_REQUESTED",Payment.AWAITING_RESULT,null);
        var declined=tx.execute(s->gateway.recover(signer,request));
        assertEquals("FAILED",declined.status().name());
        assertEquals(receipt.receipt(),declined.resultReceipt());
        verifyPostingViews(posting,input,intent.attempt(),"FAILED",Payment.FAILED,receipt.receipt());
        var reader = new JdbcSettlementHistory(source, "TEST", zone, posting);
        assertEquals(new SettlementFreight(15, 15, 0, 0), SettlementFreight.history(
                tx.execute(s -> reader.onDate(proof, org, date)).orElseThrow()));
        assertEquals(declined,tx.execute(s->gateway.request(signer,request)));
        assertEquals(4,journalSize());
    }

    @Test void payoutIntentIsUniqueAndUnknownResultNeverRetriesAPayment() {
        var request=authorizePayout();
        var signer=new ExecutorProof(executor,request);
        assertThrows(IllegalStateException.class,() -> tx.execute(s -> payouts.recover(signer,request)));
        assertEquals(2,journalSize());
        var intent=tx.execute(s -> payouts.request(signer,request));
        assertEquals(JdbcSettlementPayout.Status.AWAITING_RESULT,intent.status());
        assertEquals(150,intent.amountVnd());
        assertNull(intent.resultReceipt());
        ledger=null;
        control(null,2,true);
        assertEquals(intent,tx.execute(s -> payouts.request(signer,request)));
        assertEquals(0,results.lookups);
        assertEquals(intent,tx.execute(s -> payouts.recover(signer,request)));
        assertEquals(1,results.lookups);
        assertEquals(3,journalSize());
        var replacement=new JdbcSettlementPayout.Request(org,request.settlement(),request.approval(),2,
                request.digest(),randomUUID());
        assertThrows(IllegalStateException.class,() -> tx.execute(s ->
                payouts.request(new ExecutorProof(executor,replacement),replacement)));
        assertThrows(IllegalStateException.class,() -> tx.execute(s ->
                payouts.recover(new ExecutorProof(randomUUID(),request),request)));
        assertEquals(Payment.AWAITING_RESULT,tx.execute(s -> statements.detail(() -> org,request.settlement()))
                .orElseThrow().payment());
    }

    @Test void payoutRecoveryConfirmsOnlyTheOriginalReceiptAndRetainsOneAllocation() {
        settlementTables();
        var history=new JdbcSettlementHistory(source,"TEST",zone,results);
        var author=randomUUID();
        var prepare=review(preview());
        var writer=new Proof(author,new Operation(org,Action.PREPARE,prepare.key()));
        var batch=tx.execute(s -> reader.prepare(writer,prepare));
        var read=new Operation(org,Action.READ,null);
        var review=tx.execute(s -> history.onDate(new Proof(approver,read),org,date)).orElseThrow();
        assertEquals(batch.receipt(),review.events().getFirst().reference());
        var sign=new Operation(org,Action.APPROVE,randomUUID());
        var reviewer=new Proof(approver,sign);
        var first=review.events().getFirst().reference();
        var bad=new Original(sign,first,null,review.settlement(),1,"0".repeat(64));
        assertThrows(IllegalStateException.class,()->tx.execute(s -> approvals.approvePrepared(reviewer,bad)));
        assertEquals(1,journalSize());
        var accepted=new Original(sign,first,null,review.settlement(),1,review.sourceDigest());
        var approval=tx.execute(s -> approvals.approvePrepared(reviewer,accepted));
        var payable=tx.execute(s -> history.onDate(new Proof(executor,read),org,date)).orElseThrow();
        assertEquals(review.sourceDigest(),payable.sourceDigest());
        assertEquals(approval.reference(),payable.events().getLast().reference());
        var request=new JdbcSettlementPayout.Request(org,payable.settlement(),payable.events().getLast().reference(),
                2,payable.sourceDigest(),randomUUID());
        var signer=new ExecutorProof(executor,request);
        var original=new Original(signer.issued.operation(),request.approval(),null,
                request.settlement(),2,request.digest());
        var changed=new Original(original.command(),request.approval(),null,request.settlement(),2,"1".repeat(64));
        assertThrows(IllegalStateException.class,()->tx.execute(s -> payouts.requestApproved(signer,changed)));
        assertThrows(SecurityException.class,()->tx.execute(s ->
                payouts.requestApproved(new ExecutorProof(approver,request),original)));
        signer.samePerson=true;
        assertThrows(SecurityException.class,()->tx.execute(s -> payouts.requestApproved(signer,original)));
        assertEquals(2,journalSize());
        signer.samePerson=false;
        var pending=tx.execute(s -> payouts.requestApproved(signer,original));
        assertEquals("PAYOUT_REQUESTED",pending.stage().name());
        assertNull(pending.resultReceipt());
        var intent=tx.execute(s -> payouts.request(signer,request));
        assertEquals(intent.attempt(),pending.reference());
        var receipt=randomUUID();
        results.byKey=results.byId=new SettlementStatement.Result(org,request.settlement(),intent.attempt(),
                request.key(),receipt,150,true);
        var paid=tx.execute(s -> payouts.recover(signer,request));
        assertEquals(JdbcSettlementPayout.Status.PAID,paid.status());
        assertEquals(receipt,paid.resultReceipt());
        assertEquals(paid,tx.execute(s -> payouts.recover(signer,request)));
        assertEquals(paid,tx.execute(s -> payouts.request(signer,request)));
        var recovered=tx.execute(s -> payouts.requestApproved(signer,original));
        assertEquals("SUCCEEDED",recovered.stage().name());
        assertEquals(pending.reference(),recovered.reference());
        assertEquals(receipt,recovered.resultReceipt());
        assertEquals(4,journalSize());
        assertEquals(1,results.lookups);
        var merchant=new JdbcMerchantStatementReads(source,"TEST",zone,results);
        assertEquals(Payment.PAID,tx.execute(s -> merchant.detail(() -> org,paid.settlement())).orElseThrow().payment());
        signer.samePerson=true;
        assertThrows(SecurityException.class,() -> tx.execute(s -> payouts.recover(signer,request)));
        signer.samePerson=false;
        results.byId=null;
        assertThrows(IllegalArgumentException.class,() -> tx.execute(s -> payouts.request(signer,request)));
    }

    @Test void failedPayoutPreservesOutstandingAndRejectsMismatchedOrMissingEvidence() {
        var request=authorizePayout();
        var signer=new ExecutorProof(executor,request);
        var intent=tx.execute(s -> payouts.request(signer,request));
        var id=request.settlement();
        var attempt=intent.attempt();
        var key=request.key();
        var receipt=randomUUID();
        var failed=new SettlementStatement.Result(org,id,attempt,key,receipt,150,false);
        results.byKey=failed;
        assertThrows(IllegalStateException.class,() -> tx.execute(s -> payouts.recover(signer,request)));
        for (var wrong:List.of(new SettlementStatement.Result(org,id,attempt,key,receipt,151,true),
                new SettlementStatement.Result(randomUUID(),id,attempt,key,receipt,150,true),
                new SettlementStatement.Result(org,id,randomUUID(),key,receipt,150,true),
                new SettlementStatement.Result(org,id,attempt,randomUUID(),receipt,150,true),
                new SettlementStatement.Result(org,randomUUID(),attempt,key,receipt,150,true))) {
            results.byKey=results.byId=wrong;
            assertThrows(IllegalArgumentException.class,() -> tx.execute(s -> payouts.recover(signer,request)));
        }
        assertEquals(3,journalSize());
        results.byKey=results.byId=failed;
        var outcome=tx.execute(s -> payouts.recover(signer,request));
        assertEquals(JdbcSettlementPayout.Status.FAILED,outcome.status());
        assertEquals(outcome,tx.execute(s -> payouts.request(signer,request)));
        assertEquals(4,journalSize());
    }

    @Test void payoutRejectsSelfApprovalRevocationStaleDigestOrChangedControlsAndRollsBack() {
        var request=authorizePayout();
        var signer=new ExecutorProof(executor,request);
        assertThrows(SecurityException.class,() -> tx.execute(s ->
                payouts.request(new ExecutorProof(approver,request),request)));
        signer.samePerson=true;
        assertThrows(SecurityException.class,() -> tx.execute(s -> payouts.request(signer,request)));
        signer.samePerson=false;
        var stale=new JdbcSettlementPayout.Request(org,request.settlement(),request.approval(),2,"0".repeat(64),request.key());
        assertThrows(IllegalStateException.class,() -> tx.execute(s -> payouts.request(signer,stale)));
        signer.revokeAfterInsert=true;
        assertThrows(SecurityException.class,() -> tx.execute(s -> payouts.request(signer,request)));
        signer.revokeAfterInsert=false;
        assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s -> {
            payouts.request(signer,request);
            control(first,2,true);
        }));
        ledger=null;
        assertThrows(IllegalStateException.class,() -> tx.execute(s -> payouts.request(signer,request)));
        assertEquals(2,journalSize());
    }

    @Test void zeroNetAndReadOnlyAccessCannotCreatePayouts() {
        ledger=new Ledger(ledger.allocations(),new Deductions(org,period,List.of(
                new Deduction(org,randomUUID(),randomUUID(),1,150,150,0,0,Control.CLEAR,Allocation.UNALLOCATED))));
        var request=authorizePayout();
        var signer=new ExecutorProof(executor,request);
        assertThrows(IllegalStateException.class,() -> payouts.request(signer,request));
        var readOnly=new TransactionTemplate(tx.getTransactionManager());
        readOnly.setReadOnly(true);
        assertThrows(IllegalStateException.class,() -> readOnly.execute(s -> payouts.request(signer,request)));
        assertThrows(SecurityException.class,() -> tx.execute(s -> payouts.request(proof,request)));
        assertThrows(IllegalStateException.class,() -> tx.execute(s -> payouts.request(signer,request)));
        assertEquals(2,journalSize());
    }

    @Test void approveCommittedBatchOnceAndRecoverOnlyTheSameCommandUnderLiveAuthority() {
        settlementTables();
        var request=approvalRequest();
        var actor=new Proof(new Operation(org,Action.APPROVE,request.key()));
        var command=new Original(actor.assignment.operation(),request.preparation(),null,
                request.settlement(),1,request.digest());
        var approved=tx.execute(s -> approvals.approvePrepared(actor,command));
        assertEquals(command,approved.original());
        assertEquals("APPROVED",approved.stage().name());
        assertNull(approved.resultReceipt());
        var receipt=tx.execute(s -> approvals.approve(actor,request));
        assertEquals(receipt.approval(),approved.reference());
        assertEquals(2,receipt.revision());
        assertEquals(150,receipt.netVnd());
        assertEquals(request.settlement(),receipt.settlement());
        assertEquals(receipt.approval(),db.queryForObject(
                "select id from finance.cod_settlement_event where revision=2",UUID.class));
        assertEquals(Payment.APPROVED,tx.execute(s -> statements.detail(() -> org,receipt.settlement()))
                .orElseThrow().payment());
        ledger=null;
        control(null,2,true);
        assertEquals(receipt,tx.execute(s -> approvals.approve(actor,request)));
        assertEquals(approved,tx.execute(s -> approvals.approvePrepared(actor,command)));
        var changed=new JdbcSettlementApproval.Request(org,request.settlement(),request.preparation(),1,
                "0".repeat(64),request.key());
        assertEquals("SETTLEMENT_KEY_CONFLICT",assertThrows(IllegalStateException.class,
                () -> tx.execute(s -> approvals.approve(actor,changed))).getMessage());
        assertThrows(IllegalStateException.class,() -> tx.execute(s ->
                approvals.approve(new Proof(actor.assignment.operation()),request)));
        var revoked=new Proof(actor.assignment.actorId(),actor.assignment.operation());
        revoked.revoke=true;
        assertThrows(SecurityException.class,() -> tx.execute(s -> approvals.approve(revoked,request)));
        assertEquals(2,db.queryForObject("select count(*) from finance.cod_settlement_event",Integer.class));
    }

    @Test void approvalRejectsUnverifiedReplacedOrStaleInputsEvenAtSameNet() {
        settlementTables();
        var fee=new Deduction(org,randomUUID(),randomUUID(),1,15,20,5,0,Control.CLEAR,Allocation.UNALLOCATED);
        freightApproval(fee);
        ledger=new Ledger(ledger.allocations(),new Deductions(org,period,List.of(fee)));
        var original=ledger;
        var request=approvalRequest();
        var actor=new Proof(new Operation(org,Action.APPROVE,request.key()));
        Runnable approve=() -> tx.execute(s -> approvals.approve(actor,request));
        ledger=null;
        assertThrows(IllegalStateException.class,approve::run);
        var replacement=new Deduction(org,fee.charge(),randomUUID(),2,15,20,5,0,Control.CLEAR,Allocation.UNALLOCATED);
        for (var stale:List.of(new Deductions(org,period,List.of(replacement)),new Deductions(org,period,List.of()),
                new Deductions(randomUUID(),period,List.of(fee)),new Deductions(org,randomUUID(),List.of(fee)))) {
            ledger=new Ledger(original.allocations(),stale);
            assertEquals("SETTLEMENT_REVIEW_STALE",assertThrows(IllegalStateException.class,approve::run).getMessage());
        }
        ledger=original;
        control(second,2,false);
        assertEquals("SETTLEMENT_REVIEW_STALE",assertThrows(IllegalStateException.class,approve::run).getMessage());
        assertEquals(1,db.queryForObject("select count(*) from finance.cod_settlement_event",Integer.class));
    }

    @Test void approvalRollsBackOnRevocationAfterAppendOrControlChangeAtCommit() {
        settlementTables();
        var request=approvalRequest();
        var actor=new Proof(new Operation(org,Action.APPROVE,request.key()));
        var revoked=new CodSettlementAccess() {
            public Assignment requireCurrent(Object resource,Operation operation) {
                if (db.queryForObject("select count(*) from finance.cod_settlement_event where revision=2",
                        Integer.class)>0) throw new SecurityException();
                return actor.requireCurrent(resource,operation);
            }
            public void requireDistinct(Object resource,Operation operation,UUID approver) { fail(); }
        };
        assertThrows(SecurityException.class,() -> tx.execute(s -> approvals.approve(revoked,request)));
        assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s -> {
            approvals.approve(actor,request);
            control(null,2,true);
        }));
        assertEquals(1,db.queryForObject("select count(*) from finance.cod_settlement_event",Integer.class));
        assertTrue(tx.execute(s -> statements.detail(() -> org,request.settlement())).isEmpty());
        assertEquals(150,tx.execute(s -> approvals.approve(actor,request)).netVnd());
    }

    private UUID freightTables() {
        var quote=originalFreight();
        db.execute("""
                create table finance.freight_transaction(receipt_id uuid,obligation_id uuid,organization_id uuid,
                    shipment_id uuid,policy text,revision bigint,amount_vnd bigint,charge_vnd bigint,paid_vnd bigint,
                    deducted_vnd bigint,source_receipt_ref uuid unique,
                    recorded_at timestamp with time zone default clock_timestamp(),xmin bigint default 1,
                    actor_id uuid,operation_key uuid unique,content_digest binary(32),currency text,
                    assignment_id uuid,assignment_version bigint,audit_id uuid,reason_code text)
                """);
        return quote;
    }

    // Query contract only. Simulate damaged evidence that the PostgreSQL guards normally reject.
    private void freightApproval(Deduction fee) {
        freightTables();
        db.update("update finance.pilot_shipping_obligation set id=?,amount_vnd=?",fee.charge(),fee.chargeVnd());
        db.update("""
                insert into finance.freight_transaction(receipt_id,obligation_id,organization_id,shipment_id,policy,
                    revision,amount_vnd,charge_vnd,paid_vnd,deducted_vnd,source_receipt_ref,recorded_at,xmin)
                values(?,?,?,?,'DEC-19',?,?,?,?,?,?,?,1)
                """,
                fee.evidence(),fee.charge(),org,freight.shipment(),fee.version(),fee.approvedVnd(),
                fee.chargeVnd(),fee.paidVnd(),fee.deductedVnd(),randomUUID(),end);
    }

    private final Binding approveFreight=new Binding(org,freight.shipment(),freight.obligation(),
            FreightAdjustmentAccess.Action.APPROVE,randomUUID());
    private final Binding findFreight=new Binding(org,freight.shipment(),freight.obligation(),
            FreightAdjustmentAccess.Action.RECEIPT,approveFreight.originalKey());
    private final FreightAdjustmentAccess assigned=(resource,document) -> {
        assertSame(TransactionSynchronizationManager.getResource(source),resource);
        return new Assignment(assignment.actorId(),assignment.assignmentId(),1,document);
    };
    private final JdbcFreightDeductionApproval.Review evidence=new JdbcFreightDeductionApproval.Review(randomUUID(),1);
    private final JdbcFreightDeductionApproval.Review controlEvidence=new JdbcFreightDeductionApproval.Review(controlsReceipt,1);
    private final Roster roster=new Roster(courier,courier,cashier,closer,assignment.actorId(),executor,payoutDuty,1);
    private final JdbcFreightDeductionApproval.Checks checks=new JdbcFreightDeductionApproval.Checks(
            controlEvidence,reviewer,reviewer,roster);

    private void checkDuty(Object holder,UUID scope,JdbcFreightDeductionApproval.Checks locked,
                           Optional<CodSettlementAccess.Assignment> payer) {
        assertSame(TransactionSynchronizationManager.getResource(source),holder);
        assertEquals(org,scope);
        assertEquals(checks,locked);
        payer.ifPresent(value -> roster.requirePayer(value,scope));
    }

    private void checkParticipants(Object holder,ReviewedFreightCharges.Participants roles,
                                   Optional<CodSettlementAccess.Assignment> payer) {
        assertSame(TransactionSynchronizationManager.getResource(source),holder);
        assertEquals(new ReviewedFreightCharges.Participants(org,reviewer,reviewer,courier,courier,cashier,
                closer,assignment.actorId(),executor,payoutDuty,1),roles);
        payer.ifPresent(value -> roster.requirePayer(value,org));
    }

    private Balance balance(UUID quote,long paid,long deducted,long amount,Control control) {
        return new Balance(org,freight.shipment(),freight.obligation(),quote,evidence,period,date,zone,
                53000,paid,deducted,amount,"APPROVED_FREIGHT",control,checks);
    }

    private int freightCount() {
        return db.queryForObject("select count(*) from finance.freight_transaction",Integer.class);
    }

    @Test void freightApprovalRecoversOnlyCommittedOriginalForAuthorizedActorAndContent() {
        settlementTables();
        var original=balance(freightTables(),52985,0,15,Control.CLEAR);
        var service=new JdbcFreightDeductionApproval(source,"TEST",results,this::checkDuty,(resource,document,review) -> {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            assertEquals(approveFreight,document);
            assertEquals(evidence,review);
            return original;
        });
        assertTrue(tx.execute(s -> service.receipt(assigned,findFreight,evidence)).isEmpty());
        var receipt=tx.execute(s -> service.approve(assigned,approveFreight,evidence));
        assertEquals(15,receipt.approvedVnd());
        var recover=new JdbcFreightDeductionApproval(source,"TEST",results,this::checkDuty,(r,b,v) -> fail("Recovery cannot re-approve"));
        assertEquals(receipt,tx.execute(s -> recover.receipt(assigned,findFreight,evidence)).orElseThrow());
        assertEquals(receipt,tx.execute(s -> recover.approve(assigned,approveFreight,evidence)));
        var changed=new JdbcFreightDeductionApproval.Review(randomUUID(),1);
        assertEquals("FREIGHT_KEY_CONFLICT",assertThrows(IllegalStateException.class,() ->
                tx.execute(s -> recover.approve(assigned,approveFreight,changed))).getMessage());
        var actor=randomUUID();
        assertThrows(SecurityException.class,() -> tx.execute(s -> recover.receipt(
                (r,b) -> new Assignment(actor,assignment.assignmentId(),1,b),findFreight,evidence)));
        assertThrows(SecurityException.class,() -> tx.execute(s -> recover.approve(assigned,findFreight,evidence)));
        tx.executeWithoutResult(s -> {
            db.update("update finance.freight_transaction set xmin=2");
            assertThrows(IllegalStateException.class,() -> recover.receipt(assigned,findFreight,evidence));
            s.setRollbackOnly();
        });
        assertEquals(1,freightCount());
        assertEquals(0,journalSize());
        var fee=new Deduction(org,freight.obligation(),receipt.id(),receipt.revision(),receipt.approvedVnd(),
                original.chargeVnd(),original.paidVnd(),0,Control.CLEAR,Allocation.UNALLOCATED);
        var live=JdbcSettlementPeriod.withJournal(source,"TEST",zone,(r,p)->new Deductions(org,period,List.of(fee)));
        var snapshot=tx.execute(s->live.preview(proof,org,date));
        assertEquals(135,snapshot.netVnd());
        var prepare=review(snapshot);
        var writer=new Proof(new Operation(org,Action.PREPARE,prepare.key()));
        tx.execute(s->live.prepare(writer,prepare));
        assertThrows(IllegalStateException.class,()->tx.execute(s->live.preview(proof,org,date)));
        assertEquals(receipt,tx.execute(s->recover.receipt(assigned,findFreight,evidence)).orElseThrow());
        assertEquals(1,freightCount());
        assertEquals(1,journalSize());
    }

    @Test void freightReviewRequiresSeparateCurrentEvidenceFromOneIndependentReviewer() {
        settlementTables();
        var quote=freightTables();
        assertThrows(IllegalStateException.class,()->new JdbcFreightDeductionApproval.Checks(
                controlEvidence,reviewer,randomUUID(),roster));
        assertThrows(IllegalStateException.class,()->new JdbcFreightDeductionApproval.Checks(
                null,reviewer,reviewer,roster));
        assertEquals(5,roster.participants().size());
        assertThrows(IllegalStateException.class,()->new Roster(courier,null,cashier,closer,assignment.actorId(),executor,payoutDuty,1));
        assertThrows(SecurityException.class,()->new Roster(courier,courier,courier,closer,assignment.actorId(),executor,payoutDuty,1));
        var op=new Operation(org,Action.PAYOUT,randomUUID());
        for (var wrong:List.of(new CodSettlementAccess.Assignment(executor,randomUUID(),1,op),
                new CodSettlementAccess.Assignment(executor,payoutDuty,2,op),
                new CodSettlementAccess.Assignment(executor,payoutDuty,1,new Operation(org,Action.READ,null)))) {
            assertThrows(SecurityException.class,()->roster.requirePayer(wrong,org));
        }
        for (var actor:roster.participants()) {
            var sameActor=new JdbcFreightDeductionApproval.Checks(controlEvidence,actor,actor,roster);
            var service=new JdbcFreightDeductionApproval(source,"TEST",results,this::checkDuty,(r,b,v) ->
                    new Balance(org,b.shipment(),b.obligation(),quote,v,period,date,zone,53000,0,0,
                            53000,"APPROVED_FREIGHT",Control.CLEAR,sameActor));
            assertThrows(SecurityException.class,()->tx.execute(s->service.approve(assigned,approveFreight,evidence)));
        }
        var reused=new JdbcFreightDeductionApproval.Checks(evidence,reviewer,reviewer,roster);
        assertThrows(IllegalStateException.class,()->new Balance(org,freight.shipment(),freight.obligation(),quote,
                evidence,period,date,zone,53000,0,0,53000,"APPROVED_FREIGHT",Control.CLEAR,reused));
        var service=new JdbcFreightDeductionApproval(source,"TEST",results,this::checkDuty,(r,b,v)->balance(quote,0,0,53000,Control.CLEAR));
        var substitute=randomUUID();
        assertThrows(SecurityException.class,()->tx.execute(s->service.approve(
                (r,b)->new Assignment(substitute,assignment.assignmentId(),1,b),approveFreight,evidence)));
        for (var change:List.of("actor_id=random_uuid()","evidence_id=random_uuid()","evidence_version=2","valid_until=recorded_at")) {
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
                service.approve(assigned,approveFreight,evidence);
                assertEquals(1,freightCount());
                db.update("update finance.cod_control_revision set "+change+" where obligation_id=?",first);
            }));
            assertEquals(0,freightCount());
        }
        assertEquals(53000,tx.execute(s->service.approve(assigned,approveFreight,evidence)).approvedVnd());
        assertEquals(1,freightCount());
    }

    /** Joined V98.4 negative read only. No control, balance or approval is persisted. */
    public static void verifyMissingChecks(java.sql.Connection connection,UUID org,UUID shipment,
                                           UUID freight,UUID quote) {
        var jdbc=new JdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection,true));
        var reviewer=randomUUID();
        var approver=randomUUID();
        var controls=new JdbcFreightDeductionApproval.Review(randomUUID(),1);
        var checks=new JdbcFreightDeductionApproval.Checks(controls,reviewer,reviewer,
                new Roster(randomUUID(),randomUUID(),randomUUID(),randomUUID(),approver,randomUUID(),randomUUID(),1));
        var amount=jdbc.queryForObject("select amount_vnd from finance.pilot_shipping_obligation where id=?",
                Long.class,freight);
        var cod=jdbc.queryForObject("select id from finance.cod_obligation where shipment_id=? and organization_id=?",
                UUID.class,shipment,org);
        var probe=new Balance(org,shipment,freight,quote,new JdbcFreightDeductionApproval.Review(randomUUID(),1),
                randomUUID(),LocalDate.of(2026,12,18),SettlementTestConfiguration.ZONE,amount,0,0,amount,
                "UNISSUED_TEST",Control.CLEAR,checks);
        var denied=assertThrows(IllegalStateException.class,()->JdbcFreightDeductionApproval.requireChecks(
                jdbc,probe,cod,approver));
        assertEquals("FREIGHT_APPROVAL_UNAVAILABLE",denied.getMessage());
    }

    @Test void freightApprovalRejectsMissingOrStaleBalanceAndRollsBackOnLateChange() {
        settlementTables();
        var quote=freightTables();
        assertThrows(IllegalStateException.class,() -> balance(quote,53000,0,1,Control.CLEAR));
        assertThrows(IllegalStateException.class,() -> balance(quote,52980,5,16,Control.CLEAR));
        assertThrows(IllegalStateException.class,() -> balance(quote,0,0,53000,Control.BLOCKED));
        assertThrows(IllegalStateException.class,() -> balance(quote,52980,5,14,Control.CLEAR));
        assertEquals(15,balance(quote,52980,5,15,Control.CLEAR).requestedVnd());
        var current=new java.util.concurrent.atomic.AtomicReference<Balance>();
        var service=new JdbcFreightDeductionApproval(source,"TEST",results,this::checkDuty,(r,b,v) -> current.get());
        Runnable approve=() -> tx.execute(s -> service.approve(assigned,approveFreight,evidence));
        assertThrows(IllegalStateException.class,approve::run);
        current.set(balance(randomUUID(),0,0,53000,Control.CLEAR));
        assertThrows(IllegalStateException.class,approve::run);
        current.set(balance(quote,0,5,52995,Control.CLEAR));
        assertThrows(IllegalStateException.class,approve::run);
        current.set(balance(quote,0,0,53000,Control.CLEAR));
        for (String change:List.of(
                "update finance.cod_reconciliation_period set business_date=business_date+1",
                "update finance.cod_reconciliation_period set xmin=2",
                "update finance.cod_reconciliation_line set collected_vnd=1 where expected_vnd=100",
                "update finance.cod_obligation set quote_id=random_uuid() where amount_vnd=100",
                "update finance.cod_obligation set booking_operation_key=null where amount_vnd=100",
                "update finance.cod_obligation set booking_operation_key=cast('00000000-0000-0000-0000-000000000000' as uuid) where amount_vnd=100",
                "update finance.cod_collection set courier_id=random_uuid()",
                "update finance.cod_remittance_request set courier_id=random_uuid()",
                "update finance.cod_count_receipt set cashier_id=random_uuid()",
                "update finance.cod_count_receipt set request_id=random_uuid()",
                "update finance.cod_collection set obligation_id=random_uuid()",
                "delete from finance.cod_count_receipt",
                "update finance.cod_control_revision set held=true where obligation_id is null",
                "update finance.cod_control_revision set disputed=true where obligation_id is not null",
                "delete from finance.cod_control_revision where obligation_id is not null",
                "insert into finance.cod_settlement_item(obligation_id,shipment_id,included) "+
                        "select obligation_id,shipment_id,true from finance.cod_reconciliation_line where expected_vnd=100")) {
            tx.executeWithoutResult(s->{
                db.update(change);
                assertThrows(IllegalStateException.class,()->service.approve(assigned,approveFreight,evidence),change);
                assertEquals(0,freightCount());
                s.setRollbackOnly();
            });
        }
        assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
            service.approve(assigned,approveFreight,evidence);
            control(first,2,true);
        }));
        assertEquals(0,freightCount());
        assertThrows(SecurityException.class,() -> tx.execute(s -> service.approve((r,b) -> {
            if (freightCount()>0) throw new SecurityException();
            return assigned.requireCurrent(r,b);
        },approveFreight,evidence)));
        assertEquals(0,freightCount());
        assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s -> {
            service.approve(assigned,approveFreight,evidence);
            assertEquals(1,freightCount());
            current.set(balance(quote,1,0,52999,Control.CLEAR));
        }));
        assertEquals(0,freightCount());
    }

    @Test void nextFreightRevisionRequiresExactCommittedSettlementAllocation() {
        verifyEarlierDeduction(45);
    }

    @Test void zeroNetEarlierDeductionRequiresApprovalButNoPayout() {
        verifyEarlierDeduction(15);
    }

    private void verifyEarlierDeduction(long gross) {
        settlementTables();
        // A partial allocation already recorded under an earlier policy stays immutable.
        var fee=new Deduction(org,freight.obligation(),randomUUID(),1,15,53000,0,0,Control.CLEAR,Allocation.UNALLOCATED);
        freightApproval(fee);
        var quote=db.queryForObject("select quote_id from finance.pilot_shipping_obligation where id=?",
                UUID.class,freight.obligation());
        var service=new JdbcFreightDeductionApproval(source,"TEST",results,this::checkDuty,(r,b,v) ->
                new Balance(org,b.shipment(),b.obligation(),quote,v,period,date,zone,53000,0,15,
                        52985,"APPROVED_FREIGHT",Control.CLEAR,checks));
        var next=new JdbcFreightDeductionApproval.Review(randomUUID(),2);
        var command=new Binding(org,freight.shipment(),freight.obligation(),approveFreight.action(),randomUUID());
        Runnable approveNext=() -> tx.execute(s -> service.approve(assigned,command,next));
        assertThrows(IllegalStateException.class,approveNext::run);
        // Prior-period H2 history only. Do not allocate this period's COD item a second time.
        var previous=randomUUID();
        db.update("insert into finance.cod_settlement(settlement_id,period_id,organization_id) values(?,?,?)",
                previous,randomUUID(),org);
        db.update("""
                insert into finance.cod_settlement_deduction(settlement_id,charge_id,evidence_id,evidence_version,
                    charge_vnd,paid_vnd,deducted_vnd,approved_vnd) values(?,?,?,?,?,?,?,?)
                """,previous,fee.charge(),fee.evidence(),fee.version(),fee.chargeVnd(),fee.paidVnd(),
                fee.deductedVnd(),fee.approvedVnd());
        for (var change:List.of("xmin=2","approved_vnd=14","settlement_id=random_uuid()")) {
            tx.executeWithoutResult(s -> {
                db.update("update finance.cod_settlement_deduction set "+change);
                assertThrows(IllegalStateException.class,() -> service.approve(assigned,command,next),change);
                s.setRollbackOnly();
            });
        }
        tx.executeWithoutResult(s -> {
            db.update("update finance.cod_settlement set organization_id=random_uuid()");
            assertThrows(IllegalStateException.class,() -> service.approve(assigned,command,next));
            s.setRollbackOnly();
        });
        assertThrows(IllegalStateException.class,approveNext::run,"An allocation alone is not a discharge");
        assertEquals(1,freightCount());
        var prepared=legacyPeriod(previous,fee,gross);
        assertThrows(IllegalStateException.class,approveNext::run,"PREPARED");
        var approved=event(previous,2,"APPROVED",prepared,approver,randomUUID(),null);
        if (gross>fee.approvedVnd()) {
            assertThrows(IllegalStateException.class,approveNext::run,"positive APPROVED");
            var key=randomUUID();
            var attempt=event(previous,3,"PAYOUT_REQUESTED",approved,executor,key,null);
            assertThrows(IllegalStateException.class,approveNext::run,"PAYOUT_REQUESTED");
            var receipt=randomUUID();
            long amount=gross-fee.approvedVnd();
            tx.executeWithoutResult(s -> {
                event(previous,4,"FAILED",attempt,executor,key,receipt);
                results.byId=new SettlementStatement.Result(org,previous,attempt,key,receipt,amount,false);
                assertThrows(IllegalStateException.class,approveNext::run,"FAILED");
                s.setRollbackOnly();
            });
            event(previous,4,"SUCCEEDED",attempt,executor,key,receipt);
            results.byId=null;
            assertThrows(IllegalStateException.class,approveNext::run,"missing independent result");
            results.byId=new SettlementStatement.Result(org,previous,attempt,key,receipt,amount,false);
            assertThrows(IllegalStateException.class,approveNext::run,"conflicting independent result");
            results.byId=new SettlementStatement.Result(org,previous,attempt,key,receipt,amount,true);
        }
        tx.executeWithoutResult(s -> {
            db.update("update finance.cod_settlement_event set xmin=2 where revision=?",gross==fee.approvedVnd()?2:4);
            assertThrows(IllegalStateException.class,approveNext::run,"uncommitted final event");
            s.setRollbackOnly();
        });
        approveNext.run();
        assertEquals(2,freightCount());
        assertEquals(52985L,db.queryForObject("select amount_vnd from finance.freight_transaction where revision=2",Long.class));
        assertEquals(15L,db.queryForObject("select amount_vnd from finance.freight_transaction where revision=1",Long.class));
    }

    // H2 query fixture for a historical partial deduction. No current COD item is reused.
    private UUID legacyPeriod(UUID previous,Deduction fee,long gross) {
        var day=date.minusDays(1);
        var start=day.atStartOfDay(zone).toInstant();
        var cutoff=date.atStartOfDay(zone).toInstant();
        var id=randomUUID();
        var shipment=randomUUID();
        var obligation=randomUUID();
        db.update("insert into finance.cod_reconciliation_period values(?,?,?,?,1,'DEC-19',?,?,?,?,1,?,1,?)",
                id,org,day,zone.getId(),start,cutoff,cutoff,new byte[32],gross,closer);
        db.update("insert into finance.cod_obligation values(?,?,?,?,random_uuid(),?,'VND','TEST','BUSINESS_COD_CASH_V1')",
                obligation,shipment,org,randomUUID(),gross);
        db.update("insert into finance.cod_reconciliation_line values(?,?,?,?,'MATCHED',null,?,?,?,?,?,1)",
                id,obligation,shipment,gross,gross,gross,randomUUID(),randomUUID(),randomUUID());
        control(obligation,1,false);
        var merchant=preview().period().merchant();
        var control=new Decision(db.queryForObject("select id from finance.cod_control_revision where obligation_id=?",
                UUID.class,obligation),1,Control.CLEAR);
        var snapshot=SettlementCalculation.calculate(
                new SettlementCalculation.Period(org,id,day,"0".repeat(64),
                        Set.of(new ClosedLine(shipment,obligation,gross)),gross,merchant),
                List.of(new Matched(org,id,shipment,obligation,gross,control,Allocation.UNALLOCATED)),
                new Deductions(org,id,List.of(fee)));
        db.update("""
                update finance.cod_settlement set period_id=?,merchant_control_id=?,policy_version='DEC-19',
                  currency='VND',environment='TEST',source_digest=?,item_count=1,deduction_count=1,gross_vnd=?,
                  deductions_vnd=? where settlement_id=?
                """,id,merchant.id(),HexFormat.of().parseHex(snapshot.sourceDigest()),gross,fee.approvedVnd(),previous);
        db.update("insert into finance.cod_settlement_item values(?,?,?,?,?,?,true)",
                previous,id,obligation,shipment,control.id(),gross);
        return event(previous,1,"PREPARED",null,randomUUID(),randomUUID(),null);
    }

    @Test void heldShipmentCannotChargeItsFreightAgainstAnIndependentShipment() {
        settlementTables();
        var fee=new Deduction(org,freight.obligation(),randomUUID(),1,15,15,0,0,Control.CLEAR,Allocation.UNALLOCATED);
        freightApproval(fee);
        var live=JdbcSettlementPeriod.withJournal(source,"TEST",zone,(h,p)->new Deductions(org,period,List.of(fee)));
        var initial=tx.execute(s->live.preview(proof,org,date));
        assertEquals(135,initial.netVnd());
        var request=review(initial);
        var writer=new Proof(new Operation(org,Action.PREPARE,request.key()));
        assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
            live.prepare(writer,request);
            control(first,2,true);
        }));
        assertEquals(0,journalSize());
        control(first,2,true);
        assertThrows(IllegalStateException.class,()->tx.execute(s->live.preview(proof,org,date)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->live.prepare(writer,request)));
        assertEquals(50,preview().netVnd());
        assertEquals(0,journalSize());
        control(first,3,false);
        var refreshed=review(tx.execute(s->live.preview(proof,org,date)));
        var currentWriter=new Proof(new Operation(org,Action.PREPARE,refreshed.key()));
        var prepared=tx.execute(s->live.prepare(currentWriter,refreshed));
        assertEquals(135,prepared.netVnd());
        assertEquals(prepared,tx.execute(s->live.prepare(currentWriter,refreshed)));
        assertEquals(1,journalSize());
        assertEquals(1,db.queryForObject("select count(*) from finance.cod_settlement_deduction",Integer.class));
    }

    @Test void sameOrganizationFreightOutsideClosedPeriodCannotReducePayable() {
        settlementTables();
        var fee=new Deduction(org,freight.obligation(),randomUUID(),1,15,15,0,0,Control.CLEAR,Allocation.UNALLOCATED);
        freightApproval(fee);
        var other=randomUUID();
        db.update("update finance.freight_transaction set shipment_id=?",other);
        db.update("update finance.pilot_shipping_obligation set shipment_id=?",other);
        var live=JdbcSettlementPeriod.withJournal(source,"TEST",zone,(h,p)->new Deductions(org,period,List.of(fee)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->live.preview(proof,org,date)));
        assertEquals(0,journalSize());
    }

    @Test void earlierPartialApprovalCannotFundANewAllocation() {
        settlementTables();
        var fee=new Deduction(org,freight.obligation(),randomUUID(),1,14,15,0,0,Control.CLEAR,Allocation.UNALLOCATED);
        freightApproval(fee);
        var live=JdbcSettlementPeriod.withJournal(source,"TEST",zone,(h,p)->new Deductions(org,period,List.of(fee)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->live.preview(proof,org,date)));
        assertEquals(1,freightCount());
        assertEquals(0,journalSize());
    }

    @Test void deductionRequiresCommittedOriginalAndExactReservationThroughApproval() {
        settlementTables();
        var fee=new Deduction(org,freight.obligation(),randomUUID(),1,15,53000,52985,0,Control.CLEAR,Allocation.UNALLOCATED);
        freightApproval(fee);
        ledger=new Ledger(ledger.allocations(),new Deductions(org,period,List.of(fee)));
        var live=JdbcSettlementPeriod.withJournal(source,"TEST",zone,(holder,current) -> ledger.deductions());
        assertEquals(135,tx.execute(s -> live.preview(proof,org,date)).netVnd());
        for (String change:List.of("xmin=2","policy='DEC11_STATION_CASH_V1'","source_receipt_ref=null",
                "organization_id=random_uuid()","shipment_id=random_uuid()","amount_vnd=14","paid_vnd=1",
                "deducted_vnd=1","revision=2","charge_vnd=53001","recorded_at=clock_timestamp()+interval '1' day")) {
            tx.executeWithoutResult(s -> {
                db.update("update finance.freight_transaction set "+change);
                assertThrows(IllegalStateException.class,() -> live.preview(proof,org,date),change);
                s.setRollbackOnly();
            });
        }
        tx.executeWithoutResult(s -> {
            db.update("insert into finance.cod_settlement_deduction values(?,?,?,1,53000,52985,0,15,1)",
                    randomUUID(),fee.charge(),fee.evidence());
            assertThrows(IllegalStateException.class,() -> live.preview(proof,org,date));
            s.setRollbackOnly();
        });
        var review=review(tx.execute(s -> live.preview(proof,org,date)));
        var writer=new Proof(new Operation(org,Action.PREPARE,review.key()));
        assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s -> {
            live.prepare(writer,review);
            db.update("update finance.cod_settlement_deduction set approved_vnd=12");
        }));
        assertEquals(0,journalSize());
        var prepared=approvalRequest();
        var actor=new Proof(approver,new Operation(org,Action.APPROVE,prepared.key()));
        for (String damage:List.of("delete from finance.freight_transaction",
                "update finance.pilot_shipping_obligation set state='PAID'",
                "update finance.freight_transaction set source_receipt_ref=null")) {
            tx.executeWithoutResult(s -> {
                db.update(damage);
                assertThrows(IllegalStateException.class,() -> approvals.approve(actor,prepared),damage);
                s.setRollbackOnly();
            });
        }
        assertEquals(1,journalSize());
        assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s -> {
            approvals.approve(actor,prepared);
            db.update("update finance.freight_transaction set paid_vnd=1");
        }));
        assertEquals(1,journalSize());
        var approved=tx.execute(s -> approvals.approve(actor,prepared));
        assertEquals(135,approved.netVnd());
        var request=new JdbcSettlementPayout.Request(org,prepared.settlement(),approved.approval(),2,prepared.digest(),randomUUID());
        var executorProof=new ExecutorProof(executor,request);
        assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s -> {
            payouts.request(executorProof,request);
            assertEquals(3,journalSize());
            db.update("update finance.freight_transaction set revision=2");
        }));
        assertEquals(2,journalSize());
        db.update("delete from finance.freight_transaction");
        assertThrows(IllegalStateException.class,() -> tx.execute(s -> payouts.request(executorProof,request)));
        assertEquals(2,journalSize());
    }

    @Test void approvalRequiresExactRevisionActorAndOrganizationEvenForZeroNet() {
        settlementTables();
        ledger=new Ledger(ledger.allocations(),new Deductions(org,period,List.of(
                new Deduction(org,randomUUID(),randomUUID(),1,150,150,0,0,Control.CLEAR,Allocation.UNALLOCATED))));
        freightApproval(ledger.deductions().entries().getFirst());
        var request=approvalRequest();
        var history = new JdbcSettlementHistory(source, "TEST", zone, results);
        assertEquals(new SettlementFreight(150, 150, 0, 0), SettlementFreight.history(
                tx.execute(s -> history.onDate(proof, org, date)).orElseThrow()));
        var actor=new Proof(new Operation(org,Action.APPROVE,request.key()));
        assertThrows(IllegalStateException.class,() -> approvals.approve(actor,request));
        assertThrows(IllegalStateException.class,() -> new JdbcSettlementApproval.Request(org,
                request.settlement(),request.preparation(),2,request.digest(),request.key()));
        var wrong=new JdbcSettlementApproval.Request(org,request.settlement(),randomUUID(),1,request.digest(),request.key());
        assertThrows(IllegalStateException.class,() -> tx.execute(s -> approvals.approve(actor,wrong)));
        for (var invalid:List.of(proof,new Proof(new Operation(org,Action.PREPARE,request.key())),
                new Proof(new Operation(randomUUID(),Action.APPROVE,request.key())),
                new Proof(new Operation(org,Action.APPROVE,randomUUID()))))
            assertThrows(SecurityException.class,() -> tx.execute(s -> approvals.approve(invalid,request)));
        assertEquals(0,tx.execute(s -> approvals.approve(actor,request)).netVnd());
        assertEquals(new SettlementFreight(0, 0, 150, 0), SettlementFreight.history(
                tx.execute(s -> history.onDate(proof, org, date)).orElseThrow()));
        assertEquals(Payment.NOT_REQUIRED,tx.execute(s -> statements.onDate(() -> org,date)).orElseThrow().payment());
        assertEquals(2,db.queryForObject("select count(*) from finance.cod_settlement_event",Integer.class));
    }

    @Test void merchantStatementUsesFrozenDecisionsAndHidesDraftsAndHeldItems() {
        settlementTables();
        assertTrue(tx.execute(s -> statements.onDate(() -> org,date)).isEmpty());
        control(second,2,true);
        UUID charge=randomUUID();
        ledger=new Ledger(ledger.allocations(),new Deductions(org,period,List.of(
                new Deduction(org,charge,randomUUID(),1,15,50,30,5,Control.CLEAR,Allocation.UNALLOCATED))));
        freightApproval(ledger.deductions().entries().getFirst());
        var batch=batch();
        UUID id=batch.settlement();
        assertTrue(tx.execute(s -> statements.detail(() -> org,id)).isEmpty());
        event(id,2,"APPROVED",batch.receipt(),randomUUID(),randomUUID(),null);
        control(second,3,false);
        control(null,2,true);
        ledger=null;
        var row=tx.execute(s -> statements.onDate(() -> org,date)).orElseThrow();
        assertEquals(row,tx.execute(s -> statements.detail(() -> org,id)).orElseThrow());
        assertEquals(Payment.APPROVED,row.payment());
        assertEquals(85,row.netVnd());
        assertEquals(1,row.shipments().size());
        assertEquals(100,row.shipments().getFirst().amountVnd());
        assertEquals(charge,row.deductions().getFirst().charge());
        assertEquals(2,db.queryForObject("select count(*) from finance.cod_settlement_event",Integer.class));
        db.update("update finance.cod_settlement_deduction set evidence_id=random_uuid()");
        assertThrows(IllegalStateException.class,() -> tx.execute(s -> statements.detail(() -> org,id)));
    }

    @Test void merchantStatementRequiresCurrentOrganizationCommittedHistoryAndSameTransaction() {
        settlementTables();
        var batch=batch();
        var id=batch.settlement();
        event(id,2,"APPROVED",batch.receipt(),randomUUID(),randomUUID(),null);
        assertThrows(IllegalStateException.class,() -> statements.detail(() -> org,id));
        assertThrows(IllegalStateException.class,() -> new JdbcMerchantStatementReads(source,"LOCAL",zone,null));
        UUID other=randomUUID();
        assertTrue(tx.execute(s -> statements.detail(() -> other,id)).isEmpty());
        assertTrue(tx.execute(s -> statements.onDate(() -> other,date)).isEmpty());
        var scopes=List.of(org,org,other).iterator();
        assertThrows(SecurityException.class,() -> tx.execute(s -> statements.detail(scopes::next,id)));
        for (String change:List.of("xmin=2","previous_id=random_uuid()","content_digest=secure_rand(32)")) {
            tx.executeWithoutResult(s -> {
                db.update("update finance.cod_settlement_event set "+change+" where revision=2");
                if (change.equals("xmin=2"))
                    assertThrows(IllegalStateException.class,() -> statements.detail(() -> org,id));
                else
                    assertThrows(IllegalArgumentException.class,() -> statements.detail(() -> org,id));
                s.setRollbackOnly();
            });
        }
        db.update("delete from finance.cod_settlement_event");
        assertThrows(IllegalArgumentException.class,() -> tx.execute(s -> statements.detail(() -> org,id)));
    }

    @Test void merchantStatementOnlyReportsPaymentWithMatchingIndependentReceipt() {
        settlementTables();
        var batch=batch();
        UUID id=batch.settlement(), actor=randomUUID(), key=randomUUID(), receipt=randomUUID();
        var approval=event(id,2,"APPROVED",batch.receipt(),randomUUID(),randomUUID(),null);
        var attempt=event(id,3,"PAYOUT_REQUESTED",approval,actor,key,null);
        assertEquals(Payment.AWAITING_RESULT,tx.execute(s -> statements.detail(() -> org,id)).orElseThrow().payment());
        event(id,4,"SUCCEEDED",attempt,actor,key,receipt);
        var evidence=new java.util.concurrent.atomic.AtomicReference<SettlementStatement.Result>();
        var provider=new JdbcMerchantStatementReads(source,"TEST",zone,(owner,request,result) -> {
            assertEquals(org,owner);
            assertEquals(attempt,request);
            assertEquals(receipt,result);
            return evidence.get();
        });
        Runnable read=() -> tx.execute(s -> provider.detail(() -> org,id));
        assertThrows(IllegalArgumentException.class,read::run);
        for (var wrong:List.of(
                new SettlementStatement.Result(org,id,attempt,key,receipt,151,true),
                new SettlementStatement.Result(org,id,attempt,key,receipt,150,false),
                new SettlementStatement.Result(org,id,randomUUID(),key,receipt,150,true),
                new SettlementStatement.Result(org,id,attempt,randomUUID(),receipt,150,true),
                new SettlementStatement.Result(randomUUID(),id,attempt,key,receipt,150,true))) {
            evidence.set(wrong);
            assertThrows(IllegalArgumentException.class,read::run);
        }
        evidence.set(new SettlementStatement.Result(org,id,attempt,key,receipt,150,true));
        assertEquals(Payment.PAID,tx.execute(s -> provider.detail(() -> org,id)).orElseThrow().payment());
        db.update("update finance.cod_settlement_event set kind='FAILED' where revision=4");
        evidence.set(new SettlementStatement.Result(org,id,attempt,key,receipt,150,false));
        assertEquals(Payment.FAILED,tx.execute(s -> provider.onDate(() -> org,date)).orElseThrow().payment());
    }

    @Test void settlementReceiptRequiresOriginalActorDigestAndCurrentReadAfterResponseLoss() {
        settlementTables();
        var receipts=new JdbcSettlementHistory(source,"TEST",zone,(o,a,r) -> fail());
        var request=review(preview());
        var op=new Operation(org,Action.PREPARE,request.key());
        var input=new Original(op,period,date,null,0,request.digest());
        var actor=proof.assignment.actorId();
        assertTrue(tx.execute(s -> receipts.lookup(proof,input)).isEmpty());
        assertThrows(SecurityException.class,() -> tx.execute(s -> reader.prepareReviewed(proof,input)));
        var created=tx.execute(s -> reader.prepareReviewed(new Proof(actor,op),input));
        var prepared=tx.execute(s -> reader.prepare(new Proof(actor,op),request));
        assertTrue(tx.execute(s -> receipts.lookup(new Proof(),input)).isEmpty());
        var original=tx.execute(s -> receipts.lookup(proof,input)).orElseThrow();
        assertEquals(created,original);
        assertEquals(created,tx.execute(s -> reader.prepareReviewed(new Proof(actor,op),input)));
        assertThrows(SecurityException.class,() -> tx.execute(s -> reader.prepareReviewed(new Proof(actor,op),
                new Original(new Operation(org,Action.APPROVE,op.key()),original.reference(),null,
                        original.settlement(),1,request.digest()))));
        assertEquals(1,db.queryForObject("select count(*) from finance.cod_settlement_event",Integer.class));
        assertEquals(prepared.receipt(),original.reference());
        assertEquals(prepared.settlement(),original.settlement());
        assertEquals(150,original.netVnd());
        for (var wrong:List.of(new Original(op,period,date.plusDays(1),null,0,request.digest()),
                new Original(op,randomUUID(),date,null,0,request.digest()),
                new Original(op,period,date,null,0,"ff".repeat(32)),
                new Original(new Operation(org,Action.APPROVE,request.key()),prepared.receipt(),null,
                        prepared.settlement(),1,request.digest()))) {
            assertThrows(CodSettlementReceipts.Conflict.class,() -> tx.execute(s -> receipts.lookup(proof,wrong)));
        }
        var withdrawn=new Proof(actor,new Operation(org,Action.READ,null));
        withdrawn.revoke=true;
        assertThrows(SecurityException.class,() -> tx.execute(s -> receipts.lookup(withdrawn,input)));
        assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s -> {
            db.update("update finance.cod_settlement_event set xmin=2");
            receipts.lookup(proof,input);
        }));
        assertEquals(original,tx.execute(s -> receipts.lookup(proof,input)).orElseThrow());
        assertEquals(1,journalSize());
    }

    @Test void settlementReceiptKeepsOriginalIntentPendingUntilIndependentResultIsVerified() {
        settlementTables();
        var evidence=new java.util.concurrent.atomic.AtomicReference<SettlementStatement.Result>();
        var receipts=new JdbcSettlementHistory(source,"TEST",zone,(o,a,r) -> evidence.get());
        var digest=preview().sourceDigest();
        var prepared=batch();
        var id=prepared.settlement();
        var approveKey=randomUUID();
        var approval=event(id,2,"APPROVED",prepared.receipt(),approver,approveKey,null);
        var approved=new Original(new Operation(org,Action.APPROVE,approveKey),prepared.receipt(),null,id,1,digest);
        var read=new Operation(org,Action.READ,null);
        var key=randomUUID();
        var input=new Original(new Operation(org,Action.PAYOUT,key),approval,null,id,2,digest);
        var payer=new Proof(executor,read);
        assertTrue(tx.execute(s -> receipts.lookup(payer,input)).isEmpty());
        var attempt=event(id,3,"PAYOUT_REQUESTED",approval,executor,key,null);
        var pending=tx.execute(s -> receipts.lookup(payer,input)).orElseThrow();
        assertEquals("PAYOUT_REQUESTED",pending.stage().name());
        assertEquals(attempt,pending.reference());
        assertNull(pending.resultReceipt());
        var wrong=new Original(input.command(),randomUUID(),null,id,2,digest);
        assertThrows(CodSettlementReceipts.Conflict.class,() -> tx.execute(s -> receipts.lookup(payer,wrong)));
        var result=randomUUID();
        event(id,4,"FAILED",attempt,executor,key,result);
        assertThrows(IllegalArgumentException.class,() -> tx.execute(s -> receipts.lookup(payer,input)));
        evidence.set(new SettlementStatement.Result(org,id,attempt,key,result,150,false));
        var failed=tx.execute(s -> receipts.lookup(payer,input)).orElseThrow();
        assertEquals("FAILED",failed.stage().name());
        assertEquals(attempt,failed.reference());
        assertEquals(result,failed.resultReceipt());
        var prior=tx.execute(s -> receipts.lookup(new Proof(approver,read),approved)).orElseThrow();
        assertEquals(approval,prior.reference());
        assertEquals("APPROVED",prior.stage().name());
        assertNull(prior.resultReceipt());
        assertEquals(4,journalSize());
    }

    @Test void financeHistoryIncludesPreparationAndRequiresIndependentProofForFinalState() {
        settlementTables();
        var evidence=new java.util.concurrent.atomic.AtomicReference<SettlementStatement.Result>();
        var history=new JdbcSettlementHistory(source,"TEST",zone,(o,a,r) -> evidence.get());
        assertTrue(tx.execute(s -> history.onDate(proof,org,date)).isEmpty());
        var prepared=batch();
        var id=prepared.settlement();
        var initial=tx.execute(s -> history.onDate(proof,org,date)).orElseThrow();
        var stored=db.queryForObject("select source_digest from finance.cod_settlement where settlement_id=?",byte[].class,id);
        assertEquals(java.util.HexFormat.of().formatHex(stored),initial.sourceDigest());
        assertEquals(prepared.receipt(),initial.events().getFirst().reference());
        assertEquals(150,initial.netVnd());
        assertEquals(2,initial.shipments().size());
        assertTrue(tx.execute(s -> statements.detail(() -> org,id)).isEmpty());
        var approval=event(id,2,"APPROVED",prepared.receipt(),approver,randomUUID(),null);
        var key=randomUUID();
        var attempt=event(id,3,"PAYOUT_REQUESTED",approval,executor,key,null);
        var pending=tx.execute(s -> history.onDate(proof,org,date)).orElseThrow();
        assertEquals("PAYOUT_REQUESTED",pending.events().getLast().stage().name());
        assertNull(pending.events().getLast().resultReceipt());
        var receipt=randomUUID();
        event(id,4,"SUCCEEDED",attempt,executor,key,receipt);
        assertThrows(IllegalArgumentException.class,() -> tx.execute(s -> history.onDate(proof,org,date)));
        evidence.set(new SettlementStatement.Result(org,id,attempt,key,receipt,150,true));
        var paid=tx.execute(s -> history.onDate(proof,org,date)).orElseThrow();
        assertEquals(receipt,paid.events().getLast().resultReceipt());
        assertEquals(pending.events(),paid.events().subList(0,3));
        assertEquals(paid,tx.execute(s -> history.onDate(proof,org,date)).orElseThrow());
        assertEquals(initial.sourceDigest(),paid.sourceDigest());
        assertEquals(4,db.queryForObject("select count(*) from finance.cod_settlement_event",Integer.class));
    }

    @Test void financeHistoryRejectsWrongDutyLateRevocationAndBrokenChain() {
        settlementTables();
        var history=new JdbcSettlementHistory(source,"TEST",zone,(o,a,r) -> fail());
        assertThrows(IllegalStateException.class,() -> history.onDate(proof,org,date));
        assertThrows(SecurityException.class,() -> tx.execute(s -> history.onDate(proof,randomUUID(),date)));
        var prepared=batch();
        var withdrawn=new Proof();
        withdrawn.revoke=true;
        assertThrows(SecurityException.class,() -> tx.execute(s -> history.onDate(withdrawn,org,date)));
        // Corrupt only this isolated H2 fixture. Do not replace the stored commitment with a new preview.
        var stored=db.queryForObject("select source_digest from finance.cod_settlement where settlement_id=?",
                byte[].class,prepared.settlement());
        db.update("update finance.cod_settlement set source_digest=? where settlement_id=?",new byte[32],prepared.settlement());
        assertThrows(IllegalStateException.class,() -> tx.execute(s -> history.onDate(proof,org,date)));
        db.update("update finance.cod_settlement set source_digest=? where settlement_id=?",stored,prepared.settlement());
        event(prepared.settlement(),2,"APPROVED",randomUUID(),approver,randomUUID(),null);
        assertThrows(IllegalArgumentException.class,() -> tx.execute(s -> history.onDate(proof,org,date)));
    }

    @Test void approvedZeroNetStatementMustNeverHaveAPaymentAttempt() {
        settlementTables();
        ledger=new Ledger(ledger.allocations(),new Deductions(org,period,List.of(
                new Deduction(org,randomUUID(),randomUUID(),1,150,150,0,0,Control.CLEAR,Allocation.UNALLOCATED))));
        freightApproval(ledger.deductions().entries().getFirst());
        var batch=batch();
        var id=batch.settlement();
        var approval=event(id,2,"APPROVED",batch.receipt(),randomUUID(),randomUUID(),null);
        assertEquals(Payment.NOT_REQUIRED,tx.execute(s -> statements.detail(() -> org,id)).orElseThrow().payment());
        event(id,3,"PAYOUT_REQUESTED",approval,randomUUID(),randomUUID(),null);
        assertThrows(IllegalArgumentException.class,() -> tx.execute(s -> statements.onDate(() -> org,date)));
    }

    @Test void prepareStoresOnlyEligibleItemsAndReturnsTheOriginalAfterResponseLoss() {
        settlementTables();
        control(second,2,true);
        ledger = new Ledger(ledger.allocations(),new Deductions(org,period,List.of(
                new Deduction(org,randomUUID(),randomUUID(),1,15,50,30,5,Control.CLEAR,Allocation.UNALLOCATED))));
        freightApproval(ledger.deductions().entries().getFirst());
        var request=review(preview());
        var writer=new Proof(new Operation(org,Action.PREPARE,request.key()));
        var receipt=tx.execute(s -> reader.prepare(writer,request));
        assertEquals(85,receipt.netVnd());
        assertEquals(first,db.queryForObject("select obligation_id from finance.cod_settlement_item where included",UUID.class));
        assertEquals(second,db.queryForObject("select obligation_id from finance.cod_settlement_item where not included",UUID.class));
        assertEquals(15,db.queryForObject("select approved_vnd from finance.cod_settlement_deduction",Long.class));
        int before=reads;
        control(null,2,true);
        assertEquals(receipt,tx.execute(s -> reader.prepare(writer,request)));
        assertEquals(before,reads);
        assertEquals(1,db.queryForObject("select count(*) from finance.cod_settlement_event",Integer.class));
        var changed=new JdbcSettlementPeriod.Reviewed(org,period,date,"a".repeat(64),request.key());
        assertEquals("SETTLEMENT_KEY_CONFLICT",assertThrows(IllegalStateException.class,
                () -> tx.execute(s -> reader.prepare(writer,changed))).getMessage());
        assertThrows(SecurityException.class,() -> tx.execute(s -> reader.prepare(proof,request)));
    }

    @Test void recoverPreparationWithCurrentReadAuthorityNeverReallocatesOrRevealsAnotherReceipt() {
        settlementTables();
        var request=review(preview());
        var writer=new Proof(new Operation(org,Action.PREPARE,request.key()));
        var actor=writer.assignment.actorId();
        var access=new Proof(actor,new Operation(org,Action.READ,null));
        var readOnly=new TransactionTemplate(tx.getTransactionManager());
        readOnly.setReadOnly(true);
        assertTrue(readOnly.execute(s -> reader.preparedReceipt(access,request)).isEmpty());
        assertEquals(0,db.queryForObject("select count(*) from finance.cod_settlement",Integer.class));
        var original=tx.execute(s -> reader.prepare(writer,request));
        int before=reads;
        control(null,2,true);
        ledger=null;
        assertEquals(original,readOnly.execute(s -> reader.preparedReceipt(access,request)).orElseThrow());
        assertTrue(readOnly.execute(s -> reader.preparedReceipt(proof,request)).isEmpty());
        var other=randomUUID();
        var foreign=new JdbcSettlementPeriod.Reviewed(other,period,date,request.digest(),request.key());
        var foreignAccess=new Proof(actor,new Operation(other,Action.READ,null));
        assertTrue(readOnly.execute(s -> reader.preparedReceipt(foreignAccess,foreign)).isEmpty());
        var different=new JdbcSettlementPeriod.Reviewed(org,period,date,request.digest(),randomUUID());
        assertTrue(readOnly.execute(s -> reader.preparedReceipt(access,different)).isEmpty());
        var conflict=new JdbcSettlementPeriod.Reviewed(org,period,date.plusDays(1),request.digest(),request.key());
        assertEquals("SETTLEMENT_KEY_CONFLICT",assertThrows(IllegalStateException.class,
                () -> readOnly.execute(s -> reader.preparedReceipt(access,conflict))).getMessage());
        assertThrows(SecurityException.class,() -> tx.execute(s -> reader.preparedReceipt(writer,request)));
        var revoked=new Proof(actor,new Operation(org,Action.READ,null));
        revoked.revoke=true;
        assertThrows(SecurityException.class,() -> readOnly.execute(s -> reader.preparedReceipt(revoked,request)));
        assertEquals(before,reads);
        assertEquals(1,db.queryForObject("select count(*) from finance.cod_settlement_event",Integer.class));
        db.update("update finance.cod_settlement_event set xmin=2");
        assertThrows(IllegalStateException.class,() -> readOnly.execute(s -> reader.preparedReceipt(access,request)));
    }

    @Test void preparationRollsBackWhenTheReceiptFailsOrAuthorityIsLost() {
        settlementTables();
        var request=review(preview());
        var writer=new Proof(new Operation(org,Action.PREPARE,request.key()));
        db.execute("alter table finance.cod_settlement_event add constraint reject_receipt check (revision > 1)");
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> tx.execute(s -> reader.prepare(writer,request)));
        db.execute("alter table finance.cod_settlement_event drop constraint reject_receipt");
        var late=new CodSettlementAccess() {
            public Assignment requireCurrent(Object resource,Operation op) {
                if (db.queryForObject("select count(*) from finance.cod_settlement_event",Integer.class)>0)
                    throw new SecurityException();
                return writer.requireCurrent(resource,op);
            }
            public void requireDistinct(Object resource,Operation op,UUID approver) { fail(); }
        };
        assertThrows(SecurityException.class,() -> tx.execute(s -> reader.prepare(late,request)));
        for (String suffix:List.of("","_event","_item","_deduction"))
            assertEquals(0,db.queryForObject("select count(*) from finance.cod_settlement"+suffix,Integer.class));
    }

    @Test void readsOnlyMatchedLinesAndAppliesCurrentItemAndMerchantControls() {
        var initial = preview();
        assertEquals(150,initial.netVnd());
        assertEquals(2,initial.items().size());
        control(second,2,true);
        var held = preview();
        assertEquals(100,held.netVnd());
        var summary = tx.execute(s -> reader.summarize(proof,org,date));
        assertEquals(held.sourceDigest(),summary.sourceDigest());
        assertEquals(period,summary.period());
        assertEquals(1,summary.shipmentCount());
        assertEquals(100,summary.netVnd());
        assertEquals(first,held.items().getFirst().obligation());
        assertNotEquals(initial.sourceDigest(),held.sourceDigest());
        assertEquals(150,held.period().matchedVnd());
        control(null,2,true);
        assertThrows(IllegalStateException.class,this::preview);
        assertEquals(3,reads);
        assertEquals(3,db.queryForObject("select count(*) from finance.cod_reconciliation_line",Integer.class));
    }

    @Test void requiresCommittedCompleteClosedPeriodAndOriginalObligations() {
        assertThrows(IllegalStateException.class,() -> tx.execute(s -> reader.preview(proof,org,date.minusDays(1))));
        for (var change : List.of("line_count=2","matched_vnd=151","xmin=2","closed_at=starts_at",
                "zone_id='UTC'","revision=2","policy_version='OTHER'","starts_at=ends_at")) {
            tx.executeWithoutResult(s -> {
                db.update("update finance.cod_reconciliation_period set "+change);
                assertThrows(IllegalStateException.class,() -> reader.preview(proof,org,date));
                s.setRollbackOnly();
            });
        }
        for (var change : List.of("accepted_vnd=99","request_id=null","count_receipt_id=null",
                "collection_id=null","xmin=2","shipment_id=random_uuid()")) {
            tx.executeWithoutResult(s -> {
                db.update("update finance.cod_reconciliation_line set "+change+" where obligation_id=?",first);
                assertThrows(IllegalStateException.class,() -> reader.preview(proof,org,date));
                s.setRollbackOnly();
            });
        }
        db.update("update finance.cod_obligation set organization_id=? where id=?",randomUUID(),second);
        assertThrows(IllegalStateException.class,this::preview);
        assertEquals(0,reads);
    }

    @Test void rejectsExpiredUncommittedOrChangedControlEvenWithTheSameAmount() {
        control(first,2,false);
        db.update("update finance.cod_control_revision set xmin=2 where revision=2");
        assertThrows(IllegalStateException.class,this::preview);
        db.update("update finance.cod_control_revision set xmin=1,valid_until=clock_timestamp() where revision=2");
        assertThrows(IllegalStateException.class,this::preview);
        control(first,3,false);
        assertThrows(IllegalStateException.class,() -> tx.execute(s -> {
            var result = reader.preview(proof,org,date);
            control(first,4,false);
            return result;
        }));
        assertEquals(3,db.queryForObject("select max(revision) from finance.cod_control_revision",Integer.class));
        db.update("delete from finance.cod_control_revision where obligation_id is null");
        assertThrows(IllegalStateException.class,this::preview);
    }

    @Test void requiresExplicitAllocationAndDeductionEvidenceBeforeNetCalculation() {
        var allocations = ledger.allocations();
        var deductions = ledger.deductions();
        ledger = null;
        assertThrows(IllegalStateException.class,this::preview);
        ledger = new Ledger(Map.of(first,Allocation.UNALLOCATED,randomUUID(),Allocation.UNALLOCATED),deductions);
        assertThrows(IllegalStateException.class,this::preview);
        ledger = new Ledger(Map.of(first,Allocation.ALLOCATED,second,Allocation.UNALLOCATED),deductions);
        assertThrows(IllegalArgumentException.class,this::preview);
        ledger = new Ledger(allocations,new Deductions(randomUUID(),period,List.of()));
        assertThrows(IllegalArgumentException.class,this::preview);
        var fee = new Deduction(org,randomUUID(),randomUUID(),2,20,60,30,10,Control.CLEAR,Allocation.UNALLOCATED);
        settlementTables();
        freightApproval(fee);
        ledger = new Ledger(allocations,new Deductions(org,period,List.of(fee)));
        assertEquals(130,preview().netVnd());
    }

    private JdbcSettlementPeriod.Reviewed review(Preview value) {
        return new JdbcSettlementPeriod.Reviewed(org,period,date,value.sourceDigest(),randomUUID());
    }

    private Preview prepare(JdbcSettlementPeriod.Reviewed reviewed) {
        var writer = new Proof(new Operation(org,Action.PREPARE,reviewed.key()));
        return tx.execute(s -> reader.requirePreparation(writer,reviewed));
    }

    @Test void preparationRequiresOwnKeyLiveWriterAndAnActiveWritableTransaction() {
        var reviewed = review(preview());
        var operation = new Operation(org,Action.PREPARE,reviewed.key());
        assertThrows(IllegalStateException.class,() -> reader.requirePreparation(new Proof(operation),reviewed));
        var readOnly = new TransactionTemplate(tx.getTransactionManager());
        readOnly.setReadOnly(true);
        assertThrows(IllegalStateException.class,() -> readOnly.execute(
                s -> reader.requirePreparation(new Proof(operation),reviewed)));
        for (var wrong : List.of(proof,new Proof(new Operation(org,Action.PREPARE,randomUUID())),
                new Proof(new Operation(org,Action.APPROVE,reviewed.key())),
                new Proof(new Operation(randomUUID(),Action.PREPARE,reviewed.key()))))
            assertThrows(SecurityException.class,() -> tx.execute(s -> reader.requirePreparation(wrong,reviewed)));
        assertEquals(1,reads);
        var revoked = new Proof(operation);
        revoked.revoke = true;
        assertThrows(SecurityException.class,() -> tx.execute(s -> reader.requirePreparation(revoked,reviewed)));
        assertEquals(3,revoked.calls);
        assertEquals(150,prepare(reviewed).netVnd());
    }

    @Test void preparationRechecksPeriodHoldAllocationAndSameNetEvidenceSubstitution() {
        settlementTables();
        var fee = new Deduction(org,randomUUID(),randomUUID(),1,10,30,20,0,Control.CLEAR,Allocation.UNALLOCATED);
        freightApproval(fee);
        var original = new Ledger(ledger.allocations(),new Deductions(org,period,List.of(fee)));
        ledger = original;
        var reviewed = review(preview());
        assertEquals(140,prepare(reviewed).netVnd());
        var wrong = new JdbcSettlementPeriod.Reviewed(org,randomUUID(),date,reviewed.digest(),reviewed.key());
        assertThrows(IllegalStateException.class,() -> prepare(wrong));
        var replacement=new Deduction(org,fee.charge(),randomUUID(),2,10,30,20,0,Control.CLEAR,Allocation.UNALLOCATED);
        db.update("update finance.freight_transaction set receipt_id=?,revision=2",replacement.evidence());
        ledger = new Ledger(ledger.allocations(),new Deductions(org,period,List.of(replacement)));
        assertEquals(140,preview().netVnd());
        assertEquals("SETTLEMENT_REVIEW_STALE",assertThrows(IllegalStateException.class,() -> prepare(reviewed)).getMessage());
        ledger = new Ledger(Map.of(first,Allocation.ALLOCATED,second,Allocation.UNALLOCATED),original.deductions());
        assertThrows(IllegalArgumentException.class,() -> prepare(reviewed));
        ledger = original;
        db.update("update finance.freight_transaction set receipt_id=?,revision=1",fee.evidence());
        control(first,2,true);
        assertThrows(IllegalStateException.class,() -> prepare(reviewed));
    }

    @Test void rejectsOutdatedMerchantAndObligationControlRevisionsEvenWhenNetIsUnchanged() {
        var firstReview = review(preview());
        control(first,2,false);
        assertEquals(150,preview().netVnd());
        assertEquals("SETTLEMENT_REVIEW_STALE",assertThrows(IllegalStateException.class,
                () -> prepare(firstReview)).getMessage());
        var afterLineChange = review(preview());
        control(null,2,false);
        assertEquals(150,preview().netVnd());
        assertEquals("SETTLEMENT_REVIEW_STALE",assertThrows(IllegalStateException.class,
                () -> prepare(afterLineChange)).getMessage());

        control(second,2,true);
        var whileHeld = review(preview());
        control(second,3,true);
        assertEquals(100,preview().netVnd());
        assertEquals("SETTLEMENT_REVIEW_STALE",assertThrows(IllegalStateException.class,
                () -> prepare(whileHeld)).getMessage());
        assertEquals(100,prepare(review(preview())).netVnd());
    }

    @Test void negativeNetStopsPreparationAndZeroNetHasNoPayout() {
        settlementTables();
        for (long amount : List.of(150L,151L)) {
            ledger = new Ledger(ledger.allocations(),new Deductions(org,period,List.of(
                    new Deduction(org,randomUUID(),randomUUID(),1,amount,amount,0,0,Control.CLEAR,Allocation.UNALLOCATED))));
            var fee=ledger.deductions().entries().getFirst();
            if (amount==150L) freightApproval(fee);
            else {
                db.update("update finance.pilot_shipping_obligation set id=?,amount_vnd=?",fee.charge(),amount);
                db.update("update finance.freight_transaction set receipt_id=?,obligation_id=?,charge_vnd=?,amount_vnd=?",
                        fee.evidence(),fee.charge(),amount,amount);
            }
            var reviewed = review(preview());
            if (amount == 150L) assertEquals(Status.ZERO_NET,prepare(reviewed).status());
            else assertEquals("SETTLEMENT_REVIEW_REQUIRED",
                    assertThrows(IllegalStateException.class,() -> prepare(reviewed)).getMessage());
        }
    }

    @Test void checksExactOrganizationResourceAndCurrentAdmissionAroundTheRead() {
        assertThrows(IllegalStateException.class,() -> new JdbcSettlementPeriod(source,"LOCAL",zone,(r,p)->ledger));
        assertThrows(IllegalStateException.class,() -> reader.preview(proof,org,date));
        assertThrows(SecurityException.class,() -> tx.execute(s -> reader.preview(new Proof(),randomUUID(),date)));
        assertEquals(0,reads);
        proof.revoke=true;
        assertThrows(SecurityException.class,this::preview);
        assertEquals(1,reads);
    }
}
