package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.orders.api.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Issued-port fixtures only, not SQL/current-grant/camera/custody acceptance. */
class StationDeliveryReleaseCommandsTests {
    private final Object resource=new Object();
    private final UUID assignment=UUID.randomUUID(),site=UUID.randomUUID(),courier=UUID.randomUUID(),key=UUID.randomUUID();
    private final Instant time=Instant.parse("2026-12-06T00:00:00Z");
    private final Thread owner=Thread.currentThread();
    private List<DeliveryAssignments.Item> items=items(2);
    private StationDeliveryRelease.Load load=load();
    private DeliveryAssignments.Assignment full=full();
    private boolean current=true,mutated,blocked,terminalUnavailable,delivered,wrongDestination,badLabels,foreignResource,stalePhysical,foreignPhysicalSite;
    private int openSourceCallbacks,commits,routingReads;
    private StationDeliveryRelease.Result replay;
    private Runnable beforeWrite=()->{};
    private StationDeliveryRelease.Side side=StationDeliveryRelease.Side.OPS;
    private StationDeliveryRelease.Command command=confirm();
    private StationDeliveryRelease.Validation escapedValidation;
    private StationParcelReads.Access escapedSource;
    private final List<Integer> labelBatches=new ArrayList<>(),terminalBatches=new ArrayList<>();
    private final StationDeliveryRelease release=mock(StationDeliveryRelease.class);
    private final DeliveryAssignments assignments=mock(DeliveryAssignments.class);
    private final StationParcelReads parcels=mock(StationParcelReads.class);
    private final StationDeliveryRelease.OpsAccess ops=mock(StationDeliveryRelease.OpsAccess.class);
    private final StationDeliveryRelease.CourierAccess nativeCourier=mock(StationDeliveryRelease.CourierAccess.class);
    private final DeliveryRestrictionReads.Policy policy=new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1");
    private final StationDeliveryRelease.Pending pending=new StationDeliveryRelease.Pending() {
        public Optional<StationDeliveryRelease.Result> replay(){return Optional.ofNullable(replay);}
        public StationDeliveryRelease.Load load(){return load;}
        public void stabilize(){check(resource);}
        public void requireCurrent(Object actual){check(actual);}
        public void requireHeld(StationParcelReads.Binding b){check(resource);if(mutated||!load.bindings().contains(b))throw failure(StationDeliveryRelease.Code.AUTHORITY_REQUIRED);}
        public DestinationDeliveryFacts.Page physicalPage(StationParcelReads.Binding b){requireHeld(b);return physical(b);}
        public StationDeliveryRelease.Result commit(StationDeliveryRelease.Validation validation) {
            assertEquals(0,openSourceCallbacks,"PUBLIC_ORDERS_VIEWS_MUST_CLOSE_BEFORE_CUSTODY_CHANGE");
            beforeWrite.run();validation.requireCurrent(resource);items.forEach(validation::requireItem);escapedValidation=validation;
            commits++;mutated=true;return result(false);
        }
    };
    private static List<DeliveryAssignments.Item> items(int count){return IntStream.range(0,count).mapToObj(i->new DeliveryAssignments.Item(new StationParcelReads.Binding(new UUID(0,i+1),UUID.randomUUID()),5)).toList();}
    private StationDeliveryRelease.Load load(){return new StationDeliveryRelease.Load(new StationDeliveryRelease.Reference(assignment,3),site,courier,items);}
    private DeliveryAssignments.Assignment full(){return new DeliveryAssignments.Assignment(assignment,site,courier,3,DeliveryAssignments.State.ASSIGNED,items,time,time);}
    private StationDeliveryRelease.Command confirm(){return new StationDeliveryRelease.Command(new StationDeliveryRelease.Reference(assignment,3),StationDeliveryRelease.Operation.CONFIRM,null,true);}
    private static StationDeliveryRelease.Failure failure(StationDeliveryRelease.Code code){return new StationDeliveryRelease.Failure(code);}
    private void check(Object actual){if(actual!=resource||!current||Thread.currentThread()!=owner)throw failure(StationDeliveryRelease.Code.AUTHORITY_REQUIRED);}
    private StationDeliveryRelease.Result result(boolean replayed){
        var complete=side==StationDeliveryRelease.Side.OPS&&command.operation()==StationDeliveryRelease.Operation.CONFIRM;
        var workspace=new StationDeliveryRelease.Workspace(load,side,new StationDeliveryRelease.Progress(load.bindings().stream().map(StationParcelReads.Binding::parcelId).toList()),complete||side==StationDeliveryRelease.Side.COURIER,complete,complete?new StationDeliveryRelease.Completed(UUID.randomUUID(),time):null,false);
        return new StationDeliveryRelease.Result(workspace,new StationDeliveryRelease.Receipt(key,assignment,command.operation(),3,replayed));
    }
    private DestinationDeliveryFacts.Page physical(StationParcelReads.Binding b){
        var movement=UUID.randomUUID();
        var route=new StationNetworkRoutes.Route(UUID.randomUUID(),1,site,"FINAL-SITE",1,UUID.randomUUID(),1,"DATASET","ROAD","HUB","FINAL",time,null);
        var receiving=new DestinationDeliveryFacts.Receiving(UUID.randomUUID(),movement,UUID.randomUUID(),5,UUID.randomUUID(),time,route);
        var held=new DestinationDeliveryFacts.Held(b.parcelId(),b.shipmentId(),stalePhysical?7:5,movement,receiving,stalePhysical?3:2,"a".repeat(64),List.of());
        return new DestinationDeliveryFacts.Page(DestinationDeliveryFacts.SCHEMA,new DestinationDeliveryFacts.Site(foreignPhysicalSite?UUID.randomUUID():site,"FINAL-SITE","STATION","FINAL",1),List.of(held),1,null);
    }
    private StationParcelRoutingReads routing(){return (access,b)->{routingReads++;access.requireCurrent(resource);access.requireHeld(b);return new StationParcelRoutingReads.Routing(b.parcelId(),b.shipmentId(),"ROAD","DATASET","ORIGIN",wrongDestination?"WRONG":"FINAL","INTER","DROP",2);};}
    private DeliveryRestrictionReads restrictions(){return new DeliveryRestrictionReads(){
        public <T>T read(StationParcelReads.Access access,StationParcelReads.Binding b,Function<View,T> work){
            access.requireCurrent(resource);access.requireHeld(b);escapedSource=access;openSourceCallbacks++;
            var clear=new Check(Disposition.CLEAR,Reason.NONE);var check=blocked?new Check(Disposition.BLOCKING,Reason.ACTIVE_HOLD):clear;
            var source=new Available(new Snapshot(b,UUID.randomUUID(),1,policy,clear,check,clear,clear));boolean[] live={true};
            try{return work.apply(new View(){public Result result(){requireCurrent(resource);return source;}public void requireCurrent(Object actual){assertTrue(live[0]);access.requireCurrent(actual);access.requireHeld(b);}});}
            finally{live[0]=false;openSourceCallbacks--;}
        }
    };}
    private TerminalDeliveryFacts terminal(){return new TerminalDeliveryFacts(){
        public void initializeFresh(UUID s,UUID o,java.util.function.Consumer<BookingView> work){fail("READ_CANNOT_INITIALIZE");}
        public <T>T read(StationParcelReads.Access access,List<StationParcelReads.Binding> bindings,Function<View,T> work){
            access.requireCurrent(foreignResource?new Object():resource);bindings.forEach(access::requireHeld);terminalBatches.add(bindings.size());openSourceCallbacks++;
            Result source=terminalUnavailable?new Unavailable(UnavailableReason.SOURCE_INCOMPLETE):new Available(new Snapshot(new Source(UUID.randomUUID(),1),bindings.stream().map(b->new Fact(b,delivered?State.DELIVERED:State.NONE,delivered?UUID.randomUUID():null,delivered?UUID.randomUUID():null,delivered?time:null)).toList()));
            boolean[] live={true};try{return work.apply(new View(){public Result result(){requireCurrent(resource);return source;}public void requireCurrent(Object actual){assertTrue(live[0]);access.requireCurrent(actual);bindings.forEach(access::requireHeld);}});}
            finally{live[0]=false;openSourceCallbacks--;}
        }
    };}
    private StationCodFixture cod;
    private FailedDeliveryCommands failures;
    private void codLoad(boolean partial) {
        var shipment = UUID.randomUUID();
        var group = items.stream().map(i -> new StationParcelReads.Binding(i.binding().parcelId(), shipment)).toList();
        cod = new StationCodFixture(resource, group);
        items = group.stream().limit(partial ? 1 : 2).map(b -> new DeliveryAssignments.Item(b, 5)).toList();
        load = load();
        full = full();
    }

    @Test void releaseRequiresEveryParcelOfCodShipment() {
        codLoad(true);
        denied(StationDeliveryRelease.Code.STATE_CONFLICT);
        assertEquals(0, cod.financeReads);
        verifyNoInteractions(assignments, parcels);
    }

    @Test void fullCodReleaseRechecksObligationAndTerminalBeforeWrite() {
        codLoad(false);
        assertNotNull(run().workspace().completed());
        assertEquals(1, cod.financeReads);
        assertEquals(List.of(2), terminalBatches);
        assertEquals(1, commits);
        assertThrows(IllegalStateException.class, () -> cod.escaped.requireCurrent(resource));
    }

    @Test void codFinanceAndTerminalFailuresPreventCustodyChange() {
        codLoad(false);
        cod.unavailable = true;
        assertThrows(IllegalStateException.class, this::run);
        assertEquals(0, commits);
        cod.unavailable = false;
        delivered = true;
        denied(StationDeliveryRelease.Code.STATE_CONFLICT);
        verifyNoInteractions(assignments, parcels);
    }

    private StationDeliveryReleaseCommands service;
    private StationDeliveryReleaseCommands workflow(){
        if(service!=null)return service;
        when(nativeCourier.accountId()).thenReturn(courier);
        when(release.opsCommand(any(),any(),any(),any(),any())).thenAnswer(call->call.<Function<StationDeliveryRelease.Pending,StationDeliveryRelease.Result>>getArgument(4).apply(pending));
        when(release.courierCommand(any(),any(),any(),any())).thenAnswer(call->{side=StationDeliveryRelease.Side.COURIER;return call.<Function<StationDeliveryRelease.Pending,StationDeliveryRelease.Result>>getArgument(3).apply(pending);});
        when(assignments.detail(any(),any(),any(),any())).thenAnswer(call->assigned(call.getArgument(3)));
        when(assignments.courierDetail(any(),any(),any())).thenAnswer(call->assigned(call.getArgument(2)));
        when(parcels.deliveryAssignmentLabels(any(),anyList())).thenAnswer(call->{
            var access=call.<StationParcelReads.DeliveryAssignmentAccess>getArgument(0);var batch=call.<List<StationParcelReads.Binding>>getArgument(1);
            access.requireCurrent(resource);batch.forEach(access::requireAssigned);labelBatches.add(batch.size());
            var rows=batch.stream().map(b->new StationParcelReads.Label(b.parcelId(),b.shipmentId(),"AP-P-"+b.parcelId().toString().replace("-",""))).toList();
            return badLabels?rows.subList(0,rows.size()-1):rows;
        });
        service=new StationDeliveryReleaseCommands(release,assignments,parcels,routing(),restrictions(),policy,terminal(),cod == null ? null : cod.checks(),Optional.ofNullable(failures));
        return service;
    }
    private StationDeliveryRelease.Result assigned(Function<DeliveryAssignments.View,StationDeliveryRelease.Result> work){
        assertEquals(0,openSourceCallbacks);assertFalse(terminalBatches.isEmpty(),"TERMINAL_PREFIX_PRECEDES_ASSIGNMENT");boolean[] live={true};
        try{return work.apply(new DeliveryAssignments.View(){
            public DeliveryAssignments.Assignment assignment(){requireCurrent(resource);return full;}
            public void requireCurrent(Object actual){assertTrue(live[0]);check(actual);}
            public void requireAssigned(StationParcelReads.Binding b){requireCurrent(resource);assertTrue(full.items().stream().anyMatch(i->i.binding().equals(b)));}
        });}finally{live[0]=false;}
    }
    private StationDeliveryRelease.Result run(){return workflow().ops(ops,site,key,command);}

    @Test void completedReleaseInitializesExactFailureSourceAndExpiresItsPublicProof() {
        failures=mock(FailedDeliveryCommands.class);
        doAnswer(call->{assertTrue(mutated);call.<FailedDeliveryCommands.NewRelease>getArgument(0).requireCurrent(resource);return null;})
            .when(failures).initialize(any());
        var result=run();
        var proof=org.mockito.ArgumentCaptor.forClass(FailedDeliveryCommands.NewRelease.class);
        verify(failures).initialize(proof.capture());
        var issued=proof.getValue();
        assertEquals(result.receipt().operationId(),issued.operationId());
        assertEquals(items.stream().map(DeliveryAssignments.Item::binding).toList(),issued.items().stream().map(FailedDeliveryReads.Release::binding).toList());
        assertTrue(issued.items().stream().allMatch(item->item.courierId().equals(courier)
            &&item.movementId().equals(result.workspace().completed().movementId())&&item.custodyVersion()==6));
        assertThrows(StationDeliveryRelease.Failure.class,()->issued.requireCurrent(resource));
    }

    @Test void codReleaseNeverInitializesANonCodFailureSource() {
        codLoad(false);failures=mock(FailedDeliveryCommands.class);
        assertNotNull(run().workspace().completed());
        verify(failures).supportsCodFailures();
        verify(failures,never()).initialize(any());
        verifyNoMoreInteractions(failures);
    }
    private void denied(StationDeliveryRelease.Code code){assertEquals(code,assertThrows(StationDeliveryRelease.Failure.class,this::run).code());assertEquals(0,commits);}
    @Test void fullTwoHundredAndOneLoadUsesOriginalPortsAndClosesHeldViewsBeforeMutation(){
        items=items(201);load=load();full=full();assertNotNull(run().workspace().completed());
        assertEquals(List.of(50,50,50,50,1),terminalBatches);assertEquals(List.of(100,100,1),labelBatches);assertEquals(1,commits);
        assertThrows(StationDeliveryRelease.Failure.class,()->escapedValidation.requireCurrent(resource));
        assertThrows(IllegalStateException.class,()->escapedSource.requireHeld(items.getFirst().binding()));
    }
    @Test void nativeCourierUsesOwnAssignmentReaderWithoutImpersonatingOps(){
        failures=mock(FailedDeliveryCommands.class);
        var service=workflow();assertNull(service.courier(nativeCourier,key,command).workspace().completed());
        verify(assignments).courierDetail(eq(nativeCourier),eq(assignment),any());verify(assignments,never()).detail(any(),any(),any(),any());
        verifyNoInteractions(failures);
    }
    @Test void originalInputRecoveryReturnsReceiptWithoutRepeatingSourceWork(){
        failures=mock(FailedDeliveryCommands.class);replay=result(true);assertSame(replay,run());assertEquals(0,routingReads);assertEquals(0,commits);verifyNoInteractions(assignments,parcels,failures);
    }
    @Test void unavailableTerminalCannotBecomeNoneOrEligible(){terminalUnavailable=true;denied(StationDeliveryRelease.Code.RELEASE_UNAVAILABLE);verifyNoInteractions(assignments,parcels);}
    @Test void deliveredTerminalAndBlockingRestrictionPreventAnyWrite(){
        delivered=true;denied(StationDeliveryRelease.Code.STATE_CONFLICT);delivered=false;blocked=true;denied(StationDeliveryRelease.Code.STATE_CONFLICT);
    }
    @Test void wrongDestinationCannotReachAssignmentOrCustody(){wrongDestination=true;denied(StationDeliveryRelease.Code.STATE_CONFLICT);verifyNoInteractions(assignments,parcels);}
    @Test void staleVersionOrWrongSiteAreRejectedBeforePhysicalLookup(){
        load=new StationDeliveryRelease.Load(new StationDeliveryRelease.Reference(assignment,2),site,courier,items);denied(StationDeliveryRelease.Code.PRECONDITION_STALE);
        load=new StationDeliveryRelease.Load(command.reference(),UUID.randomUUID(),courier,items);denied(StationDeliveryRelease.Code.RESOURCE_NOT_FOUND);assertEquals(0,routingReads);
    }
    @Test void incompleteOrChangedAssignmentAndLabelsCannotAuthorizeRelease(){
        full=new DeliveryAssignments.Assignment(assignment,site,courier,4,DeliveryAssignments.State.ASSIGNED,items,time,time);denied(StationDeliveryRelease.Code.PRECONDITION_STALE);
        full=full();badLabels=true;assertThrows(IllegalStateException.class,this::run);assertEquals(0,commits);
    }
    @Test void canonicalLabelMustMatchTheActualScanBeforeWrite(){
        command=new StationDeliveryRelease.Command(command.reference(),StationDeliveryRelease.Operation.SCAN,new StationDeliveryRelease.Scan(items.getFirst().binding(),"AP-P-"+"f".repeat(32)),null);
        denied(StationDeliveryRelease.Code.STATE_CONFLICT);
    }
    @Test void changedPhysicalCustodyVersionCannotReuseAssignmentTimeObservation(){
        stalePhysical=true;denied(StationDeliveryRelease.Code.PRECONDITION_STALE);verifyNoInteractions(assignments,parcels);
    }
    @Test void physicalPageFromAnotherSiteCannotAuthorizeTheRelease(){
        foreignPhysicalSite=true;denied(StationDeliveryRelease.Code.AUTHORITY_REQUIRED);verifyNoInteractions(assignments,parcels);
    }
    @Test void authorityLossAndResourceSubstitutionDenyTheWholeCommand(){
        beforeWrite=()->current=false;denied(StationDeliveryRelease.Code.AUTHORITY_REQUIRED);current=true;beforeWrite=()->{};foreignResource=true;denied(StationDeliveryRelease.Code.AUTHORITY_REQUIRED);
    }
}
