package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.orders.internal.infrastructure.JdbcStationParcelReads;
import com.elogistic.backend.workflow.internal.LinehaulReceivingWorkflow;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;

/** Same genuine approved in-transit Trip and actual arrival. Partial receiving is
 * verified through native public workflows/PG, not installed Native or Web UI. */
final class LinehaulRoutedReceivingPostgresCases {
    private static LinehaulReceiving.Access access(OperationalStaffAdmission ops,OperationalStaffAdmission.Context c){return new LinehaulReceiving.Access(){
        public UUID accountId(){ops.requireCurrent(c);return c.actor().accountId();}public UUID sessionId(){ops.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){ops.requireCurrent(c);return c.actor().securityVersion();}public UUID requestId(){ops.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){ops.requireCurrent(c,resource);}
    };}
    private static void denied(LinehaulPlanning.Code expected,org.junit.jupiter.api.function.Executable work){assertEquals(expected,assertThrows(LinehaulPlanning.Failure.class,work).code());}
    private static String owner(AdminOnboardingPostgresFixture f,String sql)throws Exception{return CourierNativeAuthOnlyFixture.read(f,sql);}
    private static LinehaulHandover.RouteReference ref(LinehaulReceiving.RoutedWorkspace w){return new LinehaulHandover.RouteReference(w.effectiveRoute().routeVersion(),w.effectiveRoute().routeRevisionId());}
    static void verifyPartial(AdminOnboardingPostgresFixture f,DataSource s,CourierAdmission courier,OperationalStaffAdmission ops,UUID trip,UUID originalReceiver,UUID receiver,UUID driver)throws Exception{
        var db=f.database();assertEquals("83",db.flyway("84",f.realm()).info().current().getVersion().toString());LinehaulRoutedReceivingSchemaPostgresCases.upgrade(db,f.realm());
        var port=new JdbcLinehaulReceiving(s,true,"TEST");var flow=new LinehaulReceivingWorkflow(ops,courier,new JdbcLinehaulTransport(s,true,"TEST"),port,new JdbcStationParcelReads(s,true));
        java.util.function.Supplier<LinehaulReceiving.RoutedWorkspace> read=()->ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedDetail(c,receiver,trip));
        var initial=read.get();assertEquals("ARRIVED",initial.trip().state());assertEquals(2,initial.reconciliation().remainingParcelIds().size());assertTrue(initial.destinationHeldParcelIds().isEmpty());
        assertEquals(originalReceiver,initial.trip().route().destinationSiteId());assertEquals(receiver,initial.effectiveRoute().effectiveLeg().destinationSiteId());assertEquals(1,initial.effectiveRoute().routeVersion());
        assertEquals(initial.arrival().tripVersion(),initial.arrivalRoute().tripVersion());assertEquals(initial.effectiveRoute().routeRevisionId(),initial.arrivalRoute().routeRevisionId());
        var page=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.incomingRouted(c,receiver,null,1));assertEquals(1,page.total());assertEquals(trip,page.items().getFirst().trip().id());assertEquals(initial.effectiveRoute(),page.items().getFirst().effectiveRoute());
        var cursor=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.incomingRouted(c,receiver,trip,1));assertEquals(1,cursor.total());assertTrue(cursor.items().isEmpty());
        var oldPage=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.incomingRouted(c,originalReceiver,null,1));assertEquals(0,oldPage.total());assertTrue(oldPage.items().isEmpty());
        denied(RESOURCE_NOT_FOUND,()->ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedDetail(c,originalReceiver,trip)));
        denied(TRANSFER_UNAVAILABLE,()->ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.incoming(c,receiver,trip,1)));
        denied(TRANSFER_UNAVAILABLE,()->ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.incoming(c,originalReceiver,trip,1)));
        denied(RESOURCE_NOT_FOUND,()->ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedRecover(c,receiver,UUID.randomUUID())));
        var items=initial.trip().items();var accepted=items.getFirst();var remaining=items.getLast();assertNotEquals(accepted.parcelId(),remaining.parcelId());
        long version=initial.trip().version();var sealInput=new LinehaulReceiving.RoutedCommand(trip,version,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,initial.trip().seal().id().toString()),null,null,ref(initial));
        String before=owner(f,"SELECT count(*)FROM dispatch.station_command_receipt");
        var rollback=assertThrows(IllegalStateException.class,()->ops.execute("routed-receiving-ops",UUID.randomUUID(),c->{flow.receivingRoutedCommand(c,receiver,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,sealInput);throw new IllegalStateException("OWNED_ROUTED_RECEIVING_ROLLBACK");}));
        assertEquals("OWNED_ROUTED_RECEIVING_ROLLBACK",rollback.getMessage());assertEquals(before,owner(f,"SELECT count(*)FROM dispatch.station_command_receipt"));assertTrue(read.get().scans().isEmpty());
        denied(PRECONDITION_STALE,()->ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedCommand(c,receiver,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.RoutedCommand(trip,version,sealInput.scan(),null,null,new LinehaulHandover.RouteReference(0,null)))));
        UUID sealKey=UUID.randomUUID();var seal=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedCommand(c,receiver,sealKey,LinehaulReceiving.Operation.SCAN,sealInput));assertFalse(seal.receipt().replayed());assertTrue(seal.workspace().reconciliation().sealVerified());
        var parcelInput=new LinehaulReceiving.RoutedCommand(trip,version,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,accepted.barcode()),null,null,ref(initial));
        var scanned=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedCommand(c,receiver,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,parcelInput));
        var scanIds=scanned.workspace().scans().stream().filter(x->x.classification()==LinehaulReceiving.Classification.MATCHED).map(LinehaulReceiving.ObservedScan::id).toList();assertEquals(2,scanIds.size());
        var reconcileInput=new LinehaulReceiving.RoutedCommand(trip,version,null,scanIds,List.of(),ref(initial));
        var reconciled=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedCommand(c,receiver,UUID.randomUUID(),LinehaulReceiving.Operation.RECONCILE,reconcileInput));
        assertEquals(List.of(accepted.parcelId()),reconciled.workspace().reconciliation().validScannedParcelIds());assertEquals(List.of(remaining.parcelId()),reconciled.workspace().reconciliation().missingParcelIds());assertTrue(reconciled.workspace().canConfirm());
        UUID key=UUID.randomUUID();var input=new LinehaulReceiving.RoutedCommand(trip,version,null,scanIds,null,ref(initial));
        var result=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedCommand(c,receiver,key,LinehaulReceiving.Operation.CONFIRM,input));
        assertFalse(result.receipt().replayed());var current=result.workspace();assertEquals("RECEIVING",current.trip().state());assertEquals(version+1,current.trip().version());
        assertEquals(List.of(accepted.parcelId()),current.destinationHeldParcelIds());assertEquals(List.of(remaining.parcelId()),current.reconciliation().remainingParcelIds());assertEquals(initial.trip().route(),current.trip().route());assertEquals(initial.trip().seal(),current.trip().seal());assertEquals(initial.trip().assignment(),current.trip().assignment());assertEquals(initial.trip().items(),current.trip().items());assertEquals(initial.arrival(),current.arrival());assertEquals(initial.arrivalRoute(),current.arrivalRoute());
        assertEquals(1,current.receivingReceipts().size());assertEquals(List.of(accepted.parcelId()),current.receivingReceipts().getFirst().items().stream().map(LinehaulReceiving.AcceptedItem::parcelId).toList());
        assertTrue(current.reconciliation().discrepancies().stream().anyMatch(x->x.kind()==LinehaulReceiving.DiscrepancyKind.MISSING&&remaining.parcelId().equals(x.parcelId())&&x.state().equals("OPEN")));
        assertEquals("1",owner(f,"SELECT count(*)FROM dispatch.pilot_custody c JOIN dispatch.carrier_site site ON site.code=c.current_site_code WHERE c.parcel_id='"+accepted.parcelId()+"'::uuid AND c.current_holder_kind='SITE'AND site.id='"+receiver+"'::uuid AND c.current_courier_id IS NULL"));
        assertEquals("1",owner(f,"SELECT count(*)FROM dispatch.pilot_custody WHERE parcel_id='"+remaining.parcelId()+"'::uuid AND current_holder_kind='COURIER'AND current_courier_id='"+driver+"'::uuid AND current_site_code IS NULL"));
        assertEquals("2",owner(f,"SELECT count(*)FROM dispatch.custody_movement"));assertEquals("1",owner(f,"SELECT count(*)FROM dispatch.linehaul_receiving_receipt r JOIN dispatch.linehaul_reroute_revision rr ON rr.id=r.reroute_revision_id AND rr.destination_site_id=r.site_id WHERE r.trip_id='"+trip+"'::uuid"));
        var replay=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedCommand(c,receiver,key,LinehaulReceiving.Operation.CONFIRM,input));assertTrue(replay.receipt().replayed());assertEquals(result.workspace(),replay.workspace());
        var recovery=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedRecover(c,receiver,key));assertTrue(recovery.receipt().replayed());assertEquals(result.workspace(),recovery.workspace());
        var originalSeal=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedRecover(c,receiver,sealKey));assertEquals(seal.workspace(),originalSeal.workspace());assertEquals("ARRIVED",originalSeal.workspace().trip().state());assertEquals("RECEIVING",read.get().trip().state());
        denied(PRECONDITION_STALE,()->ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedCommand(c,receiver,UUID.randomUUID(),LinehaulReceiving.Operation.CONFIRM,input)));
        denied(IDEMPOTENCY_CONFLICT,()->ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedCommand(c,receiver,key,LinehaulReceiving.Operation.CONFIRM,new LinehaulReceiving.RoutedCommand(trip,version,null,scanIds,null,new LinehaulHandover.RouteReference(0,null)))));
        var escaped=new AtomicReference<LinehaulReceiving.RoutedView>();ops.execute("routed-receiving-ops",UUID.randomUUID(),c->port.routedRecover(access(ops,c),receiver,key,v->{v.requireRecorded(accepted.parcelId(),accepted.shipmentId());v.requireHeld(accepted.parcelId(),accepted.shipmentId());denied(RESOURCE_NOT_FOUND,()->v.requireRecorded(remaining.parcelId(),remaining.shipmentId()));denied(RESOURCE_NOT_FOUND,()->v.requireHeld(remaining.parcelId(),remaining.shipmentId()));escaped.set(v);return null;}));denied(AUTHORITY_REQUIRED,()->escaped.get().routedWorkspace());
        System.out.println("GENUINE_REROUTED_CURRENT_DESTINATION_PARTIAL_RECEIVING_PG_PASS");
    }
    /** Complete this physical leg only. Its frozen onward Final is still unfinished. */
    static void verifyComplete(AdminOnboardingPostgresFixture f,DataSource source,CourierAdmission courier,OperationalStaffAdmission ops,UUID trip,UUID originalReceiver,UUID receiver,UUID driver)throws Exception{
        var db=f.database();assertEquals("83",db.flyway("84",f.realm()).info().current().getVersion().toString());LinehaulRoutedReceivingSchemaPostgresCases.upgrade(db,f.realm());
        var flow=new LinehaulReceivingWorkflow(ops,courier,new JdbcLinehaulTransport(source,true,"TEST"),new JdbcLinehaulReceiving(source,true,"TEST"),new JdbcStationParcelReads(source,true));
        var initial=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedDetail(c,receiver,trip));
        assertEquals("ARRIVED",initial.trip().state());assertEquals(originalReceiver,initial.trip().route().destinationSiteId());assertEquals(receiver,initial.effectiveRoute().effectiveLeg().destinationSiteId());
        assertEquals(2,initial.trip().items().size());assertEquals(2,initial.reconciliation().remainingParcelIds().size());assertTrue(initial.destinationHeldParcelIds().isEmpty());
        long version=initial.trip().version();var observed=new ArrayList<LinehaulReceiving.Scan>();observed.add(new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,initial.trip().seal().id().toString()));
        for(var item:initial.trip().items())observed.add(new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,item.barcode()));
        LinehaulReceiving.RoutedWorkspace scanned=initial;
        for(var scan:observed){var input=new LinehaulReceiving.RoutedCommand(trip,version,scan,null,null,ref(initial));scanned=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedCommand(c,receiver,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,input)).workspace();}
        var scans=scanned.scans().stream().filter(s->s.classification()==LinehaulReceiving.Classification.MATCHED).map(LinehaulReceiving.ObservedScan::id).toList();assertEquals(3,scans.size());
        var reconcile=new LinehaulReceiving.RoutedCommand(trip,version,null,scans,List.of(),ref(initial));
        var reconciled=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedCommand(c,receiver,UUID.randomUUID(),LinehaulReceiving.Operation.RECONCILE,reconcile));
        assertTrue(reconciled.workspace().canConfirm());assertEquals(2,reconciled.workspace().reconciliation().validScannedParcelIds().size());assertTrue(reconciled.workspace().reconciliation().missingParcelIds().isEmpty());
        UUID key=UUID.randomUUID();var confirm=new LinehaulReceiving.RoutedCommand(trip,version,null,scans,null,ref(initial));
        var committed=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedCommand(c,receiver,key,LinehaulReceiving.Operation.CONFIRM,confirm));var current=committed.workspace();
        assertFalse(committed.receipt().replayed());assertEquals("RECEIVED",current.trip().state());assertEquals(version+1,current.trip().version());assertFalse(current.canConfirm());
        assertEquals(new HashSet<>(initial.trip().items().stream().map(item->item.parcelId()).toList()),new HashSet<>(current.destinationHeldParcelIds()));
        assertTrue(current.reconciliation().remainingParcelIds().isEmpty());assertTrue(current.reconciliation().discrepancies().isEmpty());assertEquals(1,current.receivingReceipts().size());assertEquals(2,current.receivingReceipts().getFirst().items().size());
        assertEquals(initial.trip().route(),current.trip().route());assertEquals(initial.trip().seal(),current.trip().seal());assertEquals(initial.trip().assignment(),current.trip().assignment());assertEquals(initial.trip().items(),current.trip().items());assertEquals(initial.arrival(),current.arrival());assertEquals(initial.arrivalRoute(),current.arrivalRoute());
        assertEquals("2",owner(f,"SELECT count(*)FROM dispatch.pilot_custody c JOIN dispatch.carrier_site site ON site.code=c.current_site_code WHERE c.current_holder_kind='SITE'AND site.id='"+receiver+"'::uuid AND c.custody_version=3 AND c.current_courier_id IS NULL"));
        assertEquals("0",owner(f,"SELECT count(*)FROM dispatch.pilot_custody WHERE current_holder_kind='COURIER'AND current_courier_id='"+driver+"'::uuid"));
        assertEquals("5",owner(f,"SELECT count(*)FROM dispatch.station_command_receipt r JOIN dispatch.station_command_audit a ON a.id=r.audit_id WHERE r.target_id='"+trip+"'::uuid AND r.operation LIKE'RECEIVING_%'AND a.operation_key=r.operation_key"));
        var replay=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedCommand(c,receiver,key,LinehaulReceiving.Operation.CONFIRM,confirm));assertTrue(replay.receipt().replayed());assertEquals(committed.workspace(),replay.workspace());
        var recovery=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->flow.receivingRoutedRecover(c,receiver,key));assertTrue(recovery.receipt().replayed());assertEquals(committed.workspace(),recovery.workspace());
        LinehaulUnfinishedFinalSchemaPostgresCases.upgrade(db,f.realm());
        System.out.println("GENUINE_REROUTED_COMPLETE_RECEIVING_PG_PASS_FINAL_STILL_PENDING");
    }
    private LinehaulRoutedReceivingPostgresCases(){}
}
