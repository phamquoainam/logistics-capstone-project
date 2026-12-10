package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.ReviewedMigrationBaseline;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.CurrentSessionAdmission;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Populated V56 upgrade, immutable old facts/checksums and narrow existing-role privileges. */
final class FinanceUpgradePostgresCases {
    private final PostgreSQLContainer container;
    FinanceUpgradePostgresCases(PostgreSQLContainer container){this.container=container;}
    private static final List<String> TABLES=List.of("identity.user_account","identity.account_grant","identity.auth_session","identity.refresh_token","identity.action_proof","identity.invitation_outbox","identity.local_staff_principal","identity.local_staff_operator_receipt","identity.workforce_command_receipt","identity.workforce_audit","identity.audit_entry");

    private static String fingerprint(PostgresTestcontainersSupport.Database db)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        try(var connection=db.migrationConnection();var query=connection.createStatement()){
            connection.setAutoCommit(false);connection.setReadOnly(true);
            for(String table:TABLES){
                String owner;
                try(var prepared=connection.prepareStatement("SELECT pg_get_userbyid(relowner) FROM pg_class WHERE oid=?::regclass")){prepared.setString(1,table);try(var row=prepared.executeQuery()){assertTrue(row.next());owner=row.getString(1);}}
                assertTrue(owner.matches("[a-z][a-z0-9_]{0,62}"));query.execute("SET LOCAL ROLE "+owner);
                digest.update(table.getBytes(StandardCharsets.UTF_8));
                try(var rows=query.executeQuery("SELECT row_to_json(t)::text FROM "+table+" t ORDER BY row_to_json(t)::text")){while(rows.next()){digest.update((byte)'\n');digest.update(rows.getString(1).getBytes(StandardCharsets.UTF_8));}}
            }
            connection.rollback();
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    private static List<String> roleFacts(JdbcTemplate jdbc){
        return jdbc.queryForList("SELECT concat_ws('|',rolname,rolcanlogin,rolsuper,rolcreatedb,rolcreaterole,rolreplication,rolbypassrls) FROM pg_roles ORDER BY rolname",String.class);
    }
    void v56UpgradePreservesExistingStaffAndNarrowAcl()throws Exception{
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var fixture=new AdminOnboardingPostgresFixture(container,realm,false)){
            var db=fixture.database();db.flyway("56",realm).migrate();fixture.staffOperator();
            DataSource source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);Clock clock=Clock.systemUTC();
            try(var pending=fixture.pendingToken(fixture.rootAccount())){byte[] raw=pending.token();try{new LocalAdminInvitationActivation(source,fixture.protection(),clock,"TEST",true).accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned Finance upgrade Root activation"));
            var sessions=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},clock);
            String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,fixture.rootAccount());
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                UUID request=UUID.randomUUID();var access=login.access();var claim=new CurrentSessionAdmission.Context(access.sessionId(),access.accountId(),access.authVersion(),access.issuedAt(),access.expiresAt());
                CurrentSessionAdmission requests=(operation,id)->{assertEquals(CurrentSessionAdmission.Operation.CURRENT_SESSION,operation);assertEquals(request,id);return claim;};
                var authority=new JdbcStaffAdministration(source,requests,clock,"TEST");var commands=new JdbcWorkforceCommands(source,authority,fixture.protection());
                UUID key=UUID.randomUUID();var oldInput=new WorkforceCommands.Invitation("Synthetic existing Support","finance-upgrade-support@example.invalid",WorkforceCommands.Purpose.SUPPORT,"Owned V56 pending Staff baseline");
                var old=commands.invite(request,key,oldInput);assertEquals(1,old.committedVersion());
                var checksums=Arrays.stream(db.flyway("56",realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();assertEquals(53,checksums.size());
                String before=fingerprint(db);var roles=roleFacts(jdbc);
                // Include approved forward scripts through V79; all historical checksum/ACL assertions remain below.
                assertEquals(ReviewedMigrationBaseline.pendingAfter("56"),db.flyway("latest",realm).migrate().migrationsExecuted);assertTrue(db.flyway("latest",realm).validateWithResult().validationSuccessful);
                assertEquals(before,fingerprint(db));assertEquals(roles,roleFacts(jdbc));
                assertEquals(checksums,Arrays.stream(db.flyway("latest",realm).info().applied()).limit(53).map(m->m.getVersion()+":"+m.getChecksum()).toList());
                assertEquals(0,db.flyway("latest",realm).migrate().migrationsExecuted);
                assertTrue(commands.invite(request,key,oldInput).replayed());
                var queries=new JdbcWorkforceQueries(source,authority);var detail=authority.execute(request,old.targetId(),c->queries.detail(c,old.targetId()));assertEquals(WorkforceCommands.Purpose.SUPPORT,detail.purpose());assertEquals("PENDING_ACTIVATION",detail.accountStatus());
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.finance_charge_capability",Integer.class));
                for(String table:List.of("finance_charge_capability","finance_charge_capability_audit","finance_charge_capability_receipt","finance_charge_admission_audit")){
                    assertEquals("identity_staff_writer",jdbc.queryForObject("SELECT pg_get_userbyid(relowner) FROM pg_class WHERE oid=?::regclass",String.class,"identity."+table));
                    for(String permission:List.of("INSERT","UPDATE","DELETE"))assertFalse(jdbc.queryForObject("SELECT has_table_privilege(current_user,?,?)",Boolean.class,"identity."+table,permission));
                    assertEquals(table.equals("finance_charge_capability"),jdbc.queryForObject("SELECT has_table_privilege(current_user,?,'SELECT')",Boolean.class,"identity."+table));
                }
                assertFalse(jdbc.queryForObject("SELECT pg_has_role(current_user,'identity_staff_writer','MEMBER')",Boolean.class));
                assertFalse(jdbc.queryForObject("SELECT has_schema_privilege('identity_staff_writer','identity','CREATE')",Boolean.class));
                assertFalse(jdbc.queryForObject("SELECT has_table_privilege('identity_staff_writer','finance.pilot_shipping_obligation','SELECT')",Boolean.class));
                for(String function:List.of("merchant.finance_charge_scope_bound(text,uuid,uuid,text)","finance.charge_obligation_scope_bound(text,uuid)")){
                    assertFalse(jdbc.queryForObject("SELECT has_function_privilege(current_user,?,'EXECUTE')",Boolean.class,function));
                    assertTrue(jdbc.queryForObject("SELECT has_function_privilege('identity_staff_writer',?,'EXECUTE')",Boolean.class,function));
                    assertFalse(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM pg_proc p CROSS JOIN LATERAL aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE p.oid=?::regprocedure AND a.grantee=0 AND a.privilege_type='EXECUTE')",Boolean.class,function));
                    assertTrue(jdbc.queryForObject("SELECT p.prosecdef AND NOT r.rolcanlogin AND p.proconfig=ARRAY['search_path=pg_catalog']::text[] FROM pg_proc p JOIN pg_roles r ON r.oid=p.proowner WHERE p.oid=?::regprocedure",Boolean.class,function));
                }
            }
        }
    }
}
