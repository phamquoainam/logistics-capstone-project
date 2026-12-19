package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.workflow.internal.LinehaulIncidentHandlingWorkflow;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;

/** Genuine same-record upstream fixture, IAM, physical transaction and PG18. No device/target lease. */
final class LinehaulIncidentHandlingPostgresCases {
    private final AdminOnboardingPostgresFixture fixture;
    private final DataSource source;
    private final UUID trip,driver,staff,origin,destination;
    private final String login,password,opsLogin;
    private final Instant until;
    private final LinehaulIncidentReports v1;
    private final LinehaulIncidentHandling handling;
    private LinehaulIncidentHandlingWorkflow flow;
    private JdbcCourierAdmission ca;
    private JdbcOperationalStaffAdmission oa;
    private LinehaulIncidentReports.Command input;
    private long policyVersion;
    private LinehaulIncidentHandlingPostgresCases(AdminOnboardingPostgresFixture fixture,UUID trip,UUID driver,String login,String password,Instant until,UUID staff,UUID origin,String opsLogin)throws Exception{
        this.fixture=fixture;this.trip=trip;this.driver=driver;this.login=login;this.password=password;this.until=until;this.staff=staff;this.origin=origin;this.opsLogin=opsLogin;
        var db=fixture.database();source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
        destination=UUID.fromString(scalar("SELECT destination_site_id FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"));
        v1=new JdbcLinehaulIncidentReports(source,()->true,"TEST");
        handling=new JdbcLinehaulIncidentHandling(source,()->true,"TEST");
    }
    static void verify(PostgreSQLContainer pg)throws Exception{
        new NetworkRegistryPostgresCases(pg).genuineLinehaulIncidentNativeHost((f,t,d,l,p,u,s,o,ol,oc,identity)->new LinehaulIncidentHandlingPostgresCases(f,t,d,l,p,u,s,o,ol).run());
    }
    private String scalar(String sql)throws Exception{
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+fixture.database().owner());try(var r=s.executeQuery(sql)){assertTrue(r.next());return r.getString(1);}
        }
    }
    private long count(String table)throws Exception{return Long.parseLong(scalar("SELECT count(*) FROM dispatch."+table));}
    private Map<String,String> physical()throws Exception{
        var out=new TreeMap<String,String>();
        for(String t:List.of("pricing.pilot_quote","orders.pilot_shipment","orders.pilot_parcel","orders.pilot_tracking_event","orders.pilot_parcel_event","finance.pilot_shipping_obligation","dispatch.pilot_custody","dispatch.custody_movement","dispatch.station_manifest","dispatch.station_manifest_revision","dispatch.station_manifest_item","dispatch.station_manifest_seal","dispatch.linehaul_trip","dispatch.linehaul_trip_revision","dispatch.linehaul_trip_assignment","dispatch.linehaul_manifest_allocation","dispatch.linehaul_transport_event","dispatch.linehaul_receiving_receipt"))out.put(t,scalar("SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+t+" t"));
        return out;
    }
    private void configure(String profile,String ack,String resolution,Instant expiry)throws Exception{
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            c.setAutoCommit(false);s.execute("SET LOCAL ROLE "+fixture.database().owner());s.execute("SET LOCAL argopost.operator_environment='TEST'");
            try(var q=c.prepareStatement("SELECT dispatch.configure_local_incident_policy('TEST',?,?,?::interval,?::interval,'ACTIVE',?)")){
                q.setLong(1,policyVersion);q.setString(2,profile);q.setString(3,ack);q.setString(4,resolution);q.setTimestamp(5,java.sql.Timestamp.from(expiry));assertTrue(q.executeQuery().next());
            }c.commit();policyVersion++;
        }
    }
    private IdentitySessions sessions(IdentitySessionStorage storage){return IdentitySessions.staff(new JdbcIdentitySessionStore(source,storage),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());}
    private <T>T nativeRun(Function<CourierAdmission.Context,T> work){return ca.execute("owning-r2-component",UUID.randomUUID(),work);}
    private <T>T opsRun(Function<OperationalStaffAdmission.Context,T> work){return oa.execute("owning-r2-component",UUID.randomUUID(),work);}
    private LinehaulIncidentReports.CourierAccess access(CourierAdmission.Context c){return new LinehaulIncidentReports.CourierAccess(){
        public UUID accountId(){ca.requireCurrent(c);return c.actor().accountId();}public UUID sessionId(){ca.requireCurrent(c);return c.sessionId();}public long securityVersion(){ca.requireCurrent(c);return c.actor().securityVersion();}public UUID requestId(){ca.requireCurrent(c);return c.requestId();}public void requireCurrent(Object r){ca.requireCurrent(c,r);}
    };}
    private void admissions(IdentitySessionCommands.AccessGrant courier,IdentitySessionCommands.AccessGrant ops){
        ca=new JdbcCourierAdmission(source,token->{assertEquals("owning-r2-component",token);return new CustomerAccessVerifier.Claim(courier.sessionId(),courier.accountId(),courier.authVersion(),courier.issuedAt(),courier.expiresAt());},(r,s)->assertEquals(courier.sessionId(),s),Clock.systemUTC());
        oa=new JdbcOperationalStaffAdmission(source,token->{assertEquals("owning-r2-component",token);return new CustomerAccessVerifier.Claim(ops.sessionId(),ops.accountId(),ops.authVersion(),ops.issuedAt(),ops.expiresAt());},(r,s)->assertEquals(ops.sessionId(),s),Clock.systemUTC());
        flow=new LinehaulIncidentHandlingWorkflow(oa,ca,handling);
    }
    private static void denied(LinehaulPlanning.Code code,org.junit.jupiter.api.function.Executable body){assertEquals(code,assertThrows(LinehaulPlanning.Failure.class,body).code());}
    private LinehaulIncidentHandling.Result report(UUID key){return nativeRun(c->flow.report(c,key,input));}
    private LinehaulIncidentHandling.Detail detail(UUID site,UUID report){return opsRun(c->flow.detail(c,site,report));}
    private LinehaulIncidentHandling.CaseResult command(UUID site,UUID key,UUID report,long version,LinehaulIncidentHandling.Action action,String reason){return opsRun(c->flow.command(c,site,key,new LinehaulIncidentHandling.Command(report,version,action,reason)));}
    private void run()throws Exception{
        var before=physical();var system=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        String rootName=scalar("SELECT username FROM identity.user_account WHERE id='"+fixture.rootAccount()+"'::uuid");
        var grants=new ArrayList<WorkforceSiteAssignments.Grant>();
        try(var root=system.loginIdentity(new IdentitySessionCommands.Login(rootName,password,UUID.randomUUID()))){
            var rc=root.access();UUID request=UUID.randomUUID();CurrentSessionAdmission requests=(op,id)->{assertEquals(CurrentSessionAdmission.Operation.CURRENT_SESSION,op);assertEquals(request,id);return new CurrentSessionAdmission.Context(rc.sessionId(),rc.accountId(),rc.authVersion(),rc.issuedAt(),rc.expiresAt());};
            var admin=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");var workforce=new JdbcWorkforceCommands(source,admin,fixture.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
            try{
                try(var courier=sessions(IdentitySessionStorage.COURIER).loginIdentity(new IdentitySessionCommands.Login(login,password,UUID.randomUUID()));var ops=sessions(IdentitySessionStorage.OPS).loginIdentity(new IdentitySessionCommands.Login(opsLogin,password,UUID.randomUUID()))){
                    admissions(courier.access(),ops.access());
                    var context=nativeRun(c->v1.courierContexts(access(c),null,25,v->v.snapshot().items().stream().filter(x->trip.equals(x.tripId())).findFirst().orElseThrow()));
                    input=new LinehaulIncidentReports.Command(trip,context.tripVersion(),context.assignmentId(),context.assignmentVersion(),LinehaulIncidentReports.Type.DELAY,"Genuine component handling declaration");
                    UUID legacyKey=UUID.randomUUID();var legacy=nativeRun(c->v1.report(access(c),legacyKey,input,LinehaulIncidentReports.View::snapshot));
                    denied(TRANSFER_UNAVAILABLE,()->report(UUID.randomUUID()));assertEquals(1,count("linehaul_incident_report"));assertEquals(0,count("linehaul_incident_case"));
                    configure("CUR06_LOCAL_V1","15 minutes","120 minutes",until);
                    denied(TRANSFER_UNAVAILABLE,()->nativeRun(c->v1.report(access(c),UUID.randomUUID(),input,LinehaulIncidentReports.View::snapshot)));
                    assertEquals(legacy.report(),nativeRun(c->v1.report(access(c),legacyKey,input,LinehaulIncidentReports.View::snapshot)).report());
                    var projected=nativeRun(c->flow.courierHistory(c,trip,null,25));assertEquals(1,projected.total());assertNull(projected.items().getFirst().handlingAtReport());assertEquals(LinehaulIncidentHandling.PolicyStatus.NOT_CONFIGURED,projected.items().getFirst().handlingPolicyStatus());
                    UUID key=UUID.randomUUID();var first=report(key);var at=first.report().handlingAtReport();assertNotNull(at);assertEquals(origin,at.initialQueueSiteId());assertEquals(Duration.ofMinutes(15),Duration.between(first.report().reportedAt(),at.ackDueAt()));assertEquals(Duration.ofMinutes(120),Duration.between(first.report().reportedAt(),at.resolutionDueAt()));
                    assertEquals(first.report(),nativeRun(c->flow.recover(c,key)).report());assertEquals(first.report(),report(key).report());assertTrue(report(key).receipt().replayed());
                    denied(TRANSFER_UNAVAILABLE,()->nativeRun(c->v1.courierHistory(access(c),trip,null,25,LinehaulIncidentReports.View::snapshot)));
                    assertEquals(List.of(),detail(origin,first.report().reportId()).allowedActions());
                    denied(AUTHORITY_REQUIRED,()->command(origin,UUID.randomUUID(),first.report().reportId(),1,LinehaulIncidentHandling.Action.ACKNOWLEDGE,"No HANDLE grant"));
                    exerciseWithHandle(request,admin,workforce,assignments,grants,courier.access(),first,key);
                    exerciseExpiredHandleAndPolicy(request,admin,workforce,assignments,grants,courier.access());
                }
            }finally{
                // Genuine IAM cleanup; every finite added scope is original, never renewed.
                RuntimeException failure=null;
                for(var g:grants)try{admin.execute(request,staff,c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(staff,g.version(),"REVOKE_SITE",null,g.id(),null,null,null,"Owned r2 scope cleanup"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),g.version());});}catch(RuntimeException e){if(failure==null)failure=e;else failure.addSuppressed(e);}
                if(failure!=null)throw failure;
            }
        }
        assertEquals(before,physical(),"Handling cannot advance custody/transport/receiving/commercial facts");
    }
    private void exerciseWithHandle(UUID request,JdbcStaffAdministration admin,JdbcWorkforceCommands workforce,JdbcWorkforceSiteAssignments assignments,List<WorkforceSiteAssignments.Grant> grants,IdentitySessionCommands.AccessGrant courier,LinehaulIncidentHandling.Result first,UUID reportKey)throws Exception{
        for(UUID site:List.of(origin,destination))for(String permission:List.of("SITE_READ","TRANSFER_INCIDENT_READ","TRANSFER_INCIDENT_HANDLE")){
            if(Long.parseLong(scalar("SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id='"+staff+"'::uuid AND site_id='"+site+"'::uuid AND permission='"+permission+"' AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp()"))==0)grants.add(LinehaulPlanningCommandPostgresCases.grant(source,request,staff,site,permission,until,admin,workforce,assignments));
        }
        try(var ops=sessions(IdentitySessionStorage.OPS).loginIdentity(new IdentitySessionCommands.Login(opsLogin,password,UUID.randomUUID()))){
            admissions(courier,ops.access());UUID r=first.report().reportId();var initial=detail(origin,r);assertEquals(Set.of(LinehaulIncidentHandling.Action.ACKNOWLEDGE,LinehaulIncidentHandling.Action.ESCALATE),Set.copyOf(initial.allowedActions()));
            assertEquals(1,opsRun(c->flow.inbox(c,origin,null,1)).total());denied(AUTHORITY_REQUIRED,()->command(destination,UUID.randomUUID(),r,1,LinehaulIncidentHandling.Action.ACKNOWLEDGE,"Wrong current queue"));
            UUID ackKey=UUID.randomUUID();var ack=command(origin,ackKey,r,1,LinehaulIncidentHandling.Action.ACKNOWLEDGE,"Origin Ops acknowledges actual queue");assertEquals(LinehaulIncidentHandling.State.ACKNOWLEDGED,ack.incidentCase().state());assertEquals(2,ack.incidentCase().version());
            assertEquals(ack.incidentCase(),command(origin,ackKey,r,1,LinehaulIncidentHandling.Action.ACKNOWLEDGE,"Origin Ops acknowledges actual queue").incidentCase());
            denied(PRECONDITION_STALE,()->command(origin,UUID.randomUUID(),r,1,LinehaulIncidentHandling.Action.ESCALATE,"Stale case version"));
            fixture.database().ownerExecute("ALTER TABLE dispatch.station_command_audit ADD CONSTRAINT handling_component_audit_fault CHECK(operation<>'LINEHAUL_INCIDENT_HANDLE') NOT VALID");
            UUID faultKey=UUID.randomUUID();try{denied(TRANSFER_UNAVAILABLE,()->command(origin,faultKey,r,2,LinehaulIncidentHandling.Action.ESCALATE,"Late audit rollback"));}finally{fixture.database().ownerExecute("ALTER TABLE dispatch.station_command_audit DROP CONSTRAINT handling_component_audit_fault");}
            assertEquals(2,detail(origin,r).incidentCase().version());assertEquals("0",scalar("SELECT count(*) FROM dispatch.station_command_receipt WHERE operation_key='"+faultKey+"'::uuid"));
            var moved=command(origin,UUID.randomUUID(),r,2,LinehaulIncidentHandling.Action.ESCALATE,"Escalate to actual other Trip end");assertEquals(destination,moved.incidentCase().queueSiteId());assertEquals(ack.incidentCase().firstAcknowledgedAt(),moved.incidentCase().firstAcknowledgedAt());assertNull(moved.incidentCase().queueAcknowledgedAt());assertEquals(first.report().handlingAtReport().ackDueAt(),moved.incidentCase().ackDueAt());assertEquals(0,opsRun(c->flow.inbox(c,origin,null,25)).total());assertEquals(1,opsRun(c->flow.inbox(c,destination,null,25)).total());
            denied(STATE_CONFLICT,()->command(destination,UUID.randomUUID(),r,3,LinehaulIncidentHandling.Action.RESOLVE,"Receiver must ACK first"));
            var received=command(destination,UUID.randomUUID(),r,3,LinehaulIncidentHandling.Action.ACKNOWLEDGE,"Receiving queue explicitly acknowledges");assertEquals(ack.incidentCase().firstAcknowledgedAt(),received.incidentCase().firstAcknowledgedAt());
            var resolved=command(destination,UUID.randomUUID(),r,4,LinehaulIncidentHandling.Action.RESOLVE,"Operational handling concluded without physical reroute");assertEquals(LinehaulIncidentHandling.State.RESOLVED,resolved.incidentCase().state());assertEquals(5,resolved.incidentCase().version());assertEquals(List.of(),detail(destination,r).allowedActions());
            assertEquals(first.report(),nativeRun(c->flow.recover(c,reportKey)).report());assertEquals(first.report(),report(reportKey).report());assertEquals(ack.incidentCase(),opsRun(c->flow.recoverCommand(c,origin,ackKey)).incidentCase());
            var history=opsRun(c->flow.history(c,destination,r,null,2));assertEquals(5,history.total());assertEquals(2L,history.nextAfterVersion());assertEquals(2,history.items().size());assertEquals(3,opsRun(c->flow.history(c,destination,r,2L,25)).items().size());
            assertEquals(LinehaulIncidentHandling.State.RESOLVED,nativeRun(c->flow.ownStatus(c,trip,r)).state());
            configure("CUR06_COMPONENT_V1","2 seconds","5 seconds",until);var shortCase=report(UUID.randomUUID());UUID shortId=shortCase.report().reportId();
            // Real clock boundary, not backdated records or a fake production clock.
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(8);while(Instant.now().isBefore(shortCase.report().handlingAtReport().resolutionDueAt().plusMillis(30))){assertTrue(System.nanoTime()<deadline);Thread.sleep(25);}
            var overdue=detail(origin,shortId);assertTrue(overdue.ackOverdue());assertTrue(overdue.resolutionOverdue());assertEquals(first.report().handlingAtReport().resolutionDueAt(),detail(destination,r).incidentCase().resolutionDueAt());
            command(origin,UUID.randomUUID(),shortId,1,LinehaulIncidentHandling.Action.ACKNOWLEDGE,"Real overdue ACK");var after=detail(origin,shortId);assertFalse(after.ackOverdue());assertTrue(after.resolutionOverdue());
            command(origin,UUID.randomUUID(),shortId,2,LinehaulIncidentHandling.Action.RESOLVE,"Real overdue resolution");assertFalse(detail(origin,shortId).resolutionOverdue());
            exerciseConcurrentCommands();
            UUID callbackKey=UUID.randomUUID();long reports=count("linehaul_incident_report"),cases=count("linehaul_incident_case"),events=count("linehaul_incident_case_event");
            assertThrows(IllegalStateException.class,()->nativeRun(c->handling.report(access(c),callbackKey,input,v->{throw new IllegalStateException("OWNED_R2_CALLBACK_ROLLBACK");})));assertEquals(reports,count("linehaul_incident_report"));assertEquals(cases,count("linehaul_incident_case"));assertEquals(events,count("linehaul_incident_case_event"));
        }
    }
    private void exerciseConcurrentCommands()throws Exception{
        UUID reportKey=UUID.randomUUID();
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
            var ready=new java.util.concurrent.CountDownLatch(2);var start=new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<LinehaulIncidentHandling.Result> task=()->{ready.countDown();assertTrue(start.await(5,java.util.concurrent.TimeUnit.SECONDS));return report(reportKey);};
            var a=pool.submit(task);var b=pool.submit(task);assertTrue(ready.await(5,java.util.concurrent.TimeUnit.SECONDS));start.countDown();var x=a.get(25,java.util.concurrent.TimeUnit.SECONDS);var y=b.get(25,java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(x.report(),y.report());assertNotEquals(x.receipt().replayed(),y.receipt().replayed());
            UUID id=x.report().reportId(),key=UUID.randomUUID();
            var readyAck=new java.util.concurrent.CountDownLatch(2);var startAck=new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<LinehaulIncidentHandling.CaseResult> ack=()->{readyAck.countDown();assertTrue(startAck.await(5,java.util.concurrent.TimeUnit.SECONDS));return command(origin,key,id,1,LinehaulIncidentHandling.Action.ACKNOWLEDGE,"Concurrent identical original handling intent");};
            var c=pool.submit(ack);var d=pool.submit(ack);assertTrue(readyAck.await(5,java.util.concurrent.TimeUnit.SECONDS));startAck.countDown();var first=c.get(25,java.util.concurrent.TimeUnit.SECONDS);var replay=d.get(25,java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(first.incidentCase(),replay.incidentCase());assertNotEquals(first.receipt().replayed(),replay.receipt().replayed());assertEquals(2,detail(origin,id).incidentCase().version());
            denied(IDEMPOTENCY_CONFLICT,()->command(origin,key,id,1,LinehaulIncidentHandling.Action.ACKNOWLEDGE,"Changed original handling reason"));
            denied(RESOURCE_NOT_FOUND,()->opsRun(ctx->flow.recoverCommand(ctx,origin,UUID.randomUUID())));
            assertEquals("1",scalar("SELECT count(*) FROM dispatch.station_command_receipt WHERE operation_key='"+key+"'::uuid"));assertEquals("1",scalar("SELECT count(*) FROM dispatch.station_command_audit WHERE operation_key='"+key+"'::uuid"));
        }
    }
    private void revoke(UUID request,WorkforceSiteAssignments.Grant g,JdbcStaffAdministration admin,JdbcWorkforceCommands workforce,JdbcWorkforceSiteAssignments assignments){
        admin.execute(request,staff,c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(staff,g.version(),"REVOKE_SITE",null,g.id(),null,null,null,"Owned r2 currentness criterion"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),g.version());});
    }
    private static void elapsed(Instant expiry)throws InterruptedException{
        long limit=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(12);
        while(!Instant.now().isAfter(expiry)){assertTrue(System.nanoTime()<limit,"OWNED_R2_REAL_EXPIRY_DEADLINE");Thread.sleep(25);}
    }
    private static void sqlFailure(String state,String code,RuntimeException failure){
        boolean found=false;for(Throwable e=failure;e!=null;e=e.getCause())if(e instanceof java.sql.SQLException sql&&state.equals(sql.getSQLState())&&Objects.toString(sql.getMessage(),"").startsWith("ERROR: "+code))found=true;
        assertTrue(found,"OWNING_DEFERRED_"+code+"_REQUIRED");
    }
    private void exerciseExpiredHandleAndPolicy(UUID request,JdbcStaffAdministration admin,JdbcWorkforceCommands workforce,JdbcWorkforceSiteAssignments assignments,List<WorkforceSiteAssignments.Grant> grants,IdentitySessionCommands.AccessGrant courier)throws Exception{
        var original=grants.stream().filter(g->g.siteId().equals(origin)&&g.permission().equals("TRANSFER_INCIDENT_HANDLE")).findFirst().orElseThrow();
        // Genuine revocation invalidates the old Ops admission; no credential/grant rows are edited.
        revoke(request,original,admin,workforce,assignments);grants.remove(original);
        assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->opsRun(c->flow.detail(c,origin,UUID.randomUUID()))).code());
        var pending=report(UUID.randomUUID());UUID reportId=pending.report().reportId();Instant expiry=Instant.now().plusSeconds(8);
        var finite=LinehaulPlanningCommandPostgresCases.grant(source,request,staff,origin,"TRANSFER_INCIDENT_HANDLE",expiry,admin,workforce,assignments);grants.add(finite);
        try(var ops=sessions(IdentitySessionStorage.OPS).loginIdentity(new IdentitySessionCommands.Login(opsLogin,password,UUID.randomUUID()))){
            admissions(courier,ops.access());assertTrue(detail(origin,reportId).allowedActions().contains(LinehaulIncidentHandling.Action.ACKNOWLEDGE));
            UUID key=UUID.randomUUID();boolean[] staged={false},waited={false};
            var failure=assertThrows(RuntimeException.class,()->opsRun(c->{
                var json=tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(Map.of("reportId",reportId,"expectedVersion",1,"reason","Actual finite HANDLE expiration before commit","requestId",c.requestId()));
                var raw=new org.springframework.jdbc.core.JdbcTemplate(source).queryForObject("SELECT CAST(dispatch.linehaul_incident_case_command(?,?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),"TEST",origin,key,"ACKNOWLEDGE",json);
                assertNotNull(raw);assertTrue(raw.contains("ACKNOWLEDGED"));staged[0]=true;try{elapsed(expiry);waited[0]=true;}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}return null;
            }));assertTrue(staged[0]);assertTrue(waited[0]);sqlFailure("42501","AUTHORITY_REQUIRED",failure);
            assertEquals(1,detail(origin,reportId).incidentCase().version());assertEquals(List.of(),detail(origin,reportId).allowedActions());
            assertEquals("0",scalar("SELECT count(*) FROM dispatch.station_command_receipt WHERE operation_key='"+key+"'::uuid"));assertEquals("0",scalar("SELECT count(*) FROM dispatch.station_command_audit WHERE operation_key='"+key+"'::uuid"));
        }
        // Expiration of the explicit policy is independently checked by the SQL completion guard.
        Instant policyExpiry=Instant.now().plusSeconds(3);configure("CUR06_COMPONENT_V1","2 seconds","5 seconds",policyExpiry);UUID key=UUID.randomUUID();long before=count("linehaul_incident_report");boolean[] staged={false},waited={false};
        var failure=assertThrows(RuntimeException.class,()->nativeRun(c->{
            var json=tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(Map.of("protocol","INCIDENT_HANDLING_2","tripId",input.tripId(),"expectedVersion",input.expectedVersion(),"assignmentId",input.assignmentId(),"assignmentVersion",input.assignmentVersion(),"type",input.type(),"reason",input.reason()));
            var raw=new org.springframework.jdbc.core.JdbcTemplate(source).queryForObject("SELECT CAST(dispatch.linehaul_incident_courier_report(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),"TEST",key,c.requestId(),json);
            assertNotNull(raw);assertTrue(raw.contains("LINEHAUL_INCIDENT_REPORT_2"));staged[0]=true;try{elapsed(policyExpiry);waited[0]=true;}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}return null;
        }));assertTrue(staged[0]);assertTrue(waited[0]);sqlFailure("23514","TRANSFER_UNAVAILABLE",failure);assertEquals(before,count("linehaul_incident_report"));
        assertEquals("0",scalar("SELECT count(*) FROM dispatch.station_command_receipt WHERE operation_key='"+key+"'::uuid"));denied(TRANSFER_UNAVAILABLE,()->report(UUID.randomUUID()));
        denied(TRANSFER_UNAVAILABLE,()->nativeRun(c->v1.report(access(c),UUID.randomUUID(),input,LinehaulIncidentReports.View::snapshot)));
    }

}
