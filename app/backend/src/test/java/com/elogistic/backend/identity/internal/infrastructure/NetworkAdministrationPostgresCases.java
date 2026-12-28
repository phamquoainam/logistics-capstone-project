package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.CurrentSessionAdmission;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.testsupport.IsolatedAdminTestDatabase;
import com.elogistic.backend.testsupport.ReviewedMigrationBaseline;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.flywaydb.core.Flyway;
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
        // Portable LOCAL runs Flyway before the operator binds a new isolated deployment.
        try(var isolated=IsolatedAdminTestDatabase.create(container)) {
            var db=isolated.database();
            var fresh=Flyway.configure().configuration(db.flyway("latest",realm).getConfiguration())
                    .locations("classpath:db/migration","classpath:db/local-admin").load();
            assertEquals(ReviewedMigrationBaseline.COUNT+1,fresh.migrate().migrationsExecuted);
            fresh.validate();
            assertEquals(0,fresh.migrate().migrationsExecuted);
            try(var c=db.runtimeConnection();var q=c.createStatement();var rows=q.executeQuery(
                    "SELECT count(*) FROM identity.account_grant")) {
                assertTrue(rows.next());assertEquals(0,rows.getInt(1));
            }
        }
        verifyMainCapacity(realm,password);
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
            // A prior V96.3 must remain valid, including its original operator receipt.
            var mixed=Flyway.configure().configuration(db.flyway("latest",realm).getConfiguration()).locations(
                    "classpath:db/migration","classpath:remittance-workforce","classpath:cod-remittance-migration",
                    "classpath:persistent-admin-compatibility","classpath:db/local-admin").load();
            assertEquals(1,mixed.migrate().migrationsExecuted);
            mixed.validate();
            assertEquals(0,mixed.migrate().migrationsExecuted);
            assertTrue(f.admins().configure(request).replayed());
            assertEquals(seven,f.admins().status(f.admin(seven,password)).currentPermissions());
        }
    }
    private void verifyMainCapacity(UUID realm,String password)throws Exception {
        try(var f=new AdminOnboardingPostgresFixture(container,realm)) {
            var db=f.database();
            db.flyway("latest",realm).migrate();
            var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
            var jdbc=new JdbcTemplate(source);
            var reader=f.admin(AdminReadContext.CODES,password);
            var before=f.admins().status(reader);
            var seven=new HashSet<>(AdminReadContext.CODES);
            seven.add(AdminReadContext.NETWORK_WRITE);
            var request=new LocalAdminProvisioner.OfflineAdminPermissions(UUID.randomUUID(),reader,before.currentVersion(),seven,"Explicit six read grants and network write");
            assertThrows(IllegalStateException.class,()->f.admins().configure(request));
            assertThrows(IllegalStateException.class,()->f.admin(seven,password));
            String acl="""
                    SELECT oid,proowner,prosecdef,proconfig::text,proacl::text FROM pg_proc
                     WHERE pronamespace='identity'::regnamespace
                       AND proname IN ('provision_local_admin','configure_local_admin_permissions') ORDER BY oid
                    """;
            var metadata=jdbc.queryForList(acl);
            assertEquals(2,metadata.size());
            var forward=Flyway.configure().configuration(db.flyway("latest",realm).getConfiguration())
                    .locations("classpath:db/migration","classpath:db/local-admin").load();
            assertEquals(1,forward.migrate().migrationsExecuted);
            assertEquals("117",forward.info().current().getVersion().toString());
            forward.validate();
            assertEquals(0,forward.migrate().migrationsExecuted);
            assertEquals(before,f.admins().status(reader));
            assertEquals(metadata,jdbc.queryForList(acl));
            assertFalse(jdbc.queryForObject("""
                    SELECT has_schema_privilege('identity_admin_writer','identity','CREATE')
                        OR has_function_privilege(current_user,'identity.provision_local_admin(uuid,uuid,text,text,text[],text)','EXECUTE')
                        OR has_function_privilege(current_user,'identity.configure_local_admin_permissions(uuid,uuid,bigint,text[],text)','EXECUTE')
                    """,Boolean.class));
            var committed=f.admins().configure(request);
            assertFalse(committed.replayed());assertTrue(f.admins().configure(request).replayed());
            assertEquals(seven,f.admins().status(reader).currentPermissions());
            var writer=f.admin(seven,password);
            var tx=new TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
            var policy=new AdminSessionPolicy(source,true,"TEST");
            assertEquals(seven,tx.execute(status->policy.current(writer).orElseThrow().permissions()));
            for(var invalid:List.of(Set.of(AdminReadContext.ENTRY,AdminReadContext.NETWORK_WRITE),
                    Set.of(AdminReadContext.ENTRY,"IDENTITY_MANAGEMENT"),Set.of(AdminReadContext.ENTRY,"COD_CASHIER_READ"),
                    Set.of(AdminReadContext.NETWORK,AdminReadContext.NETWORK_WRITE))) {
                assertThrows(IllegalStateException.class,()->f.admin(invalid,password));
                assertThrows(IllegalStateException.class,()->f.admins().configure(
                        new LocalAdminProvisioner.OfflineAdminPermissions(UUID.randomUUID(),reader,committed.currentVersion(),invalid,"Invalid authority must be rejected")));
            }
            assertEquals(seven,f.admins().status(reader).currentPermissions());
        }
    }
    void persistentExceptionsPreserveCurrentFinanceAndAuthorizationBoundaries()throws Exception {
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var f=new AdminOnboardingPostgresFixture(container,realm,false)) {
            var db=f.database();db.flyway("latest",realm).migrate();f.staffOperator();
            var locations=new String[]{"classpath:db/migration","classpath:remittance-workforce",
                "classpath:cod-remittance-migration","classpath:persistent-admin-compatibility"};
            var baseline=org.flywaydb.core.Flyway.configure().configuration(db.flyway("latest",realm).getConfiguration())
                .locations(locations).target("96.3").load();baseline.migrate();
            var inherited=Arrays.stream(baseline.info().applied()).map(m->m.getChecksum()).toList();
            var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);
            String before=existingFacts(db);
            String permissions=jdbc.queryForObject("SELECT string_agg(proowner::text||proacl::text||proconfig::text,'/' ORDER BY oid) FROM pg_proc WHERE proname IN ('prepare_workforce_site_change','grant_workforce_site','guard_operational_site_assignment','configure_local_admin_permissions')",String.class);
            var all=new ArrayList<>(List.of(locations));all.add("classpath:persistent-exception-compatibility");
            var placeholders=new HashMap<>(baseline.getConfiguration().getPlaceholders());
            placeholders.put("persistentTestDatabase","argopost_admin_uat_000000000000");
            assertThrows(org.flywaydb.core.api.FlywayException.class,()->org.flywaydb.core.Flyway.configure()
                .configuration(baseline.getConfiguration()).locations(all.toArray(String[]::new)).target("99")
                .placeholders(placeholders).load().migrate());
            assertEquals(before,existingFacts(db));assertNull(jdbc.queryForObject("SELECT to_regclass('orders.failed_delivery_source')",String.class));
            placeholders.put("persistentTestDatabase",db.name());
            var forward=org.flywaydb.core.Flyway.configure().configuration(baseline.getConfiguration())
                .locations(all.toArray(String[]::new)).target("99").placeholders(placeholders).load();
            assertEquals(1,forward.migrate().migrationsExecuted);assertTrue(forward.validateWithResult().validationSuccessful);
            assertEquals(0,forward.migrate().migrationsExecuted);
            assertEquals(inherited,Arrays.stream(forward.info().applied()).limit(inherited.size()).map(m->m.getChecksum()).toList());
            assertEquals(before,existingFacts(db));
            assertEquals(permissions,jdbc.queryForObject("SELECT string_agg(proowner::text||proacl::text||proconfig::text,'/' ORDER BY oid) FROM pg_proc WHERE proname IN ('prepare_workforce_site_change','grant_workforce_site','guard_operational_site_assignment','configure_local_admin_permissions')",String.class));
            assertEquals(11,jdbc.queryForObject("SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='finance' AND c.relkind IN ('r','p','f')",Integer.class));
            assertFalse(jdbc.queryForObject("SELECT has_schema_privilege('identity_staff_writer','identity','CREATE') OR has_schema_privilege('dispatch_network_writer','dispatch','CREATE')",Boolean.class));
            for(String table:List.of("orders.failed_delivery_source","orders.failed_delivery_attempt","orders.failed_delivery_disposition","orders.handback_request","orders.handback_request_item","orders.shipment_action_revision","orders.shipment_action_item")) {
                assertTrue(jdbc.queryForObject("SELECT has_table_privilege(?, 'SELECT') AND has_table_privilege(?,'INSERT') AND NOT has_table_privilege(?,'UPDATE,DELETE,TRUNCATE,SELECT WITH GRANT OPTION,INSERT WITH GRANT OPTION')",Boolean.class,table,table,table));
            }
            for(String table:List.of("dispatch.handback_courier_confirmation","dispatch.station_handback_scan","dispatch.station_handback_receipt","dispatch.station_handback_item","identity.return_decision_assignment")) {
                assertFalse(jdbc.queryForObject("SELECT has_table_privilege(?,'INSERT,UPDATE,DELETE,TRUNCATE')",Boolean.class,table));
            }
            CancellationSchemaPostgresCases.verifyFinanceCoverage(db);
            verifyReattemptPodMigration(db,forward,all,placeholders);
            verifyExceptionGrantPaths(f,source,password);
        }
    }
    private static void verifyReattemptPodMigration(com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database db,
            org.flywaydb.core.Flyway previous,ArrayList<String> locations,HashMap<String,String> placeholders)throws Exception {
        var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);
        String before=existingFacts(db);
        String sql="SELECT jsonb_agg(jsonb_build_array(oid,proowner,prosecdef,proconfig,proacl) ORDER BY oid)::text FROM pg_proc WHERE oid IN ('dispatch.delivery_release_courier_read(uuid,uuid,bigint,text,text,jsonb)'::regprocedure,'orders.guard_courier_delivery_metadata()'::regprocedure)";
        String authority=jdbc.queryForObject(sql,String.class);
        var inputs=new ArrayList<>(locations);inputs.add("classpath:persistent-reattempt-pod-compatibility");
        var bad=new HashMap<>(placeholders);bad.put("persistentTestDatabase","argopost_admin_uat_000000000000");
        assertThrows(org.flywaydb.core.api.FlywayException.class,()->org.flywaydb.core.Flyway.configure()
                .configuration(previous.getConfiguration()).locations(inputs.toArray(String[]::new)).target("100").placeholders(bad).load().migrate());
        assertEquals(authority,jdbc.queryForObject(sql,String.class));assertEquals(before,existingFacts(db));
        String original=jdbc.queryForObject("SELECT pg_get_functiondef('orders.guard_courier_delivery_metadata()'::regprocedure)",String.class);
        db.ownerExecute(original.replace("-- Native/Network", "-- altered Native/Network"));
        var forward=org.flywaydb.core.Flyway.configure().configuration(previous.getConfiguration())
                .locations(inputs.toArray(String[]::new)).target("100").placeholders(placeholders).load();
        assertThrows(org.flywaydb.core.api.FlywayException.class,()->forward.migrate());
        assertEquals("087739656eed7fdf3a5eb1120bd0319f",jdbc.queryForObject("SELECT md5(prosrc) FROM pg_proc WHERE oid='dispatch.delivery_release_courier_read(uuid,uuid,bigint,text,text,jsonb)'::regprocedure",String.class));
        db.ownerExecute(original);
        assertEquals(1,forward.migrate().migrationsExecuted);forward.validate();assertEquals(0,forward.migrate().migrationsExecuted);
        assertEquals(authority,jdbc.queryForObject(sql,String.class));assertEquals(before,existingFacts(db));
        assertEquals(Arrays.stream(previous.info().applied()).filter(m->!"100".equals(m.getVersion().toString())).map(m->m.getChecksum()).toList(),
                Arrays.stream(forward.info().applied()).filter(m->!"100".equals(m.getVersion().toString())).map(m->m.getChecksum()).toList());
        assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.execute("UPDATE orders.delivery_pod_reservation SET declared_bytes=1"));
        assertFalse(jdbc.queryForObject("SELECT has_function_privilege('orders.guard_courier_delivery_metadata()','EXECUTE')",Boolean.class));
        ReturnRecipientSchemaPostgresCases.verify(db,forward,inputs,placeholders);
    }
    private static void verifyExceptionGrantPaths(AdminOnboardingPostgresFixture f,javax.sql.DataSource source,String password)throws Exception {
        var jdbc=new JdbcTemplate(source);
        try(var pending=f.pendingToken(f.rootAccount())){byte[] raw=pending.token();try{new LocalAdminInvitationActivation(source,f.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
        f.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),f.realm(),"Owned exception grant verification"));
        UUID station=WorkforceSiteScopePostgresCases.receivingStation(f.operationsTestOperator());
        var sessions=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(op,id,session,present)->{},Clock.systemUTC());
        String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,f.rootAccount());
        try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))) {
            var a=login.access();UUID request=UUID.randomUUID();
            com.elogistic.backend.identity.internal.application.port.CurrentSessionAdmission admission=(op,id)->{
                if(!request.equals(id))throw new IllegalStateException();
                return new com.elogistic.backend.identity.internal.application.port.CurrentSessionAdmission.Context(a.sessionId(),a.accountId(),a.authVersion(),a.issuedAt(),a.expiresAt());
            };
            var authority=new JdbcStaffAdministration(source,admission,Clock.systemUTC(),"TEST");
            var commands=JdbcWorkforceCommands.forCashierRuntime(source,authority,f.protection(),()->false,false,false,false,true);
            // Granting uses the same approved explicit composition on both owning sides.
            for(boolean courier:List.of(true,false)) {
                var purpose=courier?WorkforceCommands.Purpose.COURIER:WorkforceCommands.Purpose.OPERATIONS;
                var invite=commands.invite(request,UUID.randomUUID(),new WorkforceCommands.Invitation("Synthetic exception staff",(courier?"courier":"ops")+"-exceptions@example.invalid",purpose,"Owned exact permission verification"));
                try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null)) {
                    var transport=new SmtpCustomerDelivery(new SmtpCustomerDelivery.Settings("127.0.0.1",inbox.port(),SmtpCustomerDelivery.Mode.TEST_LOOPBACK,null,null,"sender@example.invalid",Set.of("example.invalid"),"https://staff.example.invalid",true),Clock.systemUTC());
                    var policy=new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2));
                    var worker=courier?StaffInvitationDeliveryWorker.courier(JdbcInvitationOutbox.courier(source,f.protection(),policy,Clock.systemUTC()),transport,()->true):new StaffInvitationDeliveryWorker(JdbcInvitationOutbox.operations(source,f.protection(),policy,Clock.systemUTC()),transport,()->true,true);
                    assertTrue(worker.runOne());
                    var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(inbox.received().getLast()));
                    var match=java.util.regex.Pattern.compile(courier?"v1\\.([a-f0-9-]{36})\\.([A-Za-z0-9_-]{43})":"/ops/activate#proofId=([a-f0-9-]{36})&token=([A-Za-z0-9_-]{43})").matcher(CustomerSmtpTestInbox.plainText(mail));assertTrue(match.find());
                    byte[] raw=match.group(2).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                    try{var activation=courier?JdbcStaffInvitationActivation.courier(source,f.protection(),Clock.systemUTC()):new JdbcStaffInvitationActivation(source,f.protection(),Clock.systemUTC(),true);activation.accept(UUID.fromString(match.group(1)),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}
                }
                var allowed=courier?List.of("DELIVERY_FAILURE_CONFIRM","DELIVERY_HANDBACK_CONFIRM"):List.of("STATION_HANDBACK_READ","STATION_HANDBACK_CONFIRM");
                for(String permission:allowed) {
                    long version=jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Long.class,invite.targetId());
                    Instant from=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS),to=from.plusSeconds(300);UUID key=UUID.randomUUID();
                    var input=new WorkforceCommands.ScopeMutation(invite.targetId(),version,"GRANT_SITE",station,null,permission,from,to,"Owned finite exception permission");
                    var writer=courier?(permission.equals("DELIVERY_FAILURE_CONFIRM")?com.elogistic.backend.dispatch.internal.infrastructure.JdbcWorkforceSiteAssignments.forDeliveryFailure(source):com.elogistic.backend.dispatch.internal.infrastructure.JdbcWorkforceSiteAssignments.forHandback(source)):com.elogistic.backend.dispatch.internal.infrastructure.JdbcWorkforceSiteAssignments.forHandback(source);
                    UUID grant=authority.execute(request,invite.targetId(),c->{var plan=commands.prepareScope(c,key,input);return writer.grant(scope(c,plan),new com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.GrantInput(station,permission,from,to)).id();});
                    assertTrue(authority.execute(request,invite.targetId(),c->commands.prepareScope(c,key,input).receipt()).replayed());
                    String wrong=courier?"STATION_HANDBACK_CONFIRM":"DELIVERY_FAILURE_CONFIRM";
                    assertThrows(StaffAdministration.Failure.class,()->authority.execute(request,invite.targetId(),c->commands.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(invite.targetId(),version+1,"GRANT_SITE",station,null,wrong,from,to,"Reject cross-purpose exception permission"))));
                    var revoke=new WorkforceCommands.ScopeMutation(invite.targetId(),1,"REVOKE_SITE",null,grant,null,null,null,"Owned exception permission cleanup");
                    authority.execute(request,invite.targetId(),c->{var plan=commands.prepareScope(c,UUID.randomUUID(),revoke);assertEquals(2,writer.revoke(scope(c,plan),1).version());return plan.receipt();});
                    assertEquals("REVOKED",jdbc.queryForObject("SELECT state FROM dispatch.operational_site_assignment WHERE id=?",String.class,grant));
                }
            }
        }
    }
    private static com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Access scope(StaffAdministration.Context c,WorkforceCommands.ScopePlan plan) {
        return new com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Access(){
            public UUID actorId(){return c.actorId();}public UUID realmId(){return c.realmId();}public UUID operationId(){return plan.receipt().operationId();}
            public UUID accountId(){return plan.receipt().targetId();}public UUID assignmentId(){return plan.assignmentId();}public String purpose(){return plan.purpose().name();}public String environment(){return c.environment();}
            public void requireCurrent(Object resource){plan.requireCurrent(resource);}
        };
    }
    private static String existingFacts(com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database db)throws Exception {
        var values=new TreeMap<String,String>();
        try(var c=db.migrationConnection();var q=c.createStatement()) {
            q.execute("SET ROLE "+db.owner());
            var tables=new TreeMap<String,String>();
            try(var rows=q.executeQuery("SELECT quote_ident(n.nspname)||'.'||quote_ident(c.relname),quote_ident(pg_get_userbyid(c.relowner)) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE c.relkind='r' AND n.nspname IN ('identity','merchant','orders','finance','pricing','dispatch') ORDER BY 1")) {
                while(rows.next())tables.put(rows.getString(1),rows.getString(2));
            }
            for(String table:tables.keySet()) {
                // New exception metadata is empty and excluded; every inherited row must remain identical.
                if(table.matches("orders\\.(failed_delivery_.*|handback_request.*|shipment_action_.*)|dispatch\\.(delivery_reattempt_link|handback_courier_confirmation|station_handback_.*)|identity\\.return_decision_assignment"))continue;
                q.execute("SET ROLE "+tables.get(table));
                try(var rows=q.executeQuery("SELECT md5(coalesce(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text,'[]')) FROM "+table+" t")) {
                    rows.next();values.put(table,rows.getString(1));
                }
            }
        }
        return values.toString();
    }
    private static final class MovingClock extends Clock {
        final AtomicReference<Instant> now=new AtomicReference<>(Instant.now());
        public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){if(!ZoneOffset.UTC.equals(zone))throw new IllegalArgumentException();return this;}public Instant instant(){return now.get();}
    }
}
