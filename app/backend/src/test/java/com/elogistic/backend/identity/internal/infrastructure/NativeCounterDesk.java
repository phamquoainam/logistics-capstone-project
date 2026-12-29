package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.WorkforceCommands;
import com.elogistic.backend.finance.internal.infrastructure.EFinanceBusinessClockPostgresCases;
import com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage;
import com.elogistic.backend.finance.internal.infrastructure.BatchStatementChecks;
import com.elogistic.backend.identity.api.WorkforceQueries;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Private TEST adapter. No assignment, counting, closing or submission command. */
final class NativeCounterDesk {
    private final AdminOnboardingPostgresFixture fixture;
    private final DataSource source;
    private final CurrentLegCommandPostgresCases.Scope scope;
    private final NativeCodFinalLease delivery;
    private final UUID ops,driver,site;
    private final CourierNativeHttpsHost.Credentials manager,mobile;
    private boolean consumed;

    NativeCounterDesk(AdminOnboardingPostgresFixture fixture,DataSource source,
            CurrentLegCommandPostgresCases.Scope scope,NativeCodFinalLease delivery,UUID ops,UUID driver,
            UUID site,CourierNativeHttpsHost.Credentials manager,CourierNativeHttpsHost.Credentials mobile) {
        this.fixture=fixture;this.source=source;this.scope=scope;this.delivery=delivery;
        this.ops=ops;this.driver=driver;this.site=site;this.manager=manager;this.mobile=Objects.requireNonNull(mobile);
    }

    static void noPriorCashier(WorkforceQueries.Page page) {
        if(page==null || !page.items().isEmpty() || page.nextCursor()!=null)throw NativeCodRemittance.denied();
    }

    private WorkforceQueries.Page roster(){
        var admin=scope.administration();
        var queries=new JdbcWorkforceQueries(source,admin);
        return admin.execute(scope.request(),null,c->queries.list(c,
                new WorkforceQueries.Query(WorkforceCommands.Purpose.FINANCE,null,null,8)));
    }

    private UUID invite(CourierNativeHttpsHost.Credentials clerk) throws Exception {
        noPriorCashier(roster());
        return invite(clerk,"cashier",0);
    }

    private UUID invite(CourierNativeHttpsHost.Credentials clerk,String role,int existing) throws Exception {
        if(existing>0 && (!NativeCodFinalAcceptance.financeRequested() || existing>6))throw NativeCodRemittance.denied();
        var clock=Clock.systemUTC();
        var commands=new JdbcWorkforceCommands(source,scope.administration(),fixture.protection(),()->true);
        var input=new WorkforceCommands.Invitation("Synthetic E "+role,clerk.login(),
                WorkforceCommands.Purpose.FINANCE,existing==0?"Single isolated final Station cashier":"Isolated batch "+role);
        scope.finalDevice().requireCurrent();
        var invited=commands.invite(scope.request(),UUID.randomUUID(),input);
        if(invited.replayed())throw NativeCodRemittance.denied();
        try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null)){
            var transport=new SmtpCustomerDelivery(new SmtpCustomerDelivery.Settings("127.0.0.1",inbox.port(),
                    SmtpCustomerDelivery.Mode.TEST_LOOPBACK,null,null,"finance-sender@example.invalid",
                    Set.of("example.invalid"),"https://127.0.0.1:5173",true),clock);
            var worker=StaffInvitationDeliveryWorker.finance(JdbcInvitationOutbox.finance(source,fixture.protection(),
                    new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2)),clock),transport,()->true);
            if(!worker.runOne()||inbox.messages().size()!=1)throw NativeCodRemittance.denied();
            var message=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),
                    new java.io.ByteArrayInputStream(inbox.messages().getFirst()));
            var proof=java.util.regex.Pattern.compile("https://127[.]0[.]0[.]1:5173/finance/charges/activate#proofId=([a-f0-9-]{36})&token=([A-Za-z0-9_-]{43})")
                    .matcher(CustomerSmtpTestInbox.plainText(message));
            if(!proof.find() || !clerk.login().equals(((jakarta.mail.internet.InternetAddress)
                    message.getAllRecipients()[0]).getAddress()))throw NativeCodRemittance.denied();
            byte[] token=proof.group(2).getBytes(StandardCharsets.US_ASCII);
            try {
                scope.finalDevice().requireCurrent();
                JdbcStaffInvitationActivation.finance(source,fixture.protection(),clock)
                        .accept(UUID.fromString(proof.group(1)),token,clerk.password(),UUID.randomUUID(),UUID.randomUUID());
            } finally { Arrays.fill(token,(byte)0); }
        }
        var page=roster();
        if(page.nextCursor()!=null || page.items().size()!=existing+1 || page.items().stream().noneMatch(
                row->"ACTIVE".equals(row.accountStatus()) && invited.targetId().equals(row.accountId())))
            throw NativeCodRemittance.denied();
        return invited.targetId();
    }

    static final Set<String> COUNTER_TABLES=Set.of("cod_cashier_shift_revision","cod_remittance_request",
            "cod_remittance_item","cod_count_receipt","cod_count_item","cod_shift_close_item","cod_pending_holder_statement");

    static void verifyDelta(Map<String,String> before,Map<String,String> after,boolean closed){
        var expected=new TreeMap<>(before);
        long prepared=COUNTER_TABLES.stream().filter(name->before.containsKey("commercial:finance."+name)).count();
        if(prepared!=0 && prepared!=COUNTER_TABLES.size())throw NativeCodRemittance.denied();
        for(var name:COUNTER_TABLES){
            String key="commercial:finance."+name,actual=after.get(key);
            if((prepared!=0 && !"EMPTY".equals(before.get(key)))||actual==null ||
                    (closed&&!name.equals("cod_pending_holder_statement") ?
                    !actual.matches("[a-f0-9]{32}") : !"EMPTY".equals(actual)))throw NativeCodRemittance.denied();
            expected.put(key,actual);
        }
        if(!expected.equals(after))throw NativeCodRemittance.denied();
    }

    void complete(NativeCodCohortProof.Original cod,NativeCodCohortProof.Receipt receipt,
                  Map<String,String> baseline) throws Exception {
        if(consumed || cod==null || receipt==null)throw NativeCodRemittance.denied();
        consumed=true;
        var prepared=scope.finalDevice();
        prepared.requireCurrent();
        delivery.close();
        if(!delivery.closedAndVerified())throw NativeCodRemittance.denied();
        var end=NativeCodCohortProof.deadline(scope.until(),cod).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var jdbc=new JdbcTemplate(source);
        if(!NativeCodRemittance.clean(jdbc,ops,driver,site,end))throw NativeCodRemittance.denied();
        var output=Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")).toRealPath();
        var trace=new LinkedHashMap<String,Object>();
        trace.put("source",prepared.metadata.get("sourceSha"));
        trace.put("helper",prepared.metadata.get("helperSha256"));
        trace.put("deadline",end.toString());
        trace.put("collectionDigest",digest(receipt.collectionId()));
        trace.put("collectedUtc",receipt.collectedAt().toString());
        trace.put("collectedVnd",cod.amountVnd());
        trace.put("fin02Revoked",5);
        trace.put("matchedPod",2);
        recordEvidence(output,"collection",trace);
        prepared.requireCurrent();
        NativeCodRemittance.schema(fixture.database(),fixture.realm());
        verifyDelta(baseline,CourierCompletionWriterPostgresCases.unrelated(fixture),false);
        if(!NativeCodRemittance.receiptMatches(jdbc,receipt,driver,site,cod,end))throw NativeCodRemittance.denied();
        var clerk=new CourierNativeHttpsHost.Credentials("isolated-cashier@example.invalid",
                PostgresTestcontainersSupport.password());
        var cashier=invite(clerk);
        var proof=NativeCodRemittance.afterCollection(source,delivery,ops,driver,cashier,site,cod,receipt,scope.until());
        var organization=Boolean.getBoolean("test.e.business-clock")?jdbc.queryForObject("""
                SELECT o.organization_id FROM finance.cod_obligation o
                JOIN finance.cod_collection c ON c.obligation_id=o.id AND c.environment=o.environment
                WHERE o.id=? AND o.shipment_id=? AND c.id=? AND o.environment='TEST'
                """,UUID.class,cod.obligation(),cod.shipment(),receipt.collectionId()):null;
        observe(proof,cashier,clerk,organization,baseline,output,trace,()->NativeCodRemittance.settledAtCounter(
                jdbc,ops,driver,cashier,site,receipt.collectionId(),cod.amountVnd(),end));
        var references=references(jdbc,receipt.collectionId());
        references.forEach((key,value)->{
            if(value instanceof UUID id)trace.put(key+"Digest",digest(id));
            else if(value instanceof Long vnd && key.endsWith("_vnd"))trace.put(key,vnd);
            else throw NativeCodRemittance.denied();
        });
        recordEvidence(output,"matched",trace);
        System.out.println("TEST_E_FIN03_PG_MATCHED_ONE_SHIFT_ONE_COLLECTION_TWO_POD_FIVE_THEN_SIX_REVOKED");
        if(scope.financeReady()!=null){
            // Run before deliverCodAfterReceiving closes this prepared handle
            // and before the original Workforce admission/session goes out of scope.
            prepared.requireCurrent();
            scope.financeReady().accept(scope);
            prepared.requireCurrent();
        }
    }

    boolean deliveryCurrent() {
        return !delivery.closedAndVerified() && Instant.now().isBefore(delivery.deliveryEnd());
    }

    /** One independent cashier for all three collections. The original deadline stays in force. */
    void completeBatch(com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage coverage,
            Map<NativeCodCohortProof.Original,NativeCodCohortProof.Receipt> received,
            Map<String,String> baseline) throws Exception {
        if(consumed || coverage==null || received==null || received.size()!=3
                || Boolean.getBoolean("test.e.business-clock") || scope.financeReady()!=null)
            throw NativeCodRemittance.denied();
        consumed=true;
        var receipts=Map.copyOf(received);
        var prepared=scope.finalDevice();
        prepared.requireCurrent();
        delivery.close();
        if(!delivery.closedAndVerified())throw NativeCodRemittance.denied();
        NativeCodRemittance.schema(fixture.database(),fixture.realm());
        var clerk=new CourierNativeHttpsHost.Credentials("isolated-cashier@example.invalid",
                PostgresTestcontainersSupport.password());
        var cashier=invite(clerk);
        verifyDelta(baseline,CourierCompletionWriterPostgresCases.unrelated(fixture),false);
        var proof=NativeCodRemittance.afterBatchCollection(source,delivery,ops,driver,cashier,site,coverage,
                receipts,scope.until());
        var jdbc=new JdbcTemplate(source);
        var output=Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")).toRealPath();
        var trace=new LinkedHashMap<String,Object>();
        trace.put("source",prepared.metadata.get("sourceSha"));
        trace.put("deadline",proof.end().toString());
        trace.put("fin02Revoked",5);
        trace.put("matchedPod",6);
        trace.put("helper",prepared.metadata.get("helperSha256"));
        trace.put("collectionDigests",receipts.values().stream().map(r->digest(r.collectionId())).sorted().toList());
        recordEvidence(output,"batch-collection",trace);
        observe(proof,cashier,clerk,null,baseline,output,trace,()->NativeCodRemittance.batchAtCounter(
                jdbc,ops,driver,cashier,site,receipts,proof.end()));
        var tx=new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.support.JdbcTransactionManager(source));
        var items=tx.execute(t->coverage.countedBatch());
        trace.put("requestDigest",digest(items.getFirst().request()));
        trace.put("countReceiptDigest",digest(items.getFirst().countReceipt()));
        trace.put("matchedVnd",items.stream().mapToLong(i->i.collectedVnd()).reduce(0L,Math::addExact));
        prepared.requireCurrent();
        if(!Instant.now().isBefore(proof.end()))throw NativeCodRemittance.denied();
        recordEvidence(output,"batch-matched",trace);
        if(NativeCodFinalAcceptance.financeRequested()){
            if(!delivery.closedAndVerified() || !Boolean.TRUE.equals(trace.get("sixRevocationsVerified")))
                throw NativeCodRemittance.denied();
            settle(coverage,items,output,trace);
        }
    }

    private void settle(FreshCodReviewCoverage coverage,List<FreshCodReviewCoverage.CommittedRemittance> items,
                        Path output,Map<String,Object> trace) throws Exception {
        var from=Instant.now();
        var start=Instant.ofEpochMilli(java.lang.management.ManagementFactory.getRuntimeMXBean().getStartTime());
        var until=NativeCodFinalAcceptance.financeEnd(from,start);
        var db=fixture.database();
        var jdbc=new JdbcTemplate(source);
        var anchor=items.getFirst();
        var org=anchor.organization();
        var schema=EFinanceBusinessClockPostgresCases.threeOrderSchema(db,fixture.realm());
        if(!"98.7".equals(schema.info().current().getVersion().toString()) || schema.migrate().migrationsExecuted!=2)
            throw NativeCodRemittance.denied();
        schema.validate();
        var basis=EFinanceBusinessClockPostgresCases.begin(db,source,coverage,anchor.shipment(),anchor.obligation(),until);
        var day=basis.day();
        var files=coverage.reviewRegister(items,day);
        var actors=new LinkedHashMap<String,UUID>();
        var logins=new HashMap<String,CourierNativeHttpsHost.Credentials>();
        for(var role:List.of("reviewer","closer","freight","preparer","approver","payer")){
            if(!Instant.now().isBefore(until))throw NativeCodRemittance.denied();
            var login=new CourierNativeHttpsHost.Credentials("isolated-"+role+"@example.invalid",
                    PostgresTestcontainersSupport.password());
            actors.put(role,invite(login,role,actors.size()+1));
            logins.put(role,login);
        }
        var prepared=scope.finalDevice();
        var origin=prepared.origin.toString();
        var tls=prepared.tls();
        trace.put("financeUntil",until.toString());
        trace.put("businessDate",day.toString());
        try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null,120000);
            var duties=new BatchFinanceDuties(source,org,items,actors.get("reviewer"),actors.get("closer"),
                    actors.get("freight"),actors.get("preparer"),actors.get("approver"),actors.get("payer"),from,until)){
            var properties=FinanceHttpsRuntime.settings(fixture,prepared.directory,prepared.password,
                    prepared.origin.getPort(),origin,inbox);
            FinanceHttpsRuntime.settlementSettings(properties);
            NativeCounterWeb.serve(properties,prepared.directory.resolve("counter-web"));
            try(var host=FinanceHttpsRuntime.settlementHost(source,new IsolatedCashierShiftPeople(source),
                    properties,c->duties.install(c,coverage,files));
                var tools=new BatchFinanceHttp(org,until,origin,tls)){
                if(host.getBean("dataSource")!=source)throw NativeCodRemittance.denied();
                for(var e:actors.entrySet())tools.login(e.getKey(),e.getValue(),logins.get(e.getKey()));
                var balances=BatchReconciliationHttp.execute(tools,duties,jdbc,items,files,day,()->{
                    try{EFinanceBusinessClockPostgresCases.advance(db,source,coverage,basis,anchor);}
                    catch(Exception ex){throw new IllegalStateException("BL501_CUTOFF_REFUSED",ex);}
                });
                trace.put("matchedLines",balances.size());
                trace.put("heldLines",1);
                trace.put("prematureCloseRejected",true);
                recordEvidence(output,"reconciled",trace);
                var settlement=BatchSettlementHttp.execute(tools,duties,jdbc,items,files,day,balances);
                var history=tools.post("closer","settlements/history",Map.of("businessDate",day.toString()),null,200);
                trace.put("settlementDigest",digest(settlement));
                for(var field:List.of("grossVnd","deductionsVnd","netVnd"))
                    trace.put(field,Long.parseLong(history.required(field).stringValue()));
                recordEvidence(output,"paid",trace);
                var owner=jdbc.queryForObject("SELECT creator_account_id FROM finance.pilot_shipping_obligation WHERE id=? AND organization_id=?",
                        UUID.class,anchor.freight(),org);
                try(var customer=new BatchMerchantHttp(org,origin,tls,until)){
                    try(var grant=MerchantStatementScopePostgresCases.openBatchStatement(db,items,settlement,until)){
                        var held=files.stream().filter(file -> file.shipmentControls().held())
                                .findFirst().orElseThrow().shipment();
                        if(Boolean.getBoolean("test.bl501.merchant-web")){
                            var credentials=S003CustomerBrowserRuntime.operationsCustomerControlCredentials();
                            var operator=NativeCounterWeb.validated("BL501_MERCHANT_OPERATOR");
                            NativeCounterWeb.runOperator(new ProcessBuilder("node",operator.toString()),
                                Map.of("origin",origin,"limit",until.toString(),
                                    "certificate",prepared.directory.resolve("server-cert.pem").toString(),
                                    "owner",owner.toString(),"organization",org.toString(),
                                    "credentials",List.of(credentials.login(),credentials.password()),
                                    "shipments",items.stream().map(i->i.shipment().toString()).toList(),
                                    "held",held.toString()),()->{
                                        if(!host.isActive() || !Instant.now().isBefore(until))throw NativeCodRemittance.denied();
                                    },"COD_SHIPMENTS_VERIFIED");
                            trace.put("merchantShipmentBrowserReads",3);
                        }
                        customer.login(owner);
                        BatchStatementChecks.execute(org,day,history,items,held,customer);
                    }
                    customer.verifyRevoked(day,settlement,items.stream().map(i -> i.shipment()).toList());
                }
            }
        }
        if(!Instant.now().isBefore(until) || jdbc.queryForObject(
                "SELECT count(*) FROM merchant.member_grant WHERE permission='cod.statement.read'",Integer.class)!=0)
            throw NativeCodRemittance.denied();
        trace.put("merchantScopeRevoked",true);
        trace.put("financeClosed",Instant.now().toString());
        recordEvidence(output,"statement",trace);
    }

    private void observe(NativeCodRemittance.Proof proof,UUID cashier,CourierNativeHttpsHost.Credentials clerk,
            UUID organization,Map<String,String> baseline,Path output,Map<String,Object> trace,
            java.util.function.BooleanSupplier matched)throws Exception {
        var jdbc=new JdbcTemplate(source);
        var prepared=scope.finalDevice();
        var end=proof.end();
        var directory=new IsolatedCashierShiftPeople(source);
        var from=Instant.now();
        directory.bindSubmitter(driver,driver);
        directory.append(ops,new IsolatedCashierShiftPeople.Membership(UUID.randomUUID(),1,ops,site,
                IsolatedCashierShiftPeople.Role.R19,from,end,false));
        directory.append(cashier,new IsolatedCashierShiftPeople.Membership(UUID.randomUUID(),1,cashier,site,
                IsolatedCashierShiftPeople.Role.R23,from,end,false));
        var lease=NativeCodFinalLease.forCashier(fixture,source,scope);
        try {
            try(lease) {
                prepared.requireCurrent();
                lease.openCashier(proof);
                NativeCounterWeb.observe(fixture,source,directory,prepared,site,manager,clerk,mobile,end,organization,matched);
            }
        } finally {
            trace.put("sixRevocationsVerified",lease.closedAndVerified());
            trace.putAll(observed(jdbc,site));
            recordEvidence(output,"readback",trace);
        }
        if(!lease.closedAndVerified() || !NativeCodRemittance.clean(jdbc,ops,driver,site,delivery.deliveryEnd(),end))
            throw NativeCodRemittance.denied();
        verifyDelta(baseline,CourierCompletionWriterPostgresCases.unrelated(fixture),true);
        prepared.requireCurrent();
        if(!matched.getAsBoolean())throw NativeCodRemittance.denied();
    }
    static Map<String,Object> references(JdbcTemplate jdbc,UUID collection){
        return jdbc.queryForMap("""
                SELECT i.request_id, k.collection_id, t.id AS receipt, r.shift_id,
                       i.declared_vnd,k.counted_vnd,k.accepted_vnd,k.excess_vnd,k.outstanding_vnd
                FROM finance.cod_remittance_item i JOIN finance.cod_remittance_request r ON r.id=i.request_id
                JOIN finance.cod_count_item k ON k.request_id=i.request_id AND k.collection_id=i.collection_id
                JOIN finance.cod_count_receipt t ON t.request_id=i.request_id WHERE i.collection_id=?
                """,collection);
    }

    static Map<String,Object> observed(JdbcTemplate jdbc,UUID site){
        return jdbc.queryForMap("""
            SELECT (SELECT count(*) FROM finance.cod_remittance_request) requests,
                   (SELECT count(*) FROM finance.cod_count_receipt) receipts,
                   (SELECT count(*) FROM finance.cod_cashier_shift_revision WHERE closed) closed_shifts,
                   (SELECT count(*) FROM dispatch.operational_site_assignment
                     WHERE site_id=? AND state='ACTIVE' AND permission IN ('COD_CASHIER_ASSIGN',
                         'COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ',
                         'COD_CASHIER_COUNT','COD_CASHIER_CLOSE')) active_counter_grants
            """,site);
    }
    private static String digest(UUID id){
        try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(id.toString().getBytes(StandardCharsets.US_ASCII)));}
        catch(java.security.NoSuchAlgorithmException ex){throw NativeCodRemittance.denied();}
    }
    private static void recordEvidence(Path dir,String stage,Map<String,Object> record)throws Exception{
        var encoded=tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(record);
        var path=dir.resolve("e-fin03-"+stage+"-safe.json");
        Files.writeString(path,encoded,StandardOpenOption.CREATE_NEW,StandardOpenOption.SYNC);
        if(!Files.readString(path).equals(encoded))throw NativeCodRemittance.denied();
    }
}
