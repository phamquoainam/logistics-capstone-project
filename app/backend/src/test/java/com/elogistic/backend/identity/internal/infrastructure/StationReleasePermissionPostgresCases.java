package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcWorkforceSiteAssignments;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Real runtime Workforce commands on disposable PG; no target/custody writer. */
final class StationReleasePermissionPostgresCases {
    static void verify(PostgreSQLContainer container)throws Exception {
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var fixture=new AdminOnboardingPostgresFixture(container,realm,false)) {
            var db=fixture.database();// Historical component compatibility: apply both accepted fragments once on V72.
            db.flyway("72",realm).migrate();fixture.staffOperator();
            DataSource source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);
            try(var pending=fixture.pendingToken(fixture.rootAccount())) {
                byte[] raw=pending.token();try { new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID()); }
                finally { Arrays.fill(raw,(byte)0); }
            }
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned release compatibility"));
            var history=Arrays.stream(db.flyway("72",realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
            String inventory="SELECT coalesce(jsonb_agg(to_jsonb(v) ORDER BY kind,object_id)::text,'[]') FROM ("
                +"SELECT 'r' kind,c.oid object_id,c.relowner owner,coalesce(c.relacl::text,'') acl FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname IN('identity','dispatch','orders') "
                +"UNION ALL SELECT 'f',p.oid,p.proowner,coalesce(p.proacl::text,'') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('identity','dispatch','orders'))v";
            String before=jdbc.queryForObject(inventory,String.class);
            String sql=Files.readString(Path.of("../../contracts/identity-access/station-release-native-permissions.sql")).replace("${runtimeRole}",db.runtime());
            try(var connection=db.migrationConnection();var q=connection.createStatement()) {
                connection.setAutoCommit(false);q.execute("SET LOCAL ROLE "+db.owner());q.execute(sql);connection.commit();
            }
            assertEquals(before,jdbc.queryForObject(inventory,String.class));
            assertEquals(history,Arrays.stream(db.flyway("72",realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
            assertTrue(db.flyway("72",realm).validateWithResult().validationSuccessful);
            assertFalse(jdbc.queryForObject("SELECT has_function_privilege(current_user,'identity.linehaul_driver_snapshot(uuid,text)','EXECUTE') OR pg_has_role(current_user,'identity_staff_writer','MEMBER') OR pg_has_role(current_user,'dispatch_network_writer','MEMBER')",Boolean.class));
            var sessions=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            String rootName=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,fixture.rootAccount());
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(rootName,password,UUID.randomUUID()))) {
                var claim=login.access();UUID request=UUID.randomUUID();
                CurrentSessionAdmission requests=(o,id)-> { if(!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return new CurrentSessionAdmission.Context(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt()); };
                var admin=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");
                var workforce=new JdbcWorkforceCommands(source,admin,fixture.protection());var grants=new JdbcWorkforceSiteAssignments(source);
                UUID ops=AssignmentPermissionCompatibilityPostgresCases.activate(source,fixture,workforce,request,"release-ops@example.invalid",password,WorkforceCommands.Purpose.OPERATIONS);
                UUID courier=AssignmentPermissionCompatibilityPostgresCases.activate(source,fixture,workforce,request,"release-courier@example.invalid",password,WorkforceCommands.Purpose.COURIER);
                UUID intakeOnly=WorkforceSiteScopePostgresCases.site(fixture.operationsTestOperator());
                Instant until=Instant.now().plusSeconds(600);
                assertThrows(WorkforceSiteAssignments.Failure.class,()->LinehaulPlanningCommandPostgresCases.grant(source,request,ops,intakeOnly,"DELIVERY_RELEASE",until,admin,workforce,grants));
                assertThrows(WorkforceSiteAssignments.Failure.class,()->LinehaulPlanningCommandPostgresCases.grant(source,request,courier,intakeOnly,"DELIVERY_LOAD_CONFIRM",until,admin,workforce,grants));
                assertEquals(2,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,ops));
                assertEquals(2,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,courier));
                UUID site=AssignmentPermissionCompatibilityPostgresCases.receivingSite(fixture,source,password);
                for(UUID account:List.of(ops,courier))for(String permission:List.of("SITE_READ","DELIVERY_ASSIGNMENT_READ"))
                    LinehaulPlanningCommandPostgresCases.grant(source,request,account,site,permission,until,admin,workforce,grants);
                var release=LinehaulPlanningCommandPostgresCases.grant(source,request,ops,site,"DELIVERY_RELEASE",until,admin,workforce,grants);
                var confirm=LinehaulPlanningCommandPostgresCases.grant(source,request,courier,site,"DELIVERY_LOAD_CONFIRM",until,admin,workforce,grants);
                assertEquals("DELIVERY_RELEASE",release.permission());assertEquals("DELIVERY_LOAD_CONFIRM",confirm.permission());
                for(var wrong:List.of(new Object[]{ops,"DELIVERY_LOAD_CONFIRM"},new Object[]{courier,"DELIVERY_RELEASE"})) {
                    var failure=assertThrows(StaffAdministration.Failure.class,()->LinehaulPlanningCommandPostgresCases.grant(source,request,(UUID)wrong[0],site,(String)wrong[1],until,admin,workforce,grants));
                    assertEquals(StaffAdministration.Code.INVALID_ACCOUNT_STATE,failure.code());
                }
                assertEquals(5,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,ops));
                assertEquals(5,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,courier));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id=? AND permission='DELIVERY_RELEASE'",Integer.class,courier));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id=? AND permission='DELIVERY_LOAD_CONFIRM'",Integer.class,ops));
                for(var grant:List.of(release,confirm))admin.execute(request,grant.accountId(),c->{
                    var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(grant.accountId(),1,"REVOKE_SITE",null,grant.id(),null,null,null,"Owned release permission cleanup"));
                    return grants.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),1);
                });
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment WHERE permission IN('DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM') AND state='ACTIVE'",Integer.class));
                // Apply only the separately accepted one-action completion delta.
                String baseline=jdbc.queryForObject(inventory,String.class);
                try(var connection=db.migrationConnection();var q=connection.createStatement()){
                    connection.setAutoCommit(false);q.execute("SET LOCAL ROLE "+db.owner());
                    q.execute(Files.readString(Path.of("../../contracts/identity-access/delivery-confirm-native-permission.sql")).replace("${runtimeRole}",db.runtime()));connection.commit();
                }
                assertEquals(baseline,jdbc.queryForObject(inventory,String.class));
                var wrongPurpose=assertThrows(StaffAdministration.Failure.class,()->LinehaulPlanningCommandPostgresCases.grant(source,request,ops,site,"DELIVERY_CONFIRM",until,admin,workforce,grants));
                assertEquals(StaffAdministration.Code.INVALID_ACCOUNT_STATE,wrongPurpose.code());
                assertThrows(WorkforceSiteAssignments.Failure.class,()->LinehaulPlanningCommandPostgresCases.grant(source,request,courier,intakeOnly,"DELIVERY_CONFIRM",until,admin,workforce,grants));
                var delivered=LinehaulPlanningCommandPostgresCases.grant(source,request,courier,site,"DELIVERY_CONFIRM",until,admin,workforce,grants);
                assertEquals("DELIVERY_CONFIRM",delivered.permission());
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id=? AND permission='DELIVERY_CONFIRM'",Integer.class,ops));
                admin.execute(request,courier,c->{
                    var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(courier,1,"REVOKE_SITE",null,delivered.id(),null,null,null,"Owned completion permission cleanup"));
                    return grants.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),1);
                });
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment WHERE permission='DELIVERY_CONFIRM' AND state='ACTIVE'",Integer.class));
                assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.queryForObject("SELECT count(*) FROM dispatch.custody_movement",Integer.class));
                try(var connection=db.migrationConnection();var statement=connection.createStatement()) {
                    statement.execute("SET ROLE "+db.owner());
                    try(var row=statement.executeQuery("SELECT count(*) FROM dispatch.custody_movement")) { assertTrue(row.next());assertEquals(0,row.getInt(1)); }
                }
            }
        }
    }
}
