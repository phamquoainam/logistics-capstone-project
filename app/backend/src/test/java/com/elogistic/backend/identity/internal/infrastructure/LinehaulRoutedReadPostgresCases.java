package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcStationParcelReads;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;

/** Real current Native admission/physical PG port, not installed Android or route execution. */
final class LinehaulRoutedReadPostgresCases {
    static void upgrade(PostgresTestcontainersSupport.Database db,UUID realm)throws Exception{
        var prior=db.flyway("79",realm);assertEquals("79",prior.info().current().getVersion().toString());
        var history=Arrays.stream(prior.info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        Map<String,String> authority;Map<String,String> facts;
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());authority=authority(c);facts=facts(c);
        }
        var forward=db.flyway("80",realm);
        assertEquals(List.of("80"),Arrays.stream(forward.info().pending()).map(m->m.getVersion().toString()).toList());
        assertEquals(1,forward.migrate().migrationsExecuted);forward.validate();assertEquals(0,forward.migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(forward.info().applied()).limit(history.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());assertEquals(authority,authority(c),"Exact OIDs/owners/ACLs/security/search_path/roles/memberships preserved");
            assertEquals(facts,facts(c),"Populated Booking/Trip/Manifest/Seal/Assignment/custody facts preserved");
        }
        var v80History=Arrays.stream(forward.info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        var guarded=db.flyway("81",realm);assertEquals(List.of("81"),Arrays.stream(guarded.info().pending()).map(m->m.getVersion().toString()).toList());
        assertEquals(1,guarded.migrate().migrationsExecuted);guarded.validate();assertEquals(0,guarded.migrate().migrationsExecuted);
        assertEquals(v80History,Arrays.stream(guarded.info().applied()).limit(v80History.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());assertEquals(authority,authority(c),"V81 exact existing OIDs/owner/ACL/roles preserved");
            assertEquals(facts,facts(c),"V81 changes no populated business facts");
        }
        LinehaulRoutedHandoverSchemaPostgresCases.upgrade(db,realm);
    }
    static Map<String,String> authority(Connection c)throws Exception{
        var result=new TreeMap<String,String>();
        try(var s=c.createStatement();var r=s.executeQuery("""
            SELECT 'f:'||p.oid,p.proowner::text||':'||coalesce(p.proacl::text,'')||':'||p.prosecdef||':'||coalesce(p.proconfig::text,'')
            FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname NOT LIKE 'pg_%' AND n.nspname<>'information_schema'
            UNION ALL SELECT 'r:'||c.oid,c.relowner::text||':'||coalesce(c.relacl::text,'') FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname NOT LIKE 'pg_%' AND n.nspname<>'information_schema'
            UNION ALL SELECT 'n:'||n.oid,n.nspowner::text||':'||coalesce(n.nspacl::text,'') FROM pg_namespace n WHERE n.nspname NOT LIKE 'pg_%' AND n.nspname<>'information_schema'
            UNION ALL SELECT 'role:'||oid,rolsuper::text||':'||rolcreaterole||':'||rolcreatedb||':'||rolcanlogin||':'||rolreplication||':'||rolbypassrls FROM pg_roles
            UNION ALL SELECT 'membership:'||roleid||':'||member||':'||grantor,admin_option::text||':'||inherit_option||':'||set_option FROM pg_auth_members
            UNION ALL SELECT 'default:'||oid,coalesce(defaclacl::text,'') FROM pg_default_acl
            """)){while(r.next())result.put(r.getString(1),r.getString(2));}return result;
    }
    static Map<String,String> facts(Connection c)throws Exception{
        var result=new TreeMap<String,String>();
        for(String table:List.of("orders.pilot_shipment","orders.pilot_parcel","finance.pilot_shipping_obligation","dispatch.pilot_custody","dispatch.custody_movement","dispatch.station_manifest","dispatch.station_manifest_revision","dispatch.station_manifest_item","dispatch.station_manifest_seal","dispatch.linehaul_trip","dispatch.linehaul_trip_revision","dispatch.linehaul_trip_assignment","dispatch.linehaul_manifest_allocation","dispatch.linehaul_transport_event","dispatch.linehaul_receiving_receipt","dispatch.linehaul_reroute_revision","dispatch.linehaul_reroute_item","dispatch.linehaul_handover_scan","dispatch.linehaul_handover_confirmation","dispatch.custody_movement_item","dispatch.station_command_receipt","dispatch.station_command_audit","dispatch.linehaul_shipment_occurrence")){
            try(var s=c.createStatement();var r=s.executeQuery("SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+table+" t")){assertTrue(r.next());result.put(table,r.getString(1));}
        }return result;
    }
    private static LinehaulPlanning.CourierAccess access(CourierAdmission admission,CourierAdmission.Context c){return new LinehaulPlanning.CourierAccess(){
        public UUID accountId(){admission.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){admission.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){admission.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){admission.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){admission.requireCurrent(c,resource);}
    };}
    private static void denied(LinehaulPlanning.Code code,org.junit.jupiter.api.function.Executable action){assertEquals(code,assertThrows(LinehaulPlanning.Failure.class,action).code());}
    static LinehaulPlanning.RoutedTrip verify(DataSource source,CourierAdmission admission,UUID trip,UUID destination,LinehaulPlanning.RoutedTrip original){
        var reader=new JdbcLinehaulPlanning(source,true,"TEST");var escaped=new AtomicReference<LinehaulPlanning.RoutedTripView>();
        var actual=admission.execute("native-routed-read-component",UUID.randomUUID(),c->reader.courierRoutedDetail(access(admission,c),trip,v->{
            escaped.set(v);var value=v.routedTrip();assertEquals(trip,value.trip().id());assertEquals(destination,value.effectiveRoute().effectiveLeg().destinationSiteId());
            assertEquals(c.actor().accountId(),value.trip().assignment().driverId());
            var refs=value.trip().items().stream().map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
            var labels=new JdbcStationParcelReads(source,true).expectedTransferLabels(new StationParcelReads.ExpectedTransferAccess(){
                public void requireCurrent(Object resource){admission.requireCurrent(c,resource);v.requireCurrent(resource);}
                public void requireExpectedBinding(StationParcelReads.Binding binding){v.requireExpected(binding.parcelId(),binding.shipmentId());}
            },refs);
            assertEquals(refs.size(),labels.size());
            for(int n=0;n<refs.size();n++){
                assertEquals(refs.get(n).parcelId(),labels.get(n).parcelId());assertEquals(refs.get(n).shipmentId(),labels.get(n).shipmentId());
                assertEquals("AP-P-"+refs.get(n).parcelId().toString().replace("-",""),labels.get(n).barcode());
            }
            denied(RESOURCE_NOT_FOUND,()->v.requireExpected(UUID.randomUUID(),refs.getFirst().shipmentId()));return value;
        }));
        denied(AUTHORITY_REQUIRED,()->escaped.get().routedTrip());
        var page=admission.execute("native-routed-read-component",UUID.randomUUID(),c->reader.courierRoutedList(access(admission,c),null,1));
        // Planning LIST is explicitly ASSIGNED-only in frozen V80. A known later
        // lifecycle is checked through detail and its own Transport page, never
        // inferred absent from this phase-filtered planning list.
        int planningCount=actual.trip().state().equals("ASSIGNED")?1:0;
        assertEquals(planningCount,page.total());assertEquals(planningCount,page.items().size());assertNull(page.nextAfter());if(planningCount==1)assertEquals(actual.effectiveRoute(),page.items().getFirst().effectiveRoute());
        var after=admission.execute("native-routed-read-component",UUID.randomUUID(),c->reader.courierRoutedList(access(admission,c),trip,1));
        assertEquals(planningCount,after.total());assertTrue(after.items().isEmpty());assertNull(after.nextAfter());
        denied(RESOURCE_NOT_FOUND,()->admission.execute("native-routed-read-component",UUID.randomUUID(),c->reader.courierRoutedDetail(access(admission,c),UUID.randomUUID(),v->v.routedTrip())));
        if(original==null){assertEquals(LinehaulEffectiveRoute.RouteKind.ORIGINAL,actual.effectiveRoute().routeKind());assertEquals(0,actual.effectiveRoute().routeVersion());assertTrue(actual.effectiveRoute().continuations().isEmpty());}
        else{
            assertEquals(LinehaulEffectiveRoute.RouteKind.REROUTED,actual.effectiveRoute().routeKind());assertEquals(1,actual.effectiveRoute().routeVersion());
            assertEquals(original.trip().route(),actual.trip().route());assertEquals(original.trip().items(),actual.trip().items());assertEquals(original.trip().assignment(),actual.trip().assignment());
            assertEquals(original.trip().seal(),actual.trip().seal());assertEquals(original.trip().version()+1,actual.trip().version());assertEquals(original.trip().state(),actual.trip().state());
            denied(TRANSFER_UNAVAILABLE,()->admission.execute("native-routed-read-component",UUID.randomUUID(),c->reader.courierList(access(admission,c),trip,1)));
            denied(TRANSFER_UNAVAILABLE,()->admission.execute("native-routed-read-component",UUID.randomUUID(),c->reader.courierDetail(access(admission,c),trip,v->v.trip())));
        }return actual;
    }
    static void missingEndpoint(DataSource source,CourierAdmission admission,UUID trip){
        var reader=new JdbcLinehaulPlanning(source,true,"TEST");
        denied(AUTHORITY_REQUIRED,()->admission.execute("native-routed-denial-component",UUID.randomUUID(),c->reader.courierRoutedDetail(access(admission,c),trip,v->v.routedTrip())));
        denied(AUTHORITY_REQUIRED,()->admission.execute("native-routed-denial-component",UUID.randomUUID(),c->reader.courierRoutedList(access(admission,c),trip,1)));
    }
    private interface LegacyCourierAccess extends LinehaulHandover.CourierAccess,LinehaulTransport.Access {}
    private static LegacyCourierAccess legacyAccess(CourierAdmission admission,CourierAdmission.Context c){
        var current=access(admission,c);return new LegacyCourierAccess(){
            public UUID accountId(){return current.accountId();}public UUID sessionId(){return current.sessionId();}
            public long securityVersion(){return current.securityVersion();}public UUID requestId(){return current.requestId();}
            public void requireCurrent(Object resource){current.requireCurrent(resource);}
        };
    }
    private static LinehaulReceiving.Access opsAccess(OperationalStaffAdmission admission,OperationalStaffAdmission.Context c){return new LinehaulReceiving.Access(){
        public UUID accountId(){admission.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){admission.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){admission.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){admission.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){admission.requireCurrent(c,resource);}
    };}
    static void legacyListsNeverHideReroutes(DataSource source,CourierAdmission courier,OperationalStaffAdmission ops,UUID trip,UUID origin,UUID oldDestination,UUID destination){
        var handovers=new JdbcLinehaulHandover(source,true,"TEST");var transport=new JdbcLinehaulTransport(source,true,"TEST");var receiving=new JdbcLinehaulReceiving(source,true,"TEST");
        // Real current native roles include every existing phase READ prerequisite.
        // A cursor after the diverted Trip must not conceal an unrepresentable row.
        assertAll("LEGACY_REROUTE_BEFORE_PAGINATION",
            ()->denied(TRANSFER_UNAVAILABLE,()->courier.execute("legacy-reroute-guard",UUID.randomUUID(),c->handovers.courierList(legacyAccess(courier,c),trip,1))),
            ()->denied(TRANSFER_UNAVAILABLE,()->courier.execute("legacy-reroute-guard",UUID.randomUUID(),c->transport.list(legacyAccess(courier,c),trip,1))),
            ()->denied(TRANSFER_UNAVAILABLE,()->ops.execute("legacy-reroute-guard",UUID.randomUUID(),c->handovers.list(opsAccess(ops,c),origin,trip,1))),
            ()->denied(TRANSFER_UNAVAILABLE,()->ops.execute("legacy-reroute-guard",UUID.randomUUID(),c->receiving.list(opsAccess(ops,c),oldDestination,trip,1))),
            ()->denied(TRANSFER_UNAVAILABLE,()->ops.execute("legacy-reroute-guard",UUID.randomUUID(),c->receiving.list(opsAccess(ops,c),destination,trip,1))));
    }
    private LinehaulRoutedReadPostgresCases(){}
}
