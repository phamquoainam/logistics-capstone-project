package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Real PG and genuine IAM producers; empty Inventory is not full cohort/browser UAT. */
final class StationInventoryScopePostgresCases {
    private final PostgreSQLContainer POSTGRES;
    StationInventoryScopePostgresCases(PostgreSQLContainer container){POSTGRES=container;}
    private static WorkforceSiteAssignments.Access grantAccess(StaffAdministration.Context c,WorkforceCommands.ScopePlan plan){
        return new WorkforceSiteAssignments.Access(){
            public UUID actorId(){return c.actorId();}public UUID realmId(){return c.realmId();}public UUID operationId(){return plan.receipt().operationId();}
            public UUID accountId(){return plan.receipt().targetId();}public UUID assignmentId(){return plan.assignmentId();}public String purpose(){return plan.purpose().name();}public String environment(){return c.environment();}
            public void requireCurrent(Object resource){plan.requireCurrent(resource);}
        };
    }
    private static StationInventory.Access access(JdbcOperationalStaffAdmission admission,OperationalStaffAdmission.Context c){
        return new StationInventory.Access(){public UUID accountId(){admission.requireCurrent(c);return c.actor().accountId();}public void requireCurrent(Object resource){admission.requireCurrent(c,resource);}};
    }
    void explicitFiniteStationPermissionsPhysicalLifetimeAndRevoke()throws Exception {
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var f=new AdminOnboardingPostgresFixture(POSTGRES,realm,false)){
            var db=f.database();db.flyway("latest",realm).migrate();f.staffOperator();DataSource source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);
            try(var pending=f.pendingToken(f.rootAccount())){byte[] raw=pending.token();try{new LocalAdminInvitationActivation(source,f.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
            f.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned Inventory scope fixture"));UUID site=WorkforceSiteScopePostgresCases.site(f.operationsTestOperator());
            var system=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,f.rootAccount());
            try(var root=system.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                var claim=root.access();UUID request=UUID.randomUUID();CurrentSessionAdmission requests=(o,id)->{if(!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return new CurrentSessionAdmission.Context(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt());};
                var administration=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");var commands=new JdbcWorkforceCommands(source,administration,f.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
                var invitation=commands.invite(request,UUID.randomUUID(),new WorkforceCommands.Invitation("Synthetic Inventory Staff","inventory-scope@example.invalid",WorkforceCommands.Purpose.OPERATIONS,"Owned Inventory current grant fixture"));
                var outbox=JdbcInvitationOutbox.operations(source,f.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2)),Clock.systemUTC());
                var lease=outbox.claim().orElseThrow();byte[] proof;try(var delivery=outbox.open(lease)){proof=delivery.token().clone();}outbox.complete(lease,JdbcInvitationOutbox.Outcome.SENT);
                try{new JdbcStaffInvitationActivation(source,f.protection(),Clock.systemUTC(),true).accept(jdbc.queryForObject("SELECT proof_id FROM identity.invitation_outbox WHERE account_id=?",UUID.class,invitation.targetId()),proof,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(proof,(byte)0);}
                var sessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
                var inventory=new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST");long version=2;UUID inventoryGrant=null;
                IdentitySessionCommands.AccessGrant prior=null;
                for(String permission:List.of("SITE_READ","STATION_INTAKE","STATION_INVENTORY_READ","STATION_SORT_WRITE","STATION_MANIFEST_READ","STATION_MANIFEST_WRITE","STATION_MANIFEST_SEAL")){
                    if(permission.equals("STATION_INVENTORY_READ")){
                        try(var own=sessions.loginIdentity(new IdentitySessionCommands.Login("inventory-scope@example.invalid",password,UUID.randomUUID()))){
                            prior=own.access();
                            var a=own.access();var admission=new JdbcOperationalStaffAdmission(source,t->new CustomerAccessVerifier.Claim(a.sessionId(),a.accountId(),a.authVersion(),a.issuedAt(),a.expiresAt()),(r,s)->{},Clock.systemUTC());
                            assertEquals(StationInventory.Code.AUTHORITY_REQUIRED,assertThrows(StationInventory.Failure.class,()->admission.execute("verified-test-ops",UUID.randomUUID(),c->inventory.read(access(admission,c),site,v->v.list(null,null,25)))).code());
                        }
                    }
                    Instant from=Instant.now().truncatedTo(ChronoUnit.MICROS);var input=new WorkforceCommands.ScopeMutation(invitation.targetId(),version,"GRANT_SITE",site,null,permission,from,from.plusSeconds(3600),"Explicit owned Station permission");UUID key=UUID.randomUUID();
                    var result=administration.execute(request,invitation.targetId(),c->{var plan=commands.prepareScope(c,key,input);return assignments.grant(grantAccess(c,plan),new WorkforceSiteAssignments.GrantInput(site,permission,from,from.plusSeconds(3600)));});
                    assertTrue(administration.execute(request,invitation.targetId(),c->commands.prepareScope(c,key,input).receipt()).replayed());
                    if(permission.equals("STATION_INVENTORY_READ"))inventoryGrant=result.id();version++;
                }
                assertEquals(7,jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id=?",Integer.class,invitation.targetId()));
                var clock=new CurrentLegCommandPostgresCases.NextLegClock(source,ZoneOffset.UTC);
                var stale=StationSortingCommandPostgresCases.admission(source,Objects.requireNonNull(prior),clock);
                assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,
                        ()->stale.execute("scoped-issued-ops",UUID.randomUUID(),c->c.sessionId())).code());
                try(var own=CurrentLegCommandPostgresCases.deliveryLogin(source,IdentitySessionStorage.OPS,
                        new CourierNativeHttpsHost.Credentials("inventory-scope@example.invalid",password),clock)){
                    assertNotEquals(prior.sessionId(),own.access().sessionId());
                    assertEquals(version,own.access().authVersion());
                    var fresh=StationSortingCommandPostgresCases.admission(source,own.access(),clock);
                    assertEquals(invitation.targetId(),fresh.execute("scoped-issued-ops",UUID.randomUUID(),c->c.actor().accountId()));
                    var a=own.access();var admission=new JdbcOperationalStaffAdmission(source,t->new CustomerAccessVerifier.Claim(a.sessionId(),a.accountId(),a.authVersion(),a.issuedAt(),a.expiresAt()),(r,s)->{},Clock.systemUTC());
                    var escaped=new AtomicReference<StationInventory.View>();
                    var result=admission.execute("verified-test-ops",UUID.randomUUID(),c->inventory.read(access(admission,c),site,v->{
                        escaped.set(v);Object resource=TransactionSynchronizationManager.getResource(source);v.requireCurrent(resource);
                        assertThrows(StationInventory.Failure.class,()->v.requireCurrent(new Object()));
                        var foreignFailure=new AtomicReference<Throwable>();
                        var foreign=new Thread(()->{try{v.find(UUID.randomUUID());}catch(Throwable failure){foreignFailure.set(failure);}},"inventory-foreign-thread");
                        foreign.start();try{foreign.join(5000);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError(interrupted);}
                        assertFalse(foreign.isAlive());assertInstanceOf(StationInventory.Failure.class,foreignFailure.get());
                        assertTrue(v.find(UUID.randomUUID()).isEmpty());assertThrows(StationInventory.Failure.class,()->v.list(null,null,101));
                        return v.list(null,null,25);
                    }));
                    assertEquals(0,result.total());assertTrue(result.items().isEmpty());assertNull(result.nextAfter());
                    assertThrows(StationInventory.Failure.class,()->escaped.get().list(null,null,25));
                    assertThrows(StationInventory.Failure.class,()->admission.execute("verified-test-ops",UUID.randomUUID(),c->inventory.read(access(admission,c),UUID.randomUUID(),v->v.list(null,null,25))));
                    var instant=new AtomicReference<>(Instant.now());Clock advancing=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){return this;}public Instant instant(){return instant.get();}};
                    var expires=new JdbcStationInventory(source,advancing,true,"TEST");
                    assertThrows(StationInventory.Failure.class,()->admission.execute("verified-test-ops",UUID.randomUUID(),c->expires.read(access(admission,c),site,v->{var page=v.list(null,null,25);instant.set(Instant.now().plusSeconds(3601));return page;})));
                    instant.set(Instant.now());
                    assertEquals(StationInventory.Code.AUTHORITY_REQUIRED,assertThrows(StationInventory.Failure.class,()->admission.execute("verified-test-ops",UUID.randomUUID(),c->{
                        var page=expires.read(access(admission,c),site,v->v.list(null,null,25));
                        TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                            @Override public int getOrder(){return Integer.MIN_VALUE;}
                            @Override public void beforeCommit(boolean readOnly){instant.set(Instant.now().plusSeconds(3601));}
                        });
                        return page;
                    })).code());
                    UUID grant=inventoryGrant;var revoke=new WorkforceCommands.ScopeMutation(invitation.targetId(),1,"REVOKE_SITE",null,grant,null,null,null,"Owned Inventory revocation");
                    var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var revokeStarted=new CountDownLatch(1);
                    try(var workers=Executors.newFixedThreadPool(2)){
                        var reading=workers.submit(()->admission.execute("verified-test-ops",UUID.randomUUID(),c->inventory.read(access(admission,c),site,v->{
                            entered.countDown();try{assertTrue(release.await(10,TimeUnit.SECONDS));}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError(interrupted);}return v.list(null,null,25);
                        })));
                        try{
                            assertTrue(entered.await(10,TimeUnit.SECONDS));
                            var revoking=workers.submit(()->{revokeStarted.countDown();return administration.execute(request,invitation.targetId(),c->{var plan=commands.prepareScope(c,UUID.randomUUID(),revoke);return assignments.revoke(grantAccess(c,plan),1);});});
                            assertTrue(revokeStarted.await(10,TimeUnit.SECONDS));
                            long lock=0x4944454e54495459L,deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);boolean blocked=false;
                            while(System.nanoTime()<deadline){
                                blocked=Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM pg_locks WHERE locktype='advisory' AND NOT granted AND database=(SELECT oid FROM pg_database WHERE datname=current_database()) AND classid::bigint=? AND objid::bigint=?)",Boolean.class,lock>>>32,lock&0xffffffffL));
                                if(blocked)break;Thread.sleep(10);
                            }
                            assertTrue(blocked,"Genuine revoke must wait on the issued read's existing Identity lock");assertFalse(revoking.isDone());
                            release.countDown();assertEquals(0,reading.get(10,TimeUnit.SECONDS).total());assertEquals("REVOKED",revoking.get(10,TimeUnit.SECONDS).state());
                        }finally{release.countDown();}
                    }
                    assertThrows(IdentityCommandFailure.class,()->admission.execute("verified-test-ops",UUID.randomUUID(),c->c.actor()));
                }
                assertFalse(jdbc.queryForObject("SELECT pg_has_role(current_user,'identity_staff_writer','MEMBER') OR pg_has_role(current_user,'dispatch_network_writer','MEMBER')",Boolean.class));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody",Integer.class));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_audit",Integer.class));
            }
        }
    }
    void v57UpgradePreservesChecksumsFunctionAclAndNoAutomaticGrants()throws Exception {
        var db=PostgresTestcontainersSupport.database(POSTGRES);
        {
            db.flyway("57").migrate();
            var before=Arrays.stream(db.flyway("57").info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
            var jdbc=new JdbcTemplate(new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword()));
            String acl=jdbc.queryForObject("SELECT md5(string_agg(p.oid::text||':'||p.proowner::text||':'||coalesce(p.proacl::text,''),'|' ORDER BY p.oid)) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('identity','dispatch')",String.class);
            assertEquals(1,db.flyway("58").migrate().migrationsExecuted);assertTrue(db.flyway("58").validateWithResult().validationSuccessful);
            assertEquals(before,Arrays.stream(db.flyway("58").info().applied()).limit(before.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
            assertEquals(acl,jdbc.queryForObject("SELECT md5(string_agg(p.oid::text||':'||p.proowner::text||':'||coalesce(p.proacl::text,''),'|' ORDER BY p.oid)) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('identity','dispatch')",String.class));
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment",Integer.class));
        }
    }
}
