package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Exact accepted f92 Source/Test preparation. Genuine business fixture, same Main JAR/Native/Web/PG. */
public final class LinehaulIncidentHandlingNativeHttpsRuntime {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private LinehaulIncidentHandlingNativeHttpsRuntime(){}
    private static String read(AdminOnboardingPostgresFixture f,String sql)throws Exception{return CourierNativeAuthOnlyFixture.read(f,sql);}
    private static Map<String,String> physical(AdminOnboardingPostgresFixture f)throws Exception{
        var out=new TreeMap<String,String>();
        for(String table:List.of("pricing.pilot_quote","orders.pilot_shipment","orders.pilot_parcel","orders.pilot_tracking_event","orders.pilot_parcel_event","finance.pilot_shipping_obligation","dispatch.pilot_custody","dispatch.custody_movement","dispatch.station_manifest","dispatch.station_manifest_revision","dispatch.station_manifest_item","dispatch.station_manifest_seal","dispatch.linehaul_trip","dispatch.linehaul_trip_revision","dispatch.linehaul_trip_assignment","dispatch.linehaul_manifest_allocation","dispatch.linehaul_transport_event","dispatch.linehaul_receiving_receipt"))
            out.put(table,read(f,"SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+table+" t"));
        return out;
    }
    private static void withAuthority(AdminOnboardingPostgresFixture f,UUID trip,UUID driver,String login,String password,Instant originalUntil,
        UUID staff,UUID origin,String opsLogin,String originCode,CourierNativeIdentityControl identity,CourierNativeHttpsPreparation prepared,LinehaulIncidentNativeHttpsHost.Consumer consumer)throws Exception{
        assertTrue(Instant.now().isBefore(originalUntil));var before=physical(f);
        UUID destination=UUID.fromString(read(f,"SELECT destination_site_id FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"));
        var db=f.database();var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
        var system=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        var grants=new ArrayList<WorkforceSiteAssignments.Grant>();
        try(var root=system.loginIdentity(new IdentitySessionCommands.Login(read(f,"SELECT username FROM identity.user_account WHERE id='"+f.rootAccount()+"'::uuid"),password,UUID.randomUUID()))){
            var claim=root.access();UUID request=UUID.randomUUID();CurrentSessionAdmission requests=(operation,id)->{
                assertEquals(CurrentSessionAdmission.Operation.CURRENT_SESSION,operation);assertEquals(request,id);
                return new CurrentSessionAdmission.Context(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt());
            };
            var admin=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");var workforce=new JdbcWorkforceCommands(source,admin,f.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
            try{
                assertEquals("0",read(f,"SELECT count(*) FROM dispatch.linehaul_incident_policy"),"No inherited or silently replaced handling policy");
                try(var c=db.migrationConnection();var s=c.createStatement()){
                    c.setAutoCommit(false);s.execute("SET LOCAL ROLE "+db.owner());s.execute("SET LOCAL argopost.operator_environment='TEST'");
                    try(var q=c.prepareStatement("SELECT dispatch.configure_local_incident_policy('TEST',0,'CUR06_LOCAL_V1',INTERVAL '15 minutes',INTERVAL '120 minutes','ACTIVE',?)")){
                        q.setTimestamp(1,java.sql.Timestamp.from(originalUntil));assertTrue(q.executeQuery().next());
                    }c.commit();
                }
                for(UUID site:List.of(origin,destination))for(String permission:List.of("SITE_READ","TRANSFER_INCIDENT_READ","TRANSFER_INCIDENT_HANDLE")){
                    long active=Long.parseLong(read(f,"SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id='"+staff+"'::uuid AND site_id='"+site+"'::uuid AND permission='"+permission+"' AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp()"));
                    assertTrue(active<=1);if(active==0)grants.add(LinehaulPlanningCommandPostgresCases.grant(source,request,staff,site,permission,originalUntil,admin,workforce,assignments));
                }
                LinehaulIncidentNativeHttpsRuntime.withHost(f,trip,driver,login,password,originalUntil,prepared,consumer,staff,origin,opsLogin,originCode,identity,true);
                assertEquals(before,physical(f),"Incident handling must not mutate physical or commercial facts");
                long reports=Long.parseLong(read(f,"SELECT count(*) FROM dispatch.linehaul_incident_report"));assertTrue(reports>0);
                assertEquals(reports,Long.parseLong(read(f,"SELECT count(*) FROM dispatch.linehaul_incident_case WHERE state='RESOLVED' AND version=5")));
                assertEquals(reports*5,Long.parseLong(read(f,"SELECT count(*) FROM dispatch.linehaul_incident_case_event")));
                assertEquals(reports*4,Long.parseLong(read(f,"SELECT count(*) FROM dispatch.station_command_receipt WHERE operation='LINEHAUL_INCIDENT_HANDLE'")));
                assertEquals(reports*4,Long.parseLong(read(f,"SELECT count(*) FROM dispatch.station_command_audit WHERE operation='LINEHAUL_INCIDENT_HANDLE'")));
            }finally{
                Throwable failure=null;
                for(var grant:grants)try{admin.execute(request,staff,c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(staff,grant.version(),"REVOKE_SITE",null,grant.id(),null,null,null,"Owned r2 original finite scope cleanup"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),grant.version());});}catch(Throwable e){if(failure==null)failure=e;else failure.addSuppressed(e);}
                if(failure instanceof Exception e)throw e;if(failure instanceof Error e)throw e;
            }
        }
    }
    private static HttpResponse<String> call(HttpClient client,String origin,String method,String path,Object body,String token,Long version,UUID key)throws Exception{
        var r=HttpRequest.newBuilder(URI.create(origin+path)).timeout(Duration.ofSeconds(10));if(token!=null)r.header("Authorization","Bearer "+token);
        if(version!=null)r.header("If-Match","\"i"+version+"\"");if(key!=null)r.header("Idempotency-Key",key.toString());if(body!=null)r.header("Content-Type","application/json");
        var reply=client.send(r.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals("no-store",reply.headers().firstValue("Cache-Control").orElse(""));assertTrue(reply.headers().allValues("Set-Cookie").isEmpty());return reply;
    }
    private record Session(String access,String refresh){@Override public String toString(){return "HandlingTestSession[redacted]";}}
    private static Session login(HttpClient c,LinehaulIncidentNativeHttpsHost host)throws Exception{
        assertTrue(host.incidentHandling());var credential=host.credentials();var reply=call(c,host.origin().toString(),"POST","/api/v1/courier-auth/login",Map.of("email",credential.login(),"password",credential.password()),null,null,null);assertEquals(200,reply.statusCode());var j=JSON.readTree(reply.body());
        var session=new Session(j.get("accessToken").asString(),j.get("refreshToken").asString());Path registry=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY")),"native-http-secrets.txt");
        Files.writeString(registry,session.access()+"\n"+session.refresh()+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND,LinkOption.NOFOLLOW_LINKS);return session;
    }
    private static void logout(HttpClient c,LinehaulIncidentNativeHttpsHost host,Session s)throws Exception{
        assertEquals(204,call(c,host.origin().toString(),"POST","/api/v1/courier-auth/logout",Map.of("refreshToken",s.refresh()),null,null,null).statusCode());
        assertEquals(401,call(c,host.origin().toString(),"GET","/api/v1/courier-auth/me",null,s.access(),null,null).statusCode());
    }
    private static LinehaulIncidentHandling.Report verifyHttp(LinehaulIncidentNativeHttpsHost host)throws Exception{
        assertTrue(host.incidentHandling());String origin=host.origin().toString();var t=host.context();
        try(var client=HttpClient.newBuilder().sslContext(host.tls()).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()){
            var session=login(client,host);try{
                String path="/api/v1/courier/trips/"+t.tripId()+"/incidents";UUID key=UUID.randomUUID();
                var body=Map.of("assignmentId",t.assignmentId(),"assignmentVersion",t.assignmentVersion(),"type","INCIDENT","reason","Synthetic Source/Test handling declaration; no physical incident attestation");
                var written=call(client,origin,"POST",path+"?view=INCIDENT_HANDLING_2",body,session.access(),t.tripVersion(),key);assertEquals(201,written.statusCode(),"GENUINE_FULL_MAIN_JAR_V2_REPORT");var result=JSON.readValue(written.body(),LinehaulIncidentHandling.Result.class);
                assertEquals("LINEHAUL_INCIDENT_REPORT_2",result.report().schemaVersion());assertEquals(t.tripId(),result.report().tripId());assertNotNull(result.report().handlingAtReport());assertEquals(LinehaulIncidentHandling.Profile.CUR06_LOCAL_V1,result.report().handlingAtReport().policyProfile());
                var recovered=call(client,origin,"GET","/api/v1/courier/incident-commands/"+key+"?view=INCIDENT_HANDLING_2",null,session.access(),null,null);assertEquals(200,recovered.statusCode());var replay=JSON.readValue(recovered.body(),LinehaulIncidentHandling.Result.class);assertEquals(result.report(),replay.report());assertEquals(result.receipt().operationId(),replay.receipt().operationId());assertTrue(replay.receipt().replayed());
                assertEquals(503,call(client,origin,"GET",path,null,session.access(),null,null).statusCode(),"Legacy history cannot coerce v2 into v1");
                assertEquals(503,call(client,origin,"POST",path,body,session.access(),t.tripVersion(),UUID.randomUUID()).statusCode(),"Legacy fresh report cannot bypass active handling");
                return result.report();
            }finally{logout(client,host,session);}
        }
    }
    static List<LinehaulIncidentHandling.Report> currentReports(LinehaulIncidentNativeHttpsHost host,List<UUID> expected)throws Exception{
        try(var client=HttpClient.newBuilder().sslContext(host.tls()).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()){
            var session=login(client,host);try{
                var reply=call(client,host.origin().toString(),"GET","/api/v1/courier/trips/"+host.context().tripId()+"/incidents?view=INCIDENT_HANDLING_2",null,session.access(),null,null);assertEquals(200,reply.statusCode());
                var page=JSON.readValue(reply.body(),LinehaulIncidentHandling.History.class);assertEquals(expected.size(),page.total());assertNull(page.nextAfterSequence());assertEquals(new HashSet<>(expected),page.items().stream().map(LinehaulIncidentHandling.Report::reportId).collect(java.util.stream.Collectors.toSet()));return page.items();
            }finally{logout(client,host,session);}
        }
    }
    static void verifyFinalHttp(LinehaulIncidentNativeHttpsHost host,List<LinehaulIncidentHandling.Report> original)throws Exception{
        assertEquals(original,currentReports(host,original.stream().map(LinehaulIncidentHandling.Report::reportId).toList()),"Original Driver reports and policy/deadline snapshots stay immutable after Ops commands");
        try(var client=HttpClient.newBuilder().sslContext(host.tls()).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()){
            var session=login(client,host);try{for(var report:original){
                var reply=call(client,host.origin().toString(),"GET","/api/v1/courier/trips/"+report.tripId()+"/incidents/"+report.reportId()+"/handling?view=INCIDENT_HANDLING_2",null,session.access(),null,null);assertEquals(200,reply.statusCode());
                assertEquals(Set.of("schemaVersion","reportId","caseId","policyVersion","state","version","ackDueAt","resolutionDueAt","firstAcknowledgedAt","updatedAt"),JSON.readTree(reply.body()).propertyNames(),"No Ops reason/actor/queue leaks to Driver");
                var status=JSON.readValue(reply.body(),LinehaulIncidentHandling.OwnStatus.class);assertEquals(LinehaulIncidentHandling.State.RESOLVED,status.state());assertEquals(5,status.version());assertEquals(report.handlingAtReport().caseId(),status.caseId());assertEquals(report.handlingAtReport().ackDueAt(),status.ackDueAt());assertEquals(report.handlingAtReport().resolutionDueAt(),status.resolutionDueAt());assertNotNull(status.firstAcknowledgedAt());
            }}finally{logout(client,host,session);}
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=1||!Boolean.getBoolean("test.pod.full-application"))throw new IllegalArgumentException("Full packaged JAR and verify or owning Consumer class required");
        assertTrue(Files.isRegularFile(Path.of("pom.xml"))&&Files.isDirectory(Path.of("src/main/java/com/elogistic/backend")),"EXACT_BACKEND_WORKING_DIRECTORY_REQUIRED");assertTrue(Files.isRegularFile(Path.of(Objects.requireNonNull(System.getProperty("test.pod.full-application-jar")))));
        boolean verification="verify".equals(args[0]);if(!verification&&System.getProperty("test.pod.native-host-prepared","").isBlank())throw new IllegalArgumentException("External Native requires PREPARED artifact binding before cohort creation");
        var afterObserved=new java.util.concurrent.atomic.AtomicBoolean();
        LinehaulIncidentNativeHttpsHost.Consumer consumer;if(verification)consumer=new LinehaulIncidentNativeHttpsHost.Consumer(){
            private LinehaulIncidentHandling.Report original;
            public void accept(LinehaulIncidentNativeHttpsHost host)throws Exception{original=verifyHttp(host);}
            public void afterHandling(LinehaulIncidentNativeHttpsHost host)throws Exception{
                host.requireCurrent();assertNotNull(original);verifyFinalHttp(host,List.of(original));afterObserved.set(true);
                System.out.println("HANDLING_V2_OWNING_CONSUMER_AFTER_WEB_CURRENT_STATUS_PASS");
            }
        };
        else{if(!args[0].startsWith("com.elogistic.backend.identity.internal.infrastructure."))throw new IllegalArgumentException("Owning test Consumer required");consumer=(LinehaulIncidentNativeHttpsHost.Consumer)Class.forName(args[0]).getDeclaredConstructor().newInstance();}
        try(var prepared=CourierNativeHttpsPreparation.forRun()){
            IdentityGrantApplicationTests.withLinehaulIncidentNativeHost((f,t,d,l,p,u,s,o,ol,oc,identity)->withAuthority(f,t,d,l,p,u,s,o,ol,oc,identity,prepared,consumer));
        }
        if(verification)assertTrue(afterObserved.get(),"OWNING_NATIVE_FOLLOWUP_MUST_EXECUTE_BEFORE_HOST_CLOSE");
        System.out.println(verification?"HANDLING_V2_FULL_MAIN_JAR_HTTPS_OPS_WEB_PG_PASS_NOT_INSTALLED_NATIVE":"HANDLING_V2_NATIVE_CONSUMER_OPS_WEB_PG_VERIFIED");
    }
}
