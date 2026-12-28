package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts.*;
import com.elogistic.backend.dispatch.api.LinehaulReceiving.AcceptedItem;
import com.elogistic.backend.dispatch.api.LinehaulReceiving.DiscrepancyKind;
import com.elogistic.backend.dispatch.api.LinehaulReceiving.ReceivingReceipt;
import com.elogistic.backend.dispatch.api.StationNetworkRoutes.Route;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease.*;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Item;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.StationParcelReads.Label;
import com.elogistic.backend.orders.internal.infrastructure.PilotLabelRenderer;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class NativeCodStationTests {
    private final UUID site=id(), trip=id(), shipment=id(), movement=id();
    private final UUID first=UUID.fromString("20000000-0000-4000-8000-000000000001");
    private final UUID second=UUID.fromString("20000000-0000-4000-8000-000000000002");
    private final String code="TEST-E";
    private final Instant at=Instant.parse("2026-12-19T11:10:01Z");
    private final Route route=new Route(id(),3,site,code,7,id(),1,"TEST","STD","A","B",at.minusSeconds(600),at.plusSeconds(600));
    private final Receiving receiving=new Receiving(id(),movement,trip,8,id(),at,route);
    private final AcceptedItem a=new AcceptedItem(first,shipment,id(),6,7), b=new AcceptedItem(second,shipment,id(),8,9);
    private final List<Label> labels=List.of(label(second),label(first));
    private final Held left=held(first,7,movement,receiving,List.of()), right=held(second,9,movement,receiving,List.of());
    private final ReceivingReceipt receipt=received(a,b);

    @Test void readOnlyRecoveryNeverCommitsEvenWhenTheReceiptIsMissing() {
        var key=id();
        var assignment=id();
        var web=new LinehaulOnwardFinalPostgresCases.BrowserReceipt(assignment,key,null);
        var command=NativeCodStation.originalCreate(receipt,labels,id());
        var pending=org.mockito.Mockito.mock(com.elogistic.backend.dispatch.api.DeliveryAssignments.Pending.class);
        assertThrows(IllegalStateException.class,()->NativeCodStation.recoverAssignment(pending,web,site,command));
        org.mockito.Mockito.verify(pending).replay();
        org.mockito.Mockito.verifyNoMoreInteractions(pending);
    }

    @Test void recoveryRequiresOriginalCreateAndBothReceivedVersionsBeforeDeviceAccess() {
        var key=id();
        var assignment=id();
        var courier=id();
        var web=new LinehaulOnwardFinalPostgresCases.BrowserReceipt(assignment,key,null);
        var expected=NativeCodStation.originalCreate(receipt,labels,courier);
        assertThrows(IllegalStateException.class,()->NativeCodStation.originalCreate(received(a,a),labels,courier));
        assertThrows(IllegalStateException.class,()->NativeCodStation.originalCreate(
            received(a,new AcceptedItem(second,id(),id(),8,9)),labels,courier));
        assertThrows(IllegalStateException.class,()->NativeCodStation.originalCreate(
            received(a,new AcceptedItem(second,shipment,id(),8,10)),labels,courier));
        for(int variant=0;variant<=10;variant++) {
            var proof=new DeliveryAssignments.Receipt(id(),variant==1?id():assignment,variant==2?id():key,
                    variant==3?DeliveryAssignments.Operation.REASSIGN:DeliveryAssignments.Operation.CREATE,
                    variant==4?2:1,at,variant!=5);
            var active=new DeliveryAssignments.Assignment(assignment,variant==6?id():site,variant==7?id():courier,
                    variant==8?2:1,variant==9?DeliveryAssignments.State.REVOKED:DeliveryAssignments.State.ASSIGNED,
                    variant==10?List.of(expected.items().getFirst(),new Item(new Binding(second,shipment),11))
                            :expected.items().reversed(),at,at);
            var pending=org.mockito.Mockito.mock(DeliveryAssignments.Pending.class);
            org.mockito.Mockito.when(pending.replay()).thenReturn(Optional.of(new DeliveryAssignments.Result(active,proof)));
            if (variant==0) assertSame(active,NativeCodStation.recoverAssignment(pending,web,site,expected));
            else assertThrows(IllegalStateException.class,()->NativeCodStation.recoverAssignment(pending,web,site,expected));
            org.mockito.Mockito.verify(pending).replay();
            org.mockito.Mockito.verifyNoMoreInteractions(pending);
        }
    }

    @Test void releaseRequiresCurrentCourierAndOriginalReceivingVersions() {
        var ref=new Reference(id(),1);
        var courier=id();
        var load=new Load(ref,site,courier,List.of(new Item(new Binding(first,shipment),7),
                new Item(new Binding(second,shipment),9)));
        var empty=new Progress(List.of());
        var all=new Progress(List.of(first,second));
        var ops=new Workspace(load,Side.OPS,empty,true,false,null,false);
        var driver=new Workspace(load,Side.COURIER,all,true,false,null,false);
        NativeCodStation.checkLoad(ops,driver,ref,site,courier,receipt,labels);
        for(var invalid:List.of(ops,new Workspace(load,Side.COURIER,all,false,false,null,true),
                new Workspace(load,Side.COURIER,all,true,true,new Completed(id(),at),false)))
            assertThrows(IllegalStateException.class,()->NativeCodStation.checkLoad(ops,invalid,ref,site,courier,receipt,labels));
        assertThrows(IllegalStateException.class,()->NativeCodStation.checkLoad(ops,driver,new Reference(ref.assignmentId(),2),site,courier,receipt,labels));
        assertThrows(IllegalStateException.class,()->NativeCodStation.checkLoad(ops,driver,ref,id(),courier,receipt,labels));
        assertThrows(IllegalStateException.class,()->NativeCodStation.checkLoad(ops,driver,ref,site,id(),receipt,labels));
        assertThrows(IllegalStateException.class,()->NativeCodStation.checkLoad(ops,driver,ref,site,courier,
                received(a,new AcceptedItem(second,shipment,id(),4,5)),labels));
    }

    @Test void recoverBothScansAndConfirmationBeforeStationWrite() {
        var ref=new Reference(id(),1);
        var load=new Load(ref,site,id(),List.of(new Item(new Binding(first,shipment),7),
                new Item(new Binding(second,shipment),9)));
        var keys=new CourierNativeHttpsHost.LoadReceipts(List.of(id(),id()),id());
        var calls=new ArrayList<UUID>();
        var all=new Progress(List.of(first,second));
        var found=StationReleaseWorkflowPostgresCases.recoverDeviceLoad(labels,ref,keys,(key,command)->{
            calls.add(key);
            if(key.equals(keys.confirmation())) {
                assertEquals(new Command(ref,Operation.CONFIRM,null,true),command);
                return new Workspace(load,Side.COURIER,all,true,false,null,false);
            }
            var i=keys.scans().indexOf(key);
            var label=labels.get(i);
            assertEquals(new Command(ref,Operation.SCAN,
                    new Scan(new Binding(label.parcelId(),shipment),label.barcode()),null),command);
            return new Workspace(load,Side.COURIER,i==0?new Progress(List.of(second)):all,false,false,null,i==1);
        });
        assertEquals(List.of(keys.scans().getFirst(),keys.scans().getLast(),keys.confirmation()),calls);
        assertEquals(load,found);
    }

    @Test void rejectMixedOrUnconfirmedDeviceReceiptsAndStopOnFailedLookup() {
        var ref=new Reference(id(),1);
        var load=new Load(ref,site,id(),List.of(new Item(new Binding(first,shipment),7),
                new Item(new Binding(second,shipment),9)));
        var keys=new CourierNativeHttpsHost.LoadReceipts(List.of(id(),id()),id());
        var all=new Progress(List.of(first,second));
        var one=new Workspace(load,Side.COURIER,new Progress(List.of(second)),false,false,null,false);
        var two=new Workspace(load,Side.COURIER,all,false,false,null,true);
        var other=new Load(ref,site,id(),load.items());
        for(var invalid:List.of(one,two,new Workspace(other,Side.COURIER,all,true,false,null,false),
                new Workspace(load,Side.OPS,all,true,false,null,true),
                new Workspace(load,Side.COURIER,all,true,true,new Completed(id(),at),false))) {
            assertThrows(AssertionError.class,()->StationReleaseWorkflowPostgresCases.recoverDeviceLoad(
                    labels,ref,keys,(key,c)->key.equals(keys.confirmation())?invalid:
                            key.equals(keys.scans().getFirst())?one:two));
        }
        var calls=new ArrayList<UUID>();
        assertThrows(SecurityException.class,()->StationReleaseWorkflowPostgresCases.recoverDeviceLoad(
                labels,ref,keys,(key,c)->{calls.add(key);throw new SecurityException();}));
        assertEquals(List.of(keys.scans().getFirst()),calls);
    }

    @Test void beforeAndAfterReleaseMustBelongToSameExactLoad() {
        var ref=new Reference(id(),1);
        var courier=id();
        var load=new Load(ref,site,courier,List.of(new Item(new Binding(first,shipment),7),
                new Item(new Binding(second,shipment),9)));
        var empty=new Progress(List.of());
        var pending=new Workspace(load,Side.COURIER,empty,false,false,null,false);
        var confirmed=new Workspace(load,Side.COURIER,empty,true,false,null,false);
        var done=new Workspace(load,Side.COURIER,empty,true,true,new Completed(id(),at),false);
        var wrongShipment=new Load(ref,site,courier,List.of(new Item(new Binding(first,id()),7),
                new Item(new Binding(second,shipment),9)));
        NativeCodStation.LoadOnly.checkWorkspace(pending,ref,site,courier,labels,false);
        NativeCodStation.LoadOnly.checkWorkspace(done,ref,site,courier,labels,true);
        for(var invalid:List.of(confirmed,done,new Workspace(load,Side.OPS,empty,false,false,null,false),
                new Workspace(wrongShipment,Side.COURIER,empty,false,false,null,false)))
            assertThrows(IllegalStateException.class,()->NativeCodStation.LoadOnly.checkWorkspace(
                    invalid,ref,site,courier,labels,false));
        for(var invalid:List.of(confirmed,pending))
            assertThrows(IllegalStateException.class,()->NativeCodStation.LoadOnly.checkWorkspace(
                    invalid,ref,site,courier,labels,true));
        assertThrows(IllegalStateException.class,()->NativeCodStation.LoadOnly.checkWorkspace(done,ref,id(),courier,labels,true));
        assertThrows(IllegalStateException.class,()->NativeCodStation.LoadOnly.checkWorkspace(done,ref,site,id(),labels,true));
        assertThrows(IllegalStateException.class,()->NativeCodStation.LoadOnly.checkWorkspace(
                done,new Reference(ref.assignmentId(),2),site,courier,labels,true));
    }

    @Test void originalLoadKeysAreIndependentAndRedacted() {
        var nil=new UUID(0,0);
        var scan=id();
        var confirm=id();
        var keys=new CourierNativeHttpsHost.LoadReceipts(List.of(scan,id()),confirm);
        assertEquals("LoadReceipts[redacted]",keys.toString());
        for (var invalid : List.of(List.of(scan),List.of(scan,scan),List.of(scan,confirm),List.of(scan,nil)))
            assertThrows(IllegalArgumentException.class,()->new CourierNativeHttpsHost.LoadReceipts(invalid,confirm));
        assertThrows(IllegalArgumentException.class,()->new CourierNativeHttpsHost.LoadReceipts(keys.scans(),nil));
    }

    @Test void onwardLegRejectsSameSiteBeforeOpeningSessions() {
        var db=org.mockito.Mockito.mock(javax.sql.DataSource.class);
        var error=assertThrows(IllegalStateException.class,()->CurrentLegCommandPostgresCases.receiveCodLeg(
                null,db,site,site,id(),null,id(),null,labels,(trip,key,ops,grant)->fail()));
        assertEquals("E_ISOLATED_ONWARD_LEG_REQUIRED",error.getMessage());
        org.mockito.Mockito.verifyNoInteractions(db);
    }

    @Test void onwardRejectsExpiredWrongShipmentOrSwappedLabelsAndClosesBeforeLogin() throws Exception {
        var db=org.mockito.Mockito.mock(javax.sql.DataSource.class);
        var start=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        for(int i=0;i<3;i++) {
            var prepared=org.mockito.Mockito.mock(CourierNativeHttpsPreparation.class);
            var original=new NativeCodCohortProof.Original(i==1?id():shipment,id(),50000,start,start.plusSeconds(120));
            var until=i==0 ? Instant.EPOCH : original.until();
            var pair=i==2 ? List.of(new Label(second,shipment,labels.getLast().barcode()),
                    new Label(first,shipment,labels.getFirst().barcode())) : labels;
            assertThrows(AssertionError.class,()->DeliveryAssignmentNativePostgresCases.deliverCodFromHub(
                    null,db,id(),site,pair,original,id(),null,id(),null,until,prepared,null,null));
            org.mockito.Mockito.verify(prepared).close();
            org.mockito.Mockito.verifyNoMoreInteractions(prepared);
        }
        org.mockito.Mockito.verifyNoInteractions(db);
    }

    @Test void beforeDeviceRejectStaleCustodyAndPartialScansEvenWhenBothSidesAgree() {
        var db=org.mockito.Mockito.mock(javax.sql.DataSource.class);
        var station=new NativeCodStation(db,org.mockito.Mockito.mock(JdbcOperationalStaffAdmission.class),
                org.mockito.Mockito.mock(DestinationDeliveryFacts.class),id(),site,trip,receipt,labels,
                new NativeCodCohortProof.Original(shipment,id(),50000,at,at.plusSeconds(30)));
        var courier=id();
        var ref=new Reference(id(),1);
        var observer=org.mockito.Mockito.mock(NativeCodStation.FinalObserver.class);
        assertThrows(IllegalStateException.class,()->new NativeCodStation.LoadOnly(station,courier,ref,
                org.mockito.Mockito.mock(CourierNativeHttpsHost.LoadConsumer.class),(h,p,r)->fail()));
        var leg=new NativeCodStation.LoadOnly(station,courier,ref,observer,(h,p,r)->fail());
        var empty=new Progress(List.of());
        var load=new Load(ref,site,courier,List.of(new Item(new Binding(second,shipment),9),
                new Item(new Binding(first,shipment),7)));
        var fresh=new Workspace(load,Side.COURIER,empty,false,false,null,false);
        var validOps=new Workspace(load,Side.OPS,empty,false,false,null,false);
        assertThrows(IllegalStateException.class,()->leg.preflight(db,ref,labels,r->fail(),true,"3310"));
        for(var invalid:List.of(fresh,new Workspace(load,Side.OPS,new Progress(List.of(second)),false,false,null,false),
                new Workspace(load,Side.OPS,empty,true,false,null,false)))
            assertThrows(IllegalStateException.class,()->leg.checkBeforeDevice(fresh,invalid));
        var stale=new Load(ref,site,courier,List.of(new Item(new Binding(first,shipment),9),
                new Item(new Binding(second,shipment),7)));
        assertThrows(IllegalStateException.class,()->leg.checkWorkspace(
                new Workspace(stale,Side.COURIER,empty,false,false,null,false),false));
        assertThrows(IllegalStateException.class,()->leg.checkWorkspace(
                new Workspace(load,Side.COURIER,new Progress(List.of(first)),false,false,null,false),false));
        leg.checkBeforeDevice(fresh,validOps);
        assertThrows(IllegalStateException.class,()->leg.checkBeforeDevice(fresh,validOps));
        org.mockito.Mockito.verifyNoInteractions(observer,db);
    }

    @Test void observerFailureCannotAdvanceOrRetryAndAClosedLegCannotCollect() throws Exception {
        var db=org.mockito.Mockito.mock(javax.sql.DataSource.class);
        var admission=org.mockito.Mockito.mock(JdbcOperationalStaffAdmission.class);
        var physical=org.mockito.Mockito.mock(DestinationDeliveryFacts.class);
        var original=new NativeCodCohortProof.Original(shipment,id(),50000,at,at.plusSeconds(30));
        var staff=id();
        var station=new NativeCodStation(db,admission,physical,staff,site,trip,receipt,labels,original);
        var courier=id();
        var ref=new Reference(id(),1);
        var host=org.mockito.Mockito.mock(CourierNativeHttpsHost.class);
        org.mockito.Mockito.when(host.reference()).thenReturn(ref);
        org.mockito.Mockito.when(host.labels()).thenReturn(labels);
        var done=new Workspace(new Load(ref,site,courier,List.of(new Item(new Binding(first,shipment),7),
                new Item(new Binding(second,shipment),9))),Side.COURIER,new Progress(List.of()),true,true,
                new Completed(id(),at),false);
        for(int mode=0;mode<4;mode++) {
            int scenario=mode;
            var calls=new java.util.concurrent.atomic.AtomicInteger();
            NativeCodCohortProof.CollectionDevice collection=(h,p,r)->fail();
            var leg=new NativeCodStation.LoadOnly(station,courier,ref,new NativeCodStation.FinalObserver() {
                public void accept(CourierNativeHttpsHost ignored){ fail(); }
                public CourierNativeHttpsHost.LoadReceipts scanVerifiedLoad(CourierNativeHttpsHost input,
                        UUID actualTrip,Load actualLoad,List<Label> pair) {
                    assertSame(host,input);
                    assertEquals(trip,actualTrip);
                    assertEquals(done.load(),actualLoad);
                    assertEquals(labels,pair);
                    calls.incrementAndGet();
                    if(scenario==0)throw new SecurityException();
                    if(scenario==1)return null;
                    return new CourierNativeHttpsHost.LoadReceipts(List.of(id(),id()),id());
                }
            },collection);
            leg.checkBeforeDevice(new Workspace(done.load(),Side.COURIER,done.scans(),false,false,null,false),
                    new Workspace(done.load(),Side.OPS,done.scans(),false,false,null,false));
            var callbacks=new java.util.concurrent.atomic.AtomicInteger();
            ReleasedCompletionCohortConsumer.ReleaseStep step=r->{
                callbacks.incrementAndGet();
                var drifted=new LinehaulOnwardFinalPostgresCases.BrowserReceipt(ref.assignmentId(),id(),
                        done.completed().movementId(),at.plusNanos(1000));
                assertThrows(IllegalStateException.class,()->leg.released(done,drifted.codCompletion()));
                leg.released(done,done.completed());
                assertThrows(IllegalStateException.class,()->leg.transfer(done,true,"3310"));
                if(scenario==3)throw new SecurityException();
            };
            assertThrows(IllegalStateException.class,()->leg.transfer(done,true,"3310"));
            assertThrows(IllegalStateException.class,()->leg.preflight(db,ref,labels,null,true,"3310"));
            assertThrows(IllegalStateException.class,()->leg.preflight(db,ref,labels,step,false,"3310"));
            assertThrows(IllegalStateException.class,()->leg.preflight(db,ref,labels,step,true,""));
            assertThrows(IllegalStateException.class,()->leg.preflight(db,ref,labels.reversed(),step,true,"3310"));
            leg.preflight(db,ref,labels,step,true,"3310");
            assertThrows(IllegalStateException.class,leg::requireReleased);
            if(mode==0)assertThrows(SecurityException.class,()->leg.scanAndConfirmLoad(host));
            if(mode==1)assertThrows(NullPointerException.class,()->leg.scanAndConfirmLoad(host));
            if(mode>=2){
                var keys=leg.scanAndConfirmLoad(host);
                assertThrows(IllegalStateException.class,leg::requireReleased);
                var otherKeys=new CourierNativeHttpsHost.LoadReceipts(keys.scans().reversed(),keys.confirmation());
                assertThrows(IllegalStateException.class,()->leg.release(otherKeys));
                if(mode==3)assertThrows(SecurityException.class,()->leg.release(keys));
                else leg.release(keys);
                assertThrows(IllegalStateException.class,()->leg.release(keys));
                assertEquals(1,callbacks.get());
            }
            if(mode==2){
                leg.requireReleased();
                var wrong=new Workspace(done.load(),Side.COURIER,done.scans(),true,true,new Completed(id(),at),false);
                assertThrows(IllegalStateException.class,()->leg.transfer(wrong,true,"3310"));
                var shifted=new Workspace(done.load(),Side.COURIER,done.scans(),true,true,
                        new Completed(done.completed().movementId(),at.plusNanos(1000)),false);
                var changed=new Load(ref,site,courier,List.of(new Item(new Binding(first,shipment),8),
                        new Item(new Binding(second,shipment),9)));
                var stale=new Workspace(changed,Side.COURIER,done.scans(),true,true,done.completed(),false);
                assertThrows(IllegalStateException.class,()->leg.transfer(shifted,true,"3310"),"RELEASE_TIME_CHANGED");
                assertThrows(IllegalStateException.class,()->leg.transfer(stale,true,"3310"),"RELEASE_VERSION_CHANGED");
                assertSame(collection,leg.transfer(done,true,"3310"));
            }
            assertThrows(IllegalStateException.class,()->leg.transfer(done,true,"3310"));
            assertThrows(IllegalStateException.class,()->leg.released(done,done.completed()));
            assertThrows(IllegalStateException.class,()->leg.scanAndConfirmLoad(host));
            assertThrows(IllegalStateException.class,()->leg.accept(host));
            assertEquals(1,calls.get());
        }
    }

    private static UUID id(){return UUID.randomUUID();}
    private Label label(UUID key){return new Label(key,shipment,PilotLabelRenderer.barcode(key));}
    private ReceivingReceipt received(AcceptedItem... items) {
        return new ReceivingReceipt(receiving.receiptId(),movement,receiving.arrivalId(),8,List.of(items),at);
    }
    private Held held(UUID parcel,long version,UUID current,Receiving recv,List<Discrepancy> issues){
        return new Held(parcel,shipment,version,current,recv,(version-1)/2,"b".repeat(64),issues);
    }
    private Page page(long version,Held... items){
        return new Page(DestinationDeliveryFacts.SCHEMA,new Site(site,code,"STATION","B",version),List.of(items),items.length,null);
    }
    @Test void serializesOnlyWebBindingsInLabelOrderUsingActualVersions() throws Exception {
        var result=NativeCodStation.match(page(7,left,right),site,code,trip,receipt,labels);
        var coverage=org.mockito.Mockito.mock(com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.class);
        var courier=id();
        var obligation=id();
        var orders=new HashMap<UUID,UUID>();
        orders.put(shipment,obligation);
        var original=new NativeCodCohortProof.Original(shipment,obligation,1000,Instant.EPOCH,Instant.EPOCH.plusSeconds(60));
        var entries=new ArrayList<CurrentLegCommandPostgresCases.ReadyForAssignment>();
        var key=id();
        entries.add(new CurrentLegCommandPostgresCases.ReadyForAssignment(trip,key,
                NativeCodStation.originalCreate(receipt,labels,courier)));
        var inventory=new ArrayList<>(List.of(left,right));
        for(int n=0;n<2;n++) {
            UUID other=id();
            orders.put(other,id());
            var pair=new ArrayList<Item>();
            for(int k=0;k<2;k++) {
                UUID parcel=id();
                pair.add(new Item(new Binding(parcel,other),7));
                inventory.add(new Held(parcel,other,7,movement,receiving,3,"b".repeat(64),List.of()));
            }
            entries.add(new CurrentLegCommandPostgresCases.ReadyForAssignment(id(),id(),
                    new DeliveryAssignments.Create(courier,pair)));
        }
        var batch=new NativeCodStation.Batch(coverage,entries);
        org.mockito.Mockito.when(coverage.originalBatch()).thenReturn(orders);
        var expected=batch.held(original,trip,courier,false);
        var full=page(7,inventory.toArray(Held[]::new));
        batch.requireReceipt(trip,key);
        assertEquals(result,NativeCodStation.match(full,site,code,trip,receipt,labels,expected));
        assertThrows(IllegalStateException.class,()->NativeCodStation.match(full,site,code,trip,receipt,labels));
        assertThrows(IllegalStateException.class,()->NativeCodStation.match(page(7,left,right),site,code,trip,receipt,labels,expected));
        assertThrows(IllegalStateException.class,()->batch.requireReceipt(trip,id()));
        assertThrows(IllegalStateException.class,()->batch.held(original,trip,id(),false));
        assertThrows(IllegalStateException.class,()->batch.held(original,id(),courier,false));
        inventory.set(5,new Held(id(),inventory.getLast().shipmentId(),7,movement,receiving,3,"b".repeat(64),List.of()));
        assertThrows(IllegalStateException.class,()->NativeCodStation.match(page(7,inventory.toArray(Held[]::new)),
                site,code,trip,receipt,labels,expected));
        orders.remove(shipment);
        assertThrows(IllegalStateException.class,()->batch.held(original,trip,courier,false));
        var mapper=JsonMapper.builder().build();
        var json=mapper.readTree(mapper.writeValueAsBytes(result));
        assertEquals(Set.of("siteId","siteCode","stationVersion","shipmentId","labels"),json.propertyNames());
        assertEquals(7,json.get("stationVersion").asLong());
        var rows=json.get("labels");
        assertEquals(2,rows.size());
        for(var row:rows) assertEquals(Set.of("parcelId","shipmentId","barcode","custodyVersion"),row.propertyNames());
        assertEquals(second.toString(),rows.get(0).get("parcelId").asString());
        assertEquals(9,rows.get(0).get("custodyVersion").asLong());
        assertEquals(7,rows.get(1).get("custodyVersion").asLong());
        assertFalse(result.toString().contains(shipment.toString()));
        if (Boolean.getBoolean("test.e.export-station-example")) {
            java.nio.file.Files.write(java.nio.file.Path.of("target","synthetic-station-example.json"),
                mapper.writeValueAsBytes(result), java.nio.file.StandardOpenOption.CREATE_NEW);
        }
    }
    @Test void wrongSiteVersionTripOrCode() {
        var page=page(7,left,right);
        assertThrows(IllegalStateException.class,()->NativeCodStation.match(page,id(),code,trip,receipt,labels));
        assertThrows(IllegalStateException.class,()->NativeCodStation.match(page,site,"WRONG",trip,receipt,labels));
        assertThrows(IllegalStateException.class,()->NativeCodStation.match(page,site,code,id(),receipt,labels));
        assertThrows(IllegalStateException.class,()->NativeCodStation.match(page(8,left,right),site,code,trip,receipt,labels));
    }
    @Test void staleOrConflictingPhysicalProof() {
        for(var invalid:List.of(held(first,7,id(),receiving,List.of()),held(first,8,movement,receiving,List.of()),
                held(first,7,movement,null,List.of()),held(first,7,movement,receiving,List.of(new Discrepancy(id(),DiscrepancyKind.DAMAGED,at))),
                held(first,7,movement,new Receiving(id(),movement,trip,8,receiving.arrivalId(),at,route),List.of()),
                new Held(first,id(),7,movement,receiving,3,"b".repeat(64),List.of()),
                new Held(first,shipment,7,movement,receiving,2,"b".repeat(64),List.of())))
            assertThrows(IllegalStateException.class,()->NativeCodStation.match(page(7,invalid,right),site,code,trip,receipt,labels));
    }
    @Test void incompleteOrDuplicateParcelAndWrongScan() {
        for(var invalid:List.of(page(7,left),page(7,left,left),page(7,left,right,right)))
            assertThrows(IllegalStateException.class,()->NativeCodStation.match(invalid,site,code,trip,receipt,labels));
        for(var invalid:List.of(received(a),received(a,a),received(a,new AcceptedItem(second,id(),id(),8,9)),
                received(a,new AcceptedItem(second,shipment,id(),6,9))))
            assertThrows(IllegalStateException.class,()->NativeCodStation.match(page(7,left,right),site,code,trip,invalid,labels));
        assertThrows(IllegalStateException.class,()->NativeCodStation.match(page(7,left,right),site,code,trip,receipt,
            List.of(new Label(first,shipment,label(second).barcode()),label(second))));
    }
}
