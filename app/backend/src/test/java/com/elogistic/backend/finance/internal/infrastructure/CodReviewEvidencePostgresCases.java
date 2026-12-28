package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationPreview;
import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.*;
import com.elogistic.backend.finance.api.CodControlRevisions.Command;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.finance.internal.infrastructure.JdbcCodReviewEvidence.*;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;

/** Joined V91 TEST only. Actual two-parcel Booking, synthetic case proofs for storage tests.
 * No collection, payout, statement or runtime acceptance is claimed. */
public final class CodReviewEvidencePostgresCases {
    private final DataSource ds;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private UUID reviewer=id();
    private final UUID assignment=id(), caseId=id();
    private com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.Session signedReviewer;
    private final java.util.Map<UUID,UUID> people=new java.util.HashMap<>();
    private final Document origin=doc("1");
    private final Roster roster=new Roster(id(),id(),id(),id(),id(),id());
    private final LocalDate day=LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
    private Scope scope;
    private Review active;
    private final JdbcCodReviewEvidence.Source proof=new JdbcCodReviewEvidence.Source() {
        public Document booking(Object resource, Scope s) { return origin; }
        public Review verified(Object resource,Binding b,UUID document,long version) {
            return active!=null && caseId.equals(b.caseId()) && b.revision()==1
                    && active.document().id().equals(document) && version==1 ? active:null;
        }
    };

    public CodReviewEvidencePostgresCases(DataSource ds) {
        this.ds=ds;
        jdbc=new JdbcTemplate(ds);
        tx=new TransactionTemplate(new JdbcTransactionManager(ds));
        store=new JdbcCodReviewEvidence(ds,"TEST",proof);
    }
    private final JdbcCodReviewEvidence store;
    private JdbcCodReviewEvidence store() { return store; }
    private static UUID id() { return UUID.randomUUID(); }
    private static Document doc(String digit) { return new Document(id(),1,digit.repeat(64)); }

    public static Flyway schema(Database db, UUID realm) {
        return Flyway.configure().configuration(db.flyway("98.7",realm).getConfiguration())
                .locations("classpath:db/migration","classpath:remittance-workforce",
                     "classpath:cod-remittance-migration","classpath:cod-reconciliation-migration",
                     "classpath:cod-settlement-migration","classpath:counter-migration",
                     "classpath:settlement-freight-migration","classpath:settlement-payout-migration",
                     "classpath:merchant-statement-migration","classpath:cod-review-migration").load();
    }

    public static void migrate(Database db, UUID realm, boolean upgrade) throws Exception {
        var schema=schema(db,realm);
        if (upgrade) {
            var before=Flyway.configure().configuration(schema.getConfiguration()).target("98.6").load();
            before.migrate();
            assertEquals("98.6",before.info().current().getVersion().toString());
        }
        int applied=schema.migrate().migrationsExecuted;
        if (upgrade) assertEquals(1,applied);
        schema.validate();
        assertEquals("98.7",schema.info().current().getVersion().toString());
        try (var c=db.runtimeConnection(); var st=c.createStatement()) {
            try (var rs=st.executeQuery("""
                SELECT pg_get_userbyid(relowner)<>current_user
                  AND NOT pg_has_role(current_user,relowner,'USAGE')
                  AND has_table_privilege(oid,'SELECT') AND has_table_privilege(oid,'INSERT')
                  AND NOT has_table_privilege(oid,'UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER,MAINTAIN')
                  AND NOT has_table_privilege(oid,'SELECT WITH GRANT OPTION,INSERT WITH GRANT OPTION')
                  AND NOT has_any_column_privilege(oid,'UPDATE,REFERENCES')
                  AND NOT EXISTS (SELECT FROM aclexplode(relacl) a WHERE a.grantee=0)
                  AND NOT has_function_privilege('finance.guard_cod_review_evidence()','EXECUTE')
                  FROM pg_class WHERE oid='finance.cod_review_evidence'::regclass
                """)) { assertTrue(rs.next()); assertTrue(rs.getBoolean(1)); }
            for (String sql: List.of("DELETE FROM finance.cod_review_evidence",
                    "UPDATE finance.cod_review_evidence SET revision=1","TRUNCATE finance.cod_review_evidence")) {
                assertEquals("42501",assertThrows(java.sql.SQLException.class,()->st.execute(sql)).getSQLState());
            }
        }
    }

    public void bind(UUID shipment) {
        scope=jdbc.queryForObject("SELECT organization_id,id FROM finance.cod_obligation WHERE shipment_id=?",
                (rs,n)->new Scope(rs.getObject(1,UUID.class),shipment,rs.getObject(2,UUID.class)),shipment);
        store().bindFresh(scope);
    }

    private int count() { return jdbc.queryForObject("SELECT count(*) FROM finance.cod_review_evidence",Integer.class); }

    public void rejectHistorical(UUID shipment) {
        assertThrows(DataAccessException.class,()->tx.executeWithoutResult(t->bind(shipment)));
        assertEquals(0,count());
    }

    private CodCaseAccess access(UUID actor) {
        return new CodCaseAccess() {
            public Assignment requireCurrent(Object resource,Binding b) {
                return new Assignment(actor,assignment,1,b);
            }
            public void requireDistinct(Object resource,Binding b,List<UUID> participants) {
                if (!participants.equals(roster.actors()) || participants.contains(actor)) throw new SecurityException();
            }
        };
    }

    private Command command(Review p, Operation operation, UUID key) {
        return new Command(new Binding(Action.COD_CONTROL_RECORD,operation,p.scope().organization(),caseId,1,key),
                p.document().id(),p.document().version());
    }

    private Review review(Kind kind, long prior, String digit, UUID actor) {
        return new Review(scope,origin,doc(digit),day,actor,prior,0,kind,
                kind==Kind.REVOKE?null:Instant.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(300),
                kind==Kind.CONTROL?new Controls(false,false,false):null,
                kind==Kind.BALANCE?new Balance(jdbc.queryForObject("""
                    SELECT amount_vnd FROM finance.pilot_shipping_obligation WHERE shipment_id=?
                    """,Long.class,scope.shipment()),0,0):null,roster);
    }

    private Receipt record(Review p, UUID actor, UUID key, Operation op) {
        active=p;
        return tx.execute(t->op==Operation.RECEIPT
            ?store().receipt(access(actor),command(p,op,key)):store().record(access(actor),command(p,op,key)));
    }

    private Receipt signedRecord(Review review,UUID key,Operation operation,boolean revoke) throws Exception {
        active=review;
        var command=command(review,operation,key);
        return signedCase(command,assignment,revoke,authority->operation==Operation.RECEIPT
            ?store().receipt(authority,command):store().record(authority,command));
    }

    private <T> T signedCase(Command command,UUID dutyId,boolean revoke,
            java.util.function.Function<CodCaseAccess,T> operation) throws Exception {
        var duty=new CodCaseAccess.Assignment(reviewer,dutyId,1,command.binding());
        var issuer=new com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer(ds,people);
        return com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.signedControl(
                signedReviewer,issuer,duty,roster.actors(),operation,revoke);
    }

    private com.elogistic.backend.finance.api.CodControlRevisions.Receipt commitAndRecover(
            JdbcControlRevisions controls, Command original) {
        var b=original.binding();
        var lookup=new Command(new Binding(b.action(),Operation.RECEIPT,b.scopeId(),b.caseId(),
                b.revision(),b.originalKey()),original.evidence(),original.evidenceVersion());
        if (signedReviewer==null) return tx.execute(t->controls.record(access(reviewer),original));
        var dutyId=id();
        var before=jdbc.queryForObject("SELECT count(*) FROM finance.cod_control_revision",Integer.class);
        assertThrows(SecurityException.class,()->signedCase(original,dutyId,true,a->controls.record(a,original)));
        assertEquals(before,jdbc.queryForObject("SELECT count(*) FROM finance.cod_control_revision",Integer.class));
        assertThrows(Unavailable.class,()->signedCase(lookup,dutyId,false,a->controls.receipt(a,lookup)));
        var saved=assertDoesNotThrow(()->signedCase(original,dutyId,false,a->controls.record(a,original)));
        var recovered=assertDoesNotThrow(()->signedCase(lookup,dutyId,false,a->controls.receipt(a,lookup)));
        assertEquals(saved,recovered);
        assertEquals(before+1,jdbc.queryForObject("SELECT count(*) FROM finance.cod_control_revision",Integer.class));
        return recovered;
    }

    private void checkClose(LocalDate date, UUID id) {
        tx.executeWithoutResult(t->store().requireControl(
                TransactionSynchronizationManager.getResource(ds),
                scope,date,id));
    }

    private JdbcFreightDeductionApproval.Balance balanceFor(Review control, UUID balanceReceipt, long paid) {
        var duty=new JdbcFreightDeductionApproval.Roster(roster.collector(),roster.submitter(),roster.cashier(),
                roster.closer(),roster.approver(),roster.payer(),id(),1);
        var controls=new JdbcFreightDeductionApproval.Review(control.document().id(),control.document().version());
        var checks=new JdbcFreightDeductionApproval.Checks(controls,reviewer,reviewer,duty);
        return jdbc.queryForObject("""
                SELECT id,quote_id,amount_vnd FROM finance.pilot_shipping_obligation
                WHERE shipment_id=? AND organization_id=?
                """,(r,n)->new JdbcFreightDeductionApproval.Balance(scope.organization(),scope.shipment(),
                r.getObject(1,UUID.class),r.getObject(2,UUID.class),
                new JdbcFreightDeductionApproval.Review(balanceReceipt,1),id(),day,ZoneId.of("Asia/Ho_Chi_Minh"),
                r.getLong(3),paid,0,r.getLong(3)-paid,"OUTSTANDING_FREIGHT",
                com.elogistic.backend.finance.internal.domain.SettlementCalculation.Control.CLEAR,checks),
                scope.shipment(),scope.organization());
    }

    private void verifyPair(JdbcFreightDeductionApproval.Balance value) {
        tx.executeWithoutResult(t->{
            JdbcSettlementPeriod.lockOrganization(jdbc,value.organization(),false);
            ReviewedFreightCharges.requireReviewPair(jdbc,value);
        });
    }

    private void revokeAndRace(UUID control, JdbcFreightDeductionApproval.Balance value) {
        var revoke=review(Kind.REVOKE,3,"6",reviewer);
        active=revoke;
        var command=command(revoke,Operation.CONFIRM,id());
        var attempted=new java.util.concurrent.CountDownLatch(1);
        try (var executor=java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var denied=tx.execute(t->{
                assertEquals(4,store().record(access(reviewer),command).revision());
                var result=executor.submit(()->{
                    attempted.countDown();
                    assertThrows(IllegalStateException.class,()->verifyPair(value));
                    assertThrows(Unavailable.class,()->checkClose(day,control));
                });
                try {
                    assertTrue(attempted.await(5,java.util.concurrent.TimeUnit.SECONDS));
                    assertThrows(java.util.concurrent.TimeoutException.class,
                            ()->result.get(150,java.util.concurrent.TimeUnit.MILLISECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
                return result;
            });
            denied.get(10,java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) { throw new AssertionError(e); }
        assertThrows(Unavailable.class,()->checkClose(day,control));
    }

    // Scoped PG probe: the reviewer and Identity are TEST doubles. Booking, V71,
    // original receipts, controls and Orders readers run on the same database.
    private com.elogistic.backend.identity.api.IdentitySessionCommands.AccessGrant readerGrant;
    public CodReviewEvidencePostgresCases withReader(
            com.elogistic.backend.identity.api.IdentitySessionCommands.AccessGrant reader) throws Exception {
        readerGrant=java.util.Objects.requireNonNull(reader);
        reviewer=reader.accountId();
        people.put(reviewer,id());
        for (var other:roster.actors()) people.put(other,id());
        signedReviewer=com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.reviewSession(ds,reader);
        return this;
    }

    private static org.springframework.mock.env.MockEnvironment previewEnvironment() {
        var env=new org.springframework.mock.env.MockEnvironment()
                    .withProperty("shipping.pilot.environment","TEST")
                    .withProperty("customer.rollout","SANDBOX")
                    .withProperty("shipping.pilot.delivery-completed-source-enabled","true")
                    .withProperty("shipping.pilot.courier-pod-evidence-policy-reference","M4-COURIER-POD-LOCAL-20261206")
                    .withProperty("shipping.pilot.courier-pod-evidence-policy-version","1")
                    .withProperty("shipping.pilot.cod-review-coverage-enabled","true")
                    .withProperty("identity.finance-charges.environment","TEST")
                    .withProperty("identity.finance-charges.enabled","true")
                    .withProperty("finance.reconciliation.preview.enabled","true");
        env.setActiveProfiles("customer","identity","postgres");
        return env;
    }

    // Scoped negative test. A complete-shaped case file is not a cash receipt.
    private static void rejectUncollected(DataSource db,FreshCodReviewCoverage original,UUID org,int expected) {
        var sql=new JdbcTemplate(db);
        var reviewer=id();
        var bound=new Binding(Action.COD_CONTROL_RECORD,Operation.CONFIRM,org,id(),1,id());
        var actor=new CodCaseAccess.Assignment(reviewer,id(),1,bound);
        var driver=id();
        var roster=new Roster(driver,driver,id(),id(),id(),id());
        var people=new ReviewedFreightCharges.Participants(org,reviewer,reviewer,driver,driver,
                roster.cashier(),roster.closer(),roster.approver(),roster.payer(),id(),1);
        var day=LocalDate.now(SettlementTestConfiguration.ZONE);
        var until=Instant.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(60);
        var proofs=sql.query("""
                SELECT shipment_id,obligation_id,source_id,source_version,encode(source_digest,'hex')
                FROM finance.cod_review_evidence WHERE organization_id=? AND kind='COVERAGE'
                """,(r,n)->new Review(new Scope(org,r.getObject(1,UUID.class),r.getObject(2,UUID.class)),
                        new Document(r.getObject(3,UUID.class),r.getLong(4),r.getString(5)),doc("2"),
                        day,reviewer,1,0,Kind.CONTROL,until,
                        new Controls(false,true,false),null,roster),org);
        assertEquals(expected,proofs.size());
        var proof=proofs.getFirst();
        var holds=doc("3");
        var payments=doc("4");
        var deductions=doc("5");
        var file=new FreshCodReviewCoverage.Dossier(actor,proof,holds,payments,deductions,people);
        assertThrows(Unavailable.class,()->new FreshCodReviewCoverage.Dossier(actor,proof,holds,null,deductions,people));
        assertThrows(SecurityException.class,()->new FreshCodReviewCoverage.Dossier(
                new CodCaseAccess.Assignment(driver,id(),1,bound),proof,holds,payments,deductions,people));
        assertEquals(file.sealed(),file.sealed());
        assertNotEquals(file.sealed().document(),new FreshCodReviewCoverage.Dossier(
                actor,proof,holds,payments,doc("6"),people).sealed().document());
        var access=new CodCaseAccess(){
            public Assignment requireCurrent(Object resource,Binding requested) {
                assertSame(TransactionSynchronizationManager.getResource(db),resource);
                assertEquals(bound,requested);
                return actor;
            }
            public void requireDistinct(Object resource,Binding requested,List<UUID> roles){fail("no cash");}
        };
        var command=new Command(bound,proof.document().id(),proof.document().version());
        var checked=new java.util.concurrent.atomic.AtomicBoolean();
        assertThrows(Unavailable.class,()->new TransactionTemplate(new JdbcTransactionManager(db)).execute(t->
                original.record(access,command,file,(holder,participants,payer)->{
                    assertSame(TransactionSynchronizationManager.getResource(db),holder);
                    assertEquals(people,participants);
                    checked.set(true);
                })));
        assertTrue(checked.get());
        assertThrows(Unavailable.class,()->new TransactionTemplate(new JdbcTransactionManager(db))
                .execute(t->original.committedRemittance(proof.scope().shipment(),proof.scope().obligation())));
        // Actual original Booking coverage is retained. Supplying typed review
        // references installs the genuine owner adapters but cannot replace cash.
        java.util.function.Function<Document,FreshCodReviewCoverage.DocumentReference> ref=d->
                new FreshCodReviewCoverage.DocumentReference(d.id(),d.version(),d.digest());
        var organizationFileRef=new FreshCodReviewCoverage.ControlsFile(ref.apply(doc("e")),false,true,false);
        var cases=proofs.stream().map(item->{
            var files=new FreshCodReviewCoverage.ReviewedSources(item.scope().shipment(),item.scope().obligation(),
                    item.day(),item.until(),ref.apply(doc("3")),ref.apply(doc("4")),ref.apply(doc("5")),
                    new FreshCodReviewCoverage.ControlsFile(ref.apply(item.document()),false,true,false),
                    organizationFileRef,new FreshCodReviewCoverage.BalanceFile(ref.apply(doc("f")),
                            sql.queryForObject("SELECT amount_vnd FROM finance.pilot_shipping_obligation WHERE shipment_id=?",
                                    Long.class,item.scope().shipment()),0,0));
            var key=item==proof?bound:new Binding(Action.COD_CONTROL_RECORD,Operation.CONFIRM,org,id(),1,id());
            var issued=item==proof?actor:new CodCaseAccess.Assignment(reviewer,id(),1,key);
            return new FreshCodReviewCoverage.CaseFile(files,java.util.Map.of(key,issued),people);
        }).toList();
        var files=cases.getFirst().files();
        try(var host=new org.springframework.context.support.GenericApplicationContext()){
            host.getBeanFactory().registerSingleton("dataSource",db);
            original.install(host);
            var admissions=new java.util.concurrent.atomic.AtomicInteger();
            ReviewedFreightCharges.PayoutReview authority=(holder,participants,payer)->{
                assertEquals(people,participants);
                admissions.incrementAndGet();
            };
            assertThrows(Unavailable.class,()->original.installReviewedWorkflow(host,
                    List.of(cases.getFirst(),cases.getFirst()),authority));
            if(expected==3) {
                host.setEnvironment(previewEnvironment().withProperty("finance.settlement.payout.enabled","true"));
                assertThrows(Unavailable.class,()->original.installReviewedBatch(host,List.of(),authority));
                // An Organization-level HOLD cannot stand in for one independent Shipment HOLD.
                assertThrows(Unavailable.class,()->original.installReviewedBatch(host,cases,authority));
                assertThrows(Unavailable.class,()->original.installReviewedWorkflow(host,cases,authority));
                // Even the expected two clear shipments and one HOLD cannot replace a counted remittance.
                var clearOrg=new FreshCodReviewCoverage.ControlsFile(ref.apply(doc("a")),false,false,false);
                var mixed=cases.stream().map(entry->{
                    var f=entry.files();
                    var shipment=new FreshCodReviewCoverage.ControlsFile(ref.apply(doc("b")),false,entry==cases.getFirst(),false);
                    var reviewed=new FreshCodReviewCoverage.ReviewedSources(f.shipment(),f.obligation(),f.day(),f.until(),
                            f.restrictionsAndDisputes(),f.paymentsAndAdjustments(),f.deductions(),shipment,clearOrg,f.balance());
                    return new FreshCodReviewCoverage.CaseFile(reviewed,entry.selected(),entry.people());
                }).toList();
                assertThrows(Unavailable.class,()->original.installReviewedWorkflow(host,mixed,authority));
                assertEquals(0,admissions.get());
            }
            if(expected==1)original.installReviewedWorkflow(host,files,java.util.Map.of(bound,actor),people,authority);
            // Exercise the inner source's independent cash guard even after admission failed.
            else original.installFiles(host,cases,authority);
            assertThrows(Unavailable.class,()->original.installReviewedWorkflow(
                    host,files,java.util.Map.of(bound,actor),people,(holder,participants,payer)->{}));
            host.refresh();
            var records=host.getBean(com.elogistic.backend.finance.api.CodReviewRecords.class);
            assertNotNull(host.getBean(com.elogistic.backend.finance.api.CodControlRevisions.class));
            for(var entry:cases){
                var key=entry.selected().keySet().iterator().next();
                var document=entry.files().shipmentControls().document();
                var request=new Command(key,document.id(),document.version());
                var own=new CodCaseAccess(){
                    public Assignment requireCurrent(Object resource,Binding binding){
                        assertSame(TransactionSynchronizationManager.getResource(db),resource);
                        assertEquals(key,binding);
                        return entry.selected().get(key);
                    }
                    public void requireDistinct(Object resource,Binding binding,List<UUID> others){fail("no cash");}
                };
                assertThrows(Unavailable.class,()->new TransactionTemplate(new JdbcTransactionManager(db))
                        .execute(t->records.record(own,request)));
            }
            assertEquals(expected,admissions.get());
            assertThrows(Unavailable.class,()->original.installReviewedWorkflow(
                    host,files,java.util.Map.of(bound,actor),people,(holder,participants,payer)->{}));
        }
        assertEquals(expected,sql.queryForObject("SELECT count(*) FROM finance.cod_review_evidence WHERE kind='COVERAGE'",Integer.class));
        assertEquals(0,sql.queryForObject("SELECT count(*) FROM finance.cod_review_evidence WHERE kind<>'COVERAGE'",Integer.class));
        assertEquals(0,sql.queryForObject("SELECT count(*) FROM finance.cod_control_revision",Integer.class));
        assertThrows(Unavailable.class,()->new FreshCodReviewCoverage.OrganizationDossier(file,proof.document(),
                new Controls(false,false,false),0));
        var organizationFile=new FreshCodReviewCoverage.OrganizationDossier(file,doc("7"),
                new Controls(false,true,false),0);
        var organizationCommand=new Command(bound,organizationFile.document().id(),organizationFile.document().version());
        assertThrows(Unavailable.class,()->new TransactionTemplate(new JdbcTransactionManager(db)).execute(t->
                original.organizationControl(access,organizationCommand,organizationFile,(holder,participants,payer)->{
                    assertSame(TransactionSynchronizationManager.getResource(db),holder);
                    assertEquals(people,participants);
                })));
        assertFalse(TransactionSynchronizationManager.hasResource(original));
        assertEquals(expected,sql.queryForObject("SELECT count(*) FROM finance.cod_review_evidence",Integer.class));
        assertEquals(0,sql.queryForObject("SELECT count(*) FROM finance.cod_control_revision",Integer.class));
    }

    public static void verifyOriginalHost(DataSource db,FreshCodReviewCoverage original,UUID org) {
        verifyOriginalHost(db,original,org,1);
    }

    public static void verifyOriginalHost(DataSource db,FreshCodReviewCoverage original,UUID org,int expected) {
        rejectUncollected(db,original,org,expected);
        try (var host=new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            host.setEnvironment(previewEnvironment().withProperty("finance.reconciliation.read.enabled","true")
                    .withProperty("finance.reconciliation.close.enabled","true"));
            host.getBeanFactory().registerSingleton("dataSource",db);
            original.install(host);
            original.installControlWorkflow(host,command->null,command->null,
                    (holder,people,payer)->{throw new AssertionError("no dossier");});
            assertThrows(Unavailable.class,()->original.installControlWorkflow(host,command->null,command->null,
                    (holder,people,payer)->{}));
            host.register(com.elogistic.backend.testsupport.ReconciliationPreviewTestHost.class);
            host.refresh();
            var preview=host.getBean(CodReconciliationPreview.class);
            var close=host.getBean(com.elogistic.backend.finance.api.CodReconciliationClose.class);
            var receipts=host.getBean(com.elogistic.backend.finance.api.CodReconciliationReceipts.class);
            assertSame(receipts,host.getBean(com.elogistic.backend.finance.api.CodReconciliationHistory.class));
            var date=LocalDate.now(SettlementTestConfiguration.ZONE).plusDays(expected==1?1:0);
            var command=new com.elogistic.backend.finance.api.CodReconciliationReceipts.Original(org,date,id(),"a".repeat(64));
            var tx=new TransactionTemplate(new JdbcTransactionManager(db));
            var actor=id();
            var duty=id();
            java.util.function.Function<CodReconciliationAccess.Action,CodReconciliationAccess> admission=action->
                    new CodReconciliationAccess(){
                public Assignment requireCurrent(Object resource,UUID organization) {
                    assertSame(TransactionSynchronizationManager.getResource(db),resource);
                    assertEquals(org,organization);
                    return new Assignment(actor,duty,1,org,action);
                }
                public void requireDistinct(Object resource,UUID organization,List<UUID> actors) { fail("premature close"); }
            };
            var controls=host.getBean(com.elogistic.backend.finance.api.CodControlRevisions.class);
            var missingBinding=new Binding(Action.COD_CONTROL_RECORD,Operation.CONFIRM,org,id(),1,id());
            var missingCommand=new Command(missingBinding,id(),1);
            var missingAccess=new CodCaseAccess(){
                public Assignment requireCurrent(Object resource,Binding operation){
                    assertSame(TransactionSynchronizationManager.getResource(db),resource);
                    assertEquals(missingBinding,operation);
                    return new Assignment(actor,duty,1,operation);
                }
                public void requireDistinct(Object resource,Binding operation,List<UUID> people){fail("no dossier");}
            };
            assertThrows(Unavailable.class,()->tx.execute(t->controls.record(missingAccess,missingCommand)));
            assertThrows(SecurityException.class,()->tx.execute(t->controls.receipt(missingAccess,missingCommand)));
            var read=admission.apply(CodReconciliationAccess.Action.READ);
            assertThrows(Unavailable.class,()->tx.execute(t->preview.preview(read,org,date)));
            assertThrows(com.elogistic.backend.finance.api.CodReconciliationReceipts.Conflict.class,
                    ()->tx.execute(t->close.close(admission.apply(CodReconciliationAccess.Action.CLOSE),command)));
            assertThrows(Unavailable.class,()->tx.execute(t->receipts.lookup(read,command)));
            assertEquals(0,new JdbcTemplate(db).queryForObject("SELECT count(*) FROM finance.cod_reconciliation_period",Integer.class));
        }
    }

    private void previewOriginal(boolean revoked) {
        try (var host=new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            host.setEnvironment(previewEnvironment());
            host.registerBean(DataSource.class,()->ds);
            host.registerBean(JdbcCodReviewEvidence.class,this::store);
            host.register(com.elogistic.backend.testsupport.ReconciliationPreviewTestHost.class);
            host.refresh();
            var preview=host.getBean(CodReconciliationPreview.class);
            assertTrue(host.getBeansOfType(com.elogistic.backend.finance.api.CodReconciliationClose.class).isEmpty());
            assertTrue(host.getBeansOfType(com.elogistic.backend.finance.api.CodReconciliationReceipts.class).isEmpty());
            assertEquals(1,host.getBeansOfType(com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.class).size());

            var assignedReader=readerGrant==null?id():readerGrant.accountId();
            var readDuty=id();
            java.util.function.Function<UUID,CodReconciliationAccess> forDuty=duty->new CodReconciliationAccess() {
                private final Assignment issued=new Assignment(assignedReader,duty,1,scope.organization(),Action.READ);
                public Assignment requireCurrent(Object resource, UUID organization) {
                    assertSame(TransactionSynchronizationManager.getResource(ds),resource);
                    assertEquals(scope.organization(),organization);
                    return issued;
                }
                public void requireDistinct(Object r, UUID organization,List<UUID> ids) { fail("no close"); }
            };
            var reader=forDuty.apply(readDuty);
            java.util.function.Supplier<CodReconciliationPreview.Summary> read=()->
                    tx.execute(t->preview.preview(reader,scope.organization(),day));
            assertThrows(Unavailable.class,read::get);
            if (revoked) return;
            var b=new Binding(Action.COD_CONTROL_RECORD,Operation.CONFIRM,scope.organization(),id(),1,id());
            var cmd=new Command(b,id(),1);
            var organizationEvidence=new JdbcControlRevisions.Decision(scope.organization(),b.caseId(),1,reviewer,
                    cmd.evidence(),1,java.util.Optional.empty(),0,Instant.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(300),
                    false,false,false,java.util.Set.copyOf(roster.actors()));
            var controls=new JdbcControlRevisions(ds,"TEST",(resource,request)->{
                var bound=request.binding();
                assertEquals(b.scopeId(),bound.scopeId());
                assertEquals(b.action(),bound.action());
                assertEquals(b.caseId(),bound.caseId());
                assertEquals(b.revision(),bound.revision());
                assertEquals(b.originalKey(),bound.originalKey());
                assertEquals(cmd.evidence(),request.evidence());
                assertEquals(cmd.evidenceVersion(),request.evidenceVersion());
                assertTrue(bound.operation()==Operation.CONFIRM || bound.operation()==Operation.RECEIPT);
                return organizationEvidence;
            });
            assertNotNull(commitAndRecover(controls,cmd));
            var before=count();
            var result=read.get();
            assertEquals(1,result.lineCount());
            assertEquals(0,result.matchedCount());
            assertEquals(0,result.matchedVnd());
            assertEquals(result,read.get());
            // A different assignment must produce identical totals but a distinct close binding.
            var otherDuty=forDuty.apply(id());
            var other=tx.execute(t->preview.preview(otherDuty,scope.organization(),day));
            assertEquals(result.lineCount(),other.lineCount());
            assertEquals(result.matchedCount(),other.matchedCount());
            assertEquals(result.matchedVnd(),other.matchedVnd());
            assertNotEquals(result.digest(),other.digest());
            if(readerGrant!=null) {
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                assertDoesNotThrow(()->com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.signedPreview(
                        ds,readerGrant,scope.organization(),readDuty,access->preview.preview(access,scope.organization(),day),result));
            }
            assertEquals(before,count());
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_collection",Integer.class));
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_reconciliation_period",Integer.class));
        }
    }

    public void verify(UUID shipment) {
        assertEquals(shipment,scope.shipment());
        assertEquals(1,count());
        assertThrows(Unavailable.class,()->new JdbcCodReviewEvidence(ds,"LOCAL",proof));
        var control=review(Kind.CONTROL,1,"2",reviewer);
        var key=id();
        var swapped=new Review(new Scope(id(),shipment,scope.obligation()),origin,doc("7"),day,
            reviewer,1,0,Kind.CONTROL,control.until(),control.controls(),null,roster);
        assertThrows(Unavailable.class,()->record(swapped,reviewer,id(),Operation.CONFIRM));
        var expired=new Review(scope,origin,doc("8"),day,reviewer,1,0,Kind.CONTROL,
                Instant.EPOCH,control.controls(),null,roster);
        assertThrows(DataAccessException.class,()->record(expired,reviewer,id(),Operation.CONFIRM));
        var participant=review(Kind.CONTROL,1,"9",roster.payer());
        assertThrows(SecurityException.class,()->record(participant,roster.payer(),id(),Operation.CONFIRM));
        assertThrows(SecurityException.class,()->record(control,id(),key,Operation.CONFIRM));
        assertThrows(Unavailable.class,()->record(control,reviewer,key,Operation.RECEIPT));
        assertThrows(DataAccessException.class,()->record(review(Kind.BALANCE,1,"3",reviewer),reviewer,id(),Operation.CONFIRM));
        active=control;
        tx.executeWithoutResult(t->{
            store().record(access(reviewer),command(control,Operation.CONFIRM,key));
            t.setRollbackOnly();
        });
        assertEquals(1,count());
        if (signedReviewer!=null) {
            assertThrows(SecurityException.class,()->signedRecord(control,key,Operation.CONFIRM,true));
            assertEquals(1,count(),"Revocation before commit must roll the review back");
        }
        var first=signedReviewer==null?record(control,reviewer,key,Operation.CONFIRM):
                assertDoesNotThrow(()->signedRecord(control,key,Operation.CONFIRM,false));
        if(signedReviewer!=null)assertEquals(first,assertDoesNotThrow(()->signedRecord(control,key,Operation.RECEIPT,false)));
        var changed=review(Kind.CONTROL,1,"b",reviewer);
        assertThrows(com.elogistic.backend.finance.api.CodReconciliationReceipts.Conflict.class,
                ()->record(changed,reviewer,key,Operation.CONFIRM));
        var revoked=new CodCaseAccess() {
            int checks;
            public Assignment requireCurrent(Object resource,Binding b) {
                if (++checks==3) throw new SecurityException();
                return new Assignment(reviewer,assignment,1,b);
            }
            public void requireDistinct(Object resource,Binding b,List<UUID> participants) {
                assertEquals(roster.actors(),participants);
            }
        };
        assertThrows(SecurityException.class,()->tx.executeWithoutResult(t->store().record(
                revoked,command(changed,Operation.RECEIPT,key))));
        assertEquals(3,revoked.checks);
        assertEquals(first,record(control,reviewer,key,Operation.RECEIPT));
        assertEquals(first,record(control,reviewer,key,Operation.CONFIRM));
        var wrong=id();
        assertThrows(DataAccessException.class,()->record(review(Kind.BALANCE,2,"4",wrong),wrong,id(),Operation.CONFIRM));
        var balance=review(Kind.BALANCE,2,"5",reviewer);
        var mixed=new Review(scope,origin,doc("a"),day,reviewer,2,0,Kind.BALANCE,balance.until(),
                null,new Balance(balance.balance().charge()+1,0,0),roster);
        assertThrows(DataAccessException.class,()->record(mixed,reviewer,id(),Operation.CONFIRM));
        var balanceKey=id();
        var second=signedReviewer==null?record(balance,reviewer,balanceKey,Operation.CONFIRM):
                assertDoesNotThrow(()->signedRecord(balance,balanceKey,Operation.CONFIRM,false));
        if(signedReviewer!=null)assertEquals(second,assertDoesNotThrow(()->signedRecord(balance,balanceKey,Operation.RECEIPT,false)));
        assertNotEquals(first.id(),second.id());
        assertEquals(second,record(balance,reviewer,balanceKey,Operation.RECEIPT));
        assertEquals(3,count());
        active=control;
        var command=command(control,Operation.CONFIRM,id());
        var receipt=commitAndRecover(new JdbcControlRevisions(ds,"TEST",store()),command);
        assertNotNull(receipt);
        assertFalse(receipt.blocked());
        checkClose(day,receipt.id());
        assertThrows(Unavailable.class,()->checkClose(day.plusDays(1),receipt.id()));
        assertThrows(Unavailable.class,()->checkClose(day,id()));
        var current=balanceFor(control,second.id(),0);
        verifyPair(current);
        // Real V98.7/PG query compatibility. Metadata alone never invents a
        // matched period, collection, remittance or Cashier receipt.
        var planned=new ReviewedFreightCharges.Participants(scope.organization(),reviewer,reviewer,
                roster.collector(),roster.submitter(),roster.cashier(),roster.closer(),roster.approver(),
                roster.payer(),current.checks().roster().payoutAssignment(),1);
        var committed=ReviewedFreightCharges.committedBalances(ds,scope.shipment(),planned);
        var document=new com.elogistic.backend.finance.api.FreightAdjustmentAccess.Binding(scope.organization(),
                scope.shipment(),current.obligation(),com.elogistic.backend.finance.api.FreightAdjustmentAccess.Action.PREVIEW,null);
        assertThrows(IllegalStateException.class,()->tx.execute(t->committed.locked(
                TransactionSynchronizationManager.getResource(ds),document,current.review())));
        assertThrows(IllegalStateException.class,()->verifyPair(balanceFor(control,first.id(),0)));
        assertThrows(IllegalStateException.class,()->verifyPair(balanceFor(control,second.id(),1)));
        assertThrows(IllegalStateException.class,()->verifyPair(balanceFor(balance,second.id(),0)));
        previewOriginal(false);
        revokeAndRace(receipt.id(),current);
        previewOriginal(true);
        assertThrows(IllegalStateException.class,()->verifyPair(current));
        assertThrows(Unavailable.class,()->record(control,reviewer,key,Operation.RECEIPT));
        assertThrows(Unavailable.class,()->record(balance,reviewer,balanceKey,Operation.RECEIPT));
        assertEquals(4,count());
    }
}
