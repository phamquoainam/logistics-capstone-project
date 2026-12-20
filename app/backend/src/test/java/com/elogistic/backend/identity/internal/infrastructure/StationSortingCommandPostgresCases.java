package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import com.elogistic.backend.orders.internal.infrastructure.*;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcHistoricalTariffServices;
import com.elogistic.backend.workflow.internal.StationSortingWorkflow;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.dispatch.api.StationSorting.Code.*;

/** Real native session/IAM and owning ports on the existing browser-produced custody.
 * The verifier boundary is scoped to this PG test; this does not replace HTTP/browser UAT. */
final class StationSortingCommandPostgresCases {
    static WorkforceSiteAssignments.Access grantAccess(StaffAdministration.Context context,WorkforceCommands.ScopePlan plan){
        return new WorkforceSiteAssignments.Access(){
            public UUID actorId(){return context.actorId();}public UUID realmId(){return context.realmId();}
            public UUID operationId(){return plan.receipt().operationId();}public UUID accountId(){return plan.receipt().targetId();}
            public UUID assignmentId(){return plan.assignmentId();}public String purpose(){return plan.purpose().name();}
            public String environment(){return context.environment();}public void requireCurrent(Object resource){plan.requireCurrent(resource);}
        };
    }
    private static StationSorting.Command command(StationSortingWorkflow.Item item,long version,String reason){
        var r=item.proposedRoute();return new StationSorting.Command(item.parcelId(),item.handlingVersion(),
            new StationSorting.RouteReference(r.destinationSiteId(),r.linkId(),r.linkVersion(),r.originSiteVersion(),r.destinationSiteVersion()),version,reason);
    }
    static StationSortingWorkflow workflow(DataSource source,OperationalStaffAdmission admission){
        var parcels=new JdbcStationParcelReads(source,true);
        var beans=new StaticListableBeanFactory();beans.addBean("routing",new JdbcStationParcelRoutingReads(source,parcels,new JdbcHistoricalTariffServices(source,true),true));
        return new StationSortingWorkflow(admission,new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),parcels,
            beans.getBeanProvider(StationParcelRoutingReads.class),new JdbcOperationsCoverageReads(source,true,"TEST"),
            new JdbcStationNetworkRoutes(source,Clock.systemUTC(),true,"TEST"),new JdbcStationSorting(source,true,"TEST"));
    }
    void exercise(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID site,Instant coverageEnds,Instant draftCoverageEnds,Instant sealCoverageEnds)throws Exception {
        var jdbc=new JdbcTemplate(source);var system=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        String rootName=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,fixture.rootAccount());
        try(var root=system.loginIdentity(new IdentitySessionCommands.Login(rootName,password,UUID.randomUUID()))){
            var claim=root.access();UUID request=UUID.randomUUID();
            CurrentSessionAdmission requests=(o,id)->{if(o!=CurrentSessionAdmission.Operation.CURRENT_SESSION||!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return new CurrentSessionAdmission.Context(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt());};
            var administration=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");
            var workforce=new JdbcWorkforceCommands(source,administration,fixture.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
            String username="sorting-"+UUID.randomUUID()+"@example.invalid";
            var invited=workforce.invite(request,UUID.randomUUID(),new WorkforceCommands.Invitation("Synthetic Sorting Staff",username,WorkforceCommands.Purpose.OPERATIONS,"Owned Sorting scope fixture"));
            var outbox=JdbcInvitationOutbox.operations(source,fixture.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2)),Clock.systemUTC());
            var lease=outbox.claim().orElseThrow();byte[] token;try(var delivery=outbox.open(lease)){token=delivery.token().clone();}outbox.complete(lease,JdbcInvitationOutbox.Outcome.SENT);
            try{new JdbcStaffInvitationActivation(source,fixture.protection(),Clock.systemUTC(),true).accept(jdbc.queryForObject("SELECT proof_id FROM identity.invitation_outbox WHERE account_id=?",UUID.class,invited.targetId()),token,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(token,(byte)0);}
            var sessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            long version=2;UUID sortGrant=null;
            for(String permission:List.of("SITE_READ","STATION_INVENTORY_READ","STATION_SORT_WRITE","STATION_MANIFEST_READ")){
                if(permission.equals("STATION_SORT_WRITE")){
                    try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                        var a=login.access();var admission=admission(source,a);var flow=workflow(source,admission);
                        var page=admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.list(c,site,null,null,25));
                        assertEquals(2,page.total());assertTrue(page.items().stream().noneMatch(StationSortingWorkflow.Item::canWrite));
                        assertEquals(AUTHORITY_REQUIRED,assertThrows(StationSorting.Failure.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,UUID.randomUUID(),command(page.items().getFirst(),0,null)))).code());
                    }
                }
                Instant from=Instant.now().truncatedTo(ChronoUnit.MICROS),until=from.plusSeconds(3600);
                var input=new WorkforceCommands.ScopeMutation(invited.targetId(),version,"GRANT_SITE",site,null,permission,from,until,"Owned finite Sorting permission");
                UUID key=UUID.randomUUID();var granted=administration.execute(request,invited.targetId(),c->{var plan=workforce.prepareScope(c,key,input);return assignments.grant(grantAccess(c,plan),new WorkforceSiteAssignments.GrantInput(site,permission,from,until));});
                if(permission.equals("STATION_SORT_WRITE"))sortGrant=granted.id();version++;
            }
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                var admission=admission(source,login.access());var flow=workflow(source,admission);
                var page=admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.list(c,site,null,null,25));
                assertEquals(2,page.total());assertTrue(page.items().stream().allMatch(i->i.canWrite()&&i.readiness().equals("UNSORTED")));
                var first=page.items().getFirst();UUID key=UUID.randomUUID();var initial=command(first,0,null);
                var manifestFlow=StationManifestCommandPostgresCases.workflow(source,admission);
                assertEquals(0,admission.execute("scoped-issued-ops",UUID.randomUUID(),c->manifestFlow.eligible(c,site,initial.route(),null,null,null,25)).total(),"Genuinely held but unsorted Parcels must not be offered for Manifest allocation");
                var committed=admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,key,initial));
                assertFalse(committed.receipt().replayed());assertEquals(1,committed.decision().version());assertEquals(first.parcelId(),committed.decision().parcelId());
                assertEquals("ARGO-SIM-COVERAGE-1",committed.decision().bookingDatasetVersion());
                var replay=admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,key,initial));
                assertTrue(replay.receipt().replayed());assertEquals(committed.decision(),replay.decision());
                assertEquals(committed.decision(),admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.recover(c,site,key)).decision());
                assertEquals(RESOURCE_NOT_FOUND,assertThrows(StationSorting.Failure.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.recover(c,site,UUID.randomUUID()))).code());
                assertEquals(IDEMPOTENCY_CONFLICT,assertThrows(StationSorting.Failure.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,key,command(first,0,"Changed body")))).code());
                assertEquals(PRECONDITION_STALE,assertThrows(StationSorting.Failure.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,UUID.randomUUID(),initial))).code());
                assertEquals(VALIDATION_FAILED,assertThrows(StationSorting.Failure.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,UUID.randomUUID(),command(first,1,null)))).code());
                var route=initial.route();var stale=new StationSorting.Command(first.parcelId(),1,new StationSorting.RouteReference(route.destinationSiteId(),route.linkId(),route.linkVersion()+1,route.originSiteVersion(),route.destinationSiteVersion()),1,"Owned stale route rejection");
                assertEquals(ROUTE_STALE,assertThrows(StationSorting.Failure.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,UUID.randomUUID(),stale))).code());
                // A failure raised by a deferred audit trigger must roll back decision, pointer and receipt together.
                UUID faultKey=UUID.randomUUID();fixture.database().ownerExecute("CREATE FUNCTION dispatch.reject_sort_commit_test() RETURNS TRIGGER LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'SYNTHETIC_SORT_COMMIT_FAILURE';END $$;CREATE CONSTRAINT TRIGGER reject_sort_commit_test AFTER INSERT ON dispatch.station_command_audit DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.reject_sort_commit_test()");
                try{assertThrows(RuntimeException.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,faultKey,command(first,1,"Owned late audit rollback"))));}
                finally{fixture.database().ownerExecute("DROP TRIGGER reject_sort_commit_test ON dispatch.station_command_audit;DROP FUNCTION dispatch.reject_sort_commit_test()");}
                assertEquals(1,admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.detail(c,site,first.parcelId())).currentDecision().version());
                assertEquals(RESOURCE_NOT_FOUND,assertThrows(StationSorting.Failure.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.recover(c,site,faultKey))).code());
                // Both same-key requests return the same committed target; one is a replay.
                UUID raceKey=UUID.randomUUID();var second=page.items().get(1);var secondCommand=command(second,0,null);
                try(var pool=Executors.newFixedThreadPool(2)){
                    var ready=new CountDownLatch(2);var go=new CountDownLatch(1);var futures=new ArrayList<Future<StationSorting.Result>>();
                    for(int i=0;i<2;i++)futures.add(pool.submit(()->{ready.countDown();assertTrue(go.await(5,TimeUnit.SECONDS));return admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,raceKey,secondCommand));}));
                    assertTrue(ready.await(5,TimeUnit.SECONDS));go.countDown();var one=futures.getFirst().get(15,TimeUnit.SECONDS);var two=futures.get(1).get(15,TimeUnit.SECONDS);
                    assertEquals(one.decision(),two.decision());assertNotEquals(one.receipt().replayed(),two.receipt().replayed());
                }
                // Distinct operation keys with the same optimistic version cannot both commit.
                var res=command(first,1,"Owned concurrent re-sort");
                try(var pool=Executors.newFixedThreadPool(2)){
                    var ready=new CountDownLatch(2);var go=new CountDownLatch(1);var futures=new ArrayList<Future<Object>>();
                    for(int i=0;i<2;i++)futures.add(pool.submit(()->{ready.countDown();assertTrue(go.await(5,TimeUnit.SECONDS));try{return admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,UUID.randomUUID(),res));}catch(StationSorting.Failure failure){return failure.code();}}));
                    assertTrue(ready.await(5,TimeUnit.SECONDS));go.countDown();var outcomes=List.of(futures.getFirst().get(15,TimeUnit.SECONDS),futures.get(1).get(15,TimeUnit.SECONDS));
                    assertEquals(1,outcomes.stream().filter(StationSorting.Result.class::isInstance).count());assertEquals(1,outcomes.stream().filter(PRECONDITION_STALE::equals).count());
                }
                var current=admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.detail(c,site,first.parcelId()));assertEquals("READY",current.readiness());assertEquals(2,current.currentDecision().version());
                var history=admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.history(c,site,first.parcelId(),null,1));assertEquals(2,history.items().getFirst().version());assertEquals(2L,history.nextBeforeVersion());
                var older=admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.history(c,site,first.parcelId(),history.nextBeforeVersion(),1));assertEquals(1,older.items().getFirst().version());assertNull(older.nextBeforeVersion());
                try(var owner=fixture.database().migrationConnection();var q=owner.createStatement()){
                    q.execute("SET ROLE "+fixture.database().owner());
                    for(String table:List.of("station_sort_decision","station_command_receipt","station_command_audit"))try(var rows=q.executeQuery("SELECT count(*) FROM dispatch."+table)){assertTrue(rows.next());assertEquals(3,rows.getInt(1));}
                    try(var rows=q.executeQuery("SELECT count(*) FROM dispatch.station_parcel_allocation")){assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
                }
                var revoke=new WorkforceCommands.ScopeMutation(invited.targetId(),1,"REVOKE_SITE",null,sortGrant,null,null,null,"Owned Sorting revoke denial");
                administration.execute(request,invited.targetId(),c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),revoke);return assignments.revoke(grantAccess(c,plan),1);});
                assertThrows(IdentityCommandFailure.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.detail(c,site,first.parcelId())));
            }
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                var admission=admission(source,login.access());var flow=workflow(source,admission);
                var item=admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.list(c,site,null,null,25)).items().getFirst();assertFalse(item.canWrite());
                assertEquals(AUTHORITY_REQUIRED,assertThrows(StationSorting.Failure.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,UUID.randomUUID(),command(item,item.currentDecision().version(),"Owned revoked permission rejection")))).code());
            }
            // Genuine finite grant expires after the decision was staged, immediately before commit.
            Instant from=Instant.now().truncatedTo(ChronoUnit.MICROS),until=from.plusSeconds(8);
            var shortGrant=new WorkforceCommands.ScopeMutation(invited.targetId(),version+1,"GRANT_SITE",site,null,"STATION_SORT_WRITE",from,until,"Owned Sorting real late expiry");
            var shortAssignment=administration.execute(request,invited.targetId(),c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),shortGrant);return assignments.grant(grantAccess(c,plan),new WorkforceSiteAssignments.GrantInput(site,"STATION_SORT_WRITE",from,until));});
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                var admission=admission(source,login.access());var flow=workflow(source,admission);
                var item=admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.list(c,site,null,null,25)).items().getFirst();assertTrue(item.canWrite());UUID lateKey=UUID.randomUUID();
                var staged=new java.util.concurrent.atomic.AtomicBoolean();
                RuntimeException denied=assertThrows(RuntimeException.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->{
                    var result=flow.confirm(c,site,lateKey,command(item,item.currentDecision().version(),"Owned late permission expiry rollback"));staged.set(true);
                    org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                        @Override public int getOrder(){return Integer.MIN_VALUE;}
                        @Override public void beforeCommit(boolean readOnly){long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);while(Instant.now().isBefore(until.plusMillis(500))){assertTrue(System.nanoTime()<deadline,"SORTING_REAL_EXPIRY_DEADLINE");try{Thread.sleep(20);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError(interrupted);}}}
                    });return result;
                }));assertTrue(staged.get(),"The real command must reach its staged result before the finite grant expires");
                boolean classified=false;for(Throwable cause=denied;cause!=null;cause=cause.getCause())if(cause instanceof java.sql.SQLException sql&&sql.getMessage().lines().findFirst().orElse("").equals("ERROR: AUTHORITY_REQUIRED"))classified=true;
                assertTrue(classified,"Deferred real-expiry failure must be the owner authority guard");
                assertEquals(item.currentDecision().version(),admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.detail(c,site,item.parcelId())).currentDecision().version());
                assertEquals(RESOURCE_NOT_FOUND,assertThrows(StationSorting.Failure.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.recover(c,site,lateKey))).code());
                try(var owner=fixture.database().migrationConnection();var q=owner.createStatement()){
                    q.execute("SET ROLE "+fixture.database().owner());for(String table:List.of("station_sort_decision","station_command_receipt","station_command_audit"))try(var rows=q.executeQuery("SELECT count(*) FROM dispatch."+table)){assertTrue(rows.next());assertEquals(3,rows.getInt(1));}
                }
            }
            var revokeShort=new WorkforceCommands.ScopeMutation(invited.targetId(),1,"REVOKE_SITE",null,shortAssignment.id(),null,null,null,"Owned completed finite-grant cleanup");
            administration.execute(request,invited.targetId(),c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),revokeShort);return assignments.revoke(grantAccess(c,plan),1);});
            Instant nextFrom=Instant.now().truncatedTo(ChronoUnit.MICROS),nextUntil=nextFrom.plusSeconds(3600);
            var continuing=new WorkforceCommands.ScopeMutation(invited.targetId(),version+3,"GRANT_SITE",site,null,"STATION_SORT_WRITE",nextFrom,nextUntil,"Owned Sorting Coverage expiry verification");
            administration.execute(request,invited.targetId(),c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),continuing);return assignments.grant(grantAccess(c,plan),new WorkforceSiteAssignments.GrantInput(site,"STATION_SORT_WRITE",nextFrom,nextUntil));});
            // Prepare authentication and the read-only command before approaching the real Coverage boundary.
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                var admission=admission(source,login.access());var flow=workflow(source,admission);
                var item=admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.list(c,site,null,null,25)).items().getFirst();UUID lateKey=UUID.randomUUID();
                var original=command(item,item.currentDecision().version(),"Owned real Coverage expiry rollback");var staged=new java.util.concurrent.atomic.AtomicBoolean();
                // Keep the same real boundary and finite deadlines; login/list are outside this final staging window.
                long windowDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);
                while(Instant.now().isBefore(coverageEnds.minusSeconds(5))){assertTrue(System.nanoTime()<windowDeadline,"SORTING_COVERAGE_WINDOW_DEADLINE");Thread.sleep(25);}
                assertTrue(Instant.now().isBefore(coverageEnds.minusSeconds(2)),"The initial finite Coverage must still be active before staging");
                RuntimeException denied=assertThrows(RuntimeException.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->{
                    var result=flow.confirm(c,site,lateKey,original);staged.set(true);assertTrue(result.decision().decidedAt().isBefore(coverageEnds));
                    var live=new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST").read(new StationInventory.Access(){
                        public UUID accountId(){admission.requireCurrent(c);return c.actor().accountId();}public void requireCurrent(Object resource){admission.requireCurrent(c,resource);}
                    },site,view->new JdbcOperationsCoverageReads(source,true,"TEST").resolve(view::requireCurrent,item.proposedRoute().originAreaCode(),item.proposedRoute().destinationAreaCode(),item.proposedRoute().serviceCode()));
                    assertEquals(coverageEnds,live.validity().effectiveTo(),"The staged command uses the real first published window");
                    org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                        @Override public int getOrder(){return Integer.MIN_VALUE;}
                        @Override public void beforeCommit(boolean readOnly){long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);while(Instant.now().isBefore(coverageEnds.plusMillis(500))){assertTrue(System.nanoTime()<deadline,"SORTING_REAL_COVERAGE_EXPIRY_DEADLINE");try{Thread.sleep(20);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError(interrupted);}}}
                    });return result;
                }));assertTrue(staged.get(),()->"SORTING_EXPECTED_STAGED_BEFORE_EXPIRY_BUT_"+denied.getClass().getSimpleName());boolean classified=false;
                for(Throwable cause=denied;cause!=null;cause=cause.getCause())if(cause instanceof java.sql.SQLException sql&&sql.getMessage().lines().findFirst().orElse("").equals("ERROR: ROUTE_STALE"))classified=true;
                assertTrue(classified,"Deferred native completion must reject the expired producer Coverage window");
                assertEquals(item.currentDecision().version(),admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.detail(c,site,item.parcelId())).currentDecision().version());
                assertEquals(RESOURCE_NOT_FOUND,assertThrows(StationSorting.Failure.class,()->admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.recover(c,site,lateKey))).code());
                try(var owner=fixture.database().migrationConnection();var q=owner.createStatement()){
                    q.execute("SET ROLE "+fixture.database().owner());for(String table:List.of("station_sort_decision","station_command_receipt","station_command_audit"))try(var rows=q.executeQuery("SELECT count(*) FROM dispatch."+table)){assertTrue(rows.next());assertEquals(3,rows.getInt(1));}
                }
                var recovered=admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,lateKey,original));
                assertFalse(recovered.receipt().replayed());assertEquals(item.currentDecision().version()+1,recovered.decision().version());
                assertTrue(admission.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.confirm(c,site,lateKey,original)).receipt().replayed());
            }
            new StationManifestCommandPostgresCases().exercise(fixture,source,password,site,invited.targetId(),username,request,administration,workforce,assignments,draftCoverageEnds,sealCoverageEnds);
            new LinehaulPlanningCommandPostgresCases().exercise(fixture,source,password,site,invited.targetId(),username,request,administration,workforce,assignments);
        }
    }
    static JdbcOperationalStaffAdmission admission(DataSource source,IdentitySessionCommands.AccessGrant access){
        return admission(source, access, () -> false);
    }
    static JdbcOperationalStaffAdmission admission(DataSource source, IdentitySessionCommands.AccessGrant access,
                                                   java.util.function.BooleanSupplier pickupCollection) {
        return new JdbcOperationalStaffAdmission(source,token->{if(!"scoped-issued-ops".equals(token))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return new CustomerAccessVerifier.Claim(access.sessionId(),access.accountId(),access.authVersion(),access.issuedAt(),access.expiresAt());},(request,session)->assertEquals(access.sessionId(),session),Clock.systemUTC(),pickupCollection);
    }
}
