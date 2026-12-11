package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.internal.infrastructure.*;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcHistoricalTariffServices;
import com.elogistic.backend.workflow.internal.LinehaulRerouteSources;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Genuine existing browser Booking/Intake/Seal/Planning + native IAM + Orders readers, PG18.
 * Actual original/alternate Network + complete issued source preparation;
 * no reroute approval, physical movement, installed Native or named-target acceptance claim. */
final class LinehaulRerouteContextPostgresCases {
    private enum Phase { ASSIGNED, HANDOVER_CONFIRMED, IN_TRANSIT }
    static void verify(PostgreSQLContainer pg)throws Exception{
        new NetworkRegistryPostgresCases(pg).genuineLinehaulRerouteContext((fixture,trip,driver,login,password,until,staff,origin,opsLogin,siteCode,identity)->
            run(fixture,trip,driver,login,password,until,staff,origin,opsLogin,false,null));
    }
    static void verifyApproval(PostgreSQLContainer pg)throws Exception{
        RoutedLinehaulNativeHost.validateConfiguration();
        LinehaulRerouteApprovalPostgresCases.candidateCurrent();
        boolean handoverMain = Boolean.getBoolean("test.reroute.handover-full-main");
        boolean routingMain = Boolean.getBoolean("test.reroute.routing-full-main");
        boolean throughFinal = Boolean.getBoolean("test.reroute.acceptance-through-final");
        if (throughFinal && (!handoverMain || routingMain || !Boolean.getBoolean("test.reroute.transport-full-main")
                || !Boolean.getBoolean("test.pod.full-application"))) {
            throw new IllegalArgumentException("ROUTED_HUB_RECEIVING_REQUIRES_HANDOVER_AND_TRANSPORT_MAIN");
        }
        String deliveryType = System.getProperty("test.reroute.delivery-consumer", "");
        String deliveryHandle = System.getProperty("test.reroute.delivery-host-prepared", "");
        boolean externalDelivery = !deliveryType.isBlank();
        boolean preparedDelivery = !deliveryHandle.isBlank();
        if (externalDelivery != preparedDelivery
                || externalDelivery && (!throughFinal
                    || !deliveryType.startsWith(CourierNativeHttpsHost.class.getPackageName() + ".")
                    || System.getProperty("test.reroute.native-consumer", "").isBlank()
                    || System.getProperty("test.pod.real-av-port", "").isBlank())) {
            throw new IllegalArgumentException("ROUTED_DELIVERY_REQUIRES_OWNED_NATIVE_CONSUMERS_PREPARED_DELIVERY_AND_REAL_SCANNER");
        }
        var deviceDelivery = externalDelivery
            ? Class.forName(deliveryType).asSubclass(CourierNativeHttpsHost.Consumer.class).getDeclaredConstructor().newInstance()
            : null;
        boolean deliveryHttps = throughFinal && (externalDelivery || Boolean.getBoolean("test.onward.completion-https"));
        boolean main = handoverMain || routingMain;
        for (Phase phase : main ? List.of(Phase.ASSIGNED) : List.of(Phase.values())) {
            try (var prepared = main ? CourierNativeHttpsPreparation.forRun() : null;
                 var delivery = deliveryHttps ? CourierNativeHttpsPreparation.forRun(deliveryHandle) : null) {
                if (delivery != null) {
                    assertNotEquals(prepared.origin, delivery.origin, "Each single-use descriptor needs its own listener");
                    assertEquals(prepared.metadata.get("jarSha256"), delivery.metadata.get("jarSha256"));
                }
                var completion = delivery == null ? null : CourierCompletionCustomerNativeHttpsRuntime.consumer(delivery, deviceDelivery);
                var cohort = new NetworkRegistryPostgresCases(pg);
                LinehaulIncidentReportPostgresCases.NativeConsumer consumer =
                    (fixture,trip,driver,login,password,until,staff,origin,opsLogin,siteCode,identity) -> {
                        LinehaulRerouteApprovalPostgresCases.installCandidate(fixture);
                        run(fixture,trip,driver,login,password,until,staff,origin,opsLogin,true,prepared,phase,
                            throughFinal,throughFinal,throughFinal);
                    };
                try {
                    if (throughFinal) cohort.genuineLinehaulRerouteThroughFinal(completion, consumer);
                    else cohort.genuineLinehaulRerouteApproval(consumer);
                } finally {
                    LinehaulRerouteApprovalPostgresCases.candidateCurrent();
                }
            }
            System.out.println("GENUINE_REROUTE_TRANSPORT_PHASE_"+phase.name()+"_PASS");
        }
    }
    static void verifyRoutedReceiving(PostgreSQLContainer pg)throws Exception{
        new NetworkRegistryPostgresCases(pg).genuineLinehaulReroutePartialReceiving((fixture,trip,driver,login,password,until,staff,origin,opsLogin,siteCode,identity)->
            run(fixture,trip,driver,login,password,until,staff,origin,opsLogin,true,null,Phase.IN_TRANSIT,true));
    }
    static void verifyCompleteReceiving(PostgreSQLContainer pg)throws Exception{
        new NetworkRegistryPostgresCases(pg).genuineLinehaulRerouteCompleteReceiving((fixture,trip,driver,login,password,until,staff,origin,opsLogin,siteCode,identity)->
            run(fixture,trip,driver,login,password,until,staff,origin,opsLogin,true,null,Phase.IN_TRANSIT,true,true));
    }
    static void verifyRoutedPhysicalFacts(PostgreSQLContainer pg)throws Exception{
        if (Boolean.getBoolean("test.onward.completion-https")) {
            try (var prepared = CourierNativeHttpsPreparation.forRun()) {
                verifyRoutedPhysicalFacts(pg, CourierCompletionCustomerNativeHttpsRuntime.consumer(prepared, null));
            }
        } else {
            verifyRoutedPhysicalFacts(pg, null);
        }
    }

    // The installed app uses the same fixture and grant deadline as the released assignment.
    static void verifyRoutedNativeDelivery(PostgreSQLContainer pg, CourierNativeHttpsPreparation prepared,
            CourierNativeHttpsHost.Consumer device) throws Exception {
        Objects.requireNonNull(prepared);
        Objects.requireNonNull(device);
        assertTrue(Boolean.getBoolean("test.pod.full-application"), "Packaged HTTPS Backend required for Android");
        assertFalse(System.getProperty("test.pod.real-av-port", "").isBlank(), "Real scanner required for device POD");
        verifyRoutedPhysicalFacts(pg, CourierCompletionCustomerNativeHttpsRuntime.consumer(prepared, device));
    }

    private static void verifyRoutedPhysicalFacts(PostgreSQLContainer pg,
            ReleasedCompletionCohortConsumer.DeadlineAware completion) throws Exception {
        new NetworkRegistryPostgresCases(pg).genuineLinehaulRerouteThroughFinal(completion, (fixture,trip,driver,login,password,until,staff,origin,opsLogin,siteCode,identity)->
            run(fixture,trip,driver,login,password,until,staff,origin,opsLogin,true,null,Phase.IN_TRANSIT,true,true,true));
    }
    private static StationNetworkRoutes.LinkReference linkReference(AdminOnboardingPostgresFixture f,UUID from,UUID to)throws Exception{
        String json=scalar(f,"SELECT jsonb_build_object('linkId',l.link_id,'linkVersion',l.version,'originSiteId',l.from_site_id,'originSiteVersion',o.version,'destinationSiteId',l.to_site_id,'destinationSiteVersion',d.version)::text FROM dispatch.carrier_site_link l JOIN dispatch.carrier_site_version o ON o.site_id=l.from_site_id JOIN dispatch.carrier_site_version d ON d.site_id=l.to_site_id WHERE l.from_site_id='"+from+"'::uuid AND l.to_site_id='"+to+"'::uuid");
        return tools.jackson.databind.json.JsonMapper.builder().build().readValue(json,StationNetworkRoutes.LinkReference.class);
    }
    private static String scalar(AdminOnboardingPostgresFixture f,String sql)throws Exception{
        try(var c=f.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+f.database().owner());try(var rows=s.executeQuery(sql)){assertTrue(rows.next());return rows.getString(1);}
        }
    }
    private static Map<String,String> physical(AdminOnboardingPostgresFixture f)throws Exception{
        var result=new TreeMap<String,String>();
        for(String table:List.of("pricing.pilot_quote","orders.pilot_shipment","orders.pilot_parcel","orders.pilot_tracking_event","orders.pilot_parcel_event","orders.delivery_restriction_revision","finance.pilot_shipping_obligation","dispatch.pilot_custody","dispatch.custody_movement","dispatch.station_manifest","dispatch.station_manifest_revision","dispatch.station_manifest_item","dispatch.station_manifest_seal","dispatch.linehaul_trip","dispatch.linehaul_trip_revision","dispatch.linehaul_trip_assignment","dispatch.linehaul_manifest_allocation","dispatch.linehaul_transport_event","dispatch.linehaul_receiving_receipt"))
            result.put(table,scalar(f,"SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+table+" t"));
        return result;
    }
    private static IdentitySessions sessions(DataSource source,IdentitySessionStorage storage){
        return IdentitySessions.staff(new JdbcIdentitySessionStore(source,storage),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
    }
    private static void denied(LinehaulReroutes.Code code,org.junit.jupiter.api.function.Executable work){assertEquals(code,assertThrows(LinehaulReroutes.Failure.class,work).code());}
    private static void run(AdminOnboardingPostgresFixture f,UUID trip,UUID driver,String login,String password,Instant until,UUID staff,UUID origin,String opsLogin,boolean approval,CourierNativeHttpsPreparation prepared)throws Exception{
        run(f,trip,driver,login,password,until,staff,origin,opsLogin,approval,prepared,Phase.ASSIGNED);
    }
    private static void run(AdminOnboardingPostgresFixture f,UUID trip,UUID driver,String login,String password,Instant until,UUID staff,UUID origin,String opsLogin,boolean approval,CourierNativeHttpsPreparation prepared,Phase phase)throws Exception{
        run(f,trip,driver,login,password,until,staff,origin,opsLogin,approval,prepared,phase,false);
    }
    private static void run(AdminOnboardingPostgresFixture f,UUID trip,UUID driver,String login,String password,Instant until,UUID staff,UUID origin,String opsLogin,boolean approval,CourierNativeHttpsPreparation prepared,Phase phase,boolean receiving)throws Exception{
        run(f,trip,driver,login,password,until,staff,origin,opsLogin,approval,prepared,phase,receiving,false);
    }
    private static void run(AdminOnboardingPostgresFixture f,UUID trip,UUID driver,String login,String password,Instant until,UUID staff,UUID origin,String opsLogin,boolean approval,CourierNativeHttpsPreparation prepared,Phase phase,boolean receiving,boolean completeReceiving)throws Exception{
        run(f,trip,driver,login,password,until,staff,origin,opsLogin,approval,prepared,phase,receiving,completeReceiving,false);
    }
    private static void run(AdminOnboardingPostgresFixture f,UUID trip,UUID driver,String login,String password,Instant until,UUID staff,UUID origin,String opsLogin,boolean approval,CourierNativeHttpsPreparation prepared,Phase phase,boolean receiving,boolean completeReceiving,boolean physicalFacts)throws Exception{
        assertFalse(physicalFacts&&!completeReceiving);
        assertFalse(completeReceiving&&!receiving);
        var db=f.database();DataSource rawSource=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
        final DataSource source=approval?LinehaulRerouteApprovalPostgresCases.observedSource(rawSource):rawSource;
        UUID destination=UUID.fromString(scalar(f,"SELECT destination_site_id FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"));
        UUID finalSite=UUID.fromString(scalar(f,"SELECT id FROM dispatch.carrier_site WHERE code='REROUTE-FINAL-A2'"));
        UUID alternate=UUID.fromString(scalar(f,"SELECT id FROM dispatch.carrier_site WHERE code='REROUTE-ALT-HUB-A2'"));
        var before=physical(f);var nativeReports=new JdbcLinehaulIncidentReports(source,()->true,"TEST");UUID reportId;LinehaulPlanning.RoutedTrip originalNative;
        try(var courier=sessions(source,IdentitySessionStorage.COURIER).loginIdentity(new IdentitySessionCommands.Login(login,password,UUID.randomUUID()))){
            var claim=courier.access();var nativeAdmission=new JdbcCourierAdmission(source,token->new CustomerAccessVerifier.Claim(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt()),(request,session)->assertEquals(claim.sessionId(),session),Clock.systemUTC());
            originalNative=LinehaulRoutedReadPostgresCases.verify(source,nativeAdmission,trip,destination,null);
            java.util.function.Function<CourierAdmission.Context,LinehaulIncidentReports.CourierAccess> bind=c->new LinehaulIncidentReports.CourierAccess(){
                public UUID accountId(){nativeAdmission.requireCurrent(c);return c.actor().accountId();}
                public UUID sessionId(){nativeAdmission.requireCurrent(c);return c.sessionId();}
                public long securityVersion(){nativeAdmission.requireCurrent(c);return c.actor().securityVersion();}
                public UUID requestId(){nativeAdmission.requireCurrent(c);return c.requestId();}
                public void requireCurrent(Object resource){nativeAdmission.requireCurrent(c,resource);}
            };
            // Match real read-then-submit HTTP composition: a retained read
            // snapshot must not be rewritten by a later report in its transaction.
            var metadata=nativeAdmission.execute("reroute-context-component",UUID.randomUUID(),c->
                nativeReports.courierContexts(bind.apply(c),null,25,v->v.snapshot().items().stream().filter(t->trip.equals(t.tripId())).findFirst().orElseThrow()));
            var input=new LinehaulIncidentReports.Command(trip,metadata.tripVersion(),metadata.assignmentId(),metadata.assignmentVersion(),LinehaulIncidentReports.Type.ROUTE_CHANGE_REQUEST,"Genuine source-test reroute basis");
            reportId=nativeAdmission.execute("reroute-context-component",UUID.randomUUID(),c->
                nativeReports.report(bind.apply(c),UUID.randomUUID(),input,v->v.snapshot().report().reportId()));
        }
        var system=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        String rootName=scalar(f,"SELECT username FROM identity.user_account WHERE id='"+f.rootAccount()+"'::uuid");
        var added=new ArrayList<WorkforceSiteAssignments.Grant>();
        try(var root=system.loginIdentity(new IdentitySessionCommands.Login(rootName,password,UUID.randomUUID()))){
            var rootClaim=root.access();UUID request=UUID.randomUUID();CurrentSessionAdmission requests=(operation,id)->{
                assertEquals(CurrentSessionAdmission.Operation.CURRENT_SESSION,operation);assertEquals(request,id);
                return new CurrentSessionAdmission.Context(rootClaim.sessionId(),rootClaim.accountId(),rootClaim.authVersion(),rootClaim.issuedAt(),rootClaim.expiresAt());
            };
            var administration=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");var workforce=new JdbcWorkforceCommands(source,administration,f.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
            Throwable primary=null;
            try{
                for(UUID site:List.of(origin,destination,finalSite,alternate))for(String permission:List.of("SITE_READ","TRANSFER_READ","TRANSFER_REROUTE")){
                    String count=scalar(f,"SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id='"+staff+"'::uuid AND site_id='"+site+"'::uuid AND permission='"+permission+"' AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp()");
                    if(count.equals("0"))added.add(LinehaulPlanningCommandPostgresCases.grant(source,request,staff,site,permission,until,administration,workforce,assignments));
                }
                if(approval&&!Boolean.getBoolean("test.reroute.routing-full-main"))added.add(LinehaulPlanningCommandPostgresCases.grant(source,request,staff,origin,"TRANSFER_HANDOVER",until,administration,workforce,assignments));
                if(approval)for(UUID receiver:List.of(destination,alternate))added.add(LinehaulPlanningCommandPostgresCases.grant(source,request,staff,receiver,"RECEIVING_READ",until,administration,workforce,assignments));
                if(receiving)added.add(LinehaulPlanningCommandPostgresCases.grant(source,request,staff,alternate,"RECEIVING_CONFIRM",until,administration,workforce,assignments));
                if(physicalFacts)for(String permission:List.of("STATION_INVENTORY_READ","DELIVERY_ELIGIBILITY_READ"))
                    added.add(LinehaulPlanningCommandPostgresCases.grant(source,request,staff,alternate,permission,until,administration,workforce,assignments));
                try(var c=db.migrationConnection();var statement=c.createStatement()){
                    c.setAutoCommit(false);statement.execute("SET LOCAL ROLE "+db.owner());statement.execute("SET LOCAL argopost.operator_environment='TEST'");
                    try(var q=c.prepareStatement("SELECT dispatch.configure_local_reroute_policy('TEST',0,'NETWORK_REROUTE_LOCAL_V1',?)")){q.setTimestamp(1,Timestamp.from(until));assertTrue(q.executeQuery().next());}c.commit();
                }
                try(var loginOps=sessions(source,IdentitySessionStorage.OPS).loginIdentity(new IdentitySessionCommands.Login(opsLogin,password,UUID.randomUUID()))){
                    var claim=loginOps.access();var ops=new JdbcOperationalStaffAdmission(source,token->new CustomerAccessVerifier.Claim(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt()),(id,session)->assertEquals(claim.sessionId(),session),Clock.systemUTC());
                    var reader=new JdbcLinehaulReroutes(source,true,"TEST");
                    var routing=new JdbcStationParcelRoutingReads(source,new JdbcStationParcelReads(source,false),new JdbcHistoricalTariffServices(source,true),false,true);
                    var restrictions=new JdbcDeliveryRestrictionReads(source,true,()->Optional.of(new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1")));
                    var workflow=new LinehaulRerouteSources(ops,reader,routing,restrictions,new JdbcStationNetworkRoutes(source,Clock.systemUTC(),false,"TEST",true));
                    var snapshot=ops.execute("reroute-context-component",UUID.randomUUID(),c->workflow.read(c,origin,trip,reportId));
                    assertEquals(trip,snapshot.context().trip().id());assertEquals("ASSIGNED",snapshot.context().trip().state());
                    assertEquals(2,snapshot.context().cargo().size());assertEquals(2,snapshot.parcels().size());assertEquals(LinehaulEffectiveRoute.RouteKind.ORIGINAL,snapshot.context().effectiveRoute().routeKind());
                    assertEquals(snapshot.context().cargo().stream().map(LinehaulReroutes.Cargo::parcelId).toList(),snapshot.parcels().stream().map(p->p.booked().parcelId()).toList());
                    for(var parcel:snapshot.parcels()){
                        assertEquals("ROAD_STANDARD",parcel.booked().serviceCode());assertEquals("SIM-A2",parcel.booked().destinationCode());assertEquals("SIM-DROP-A1",parcel.booked().dropOffCode());
                        assertEquals(1,parcel.restrictions().revision());assertEquals(DeliveryRestrictionReads.Disposition.CLEAR,parcel.restrictions().restriction().disposition());
                    }
                    assertTrue(snapshot.context().cargo().stream().allMatch(c->c.holderKind()==LinehaulReroutes.HolderKind.SITE&&c.custodyVersion()==1&&c.movementId()==null));
                    var selected=List.of(linkReference(f,origin,alternate),linkReference(f,alternate,finalSite));
                    var selections=snapshot.parcels().stream().map(p->p.booked().shipmentId()).distinct().map(id->new LinehaulRerouteSources.Selection(id,selected)).toList();
                    var plan=ops.execute("reroute-network-source-component",UUID.randomUUID(),c->workflow.plan(c,origin,trip,reportId,selections));
                    assertEquals(alternate,plan.effectiveLeg().destinationSiteId());assertEquals(2,plan.source().parcels().size());
                    assertEquals(2,plan.shipments().stream().flatMap(p->p.parcelIds().stream()).distinct().count());
                    for(var shipment:plan.shipments()){
                        assertEquals(finalSite,shipment.originalFinal().finalSiteId());assertNotEquals(destination,shipment.originalFinal().finalSiteId());
                        assertEquals(1,shipment.originalFinal().originalContinuation().size());assertEquals(destination,shipment.originalFinal().originalContinuation().getFirst().originSiteId());
                        assertEquals(finalSite,shipment.originalFinal().originalContinuation().getLast().destinationSiteId());
                        assertEquals(2,shipment.alternate().hops().size());assertEquals(finalSite,shipment.alternate().finalSiteId());
                    }
                    var stale=selected.getFirst();var staleLinks=List.of(new StationNetworkRoutes.LinkReference(stale.linkId(),stale.linkVersion()+1,stale.originSiteId(),stale.originSiteVersion(),stale.destinationSiteId(),stale.destinationSiteVersion()),selected.getLast());
                    var staleSelections=selections.stream().map(p->new LinehaulRerouteSources.Selection(p.shipmentId(),staleLinks)).toList();
                    denied(LinehaulReroutes.Code.ROUTE_STALE,()->ops.execute("reroute-network-source-component",UUID.randomUUID(),c->workflow.plan(c,origin,trip,reportId,staleSelections)));
                    var unavailable=new LinehaulRerouteSources(ops,reader,routing,new JdbcDeliveryRestrictionReads(source,true,Optional::empty),new JdbcStationNetworkRoutes(source,Clock.systemUTC(),false,"TEST",true));
                    denied(LinehaulReroutes.Code.TRANSFER_UNAVAILABLE,()->ops.execute("reroute-context-component",UUID.randomUUID(),c->unavailable.read(c,origin,trip,reportId)));
                    denied(LinehaulReroutes.Code.RESOURCE_NOT_FOUND,()->ops.execute("reroute-context-component",UUID.randomUUID(),c->workflow.read(c,origin,trip,UUID.randomUUID())));
                    denied(LinehaulReroutes.Code.RESOURCE_NOT_FOUND,()->ops.execute("reroute-context-component",UUID.randomUUID(),c->workflow.read(c,destination,trip,reportId)));
                    LinehaulTransport.RoutedResult departureBeforeApproval=null;
                    var approvalSnapshot=snapshot;
                    if(approval&&phase!=Phase.ASSIGNED){
                        var scope=new LinehaulRerouteApprovalPostgresCases.Scope(f,source,ops,workflow,snapshot,selections,driver,until,request,administration,workforce,assignments,added);
                        scope.grant(origin,"LINEHAUL_HANDOVER");scope.grant(destination,"LINEHAUL_HANDOVER");
                        if(phase==Phase.IN_TRANSIT){scope.grant(origin,"LINEHAUL_TRANSPORT");scope.grant(destination,"LINEHAUL_TRANSPORT");}
                        try(var current=sessions(source,IdentitySessionStorage.COURIER).loginIdentity(new IdentitySessionCommands.Login(login,password,UUID.randomUUID()))){
                            var nc=current.access();var nativeAdmission=new JdbcCourierAdmission(source,token->new CustomerAccessVerifier.Claim(nc.sessionId(),nc.accountId(),nc.authVersion(),nc.issuedAt(),nc.expiresAt()),(id,session)->assertEquals(nc.sessionId(),session),Clock.systemUTC());
                            LinehaulRoutedHandoverPostgresCases.verifyOriginal(f,source,nativeAdmission,ops,trip,origin,snapshot);
                            if(phase==Phase.IN_TRANSIT)departureBeforeApproval=LinehaulRoutedTransportPostgresCases.departOriginal(f,source,nativeAdmission,ops,trip);
                            originalNative=LinehaulRoutedReadPostgresCases.verify(source,nativeAdmission,trip,destination,null);
                        }
                        approvalSnapshot=ops.execute("reroute-phase-current-source",UUID.randomUUID(),c->workflow.read(c,origin,trip,reportId));assertEquals(phase.name(),approvalSnapshot.context().trip().state());
                    }
                    if(approval)new LinehaulRerouteApprovalPostgresCases().exercise(new LinehaulRerouteApprovalPostgresCases.Scope(f,source,ops,workflow,approvalSnapshot,selections,driver,until,request,administration,workforce,assignments,added));
                    if(approval){
                        try(var current=sessions(source,IdentitySessionStorage.COURIER).loginIdentity(new IdentitySessionCommands.Login(login,password,UUID.randomUUID()))){
                            var nativeClaim=current.access();var nativeAdmission=new JdbcCourierAdmission(source,token->new CustomerAccessVerifier.Claim(nativeClaim.sessionId(),nativeClaim.accountId(),nativeClaim.authVersion(),nativeClaim.issuedAt(),nativeClaim.expiresAt()),(id,session)->assertEquals(nativeClaim.sessionId(),session),Clock.systemUTC());
                            LinehaulRoutedReadPostgresCases.verify(source,nativeAdmission,trip,alternate,originalNative);
                            LinehaulRoutedReadPostgresCases.legacyListsNeverHideReroutes(source,nativeAdmission,ops,trip,origin,destination,alternate);
                            if(!Boolean.getBoolean("test.reroute.routing-full-main")&&!Boolean.getBoolean("test.reroute.handover-full-main")){
                                if(phase==Phase.ASSIGNED)LinehaulRoutedHandoverPostgresCases.verify(f,source,nativeAdmission,ops,trip,origin,snapshot);
                                LinehaulRoutedTransportPostgresCases.verify(f,source,nativeAdmission,ops,trip,departureBeforeApproval);
                                if(receiving){
                                    if(completeReceiving){
                                        LinehaulRoutedReceivingPostgresCases.verifyComplete(f,source,nativeAdmission,ops,trip,destination,alternate,driver);
                                        if(physicalFacts){
                                            LinehaulRoutedPhysicalSchemaPostgresCases.upgrade(f.database(),f.realm());
                                            LinehaulRoutedPhysicalFactsPostgresCases.verify(f,source,ops,trip,alternate);
                                        }
                                    }
                                    else if(Boolean.getBoolean("test.reroute.receiving-web-main"))LinehaulRoutedReceivingMainBrowserPostgresCases.verify(f,opsLogin,password,until,trip,destination,alternate,driver);
                                    else LinehaulRoutedReceivingPostgresCases.verifyPartial(f,source,nativeAdmission,ops,trip,destination,alternate,driver);
                                }
                            }
                        }
                        // Revoke the genuine new endpoint grant, then log in again so
                        // this is a current site denial rather than a stale session test.
                        var missing=added.stream().filter(g->g.accountId().equals(driver)&&g.siteId().equals(alternate)&&g.permission().equals("LINEHAUL_TRIP_READ")).findFirst().orElseThrow();
                        LinehaulRoutedReadMainHttpsPostgresCases.Revoker revoke=()->{
                            administration.execute(request,driver,c->{var revokePlan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(driver,missing.version(),"REVOKE_SITE",null,missing.id(),null,null,null,"Owned endpoint denial verification"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,revokePlan),missing.version());});
                            added.remove(missing);
                        };
                        if(prepared==null)revoke.revoke();
                        else if(Boolean.getBoolean("test.reroute.handover-full-main")){
                            LinehaulRoutedHandoverMainHttpsPostgresCases.verify(f,prepared,login,opsLogin,password,until,
                                originalNative,origin,alternate,revoke,completeReceiving);
                            if(physicalFacts)LinehaulRoutedPhysicalFactsPostgresCases.verify(f,source,ops,trip,alternate);
                        }
                        else LinehaulRoutedReadMainHttpsPostgresCases.verify(f,prepared,login,password,until,originalNative,alternate,revoke);
                        try(var current=sessions(source,IdentitySessionStorage.COURIER).loginIdentity(new IdentitySessionCommands.Login(login,password,UUID.randomUUID()))){
                            var nativeClaim=current.access();var nativeAdmission=new JdbcCourierAdmission(source,token->new CustomerAccessVerifier.Claim(nativeClaim.sessionId(),nativeClaim.accountId(),nativeClaim.authVersion(),nativeClaim.issuedAt(),nativeClaim.expiresAt()),(id,session)->assertEquals(nativeClaim.sessionId(),session),Clock.systemUTC());
                            if(!Boolean.getBoolean("test.reroute.routing-full-main")){LinehaulRoutedHandoverPostgresCases.missingEndpoint(source,nativeAdmission,trip);if(!Boolean.getBoolean("test.reroute.handover-full-main"))LinehaulRoutedTransportPostgresCases.missingEndpoint(source,nativeAdmission,trip);}
                            else LinehaulRoutedReadPostgresCases.missingEndpoint(source,nativeAdmission,trip);
                        }
                    }

                }
                if(!approval){assertEquals(before,physical(f));assertEquals("0",scalar(f,"SELECT count(*) FROM dispatch.linehaul_reroute_revision"));assertEquals("0",scalar(f,"SELECT count(*) FROM dispatch.linehaul_reroute_item"));}
                else{
                    var after=physical(f);for(var entry:before.entrySet())if(!(!Boolean.getBoolean("test.reroute.routing-full-main")?Set.of("dispatch.linehaul_trip","dispatch.linehaul_trip_revision","dispatch.pilot_custody","dispatch.custody_movement","dispatch.linehaul_transport_event"):Set.of("dispatch.linehaul_trip","dispatch.linehaul_trip_revision")).contains(entry.getKey())&&!(receiving&&entry.getKey().equals("dispatch.linehaul_receiving_receipt")))assertEquals(entry.getValue(),after.get(entry.getKey()));
                    assertEquals("1",scalar(f,"SELECT count(*) FROM dispatch.linehaul_reroute_revision"));assertEquals("1",scalar(f,"SELECT count(*) FROM dispatch.linehaul_reroute_item"));
                }
            }catch(Exception|Error failure){primary=failure;throw failure;}
            finally{
                Throwable cleanup=null;
                for(var grant:added)try{
                    administration.execute(request,grant.accountId(),c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(grant.accountId(),grant.version(),"REVOKE_SITE",null,grant.id(),null,null,null,"Owned reroute context fixture cleanup"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),grant.version());});
                }catch(RuntimeException|Error failure){if(primary!=null)primary.addSuppressed(failure);else if(cleanup==null)cleanup=failure;else cleanup.addSuppressed(failure);}
                if(primary==null){if(cleanup instanceof RuntimeException failure)throw failure;if(cleanup instanceof Error failure)throw failure;}
            }
        }
    }
}
