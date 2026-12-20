package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.orders.api.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Issued callback/lock-order fixtures. Owning JDBC and real inspection have separate tests. */
class CourierDeliveryCompletionCommandsTests {
    private final UUID assignment=UUID.randomUUID(),parcel=UUID.randomUUID(),shipment=UUID.randomUUID(),courier=UUID.randomUUID(),site=UUID.randomUUID(),movement=UUID.randomUUID(),pod=UUID.randomUUID(),object=UUID.randomUUID(),key=UUID.randomUUID(),operation=UUID.randomUUID();
    private final Object resource=new Object();private final Thread originalThread=Thread.currentThread();
    private final CourierDeliveryCompletions.Reference reference=new CourierDeliveryCompletions.Reference(assignment,3);
    private final StationParcelReads.Binding binding=new StationParcelReads.Binding(parcel,shipment);
    private final CourierDeliveryCompletions completions=mock(CourierDeliveryCompletions.class);
    private final ReleasedDeliveryAssignments released=mock(ReleasedDeliveryAssignments.class);
    private final CourierDeliveryCompletions.Pending pending=mock(CourierDeliveryCompletions.Pending.class);
    private final List<String> order=new ArrayList<>();private boolean ordersLive,releaseLive;private Object releaseResource=resource;
    private ReleasedDeliveryAssignments.Snapshot snapshot;
    private final AtomicReference<CourierDeliveryCompletions.ReleasedProof> escaped=new AtomicReference<>();
    private final CourierDeliveryCompletionCommands.Access access=new CourierDeliveryCompletionCommands.Access(){
        public UUID accountId(){return courier;}public UUID sessionId(){return new UUID(1,2);}public long securityVersion(){return 5;}public UUID requestId(){return new UUID(3,4);}public String environment(){return "TEST";}
        public void requireCurrent(Object actual){assertSame(resource,actual);assertSame(originalThread,Thread.currentThread());}
    };
    private CourierDeliveryCompletionCommands commands(){return new CourierDeliveryCompletionCommands(completions,released);}
    private CourierDeliveryCompletions.Receipt receipt(UUID target,long version){return new CourierDeliveryCompletions.Receipt(operation,target,version,false,Instant.parse("2026-12-06T12:00:00Z"));}
    private CourierDeliveryCompletions.Content content(){return new CourierDeliveryCompletions.Content("image/png",8,"a".repeat(64));}
    private CourierDeliveryCompletions.Detail detail(UUID accepted,boolean delivered){return new CourierDeliveryCompletions.Detail(reference,binding,delivered?2:1,delivered?TerminalDeliveryFacts.State.DELIVERED:TerminalDeliveryFacts.State.NONE,accepted,delivered?Instant.parse("2026-12-06T12:01:00Z"):null);}

    private void issue(CourierDeliveryCompletions.Reference reference){
        snapshot=new ReleasedDeliveryAssignments.Snapshot(new StationDeliveryRelease.Reference(assignment,reference.assignmentVersion()),site,courier,movement,Instant.parse("2026-12-06T11:00:00Z"),List.of(new DeliveryAssignments.Item(binding,6)));
        when(completions.withPending(any(),eq(reference),eq(binding),anyLong(),any())).thenAnswer(c->{
            order.add("ORDERS");c.<CourierDeliveryCompletionCommands.Access>getArgument(0).requireCurrent(resource);ordersLive=true;
            try{return c.<Function<CourierDeliveryCompletions.Pending,Object>>getArgument(4).apply(pending);}finally{ordersLive=false;}
        });
    }

    @BeforeEach void issuedCallbacks(){
        issue(reference);
        doAnswer(c->{if(!ordersLive||c.getArgument(0)!=resource)throw new CourierDeliveryCompletions.Failure(CourierDeliveryCompletions.Code.AUTHORITY_REQUIRED);return null;}).when(pending).requireCurrent(any());
        when(pending.detail()).thenAnswer(c->{assertTrue(ordersLive);return detail(null,false);});
        when(released.withCurrent(any(),any(),eq(binding),any())).thenAnswer(c->{
            assertTrue(ordersLive);order.add("DISPATCH");assertEquals(snapshot.reference(),c.getArgument(1));c.<CourierDeliveryCompletionCommands.Access>getArgument(0).requireCurrent(releaseResource);releaseLive=true;
            var view=new ReleasedDeliveryAssignments.View(){
                public void requireCurrent(Object actual){if(!releaseLive||actual!=resource)throw new StationDeliveryRelease.Failure(StationDeliveryRelease.Code.AUTHORITY_REQUIRED);}
                public ReleasedDeliveryAssignments.Snapshot snapshot(){requireCurrent(resource);return snapshot;}
                public StationParcelReads.Binding binding(){requireCurrent(resource);return binding;}
                public void requireReleased(StationParcelReads.Binding selected){requireCurrent(resource);assertEquals(binding,selected);}
            };
            try{return c.<Function<ReleasedDeliveryAssignments.View,Object>>getArgument(3).apply(view);}finally{releaseLive=false;}
        });
    }
    private void proof(CourierDeliveryCompletions.ReleasedProof proof){
        assertTrue(ordersLive&&releaseLive);proof.requireCurrent(resource);proof.requireExact(reference,binding);assertEquals(courier,proof.courierId());assertEquals(site,proof.siteId());assertEquals(movement,proof.releaseMovementId());assertEquals(6,proof.currentCustodyVersion());escaped.set(proof);
    }
    @Test void destinationRequiresTheSameLiveReleaseAndUnchangedPendingParcel() {
        var address = new CourierDeliveryCompletions.DeliveryAddress("Test line", "Test locality", "Test area");
        when(pending.deliveryAddress(any())).thenAnswer(c -> {
            proof(c.getArgument(0));
            return Optional.of(address);
        });
        var result = commands().destination(access, reference, binding);
        assertEquals(address, result.deliveryAddress());
        assertEquals(CourierDeliveryCompletions.NativeDetail.from(detail(null, false)), result.detail());
        assertEquals(List.of("ORDERS", "DISPATCH"), order);
        assertFalse(result.toString().contains("Test line"));
        assertThrows(CourierDeliveryCompletions.Failure.class, () -> escaped.get().requireExact(reference, binding));
        doReturn(Optional.empty()).when(pending).deliveryAddress(any());
        assertEquals(CourierDeliveryCompletions.Code.SOURCE_UNAVAILABLE, assertThrows(CourierDeliveryCompletions.Failure.class,
            () -> commands().destination(access, reference, binding)).code());
        doReturn(detail(pod, true)).when(pending).detail();
        assertNull(commands().destination(access, reference, binding).deliveryAddress());
        doReturn(Optional.of(address)).when(pending).deliveryAddress(any());
        assertThrows(CourierDeliveryCompletions.Failure.class, () -> commands().destination(access, reference, binding));
    }
    @Test void destinationDeniesOutsideApprovedEnvironmentBeforeReadingOrders() {
        var other = mock(CourierDeliveryCompletionCommands.Access.class);
        when(other.environment()).thenReturn("PRODUCTION");
        assertEquals(CourierDeliveryCompletions.Code.AUTHORITY_REQUIRED, assertThrows(CourierDeliveryCompletions.Failure.class,
            () -> commands().destination(other, reference, binding)).code());
        verify(pending, never()).deliveryAddress(any());
    }
    @Test void ordersLocksPrecedeFullReleasedProofAndUseCurrentCustodyInsteadOfAssignmentObservation(){
        when(pending.reservePod(eq(key),eq(content()),any())).thenAnswer(c->{proof(c.getArgument(2));return new CourierDeliveryCompletions.Reservation(pod,object,content(),Instant.parse("2026-12-06T12:05:00Z"),receipt(pod,1));});
        var value=commands().reserve(access,reference,binding,1,key,content());assertEquals(List.of("ORDERS","DISPATCH"),order);assertEquals(pod,value.podId());assertNotEquals(object,value.podId());assertEquals(operation,value.receipt().operationId());
        assertThrows(CourierDeliveryCompletions.Failure.class,()->escaped.get().requireCurrent(resource));verify(pending,never()).complete(any(),any(),anyBoolean(),any());
    }
    @Test void retryRequiresLiveDispatchVerificationOnTheSameResourceAndOneItem(){
        var next=new CourierDeliveryCompletions.Reference(assignment,1);
        issue(next);
        var first=new FailedDeliveryReads.Release(binding,new FailedDeliveryReads.Revision(UUID.randomUUID(),3),courier,movement,6);
        var second=new FailedDeliveryReads.Release(binding,new FailedDeliveryReads.Revision(assignment,1),courier,movement,6);
        var history=new FailedDeliveryReads.Revision(UUID.randomUUID(),3);
        var decision=new FailedDeliveryReads.Revision(UUID.randomUUID(),3);
        var verifier=mock(CourierDeliveryCompletionCommands.RecordedSuccessor.class);
        var retry=new CourierDeliveryCompletionCommands(completions,released,verifier);
        when(pending.reservePod(eq(key),eq(content()),any())).thenAnswer(call->{
            CourierDeliveryCompletions.ReleasedProof issued=call.getArgument(2);
            escaped.set(issued);
            issued.requireRecordedSuccessor(resource,first,second,history,decision);
            return new CourierDeliveryCompletions.Reservation(pod,object,content(),Instant.parse("2026-12-06T12:05:00Z"),receipt(pod,1));
        });
        assertThrows(CourierDeliveryCompletions.Failure.class,()->commands().reserve(access,next,binding,1,key,content()));
        assertEquals(pod,retry.reserve(access,next,binding,1,key,content()).podId());
        verify(verifier).verify(any(),same(resource),eq(site),eq(first),eq(second),eq(history),eq(decision));
        assertThrows(CourierDeliveryCompletions.Failure.class,()->
                escaped.get().requireRecordedSuccessor(resource,first,second,history,decision));
        snapshot=new ReleasedDeliveryAssignments.Snapshot(snapshot.reference(),site,courier,movement,snapshot.releasedAt(),
                List.of(snapshot.items().getFirst(),new DeliveryAssignments.Item(new StationParcelReads.Binding(UUID.randomUUID(),shipment),6)));
        assertThrows(CourierDeliveryCompletions.Failure.class,()->retry.reserve(access,next,binding,1,key,content()));
        verifyNoMoreInteractions(verifier);
    }
    @Test void foreignCourierCannotReadCompletionEvenWithAConstructedReleasedSnapshot(){
        snapshot=new ReleasedDeliveryAssignments.Snapshot(snapshot.reference(),site,UUID.randomUUID(),movement,snapshot.releasedAt(),snapshot.items());
        var failure=assertThrows(CourierDeliveryCompletions.Failure.class,()->commands().detail(access,reference,binding));assertEquals(CourierDeliveryCompletions.Code.AUTHORITY_REQUIRED,failure.code());verify(pending,never()).detail();
    }
    @Test void releasedProofCannotSubstitutePhysicalResourceOrCrossThread(){
        releaseResource=new Object();assertThrows(CourierDeliveryCompletions.Failure.class,()->commands().detail(access,reference,binding));releaseResource=resource;
        when(pending.reservePod(any(),any(),any())).thenAnswer(c->{var proof=c.<CourierDeliveryCompletions.ReleasedProof>getArgument(2);var failure=new AtomicReference<Throwable>();var other=new Thread(()->{try{proof.requireCurrent(resource);}catch(Throwable e){failure.set(e);}});other.start();other.join();assertInstanceOf(CourierDeliveryCompletions.Failure.class,failure.get());proof(proof);return new CourierDeliveryCompletions.Reservation(pod,object,content(),Instant.parse("2026-12-06T12:05:00Z"),receipt(pod,1));});
        commands().reserve(access,reference,binding,1,key,content());
    }
    @Test void discoveryIsOnlyOriginalMetadataAndPermitReturnsAfterBothPublicViewsClose(){
        var original=new CourierDeliveryCompletions.ReservationBinding(reference,binding,pod,1);when(completions.reservationBinding(same(access),eq(assignment),eq(parcel),eq(pod))).thenReturn(original);
        assertSame(original,commands().reservationBinding(access,assignment,parcel,pod));verifyNoInteractions(released);
        var permit=mock(CourierDeliveryCompletions.UploadPermit.class);when(pending.uploadPermit(eq(pod),any())).thenAnswer(c->{proof(c.getArgument(1));return permit;});
        assertSame(permit,commands().uploadPermit(access,original,1));assertFalse(ordersLive||releaseLive);assertThrows(CourierDeliveryCompletions.Failure.class,()->escaped.get().requireExact(reference,binding));
        int calls=order.size();assertThrows(CourierDeliveryCompletions.Failure.class,()->commands().uploadPermit(access,original,2));assertEquals(calls,order.size());
    }
    @Test void acceptingOpaqueOriginalPhotoStaysNonterminalAndExposesNoObjectAuthority(){
        var original=new CourierDeliveryCompletions.ReservationBinding(reference,binding,pod,1);var permit=mock(CourierDeliveryCompletions.UploadPermit.class);var inspected=mock(CourierDeliveryCompletions.InspectedPod.class);when(permit.reservationId()).thenReturn(pod);
        when(pending.acceptCleanPod(eq(key),same(permit),same(inspected),any())).thenAnswer(c->{proof(c.getArgument(3));return receipt(pod,1);});doReturn(detail(pod,false)).when(pending).detail();
        var result=commands().accept(access,original,1,key,permit,inspected);assertEquals(pod,result.podId());assertEquals(1,result.completionVersion());assertEquals(receipt(pod,1).recordedAt(),result.acceptedAt());verify(pending,never()).complete(any(),any(),anyBoolean(),any());
    }
    @Test void substitutedPermitAndMissingAcceptedPodCannotBecomeAcceptedNativeSuccess(){
        var original=new CourierDeliveryCompletions.ReservationBinding(reference,binding,pod,1);var permit=mock(CourierDeliveryCompletions.UploadPermit.class);var inspected=mock(CourierDeliveryCompletions.InspectedPod.class);when(permit.reservationId()).thenReturn(object);
        assertThrows(CourierDeliveryCompletions.Failure.class,()->commands().accept(access,original,1,key,permit,inspected));verify(pending,never()).acceptCleanPod(any(),any(),any(),any());
        when(permit.reservationId()).thenReturn(pod);when(pending.acceptCleanPod(any(),any(),any(),any())).thenReturn(receipt(pod,1));assertThrows(CourierDeliveryCompletions.Failure.class,()->commands().accept(access,original,1,key,permit,inspected));
    }
    @Test void explicitCompletionProjectsOnlyCommittedTerminalFactAndRetainsServerReplayReceipt(){
        var replay=new CourierDeliveryCompletions.Receipt(operation,parcel,2,true,receipt(parcel,2).recordedAt());
        when(pending.complete(eq(key),eq(pod),eq(true),any())).thenAnswer(c->{proof(c.getArgument(3));doReturn(detail(pod,true)).when(pending).detail();return replay;});
        var result=commands().complete(access,reference,binding,1,key,pod,true);assertEquals(TerminalDeliveryFacts.State.DELIVERED,result.detail().state());assertEquals(2,result.detail().completionVersion());assertEquals(pod,result.detail().acceptedPodId());assertSame(replay,result.receipt());assertNotEquals(key,result.receipt().operationId());
    }
    @Test void falseAttestationAndUnavailableOwningSourceNeverInventNoneOrTerminalFacts(){
        assertThrows(CourierDeliveryCompletions.Failure.class,()->commands().complete(access,reference,binding,1,key,pod,false));verifyNoInteractions(completions,released);
        doThrow(new CourierDeliveryCompletions.Failure(CourierDeliveryCompletions.Code.SOURCE_UNAVAILABLE)).when(completions).withPending(any(),any(),any(),anyLong(),any());var failure=assertThrows(CourierDeliveryCompletions.Failure.class,()->commands().detail(access,reference,binding));assertEquals(CourierDeliveryCompletions.Code.SOURCE_UNAVAILABLE,failure.code());verifyNoInteractions(released);
    }
}
