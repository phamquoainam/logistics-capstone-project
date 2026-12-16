package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationInventory;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulPlanning;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads;
import com.elogistic.backend.workflow.internal.LinehaulRerouteSources;
import java.time.Clock;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;

/** Genuine existing origin handover engine through the same closed Runtime functions;
 * native admission is real, checklist input is synthetic Source/Test, not Mobile UAT. */
final class LinehaulRoutedHandoverPostgresCases {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static String owner(AdminOnboardingPostgresFixture f,String sql)throws Exception{return CourierNativeAuthOnlyFixture.read(f,sql);}
    private static Map<String,Object> command(UUID trip,long version,JsonNode reference,LinehaulHandover.Scan scan,boolean courierConfirm){
        var body=new LinkedHashMap<String,Object>();body.put("tripId",trip);body.put("expectedVersion",version);body.put("routing",reference);body.put("scan",scan);
        body.put("checklist",courierConfirm?new LinehaulHandover.Checklist(true,true):null);return body;
    }
    private static LinehaulHandover.CourierAccess access(CourierAdmission admission,CourierAdmission.Context c){return new LinehaulHandover.CourierAccess(){
        public UUID accountId(){admission.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){admission.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){admission.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){admission.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){admission.requireCurrent(c,resource);}
    };}
    private static LinehaulHandover.OpsAccess access(OperationalStaffAdmission admission,OperationalStaffAdmission.Context c){return new LinehaulHandover.OpsAccess(){
        public UUID accountId(){admission.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){admission.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){admission.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){admission.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){admission.requireCurrent(c,resource);}
    };}
    private static com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulHandover handovers(DataSource source){return new com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulHandover(source,true,"TEST");}
    private static LinehaulHandover.RoutedCommand typed(Map<String,Object> command){return JSON.readValue(JSON.writeValueAsString(command),LinehaulHandover.RoutedCommand.class);}
    private static JsonNode courierRead(DataSource source,CourierAdmission admission,UUID trip){
        try{return admission.execute("routed-handover-component",UUID.randomUUID(),c->handovers(source).courierRoutedDetail(access(admission,c),trip,v->JSON.valueToTree(v.routedWorkspace())));}
        catch(LinehaulPlanning.Failure failed){if(failed.code()==TRANSFER_UNAVAILABLE)throw new AssertionError("ROUTED_HANDOVER_CURRENT_READ; "+LinehaulRerouteApprovalPostgresCases.safeLastSql(),failed);throw failed;}
    }
    private static JsonNode courierCommand(DataSource source,CourierAdmission admission,UUID key,String op,Map<String,Object> command){return admission.execute("routed-handover-component",UUID.randomUUID(),c->
        handovers(source).courierRoutedCommand(access(admission,c),key,LinehaulHandover.Operation.valueOf(op),typed(command),v->JSON.valueToTree(new LinehaulHandover.RoutedResult(v.routedWorkspace(),v.receipt()))));}
    private static JsonNode opsCommand(DataSource source,OperationalStaffAdmission admission,UUID origin,UUID key,String op,Map<String,Object> command,LinehaulRerouteSources.Snapshot snapshot){return admission.execute("routed-handover-component",UUID.randomUUID(),c->
        handovers(source).routedCommandWithSource(access(admission,c),origin,key,LinehaulHandover.Operation.valueOf(op),typed(command),current->
            new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST").read(new StationInventory.Access(){
                public UUID accountId(){admission.requireCurrent(c);return c.actor().accountId();}
                public void requireCurrent(Object resource){admission.requireCurrent(c,resource);}
            },origin,view->{
                OperationsCoverageReads.Validity combined=null;
                for(var p:snapshot.parcels()){
                    view.requireHeld(p.booked().parcelId(),p.booked().shipmentId());var b=p.booked();
                    var resolved=new JdbcOperationsCoverageReads(source,true,"TEST").resolveBookedService(view::requireCurrent,new OperationsCoverageReads.BookedService(b.datasetVersion(),b.serviceCode(),b.originCode(),b.destinationCode()));
                    assertNotNull(resolved);var validity=resolved.validity();assertNotNull(validity);
                    if(combined==null)combined=validity;else assertEquals(combined,validity,"Verify all actual booked services, never truncate the load");
                }
                assertNotNull(combined);return new StationSorting.CoverageWindow(combined.coverageId(),combined.publishedVersion(),combined.effectiveFrom(),combined.effectiveTo());
            }),v->JSON.valueToTree(new LinehaulHandover.RoutedResult(v.routedWorkspace(),v.receipt()))));}
    static void verify(AdminOnboardingPostgresFixture fixture,DataSource source,CourierAdmission courier,OperationalStaffAdmission ops,UUID trip,UUID origin,LinehaulRerouteSources.Snapshot snapshot)throws Exception{
        verify(fixture,source,courier,ops,trip,origin,snapshot,true);
    }
    static void verifyOriginal(AdminOnboardingPostgresFixture fixture,DataSource source,CourierAdmission courier,OperationalStaffAdmission ops,UUID trip,UUID origin,LinehaulRerouteSources.Snapshot snapshot)throws Exception{verify(fixture,source,courier,ops,trip,origin,snapshot,false);}
    private static void verify(AdminOnboardingPostgresFixture fixture,DataSource source,CourierAdmission courier,OperationalStaffAdmission ops,UUID trip,UUID origin,LinehaulRerouteSources.Snapshot snapshot,boolean approved)throws Exception{
        LinehaulRerouteApprovalPostgresCases.candidateCurrent();
        var before=courierRead(source,courier,trip);assertEquals("LINEHAUL_HANDOVER_ROUTING_2",before.get("schemaVersion").asString());
        long version=before.get("trip").get("version").asLong();assertEquals(snapshot.context().trip().version()+(approved?1:0),version);assertTrue(before.get("canHandover").asBoolean());
        var effective=before.get("effectiveRoute");var reference=new LinkedHashMap<String,Object>();reference.put("routeVersion",effective.get("routeVersion").asLong());reference.put("routeRevisionId",effective.get("routeRevisionId").isNull()?null:effective.get("routeRevisionId").asString());var ref=JSON.valueToTree(reference);
        var stale=approved?JSON.readTree("{\"routeVersion\":0,\"routeRevisionId\":null}"):JSON.valueToTree(Map.of("routeVersion",1,"routeRevisionId",UUID.randomUUID().toString()));
        assertEquals(PRECONDITION_STALE,assertThrows(LinehaulPlanning.Failure.class,()->courierCommand(source,courier,UUID.randomUUID(),"SCAN",command(trip,version,stale,new LinehaulHandover.Scan(LinehaulHandover.ScanKind.SEAL,snapshot.context().trip().seal().id().toString()),false))).code());
        var seals=new ArrayList<LinehaulHandover.Scan>();seals.add(new LinehaulHandover.Scan(LinehaulHandover.ScanKind.SEAL,snapshot.context().trip().seal().id().toString()));
        for(var item:snapshot.context().trip().items())seals.add(new LinehaulHandover.Scan(LinehaulHandover.ScanKind.PARCEL,"AP-P-"+item.parcelId().toString().replace("-","")));
        for(var scan:seals)courierCommand(source,courier,UUID.randomUUID(),"SCAN",command(trip,version,ref,scan,false));
        for(var scan:seals)opsCommand(source,ops,origin,UUID.randomUUID(),"SCAN",command(trip,version,ref,scan,false),snapshot);
        var confirm=command(trip,version,ref,null,false);
        assertEquals(STATE_CONFLICT,assertThrows(LinehaulPlanning.Failure.class,()->opsCommand(source,ops,origin,UUID.randomUUID(),"CONFIRM",confirm,snapshot)).code());
        assertEquals("0",owner(fixture,"SELECT count(*)FROM dispatch.custody_movement"));
        courierCommand(source,courier,UUID.randomUUID(),"CONFIRM",command(trip,version,ref,null,true));
        assertEquals("0",owner(fixture,"SELECT count(*)FROM dispatch.custody_movement"));
        if (approved) LinehaulRoutedTransportPostgresCases.rejectDepartureBeforeHandover(fixture, source, courier, ops, trip);
        UUID key=UUID.randomUUID();var committed=opsCommand(source,ops,origin,key,"CONFIRM",confirm,snapshot);
        assertFalse(committed.get("receipt").get("replayed").asBoolean());assertEquals("HANDOVER_CONFIRMED",committed.get("workspace").get("trip").get("state").asString());
        assertEquals(version+1,committed.get("workspace").get("trip").get("version").asLong());assertEquals(effective.get("routeRevisionId"),committed.get("workspace").get("effectiveRoute").get("routeRevisionId"));
        assertEquals("1",owner(fixture,"SELECT count(*)FROM dispatch.custody_movement WHERE movement_kind='OUTBOUND_HANDOVER'"));
        assertEquals("2",owner(fixture,"SELECT count(*)FROM dispatch.pilot_custody c JOIN dispatch.custody_movement m ON m.id=c.current_movement_id WHERE m.trip_id='"+trip+"'::uuid AND c.current_holder_kind='COURIER'AND c.current_courier_id=m.driver_id AND c.custody_version=2"));
        var replay=opsCommand(source,ops,origin,key,"CONFIRM",confirm,snapshot);assertTrue(replay.get("receipt").get("replayed").asBoolean());assertEquals(committed.get("workspace"),replay.get("workspace"));
        assertEquals("1",owner(fixture,"SELECT count(*)FROM dispatch.custody_movement"));
        var current=courierRead(source,courier,trip);assertEquals("HANDOVER_CONFIRMED",current.get("trip").get("state").asString());assertFalse(current.get("canHandover").asBoolean());
        assertEquals(before.get("trip").get("route"),current.get("trip").get("route"));LinehaulRerouteApprovalPostgresCases.candidateCurrent();
    }
    static void missingEndpoint(DataSource source,CourierAdmission admission,UUID trip){
        assertEquals(AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->courierRead(source,admission,trip)).code());
    }
    private LinehaulRoutedHandoverPostgresCases(){}
}
