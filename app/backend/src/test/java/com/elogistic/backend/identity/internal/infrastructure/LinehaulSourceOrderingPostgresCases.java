package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.internal.infrastructure.*;
import com.elogistic.backend.finance.internal.infrastructure.*;
import com.elogistic.backend.merchant.internal.infrastructure.*;
import com.elogistic.backend.workflow.internal.*;
import com.elogistic.backend.workflow.internal.web.OperationalStationHttp;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Two real producer transactions on genuine browser-booked/intake/sort/seal
 * cohorts. Native verifier/checklist inputs are isolated component fixtures,
 * never real Mobile or original5743 runtime acceptance. */
final class LinehaulSourceOrderingPostgresCases {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final class ObservedSource extends DelegatingDataSource {
        final Map<String,Integer> pids=new ConcurrentHashMap<>();
        final CountDownLatch secondConnected=new CountDownLatch(1);
        ObservedSource(DataSource target){super(target);}
        @Override public Connection getConnection()throws SQLException{
            var connection=super.getConnection();var thread=Thread.currentThread().getName();
            if(thread.startsWith("linehaul-source-writer-")){
                pids.put(thread,connection.unwrap(org.postgresql.PGConnection.class).getBackendPID());
                if(thread.endsWith("2"))secondConnected.countDown();
            }return connection;
        }
    }
    private static MockHttpServletRequest request(Object input,long version){
        var r=new MockHttpServletRequest();r.setMethod("POST");r.setContentType("application/json");
        r.addHeader("Idempotency-Key",UUID.randomUUID().toString());r.addHeader("If-Match","\"i"+version+"\"");
        r.setContent(JSON.writeValueAsString(input).getBytes(StandardCharsets.UTF_8));return r;
    }
    private static StationSorting.RouteReference ref(StationNetworkRoutes.Route r){return new StationSorting.RouteReference(r.destinationSiteId(),r.linkId(),r.linkVersion(),r.originSiteVersion(),r.destinationSiteVersion());}
    private static String name(AdminOnboardingPostgresFixture f,UUID account)throws Exception{
        try(var c=f.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+f.database().owner());try(var q=c.prepareStatement("SELECT coalesce(p.exact_email,a.username) FROM identity.user_account a LEFT JOIN identity.local_staff_principal p ON p.account_id=a.id WHERE a.id=?")){
                q.setObject(1,account);try(var r=q.executeQuery()){assertTrue(r.next());return r.getString(1);}
            }
        }
    }
    private static UUID one(AdminOnboardingPostgresFixture f,String sql,UUID site)throws Exception{
        try(var c=f.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+f.database().owner());try(var q=c.prepareStatement(sql)){q.setObject(1,site);try(var r=q.executeQuery()){assertTrue(r.next());UUID id=r.getObject(1,UUID.class);assertFalse(r.next());return id;}}
        }
    }
    private static Map<String,String> immutable(AdminOnboardingPostgresFixture f)throws Exception{
        var result=new TreeMap<String,String>();try(var c=f.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+f.database().owner());
            for(String table:List.of("orders.pilot_shipment","orders.pilot_parcel","orders.pilot_tracking_event","orders.pilot_parcel_event","pricing.pilot_quote","finance.pilot_shipping_obligation","dispatch.station_manifest","dispatch.station_manifest_revision","dispatch.station_manifest_item","dispatch.station_manifest_seal"))
                try(var r=s.executeQuery("SELECT coalesce(md5(jsonb_agg(to_jsonb(x) ORDER BY to_jsonb(x)::text)::text),'EMPTY') FROM "+table+" x")){assertTrue(r.next());result.put(table,r.getString(1));}
        }return result;
    }
    private static LinehaulHandover.OpsAccess access(JdbcOperationalStaffAdmission a,OperationalStaffAdmission.Context c){return new LinehaulHandover.OpsAccess(){
        public UUID accountId(){a.requireCurrent(c);return c.actor().accountId();}public UUID sessionId(){a.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){a.requireCurrent(c);return c.actor().securityVersion();}public UUID requestId(){a.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){a.requireCurrent(c,resource);}
    };}
    private static LinehaulHandover.CourierAccess access(JdbcCourierAdmission a,CourierAdmission.Context c){return new LinehaulHandover.CourierAccess(){
        public UUID accountId(){a.requireCurrent(c);return c.actor().accountId();}public UUID sessionId(){a.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){a.requireCurrent(c);return c.actor().securityVersion();}public UUID requestId(){a.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){a.requireCurrent(c,resource);}
    };}
    private static LinehaulPlanningWorkflow planning(DataSource source,JdbcOperationalStaffAdmission ops,JdbcCourierAdmission courier){return new LinehaulPlanningWorkflow(ops,courier,new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),new JdbcLinehaulPlanning(source,true,"TEST"),new JdbcStationParcelReads(source,true),new JdbcOperationsCoverageReads(source,true,"TEST"),true);}
    private static <T>T ops(JdbcOperationalStaffAdmission a,Function<OperationalStaffAdmission.Context,T> work){return a.execute("scoped-issued-ops",UUID.randomUUID(),work);}
    private static <T>T courier(JdbcCourierAdmission a,Function<CourierAdmission.Context,T> work){return a.execute("scoped-source-driver",UUID.randomUUID(),work);}
    private static LinehaulHandover.Result result(LinehaulHandover.View v){return new LinehaulHandover.Result(v.workspace(),v.receipt());}
    private static void ensureGrant(DataSource source,UUID request,UUID staff,UUID site,String permission,
        JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,JdbcWorkforceSiteAssignments assignments){
        var existing=administration.execute(request,staff,c->{
            var principal=new JdbcWorkforceQueries(source,administration).detail(c,staff);
            return assignments.list(new WorkforceSiteAssignments.Access(){
                public UUID actorId(){return c.actorId();}public UUID realmId(){return c.realmId();}public UUID operationId(){return request;}
                public UUID accountId(){return staff;}public UUID assignmentId(){return null;}public String purpose(){return principal.purpose().name();}
                public String environment(){return c.environment();}public void requireCurrent(Object resource){administration.requireCurrent(c,resource);}
            });
        });
        for(var scope:existing)if(scope.siteId().equals(site)&&scope.permission().equals(permission)&&scope.state().equals("ACTIVE")){
            if(!scope.effectiveFrom().isAfter(Instant.now())&&scope.effectiveTo().isAfter(Instant.now().plusSeconds(120)))return;
            administration.execute(request,staff,c->{
                var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(staff,scope.version(),"REVOKE_SITE",null,scope.id(),null,null,null,"Owned expired source-test scope renewal"));
                return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),scope.version());
            });
        }
        LinehaulPlanningCommandPostgresCases.grant(source,request,staff,site,permission,Instant.now().plusSeconds(900),administration,workforce,assignments);
    }
    private static LinehaulPlanning.Trip secondTrip(AdminOnboardingPostgresFixture fixture,DataSource source,JdbcOperationalStaffAdmission ops,UUID site,UUID driver)throws Exception{
        // This untouched comparison Shipment was genuinely booked by the original
        // browser producer. Create its second physical cohort through actual APIs,
        // never insert/clone shipment, scan, custody, manifest or movement rows.
        UUID shipment=one(fixture,"SELECT s.id FROM orders.pilot_shipment s WHERE s.booking_state='CONFIRMED' AND s.quote_snapshot->'route'->>'dropOffCode'=(SELECT code FROM dispatch.carrier_site WHERE id=?) AND NOT EXISTS(SELECT 1 FROM dispatch.pilot_custody c WHERE c.shipment_id=s.id)",site);
        var handling=new JdbcPilotHandling(source,true,"TEST");
        var intake=new JdbcStationIntake(source,Clock.systemUTC(),true,"TEST",ops,handling,false);
        var http=new OperationalStationHttp(ops,()->new StaffRequestContext.Request(UUID.randomUUID(),"scoped-issued-ops"),intake,handling,new JdbcPilotCoverage(source,null,Clock.systemUTC(),ops,"TEST"),new JdbcPilotObligations(source,Clock.systemUTC(),true),new JdbcBusinessObligations(source,Clock.systemUTC(),false));
        var view=http.shipment(site.toString(),shipment.toString(),new MockHttpServletRequest());var cargo=(PilotHandling.Cargo)view.get("cargo");
        var scans=new ArrayList<UUID>();for(var parcel:cargo.handling().parcels()){
            var scan=(StationIntake.Scan)http.scan(site.toString(),request(Map.of("barcode",parcel.barcode()),0));scans.add(scan.id());
        }
        assertEquals(2,scans.size());http.accept(site.toString(),shipment.toString(),request(Map.of("scanIds",scans,"inspection","MATCHED"),0));
        return planShipment(source,ops,site,driver,shipment);
    }
    private static LinehaulPlanning.Trip planShipment(DataSource source,JdbcOperationalStaffAdmission ops,UUID site,UUID driver,UUID shipment) {
        var sorting=StationSortingCommandPostgresCases.workflow(source,ops);
        var items=ops(ops,c->sorting.list(c,site,null,null,50)).items().stream().filter(i->i.shipmentId().equals(shipment)).toList();assertEquals(2,items.size());
        for(var i:items)ops(ops,c->sorting.confirm(c,site,UUID.randomUUID(),new StationSorting.Command(i.parcelId(),i.handlingVersion(),ref(i.proposedRoute()),0,null)));
        var manifests=StationManifestCommandPostgresCases.workflow(source,ops);var route=ref(items.getFirst().proposedRoute());
        var eligible=ops(ops,c->manifests.eligible(c,site,route,null,null,null,50));
        var selected=eligible.items().stream().filter(i->i.reference().shipmentId().equals(shipment)).map(i->{var x=i.reference();return new StationManifest.Selection(x.parcelId(),x.decisionId(),x.decisionVersion(),x.handlingVersion());}).sorted(Comparator.comparing(x->x.parcelId().toString())).toList();assertEquals(2,selected.size());
        var draft=ops(ops,c->manifests.command(c,site,UUID.randomUUID(),"CREATE",new StationManifest.Command(null,0,route,selected))).manifest();
        var seal=ops(ops,c->manifests.command(c,site,UUID.randomUUID(),"SEAL",new StationManifest.Command(draft.id(),draft.version(),route,selected))).manifest();
        return ops(ops,c->planning(source,ops,null).command(c,site,UUID.randomUUID(),"CREATE",new LinehaulPlanning.Command(null,0,seal.id(),seal.version(),seal.seal().id(),driver))).trip();
    }
    private static void ready(DataSource source,JdbcOperationalStaffAdmission ops,JdbcCourierAdmission courier,LinehaulHandover handover,UUID site,LinehaulPlanning.Trip trip){
        var bindings=trip.items().stream().map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
        var labels=courier(courier,c->handover.courierDetail(access(courier,c),trip.id(),v->new JdbcStationParcelReads(source,true).labels(new StationParcelReads.Access(){
            public void requireCurrent(Object resource){v.requireCurrent(resource);}public void requireHeld(StationParcelReads.Binding b){v.requireHeld(b.parcelId(),b.shipmentId());}},bindings)));
        var scans=new ArrayList<LinehaulHandover.Scan>();scans.add(new LinehaulHandover.Scan(LinehaulHandover.ScanKind.SEAL,trip.seal().id().toString()));
        for(var label:labels)scans.add(new LinehaulHandover.Scan(LinehaulHandover.ScanKind.PARCEL,label.barcode()));
        for(var scan:scans){var command=new LinehaulHandover.Command(trip.id(),trip.version(),scan,null);
            courier(courier,c->handover.courierCommand(access(courier,c),UUID.randomUUID(),LinehaulHandover.Operation.SCAN,command,LinehaulSourceOrderingPostgresCases::result));
            ops(ops,c->handover.command(access(ops,c),site,UUID.randomUUID(),LinehaulHandover.Operation.SCAN,command,null,LinehaulSourceOrderingPostgresCases::result));
        }
        courier(courier,c->handover.courierCommand(access(courier,c),UUID.randomUUID(),LinehaulHandover.Operation.CONFIRM,new LinehaulHandover.Command(trip.id(),trip.version(),null,new LinehaulHandover.Checklist(true,true)),LinehaulSourceOrderingPostgresCases::result));
    }
    private static MockHttpServletRequest v2(Object input) {
        var r=request(input,0);
        r.addHeader("Accept","application/vnd.argopost.station-cargo.v2+json");
        return r;
    }

    /** Disposable cohort only. Staff and Courier use real scoped sessions, scans are component inputs. */
    static void pickupRecovery(AdminOnboardingPostgresFixture f,DataSource source,String password,
                               UUID customer,UUID organization,boolean revocation)throws Exception {
        // OPS-033 runs only on the disposable V127 fixture and exits before the optional browser flow.
        if (revocation) assertTrue(f.database().name().matches("argopost_admin_uat_[a-f0-9]{12}"));
        else assertEquals("true",System.getenv("ARGOPOST_PICKUP_RECOVERY_TEST"));
        var clerkPassword=com.elogistic.backend.testsupport.PostgresTestcontainersSupport.password();
        var team=staffRoad(f,source,password,clerkPassword,true);
        try {
            assertEquals(0,roadFlow(f,source,password,team,clerkPassword,customer,organization,revocation));
        } finally {
            if (!team.pickupGrants().isEmpty()) revokePickupGrants(f,source,password,team);
        }
    }

    record RoadTeam(UUID origin, UUID destination, UUID staff, UUID driver, UUID alternate,
                    List<WorkforceSiteAssignments.Grant> pickupGrants) {}
    private static final String CLERK="road-counter@example.invalid", DRIVER="road-driver@example.invalid";
    private static final String ALTERNATE="alternate-pickup@example.invalid";

    private static void revokePickupGrants(AdminOnboardingPostgresFixture f,DataSource source,String password,
                                           RoadTeam team) throws Exception {
        var sessions=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        try (var login=sessions.loginIdentity(new IdentitySessionCommands.Login(name(f,f.rootAccount()),password,UUID.randomUUID()))) {
            var root=login.access();
            UUID request=UUID.randomUUID();
            var admin=new JdbcStaffAdministration(source,(operation,id)->{
                assertEquals(CurrentSessionAdmission.Operation.CURRENT_SESSION,operation);
                assertEquals(request,id);
                return new CurrentSessionAdmission.Context(root.sessionId(),root.accountId(),root.authVersion(),root.issuedAt(),root.expiresAt());
            },Clock.systemUTC(),"TEST");
            var workforce=new JdbcWorkforceCommands(source,admin,f.protection(),()->false,false,true);
            var sites=new JdbcWorkforceSiteAssignments(source,false,true,false);
            while (!team.pickupGrants().isEmpty()) {
                var grant=team.pickupGrants().getLast();
                var result=admin.execute(request,grant.accountId(),c->{
                    var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(
                        grant.accountId(),grant.version(),"REVOKE_SITE",null,grant.id(),null,null,null,"Isolated Pickup scope cleanup"));
                    return sites.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),grant.version());
                });
                assertEquals("REVOKED",result.state());
                team.pickupGrants().removeLast();
            }
            assertEquals(0,new JdbcTemplate(source).queryForObject("""
                    SELECT count(*) FROM dispatch.operational_site_assignment
                    WHERE account_id IN (?,?,?) AND state='ACTIVE'
                    """,Integer.class,team.driver(),team.alternate(),team.staff()));
        }
    }

    static RoadTeam staffRoad(AdminOnboardingPostgresFixture f,DataSource source,String password,
                              String clerkPassword,boolean recovery)throws Exception {
        var jdbc=new JdbcTemplate(source);
        UUID origin=jdbc.queryForObject("SELECT id FROM dispatch.carrier_site WHERE code='SIM-DROP-A1'",UUID.class);
        UUID destination=jdbc.queryForObject("SELECT id FROM dispatch.carrier_site WHERE code='SIM-DROP-A2'",UUID.class);
        var system=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        UUID staff,driver;
        UUID alternate=null;
        var grants=new ArrayList<WorkforceSiteAssignments.Grant>();
        try(var root=system.loginIdentity(new IdentitySessionCommands.Login(name(f,f.rootAccount()),password,UUID.randomUUID()))){
            var grant=root.access();UUID request=UUID.randomUUID();
            CurrentSessionAdmission requests=(operation,id)->{
                assertEquals(CurrentSessionAdmission.Operation.CURRENT_SESSION,operation);assertEquals(request,id);
                return new CurrentSessionAdmission.Context(grant.sessionId(),grant.accountId(),grant.authVersion(),grant.issuedAt(),grant.expiresAt());
            };
            var admin=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");
            var workforce=new JdbcWorkforceCommands(source,admin,f.protection(),()->false,false,recovery);
            var assignments=new JdbcWorkforceSiteAssignments(source,false,recovery,false);
            staff=workforce.invite(request,UUID.randomUUID(),new WorkforceCommands.Invitation("Road counter",CLERK,
                WorkforceCommands.Purpose.OPERATIONS,"Isolated service intake")).targetId();
            var outbox=JdbcInvitationOutbox.operations(source,f.protection(),new JdbcInvitationOutbox.Policy(3,
                Duration.ofSeconds(30),Duration.ofSeconds(2)),Clock.systemUTC());
            var lease=outbox.claim().orElseThrow();
            byte[] proof;
            try(var delivery=outbox.open(lease)){proof=delivery.token().clone();}
            try {
                outbox.complete(lease,JdbcInvitationOutbox.Outcome.SENT);
                new JdbcStaffInvitationActivation(source,f.protection(),Clock.systemUTC(),true).accept(
                    jdbc.queryForObject("SELECT proof_id FROM identity.invitation_outbox WHERE account_id=?",UUID.class,staff),
                    proof,clerkPassword,UUID.randomUUID(),UUID.randomUUID());
            }finally{Arrays.fill(proof,(byte)0);}
            driver=LinehaulPlanningCommandPostgresCases.invite(f,source,password,DRIVER,request,workforce);
            var until=Instant.now().plusSeconds(900);
            if (recovery) {
                alternate=LinehaulPlanningCommandPostgresCases.invite(f,source,password,ALTERNATE,request,workforce);
                for(String permission:List.of("SITE_READ","PICKUP_ASSIGNMENT_READ","PICKUP_ASSIGNMENT_WRITE"))
                    grants.add(LinehaulPlanningCommandPostgresCases.grant(source,request,staff,origin,permission,until,admin,workforce,assignments));
                for (var person: List.of(driver,alternate))
                    for(String permission:List.of("SITE_READ","PICKUP_TASK_READ","PICKUP_CONFIRM"))
                        grants.add(LinehaulPlanningCommandPostgresCases.grant(source,request,person,origin,permission,until,admin,workforce,assignments));
            } else {
                for(String permission:List.of("SITE_READ","STATION_INTAKE","STATION_INVENTORY_READ","STATION_SORT_WRITE",
                        "STATION_MANIFEST_READ","STATION_MANIFEST_WRITE","STATION_MANIFEST_SEAL","TRANSFER_READ","TRANSFER_PREPARE","TRANSFER_HANDOVER"))
                    LinehaulPlanningCommandPostgresCases.grant(source,request,staff,origin,permission,until,admin,workforce,assignments);
                for(String permission:List.of("SITE_READ","STATION_INVENTORY_READ","RECEIVING_READ","RECEIVING_CONFIRM","DELIVERY_ELIGIBILITY_READ",
                        "DELIVERY_ASSIGNMENT_READ","DELIVERY_ASSIGNMENT_WRITE","DELIVERY_RELEASE"))
                    LinehaulPlanningCommandPostgresCases.grant(source,request,staff,destination,permission,until,admin,workforce,assignments);
                for(String permission:List.of("DELIVERY_ASSIGNMENT_READ","DELIVERY_LOAD_CONFIRM","DELIVERY_CONFIRM"))
                    LinehaulPlanningCommandPostgresCases.grant(source,request,driver,destination,permission,until,admin,workforce,assignments);
                for(var site:List.of(origin,destination))for(String permission:List.of("SITE_READ","LINEHAUL_TRIP_READ","LINEHAUL_TRANSPORT","LINEHAUL_HANDOVER"))
                    LinehaulPlanningCommandPostgresCases.grant(source,request,driver,site,permission,until,admin,workforce,assignments);
            }
        }
        return new RoadTeam(origin,destination,staff,driver,alternate,grants);
    }

    static int roadFlow(AdminOnboardingPostgresFixture f,DataSource source,String password,RoadTeam team)throws Exception {
        return roadFlow(f,source,password,team,password,null,null,false);
    }
    private static int roadFlow(AdminOnboardingPostgresFixture f,DataSource source,String password,
                                RoadTeam team,String clerkPassword,UUID customer,UUID organization,boolean revocation)throws Exception {
        boolean recovery=customer!=null;
        var jdbc=new JdbcTemplate(source);
        UUID staff=team.staff(),driver=team.driver(),alternate=team.alternate();
        UUID origin=team.origin(),destination=team.destination();
        var sessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        var drivers=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(CLERK,clerkPassword,UUID.randomUUID()));
            var driverLogin=drivers.loginIdentity(new IdentitySessionCommands.Login(DRIVER,password,UUID.randomUUID()));
            var alternateLogin=revocation?drivers.loginIdentity(new IdentitySessionCommands.Login(ALTERNATE,password,UUID.randomUUID())):null){
            var ops=StationSortingCommandPostgresCases.admission(source,login.access());var access=driverLogin.access();
            var courier=new JdbcCourierAdmission(source,token->{assertEquals("scoped-source-driver",token);return new CustomerAccessVerifier.Claim(access.sessionId(),access.accountId(),access.authVersion(),access.issuedAt(),access.expiresAt());},(r,s)->assertEquals(access.sessionId(),s),Clock.systemUTC());
            if (recovery) {
                var credential=login.access();
                var dispatcher=new JdbcOperationalStaffAdmission(source,token->{
                    assertEquals("scoped-issued-ops",token);
                    return new CustomerAccessVerifier.Claim(credential.sessionId(),staff,credential.authVersion(),
                            credential.issuedAt(),credential.expiresAt());
                },(r,s)->assertEquals(credential.sessionId(),s),Clock.systemUTC(),()->true);
                UUID slot=UUID.randomUUID();
                // Two consecutive disposable shifts. No adjustment to business time or recorded events.
                f.database().ownerExecute("""
                        INSERT INTO merchant.pickup_slot_revision
                        SELECT window_id,1,environment,dataset_version,area_code,service_code,station_id,station_version,
                               zone_id,transaction_timestamp()+starts,transaction_timestamp()+ends,effective_from,effective_to,capacity
                        FROM merchant.pickup_slot_revision CROSS JOIN
                          (VALUES ('%s'::uuid,interval '6 seconds',interval '%s seconds'),
                                  (gen_random_uuid(),interval '%s seconds',interval '%s seconds')) windows(window_id,starts,ends)
                        WHERE service_code='ROAD_ECO'
                        """.formatted(slot,revocation?120:20,revocation?120:20,revocation?126:26));
                PickupBookingPostgresCases.RevocationChecks checks=null;
                if (revocation) {
                    var other=alternateLogin.access();
                    assertEquals(alternate,other.accountId());
                    assertNotEquals(access.sessionId(),other.sessionId());
                    var second=new JdbcCourierAdmission(source,token->{
                        assertEquals("scoped-alternate-driver",token);
                        return new CustomerAccessVerifier.Claim(other.sessionId(),other.accountId(),other.authVersion(),other.issuedAt(),other.expiresAt());
                    },(r,s)->assertEquals(other.sessionId(),s),Clock.systemUTC());
                    checks=new PickupBookingPostgresCases.RevocationChecks(second,()->{
                        revokePickupGrants(f,source,password,team);
                        return null;
                    });
                }
                PickupBookingPostgresCases.recoverPickup(source,customer,organization,slot,origin,driver,alternate,dispatcher,courier,checks,
                        (shipment,target)->S003CustomerBrowserRuntime.runPickupBooking(source,target,shipment,null),
                        (roster,pending)->S003CustomerBrowserRuntime.runPickupBooking(source,null,null,
                            new S003CustomerBrowserRuntime.PickupDispatch(origin,roster,pending,clerkPassword)));
                return 0;
            }
            var handling=new JdbcPilotHandling(source,null,true,"TEST",true,new com.elogistic.backend.pricing.internal.infrastructure.JdbcHistoricalTariffServices(source,true));
            var intake=new JdbcStationIntake(source,Clock.systemUTC(),true,"TEST",ops,handling,true);
            var http=new OperationalStationHttp(ops,()->new StaffRequestContext.Request(UUID.randomUUID(),"scoped-issued-ops"),
                intake,handling,new JdbcPilotCoverage(source,null,Clock.systemUTC(),ops,"TEST"),
                new JdbcPilotObligations(source,Clock.systemUTC(),true),new JdbcBusinessObligations(source,Clock.systemUTC(),true));
            var directory = new MockHttpServletRequest();
            var originalSites = JSON.valueToTree(http.sites(directory)).get("sites");
            directory.addHeader("Accept","application/vnd.argopost.ops-sites.v2+json");
            var scopedSites = JSON.valueToTree(http.sites(directory)).get("sites");
            assertEquals(2,scopedSites.size());
            assertEquals(originalSites.size(),scopedSites.size());
            for (var site:originalSites) assertFalse(site.has("permissions"));
            for (var site:scopedSites) {
                var rights = JSON.convertValue(site.get("permissions"), String[].class);
                assertTrue(List.of(rights).contains("SITE_READ"));
                assertEquals(site.get("id").asString().equals(origin.toString()), List.of(rights).contains("STATION_INTAKE"));
                assertTrue(Instant.parse(site.get("permissionsUntil").asString()).isAfter(Instant.now()));
            }
            var journeyOrders=new com.elogistic.backend.orders.internal.infrastructure.JdbcShipmentJourneyReads(source);
            var journeyDispatch=new com.elogistic.backend.dispatch.internal.infrastructure.JdbcShipmentMovementReads(source);
            var journey=new com.elogistic.backend.workflow.internal.ShipmentJourney(journeyOrders,journeyDispatch);
            var register=new com.elogistic.backend.workflow.internal.OperationsShipmentRegister(ops,journeyOrders,journeyDispatch,journey);
            var shipments=jdbc.queryForList("SELECT id FROM orders.pilot_shipment WHERE quote_snapshot->'route'->>'destinationCode'='SIM-A2' ORDER BY created_at",UUID.class);
            assertEquals(4,shipments.size());
            var registerHttp=new com.elogistic.backend.workflow.internal.web.OperationsShipmentRegisterHttp(
                    ()->new StaffRequestContext.Request(UUID.randomUUID(),"scoped-issued-ops"),
                    new OperationsSiteRead(ops,intake,Clock.systemUTC()),register);
            var firstQuery=new MockHttpServletRequest();
            firstQuery.addParameter("limit","1");
            firstQuery.addParameter("status","BOOKED");
            var firstPage=registerHttp.page(origin.toString(),firstQuery);
            assertEquals("no-store",firstPage.getHeaders().getCacheControl());
            var first=firstPage.getBody();
            assertTrue(first.total()>=4);
            assertEquals(1,first.items().size());
            assertEquals(first.items().getFirst().shipmentId(),first.nextAfter());
            firstQuery.addParameter("after",first.nextAfter().toString());
            var second=registerHttp.page(origin.toString(),firstQuery).getBody();
            assertEquals(first.total(),second.total());
            assertNotEquals(first.nextAfter(),second.nextAfter());
            var detail=registerHttp.detail(origin.toString(),shipments.getFirst().toString(),new MockHttpServletRequest()).getBody();
            assertEquals("BOOKED",detail.status());
            assertEquals(2,detail.parcels().size());
            var labelQuery=new MockHttpServletRequest();
            labelQuery.addParameter("query",detail.parcels().getFirst().barcode());
            assertEquals(1,registerHttp.page(origin.toString(),labelQuery).getBody().total());
            assertEquals(0,registerHttp.page(destination.toString(),labelQuery).getBody().total(),
                    "The planned destination alone cannot authorize shipment disclosure");
            var dashboardLabels = new JdbcStationParcelReads(source,true);
            var restrictionPolicy = new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1");
            var dashboardPhysical = new JdbcDestinationDeliveryFacts(source,true,"TEST");
            var dashboardEligibility = new DestinationDeliveryEligibilityWorkflow(dashboardPhysical, dashboardLabels,
                    new JdbcStationParcelRoutingReads(source,dashboardLabels,
                            new com.elogistic.backend.pricing.internal.infrastructure.JdbcHistoricalTariffServices(source,true),true),
                    new JdbcDeliveryRestrictionReads(source,true,()->Optional.of(restrictionPolicy)),restrictionPolicy,
                    new JdbcCurrentDeliveryFacts(source,dashboardPhysical,new JdbcTerminalDeliveryFacts(source,"TEST",()->true),"TEST",()->true));
            var dashboard = new com.elogistic.backend.workflow.internal.web.OperationsDashboardHttp(
                    ()->new StaffRequestContext.Request(UUID.randomUUID(),"scoped-issued-ops"),
                    new OperationsSiteRead(ops,intake,Clock.systemUTC()),
                    new OperationsDashboard(ops,new StationInventoryQueries(ops,
                            new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),dashboardLabels),
                            dashboardEligibility,new JdbcDeliveryAssignments(source,"TEST",()->true),
                            new LinehaulIncidentHandlingWorkflow(ops,courier,new JdbcLinehaulIncidentHandling(source,()->true,"TEST")),
                            Optional.empty(),Optional.empty(),register));
            var initial = dashboard.read(origin.toString(),new MockHttpServletRequest());
            assertEquals("no-store",initial.getHeaders().getCacheControl());
            assertEquals(origin,initial.getBody().siteId());
            assertFalse(initial.getBody().metrics().containsKey("assignments"));
            var destinationStart = dashboard.read(destination.toString(),new MockHttpServletRequest()).getBody().metrics();
            assertEquals(0L,destinationStart.get("assignments"));
            assertEquals(0L,destinationStart.get("eligible"));
            int receivedCount=0;
            for(var shipment:shipments){
                var view=http.shipment(origin.toString(),shipment.toString(),v2(Map.of()));
                var cargo=(PilotHandling.CarrierCargo)view.get("cargo");
                assertTrue(Set.of("ROAD_ECO","ROAD_EXPRESS").contains(view.get("serviceCode")));
                var ids=new ArrayList<UUID>();
                var measures=new ArrayList<Map<String,Object>>();
                for(var label:cargo.handling().parcels()){
                    var scan=(StationIntake.Scan)http.scan(origin.toString(),v2(Map.of("barcode",label.barcode())));
                    ids.add(scan.id());
                    var box=cargo.parcels().get(label.parcelNumber()-1).facts();
                    measures.add(Map.of("scanId",scan.id(),"weightGrams",box.weightGrams(),"lengthMm",box.lengthMm(),
                        "widthMm",box.widthMm(),"heightMm",box.heightMm()));
                }
                var body=Map.of("scanIds",ids,"inspection","MATCHED","measurements",measures);
                if (!com.elogistic.backend.pricing.api.RoadService.acceptsAt(Instant.now(),ZoneId.of("Asia/Ho_Chi_Minh"))) {
                    assertEquals(PilotHandlingFailure.Code.INTAKE_POLICY_BLOCKED,assertThrows(PilotHandlingFailure.class,
                        ()->http.accept(origin.toString(),shipment.toString(),v2(body))).code());
                    assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?",Integer.class,shipment));
                    continue;
                }
                var accepted=http.accept(origin.toString(),shipment.toString(),v2(body)).getBody();
                assertNotNull(accepted.get("firstAttemptDue"));
                var intakeDetail=registerHttp.detail(origin.toString(),shipment.toString(),new MockHttpServletRequest()).getBody();
                assertEquals("ACCEPTED",intakeDetail.status());
                assertTrue(intakeDetail.parcels().stream().allMatch(p->"SITE".equals(p.custody()) && p.pod()==null));
                assertEquals(initial.getBody().metrics().get("inventory")+cargo.parcels().size(),
                        dashboard.read(origin.toString(),new MockHttpServletRequest()).getBody().metrics().get("inventory"));
                assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.intake_measurement WHERE shipment_id=?",Integer.class,shipment));
                var trip=planShipment(source,ops,origin,driver,shipment);
                var handover=new JdbcLinehaulHandover(source,true,"TEST");
                ready(source,ops,courier,handover,origin,trip);
                var parcels=new JdbcStationParcelReads(source,true);
                var flow=new LinehaulHandoverWorkflow(ops,courier,handover,parcels,planning(source,ops,courier));
                var handed=ops(ops,c->flow.command(c,origin,UUID.randomUUID(),LinehaulHandover.Operation.CONFIRM,
                    new LinehaulHandover.Command(trip.id(),trip.version(),null,null)));
                var receiving=new LinehaulReceivingWorkflow(ops,courier,new JdbcLinehaulTransport(source,true,"TEST"),
                    new JdbcLinehaulReceiving(source,true,"TEST"),parcels);
                var departed=courier(courier,c->receiving.transportCommand(c,UUID.randomUUID(),LinehaulTransport.Operation.DEPART,
                    new LinehaulTransport.Command(trip.id(),handed.workspace().trip().version())));
                var arrived=courier(courier,c->receiving.transportCommand(c,UUID.randomUUID(),LinehaulTransport.Operation.ARRIVE,
                    new LinehaulTransport.Command(trip.id(),departed.workspace().trip().version())));
                long version=arrived.workspace().trip().version();
                var scans=new ArrayList<LinehaulReceiving.Scan>();
                scans.add(new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,trip.seal().id().toString()));
                for(var label:cargo.handling().parcels())scans.add(new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,label.barcode()));
                for(var scan:scans)ops(ops,c->receiving.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,
                    new LinehaulReceiving.Command(trip.id(),version,scan,null,null)));
                var observed=ops(ops,c->receiving.receivingDetail(c,destination,trip.id()));
                var scanIds=observed.scans().stream().map(LinehaulReceiving.ObservedScan::id).sorted().toList();
                var received=ops(ops,c->receiving.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.CONFIRM,
                    new LinehaulReceiving.Command(trip.id(),version,null,scanIds,null)));
                assertEquals("RECEIVED",received.workspace().trip().state());
                var destinationDetail=registerHttp.detail(destination.toString(),shipment.toString(),new MockHttpServletRequest()).getBody();
                assertEquals("RECEIVED",destinationDetail.status());
                assertTrue(destinationDetail.parcels().stream().allMatch(p->"SITE".equals(p.custody()) && p.manifestId()==null));
                receivedCount++;
                assertEquals(Set.copyOf(cargo.parcels().stream().map(PilotShipments.Parcel::id).toList()),
                    Set.copyOf(received.workspace().destinationHeldParcelIds()));
                var labels=cargo.handling().parcels().stream()
                    .map(p->new StationParcelReads.Label(p.parcelId(),shipment,p.barcode())).toList();
                DeliveryAssignmentNativePostgresCases.roadRelease(source,ops,
                    DeliveryAssignmentNativePostgresCases.admission(source,access),destination,driver,labels);
                var afterDelivery = dashboard.read(destination.toString(),new MockHttpServletRequest()).getBody().metrics();
                var delivered=registerHttp.detail(destination.toString(),shipment.toString(),new MockHttpServletRequest()).getBody();
                var sender=registerHttp.detail(origin.toString(),shipment.toString(),new MockHttpServletRequest()).getBody();
                assertEquals("DELIVERED",delivered.status());
                assertEquals(delivered.timeline(),sender.timeline());
                assertEquals(2,delivered.parcels().size());
                assertTrue(delivered.parcels().stream().allMatch(p->"RECIPIENT".equals(p.custody()) && Boolean.TRUE.equals(p.pod())));
                assertTrue(sender.parcels().stream().allMatch(p->p.courierId()==null && p.pod()==null && p.manifestId()!=null));
                assertEquals(2L * receivedCount, afterDelivery.get("assignments"));
                assertEquals(destinationStart.get("inventory"), afterDelivery.get("inventory"));
            }
            if ("true".equals(System.getenv("ARGOPOST_REQUIRE_RECEIVED"))) assertEquals(4,receivedCount);
            System.out.println("ROAD_FLOW_RECEIVED="+receivedCount);
            return receivedCount;
        }
    }
    void exercise(AdminOnboardingPostgresFixture fixture,DataSource base,String password,UUID site)throws Exception{
        UUID staff=one(fixture,"SELECT g.account_id FROM dispatch.operational_site_assignment g JOIN identity.local_staff_principal p ON p.account_id=g.account_id WHERE g.site_id=? AND g.permission='TRANSFER_PREPARE' AND g.state='ACTIVE' AND p.purpose='OPERATIONS'",site);
        var source=new ObservedSource(base);var system=new IdentitySessions(new JdbcIdentitySessionStore(base),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        try(var root=system.loginIdentity(new IdentitySessionCommands.Login(name(fixture,fixture.rootAccount()),password,UUID.randomUUID()))){
            var grant=root.access();UUID request=UUID.randomUUID();CurrentSessionAdmission requests=(operation,id)->{assertEquals(CurrentSessionAdmission.Operation.CURRENT_SESSION,operation);assertEquals(request,id);return new CurrentSessionAdmission.Context(grant.sessionId(),grant.accountId(),grant.authVersion(),grant.issuedAt(),grant.expiresAt());};
            var administration=new JdbcStaffAdministration(base,requests,Clock.systemUTC(),"TEST");var workforce=new JdbcWorkforceCommands(base,administration,fixture.protection());var assignments=new JdbcWorkforceSiteAssignments(base);
            // The upstream M2 negative case intentionally leaves its finite
            // Manifest-write grant expired. Renew through real SYSTEM IAM.
            for(String permission:List.of("STATION_INTAKE","STATION_MANIFEST_WRITE","TRANSFER_HANDOVER"))ensureGrant(base,request,staff,site,permission,administration,workforce,assignments);
            var sessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            UUID driver;try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(name(fixture,staff),password,UUID.randomUUID()))){var admission=StationSortingCommandPostgresCases.admission(source,login.access());driver=ops(admission,c->planning(source,admission,null).list(c,site,null,null,null,25)).items().getFirst().assignment().driverId();}
            LinehaulPlanningCommandPostgresCases.grant(base,request,driver,site,"LINEHAUL_HANDOVER",Instant.now().plusSeconds(900),administration,workforce,assignments);
            var driverSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(name(fixture,staff),password,UUID.randomUUID()));var driverLogin=driverSessions.loginIdentity(new IdentitySessionCommands.Login(name(fixture,driver),password,UUID.randomUUID()))){
                var ops=StationSortingCommandPostgresCases.admission(source,login.access());var access=driverLogin.access();
                var courier=new JdbcCourierAdmission(source,token->{assertEquals("scoped-source-driver",token);return new CustomerAccessVerifier.Claim(access.sessionId(),access.accountId(),access.authVersion(),access.issuedAt(),access.expiresAt());},(r,s)->assertEquals(access.sessionId(),s),Clock.systemUTC());
                var first=ops(ops,c->planning(source,ops,courier).list(c,site,null,null,null,25)).items().getFirst();
                var trip1=ops(ops,c->planning(source,ops,courier).detail(c,site,first.id()));var trip2=secondTrip(fixture,source,ops,site,driver);assertNotEquals(trip1.id(),trip2.id());
                var immutable=immutable(fixture);var handover=new JdbcLinehaulHandover(source,true,"TEST");
                for(var trip:List.of(trip1,trip2))ready(source,ops,courier,handover,site,trip);
                var flow=new LinehaulHandoverWorkflow(ops,courier,handover,new JdbcStationParcelReads(source,true),planning(source,ops,courier));
                var tx=new TransactionTemplate(new DataSourceTransactionManager(base));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
                Function<Long,LinehaulOccurrences.Page> read=after->tx.execute(s->new JdbcLinehaulOccurrences(base,true,"TEST").read(after,50));
                assertTrue(read.apply(0L).items().isEmpty());
                var aStaged=new CountDownLatch(1);var bStaged=new CountDownLatch(1);var releaseA=new CountDownLatch(1);var releaseB=new CountDownLatch(1);UUID key1=UUID.randomUUID(),key2=UUID.randomUUID();
                var ordinal=new AtomicInteger();try(var pool=Executors.newFixedThreadPool(2,r->new Thread(r,"linehaul-source-writer-"+ordinal.incrementAndGet()))){
                    Future<LinehaulHandover.Result> a=pool.submit(()->ops(ops,c->{var result=flow.command(c,site,key1,LinehaulHandover.Operation.CONFIRM,new LinehaulHandover.Command(trip1.id(),trip1.version(),null,null));aStaged.countDown();try{assertTrue(releaseA.await(10,TimeUnit.SECONDS));}catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}return result;}));
                    assertTrue(aStaged.await(10,TimeUnit.SECONDS));
                    Future<LinehaulHandover.Result> b=pool.submit(()->ops(ops,c->{var result=flow.command(c,site,key2,LinehaulHandover.Operation.CONFIRM,new LinehaulHandover.Command(trip2.id(),trip2.version(),null,null));bStaged.countDown();try{assertTrue(releaseB.await(10,TimeUnit.SECONDS));}catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}return result;}));
                    try{
                        assertTrue(source.secondConnected.await(5,TimeUnit.SECONDS));var jdbc=new JdbcTemplate(base);long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);boolean blocked=false;
                        while(!blocked&&System.nanoTime()<deadline){blocked=Boolean.TRUE.equals(jdbc.queryForObject("SELECT ?=ANY(pg_blocking_pids(?))",Boolean.class,source.pids.get("linehaul-source-writer-1"),source.pids.get("linehaul-source-writer-2")));if(!blocked)Thread.sleep(10);}
                        assertTrue(blocked,"SECOND_PHYSICAL_WRITER_MUST_WAIT_FOR_FIRST_COMMIT");assertFalse(b.isDone());assertTrue(read.apply(0L).items().isEmpty());
                        releaseA.countDown();assertTrue(bStaged.await(10,TimeUnit.SECONDS));
                        var onlyA=read.apply(0L);assertEquals(1,onlyA.items().size());var eventA=onlyA.items().getFirst();assertEquals(trip1.id(),eventA.tripId());
                        releaseB.countDown();var doneA=a.get(15,TimeUnit.SECONDS);var doneB=b.get(15,TimeUnit.SECONDS);assertNotEquals(doneA.workspace().handover().movementId(),doneB.workspace().handover().movementId());
                        var after=read.apply(eventA.position());assertEquals(1,after.items().size());var eventB=after.items().getFirst();assertEquals(trip2.id(),eventB.tripId());assertTrue(eventB.position()>eventA.position());
                        var all=read.apply(0L);assertEquals(List.of(eventA,eventB),all.items());assertEquals(2,new HashSet<>(all.items().stream().map(LinehaulOccurrences.Occurrence::id).toList()).size());
                        assertEquals(new HashSet<>(trip1.items().stream().map(LinehaulPlanning.Item::parcelId).toList()),new HashSet<>(eventA.parcelIds()));assertEquals(new HashSet<>(trip2.items().stream().map(LinehaulPlanning.Item::parcelId).toList()),new HashSet<>(eventB.parcelIds()));
                        for(var event:all.items()){
                            assertEquals(Optional.of(event),tx.execute(s->new JdbcLinehaulOccurrences(base,true,"TEST").find(event.id())));
                            assertEquals(List.of(event),tx.execute(s->new JdbcLinehaulOccurrences(base,true,"TEST").forShipment(event.shipmentId(),0,50)).items());
                        }
                        var replay=ops(ops,c->flow.command(c,site,key1,LinehaulHandover.Operation.CONFIRM,new LinehaulHandover.Command(trip1.id(),trip1.version(),null,null)));assertTrue(replay.receipt().replayed());assertEquals(all,read.apply(0L));
                        var external=fixture.database().container().execInContainer("psql","-X","-A","-t","-U",fixture.database().runtime(),"-d",fixture.database().name(),"-c","SELECT dispatch.linehaul_occurrences_read('TEST','FEED',NULL,0,50)::text");assertEquals(0,external.getExitCode(),"NEW_EXTERNAL_READER_PROCESS_FAILED");
                        assertEquals(all,JSON.readValue(external.getStdout().strip(),LinehaulOccurrences.Page.class));assertEquals(immutable,immutable(fixture));
                        assertEquals(4,new JdbcTemplate(base).queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='COURIER' AND current_courier_id=? AND custody_version=2",Integer.class,driver));
                        assertEquals(0,new JdbcTemplate(base).queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='SITE'",Integer.class));
                        java.nio.file.Files.writeString(java.nio.file.Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")).resolve("linehaul-source-ordering-safe.json"),JSON.writeValueAsString(Map.of("status","PASS_COMPONENT","events",all.items(),"ordering","actual two writer PIDs blocked; before A commit empty; A committed/B uncommitted only A; after A cursor returns B; replay unchanged; new external reader equal","runtimeMobile","NOT_PROVEN")));
                    }finally{releaseA.countDown();releaseB.countDown();}
                }
            }
        }
    }
}
