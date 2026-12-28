package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.internal.ProductionFinanceChargesConfiguration;
import com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.workflow.internal.web.AdminBrowserRuntime;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import javax.net.ssl.*;
import javax.sql.DataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.context.support.StandardServletEnvironment;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Actual TLS/cookies/SYSTEM/SMTP/PG wiring; no manufactured Finance obligation or business UAT claim. */
final class FinanceHttpsRuntime {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @TestConfiguration(proxyBeanMethods=false)
    @Import({WorkforceHttpsRuntime.Host.class,ProductionFinanceChargesConfiguration.class,
        com.elogistic.backend.finance.internal.FinanceChargeReadConfiguration.class,
        com.elogistic.backend.orders.internal.BookingChargeConfiguration.class,
        com.elogistic.backend.workflow.internal.FinanceChargeConfiguration.class,
        com.elogistic.backend.workflow.internal.web.FinanceChargesHttp.class})
    static class Host{}

    static String csrf(WorkforceHttpsRuntime.Client client)throws Exception{
        var result=client.call("GET","/api/v1/finance-auth/csrf",null,null,false,Map.of());
        assertEquals(200,result.statusCode(),"FINANCE_CSRF_REQUIRED");
        assertEquals(Set.of("csrfToken"),JSON.readTree(result.body()).propertyNames());
        return JSON.readTree(result.body()).get("csrfToken").asString();
    }
    private static String login(WorkforceHttpsRuntime.Client client,String email,String password)throws Exception{
        return login(client,email,password,null);
    }
    static String login(WorkforceHttpsRuntime.Client client,String email,String password,UUID expected)throws Exception{
        var response=client.call("POST","/api/v1/finance-auth/login",Map.of("email",email,"password",password),null,true,Map.of("X-CSRF-Token",csrf(client)));
        assertEquals(200,response.statusCode(),"FINANCE_NATIVE_LOGIN_REQUIRED");
        var body=JSON.readTree(response.body());assertEquals(Set.of("accessToken","expiresAt","accountId"),body.propertyNames());
        if(expected!=null && !expected.toString().equals(body.required("accountId").asString()))throw new SecurityException();
        var cookies=response.headers().allValues("Set-Cookie");
        assertTrue(cookies.stream().anyMatch(c->c.startsWith("__Host-argopost.finance.refresh=")&&c.contains("Secure")&&c.contains("HttpOnly")&&c.contains("SameSite=Strict")&&c.contains("Path=/")),"FINANCE_SECURE_REFRESH_COOKIE_REQUIRED");
        assertFalse(cookies.stream().anyMatch(c->c.startsWith("__Host-elogistics.refresh=")),"FINANCE_MUST_NOT_ISSUE_SYSTEM_COOKIE");
        return body.get("accessToken").asString();
    }
    private static UUID organization(AdminOnboardingPostgresFixture fixture,String password)throws Exception{
        return organization(fixture.database(),password);
    }
    static UUID organization(com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database database,
                             String password)throws Exception{
        // Scoped authorization fixture only; canonical Merchant operator records its own evidence.
        UUID account=UUID.randomUUID(),org=UUID.randomUUID();String email="finance-http-scope-"+account+"@example.invalid";
        String verifier=new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(password);
        database.ownerExecute("INSERT INTO identity.user_account(id,username,display_name,email,status,email_verified,password_hash,activated_at,created_at,updated_at) VALUES('"+account+"','finance-http-scope-"+account+"','Synthetic scope owner','"+email+"','ACTIVE',TRUE,'"+verifier+"',clock_timestamp(),clock_timestamp(),clock_timestamp()); INSERT INTO identity.customer_identifier VALUES('"+UUID.randomUUID()+"','"+account+"','"+email+"',clock_timestamp(),'ACTIVE',1)");
        database.ownerExecute("BEGIN; SET LOCAL argopost.operator_environment='TEST'; SELECT merchant.configure_local_workspace('"+UUID.randomUUID()+"','PROVISION','"+org+"','Synthetic HTTP Finance scope','"+account+"','OWNER',ARRAY['dashboard.read']::TEXT[],'Owned HTTPS component scope'); COMMIT;");
        return org;
    }

    @TestConfiguration(proxyBeanMethods=false)
    @Import({Host.class,
        com.elogistic.backend.workflow.internal.BusinessCodBrowserConfiguration.class,
        com.elogistic.backend.orders.internal.CourierDeliveryCompletionConfiguration.class,
        com.elogistic.backend.finance.internal.PilotFinanceConfiguration.class,
        com.elogistic.backend.dispatch.internal.CashierJournalConfiguration.class,
        com.elogistic.backend.workflow.internal.CashierJournalWorkflowConfiguration.class,
        com.elogistic.backend.workflow.internal.web.CashierJournalHttp.class,
        com.elogistic.backend.workflow.internal.web.CourierRemittanceReceiptHttp.class,
        com.elogistic.backend.workflow.internal.web.CourierRemittanceSelectionHttp.class,
        com.elogistic.backend.workflow.internal.web.CourierRemittanceSubmissionHttp.class})
    static class RemittanceHost {}

    @TestConfiguration(proxyBeanMethods=false)
    @Import({RemittanceHost.class,
        com.elogistic.backend.identity.internal.ProductionCustomerConfiguration.class,
        com.elogistic.backend.orders.internal.PilotBookingConfiguration.class,
        com.elogistic.backend.dispatch.internal.StationIntakeConfiguration.class,
        com.elogistic.backend.workflow.internal.web.OperationalStationHttp.class,
        com.elogistic.backend.identity.internal.ProductionOperationsConfiguration.class,
        com.elogistic.backend.workflow.internal.CashierOpeningConfiguration.class,
        com.elogistic.backend.workflow.internal.CashierCountConfiguration.class,
        com.elogistic.backend.workflow.internal.CashierClosingConfiguration.class,
        com.elogistic.backend.workflow.internal.web.CashierAssignmentHttp.class,
        com.elogistic.backend.workflow.internal.web.CashierOpeningHttp.class,
        com.elogistic.backend.workflow.internal.web.CashierCountHttp.class,
        com.elogistic.backend.workflow.internal.web.CashierClosingHttp.class})
    static class Counter implements org.springframework.web.servlet.config.annotation.WebMvcConfigurer {
        @org.springframework.context.annotation.Bean
        com.elogistic.backend.merchant.api.customer.PilotCoverage counterCoverage(
                DataSource source,com.elogistic.backend.identity.api.customer.CustomerAdmission customers,
                com.elogistic.backend.identity.api.staff.OperationalStaffAdmission operations,
                @org.springframework.beans.factory.annotation.Qualifier("identityHttpClock") java.time.Clock clock) {
            return new com.elogistic.backend.merchant.internal.infrastructure.JdbcPilotCoverage(
                    source,customers,clock,operations,"TEST");
        }
        @Override public void addViewControllers(org.springframework.web.servlet.config.annotation.ViewControllerRegistry registry){
            for(var path:List.of("/ops/login","/ops/station","/ops/cashier-shifts","/finance/cashier"))
                registry.addViewController(path).setViewName("forward:/index.html");
        }
        @org.springframework.context.annotation.Bean
        com.elogistic.backend.workflow.internal.CashierAssignmentWorkflow shiftAssignment(
                com.elogistic.backend.identity.api.staff.OperationalStaffAdmission managers,
                com.elogistic.backend.identity.api.finance.CashierAdmission.Journal cashiers,
                com.elogistic.backend.dispatch.api.CashierShiftStations stations,
                IsolatedCashierShiftPeople people,
                com.elogistic.backend.workflow.internal.RemittanceWorkflow remittance){
            var shifts=new com.elogistic.backend.workflow.internal.CashierShiftWorkflow(
                    managers,cashiers,stations,people,remittance);
            return new com.elogistic.backend.workflow.internal.StationCashierAssignmentWorkflow(shifts);
        }
    }

    /** Explicit E host. Original Booking coverage, reviewed balances, the private
     * payout mode and finite issuer roster must be installed by the owning fixture. */
    @TestConfiguration(proxyBeanMethods=false)
    @Import({Counter.class,BatchMerchantHttp.Host.class,com.elogistic.backend.testsupport.ReconciliationPreviewTestHost.class,
        com.elogistic.backend.finance.internal.infrastructure.SettlementTestConfiguration.class,
        com.elogistic.backend.finance.internal.infrastructure.ReviewedFreightCharges.class,
        com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.FinanceBrowserConfiguration.class,
        com.elogistic.backend.workflow.internal.web.ReconciliationPreviewHttp.class,
        com.elogistic.backend.workflow.internal.web.ReconciliationReceiptHttp.class,
        com.elogistic.backend.workflow.internal.web.ReconciliationCloseHttp.class,
        com.elogistic.backend.workflow.internal.web.ReconciliationControlHttp.class,
        com.elogistic.backend.workflow.internal.web.ReconciliationReviewEvidenceHttp.class,
        com.elogistic.backend.workflow.internal.web.FreightDeductionHttp.class,
        com.elogistic.backend.workflow.internal.web.SettlementPreviewHttp.class,
        com.elogistic.backend.workflow.internal.web.SettlementHistoryHttp.class,
        com.elogistic.backend.workflow.internal.web.SettlementReceiptHttp.class,
        com.elogistic.backend.workflow.internal.web.SettlementPreparationHttp.class,
        com.elogistic.backend.workflow.internal.web.SettlementApprovalHttp.class,
        com.elogistic.backend.workflow.internal.web.SettlementPayoutHttp.class})
    static class Settlement implements org.springframework.web.servlet.config.annotation.WebMvcConfigurer {
        @Override public void addViewControllers(org.springframework.web.servlet.config.annotation.ViewControllerRegistry routes){
            routes.addViewController("/finance/reconciliation").setViewName("forward:/index.html");
        }
    }

    static void settlementSettings(Map<String,Object> properties) {
        BatchMerchantHttp.configure(properties);
        properties.put("shipping.pilot.cod-review-coverage-enabled",true);
        for(String name:List.of("reconciliation.read","reconciliation.preview","reconciliation.close",
                "reconciliation.controls","reconciliation.review-evidence","freight.deduction-approval",
                "settlement.preview","settlement.history","settlement.receipt",
                "settlement.prepare","settlement.approve","settlement.payout"))
            properties.put("finance."+name+".enabled",true);
    }

    /** Non-privileged startup probe. No duties, sessions, Booking or financial
     * results are created. This verifies composition, never E acceptance. */
    static void checkSettlementWiring(AdminOnboardingPostgresFixture fixture)throws Exception {
        var db=fixture.database();
        db.flyway("87",fixture.realm()).migrate();
        fixture.staffOperator();
        com.elogistic.backend.finance.internal.infrastructure.EFinanceBusinessClockPostgresCases
            .schema(db,fixture.realm()).migrate();
        DataSource source=new org.springframework.jdbc.datasource.DriverManagerDataSource(
            db.url(),db.runtime(),db.runtimePassword());
        var jdbc=new JdbcTemplate(source);
        var org=UUID.randomUUID();var shipment=UUID.randomUUID();
        var coverage=new com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage(source,org);
        var people=new IsolatedCashierShiftPeople(source);
        // One known identity, no append/assign/plan call: every financial command
        // remains closed. These opaque references establish no business facts.
        var issuer=new IsolatedReconciliationIssuer(source,Map.of(fixture.rootAccount(),fixture.rootAccount()));
        var recordIssuer=new IsolatedReconciliationIssuer(source,Map.of(fixture.rootAccount(),fixture.rootAccount()));
        var receiptIssuer=new IsolatedReconciliationIssuer(source,Map.of(fixture.rootAccount(),fixture.rootAccount()));
        var command=new com.elogistic.backend.finance.api.CodCaseAccess.Binding(
            com.elogistic.backend.finance.api.CodCaseAccess.Action.COD_CONTROL_RECORD,
            com.elogistic.backend.finance.api.CodCaseAccess.Operation.CONFIRM,org,UUID.randomUUID(),1,UUID.randomUUID());
        var recovery=new com.elogistic.backend.finance.api.CodCaseAccess.Binding(command.action(),
            com.elogistic.backend.finance.api.CodCaseAccess.Operation.RECEIPT,org,command.caseId(),1,command.originalKey());
        var planned=new com.elogistic.backend.finance.internal.infrastructure.ReviewedFreightCharges.Participants(
            org,fixture.rootAccount(),fixture.rootAccount(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),
            UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),1);
        Path parent=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toRealPath();
        Path dir=Files.createDirectory(parent.resolve("finance-wiring-"+UUID.randomUUID()));
        String password=PostgresTestcontainersSupport.password();var certificate=AdminBrowserRuntime.certificate(dir,password);
        var trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);trust.setCertificateEntry("owned",certificate);
        var managers=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());managers.init(trust);
        var tls=SSLContext.getInstance("TLS");tls.init(null,managers.getTrustManagers(),new SecureRandom());
        int port;try(var socket=new java.net.ServerSocket()){socket.bind(new InetSocketAddress("127.0.0.1",0));port=socket.getLocalPort();}
        String origin="https://127.0.0.1:"+port;
        try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null,120000)){
            var properties=settings(fixture,dir,password,port,origin,inbox);
            Path web=Path.of("").toAbsolutePath().normalize().getParent()
                    .resolve("frontend/web/dist-customer").toRealPath();
            assertTrue(Files.isRegularFile(web.resolve("index.html")),"BUILT_FINANCE_WEB_REQUIRED");
            NativeCounterWeb.serve(properties,web);
            settlementSettings(properties);
            try(var host=settlementHost(source,people,properties,context->{
                var beans=context.getBeanFactory();coverage.install(context);
                com.elogistic.backend.finance.internal.infrastructure.SettlementTestConfiguration.installCreditSimulation(context);
                com.elogistic.backend.finance.internal.infrastructure.ReviewedFreightCharges.installCommittedBalances(context,shipment,planned);
                beans.registerSingleton("originalPayoutReview",
                    (com.elogistic.backend.finance.internal.infrastructure.ReviewedFreightCharges.PayoutReview)(holder,roles,payer)->
                        issuer.requirePayoutReview(holder,new IsolatedReconciliationIssuer.PayoutRoster(
                            roles.organization(),roles.controlReviewer(),roles.balanceReviewer(),roles.collector(),roles.submitter(),
                            roles.cashier(),roles.closer(),roles.deductionApprover(),roles.payer(),roles.assignmentId(),roles.version()),payer));
                beans.registerSingleton("originalBrowserIssuers",new com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.BrowserIssuers(
                    issuer,issuer,issuer,issuer,issuer));
                beans.registerSingleton("originalControlIssuers",new com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.ControlIssuers(
                    Map.of(command,recordIssuer,recovery,receiptIssuer)));
                beans.registerSingleton("originalReviewIssuers",new com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.ReviewIssuers(
                    new com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.ControlIssuers(Map.of(command,recordIssuer,recovery,receiptIssuer))));
                var freight=new com.elogistic.backend.finance.api.FreightAdjustmentAccess.Binding(org,shipment,UUID.randomUUID(),
                    com.elogistic.backend.finance.api.FreightAdjustmentAccess.Action.APPROVE,UUID.randomUUID());
                var freightReceipt=new com.elogistic.backend.finance.api.FreightAdjustmentAccess.Binding(org,shipment,freight.obligation(),
                    com.elogistic.backend.finance.api.FreightAdjustmentAccess.Action.RECEIPT,freight.originalKey());
                beans.registerSingleton("originalFreightIssuers",new com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.FreightIssuers(
                    Map.of(freight,recordIssuer,freightReceipt,receiptIssuer)));
                beans.registerSingleton("unpublishedReviewSource",new com.elogistic.backend.finance.api.CodReviewRecords(){
                    public Receipt record(com.elogistic.backend.finance.api.CodCaseAccess access,
                            com.elogistic.backend.finance.api.CodControlRevisions.Command input){throw new com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable();}
                    public Receipt receipt(com.elogistic.backend.finance.api.CodCaseAccess access,
                            com.elogistic.backend.finance.api.CodControlRevisions.Command input){throw new com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable();}
                });
                // No source has attested a dossier. Refuse instead of manufacturing
                // a CLEAR revision merely to make the host start.
                beans.registerSingleton("unpublishedControlSource",new com.elogistic.backend.finance.api.CodControlRevisions(){
                    public Receipt record(com.elogistic.backend.finance.api.CodCaseAccess access,Command input){throw new com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable();}
                    public Receipt receipt(com.elogistic.backend.finance.api.CodCaseAccess access,Command input){throw new com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable();}
                });
            });var client=new WorkforceHttpsRuntime.Client(origin,tls,false)){
                assertSame(source,host.getBean("dataSource"));
                assertSame(coverage,host.getBean(coverage.getClass()));
                var page=client.call("GET","/finance/reconciliation",null,null,false,Map.of());
                assertEquals(200,page.statusCode(),"FINANCE_RECONCILIATION_DEEP_LINK_REQUIRED");
                assertEquals(Files.readString(web.resolve("index.html")),page.body());
                assertTrue(page.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
                for(Class<?> type:List.of(com.elogistic.backend.finance.api.CodReconciliationPreview.class,
                        com.elogistic.backend.workflow.internal.web.MerchantStatementHttp.class,
                        com.elogistic.backend.finance.api.CodReconciliationClose.class,
                        com.elogistic.backend.workflow.internal.web.ReconciliationControlHttp.class,
                        com.elogistic.backend.workflow.internal.web.ReconciliationReviewEvidenceHttp.class,
                        com.elogistic.backend.workflow.internal.web.FreightDeductionHttp.class,
                        com.elogistic.backend.workflow.internal.web.SettlementPayoutHttp.class))
                    assertEquals(1,host.getBeanNamesForType(type).length,type.getSimpleName());
                for(String route:List.of("reconciliation/controls/record","reconciliation/controls/receipt",
                        "reconciliation/review-evidence/record","reconciliation/review-evidence/receipt","settlements/payout")){
                    var response=client.call("POST","/api/v1/finance-operations/organizations/"+org+"/"+route,Map.of(),null,false,Map.of());
                    assertEquals(401,response.statusCode(),route);
                    assertEquals("no-store",response.headers().firstValue("Cache-Control").orElseThrow());
                }
            }
            for(String table:List.of("cod_obligation","cod_review_evidence","cod_control_revision","cod_reconciliation_period",
                    "cod_settlement","freight_transaction"))
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance."+table,Integer.class),table);
        }finally{
            Files.deleteIfExists(dir.resolve("server.p12"));
        }
    }


    static org.springframework.context.ConfigurableApplicationContext counterHost(
            DataSource source, IsolatedCashierShiftPeople people, Map<String,Object> properties) {
        return financeHost(source,people,properties,Counter.class,c->{});
    }

    static org.springframework.context.ConfigurableApplicationContext settlementHost(
            DataSource source,IsolatedCashierShiftPeople people,Map<String,Object> properties,
            java.util.function.Consumer<org.springframework.context.ConfigurableApplicationContext> originalSources) {
        java.util.Objects.requireNonNull(originalSources);
        for(var flag:List.of("finance.reconciliation.read.enabled","finance.reconciliation.preview.enabled",
                "finance.reconciliation.close.enabled","finance.reconciliation.controls.enabled",
                "finance.reconciliation.review-evidence.enabled","finance.freight.deduction-approval.enabled",
                "finance.settlement.preview.enabled","finance.settlement.history.enabled",
                "finance.settlement.receipt.enabled","finance.settlement.prepare.enabled","finance.settlement.approve.enabled",
                "finance.settlement.payout.enabled"))
            if(!Boolean.TRUE.equals(properties.get(flag)))throw NativeCodRemittance.denied();
        return financeHost(source,people,properties,Settlement.class,originalSources);
    }

    private static org.springframework.context.ConfigurableApplicationContext financeHost(
            DataSource source,IsolatedCashierShiftPeople people,Map<String,Object> properties,Class<?> type,
            java.util.function.Consumer<org.springframework.context.ConfigurableApplicationContext> originalSources) {
        if(!"127.0.0.1".equals(properties.get("server.address")) || !Boolean.TRUE.equals(properties.get("server.ssl.enabled"))
                || !"TEST".equals(properties.get("shipping.pilot.environment"))
                || !Boolean.FALSE.equals(properties.get("spring.flyway.enabled"))
                || !Boolean.TRUE.equals(new JdbcTemplate(source).queryForObject("""
                SELECT current_database() ~ '^argopost_admin_uat_[a-f0-9]{12}$'
                  AND current_user ~ '^runtime_[a-f0-9]{32}$' AND identity.local_staff_environment_matches('TEST')
                """,Boolean.class)))throw NativeCodRemittance.denied();
        remittanceSettings(properties);
        for(var name:List.of("assignment","opening","count","closing"))
            properties.put("shipping.pilot.cashier-"+name+"-enabled",true);
        var env=new StandardServletEnvironment();
        env.getPropertySources().remove("systemEnvironment");
        env.getPropertySources().addFirst(new MapPropertySource("private-counter",properties));
        env.setActiveProfiles("identity","postgres","customer","test");
        return new SpringApplicationBuilder(type).environment(env).logStartupInfo(false)
                .initializers(c->{
                    c.getBeanFactory().registerSingleton("dataSource",source);
                    c.getBeanFactory().registerSingleton("testShiftPeople",people);
                    originalSources.accept(c);
                }).run();
    }

    private static void remittanceSettings(Map<String,Object> p) {
        String prefix="shipping.pilot.";
        p.put(prefix+"environment","TEST");
        for(String flag:List.of("courier-remittance-history","courier-remittance-selection",
                "courier-remittance-submission","cashier-journal","delivery-completed-source"))
            p.put(prefix+flag+"-enabled",true);
        p.put(prefix+"cashier-denomination-policy","SIMULATED_VND_1");
        Map.of("delivery-restrictions","M3-OPS09A-LOCAL-20261204",
                "current-delivery-facts","M4-CURRENT-DELIVERY-FACTS-20261206",
                "courier-pod-evidence","M4-COURIER-POD-LOCAL-20261206").forEach((name,ref)->{
            if(!name.equals("courier-pod-evidence"))p.put(prefix+name+"-enabled",true);
            p.put(prefix+name+"-policy-reference",ref);
            p.put(prefix+name+"-policy-version","1");
        });
        NativeCodCohortProof.configureDispatch(p,
                com.elogistic.backend.workflow.internal.BusinessCodBrowserConfiguration.START,
                com.elogistic.backend.workflow.internal.BusinessCodBrowserConfiguration.END,Instant.now());
    }

    private static void verifyDeskIsolation(org.springframework.context.ApplicationContext host,
            WorkforceHttpsRuntime.Client finance,String bearer,JdbcTemplate jdbc,UUID station,UUID actor) throws Exception {
        for(Class<?> required:List.of(
                com.elogistic.backend.identity.api.finance.CashierAdmission.Journal.class,
                com.elogistic.backend.orders.api.OriginalCodDeliveryReads.Remittance.class,
                com.elogistic.backend.finance.api.RemittanceDeliveryEvidence.class,
                com.elogistic.backend.dispatch.api.RemittanceStations.class,
                com.elogistic.backend.workflow.internal.RemittanceWorkflow.class,
                com.elogistic.backend.finance.api.CourierRemittanceSelections.class,
                com.elogistic.backend.finance.api.CourierRemittanceSubmissions.class,
                com.elogistic.backend.finance.api.CourierRemittanceHistory.class,
                com.elogistic.backend.workflow.internal.web.CashierJournalHttp.class,
                com.elogistic.backend.workflow.internal.web.CourierRemittanceReceiptHttp.class,
                com.elogistic.backend.workflow.internal.web.CourierRemittanceSelectionHttp.class,
                com.elogistic.backend.workflow.internal.web.CourierRemittanceSubmissionHttp.class))
            assertEquals(1,host.getBeanNamesForType(required).length,required.getSimpleName());
        assertTrue(host.getBeansOfType(com.elogistic.backend.identity.api.finance.CashierAdmission.Count.class).isEmpty());
        assertEquals(1,jdbc.queryForObject("""
                SELECT count(*) FROM dispatch.carrier_site s
                JOIN dispatch.carrier_site_version v ON v.site_id=s.id
                WHERE s.id=? AND s.type='STATION' AND v.state='ACTIVE' AND v.environment='TEST'
                  AND v.effective_from<=clock_timestamp() AND v.effective_to IS NULL
                  AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
                """,Integer.class,station));
        assertEquals(0,jdbc.queryForObject("""
                SELECT count(*) FROM dispatch.operational_site_assignment
                WHERE site_id=? AND account_id=? AND state='ACTIVE'
                """,Integer.class,station,actor));
        var path="/api/v1/finance-operations/sites/"+station+"/remittances/journal";
        var desk=finance.call("POST",path,
                JSON.createObjectNode().putNull("desk").putNull("courier").put("filter","ALL").putNull("after").put("limit",25),
                bearer,true,Map.of("X-CSRF-Token",csrf(finance)));
        assertEquals(403,desk.statusCode(),"CHARGES_READER_IS_NOT_CASHIER");
        assertEquals("no-store",desk.headers().firstValue("Cache-Control").orElseThrow());
        var refusal=JSON.readTree(desk.body());
        assertEquals(Set.of("code"),refusal.propertyNames());
        assertEquals("AUTHORITY_REQUIRED",refusal.get("code").asString());
        try(var courier=new WorkforceHttpsRuntime.Client(finance.origin,finance.http.sslContext(),false)){
            for(var token:new String[]{null,bearer}){
                var response=courier.call("POST","/api/v1/courier/sites/"+station+"/remittances/selection",
                        JSON.createObjectNode().putNull("shift").putNull("after"),token,false,Map.of());
                assertEquals(401,response.statusCode(),"COURIER_SESSION_REQUIRED");
                assertEquals("no-store",response.headers().firstValue("Cache-Control").orElseThrow());
                assertFalse(response.body().contains(bearer)||response.body().contains(station.toString()));
            }
        }
        assertEquals(200,finance.call("GET","/api/v1/finance-auth/me",null,bearer,false,Map.of()).statusCode());
        for(String table:List.of("cod_collection","cod_cashier_shift_revision","cod_remittance_request",
                "cod_remittance_item","cod_count_receipt","cod_count_item"))
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance."+table,Integer.class),table);
    }

    static Map<String,Object> settings(AdminOnboardingPostgresFixture fixture, Path dir, String storePassword, int port, String origin, CustomerSmtpTestInbox inbox)throws Exception{
        var properties=new HashMap<String,Object>();
        properties.put("server.address","127.0.0.1");properties.put("server.port",port);properties.put("server.ssl.enabled",true);
        properties.put("server.ssl.key-store",dir.resolve("server.p12").toUri().toString());properties.put("server.ssl.key-store-type","PKCS12");properties.put("server.ssl.key-store-password",storePassword);properties.put("server.forward-headers-strategy","NONE");
        properties.put("spring.autoconfigure.exclude","org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration,org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration,org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration");
        properties.put("spring.flyway.enabled",false);properties.put("spring.sql.init.mode","never");properties.put("spring.main.banner-mode","off");properties.put("logging.level.root","WARN");properties.put("server.error.include-message","never");properties.put("server.error.include-stacktrace","never");
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var system=generator.generateKeyPair();var staff=generator.generateKeyPair();
        properties.put("identity.security.issuer","https://system.example.invalid");properties.put("identity.security.audience","system-browser");properties.put("identity.security.current-kid","system-test");properties.put("identity.security.jwk-set",PricingHttpsRuntime.jwk(system,"system-test"));properties.put("identity.security.origin",origin);properties.put("identity.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));
        properties.put("customer.security.issuer","https://staff.example.invalid");properties.put("customer.security.audience","customer-browser");properties.put("customer.security.current-kid","staff-test");properties.put("customer.security.jwk-set",PricingHttpsRuntime.jwk(staff,"staff-test"));properties.put("customer.security.origin",origin);properties.put("customer.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));properties.putAll(fixture.runtimeSettings());
        properties.put("identity.admin-dashboard.enabled",true);properties.put("identity.admin-dashboard.environment","TEST");properties.put("customer.rollout","SANDBOX");properties.put("identity.workforce-management.enabled",true);properties.put("shipping.pilot.environment","TEST");
        for(String purpose:List.of("staff","operations","courier-native","finance-charges")){properties.put("identity."+purpose+".enabled",true);properties.put("identity."+purpose+".environment","TEST");}
        properties.put("customer.smtp.mode","TEST_LOOPBACK");properties.put("customer.smtp.host","127.0.0.1");properties.put("customer.smtp.port",inbox.port());properties.put("customer.smtp.sender","finance-http-sender@example.invalid");properties.put("customer.smtp.approved-sender-domains","example.invalid");
        return properties;
    }
    static void run(DataSource source,AdminOnboardingPostgresFixture fixture,String rootPassword,boolean remittance)throws Exception{
        run(source,fixture,rootPassword,remittance,false);
    }
    static void checkEmptyCounter(DataSource source,AdminOnboardingPostgresFixture fixture)throws Exception {
        run(source,fixture,null,true,true);
    }
    private static void run(DataSource source,AdminOnboardingPostgresFixture fixture,String rootPassword,
                            boolean remittance,boolean readiness)throws Exception{
        Path parent=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toRealPath();
        Path dir=Files.createDirectory(parent.resolve("finance-https-"+UUID.randomUUID()));
        String storePassword=PostgresTestcontainersSupport.password();var cert=AdminBrowserRuntime.certificate(dir,storePassword);
        var trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);trust.setCertificateEntry("owned-finance",cert);
        var manager=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());manager.init(trust);
        var tls=SSLContext.getInstance("TLS");tls.init(null,manager.getTrustManagers(),new SecureRandom());
        int port;try(var listener=new java.net.ServerSocket()){listener.bind(new InetSocketAddress("127.0.0.1",0));port=listener.getLocalPort();}
        String origin="https://127.0.0.1:"+port;
        try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null,120000)){
            var properties=settings(fixture,dir,storePassword,port,origin,inbox);
            var env=new StandardServletEnvironment();env.getPropertySources().remove("systemEnvironment");env.getPropertySources().addFirst(new MapPropertySource("owned-finance-https",properties));env.setActiveProfiles("identity","postgres","customer");
            if(readiness) {
                UUID sentinel=UUID.randomUUID();
                boolean browserReady="PREFLIGHT_ONLY".equals(System.getenv("E_COUNTER_CHECK"));
                if(browserReady)NativeCounterWeb.serve(properties,NativeCounterWeb.bind(dir,sentinel,"TEST isolated Final",
                        Boolean.getBoolean("test.e.business-clock")?UUID.randomUUID():null));
                try(var host=counterHost(source,new IsolatedCashierShiftPeople(source),properties);
                    var browser=new WorkforceHttpsRuntime.Client(origin,tls,true)){
                    var routes=host.getBean("requestMappingHandlerMapping",
                        org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping.class)
                        .getHandlerMethods();
                    var controllers=routes.values().stream().map(m->m.getBeanType().getSimpleName())
                            .collect(java.util.stream.Collectors.toSet());
                    assertTrue(controllers.contains("OperationalStationHttp"),
                            "COUNTER_OPERATIONS_SITE_DIRECTORY_REQUIRED");
                    for(String name:List.of("CashierAssignment","CashierOpening","CashierCount","CashierClosing",
                            "CashierJournal","CourierRemittanceReceipt","CourierRemittanceSelection","CourierRemittanceSubmission"))
                        assertTrue(controllers.contains(name+"Http"),name);
                    var response=browser.call("POST","/api/v1/ops/sites/"+UUID.randomUUID()+"/cashier-shifts/candidates",
                            Map.of(),null,true,Map.of());
                    assertTrue(Set.of(401,403).contains(response.statusCode()),"Missing authorization must deny "+response.statusCode());
                    var sites=browser.call("GET","/api/v1/ops/sites",null,null,false,Map.of());
                    assertEquals(401,sites.statusCode(),"COUNTER_SITE_DIRECTORY_REQUIRES_CURRENT_OPERATIONS_SESSION");
                    if(browserReady){
                        var limit=Instant.now().plusSeconds(55);
                        NativeCounterWeb.browser(Map.of("origin",origin,"site",sentinel.toString(),
                                "limit",limit.toString(),"certificate",dir.resolve("server-cert.pem").toString()),()->{
                            if(!host.isActive()||!Instant.now().isBefore(limit))throw NativeCodRemittance.denied();
                        });
                        System.out.println("TEST_COUNTER_UNAUTHENTICATED_BROWSER_FORMS_ONLY");
                    }
                }
                return;
            }
            if(remittance){
                remittanceSettings(properties);
                env.addActiveProfile("test");
            }
            try(var host=new SpringApplicationBuilder(remittance?RemittanceHost.class:Host.class).environment(env).logStartupInfo(false).initializers(c->c.getBeanFactory().registerSingleton("dataSource",source)).run();var browser=new WorkforceHttpsRuntime.Client(origin,tls,true);var finance=new WorkforceHttpsRuntime.Client(origin,tls,true)){
                var jdbc=new JdbcTemplate(source);assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation",Integer.class));
                String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,fixture.rootAccount());
                var root=browser.call("POST","/api/v1/auth/login",Map.of("username",username,"password",rootPassword),null,true,Map.of("X-CSRF-Token",browser.csrf()));assertEquals(200,root.statusCode(),"FINANCE_SYSTEM_LOGIN_REQUIRED");
                String access=JSON.readTree(root.body()).get("accessToken").asString();String email="finance-https@example.invalid";
                var invitation=Map.of("displayName","Synthetic HTTPS Finance","email",email,"purpose","FINANCE","reason","Owned native Finance HTTPS test");
                var invite=browser.call("POST","/api/v1/admin/workforce/invitations",invitation,access,true,Map.of("Idempotency-Key",UUID.randomUUID().toString()));assertEquals(201,invite.statusCode(),"FINANCE_SYSTEM_INVITATION_REQUIRED");
                UUID target=UUID.fromString(JSON.readTree(invite.body()).get("targetId").asString());String base="/api/v1/admin/workforce/"+target;
                host.getBean(ProductionFinanceChargesComposition.Services.class).delivery().runOne();
                for(int attempt=0;attempt<100&&inbox.received().isEmpty();attempt++)Thread.sleep(50);
                assertEquals(1,inbox.received().size(),"FINANCE_REAL_SMTP_REQUIRED");
                var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(inbox.received().getFirst()));
                var proof=java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(origin)+"/finance/charges/activate#proofId=([a-f0-9-]{36})&token=([A-Za-z0-9_-]{43})").matcher(CustomerSmtpTestInbox.plainText(mail));assertTrue(proof.find(),"FINANCE_LINK_BINDING_REQUIRED");
                String password=PostgresTestcontainersSupport.password();
                var activation=Map.of("proofId",proof.group(1),"token",proof.group(2),"password",password);var activateHeaders=Map.of("X-CSRF-Token",csrf(finance),"Idempotency-Key",UUID.randomUUID().toString());
                assertEquals(204,finance.call("POST","/api/v1/finance-auth/invitations/accept",activation,null,true,activateHeaders).statusCode(),"FINANCE_ACTIVATION_REQUIRED");
                assertEquals(401,finance.call("GET","/api/v1/finance-auth/me",null,access,false,Map.of()).statusCode());
                if(remittance)com.elogistic.backend.identity.internal.web.SettlementBrowserProofChecks
                    .verify(source,fixture.protection(),target,email,password);
                String ungranted=login(finance,email,password);assertEquals(403,finance.call("GET","/api/v1/finance-auth/me",null,ungranted,false,Map.of()).statusCode());
                var metadata=browser.call("GET",base+"/finance-capabilities",null,access,false,Map.of());assertEquals(200,metadata.statusCode());assertEquals("\"v2\"",metadata.headers().firstValue("ETag").orElseThrow());
                UUID organization=organization(fixture,password);var grant=new HashMap<String,Object>();grant.put("scopeKind","ORGANIZATION");grant.put("scopeId",organization);grant.put("organizationId",null);grant.put("permission","FINANCE_CHARGES_READ");grant.put("effectiveFrom",Instant.now().minusSeconds(1).toString());grant.put("effectiveTo",Instant.now().plusSeconds(3600).toString());grant.put("reason","Owned component Organization scope");
                String key=UUID.randomUUID().toString();var headers=Map.of("Idempotency-Key",key,"If-Match","\"v2\"");
                var granted=browser.call("POST",base+"/finance-capabilities",grant,access,true,headers);assertEquals(201,granted.statusCode(),"FINANCE_SYSTEM_GRANT_REQUIRED");
                var receipt=JSON.readTree(granted.body());String capability=receipt.get("capabilityId").asString();assertEquals(3,receipt.get("committedVersion").asLong());assertEquals(1,receipt.get("capabilityVersion").asLong());
                assertTrue(JSON.readTree(browser.call("POST",base+"/finance-capabilities",grant,access,true,headers).body()).get("replayed").asBoolean());
                assertEquals(401,finance.call("GET","/api/v1/finance-auth/me",null,ungranted,false,Map.of()).statusCode());
                String bearer=login(finance,email,password);var me=finance.call("GET","/api/v1/finance-auth/me",null,bearer,false,Map.of());assertEquals(200,me.statusCode());
                var current=JSON.readTree(me.body());assertEquals(Set.of("accountId","realmId","principalType","purpose","environment","permissions","permissionVersion"),current.propertyNames());assertEquals("FINANCE",current.get("purpose").asString());assertEquals(1,current.get("permissions").size());assertEquals(Set.of("kind","id","organizationId"),current.get("permissions").get(0).get("scope").propertyNames());assertTrue(current.get("permissions").get(0).get("scope").get("organizationId").isNull());
                if(remittance)verifyDeskIsolation(host,finance,bearer,jdbc,
                        WorkforceSiteScopePostgresCases.receivingStation(fixture.operationsTestOperator()),target);
                var charges=finance.call("GET","/api/v1/finance-operations/charges",null,bearer,false,Map.of());assertEquals(200,charges.statusCode(),"FINANCE_REAL_OWNER_QUERY_REQUIRED");assertEquals(0,JSON.readTree(charges.body()).get("items").size());
                assertEquals(401,finance.call("GET","/api/v1/finance-operations/charges",null,access,false,Map.of()).statusCode());
                var refreshed=finance.call("POST","/api/v1/finance-auth/refresh",null,null,true,Map.of("X-CSRF-Token",csrf(finance)));assertEquals(200,refreshed.statusCode());bearer=JSON.readTree(refreshed.body()).get("accessToken").asString();
                assertEquals(400,finance.call("POST","/api/v1/finance-auth/refresh",Map.of("refreshToken","forbidden-body"),null,true,Map.of("X-CSRF-Token",csrf(finance))).statusCode());
                String revokeKey=UUID.randomUUID().toString();var revoked=browser.call("POST",base+"/finance-capabilities/"+capability+"/revoke",Map.of("expectedVersion",1,"reason","Owned HTTPS revoke"),access,true,Map.of("Idempotency-Key",revokeKey,"If-Match","\"v3\""));assertEquals(200,revoked.statusCode());assertEquals(4,JSON.readTree(revoked.body()).get("committedVersion").asLong());
                assertEquals(401,finance.call("GET","/api/v1/finance-operations/charges",null,bearer,false,Map.of()).statusCode());
                var recovered=browser.call("GET",base+"/finance-capability-commands/"+revokeKey,null,access,false,Map.of());assertEquals(200,recovered.statusCode());assertTrue(JSON.readTree(recovered.body()).get("replayed").asBoolean());
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation",Integer.class));
                assertEquals("REVOKED",jdbc.queryForObject("SELECT state FROM identity.finance_charge_capability WHERE id=?",String.class,UUID.fromString(capability)));
                assertEquals(4,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,target));
            }
        }
    }
}
