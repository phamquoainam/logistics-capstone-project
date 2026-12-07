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
    private final JdbcLinehaulIncidentReports reports;
    private LinehaulIncidentWorkflow flow;
    private UUID key,assignment;
    private long assignmentVersion;
    private LinehaulIncidentReports.Command original;
    private LinehaulIncidentReports.Result first;
    LinehaulIncidentReportPostgresCases(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID trip,UUID driver,UUID staff,UUID origin,UUID destination){
        this.fixture=fixture;this.source=source;this.password=password;this.trip=trip;this.driver=driver;this.staff=staff;this.origin=origin;this.destination=destination;
        reports=new JdbcLinehaulIncidentReports(source,()->true,"TEST");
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
    private JdbcCourierAdmission admission(IdentitySessionCommands.AccessGrant grant){
        return new JdbcCourierAdmission(source,token->{assertEquals("scoped-incident-lease",token);return new CustomerAccessVerifier.Claim(grant.sessionId(),grant.accountId(),grant.authVersion(),grant.issuedAt(),grant.expiresAt());},(id,session)->assertEquals(grant.sessionId(),session),Clock.systemUTC());
    }
    private String scalar(String sql)throws Exception{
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
    void beforeDepart(JdbcCourierAdmission ca,JdbcOperationalStaffAdmission oa,long version)throws Exception{
        flow=new LinehaulIncidentWorkflow(oa,ca,reports);
        assignment=UUID.fromString(scalar("SELECT assignment_id FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"));
        assignmentVersion=Long.parseLong(scalar("SELECT version FROM dispatch.linehaul_trip_assignment WHERE id='"+assignment+"'::uuid"));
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
        denied(IDEMPOTENCY_CONFLICT,()->ca.execute("scoped-transport-courier",UUID.randomUUID(),c->new com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulTransport(source,true,"TEST").command(access(ca,c),key,LinehaulTransport.Operation.DEPART,new LinehaulTransport.Command(trip,version),v->new LinehaulTransport.Result(v.workspace(),v.receipt()))));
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
    }
    void afterDepart(JdbcCourierAdmission ca,JdbcOperationalStaffAdmission oa,long version,UUID departure)throws Exception{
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
    }
    void afterArrive(JdbcCourierAdmission ca,JdbcOperationalStaffAdmission oa,long version,UUID arrival)throws Exception{
        var before=business();var result=write(ca,UUID.randomUUID(),command(version,LinehaulIncidentReports.Type.ROUTE_CHANGE_REQUEST,"Synthetic route change request; no reroute approved"));
        assertEquals(arrival,result.report().evidence().arrivalEventId());assertEquals("ARRIVED",result.report().evidence().lifecycleState());assertEquals(before,business());
        var page=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.opsHistory(c,origin,null,null,1));assertEquals(3,page.total());assertNotNull(page.nextAfter());
        var rest=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.opsHistory(c,origin,null,page.nextAfter(),25));assertEquals(2,rest.items().size());assertTrue(rest.items().stream().noneMatch(r->r.reportId().equals(page.items().getFirst().reportId())));
        String username=scalar("SELECT coalesce(p.exact_email,a.username) FROM identity.user_account a LEFT JOIN identity.local_staff_principal p ON p.account_id=a.id WHERE a.id='"+staff+"'::uuid");
        String driverName=scalar("SELECT coalesce(p.exact_email,a.username) FROM identity.user_account a LEFT JOIN identity.local_staff_principal p ON p.account_id=a.id WHERE a.id='"+driver+"'::uuid");
        String code=scalar("SELECT code FROM dispatch.carrier_site WHERE id='"+origin+"'::uuid");
        S003CustomerBrowserRuntime.verifyLinehaulIncidentInbox(source,username,driverName,password,origin,code,trip,version,assignment,assignmentVersion);
        assertEquals(4,count("linehaul_incident_report",""));assertEquals(before,business());
    }
    void duringReceiving(JdbcCourierAdmission ca,long version)throws Exception{
        var before=business();var result=write(ca,UUID.randomUUID(),command(version,LinehaulIncidentReports.Type.INCIDENT,"Synthetic declaration during genuine partial Receiving"));
        assertEquals("RECEIVING",result.report().evidence().lifecycleState());assertNotNull(result.report().evidence().arrivalEventId());
        assertEquals(5,result.report().reportSequence());assertEquals(before,business());
    }
    void afterReceived(JdbcCourierAdmission ca,JdbcOperationalStaffAdmission oa,long version)throws Exception{
        var before=business();assertEquals(5,history(ca,null,25).total());assertEquals(first.report(),recover(ca,key).report());assertEquals(first.report(),write(ca,key,original).report());
        denied(STATE_CONFLICT,()->write(ca,UUID.randomUUID(),command(version,LinehaulIncidentReports.Type.DELAY,"Closed trip declaration rejected")));
        assertEquals(5,count("linehaul_incident_report",""));assertEquals(before,business());
    }
}
