package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcStationParcelReads;
import com.elogistic.backend.workflow.internal.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.dispatch.api.StationManifest.Code.*;

/** Scoped PG continuation on the same genuine Booking/Intake/Sorting cohort.
 * Uses actual native session/IAM producers; does not claim Manifest HTTP/browser UAT. */
final class StationManifestCommandPostgresCases {
    private static <T>T run(JdbcOperationalStaffAdmission admission,Function<OperationalStaffAdmission.Context,T> work){return admission.execute("scoped-issued-ops",UUID.randomUUID(),work);}
    static StationManifestWorkflow workflow(DataSource source,JdbcOperationalStaffAdmission admission){
        return new StationManifestWorkflow(admission,new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),new JdbcStationManifest(source,true,"TEST"),
            StationSortingCommandPostgresCases.workflow(source,admission),new JdbcStationParcelReads(source,true),new JdbcOperationsCoverageReads(source,true,"TEST"));
    }
    private static StationSorting.RouteReference reference(StationNetworkRoutes.Route route){return new StationSorting.RouteReference(route.destinationSiteId(),route.linkId(),route.linkVersion(),route.originSiteVersion(),route.destinationSiteVersion());}
    private static List<StationManifest.Selection> selections(StationManifestWorkflow.Eligible page){return page.items().stream().map(row->{var item=row.reference();return new StationManifest.Selection(item.parcelId(),item.decisionId(),item.decisionVersion(),item.handlingVersion());}).sorted(Comparator.comparing(item->item.parcelId().toString())).toList();}
    private static StationManifest.Command command(StationManifest.Snapshot snapshot,List<StationManifest.Selection> items){return new StationManifest.Command(snapshot.id(),snapshot.version(),reference(snapshot.route()),items);}
    private static WorkforceSiteAssignments.Grant grant(DataSource source,UUID request,UUID staff,UUID site,String permission,Instant from,Instant until,
        JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,JdbcWorkforceSiteAssignments assignments){
        var queries=new JdbcWorkforceQueries(source,administration);
        return administration.execute(request,staff,c->{long version=queries.detail(c,staff).version();var input=new WorkforceCommands.ScopeMutation(staff,version,"GRANT_SITE",site,null,permission,from,until,"Owned Manifest finite permission");var plan=workforce.prepareScope(c,UUID.randomUUID(),input);return assignments.grant(StationSortingCommandPostgresCases.grantAccess(c,plan),new WorkforceSiteAssignments.GrantInput(site,permission,from,until));});
    }
    private static void revoke(UUID request,UUID staff,UUID grant,JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,JdbcWorkforceSiteAssignments assignments){
        administration.execute(request,staff,c->{var input=new WorkforceCommands.ScopeMutation(staff,1,"REVOKE_SITE",null,grant,null,null,null,"Owned Manifest permission revocation");var plan=workforce.prepareScope(c,UUID.randomUUID(),input);return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),1);});
    }
    void exercise(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID site,UUID staff,String username,UUID request,
        JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,JdbcWorkforceSiteAssignments assignments,UUID expiredSortGrant)throws Exception{
        revoke(request,staff,expiredSortGrant,administration,workforce,assignments);
        Instant from=Instant.now().truncatedTo(ChronoUnit.MICROS),until=from.plusSeconds(3600);
        grant(source,request,staff,site,"STATION_SORT_WRITE",from,until,administration,workforce,assignments);
        var sessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
            var admission=StationSortingCommandPostgresCases.admission(source,login.access());var flow=workflow(source,admission);
            assertTrue(run(admission,c->flow.list(c,site,null,null,null,null,null,25)).items().isEmpty());
            var route=run(admission,c->flow.routes(c,site,null,25)).items().getFirst();var empty=new StationManifest.Command(null,0,reference(route),List.of());
            assertEquals(AUTHORITY_REQUIRED,assertThrows(StationManifest.Failure.class,()->run(admission,c->flow.command(c,site,UUID.randomUUID(),"CREATE",empty))).code());
            assertThrows(StationInventory.Failure.class,()->run(admission,c->flow.list(c,UUID.randomUUID(),null,null,null,null,null,25)));
        }
        var writeGrant=grant(source,request,staff,site,"STATION_MANIFEST_WRITE",from,until,administration,workforce,assignments);
        StationManifest.Result created;UUID createKey=UUID.randomUUID();
        try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
            var admission=StationSortingCommandPostgresCases.admission(source,login.access());var flow=workflow(source,admission);
            var route=run(admission,c->flow.routes(c,site,null,25)).items().getFirst();var empty=new StationManifest.Command(null,0,reference(route),List.of());
            created=run(admission,c->flow.command(c,site,createKey,"CREATE",empty));assertEquals("DRAFT",created.manifest().state());assertTrue(created.manifest().items().isEmpty());
            assertEquals(AUTHORITY_REQUIRED,assertThrows(StationManifest.Failure.class,()->run(admission,c->flow.command(c,site,UUID.randomUUID(),"SEAL",command(created.manifest(),List.of())))).code());
        }
        grant(source,request,staff,site,"STATION_MANIFEST_SEAL",from,until,administration,workforce,assignments);
        try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
            var admission=StationSortingCommandPostgresCases.admission(source,login.access());var flow=workflow(source,admission);var sorting=StationSortingCommandPostgresCases.workflow(source,admission);
            var draft=created.manifest();var route=reference(draft.route());
            var read=run(admission,c->flow.detail(c,site,draft.id()));assertTrue(read.canWrite());assertTrue(read.canSeal());assertEquals(draft,read.manifest());
            assertEquals(STATE_CONFLICT,assertThrows(StationManifest.Failure.class,()->run(admission,c->flow.command(c,site,UUID.randomUUID(),"SEAL",command(draft,List.of())))).code());
            var available=run(admission,c->flow.eligible(c,site,route,draft.id(),null,null,25));assertEquals(2,available.total());var exact=selections(available);assertEquals(2,exact.size());
            var wrongRoute=new StationSorting.RouteReference(route.destinationSiteId(),route.linkId(),route.linkVersion()+1,route.originSiteVersion(),route.destinationSiteVersion());
            assertEquals(ROUTE_STALE,assertThrows(StationManifest.Failure.class,()->run(admission,c->flow.command(c,site,UUID.randomUUID(),"REPLACE",new StationManifest.Command(draft.id(),draft.version(),wrongRoute,exact)))).code());
            var foreign=new StationManifest.Selection(UUID.randomUUID(),exact.getFirst().decisionId(),exact.getFirst().decisionVersion(),1);
            assertEquals(StationSorting.Code.RESOURCE_NOT_FOUND,assertThrows(StationSorting.Failure.class,()->run(admission,c->flow.command(c,site,UUID.randomUUID(),"REPLACE",command(draft,List.of(foreign))))).code());
            var duplicate=new StationManifest.Command(draft.id(),draft.version(),route,List.of(exact.getFirst(),exact.getFirst()));
            assertEquals(VALIDATION_FAILED,assertThrows(StationManifest.Failure.class,()->run(admission,c->flow.command(c,site,UUID.randomUUID(),"REPLACE",duplicate))).code());
            UUID replaceKey=UUID.randomUUID();var replaced=run(admission,c->flow.command(c,site,replaceKey,"REPLACE",command(draft,exact)));assertEquals(2,replaced.manifest().items().size());assertEquals(2,replaced.manifest().version());
            var replay=run(admission,c->flow.command(c,site,replaceKey,"REPLACE",command(draft,exact)));assertTrue(replay.receipt().replayed());assertEquals(replaced.manifest(),replay.manifest());
            assertEquals(IDEMPOTENCY_CONFLICT,assertThrows(StationManifest.Failure.class,()->run(admission,c->flow.command(c,site,replaceKey,"REPLACE",command(draft,List.of())))).code());
            assertEquals(PRECONDITION_STALE,assertThrows(StationManifest.Failure.class,()->run(admission,c->flow.command(c,site,UUID.randomUUID(),"REPLACE",command(draft,exact)))).code());
            var sorted=run(admission,c->sorting.detail(c,site,exact.getFirst().parcelId()));assertEquals("ALLOCATED",sorted.readiness());
            var reSort=new StationSorting.Command(sorted.parcelId(),sorted.handlingVersion(),route,sorted.currentDecision().version(),"Owned allocated re-sort rejection");
            assertEquals(StationSorting.Code.STATE_CONFLICT,assertThrows(StationSorting.Failure.class,()->run(admission,c->sorting.confirm(c,site,UUID.randomUUID(),reSort))).code());
            var remaining=List.of(exact.get(1));var removed=run(admission,c->flow.command(c,site,UUID.randomUUID(),"REPLACE",command(replaced.manifest(),remaining)));
            var resorted=run(admission,c->sorting.confirm(c,site,UUID.randomUUID(),reSort));assertEquals(exact.getFirst().decisionVersion()+1,resorted.decision().version());
            assertEquals(StationSorting.Code.PRECONDITION_STALE,assertThrows(StationSorting.Failure.class,()->run(admission,c->flow.command(c,site,UUID.randomUUID(),"REPLACE",command(removed.manifest(),exact)))).code());
            var fresh=selections(run(admission,c->flow.eligible(c,site,route,removed.manifest().id(),null,null,25)));assertEquals(2,fresh.size());
            // Two independent Drafts compete for the same released, freshly sorted Parcel.
            var empty=new StationManifest.Command(null,0,route,List.of());
            var left=run(admission,c->flow.command(c,site,UUID.randomUUID(),"CREATE",empty));var right=run(admission,c->flow.command(c,site,UUID.randomUUID(),"CREATE",empty));
            var contested=fresh.stream().filter(item->item.parcelId().equals(exact.getFirst().parcelId())).toList();
            StationManifest.Result winner;
            try(var pool=Executors.newFixedThreadPool(2)){
                var ready=new CountDownLatch(2);var go=new CountDownLatch(1);var futures=new ArrayList<Future<Object>>();
                for(var target:List.of(left.manifest(),right.manifest()))futures.add(pool.submit(()->{ready.countDown();assertTrue(go.await(5,TimeUnit.SECONDS));try{return run(admission,c->flow.command(c,site,UUID.randomUUID(),"REPLACE",command(target,contested)));}catch(StationManifest.Failure failure){return failure.code();}}));
                assertTrue(ready.await(5,TimeUnit.SECONDS));go.countDown();var results=List.of(futures.getFirst().get(15,TimeUnit.SECONDS),futures.get(1).get(15,TimeUnit.SECONDS));
                assertEquals(1,results.stream().filter(StationManifest.Result.class::isInstance).count());assertEquals(1,results.stream().filter(STATE_CONFLICT::equals).count());winner=(StationManifest.Result)results.stream().filter(StationManifest.Result.class::isInstance).findFirst().orElseThrow();
            }
            run(admission,c->flow.command(c,site,UUID.randomUUID(),"REPLACE",command(winner.manifest(),List.of())));
            var finalDraft=run(admission,c->flow.command(c,site,UUID.randomUUID(),"REPLACE",command(removed.manifest(),fresh)));
            assertEquals(2,run(admission,c->flow.detail(c,site,finalDraft.manifest().id())).parcels().size());
            assertEquals(0,run(admission,c->flow.eligible(c,site,route,left.manifest().id(),null,null,25)).total());
            // A late failed Seal audit must undo its event, new revision, allocations and receipt.
            UUID fault=UUID.randomUUID();fixture.database().ownerExecute("CREATE FUNCTION dispatch.reject_manifest_commit_test() RETURNS TRIGGER LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'SYNTHETIC_MANIFEST_COMMIT_FAILURE';END $$;CREATE CONSTRAINT TRIGGER reject_manifest_commit_test AFTER INSERT ON dispatch.station_command_audit DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.reject_manifest_commit_test()");
            try{assertThrows(RuntimeException.class,()->run(admission,c->flow.command(c,site,fault,"SEAL",command(finalDraft.manifest(),fresh))));}
            finally{fixture.database().ownerExecute("DROP TRIGGER reject_manifest_commit_test ON dispatch.station_command_audit;DROP FUNCTION dispatch.reject_manifest_commit_test()");}
            assertEquals(finalDraft.manifest(),run(admission,c->flow.detail(c,site,finalDraft.manifest().id())).manifest());
            assertEquals(RESOURCE_NOT_FOUND,assertThrows(StationManifest.Failure.class,()->run(admission,c->flow.recover(c,site,fault))).code());assertSeals(fixture,0);
            UUID sealKey=UUID.randomUUID();StationManifest.Result sealed;
            try(var pool=Executors.newFixedThreadPool(2)){
                var ready=new CountDownLatch(2);var go=new CountDownLatch(1);var futures=new ArrayList<Future<StationManifest.Result>>();
                for(int i=0;i<2;i++)futures.add(pool.submit(()->{ready.countDown();assertTrue(go.await(5,TimeUnit.SECONDS));return run(admission,c->flow.command(c,site,sealKey,"SEAL",command(finalDraft.manifest(),fresh)));}));
                assertTrue(ready.await(5,TimeUnit.SECONDS));go.countDown();sealed=futures.getFirst().get(15,TimeUnit.SECONDS);var other=futures.get(1).get(15,TimeUnit.SECONDS);assertEquals(sealed.manifest(),other.manifest());assertNotEquals(sealed.receipt().replayed(),other.receipt().replayed());
            }
            assertEquals("SEALED",sealed.manifest().state());assertEquals(2,sealed.manifest().items().size());assertNotNull(sealed.manifest().seal());assertSeals(fixture,1);
            assertEquals(sealed.manifest(),run(admission,c->flow.recover(c,site,sealKey)).manifest());
            assertEquals(STATE_CONFLICT,assertThrows(StationManifest.Failure.class,()->run(admission,c->flow.command(c,site,UUID.randomUUID(),"REPLACE",command(sealed.manifest(),List.of())))).code());
            assertEquals(STATE_CONFLICT,assertThrows(StationManifest.Failure.class,()->run(admission,c->flow.command(c,site,UUID.randomUUID(),"SEAL",command(sealed.manifest(),fresh)))).code());
            var now=run(admission,c->sorting.detail(c,site,contested.getFirst().parcelId()));
            assertEquals(StationSorting.Code.STATE_CONFLICT,assertThrows(StationSorting.Failure.class,()->run(admission,c->sorting.confirm(c,site,UUID.randomUUID(),new StationSorting.Command(now.parcelId(),1,route,now.currentDecision().version(),"Owned sealed allocation rejection")))).code());
            var original=run(admission,c->flow.command(c,site,createKey,"CREATE",empty));assertTrue(original.receipt().replayed());assertEquals(created.manifest(),original.manifest());
            var page=run(admission,c->flow.list(c,site,null,"SEALED",route.linkId(),route.destinationSiteId(),null,1));assertEquals(1,page.total());assertEquals(sealed.manifest().id(),page.items().getFirst().id());
            var detail=run(admission,c->flow.detail(c,site,sealed.manifest().id()));assertEquals(sealed.manifest(),detail.manifest());assertEquals(2,detail.parcels().size());
            var all=run(admission,c->flow.list(c,site,null,null,null,null,null,1));assertEquals(3,all.total());assertNotNull(all.nextAfter());
            var next=run(admission,c->flow.list(c,site,null,null,null,null,all.nextAfter(),1));assertEquals(3,next.total());assertNotEquals(all.items().getFirst().id(),next.items().getFirst().id());
            assertEquals(1,run(admission,c->flow.list(c,site,sealed.manifest().code(),null,null,null,null,25)).total());
            try(var owner=fixture.database().migrationConnection();var q=owner.createStatement()){
                q.execute("SET ROLE "+fixture.database().owner());
                try(var rows=q.executeQuery("SELECT count(*) FILTER(WHERE state='SEALED'),count(*) FILTER(WHERE state='DRAFT') FROM dispatch.station_parcel_allocation")){assertTrue(rows.next());assertEquals(2,rows.getInt(1));assertEquals(0,rows.getInt(2));}
                assertEquals("42501",assertThrows(java.sql.SQLException.class,()->q.execute("UPDATE dispatch.station_manifest_seal SET sealed_at=sealed_at" )).getSQLState());
            }
        }
        // Native revoke invalidates prior session versions and denies fresh write authority.
        revoke(request,staff,writeGrant.id(),administration,workforce,assignments);
        try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
            var admission=StationSortingCommandPostgresCases.admission(source,login.access());var flow=workflow(source,admission);var route=run(admission,c->flow.routes(c,site,null,25)).items().getFirst();
            assertEquals(AUTHORITY_REQUIRED,assertThrows(StationManifest.Failure.class,()->run(admission,c->flow.command(c,site,UUID.randomUUID(),"CREATE",new StationManifest.Command(null,0,reference(route),List.of())))).code());
        }
    }
    private static void assertSeals(AdminOnboardingPostgresFixture fixture,int expected)throws Exception{
        try(var owner=fixture.database().migrationConnection();var q=owner.createStatement()){q.execute("SET ROLE "+fixture.database().owner());try(var rows=q.executeQuery("SELECT count(*) FROM dispatch.station_manifest_seal")){assertTrue(rows.next());assertEquals(expected,rows.getInt(1));}}
    }
}
