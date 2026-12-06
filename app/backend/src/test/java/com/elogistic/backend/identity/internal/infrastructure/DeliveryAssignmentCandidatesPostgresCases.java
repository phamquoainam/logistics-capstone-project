package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Real Identity/Network/Workforce producers; native token verifier is component-scoped. */
final class DeliveryAssignmentCandidatesPostgresCases {
    private final PostgreSQLContainer postgres;
    DeliveryAssignmentCandidatesPostgresCases(PostgreSQLContainer postgres){this.postgres=postgres;}
    private static DeliveryAssignments.OpsAccess access(JdbcOperationalStaffAdmission issuer,OperationalStaffAdmission.Context context){
        return new DeliveryAssignments.OpsAccess(){
            public UUID accountId(){issuer.requireCurrent(context);return context.actor().accountId();}
            public UUID sessionId(){issuer.requireCurrent(context);return context.sessionId();}
            public long securityVersion(){issuer.requireCurrent(context);return context.actor().securityVersion();}
            public UUID requestId(){issuer.requireCurrent(context);return context.requestId();}
            public void requireCurrent(Object resource){issuer.requireCurrent(context,resource);}
        };
    }
    private static DeliveryAssignmentCandidates.Page read(JdbcOperationalStaffAdmission issuer,JdbcDeliveryAssignmentCandidates reader,UUID site,UUID after,int limit){
        return issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->reader.list(access(issuer,c),site,after,limit));
    }
    void nativeScopedReadAndExpiryAreCommitBound()throws Exception{
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var fixture=new AdminOnboardingPostgresFixture(postgres,realm,false)){
            var db=fixture.database();db.flyway("71",realm).migrate();
            DataSource source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);
            String metadataSql="SELECT 'r:'||c.oid,coalesce(c.relacl::text,'')||':'||c.relowner FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname IN('identity','dispatch') UNION ALL SELECT 'f:'||p.oid,coalesce(p.proacl::text,'')||':'||p.proowner FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('identity','dispatch')";
            var oldObjects=new TreeMap<String,String>();try(var c=db.migrationConnection();var q=c.createStatement();var r=q.executeQuery(metadataSql)){while(r.next())oldObjects.put(r.getString(1),r.getString(2));}
            var history=Arrays.stream(db.flyway("71",realm).info().applied()).map(x->x.getVersion()+":"+x.getChecksum()).toList();
            String fragment=Files.readString(Path.of("../../contracts/identity-access/delivery-assignment-candidates.sql"));
            String migration=Files.readString(Path.of("src/main/resources/db/migration/V72__delivery_assignments.sql"));
            assertTrue(migration.replace("\r\n","\n").contains(fragment.replace("\r\n","\n")),"Canonical V72 must embed the exact supplied owning fragment once");
            assertEquals(1,db.flyway("latest",realm).migrate().migrationsExecuted);
            var newObjects=new TreeMap<String,String>();try(var c=db.migrationConnection();var q=c.createStatement();var r=q.executeQuery(metadataSql)){while(r.next())newObjects.put(r.getString(1),r.getString(2));}
            assertTrue(newObjects.entrySet().containsAll(oldObjects.entrySet()));
            var added=new TreeSet<>(newObjects.keySet());added.removeAll(oldObjects.keySet());
            var expected=new TreeSet<String>();
            try(var c=db.runtimeConnection();var q=c.createStatement();var r=q.executeQuery("""
                SELECT 'r:'||c.oid FROM pg_class c WHERE c.oid IN('dispatch.delivery_assignment'::regclass,'dispatch.delivery_assignment_item'::regclass,'dispatch.delivery_assignment_revision_command_parcel'::regclass)
                 OR c.oid IN(SELECT indexrelid FROM pg_index WHERE indrelid IN('dispatch.delivery_assignment'::regclass,'dispatch.delivery_assignment_item'::regclass))
                UNION ALL SELECT 'f:'||p.oid FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch'
                 AND p.proname IN('guard_delivery_assignment','guard_delivery_assignment_item','require_complete_delivery_assignment','delivery_assignment_candidates')
                """)){while(r.next())expected.add(r.getString(1));}
            assertFalse(expected.isEmpty());assertEquals(expected,added);
            assertEquals(history,Arrays.stream(db.flyway("latest",realm).info().applied()).limit(history.size()).map(x->x.getVersion()+":"+x.getChecksum()).toList());
            assertTrue(db.flyway("latest",realm).validateWithResult().validationSuccessful);
            assertTrue(jdbc.queryForObject("SELECT has_function_privilege(current_user,'dispatch.delivery_assignment_candidates(uuid,uuid,bigint,text,uuid,uuid,integer)','EXECUTE')",Boolean.class));
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM pg_proc p CROSS JOIN LATERAL aclexplode(p.proacl) a WHERE p.oid='dispatch.delivery_assignment_candidates(uuid,uuid,bigint,text,uuid,uuid,integer)'::regprocedure AND a.grantee=0",Integer.class));
            assertFalse(jdbc.queryForObject("SELECT has_function_privilege(current_user,'identity.linehaul_driver_snapshot(uuid,text)','EXECUTE') OR has_function_privilege(current_user,'identity.workforce_credential_version_bound(uuid)','EXECUTE')",Boolean.class));
            fixture.staffOperator();
            try(var proof=fixture.pendingToken(fixture.rootAccount())){byte[] raw=proof.token();try{new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true).accept(proof.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned candidate reader test"));
            var system=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            String rootName=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,fixture.rootAccount());
            try(var login=system.loginIdentity(new IdentitySessionCommands.Login(rootName,password,UUID.randomUUID()))){
                var a=login.access();UUID request=UUID.randomUUID();CurrentSessionAdmission requests=(o,id)->{if(!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return new CurrentSessionAdmission.Context(a.sessionId(),a.accountId(),a.authVersion(),a.issuedAt(),a.expiresAt());};
                assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.queryForObject("SELECT dispatch.delivery_assignment_candidates(?,?,?,?,?,NULL,1)::text",String.class,a.accountId(),a.sessionId(),a.authVersion(),"TEST",UUID.randomUUID()));
                var administration=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");var workforce=new JdbcWorkforceCommands(source,administration,fixture.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
                UUID site=AssignmentPermissionCompatibilityPostgresCases.receivingSite(fixture,source,password);
                UUID staff=AssignmentPermissionCompatibilityPostgresCases.activate(source,fixture,workforce,request,"candidate-ops@example.invalid",password,WorkforceCommands.Purpose.OPERATIONS);
                var couriers=new ArrayList<UUID>();for(int i=0;i<3;i++)couriers.add(AssignmentPermissionCompatibilityPostgresCases.activate(source,fixture,workforce,request,"candidate-"+i+"@example.invalid",password,WorkforceCommands.Purpose.COURIER));
                couriers.sort(Comparator.comparing(UUID::toString));
                Instant until=Instant.now().plusSeconds(3600);
                for(String permission:List.of("SITE_READ","DELIVERY_ASSIGNMENT_READ"))LinehaulPlanningCommandPostgresCases.grant(source,request,staff,site,permission,until,administration,workforce,assignments);
                var opsSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
                // No eligible candidates is a genuinely admitted empty result.
                try(var nativeLogin=opsSessions.loginIdentity(new IdentitySessionCommands.Login("candidate-ops@example.invalid",password,UUID.randomUUID()))){
                    var issuer=StationSortingCommandPostgresCases.admission(source,nativeLogin.access());var reader=new JdbcDeliveryAssignmentCandidates(source,"TEST",()->true);
                    assertTrue(read(issuer,reader,site,null,1).items().isEmpty());
                    assertThrows(DeliveryAssignments.Failure.class,()->read(issuer,reader,UUID.randomUUID(),null,1));
                    assertThrows(DeliveryAssignments.Failure.class,()->read(issuer,reader,site,new UUID(0,0),1));
                    assertThrows(DeliveryAssignments.Failure.class,()->read(issuer,new JdbcDeliveryAssignmentCandidates(source,"TEST",()->false),site,null,1));
                }
                // Earliest account lacks READ: filter before limit, do not return an empty first page.
                for(UUID courier:couriers)LinehaulPlanningCommandPostgresCases.grant(source,request,courier,site,"SITE_READ",until,administration,workforce,assignments);
                var reads=new ArrayList<WorkforceSiteAssignments.Grant>();
                for(UUID courier:couriers.subList(1,3))reads.add(LinehaulPlanningCommandPostgresCases.grant(source,request,courier,site,"DELIVERY_ASSIGNMENT_READ",until,administration,workforce,assignments));
                try(var nativeLogin=opsSessions.loginIdentity(new IdentitySessionCommands.Login("candidate-ops@example.invalid",password,UUID.randomUUID()))){
                    var issuer=StationSortingCommandPostgresCases.admission(source,nativeLogin.access());var reader=new JdbcDeliveryAssignmentCandidates(source,"TEST",()->true);
                    var first=read(issuer,reader,site,null,1);assertEquals(List.of(couriers.get(1)),first.items().stream().map(DeliveryAssignmentCandidates.Candidate::accountId).toList());assertEquals(couriers.get(1),first.nextAfter());
                    var next=read(issuer,reader,site,first.nextAfter(),1);assertEquals(List.of(couriers.get(2)),next.items().stream().map(DeliveryAssignmentCandidates.Candidate::accountId).toList());assertNull(next.nextAfter());
                    var escaped=new AtomicReference<DeliveryAssignments.OpsAccess>();issuer.execute("scoped-issued-ops",UUID.randomUUID(),context->{escaped.set(access(issuer,context));return reader.list(escaped.get(),site,null,50);});
                    assertThrows(RuntimeException.class,()->reader.list(escaped.get(),site,null,50));
                    assertThrows(DeliveryAssignments.Failure.class,()->issuer.execute("scoped-issued-ops",UUID.randomUUID(),context->{reader.list(access(issuer,context),site,null,50);TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public int getOrder(){return Integer.MIN_VALUE;}public void beforeCommit(boolean readOnly){TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);}});return null;}));
                }
                workforce.state(request,UUID.randomUUID(),new WorkforceCommands.StateChange(couriers.get(1),4,"DISABLED","Owned candidate disable"));
                try(var nativeLogin=opsSessions.loginIdentity(new IdentitySessionCommands.Login("candidate-ops@example.invalid",password,UUID.randomUUID()))){
                    var issuer=StationSortingCommandPostgresCases.admission(source,nativeLogin.access());assertEquals(List.of(couriers.get(2)),read(issuer,new JdbcDeliveryAssignmentCandidates(source,"TEST",()->true),site,null,1).items().stream().map(DeliveryAssignmentCandidates.Candidate::accountId).toList());
                }
                var grant=reads.get(1);administration.execute(request,couriers.get(2),c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(couriers.get(2),grant.version(),"REVOKE_SITE",null,grant.id(),null,null,null,"Owned candidate revoke"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),grant.version());});
                try(var nativeLogin=opsSessions.loginIdentity(new IdentitySessionCommands.Login("candidate-ops@example.invalid",password,UUID.randomUUID()))){var issuer=StationSortingCommandPostgresCases.admission(source,nativeLogin.access());assertTrue(read(issuer,new JdbcDeliveryAssignmentCandidates(source,"TEST",()->true),site,null,1).items().isEmpty());}
                Instant expires=Instant.now().plusSeconds(4);LinehaulPlanningCommandPostgresCases.grant(source,request,couriers.getFirst(),site,"DELIVERY_ASSIGNMENT_READ",expires,administration,workforce,assignments);
                try(var nativeLogin=opsSessions.loginIdentity(new IdentitySessionCommands.Login("candidate-ops@example.invalid",password,UUID.randomUUID()))){
                    var issuer=StationSortingCommandPostgresCases.admission(source,nativeLogin.access());var reader=new JdbcDeliveryAssignmentCandidates(source,"TEST",()->true);
                    assertThrows(DeliveryAssignments.Failure.class,()->issuer.execute("scoped-issued-ops",UUID.randomUUID(),context->{
                        assertEquals(couriers.getFirst(),reader.list(access(issuer,context),site,null,1).items().getFirst().accountId());
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public int getOrder(){return Integer.MIN_VALUE;}public void beforeCommit(boolean readOnly){try{long millis=Duration.between(Instant.now(),expires.plusMillis(80)).toMillis();if(millis>0)Thread.sleep(millis);}catch(InterruptedException e){throw new IllegalStateException(e);}}});return null;
                    }));
                }
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment",Integer.class));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment_item",Integer.class));
            }
        }
    }
}
