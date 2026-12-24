package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.CurrentSessionAdmission;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Real protected Admin provisioning/activation and SYSTEM sessions; not HTTPS/browser evidence. */
final class NetworkAdministrationPostgresCases {
    private final PostgreSQLContainer container;
    NetworkAdministrationPostgresCases(PostgreSQLContainer container){this.container=container;}
    void explicitCurrentNetworkAuthorityIsPhysicalAndCommitBound()throws Exception{
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var f=new AdminOnboardingPostgresFixture(container,realm)){
            var db=f.database();db.flyway("latest",realm).migrate();
            var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);
            UUID reader=f.admin(AdminReadContext.CODES,password);
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.account_grant WHERE account_id=? AND role_code='ADMIN_NETWORK_WRITE'",Integer.class,reader));
            assertThrows(IllegalStateException.class,()->f.admin(Set.of(AdminReadContext.ENTRY,AdminReadContext.NETWORK_WRITE),password));
            UUID writer=f.admin(Set.of(AdminReadContext.ENTRY,AdminReadContext.NETWORK,AdminReadContext.NETWORK_WRITE),password);
            db.ownerExecute("CREATE TABLE public.network_commit_probe(id UUID PRIMARY KEY);GRANT USAGE ON SCHEMA public TO "+db.runtime()+";GRANT SELECT,INSERT ON public.network_commit_probe TO "+db.runtime());
            var clock=new MovingClock();var policy=new AdminSessionPolicy(source,true,"TEST");
            var sessions=new IdentitySessions(new JdbcIdentitySessionStore(source,policy),new ProtectedSessionCredentials(),(op,request,session,present)->{},clock);
            for(UUID actor:List.of(reader,writer)){
                String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,actor);
                try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                    var a=login.access();UUID request=UUID.randomUUID();var claim=new CurrentSessionAdmission.Context(a.sessionId(),a.accountId(),a.authVersion(),a.issuedAt(),a.expiresAt());
                    CurrentSessionAdmission requests=(operation,id)->{if(operation!=CurrentSessionAdmission.Operation.CURRENT_SESSION||!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return claim;};
                    var commands=new JdbcAdminCommandAdmission(source,requests,policy,clock,true);
                    if(actor.equals(reader)){assertEquals("ACCESS_DENIED",assertThrows(AdminFailure.class,()->commands.executeNetwork(request,c->{fail("READER_MUST_NOT_REACH_NETWORK_WORK");return null;})).code());continue;}
                    assertEquals("SERVICE_UNAVAILABLE",assertThrows(AdminFailure.class,()->new JdbcAdminCommandAdmission(source,requests,policy,clock).executeNetwork(request,c->null)).code());
                    assertEquals("SERVICE_UNAVAILABLE",assertThrows(AdminFailure.class,()->commands.executeNetwork(request,c->null)).code()); // Missing dependency follows M0-v1 §5.
                    f.staffOperator();
                    var escaped=new AtomicReference<AdminCommandContext>();
                    assertEquals(actor,commands.executeNetwork(request,c->{commands.requireNetworkCurrent(c,TransactionSynchronizationManager.getResource(source));escaped.set(c);assertThrows(AdminFailure.class,()->commands.requireNetworkCurrent(c,new Object()));return c.accountId();}));
                    assertThrows(AdminFailure.class,()->commands.requireNetworkCurrent(escaped.get(),new Object()));
                    assertEquals("ACCESS_DENIED",assertThrows(AdminFailure.class,()->commands.execute(request,new AdminCommandAdmission.ReferencedSubjects(Set.of(),Set.of()),c->null)).code());
                    assertThrows(AdminFailure.class,()->commands.executeNetwork(request,c->{
                        jdbc.update("INSERT INTO public.network_commit_probe VALUES (?)",UUID.randomUUID());
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public int getOrder(){return Integer.MIN_VALUE;}public void beforeCommit(boolean readOnly){clock.now.set(a.expiresAt());}});
                        return null;
                    }));
                    assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM public.network_commit_probe",Integer.class));clock.now.set(Instant.now());
                    long version=jdbc.queryForObject("SELECT version FROM identity.user_account WHERE id=?",Long.class,writer);
                    f.admins().configure(new LocalAdminProvisioner.OfflineAdminPermissions(UUID.randomUUID(),writer,version,Set.of(AdminReadContext.ENTRY,AdminReadContext.NETWORK),"Owned explicit network-write revocation"));
                    assertThrows(AdminFailure.class,()->commands.executeNetwork(request,c->null));
                    assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE account_id=? AND revoked_at IS NULL",Integer.class,writer));
                }
            }
            assertFalse(jdbc.queryForObject("SELECT pg_has_role(current_user,'identity_admin_writer','MEMBER') OR pg_has_role(current_user,'dispatch_network_writer','MEMBER')",Boolean.class));
            assertFalse(jdbc.queryForObject("SELECT has_schema_privilege('identity_admin_writer','identity','CREATE')",Boolean.class));
        }
    }
    void genuineHttpsRegistryLifecycle()throws Exception{
        new TariffPublisherPostgresCases(container).networkReaderTracksGenuinePublicationCutover();
        java.nio.file.Files.writeString(java.nio.file.Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")).resolve("network-pricing-cutover-safe.txt"),"PASS genuine R28 publication; pre-effective old version; post-effective exact published version; unmapped dataset unavailable; no Quote issued\n");
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var fixture=new AdminOnboardingPostgresFixture(container,realm,false)){
            var db=fixture.database();db.flyway("latest",realm).migrate();fixture.staffOperator();var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
            try(var pending=fixture.pendingToken(fixture.rootAccount())){byte[] raw=pending.token();try{new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned Network HTTPS Root activation"));
            UUID writer=fixture.admin(Set.of(AdminReadContext.ENTRY,AdminReadContext.NETWORK,AdminReadContext.NETWORK_WRITE),password),reader=fixture.admin(AdminReadContext.CODES,password),other=fixture.admin(Set.of(AdminReadContext.ENTRY,AdminReadContext.FINANCE),password);
            NetworkHttpsRuntime.run(source,fixture,password,writer,reader,other);
        }
    }
    void sevenApprovedPermissionsUseForwardTestAmendmentAndPreserveEveryBoundary()throws Exception {
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var f=new AdminOnboardingPostgresFixture(container,realm)) {
            var db=f.database();db.flyway("latest",realm).migrate();
            f.staffOperator(); // Canonical TEST binding required by the existing96.2 composition.
            var composition=org.flywaydb.core.Flyway.configure().configuration(db.flyway("latest",realm).getConfiguration())
                    .locations("classpath:db/migration","classpath:remittance-workforce","classpath:cod-remittance-migration").target("96.2").load();
            assertEquals(4,composition.migrate().migrationsExecuted);
            assertEquals("96.2",composition.info().current().getVersion().toString());
            var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);
            UUID reader=f.admin(AdminReadContext.CODES,password);
            var before=f.admins().status(reader);var seven=new HashSet<>(before.currentPermissions());seven.add("ADMIN_NETWORK_WRITE");
            assertEquals(6,before.currentPermissions().size());assertEquals(7,seven.size());
            var request=new LocalAdminProvisioner.OfflineAdminPermissions(UUID.randomUUID(),reader,before.currentVersion(),seven,"Approved existing six reads plus Network write only");
            assertThrows(IllegalStateException.class,()->f.admins().configure(request));
            assertEquals(before,f.admins().status(reader));
            String metadata=jdbc.queryForObject("SELECT proowner::text||':'||prosecdef::text||':'||proconfig::text||':'||proacl::text FROM pg_proc WHERE oid='identity.configure_local_admin_permissions(uuid,uuid,bigint,text[],text)'::regprocedure",String.class);
            String frozen;try(var c=db.migrationConnection();var q=c.createStatement();var r=q.executeQuery("SELECT prosrc FROM pg_proc WHERE oid='identity.configure_local_admin_permissions(uuid,uuid,bigint,text[],text)'::regprocedure")){r.next();frozen=r.getString(1);}
            assertEquals(1,org.flywaydb.core.Flyway.configure().configuration(db.flyway("latest",realm).getConfiguration())
                    .locations("classpath:db/migration","classpath:remittance-workforce","classpath:cod-remittance-migration","classpath:persistent-admin-compatibility").target("96.3").load().migrate().migrationsExecuted);
            String changed;try(var c=db.migrationConnection();var q=c.createStatement();var r=q.executeQuery("SELECT prosrc FROM pg_proc WHERE oid='identity.configure_local_admin_permissions(uuid,uuid,bigint,text[],text)'::regprocedure")){r.next();changed=r.getString(1);}
            assertEquals(frozen.replace("\r\n","\n").replace("cardinality(p_permissions) NOT BETWEEN 1 AND 6","cardinality(p_permissions) NOT BETWEEN 1 AND 7"),changed.replace("\r\n","\n"));
            assertEquals(metadata,jdbc.queryForObject("SELECT proowner::text||':'||prosecdef::text||':'||proconfig::text||':'||proacl::text FROM pg_proc WHERE oid='identity.configure_local_admin_permissions(uuid,uuid,bigint,text[],text)'::regprocedure",String.class));
            assertFalse(jdbc.queryForObject("SELECT has_function_privilege(current_user,'identity.configure_local_admin_permissions(uuid,uuid,bigint,text[],text)','EXECUTE') OR has_schema_privilege('identity_admin_writer','identity','CREATE')",Boolean.class));
            var committed=f.admins().configure(request);assertFalse(committed.replayed());assertEquals(before.currentVersion()+1,committed.currentVersion());assertEquals(seven,f.admins().status(reader).currentPermissions());
            assertTrue(f.admins().configure(request).replayed());
            assertThrows(IllegalStateException.class,()->f.admins().configure(new LocalAdminProvisioner.OfflineAdminPermissions(UUID.randomUUID(),reader,before.currentVersion(),seven,"Reject stale version after approved change")));
            var eight=new HashSet<>(seven);eight.add("IDENTITY_MANAGEMENT");
            var missingRead=new HashSet<>(seven);missingRead.remove("ADMIN_NETWORK_READ");
            for(var invalid:List.of(eight,missingRead))assertThrows(IllegalStateException.class,()->f.admins().configure(new LocalAdminProvisioner.OfflineAdminPermissions(UUID.randomUUID(),reader,committed.currentVersion(),invalid,"Reject any unapproved permission or missing read")));
            assertEquals(seven,f.admins().status(reader).currentPermissions());
            try(var c=db.runtimeConnection();var q=c.createStatement()){assertThrows(java.sql.SQLException.class,()->q.execute("SELECT * FROM identity.configure_local_admin_permissions(gen_random_uuid(),gen_random_uuid(),1,ARRAY['ADMIN_DASHBOARD_READ'],'Runtime must remain denied')"));}
        }
    }
    private static final class MovingClock extends Clock {
        final AtomicReference<Instant> now=new AtomicReference<>(Instant.now());
        public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){if(!ZoneOffset.UTC.equals(zone))throw new IllegalArgumentException();return this;}public Instant instant(){return now.get();}
    }
}
