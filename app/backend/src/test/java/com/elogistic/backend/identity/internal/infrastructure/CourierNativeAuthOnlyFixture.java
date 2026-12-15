package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.admin.AdminReadContext;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Genuine M0-only Network/IAM/SMTP/Customer fixture. Never creates commercial or physical facts. */
final class CourierNativeAuthOnlyFixture {
    @FunctionalInterface interface Consumer {
        void accept(AdminOnboardingPostgresFixture fixture,UUID driver,String login,String password,Instant originalUntil,CourierNativeIdentityControl control)throws Exception;
    }
    static String read(AdminOnboardingPostgresFixture f,String sql)throws Exception{
        try(var c=f.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+f.database().owner());try(var r=s.executeQuery(sql)){assertTrue(r.next());return r.getString(1);}
        }
    }
    static void emptyBusiness(AdminOnboardingPostgresFixture f)throws Exception{
        for(String table:List.of("orders.pilot_shipment","orders.pilot_parcel","pricing.pilot_quote","finance.pilot_shipping_obligation","dispatch.pilot_custody","dispatch.custody_movement","dispatch.station_manifest","dispatch.linehaul_trip","dispatch.linehaul_incident_report"))
            assertEquals("0",read(f,"SELECT count(*) FROM "+table),"AUTH_ONLY_NO_COMMERCIAL_OR_PHYSICAL_FACTS:"+table);
    }
    static void run(PostgreSQLContainer pg,Consumer consumer)throws Exception{
        boolean fromBrowser = CourierNativeAuthOnlyHttpsRuntime.browserInviteRequested();
        Objects.requireNonNull(consumer);String password=PostgresTestcontainersSupport.password();UUID realm=UUID.randomUUID();
        try(var fixture=new AdminOnboardingPostgresFixture(pg,realm,false)){
            var db=fixture.database();db.flyway("latest").migrate();fixture.staffOperator();
            var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
            try(var pending=fixture.pendingToken(fixture.rootAccount())){byte[] token=pending.token();try{
                new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),token,password,UUID.randomUUID(),UUID.randomUUID());
            }finally{Arrays.fill(token,(byte)0);}}
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned independent M0 Root activation"));
            UUID admin=fixture.admin(Set.of(AdminReadContext.ENTRY,AdminReadContext.NETWORK,AdminReadContext.NETWORK_WRITE),password);
            var policy=new AdminSessionPolicy(source,true,"TEST");
            var system=new IdentitySessions(new JdbcIdentitySessionStore(source,policy),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            UUID origin,destination;
            try(var login=system.loginIdentity(new IdentitySessionCommands.Login(read(fixture,"SELECT username FROM identity.user_account WHERE id='"+admin+"'::uuid"),password,UUID.randomUUID()))){
                var claim=login.access();UUID request=UUID.randomUUID();var requests=requests(claim,request);
                var admission=new JdbcAdminCommandAdmission(source,requests,policy,Clock.systemUTC(),true);var network=new JdbcCarrierNetworkCommands(source,admission,true);Instant starts=Instant.now().plusSeconds(4);
                origin=admission.executeNetwork(request,c->network.createSite(c,UUID.randomUUID(),new CarrierNetworkCommands.SiteInput("AUTH-ORIGIN","STATION",NetworkRegistryPostgresCases.site("Owned M0 origin","SIM-A1","ACTIVE",starts,true)),"Owned independent M0 Site prerequisite")).targetId();
                destination=admission.executeNetwork(request,c->network.createSite(c,UUID.randomUUID(),new CarrierNetworkCommands.SiteInput("AUTH-DEST","HUB",NetworkRegistryPostgresCases.site("Owned M0 destination","SIM-A2","ACTIVE",starts,false)),"Owned independent M0 Site prerequisite")).targetId();
                long limit=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);while(Instant.now().isBefore(starts)){assertTrue(System.nanoTime()<limit);Thread.sleep(25);}
            }
            // The existing actual public enrollment/SMTP verification needs no UI bundle or Booking.
            S003CustomerBrowserRuntime.registerVerifiedOperationsCustomer(source);
            // The Admin browser host must be closed before the Courier-only JAR starts.
            String email = "auth-native-" + UUID.randomUUID() + "@example.invalid";
            String courierPassword = fromBrowser ? PostgresTestcontainersSupport.password() : password;
            UUID invited = fromBrowser
                    ? WorkforceBrowserRuntime.inviteForNative(source, fixture, password, email, courierPassword)
                    : null;
            var roots=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            try(var root=roots.loginIdentity(new IdentitySessionCommands.Login(read(fixture,"SELECT username FROM identity.user_account WHERE id='"+fixture.rootAccount()+"'::uuid"),password,UUID.randomUUID()))){
                UUID request=UUID.randomUUID();var administration=new JdbcStaffAdministration(source,requests(root.access(),request),Clock.systemUTC(),"TEST");
                var workforce=new JdbcWorkforceCommands(source,administration,fixture.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
                UUID driver = fromBrowser ? Objects.requireNonNull(invited)
                        : LinehaulPlanningCommandPostgresCases.invite(fixture,source,password,email,request,workforce);
                var grants=new ArrayList<WorkforceSiteAssignments.Grant>();Instant originalUntil=Instant.now().plusSeconds(900).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                try{
                    // Exactly the original two-site M0/incident prerequisite profile. No task/Trip is fabricated.
                    for(UUID site:List.of(origin,destination))for(String permission:List.of("SITE_READ","LINEHAUL_TRIP_READ","LINEHAUL_INCIDENT_REPORT"))
                        grants.add(LinehaulPlanningCommandPostgresCases.grant(source,request,driver,site,permission,originalUntil,administration,workforce,assignments));
                    var selected=grants.stream().filter(g->g.siteId().equals(origin)&&g.permission().equals("LINEHAUL_INCIDENT_REPORT")).findFirst().orElseThrow();
                    emptyBusiness(fixture);
                    try(var control=CourierNativeIdentityControl.owned(fixture,driver,selected.id(),originalUntil,()->{
                        UUID key=UUID.randomUUID();revoke(request,driver,selected,administration,workforce,assignments,key);return key;
                    })){
                        var before=control.snapshot();assertEquals(6,before.grants().size());assertTrue(before.grants().stream().allMatch(g->g.state().equals("ACTIVE")));assertEquals("COURIER",before.principalPurpose());
                        consumer.accept(fixture,driver,email,courierPassword,originalUntil,control);emptyBusiness(fixture);
                    }
                }finally{
                    Throwable failure=null;
                    for(var grant:grants)try{
                        String state=read(fixture,"SELECT state FROM dispatch.operational_site_assignment WHERE id='"+grant.id()+"'::uuid");
                        if("REVOKED".equals(state))verifyPriorRevoke(fixture,grant,grants);
                        else revoke(request,driver,grant,administration,workforce,assignments,UUID.randomUUID());
                    }catch(Throwable e){if(failure==null)failure=e;else failure.addSuppressed(e);}
                    if(failure instanceof Exception e)throw e;if(failure instanceof Error e)throw e;
                    assertEquals("0",read(fixture,"SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id='"+driver+"'::uuid AND state='ACTIVE'"));
                    assertEquals("0",read(fixture,"SELECT count(*) FROM identity.auth_session WHERE account_id='"+driver+"'::uuid AND audience='COURIER' AND revoked_at IS NULL"));
                    assertEquals("0",read(fixture,"SELECT count(*) FROM identity.refresh_token r JOIN identity.auth_session s ON s.id=r.session_id WHERE s.account_id='"+driver+"'::uuid AND s.audience='COURIER' AND r.revoked_at IS NULL"));
                    emptyBusiness(fixture);
                }
            }
        }
    }
    private static CurrentSessionAdmission requests(IdentitySessionCommands.AccessGrant claim,UUID request){return(op,id)->{
        if(op!=CurrentSessionAdmission.Operation.CURRENT_SESSION||!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
        return new CurrentSessionAdmission.Context(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt());
    };}
    private static void revoke(UUID request,UUID driver,WorkforceSiteAssignments.Grant grant,JdbcStaffAdministration admin,JdbcWorkforceCommands workforce,JdbcWorkforceSiteAssignments assignments,UUID key){
        admin.execute(request,driver,c->{var plan=workforce.prepareScope(c,key,new WorkforceCommands.ScopeMutation(driver,grant.version(),"REVOKE_SITE",null,grant.id(),null,null,null,"Owned M0 finite scope cleanup or criterion"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),grant.version());});
    }
    private static void verifyPriorRevoke(AdminOnboardingPostgresFixture f,WorkforceSiteAssignments.Grant grant,List<WorkforceSiteAssignments.Grant> originals)throws Exception{
        // Cleanup remains valid after the consumer expires/fails: use only its owned immutable identifiers.
        assertEquals(originals.stream().filter(g->g.permission().equals("LINEHAUL_INCIDENT_REPORT")).findFirst().orElseThrow().id(),grant.id(),"Only the original bounded revoker can act before cleanup");
        try(var c=f.database().migrationConnection()){
            c.setAutoCommit(false);try(var s=c.createStatement()){s.execute("SET LOCAL ROLE "+f.database().owner());}
            try(var q=c.prepareStatement("SELECT state,version,effective_from,effective_to FROM dispatch.operational_site_assignment WHERE id=? AND account_id=? AND site_id=? AND permission=?")){
                q.setObject(1,grant.id());q.setObject(2,grant.accountId());q.setObject(3,grant.siteId());q.setString(4,grant.permission());try(var r=q.executeQuery()){assertTrue(r.next());assertEquals("REVOKED",r.getString(1));assertEquals(grant.version()+1,r.getLong(2));assertEquals(grant.effectiveFrom(),r.getTimestamp(3).toInstant());assertEquals(grant.effectiveTo(),r.getTimestamp(4).toInstant());assertFalse(r.next());}
            }
            try(var s=c.createStatement()){s.execute("SET LOCAL ROLE dispatch_network_writer");}
            try(var q=c.prepareStatement("SELECT count(*) FROM dispatch.workforce_assignment_receipt WHERE assignment_id=? AND target_id=? AND operation='REVOKE_SITE' AND result_version=?")){
                q.setObject(1,grant.id());q.setObject(2,grant.accountId());q.setLong(3,grant.version()+1);try(var r=q.executeQuery()){assertTrue(r.next());assertEquals(1,r.getInt(1));}
            }c.commit();
        }
    }
}
