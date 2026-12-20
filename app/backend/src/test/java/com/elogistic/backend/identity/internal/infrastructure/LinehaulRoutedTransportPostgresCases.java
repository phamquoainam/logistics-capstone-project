package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.orders.internal.infrastructure.JdbcStationParcelReads;
import com.elogistic.backend.workflow.internal.LinehaulReceivingWorkflow;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;

/** Genuine original public workflow/PG transactions, not installed Native or HTTP. */
final class LinehaulRoutedTransportPostgresCases {
    private static JdbcLinehaulTransport engine(DataSource source){return new JdbcLinehaulTransport(source,true,"TEST");}
    private static LinehaulTransport.Access access(CourierAdmission a,CourierAdmission.Context c){return new LinehaulTransport.Access(){
        public UUID accountId(){a.requireCurrent(c);return c.actor().accountId();}public UUID sessionId(){a.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){a.requireCurrent(c);return c.actor().securityVersion();}public UUID requestId(){a.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){a.requireCurrent(c,resource);}
    };}
    private static String owner(AdminOnboardingPostgresFixture f,String sql)throws Exception{return CourierNativeAuthOnlyFixture.read(f,sql);}
    static void upgrade(AdminOnboardingPostgresFixture f)throws Exception{var db=f.database();String version=db.flyway("83",f.realm()).info().current().getVersion().toString();if(version.equals("82"))LinehaulRoutedTransportSchemaPostgresCases.upgrade(db,f.realm());else assertEquals("83",version);}
    private static LinehaulReceivingWorkflow flow(DataSource s,CourierAdmission c,OperationalStaffAdmission o){return new LinehaulReceivingWorkflow(o,c,engine(s),new JdbcLinehaulReceiving(s,true,"TEST"),new JdbcStationParcelReads(s,true));}
    private static LinehaulHandover.RouteReference ref(LinehaulTransport.RoutedWorkspace w){return new LinehaulHandover.RouteReference(w.effectiveRoute().routeVersion(),w.effectiveRoute().routeRevisionId());}
    private static LinehaulTransport.RoutedWorkspace read(DataSource s,CourierAdmission c,OperationalStaffAdmission o,UUID trip){return c.execute("routed-transport-component",UUID.randomUUID(),a->flow(s,c,o).transportRoutedDetail(a,trip));}
    private static LinehaulTransport.RoutedResult command(DataSource s,CourierAdmission c,OperationalStaffAdmission o,UUID key,LinehaulTransport.Operation operation,LinehaulTransport.RoutedCommand input){return c.execute("routed-transport-component",UUID.randomUUID(),a->flow(s,c,o).transportRoutedCommand(a,key,operation,input));}
    // CUR-06-N02: even a complete Driver checklist cannot replace the Station's confirmation.
    static void rejectDepartureBeforeHandover(AdminOnboardingPostgresFixture fixture, DataSource source,
            CourierAdmission courier, OperationalStaffAdmission ops, UUID trip) throws Exception {
        upgrade(fixture);
        var before = read(source, courier, ops, trip);
        assertEquals("ASSIGNED", before.trip().state());
        assertEquals(LinehaulEffectiveRoute.RouteKind.REROUTED, before.effectiveRoute().routeKind());
        assertFalse(before.canDepart());
        assertNull(before.handoverId());
        assertTrue(before.courierHeldParcelIds().isEmpty());
        var input = new LinehaulTransport.RoutedCommand(trip, before.trip().version(), ref(before));
        denied(STATE_CONFLICT, () -> command(source, courier, ops, UUID.randomUUID(), LinehaulTransport.Operation.DEPART, input));
        assertEquals(before, read(source, courier, ops, trip));
        assertEquals("0", owner(fixture, "SELECT count(*) FROM dispatch.linehaul_transport_event WHERE trip_id='" + trip + "'::uuid"));
        assertEquals("0", owner(fixture, "SELECT count(*) FROM dispatch.custody_movement"));
    }

    static LinehaulTransport.RoutedResult departOriginal(AdminOnboardingPostgresFixture f,DataSource s,CourierAdmission c,OperationalStaffAdmission o,UUID trip)throws Exception{
        upgrade(f);var w=read(s,c,o,trip);assertEquals(LinehaulEffectiveRoute.RouteKind.ORIGINAL,w.effectiveRoute().routeKind());assertTrue(w.canDepart());
        var r=command(s,c,o,UUID.randomUUID(),LinehaulTransport.Operation.DEPART,new LinehaulTransport.RoutedCommand(trip,w.trip().version(),ref(w)));assertEquals("IN_TRANSIT",r.workspace().trip().state());return r;
    }
    private static void denied(LinehaulPlanning.Code expected,org.junit.jupiter.api.function.Executable work){assertEquals(expected,assertThrows(LinehaulPlanning.Failure.class,work).code());}
    static void verify(AdminOnboardingPostgresFixture f,DataSource s,CourierAdmission c,OperationalStaffAdmission o,UUID trip,LinehaulTransport.RoutedResult oldDeparture)throws Exception{
        upgrade(f);var w=read(s,c,o,trip);assertEquals(LinehaulEffectiveRoute.RouteKind.REROUTED,w.effectiveRoute().routeKind());assertEquals(1,w.effectiveRoute().routeVersion());
        String custody=owner(f,"SELECT md5(jsonb_agg(to_jsonb(x)ORDER BY x.parcel_id)::text)FROM dispatch.pilot_custody x");String movements=owner(f,"SELECT count(*)FROM dispatch.custody_movement");
        assertEquals("1",movements);assertEquals(2,w.courierHeldParcelIds().size());for(var item:w.trip().items())assertEquals("AP-P-"+item.parcelId().toString().replace("-",""),item.barcode());
        var escaped=new AtomicReference<LinehaulTransport.RoutedView>();var e=engine(s);
        c.execute("routed-transport-component",UUID.randomUUID(),a->e.routedDetail(access(c,a),trip,v->{escaped.set(v);denied(RESOURCE_NOT_FOUND,()->v.requireHeld(UUID.randomUUID(),w.trip().items().getFirst().shipmentId()));return v.routedWorkspace();}));
        denied(AUTHORITY_REQUIRED,()->escaped.get().routedWorkspace());denied(RESOURCE_NOT_FOUND,()->read(s,c,o,UUID.randomUUID()));
        var page=c.execute("routed-transport-component",UUID.randomUUID(),a->e.routedList(access(c,a),null,1));assertEquals(1,page.total());assertEquals(1,page.items().size());assertEquals(w.effectiveRoute(),page.items().getFirst().effectiveRoute());
        var cursor=c.execute("routed-transport-component",UUID.randomUUID(),a->e.routedList(access(c,a),trip,1));assertEquals(1,cursor.total());assertTrue(cursor.items().isEmpty());
        denied(TRANSFER_UNAVAILABLE,()->c.execute("routed-transport-component",UUID.randomUUID(),a->e.detail(access(c,a),trip,LinehaulTransport.View::workspace)));
        var operation=w.canDepart()?LinehaulTransport.Operation.DEPART:LinehaulTransport.Operation.ARRIVE;var input=new LinehaulTransport.RoutedCommand(trip,w.trip().version(),ref(w));
        denied(PRECONDITION_STALE,()->command(s,c,o,UUID.randomUUID(),operation,new LinehaulTransport.RoutedCommand(trip,input.expectedVersion(),new LinehaulHandover.RouteReference(0,null))));
        RuntimeException rollback=assertThrows(RuntimeException.class,()->c.execute("routed-transport-component",UUID.randomUUID(),a->e.routedCommand(access(c,a),UUID.randomUUID(),operation,input,v->{v.routedWorkspace();throw new IllegalStateException("OWNED_TRANSPORT_STAGE_ROLLBACK");})));
        assertTrue(Objects.toString(rollback.getMessage(),"").contains("OWNED_TRANSPORT_STAGE_ROLLBACK"));assertEquals(w.trip().version(),read(s,c,o,trip).trip().version());
        LinehaulTransport.RoutedResult departure=oldDeparture;
        if(w.canDepart()){
            UUID key=UUID.randomUUID();departure=command(s,c,o,key,LinehaulTransport.Operation.DEPART,input);assertFalse(departure.receipt().replayed());assertEquals("IN_TRANSIT",departure.workspace().trip().state());assertEquals(w.trip().version()+1,departure.workspace().trip().version());
            var replay=command(s,c,o,key,LinehaulTransport.Operation.DEPART,input);assertTrue(replay.receipt().replayed());assertEquals(departure.workspace(),replay.workspace());
            denied(IDEMPOTENCY_CONFLICT,()->command(s,c,o,key,LinehaulTransport.Operation.DEPART,new LinehaulTransport.RoutedCommand(trip,input.expectedVersion(),new LinehaulHandover.RouteReference(0,null))));
        }else{
            assertNotNull(departure);assertEquals(departure.workspace().departure(),w.departure());assertEquals(LinehaulEffectiveRoute.RouteKind.ORIGINAL,w.departureRoute().routeKind());assertNotEquals(w.departureRoute().effectiveLeg().destinationSiteId(),w.effectiveRoute().effectiveLeg().destinationSiteId());
            var old=departure;var recovered=c.execute("routed-transport-component",UUID.randomUUID(),a->flow(s,c,o).transportRoutedRecover(a,old.receipt().operationId()));assertTrue(recovered.receipt().replayed());assertEquals(old.workspace(),recovered.workspace());
            var original=new LinehaulTransport.RoutedCommand(trip,old.workspace().trip().version()-1,new LinehaulHandover.RouteReference(0,null));assertEquals(old.workspace(),command(s,c,o,old.receipt().operationId(),LinehaulTransport.Operation.DEPART,original).workspace());
        }
        assertEquals(custody,owner(f,"SELECT md5(jsonb_agg(to_jsonb(x)ORDER BY x.parcel_id)::text)FROM dispatch.pilot_custody x"));
        var transit=read(s,c,o,trip);assertTrue(transit.canArrive());assertFalse(transit.canDepart());UUID arrivalKey=UUID.randomUUID();var arrivalInput=new LinehaulTransport.RoutedCommand(trip,transit.trip().version(),ref(transit));
        var arrival=command(s,c,o,arrivalKey,LinehaulTransport.Operation.ARRIVE,arrivalInput);assertEquals("ARRIVED",arrival.workspace().trip().state());assertFalse(arrival.workspace().canArrive());assertEquals(transit.trip().version()+1,arrival.workspace().trip().version());
        assertEquals(departure.workspace().departure(),arrival.workspace().departure());assertEquals(departure.workspace().departureRoute(),arrival.workspace().departureRoute());assertEquals(arrival.workspace().effectiveRoute(),arrival.workspace().arrivalRoute());
        assertEquals(transit.trip().route(),arrival.workspace().trip().route());assertEquals(transit.trip().seal(),arrival.workspace().trip().seal());assertEquals(transit.trip().assignment(),arrival.workspace().trip().assignment());assertEquals(transit.trip().items(),arrival.workspace().trip().items());
        assertTrue(command(s,c,o,arrivalKey,LinehaulTransport.Operation.ARRIVE,arrivalInput).receipt().replayed());denied(PRECONDITION_STALE,()->command(s,c,o,UUID.randomUUID(),LinehaulTransport.Operation.ARRIVE,arrivalInput));
        assertEquals(custody,owner(f,"SELECT md5(jsonb_agg(to_jsonb(x)ORDER BY x.parcel_id)::text)FROM dispatch.pilot_custody x"));assertEquals(movements,owner(f,"SELECT count(*)FROM dispatch.custody_movement"));
        assertEquals("2",owner(f,"SELECT count(*)FROM dispatch.linehaul_transport_event WHERE trip_id='"+trip+"'::uuid"));assertEquals("2",owner(f,"SELECT count(*)FROM dispatch.station_command_receipt r JOIN dispatch.station_command_audit a ON a.id=r.audit_id WHERE r.target_id='"+trip+"'::uuid AND r.operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE')AND a.operation_key=r.operation_key"));
        assertEquals("1",owner(f,"SELECT count(*)FROM dispatch.linehaul_transport_event e JOIN dispatch.linehaul_reroute_revision r ON r.id=e.reroute_revision_id AND r.trip_id=e.trip_id AND r.destination_site_id=e.destination_site_id WHERE e.trip_id='"+trip+"'::uuid AND e.kind='ARRIVE'"));
        assertEquals("0",owner(f,"SELECT count(*)FROM dispatch.linehaul_receiving_receipt"));
    }
    static void missingEndpoint(DataSource s,CourierAdmission c,UUID trip){var e=engine(s);denied(AUTHORITY_REQUIRED,()->c.execute("routed-transport-denial",UUID.randomUUID(),a->e.routedDetail(access(c,a),trip,LinehaulTransport.RoutedView::routedWorkspace)));denied(AUTHORITY_REQUIRED,()->c.execute("routed-transport-denial",UUID.randomUUID(),a->e.routedList(access(c,a),trip,1)));}
    private LinehaulRoutedTransportPostgresCases(){}
}
