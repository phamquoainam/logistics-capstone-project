package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.dispatch.api.CarrierNetworkCommands;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCarrierNetworkCommands;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcWorkforceSiteAssignments;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Forward fragment only on disposable PG. Not shared-target or native HTTP acceptance. */
final class AssignmentPermissionCompatibilityPostgresCases {
    private final PostgreSQLContainer container;
    AssignmentPermissionCompatibilityPostgresCases(PostgreSQLContainer container){this.container=container;}
    private static UUID activate(DataSource source,AdminOnboardingPostgresFixture fixture,JdbcWorkforceCommands commands,UUID request,String email,String password,WorkforceCommands.Purpose purpose)throws Exception{
        UUID account=commands.invite(request,UUID.randomUUID(),new WorkforceCommands.Invitation("Synthetic assignment Staff",email,purpose,"Owned compatibility verification")).targetId();
        var policy=new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2));
        var outbox=purpose==WorkforceCommands.Purpose.COURIER?JdbcInvitationOutbox.courier(source,fixture.protection(),policy,Clock.systemUTC()):JdbcInvitationOutbox.operations(source,fixture.protection(),policy,Clock.systemUTC());
        var lease=outbox.claim().orElseThrow();byte[] token;UUID proof;
        try(var message=outbox.open(lease)){token=message.token().clone();proof=message.proofId();}outbox.complete(lease,JdbcInvitationOutbox.Outcome.SENT);
        try{var activation=purpose==WorkforceCommands.Purpose.COURIER?JdbcStaffInvitationActivation.courier(source,fixture.protection(),Clock.systemUTC()):new JdbcStaffInvitationActivation(source,fixture.protection(),Clock.systemUTC(),true);
            activation.accept(proof,token,password,UUID.randomUUID(),UUID.randomUUID());
        }finally{Arrays.fill(token,(byte)0);}return account;
    }
    private static String snapshot(AdminOnboardingPostgresFixture fixture,UUID account,String environment)throws Exception{
        // Existing Dispatch owner, NOT runtime/public directory access. The real
        // assignment SECURITY DEFINER wrapper remains the owning integrator's work.
        try(var connection=fixture.database().migrationConnection();var q=connection.createStatement()){
            q.execute("SET ROLE "+fixture.database().owner());
            try(var statement=connection.prepareStatement("SELECT identity.linehaul_driver_snapshot(?,?)::text")){
                statement.setObject(1,account);statement.setString(2,environment);try(var row=statement.executeQuery()){assertTrue(row.next());return row.getString(1);}
            }
        }
    }
    private static UUID receivingSite(AdminOnboardingPostgresFixture fixture,DataSource source,String password)throws Exception{
        UUID actor=fixture.admin(Set.of(AdminReadContext.ENTRY,AdminReadContext.NETWORK,AdminReadContext.NETWORK_WRITE),password);
        var policy=new AdminSessionPolicy(source,true,"TEST");var sessions=new IdentitySessions(new JdbcIdentitySessionStore(source,policy),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        String username=new JdbcTemplate(source).queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,actor);
        try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
            var a=login.access();UUID request=UUID.randomUUID();CurrentSessionAdmission requests=(operation,id)->{if(operation!=CurrentSessionAdmission.Operation.CURRENT_SESSION||!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return new CurrentSessionAdmission.Context(a.sessionId(),a.accountId(),a.authVersion(),a.issuedAt(),a.expiresAt());};
            var authority=new JdbcAdminCommandAdmission(source,requests,policy,Clock.systemUTC(),true);var registry=new JdbcCarrierNetworkCommands(source,authority,true);
            Instant start=Instant.now().plusSeconds(1);var configuration=new CarrierNetworkCommands.SiteConfiguration("Synthetic receiving Station","Synthetic Site","SIM-A1",new java.math.BigDecimal("10.8"),new java.math.BigDecimal("106.7"),"Asia/Ho_Chi_Minh",Map.of(),List.of("SITE_READ","LINEHAUL_RECEIVING"),"ACTIVE",start,null);
            UUID id=authority.executeNetwork(request,c->registry.createSite(c,UUID.randomUUID(),new CarrierNetworkCommands.SiteInput("M4-ASSIGNMENT-DEST","STATION",configuration),"Owned assignment Site prerequisite")).targetId();
            while(Instant.now().isBefore(start))Thread.sleep(20);return id;
        }
    }
    void forwardCatalogPurposeAndExistingIdentityTruth()throws Exception{
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var fixture=new AdminOnboardingPostgresFixture(container,realm,false)){
            var db=fixture.database();db.flyway("latest",realm).migrate();fixture.staffOperator();
            DataSource source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);
            try(var pending=fixture.pendingToken(fixture.rootAccount())){byte[] raw=pending.token();try{new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned assignment compatibility"));
            var history=Arrays.stream(db.flyway("latest",realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
            String beforeAcl=jdbc.queryForObject("SELECT proacl::text FROM pg_proc WHERE oid='identity.prepare_workforce_site_change(uuid,uuid,bigint,uuid,text,uuid,jsonb)'::regprocedure",String.class);
            String sql=Files.readString(Path.of("../../contracts/identity-access/assignment-native-permissions.sql")).replace("${runtimeRole}",db.runtime());
            try(var connection=db.migrationConnection();var q=connection.createStatement()){
                connection.setAutoCommit(false);q.execute("SET LOCAL ROLE "+db.owner());q.execute(sql);connection.commit();
            }
            assertEquals(history,Arrays.stream(db.flyway("latest",realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
            assertTrue(db.flyway("latest",realm).validateWithResult().validationSuccessful);
            assertEquals(beforeAcl,jdbc.queryForObject("SELECT proacl::text FROM pg_proc WHERE oid='identity.prepare_workforce_site_change(uuid,uuid,bigint,uuid,text,uuid,jsonb)'::regprocedure",String.class));
            assertFalse(jdbc.queryForObject("SELECT has_function_privilege(current_user,'identity.linehaul_driver_snapshot(uuid,text)','EXECUTE') OR pg_has_role(current_user,'identity_staff_writer','MEMBER') OR pg_has_role(current_user,'dispatch_network_writer','MEMBER')",Boolean.class));
            assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.queryForObject("SELECT identity.linehaul_driver_snapshot(?,'TEST')::text",String.class,UUID.randomUUID()));
            UUID intakeOnly=WorkforceSiteScopePostgresCases.site(fixture.operationsTestOperator());
            var sessions=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            String rootName=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,fixture.rootAccount());
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(rootName,password,UUID.randomUUID()))){
                var claim=login.access();UUID request=UUID.randomUUID();
                CurrentSessionAdmission requests=(o,id)->{if(!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return new CurrentSessionAdmission.Context(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt());};
                var administration=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");var commands=new JdbcWorkforceCommands(source,administration,fixture.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
                UUID ops=activate(source,fixture,commands,request,"assignment-ops@example.invalid",password,WorkforceCommands.Purpose.OPERATIONS);
                UUID courier=activate(source,fixture,commands,request,"assignment-courier@example.invalid",password,WorkforceCommands.Purpose.COURIER);
                Instant until=Instant.now().plusSeconds(3600);
                // Catalog alone cannot bypass the existing receiving-capable Site gate.
                assertThrows(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Failure.class,()->LinehaulPlanningCommandPostgresCases.grant(source,request,ops,intakeOnly,"DELIVERY_ASSIGNMENT_WRITE",until,administration,commands,assignments));
                assertEquals(2,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,ops));
                // Upgrade the test Site via the genuine Network producer, never direct DML.
                UUID site=receivingSite(fixture,source,password);
                for(String permission:List.of("SITE_READ","RECEIVING_READ","RECEIVING_CONFIRM","DELIVERY_ELIGIBILITY_READ","DELIVERY_ASSIGNMENT_READ","DELIVERY_ASSIGNMENT_WRITE"))
                    assertEquals(permission,LinehaulPlanningCommandPostgresCases.grant(source,request,ops,site,permission,until,administration,commands,assignments).permission());
                var courierRead=LinehaulPlanningCommandPostgresCases.grant(source,request,courier,site,"DELIVERY_ASSIGNMENT_READ",until,administration,commands,assignments);
                var failure=assertThrows(StaffAdministration.Failure.class,()->LinehaulPlanningCommandPostgresCases.grant(source,request,courier,site,"DELIVERY_ASSIGNMENT_WRITE",until,administration,commands,assignments));
                assertEquals(StaffAdministration.Code.INVALID_ACCOUNT_STATE,failure.code());
                assertEquals(3,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,courier));
                var fact=tools.jackson.databind.json.JsonMapper.builder().build().readValue(snapshot(fixture,courier,"TEST"),Map.class);
                assertEquals(Set.of("accountId","displayName","securityVersion","principalVersion"),fact.keySet());assertEquals(courier.toString(),fact.get("accountId"));assertEquals(3,((Number)fact.get("securityVersion")).intValue());
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id=? AND permission LIKE 'LINEHAUL_%'",Integer.class,courier));
                assertNull(snapshot(fixture,courier,"LOCAL"));assertNull(snapshot(fixture,courier,"PRODUCTION"));assertNull(snapshot(fixture,ops,"TEST"));assertNull(snapshot(fixture,UUID.randomUUID(),"TEST"));
                var opsSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
                // Actual native admission retains the population lock until commit.
                try(var nativeLogin=opsSessions.loginIdentity(new IdentitySessionCommands.Login("assignment-ops@example.invalid",password,UUID.randomUUID()));var pool=Executors.newSingleThreadExecutor()){
                    var admission=StationSortingCommandPostgresCases.admission(source,nativeLogin.access());var attempted=new CountDownLatch(1);var finished=new CountDownLatch(1);
                    var pending=new java.util.concurrent.atomic.AtomicReference<Future<?>>();
                    admission.execute("scoped-issued-ops",UUID.randomUUID(),context->{
                        pending.set(pool.submit(()->{attempted.countDown();try{commands.state(request,UUID.randomUUID(),new WorkforceCommands.StateChange(courier,3,"DISABLED","Owned currentness verification"));}finally{finished.countDown();}}));
                        try{
                            assertTrue(attempted.await(5,TimeUnit.SECONDS));long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                            while(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM pg_locks WHERE locktype='advisory' AND NOT granted AND database=(SELECT oid FROM pg_database WHERE datname=current_database()) AND classid=(5279420865908921433::BIGINT >> 32)::OID AND objid=(5279420865908921433::BIGINT & 4294967295)::OID AND objsubid=1)",Boolean.class))){
                                assertTrue(System.nanoTime()<deadline,"DISABLE_MUST_ACTUALLY_WAIT_ON_IDENTITY_POPULATION_LOCK");Thread.sleep(20);
                            }
                            assertEquals(1,finished.getCount());
                        }catch(InterruptedException e){throw new IllegalStateException(e);}
                        admission.requireCurrent(context);return context.actor().accountId();
                    });
                    pending.get().get(10,TimeUnit.SECONDS);assertNull(snapshot(fixture,courier,"TEST"));
                }
                // Revoke remains valid for a disabled subject; no WRITE was ever issued.
                administration.execute(request,courier,c->{var plan=commands.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(courier,1,"REVOKE_SITE",null,courierRead.id(),null,null,null,"Owned cleanup"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),1);});
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id=? AND permission LIKE 'DELIVERY_ASSIGNMENT_%' AND state='ACTIVE'",Integer.class,courier));
            }
        }
    }
}
