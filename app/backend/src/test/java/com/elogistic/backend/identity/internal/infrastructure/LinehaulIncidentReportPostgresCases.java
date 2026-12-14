package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import java.time.Clock;
import java.sql.SQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import com.elogistic.backend.workflow.internal.LinehaulIncidentWorkflow;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.sql.DataSource;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;

/** Same genuine Booking/Intake/Seal/two-party Handover/Transport/Receiving records.
 * Native token verifier and physical observations are component fixtures; no device claim. */
final class LinehaulIncidentReportPostgresCases {
    private final AdminOnboardingPostgresFixture fixture;
    private final DataSource source;
    private final String password;
    private final UUID trip,driver,staff,origin,destination;
    private final LinehaulIncidentReports reports;
    private LinehaulIncidentWorkflow flow;
    private UUID key,assignment;
    private long assignmentVersion;
    private LinehaulIncidentReports.Command original;
    private LinehaulIncidentReports.Result first;
    LinehaulIncidentReportPostgresCases(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID trip,UUID driver,UUID staff,UUID origin,UUID destination){
        this.fixture=fixture;this.source=source;this.password=password;this.trip=trip;this.driver=driver;this.staff=staff;this.origin=origin;this.destination=destination;
        var env=new org.springframework.mock.env.MockEnvironment();env.setActiveProfiles("identity","customer","postgres");
        for(String flag:List.of("identity.operations.enabled","shipping.pilot.station-inventory-enabled","merchant.network-coverage-write.enabled",
            "shipping.pilot.station-sorting-enabled","shipping.pilot.station-manifest-enabled","shipping.pilot.linehaul-planning-enabled",
            "identity.courier-native.enabled","shipping.pilot.linehaul-incident-reports-enabled"))env.setProperty(flag,"true");
        for(String key:List.of("shipping.pilot.environment","identity.admin-dashboard.environment","identity.courier-native.environment"))env.setProperty(key,"TEST");
        env.setProperty("customer.rollout","SANDBOX");env.setProperty("shipping.pilot.linehaul-handover-enabled","false");env.setProperty("shipping.pilot.linehaul-transport-enabled","false");
        try(var beans=new org.springframework.context.annotation.AnnotationConfigApplicationContext()){
            beans.setEnvironment(env);beans.getBeanFactory().registerSingleton("dataSource",source);
            beans.register(com.elogistic.backend.dispatch.internal.LinehaulIncidentReportsConfiguration.class);beans.refresh();
            reports=beans.getBean(LinehaulIncidentReports.class);
        }
    }
    void grant(UUID request,Instant until,JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,JdbcWorkforceSiteAssignments assignments)throws Exception{
        LinehaulPlanningCommandPostgresCases.grant(source,request,driver,origin,"LINEHAUL_INCIDENT_REPORT",until,administration,workforce,assignments);
        for(UUID site:List.of(origin,destination))LinehaulPlanningCommandPostgresCases.grant(source,request,staff,site,"TRANSFER_INCIDENT_READ",until,administration,workforce,assignments);
        var sessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        String username=scalar("SELECT coalesce(p.exact_email,a.username) FROM identity.user_account a LEFT JOIN identity.local_staff_principal p ON p.account_id=a.id WHERE a.id='"+driver+"'::uuid");
        try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
            var ca=admission(login.access());
            denied(AUTHORITY_REQUIRED,()->ca.execute("scoped-incident-lease",UUID.randomUUID(),c->reports.courierHistory(access(ca,c),trip,null,25,LinehaulIncidentReports.View::snapshot)));
        }
        // Current Native admission succeeds, but the owning SQL must reject a
        // declaration whose finite action expires AFTER INSERT and before COMMIT.
        // No fixture updates grants or physical facts underneath the command.
        Instant expires=Instant.now().plusSeconds(8);
        var lease=LinehaulPlanningCommandPostgresCases.grant(source,request,driver,destination,"LINEHAUL_INCIDENT_REPORT",expires,administration,workforce,assignments);
        var before=business();UUID expiryKey=UUID.randomUUID();
        var staged=new AtomicBoolean();var elapsed=new AtomicBoolean();
        try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
            var ca=admission(login.access());
            UUID assigned=UUID.fromString(scalar("SELECT assignment_id FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"));
            long version=Long.parseLong(scalar("SELECT version FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid")),av=Long.parseLong(scalar("SELECT version FROM dispatch.linehaul_trip_assignment WHERE id='"+assigned+"'::uuid"));
            var input=new LinehaulIncidentReports.Command(trip,version,assigned,av,LinehaulIncidentReports.Type.DELAY,"Synthetic finite expiry rollback declaration");
            var error=assertThrows(RuntimeException.class,()->ca.execute("scoped-incident-lease",UUID.randomUUID(),c->{
                String raw=new JdbcTemplate(source).queryForObject("SELECT CAST(dispatch.linehaul_incident_courier_report(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),"TEST",expiryKey,c.requestId(),JsonMapper.builder().build().writeValueAsString(input));
                assertNotNull(raw);assertTrue(raw.contains("LINEHAUL_INCIDENT_REPORT_1"));staged.set(true);
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
                while(!Instant.now().isAfter(expires)){assertTrue(System.nanoTime()<deadline,"INCIDENT_FINITE_EXPIRY_DEADLINE");try{Thread.sleep(25);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}}
                elapsed.set(true);return null;
            }));
            assertTrue(staged.get());assertTrue(elapsed.get());boolean scopeFailure=false;
            for(Throwable cause=error;cause!=null;cause=cause.getCause())if(cause instanceof SQLException sql&&"42501".equals(sql.getSQLState())&&Objects.toString(sql.getMessage(),"").startsWith("ERROR: AUTHORITY_REQUIRED"))scopeFailure=true;
            assertTrue(scopeFailure,"OWNING_DEFERRED_SCOPE_EXPIRY_REQUIRED");
        }
        assertEquals(0,count("linehaul_incident_report",""));assertEquals(0,count("station_command_receipt","WHERE operation_key='"+expiryKey+"'::uuid"));assertEquals(0,count("station_command_audit","WHERE operation_key='"+expiryKey+"'::uuid"));assertEquals(before,business());
        administration.execute(request,driver,c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(driver,lease.version(),"REVOKE_SITE",null,lease.id(),null,null,null,"Owned expired report lease cleanup"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),lease.version());});
        LinehaulPlanningCommandPostgresCases.grant(source,request,driver,destination,"LINEHAUL_INCIDENT_REPORT",until,administration,workforce,assignments);
        // The surrounding receiving fixture creates fresh Native logins only
        // after these genuine IAM mutations have committed.
    }
    private JdbcCourierAdmission admission(IdentitySessionCommands.AccessGrant grant){return admission(grant,"scoped-incident-lease");}
    private JdbcCourierAdmission admission(IdentitySessionCommands.AccessGrant grant,String expectedToken){
        return new JdbcCourierAdmission(source,token->{assertEquals(expectedToken,token);return new CustomerAccessVerifier.Claim(grant.sessionId(),grant.accountId(),grant.authVersion(),grant.issuedAt(),grant.expiresAt());},(id,session)->assertEquals(grant.sessionId(),session),Clock.systemUTC());
    }
    private String scalar(String sql)throws Exception{return scalar(fixture,sql);}
    private static String scalar(AdminOnboardingPostgresFixture fixture,String sql)throws Exception{
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+fixture.database().owner());try(var r=s.executeQuery(sql)){assertTrue(r.next());return r.getString(1);}
        }
    }
    private Map<String,String> business()throws Exception{
        var values=new TreeMap<String,String>();
        for(String table:List.of("pricing.pilot_quote","orders.pilot_shipment","orders.pilot_parcel","orders.pilot_tracking_event","orders.pilot_parcel_event","finance.pilot_shipping_obligation","dispatch.pilot_custody","dispatch.custody_movement","dispatch.station_manifest","dispatch.station_manifest_revision","dispatch.station_manifest_item","dispatch.station_manifest_seal","dispatch.linehaul_trip","dispatch.linehaul_trip_revision","dispatch.linehaul_trip_assignment","dispatch.linehaul_manifest_allocation","dispatch.linehaul_transport_event","dispatch.linehaul_receiving_receipt"))
            values.put(table,scalar("SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+table+" t"));
        return values;
    }
    private long count(String table,String where)throws Exception{return Long.parseLong(scalar("SELECT count(*) FROM dispatch."+table+" "+where));}
    private LinehaulIncidentReports.Command command(long version,LinehaulIncidentReports.Type type,String reason){return new LinehaulIncidentReports.Command(trip,version,assignment,assignmentVersion,type,reason);}
    private interface CourierScope extends LinehaulIncidentReports.CourierAccess,LinehaulTransport.Access {}
    private CourierScope access(JdbcCourierAdmission issuer,CourierAdmission.Context c){return new CourierScope(){
        public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object physical){issuer.requireCurrent(c,physical);}
    };}
    private LinehaulIncidentReports.ContextPage contexts(JdbcCourierAdmission ca,UUID after,int limit){
        return ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.courierContexts(c,after,limit));
    }
    private void context(JdbcCourierAdmission ca,String state,long version)throws Exception{
        var before=business();var page=contexts(ca,null,25);
        assertEquals("LINEHAUL_INCIDENT_CONTEXT_PAGE_1",page.schemaVersion());assertEquals("AVAILABLE",page.availability());
        var current=page.items().stream().filter(t->t.tripId().equals(trip)).findFirst().orElseThrow();
        assertEquals("LINEHAUL_INCIDENT_CONTEXT_1",current.schemaVersion());assertEquals(state,current.lifecycleState());assertEquals(version,current.tripVersion());
        assertEquals(driver,current.driverId());assertEquals(assignment,current.assignmentId());assertEquals(assignmentVersion,current.assignmentVersion());
        assertEquals(origin,current.originSiteId());assertEquals(destination,current.destinationSiteId());
        assertEquals(scalar("SELECT code FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"),current.tripCode());
        assertEquals(scalar("SELECT manifest_id FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"),current.manifestId().toString());
        assertEquals(Long.parseLong(scalar("SELECT manifest_version FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid")),current.manifestVersion());
        assertEquals(scalar("SELECT seal_id FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"),current.sealId().toString());
        var json=JsonMapper.builder().build().readTree(JsonMapper.builder().build().writeValueAsString(current));assertEquals(13,json.size());
        for(String hidden:List.of("items","barcode","report","receipt","driverDisplayName","customer","reason","handover","canHandover"))assertFalse(json.has(hidden));
        var bounded=contexts(ca,null,1);assertEquals(1,bounded.items().size());
        var after=contexts(ca,bounded.items().getFirst().tripId(),1);assertTrue(after.items().stream().noneMatch(t->t.tripId().equals(bounded.items().getFirst().tripId())));
        var escaped=new AtomicReference<LinehaulIncidentReports.View<LinehaulIncidentReports.ContextPage>>();
        ca.execute("scoped-transport-courier",UUID.randomUUID(),c->reports.courierContexts(access(ca,c),null,1,v->{escaped.set(v);return v.snapshot();}));
        denied(AUTHORITY_REQUIRED,()->escaped.get().snapshot());assertEquals(before,business());
    }
    private LinehaulIncidentReports.Result write(JdbcCourierAdmission ca,UUID key,LinehaulIncidentReports.Command command){return ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.report(c,key,command));}
    private LinehaulIncidentReports.History history(JdbcCourierAdmission ca,Long after,int limit){return ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.courierHistory(c,trip,after,limit));}
    private LinehaulIncidentReports.Result recover(JdbcCourierAdmission ca,UUID key){return ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.recover(c,key));}
    private void denied(LinehaulPlanning.Code code,Runnable action){
        var failure=assertThrows(LinehaulPlanning.Failure.class,action::run);String diagnostic="";
        if(failure.code()!=code)for(Throwable cause=failure;cause!=null;cause=cause.getCause())if(cause instanceof SQLException sql){
            var pattern=java.util.regex.Pattern.compile("constraint " + (char)34 + "([a-z_]{1,100})" + (char)34);var match=pattern.matcher(Objects.toString(sql.getMessage(),"").lines().findFirst().orElse(""));
            diagnostic="SQLSTATE="+sql.getSQLState()+"; constraint="+(match.find()?match.group(1):"UNAVAILABLE");break;
        }
        assertEquals(code,failure.code(),diagnostic);
    }
    @FunctionalInterface private interface CheckedWork { void run()throws Exception; }
    @FunctionalInterface private interface MinimumRoles { void run(CheckedWork work)throws Exception; }
    private MinimumRoles minimumRoles;
    private record PhysicalScope(UUID id,UUID site,String permission,long version,Instant until){}
    /** Genuine IAM mutations only on this disposable fixture. Re-admit after each
     * security-version change; restore exact original expiries, never renew them.
     * The component Native verifier remains explicitly a fixture, not Android. */
    void minimumRoles(UUID request,JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,
        JdbcWorkforceSiteAssignments assignments,IdentitySessions sessions,
        AtomicReference<IdentitySessionCommands.AccessGrant> current,JdbcCourierAdmission ca,
        Map<UUID,WorkforceSiteAssignments.Grant> transportGrants){
        minimumRoles=work->{
            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            var physical=new ArrayList<PhysicalScope>();
            try(var connection=fixture.database().migrationConnection();var statement=connection.createStatement()){
                statement.execute("SET ROLE "+fixture.database().owner());
                try(var query=connection.prepareStatement("SELECT id,site_id,permission,version,effective_to FROM dispatch.operational_site_assignment WHERE account_id=? AND permission IN('LINEHAUL_TRANSPORT','LINEHAUL_HANDOVER') AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp() ORDER BY site_id,permission")){
                    query.setObject(1,driver);try(var rows=query.executeQuery()){while(rows.next())physical.add(new PhysicalScope(rows.getObject(1,UUID.class),rows.getObject(2,UUID.class),rows.getString(3),rows.getLong(4),rows.getTimestamp(5).toInstant()));}
                }
            }
            assertTrue(physical.stream().anyMatch(g->g.site().equals(origin)&&g.permission().equals("LINEHAUL_TRANSPORT")));
            assertTrue(physical.stream().anyMatch(g->g.site().equals(destination)&&g.permission().equals("LINEHAUL_TRANSPORT")));
            var before=business();var revoked=new ArrayList<PhysicalScope>();Throwable originalFailure=null;
            try{
                for(var scope:physical){revoke(request,driver,scope.id(),scope.version(),administration,workforce,assignments);revoked.add(scope);}
                assertEquals(0,count("operational_site_assignment","WHERE account_id='"+driver+"'::uuid AND permission IN('LINEHAUL_TRANSPORT','LINEHAUL_HANDOVER') AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp()"));
                assertEquals(6,count("operational_site_assignment","WHERE account_id='"+driver+"'::uuid AND site_id IN('"+origin+"'::uuid,'"+destination+"'::uuid) AND permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_INCIDENT_REPORT') AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp()"));
                assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->ca.execute("scoped-transport-courier",UUID.randomUUID(),c->null)).code());
                long previousSecurity=current.get().authVersion();
                try(var admitted=sessions.loginIdentity(new IdentitySessionCommands.Login(username(driver),password,UUID.randomUUID()))){
                    assertTrue(admitted.access().authVersion()>previousSecurity);current.set(admitted.access());
                    denied(AUTHORITY_REQUIRED,()->ca.execute("scoped-transport-courier",UUID.randomUUID(),c->new JdbcLinehaulTransport(source,true,"TEST").detail(access(ca,c),trip,LinehaulTransport.View::workspace)));
                    String phase=scalar("SELECT state FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid");
                    long reportsBefore=count("linehaul_incident_report","");work.run();
                    assertEquals(before,business(),"Minimal report authority cannot move physical/commercial facts");
                    var result=Map.of("phase",phase,"physicalActions",0,"reportPrerequisites",6,"freshAdmission",true,"reportDelta",count("linehaul_incident_report","")-reportsBefore,"physicalFactsUnchanged",true,"physicalGrantExpiryRenewed",false,"installedNative",false);
                    java.nio.file.Files.writeString(java.nio.file.Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")).resolve("incident-minimum-lifecycle-safe.jsonl"),JsonMapper.builder().build().writeValueAsString(result)+"\n",java.nio.file.StandardOpenOption.CREATE,java.nio.file.StandardOpenOption.APPEND);
                }
            }catch(Exception|Error failure){originalFailure=failure;throw failure;}
            finally{
                var failures=new ArrayList<Throwable>();
                for(var scope:revoked)try{
                    assertTrue(Instant.now().isBefore(scope.until()),"Never renew an expired original physical scope");
                    var restored=LinehaulPlanningCommandPostgresCases.grant(source,request,driver,scope.site(),scope.permission(),scope.until(),administration,workforce,assignments);
                    if(scope.permission().equals("LINEHAUL_TRANSPORT"))transportGrants.put(scope.site(),restored);
                }catch(RuntimeException|AssertionError failure){failures.add(failure);}
                if(originalFailure!=null)for(var failure:failures)originalFailure.addSuppressed(failure);
                else if(!failures.isEmpty())throw new IllegalStateException("INCIDENT_FIXTURE_ORIGINAL_SCOPE_RESTORE_FAILED",failures.getFirst());
            }
            try(var admitted=sessions.loginIdentity(new IdentitySessionCommands.Login(username(driver),password,UUID.randomUUID()))){current.set(admitted.access());}
        };
    }
    private void minimum(CheckedWork work)throws Exception{assertNotNull(minimumRoles);minimumRoles.run(work);}
    void beforeDepart(JdbcCourierAdmission ca,JdbcOperationalStaffAdmission oa,long version)throws Exception{
        flow=new LinehaulIncidentWorkflow(oa,ca,reports);
        assignment=UUID.fromString(scalar("SELECT assignment_id FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"));
        assignmentVersion=Long.parseLong(scalar("SELECT version FROM dispatch.linehaul_trip_assignment WHERE id='"+assignment+"'::uuid"));
        minimum(()->{
            context(ca,"HANDOVER_CONFIRMED",version);
            var before=business();assertEquals(0,history(ca,null,25).total());
            denied(RESOURCE_NOT_FOUND,()->ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.courierHistory(c,UUID.randomUUID(),null,25)));
            denied(AUTHORITY_REQUIRED,()->oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.opsHistory(c,UUID.randomUUID(),null,null,25)));
            key=UUID.randomUUID();original=command(version,LinehaulIncidentReports.Type.DELAY,"Synthetic component declaration: vehicle inspection delay");
            denied(PRECONDITION_STALE,()->write(ca,UUID.randomUUID(),command(version-1,original.type(),original.reason())));
            denied(VALIDATION_FAILED,()->write(ca,UUID.randomUUID(),command(version,original.type()," padded reason ")));
            // A late owning audit failure rolls back declaration, receipt and audit atomically.
            fixture.database().ownerExecute("ALTER TABLE dispatch.station_command_audit ADD CONSTRAINT incident_component_audit_fault CHECK(operation<>'LINEHAUL_INCIDENT_REPORT')");
            try{denied(TRANSFER_UNAVAILABLE,()->write(ca,key,original));}finally{fixture.database().ownerExecute("ALTER TABLE dispatch.station_command_audit DROP CONSTRAINT incident_component_audit_fault");}
            assertEquals(0,count("linehaul_incident_report",""));assertEquals(0,count("station_command_receipt","WHERE operation_key='"+key+"'::uuid"));assertEquals(before,business());
            first=write(ca,key,original);assertFalse(first.receipt().replayed());assertEquals("LINEHAUL_INCIDENT_REPORT",first.receipt().operation());assertEquals(1,first.receipt().committedVersion());
            assertNotEquals(key,first.receipt().operationId());assertNotEquals(key,first.report().reportId());assertNotEquals(first.report().reportId(),first.receipt().operationId());
            assertEquals(driver,first.report().reporterAccountId());assertEquals("HANDOVER_CONFIRMED",first.report().evidence().lifecycleState());assertNotNull(first.report().evidence().handoverId());assertNull(first.report().evidence().departureEventId());assertNull(first.report().evidence().arrivalEventId());assertEquals(LinehaulIncidentReports.DeclarationKind.DRIVER_REPORTED,first.report().declarationKind());assertEquals(LinehaulIncidentReports.HandlingPolicyStatus.NOT_CONFIGURED,first.report().handlingPolicyStatus());
            assertEquals(first.report(),write(ca,key,original).report());assertTrue(write(ca,key,original).receipt().replayed());assertEquals(first.report(),recover(ca,key).report());
            assertEquals(before,business());
            denied(IDEMPOTENCY_CONFLICT,()->write(ca,key,command(version,LinehaulIncidentReports.Type.INCIDENT,"Different original intent")));
            denied(RESOURCE_NOT_FOUND,()->recover(ca,UUID.randomUUID()));
            assertEquals(1,history(ca,null,25).total());
            for(UUID site:List.of(origin,destination)){
                var page=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.opsHistory(c,site,trip,null,25));assertEquals(1,page.total());assertEquals(first.report(),page.items().getFirst());
                assertEquals(first.report(),oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.opsDetail(c,site,first.report().reportId())));
            }
            assertEquals(1,count("linehaul_incident_report",""));assertEquals(1,count("station_command_receipt","WHERE operation='LINEHAUL_INCIDENT_REPORT'"));assertEquals(1,count("station_command_audit","WHERE operation='LINEHAUL_INCIDENT_REPORT'"));assertEquals(before,business());
            AtomicReference<LinehaulIncidentReports.View<LinehaulIncidentReports.History>> escaped=new AtomicReference<>();
            ca.execute("scoped-transport-courier",UUID.randomUUID(),c->reports.courierHistory(access(ca,c),trip,null,25,v->{escaped.set(v);return v.snapshot();}));
            denied(AUTHORITY_REQUIRED,()->escaped.get().snapshot());
            UUID callbackFailure=UUID.randomUUID();
            assertThrows(IllegalStateException.class,()->ca.execute("scoped-transport-courier",UUID.randomUUID(),c->reports.report(access(ca,c),callbackFailure,original,v->{throw new IllegalStateException("COMPONENT_CALLBACK_ROLLBACK");})));
            assertEquals(1,count("linehaul_incident_report",""));assertEquals(0,count("station_command_receipt","WHERE operation_key='"+callbackFailure+"'::uuid"));assertEquals(before,business());
        });
        denied(IDEMPOTENCY_CONFLICT,()->ca.execute("scoped-transport-courier",UUID.randomUUID(),c->new com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulTransport(source,true,"TEST").command(access(ca,c),key,LinehaulTransport.Operation.DEPART,new LinehaulTransport.Command(trip,version),v->new LinehaulTransport.Result(v.workspace(),v.receipt()))));
    }
    void afterDepart(JdbcCourierAdmission ca,JdbcOperationalStaffAdmission oa,long version,UUID departure)throws Exception{
        minimum(()->{
            context(ca,"IN_TRANSIT",version);
            var before=business();assertEquals(first.report(),recover(ca,key).report());assertEquals(first.report(),write(ca,key,original).report());
            denied(PRECONDITION_STALE,()->write(ca,UUID.randomUUID(),original));
            UUID transportKey=UUID.fromString(scalar("SELECT operation_key FROM dispatch.station_command_receipt WHERE actor_id='"+driver+"'::uuid AND target_id='"+trip+"'::uuid AND operation='TRANSPORT_DEPART'"));
            denied(IDEMPOTENCY_CONFLICT,()->write(ca,transportKey,command(version,LinehaulIncidentReports.Type.INCIDENT,"Cross-command key rejected")));
            UUID concurrentKey=UUID.randomUUID();var input=command(version,LinehaulIncidentReports.Type.INCIDENT,"Synthetic concurrent declaration");
            try(var pool=Executors.newFixedThreadPool(2)){
                var ready=new CountDownLatch(2);var start=new CountDownLatch(1);
                Callable<LinehaulIncidentReports.Result> task=()->{ready.countDown();assertTrue(start.await(5,TimeUnit.SECONDS));return write(ca,concurrentKey,input);};
                var a=pool.submit(task);var b=pool.submit(task);assertTrue(ready.await(5,TimeUnit.SECONDS));start.countDown();var x=a.get(20,TimeUnit.SECONDS);var y=b.get(20,TimeUnit.SECONDS);
                assertEquals(x.report(),y.report());assertNotEquals(x.receipt().replayed(),y.receipt().replayed());assertEquals(departure,x.report().evidence().departureEventId());assertEquals("IN_TRANSIT",x.report().evidence().lifecycleState());assertNull(x.report().evidence().arrivalEventId());
            }
            assertEquals(2,count("linehaul_incident_report",""));assertEquals(2,count("station_command_receipt","WHERE operation='LINEHAUL_INCIDENT_REPORT'"));assertEquals(2,count("station_command_audit","WHERE operation='LINEHAUL_INCIDENT_REPORT'"));
            var page=history(ca,null,1);assertEquals(2,page.total());assertEquals(1L,page.nextAfterSequence());assertEquals(List.of(first.report()),page.items());assertEquals(2,history(ca,page.nextAfterSequence(),1).items().getFirst().reportSequence());assertEquals(before,business());
        });
    }
    void afterArrive(JdbcCourierAdmission ca,JdbcOperationalStaffAdmission oa,long version,UUID arrival)throws Exception{
        minimum(()->{
            context(ca,"ARRIVED",version);
            var before=business();var result=write(ca,UUID.randomUUID(),command(version,LinehaulIncidentReports.Type.ROUTE_CHANGE_REQUEST,"Synthetic route change request; no reroute approved"));
            assertEquals(arrival,result.report().evidence().arrivalEventId());assertEquals("ARRIVED",result.report().evidence().lifecycleState());assertEquals(before,business());
            var page=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.opsHistory(c,origin,null,null,1));assertEquals(3,page.total());assertNotNull(page.nextAfter());
            var rest=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.opsHistory(c,origin,null,page.nextAfter(),25));assertEquals(2,rest.items().size());assertTrue(rest.items().stream().noneMatch(r->r.reportId().equals(page.items().getFirst().reportId())));
            String username=scalar("SELECT coalesce(p.exact_email,a.username) FROM identity.user_account a LEFT JOIN identity.local_staff_principal p ON p.account_id=a.id WHERE a.id='"+staff+"'::uuid");
            String driverName=scalar("SELECT coalesce(p.exact_email,a.username) FROM identity.user_account a LEFT JOIN identity.local_staff_principal p ON p.account_id=a.id WHERE a.id='"+driver+"'::uuid");
            String code=scalar("SELECT code FROM dispatch.carrier_site WHERE id='"+origin+"'::uuid");
            S003CustomerBrowserRuntime.verifyLinehaulIncidentInbox(source,username,driverName,password,origin,code,trip,version,assignment,assignmentVersion);
            assertEquals(4,count("linehaul_incident_report",""));assertEquals(before,business());
        });
    }
    void duringReceiving(JdbcCourierAdmission ca,long version)throws Exception{
        minimum(()->{
            context(ca,"RECEIVING",version);
            var before=business();var result=write(ca,UUID.randomUUID(),command(version,LinehaulIncidentReports.Type.INCIDENT,"Synthetic declaration during genuine partial Receiving"));
            assertEquals("RECEIVING",result.report().evidence().lifecycleState());assertNotNull(result.report().evidence().arrivalEventId());
            assertEquals(5,result.report().reportSequence());assertEquals(before,business());
        });
    }
    void afterReceived(JdbcCourierAdmission ca,JdbcOperationalStaffAdmission oa,long version)throws Exception{
        minimum(()->{
            context(ca,"RECEIVED",version);
            var before=business();assertEquals(5,history(ca,null,25).total());assertEquals(first.report(),recover(ca,key).report());assertEquals(first.report(),write(ca,key,original).report());
            denied(STATE_CONFLICT,()->write(ca,UUID.randomUUID(),command(version,LinehaulIncidentReports.Type.DELAY,"Closed trip declaration rejected")));
            assertEquals(5,count("linehaul_incident_report",""));assertEquals(before,business());
        });
    }

    /** Separate genuine pre-Handover cohort: no SQL-created Trip, assignment or scope. */
    /** Explicit test-cohort expectations. Every existing caller still defaults to NONE. */
    enum ReceivingProof { NONE(0), PARTIAL(1), COMPLETE(2), ONWARD_FINAL(2);final int items;ReceivingProof(int items){this.items=items;} }
    @FunctionalInterface interface NativeConsumer {
        void accept(AdminOnboardingPostgresFixture fixture,UUID trip,UUID driver,String login,String password,Instant originalUntil,UUID opsActor,UUID opsSite,String opsLogin,String opsSiteCode,CourierNativeIdentityControl identity)throws Exception;
    }
    /** Reuses genuine upstream Booking/Intake/Seal/Planning records and existing finite IAM.
     * No private business-fact writes, Transport/Handover action, named target or renewed lease. */
    static void nativeAssigned(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID origin,UUID destination,NativeConsumer consumer)throws Exception{
        nativeAssigned(fixture,source,password,origin,destination,false,consumer);
    }
    static void nativeAssigned(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID origin,UUID destination,boolean approvedReroute,NativeConsumer consumer)throws Exception{
        nativeAssigned(fixture,source,password,origin,destination,approvedReroute,false,consumer);
    }
    static void nativeAssigned(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID origin,UUID destination,boolean approvedReroute,boolean partialReceiving,NativeConsumer consumer)throws Exception{
        nativeAssigned(fixture,source,password,origin,destination,approvedReroute,partialReceiving?ReceivingProof.PARTIAL:ReceivingProof.NONE,null,consumer);
    }
    static void nativeAssigned(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID origin,UUID destination,boolean approvedReroute,ReceivingProof receivingProof,ReleasedCompletionCohortConsumer.DeadlineAware completion,NativeConsumer consumer)throws Exception{
        boolean hasReceiving=receivingProof!=ReceivingProof.NONE;int receivedItems=receivingProof.items;

        UUID trip=UUID.fromString(scalar(fixture,"SELECT id FROM dispatch.linehaul_trip WHERE state='ASSIGNED'"));
        UUID driver=UUID.fromString(scalar(fixture,"SELECT a.driver_id FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_assignment a ON a.id=t.assignment_id WHERE t.id='"+trip+"'::uuid"));
        UUID staff=UUID.fromString(scalar(fixture,"SELECT account_id FROM dispatch.operational_site_assignment WHERE site_id='"+origin+"'::uuid AND permission='TRANSFER_PREPARE' AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp() ORDER BY account_id LIMIT 1"));
        var owned=new LinehaulIncidentReportPostgresCases(fixture,source,password,trip,driver,staff,origin,destination);
        var before=owned.business();assertEquals(0,owned.count("linehaul_incident_report",""));
        boolean routedTransport=approvedReroute&&(Boolean.getBoolean("test.reroute.transport-full-main")||!Boolean.getBoolean("test.reroute.routing-full-main")&&!Boolean.getBoolean("test.reroute.handover-full-main"));
        if(hasReceiving)assertTrue(approvedReroute&&routedTransport,"Only a dedicated routed receiving consumer admits exactly its declared receipt");
        String immutableTrip=approvedReroute?owned.scalar("SELECT md5((to_jsonb(t)-ARRAY['version','revision_id','current_reroute_revision_id','updated_by','updated_at'])::text) FROM dispatch.linehaul_trip t WHERE id='"+trip+"'::uuid"):null;
        String physicalImmutable=approvedReroute&&!Boolean.getBoolean("test.reroute.routing-full-main")?owned.scalar("SELECT md5((to_jsonb(t)-ARRAY['state','version','revision_id','current_reroute_revision_id','updated_by','updated_at'])::text) FROM dispatch.linehaul_trip t WHERE id='"+trip+"'::uuid"):null;
        long originalTripVersion=Long.parseLong(owned.scalar("SELECT version FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"));
        assertEquals(0,owned.count("operational_site_assignment","WHERE account_id='"+driver+"'::uuid AND permission IN('LINEHAUL_TRANSPORT','LINEHAUL_HANDOVER') AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp()"));
        var system=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,se,pr)->{},Clock.systemUTC());
        String rootName=scalar(fixture,"SELECT username FROM identity.user_account WHERE id='"+fixture.rootAccount()+"'::uuid");
        try(var root=system.loginIdentity(new IdentitySessionCommands.Login(rootName,password,UUID.randomUUID()))){
            var claim=root.access();UUID request=UUID.randomUUID();
            CurrentSessionAdmission requests=(op,id)->{if(op!=CurrentSessionAdmission.Operation.CURRENT_SESSION||!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return new CurrentSessionAdmission.Context(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt());};
            var administration=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");var workforce=new JdbcWorkforceCommands(source,administration,fixture.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
            var grants=new ArrayList<WorkforceSiteAssignments.Grant>();
            WorkforceSiteAssignments.Grant opsRead=null;
            Instant originalUntil;
            try{
                for(UUID site:List.of(origin,destination))grants.add(LinehaulPlanningCommandPostgresCases.grant(source,request,driver,site,"LINEHAUL_INCIDENT_REPORT",Instant.now().plusSeconds(900),administration,workforce,assignments));
                String scope="WHERE account_id='"+driver+"'::uuid AND site_id IN('"+origin+"'::uuid,'"+destination+"'::uuid) AND permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_INCIDENT_REPORT') AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp()";
                assertEquals(6,owned.count("operational_site_assignment",scope));
                long seconds=Long.parseLong(owned.scalar("SELECT floor(extract(epoch FROM min(effective_to)))::bigint FROM dispatch.operational_site_assignment "+scope));
                originalUntil=Instant.ofEpochSecond(seconds);assertTrue(Instant.now().isBefore(originalUntil));
                // Same-record Ops acceptance uses an existing purpose-separated Staff actor.
                // Bound both roles by the ORIGINAL earliest finite prerequisites; never renew.
                long opsSeconds=Long.parseLong(owned.scalar("SELECT floor(extract(epoch FROM min(effective_to)))::bigint FROM dispatch.operational_site_assignment WHERE account_id='"+staff+"'::uuid AND site_id='"+origin+"'::uuid AND permission='SITE_READ' AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp()"));
                Instant opsUntil=Instant.ofEpochSecond(opsSeconds);if(opsUntil.isBefore(originalUntil))originalUntil=opsUntil;
                opsRead=LinehaulPlanningCommandPostgresCases.grant(source,request,staff,origin,"TRANSFER_INCIDENT_READ",originalUntil,administration,workforce,assignments);
                assertEquals(6,owned.count("operational_site_assignment",scope),"Ops read must not expand the minimum Driver role");
                String siteCode=owned.scalar("SELECT code FROM dispatch.carrier_site WHERE id='"+origin+"'::uuid");
                var originalGrant=grants.getFirst();
                try(var identity=CourierNativeIdentityControl.owned(fixture,driver,originalGrant.id(),originalUntil,()->{
                    UUID operation=UUID.randomUUID();
                    administration.execute(request,driver,c->{var plan=workforce.prepareScope(c,operation,new WorkforceCommands.ScopeMutation(driver,originalGrant.version(),"REVOKE_SITE",null,originalGrant.id(),null,null,null,"Owned Native admission revocation criterion"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),originalGrant.version());});
                    return operation;
                })){
                    consumer.accept(fixture,trip,driver,owned.username(driver),password,originalUntil,staff,origin,owned.username(staff),siteCode,identity);
                }
                long count=owned.count("linehaul_incident_report","");assertTrue(count>0,"Actual Native or explicitly scoped HTTP consumer must produce a report");
                assertEquals(count,owned.count("linehaul_incident_report","WHERE trip_id='"+trip+"'::uuid AND actor_id='"+driver+"'::uuid AND assignment_id=(SELECT assignment_id FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid)"));
                assertEquals(count,owned.count("station_command_receipt","WHERE operation='LINEHAUL_INCIDENT_REPORT'"));
                assertEquals(count,owned.count("station_command_audit","WHERE operation='LINEHAUL_INCIDENT_REPORT'"));
                if(!approvedReroute)assertEquals(before,owned.business(),"Native report must not advance a physical/financial fact");
                else{
                    var mutable=routedTransport?Set.of("dispatch.linehaul_trip","dispatch.linehaul_trip_revision","dispatch.pilot_custody","dispatch.custody_movement","dispatch.linehaul_transport_event"):!Boolean.getBoolean("test.reroute.routing-full-main")?Set.of("dispatch.linehaul_trip","dispatch.linehaul_trip_revision","dispatch.pilot_custody","dispatch.custody_movement"):Set.of("dispatch.linehaul_trip","dispatch.linehaul_trip_revision");
                    if(hasReceiving){mutable=new HashSet<>(mutable);mutable.add("dispatch.linehaul_receiving_receipt");}
                    var after=owned.business();for(var entry:before.entrySet())if(!mutable.contains(entry.getKey()))assertEquals(entry.getValue(),after.get(entry.getKey()));
                    if(!Boolean.getBoolean("test.reroute.routing-full-main")){
                        assertEquals(physicalImmutable,owned.scalar("SELECT md5((to_jsonb(t)-ARRAY['state','version','revision_id','current_reroute_revision_id','updated_by','updated_at'])::text) FROM dispatch.linehaul_trip t WHERE id='"+trip+"'::uuid"));
                        assertEquals(originalTripVersion+(hasReceiving?5:routedTransport?4:2),Long.parseLong(owned.scalar("SELECT version FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid")));
                        assertEquals(hasReceiving?(receivingProof==ReceivingProof.PARTIAL?"RECEIVING":"RECEIVED"):routedTransport?"ARRIVED":"HANDOVER_CONFIRMED",owned.scalar("SELECT state FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"));
                        assertEquals(routedTransport?2:0,owned.count("linehaul_transport_event","WHERE trip_id='"+trip+"'::uuid"));
                        assertEquals(1,owned.count("custody_movement","WHERE trip_id='"+trip+"'::uuid AND movement_kind='OUTBOUND_HANDOVER'"));
                        assertEquals(hasReceiving?2-receivedItems:2,owned.count("pilot_custody","WHERE current_holder_kind='COURIER'AND current_courier_id='"+driver+"'::uuid AND current_movement_id IN(SELECT id FROM dispatch.custody_movement WHERE trip_id='"+trip+"'::uuid AND movement_kind='OUTBOUND_HANDOVER')AND custody_version=2"));
                        assertEquals(hasReceiving?1:0,owned.count("linehaul_receiving_receipt","WHERE trip_id='"+trip+"'::uuid"));
                        if(hasReceiving){
                            assertEquals(receivedItems,owned.count("linehaul_receiving_item","WHERE trip_id='"+trip+"'::uuid"));
                            assertEquals(1,owned.count("custody_movement","WHERE trip_id='"+trip+"'::uuid AND movement_kind='DESTINATION_RECEIVING'"));
                            assertEquals(receivedItems,owned.count("pilot_custody","WHERE current_holder_kind='SITE'AND custody_version=3 AND current_courier_id IS NULL AND current_movement_id IN(SELECT id FROM dispatch.custody_movement WHERE trip_id='"+trip+"'::uuid AND movement_kind='DESTINATION_RECEIVING') AND current_site_code=(SELECT site.code FROM dispatch.carrier_site site JOIN dispatch.linehaul_reroute_revision rr ON rr.destination_site_id=site.id WHERE rr.trip_id='"+trip+"'::uuid)"));
                            assertEquals(receivingProof==ReceivingProof.PARTIAL?1:0,owned.count("linehaul_receiving_discrepancy","WHERE trip_id='"+trip+"'::uuid AND kind='MISSING'AND state='OPEN'"));
                            // Only the partial Web path also records a mismatched seal and an unexpected parcel.
                            boolean partialWeb = receivingProof == ReceivingProof.PARTIAL && Boolean.getBoolean("test.reroute.receiving-web-main");
                            int expectedScans = 1 + receivedItems + (partialWeb ? 2 : 0);
                            String target = "WHERE target_id='" + trip + "'::uuid AND operation=";
                            for (var table : List.of("station_command_receipt", "station_command_audit")) {
                                assertEquals(expectedScans, owned.count(table, target + "'RECEIVING_SCAN'"));
                                assertEquals(1, owned.count(table, target + "'RECEIVING_RECONCILE'"));
                                assertEquals(1, owned.count(table, target + "'RECEIVING_CONFIRM'"));
                            }
                        }
                    }else{
                    assertEquals(immutableTrip,owned.scalar("SELECT md5((to_jsonb(t)-ARRAY['version','revision_id','current_reroute_revision_id','updated_by','updated_at'])::text) FROM dispatch.linehaul_trip t WHERE id='"+trip+"'::uuid"));
                    assertEquals(originalTripVersion+1,Long.parseLong(owned.scalar("SELECT version FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid")));
                    }
                    assertEquals(1,owned.count("linehaul_reroute_revision","WHERE trip_id='"+trip+"'::uuid"));
                }
            }finally{
                try{if(opsRead!=null)revoke(request,staff,opsRead.id(),opsRead.version(),administration,workforce,assignments);}
                finally{for(var grant:grants){
                    String current=owned.scalar("SELECT state FROM dispatch.operational_site_assignment WHERE id='"+grant.id()+"'::uuid");
                    if("REVOKED".equals(current)){
                        assertEquals(grants.getFirst().id(),grant.id(),"Only the bounded admission hook may revoke ahead of cleanup");
                        assertEquals(Long.toString(grant.version()+1),owned.scalar("SELECT version FROM dispatch.operational_site_assignment WHERE id='"+grant.id()+"'::uuid"));
                    }else revoke(request,driver,grant.id(),grant.version(),administration,workforce,assignments);
                }}
            }
            if (receivingProof == ReceivingProof.ONWARD_FINAL) {
                var scope = new CurrentLegCommandPostgresCases.Scope(administration, workforce, assignments, request, originalUntil);
                LinehaulOnwardFinalPostgresCases.verify(fixture, source, trip, password, staff, owned.username(staff),
                    driver, owned.username(driver), scope, completion);
            }
        }
    }
    static void assignedAndReassigned(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID origin,UUID destination)throws Exception{
        UUID trip=UUID.fromString(scalar(fixture,"SELECT id FROM dispatch.linehaul_trip WHERE state='ASSIGNED'"));
        UUID driver=UUID.fromString(scalar(fixture,"SELECT a.driver_id FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_assignment a ON a.id=t.assignment_id WHERE t.id='"+trip+"'::uuid"));
        UUID other=UUID.fromString(scalar(fixture,"SELECT driver_id FROM dispatch.linehaul_trip_assignment WHERE trip_id='"+trip+"'::uuid AND driver_id<>'"+driver+"'::uuid ORDER BY version LIMIT 1"));
        UUID staff=UUID.fromString(scalar(fixture,"SELECT account_id FROM dispatch.operational_site_assignment WHERE site_id='"+origin+"'::uuid AND permission='TRANSFER_PREPARE' AND state='ACTIVE'"));
        var old=new LinehaulIncidentReportPostgresCases(fixture,source,password,trip,driver,staff,origin,destination);
        var next=new LinehaulIncidentReportPostgresCases(fixture,source,password,trip,other,staff,origin,destination);
        var system=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,se,pr)->{},Clock.systemUTC());
        String rootName=scalar(fixture,"SELECT username FROM identity.user_account WHERE id='"+fixture.rootAccount()+"'::uuid");
        try(var root=system.loginIdentity(new IdentitySessionCommands.Login(rootName,password,UUID.randomUUID()))){
            var claim=root.access();UUID request=UUID.randomUUID();
            CurrentSessionAdmission requests=(op,id)->{if(op!=CurrentSessionAdmission.Operation.CURRENT_SESSION||!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return new CurrentSessionAdmission.Context(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt());};
            var administration=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");var workforce=new JdbcWorkforceCommands(source,administration,fixture.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
            // Planning's earlier real-expiry negative leaves the previous Driver's
            // destination read lease expired. Revoke/regrant through owning IAM.
            UUID expired=UUID.fromString(old.scalar("SELECT id FROM dispatch.operational_site_assignment WHERE account_id='"+other+"'::uuid AND site_id='"+destination+"'::uuid AND permission='LINEHAUL_TRIP_READ' AND state='ACTIVE'"));
            long expiredVersion=Long.parseLong(old.scalar("SELECT version FROM dispatch.operational_site_assignment WHERE id='"+expired+"'::uuid"));
            revoke(request,other,expired,expiredVersion,administration,workforce,assignments);
            Instant until=Instant.now().plusSeconds(900);
            LinehaulPlanningCommandPostgresCases.grant(source,request,other,destination,"LINEHAUL_TRIP_READ",until,administration,workforce,assignments);
            var reportGrants=new HashMap<UUID,WorkforceSiteAssignments.Grant>();
            for(UUID account:List.of(driver,other))for(UUID site:List.of(origin,destination)){
                var grant=LinehaulPlanningCommandPostgresCases.grant(source,request,account,site,"LINEHAUL_INCIDENT_REPORT",until,administration,workforce,assignments);
                if(account.equals(other))reportGrants.put(site,grant);
            }
            var opsRead=LinehaulPlanningCommandPostgresCases.grant(source,request,staff,origin,"TRANSFER_INCIDENT_READ",until,administration,workforce,assignments);
            var nativeSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(o,r,se,pr)->{},Clock.systemUTC());
            var opsSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,se,pr)->{},Clock.systemUTC());
            String driverName=old.username(driver),otherName=old.username(other),staffName=old.username(staff);
            try(var oldLogin=nativeSessions.loginIdentity(new IdentitySessionCommands.Login(driverName,password,UUID.randomUUID()));
                var nextLogin=nativeSessions.loginIdentity(new IdentitySessionCommands.Login(otherName,password,UUID.randomUUID()));
                var opsLogin=opsSessions.loginIdentity(new IdentitySessionCommands.Login(staffName,password,UUID.randomUUID()))){
                var ca=old.admission(oldLogin.access(),"scoped-transport-courier");var cb=next.admission(nextLogin.access(),"scoped-transport-courier");var oa=StationSortingCommandPostgresCases.admission(source,opsLogin.access());
                old.flow=new LinehaulIncidentWorkflow(oa,ca,old.reports);next.flow=new LinehaulIncidentWorkflow(oa,cb,next.reports);
                var planning=LinehaulPlanningCommandPostgresCases.currentLegWorkflow(source,oa);
                old.assignment=UUID.fromString(old.scalar("SELECT assignment_id FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"));old.assignmentVersion=Long.parseLong(old.scalar("SELECT version FROM dispatch.linehaul_trip_assignment WHERE id='"+old.assignment+"'::uuid"));
                long version=Long.parseLong(old.scalar("SELECT version FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"));assertEquals(2,version);
                assertEquals(0,old.count("operational_site_assignment","WHERE account_id='"+driver+"'::uuid AND permission IN('LINEHAUL_TRANSPORT','LINEHAUL_HANDOVER') AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp()"));
                old.context(ca,"ASSIGNED",version);
                var cargo=old.cargo();assertEquals(0,old.history(ca,null,25).total());
                next.denied(RESOURCE_NOT_FOUND,()->next.history(cb,null,25));
                UUID key=UUID.randomUUID();var original=old.command(version,LinehaulIncidentReports.Type.INCIDENT,"Synthetic assigned-Trip declaration before Handover");
                var first=old.write(ca,key,original);assertEquals("ASSIGNED",first.report().evidence().lifecycleState());assertNull(first.report().evidence().handoverId());assertNull(first.report().evidence().departureEventId());assertNull(first.report().evidence().arrivalEventId());assertEquals(cargo,old.cargo());
                var changed=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->planning.command(c,origin,UUID.randomUUID(),"REASSIGN",new LinehaulPlanning.Command(trip,version,null,0,null,other)));
                assertEquals(version+1,changed.trip().version());assertEquals(other,changed.trip().assignment().driverId());assertEquals(cargo,old.cargo());
                old.denied(RESOURCE_NOT_FOUND,()->old.history(ca,null,25));old.denied(RESOURCE_NOT_FOUND,()->old.recover(ca,key));old.denied(RESOURCE_NOT_FOUND,()->old.write(ca,key,original));
                assertTrue(old.contexts(ca,null,25).items().stream().noneMatch(t->t.tripId().equals(trip)));
                assertEquals(0,next.history(cb,null,25).total(),"A checked empty history excludes the previous assignment's declaration");next.denied(RESOURCE_NOT_FOUND,()->next.recover(cb,key));
                next.assignment=changed.trip().assignment().id();next.assignmentVersion=changed.trip().assignment().version();
                var input=next.command(changed.trip().version(),LinehaulIncidentReports.Type.DELAY,"Synthetic reassigned Driver declaration");UUID nextKey=UUID.randomUUID();var second=next.write(cb,nextKey,input);assertEquals(2,second.report().reportSequence());
                next.denied(PRECONDITION_STALE,()->next.write(cb,UUID.randomUUID(),new LinehaulIncidentReports.Command(trip,input.expectedVersion(),old.assignment,old.assignmentVersion,input.type(),input.reason())));
                assertEquals(1,next.history(cb,null,25).total());assertEquals(second.report(),next.recover(cb,nextKey).report());
                var inbox=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->next.flow.opsHistory(c,origin,trip,null,25));assertEquals(2,inbox.total());assertEquals(Set.of(first.report(),second.report()),new HashSet<>(inbox.items()));
                var stable=next.business();UUID rejectedKey=UUID.randomUUID();var nestedWrite=new AtomicBoolean();
                var nested=assertThrows(IllegalStateException.class,()->cb.execute("scoped-transport-courier",UUID.randomUUID(),c->next.reports.report(next.access(cb,c),rejectedKey,input,v->{
                    oa.execute("scoped-issued-ops",UUID.randomUUID(),o->{nestedWrite.set(true);return null;});return null;
                })));
                assertEquals("SESSION_TRANSACTION_OWNERSHIP_REQUIRED",nested.getMessage());assertFalse(nestedWrite.get());assertEquals(stable,next.business());assertEquals(2,next.count("linehaul_incident_report",""));assertEquals(0,next.count("station_command_receipt","WHERE operation_key='"+rejectedKey+"'::uuid"));
                // Two genuine Native actors use separate owning transactions. The
                // owning Native/command locks serialize admission through commit;
                // reassignment cannot pass that gate while the report is staged.
                UUID raceKey=UUID.randomUUID();var staged=new CountDownLatch(1);var release=new CountDownLatch(1);var opsEntered=new CountDownLatch(1);
                var reporterPid=new AtomicInteger();var reassignPid=new AtomicInteger();
                try(var pool=Executors.newFixedThreadPool(2)){
                    var report=pool.submit(()->cb.execute("scoped-transport-courier",UUID.randomUUID(),c->next.reports.report(next.access(cb,c),raceKey,input,v->{
                        reporterPid.set(new JdbcTemplate(source).queryForObject("SELECT pg_backend_pid()",Integer.class));staged.countDown();
                        try{assertTrue(release.await(10,TimeUnit.SECONDS));}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError(interrupted);}return v.snapshot();
                    })));
                    Future<LinehaulPlanning.Result> reassign=null;
                    try{
                        assertTrue(staged.await(10,TimeUnit.SECONDS));
                        reassign=pool.submit(()->{
                            opsEntered.countDown();return oa.execute("scoped-issued-ops",UUID.randomUUID(),o->{
                                assertEquals(reassignPid.get(),new JdbcTemplate(source).queryForObject("SELECT pg_backend_pid()",Integer.class));
                                return planning.command(o,origin,UUID.randomUUID(),"REASSIGN",new LinehaulPlanning.Command(trip,input.expectedVersion(),null,0,null,driver));
                            });
                        });
                        assertTrue(opsEntered.await(5,TimeUnit.SECONDS));long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
                        // Admission itself can wait on the shared owning Identity
                        // lock before its public callback exists. Observe the real
                        // waiter externally, then bind its PID inside that callback.
                        while(System.nanoTime()<deadline){
                            reassignPid.set(Integer.parseInt(next.scalar("SELECT coalesce((SELECT pid FROM pg_stat_activity WHERE datname=current_database() AND pid<>"+reporterPid.get()+" AND "+reporterPid.get()+"=ANY(pg_blocking_pids(pid)) ORDER BY pid LIMIT 1),0)")));
                            if(reassignPid.get()>0)break;Thread.sleep(20);
                        }
                        assertTrue(reassignPid.get()>0,"Actual pg_blocking_pids must bind the waiting reassigner to this uncommitted reporter");assertFalse(reassign.isDone());
                    }finally{release.countDown();}
                    var reported=report.get(20,TimeUnit.SECONDS);assertEquals(3,reported.report().reportSequence());assertFalse(reported.receipt().replayed());
                    var moved=Objects.requireNonNull(reassign).get(20,TimeUnit.SECONDS);assertEquals(input.expectedVersion()+1,moved.trip().version());assertEquals(driver,moved.trip().assignment().driverId());
                }
                next.denied(RESOURCE_NOT_FOUND,()->next.history(cb,null,25));next.denied(RESOURCE_NOT_FOUND,()->next.recover(cb,raceKey));
                assertEquals(0,old.history(ca,null,25).total(),"Even the earlier Driver cannot read its older assignment's report");
                var back=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->planning.command(c,origin,UUID.randomUUID(),"REASSIGN",new LinehaulPlanning.Command(trip,input.expectedVersion()+1,null,0,null,other)));
                next.assignment=back.trip().assignment().id();next.assignmentVersion=back.trip().assignment().version();assertEquals(0,next.history(cb,null,25).total());next.denied(RESOURCE_NOT_FOUND,()->next.recover(cb,nextKey));
                var activeInput=next.command(back.trip().version(),LinehaulIncidentReports.Type.INCIDENT,"Synthetic declaration on a new current assignment");UUID activeKey=UUID.randomUUID();var activeReport=next.write(cb,activeKey,activeInput);assertEquals(4,activeReport.report().reportSequence());assertEquals(activeReport.report(),next.recover(cb,activeKey).report());assertEquals(cargo,next.cargo());
                var all=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->next.flow.opsHistory(c,origin,trip,null,25));assertEquals(4,all.total());
                var grant=reportGrants.get(destination);
                revoke(request,other,grant.id(),grant.version(),administration,workforce,assignments);
                assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->next.history(cb,null,25)).code());
                try(var fresh=nativeSessions.loginIdentity(new IdentitySessionCommands.Login(otherName,password,UUID.randomUUID()))){
                    var current=next.admission(fresh.access(),"scoped-transport-courier");next.flow=new LinehaulIncidentWorkflow(oa,current,next.reports);
                    next.denied(AUTHORITY_REQUIRED,()->next.contexts(current,null,25));
                    next.denied(AUTHORITY_REQUIRED,()->next.history(current,null,25));next.denied(AUTHORITY_REQUIRED,()->next.recover(current,activeKey));next.denied(AUTHORITY_REQUIRED,()->next.write(current,UUID.randomUUID(),activeInput));
                }
                revoke(request,staff,opsRead.id(),opsRead.version(),administration,workforce,assignments);
                assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->oa.execute("scoped-issued-ops",UUID.randomUUID(),c->next.flow.opsHistory(c,origin,trip,null,25))).code());
                try(var fresh=opsSessions.loginIdentity(new IdentitySessionCommands.Login(staffName,password,UUID.randomUUID()))){
                    var current=StationSortingCommandPostgresCases.admission(source,fresh.access());var freshFlow=new LinehaulIncidentWorkflow(current,null,next.reports);
                    next.denied(AUTHORITY_REQUIRED,()->current.execute("scoped-issued-ops",UUID.randomUUID(),c->freshFlow.opsHistory(c,origin,trip,null,25)));
                }
                assertEquals(cargo,next.cargo());assertEquals(4,next.count("linehaul_incident_report",""));assertEquals(4,next.count("station_command_receipt","WHERE operation='LINEHAUL_INCIDENT_REPORT'"));assertEquals(4,next.count("station_command_audit","WHERE operation='LINEHAUL_INCIDENT_REPORT'"));
            }
        }
    }
    private String username(UUID account)throws Exception{return scalar("SELECT coalesce(p.exact_email,a.username) FROM identity.user_account a LEFT JOIN identity.local_staff_principal p ON p.account_id=a.id WHERE a.id='"+account+"'::uuid");}
    private Map<String,String> cargo()throws Exception{var values=new TreeMap<>(business());for(String table:List.of("dispatch.linehaul_trip","dispatch.linehaul_trip_revision","dispatch.linehaul_trip_assignment"))values.remove(table);return values;}
    private static void revoke(UUID request,UUID account,UUID grant,long version,JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,JdbcWorkforceSiteAssignments assignments){
        administration.execute(request,account,c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(account,version,"REVOKE_SITE",null,grant,null,null,null,"Owned incident authority regression"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),version);});
    }
}
