package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.identity.api.customer.CustomerRecipientEligibility;
import com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients;
import com.elogistic.backend.notifications.api.ShipmentNotices;
import com.elogistic.backend.orders.api.ShipmentNoticeBindings;
import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Port/proof fixtures only; not real Identity, custody, inbox or runtime acceptance. */
class RetainedShipmentNoticesTests {
    final UUID shipment=UUID.randomUUID(),parcel=UUID.randomUUID(),owner=UUID.randomUUID(),org=UUID.randomUUID(),facility=UUID.randomUUID(),eventId=UUID.randomUUID();
    JdbcDataSource source;TransactionTemplate tx;LinehaulOccurrences occurrences;ShipmentNoticeBindings shipments;
    ShipmentNoticeRecipients recipients;ShipmentNotices notices;RetainedShipmentNotices composition;
    LinehaulOccurrences.Occurrence event;ShipmentNoticeBindings.Scope scope;boolean eligible=true,member=true,live,identityUnavailable;
    final List<String> order=new ArrayList<>();final AtomicReference<ShipmentNotices.Source> last=new AtomicReference<>();
    final AtomicReference<ShipmentNotices.SourceAdmission> escaped=new AtomicReference<>();
    CustomerRecipientEligibility identity;LinehaulOccurrences.LifecycleOccurrence lifecycleEvent;
    Object resource(){return TransactionSynchronizationManager.getResource(source);}
    @BeforeEach void setup(){
        source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID());
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        occurrences=mock(LinehaulOccurrences.class);shipments=mock(ShipmentNoticeBindings.class);recipients=mock(ShipmentNoticeRecipients.class);notices=mock(ShipmentNotices.class);
        event=new LinehaulOccurrences.Occurrence(eventId,7,shipment,List.of(parcel),LinehaulOccurrences.Type.HANDOVER_CONFIRMED,Instant.parse("2026-12-04T01:00:00Z"),"ORIGIN",UUID.randomUUID(),UUID.randomUUID());
        scope=new ShipmentNoticeBindings.Scope(shipment,ShipmentNoticeBindings.OwnerKind.PERSONAL,owner,null,null);
        when(occurrences.find(eventId)).thenAnswer(i->Optional.of(event));
        when(shipments.read(any(),eq(shipment),eq(Set.of(parcel)))).thenAnswer(i->{
            ((ShipmentNoticeBindings.Access)i.getArgument(0)).requireCurrent(resource(),shipment,Set.of(parcel));return scope;
        });
        when(recipients.initialOwnerReference(any(),eq(org))).thenAnswer(i->{
            ((ShipmentNoticeRecipients.Access)i.getArgument(0)).requireCurrent(resource(),org);return Optional.of(owner);
        });
        when(recipients.current(any(),eq(org),eq(owner),eq(facility))).thenAnswer(i->{
            var access=(ShipmentNoticeRecipients.Access)i.getArgument(0);assertTrue(live);order.add("MERCHANT_CURRENT");access.requireCurrent(resource(),org);return access.eligibleAccount(owner)&&member;
        });
        identity=new CustomerRecipientEligibility(){
            public <T>T read(References references,List<UUID> ids,Function<View,T> operation){
                if(identityUnavailable)throw new Unavailable();
                assertEquals(List.of(owner),ids);references.requireCurrent(resource());references.requireReferenced(owner);order.add("IDENTITY_LOCKED");live=true;
                var view=new View(){
                    public List<Subject> subjects(){requireCurrent(resource());return List.of(new Subject(owner,eligible,3));}
                    public void requireCurrent(Object supplied){assertTrue(live);assertSame(resource(),supplied);references.requireCurrent(supplied);}
                };
                try{T value=operation.apply(view);view.requireCurrent(resource());return value;}finally{live=false;}
            }
        };
        when(notices.enqueue(any(),any())).thenAnswer(i->{
            var access=(ShipmentNotices.SourceAdmission)i.getArgument(0);var value=(ShipmentNotices.Source)i.getArgument(1);assertTrue(live);order.add("NOTICE_ENQUEUE");
            access.requireCurrent();assertEquals(ShipmentNotices.Verification.CURRENT,access.source(value));assertEquals(ShipmentNotices.Verification.CURRENT,access.recipient(value));last.set(value);escaped.set(access);return UUID.randomUUID();
        });
        when(notices.publish(any(),any())).thenAnswer(i->{
            var access=(ShipmentNotices.SourceAdmission)i.getArgument(0);var value=(ShipmentNotices.Source)i.getArgument(1);assertTrue(live);order.add("NOTICE_PUBLISH");access.requireCurrent();last.set(value);escaped.set(access);
            return access.recipient(value)==ShipmentNotices.Verification.CURRENT?ShipmentNotices.Outcome.PUBLISHED:ShipmentNotices.Outcome.BLOCKED;
        });
        composition=new RetainedShipmentNotices(source,occurrences,shipments,recipients,identity,notices);
    }
    ShipmentNotices.Outcome process(){return tx.execute(s->composition.process(eventId));}
    void business(){scope=new ShipmentNoticeBindings.Scope(shipment,ShipmentNoticeBindings.OwnerKind.BUSINESS,null,org,facility);}
    void lifecycle(LinehaulOccurrences.LifecycleType type,LinehaulOccurrences.CauseKind kind){
        lifecycleEvent=new LinehaulOccurrences.LifecycleOccurrence(eventId,70,shipment,List.of(parcel),type,event.occurredAt(),event.siteCode(),event.tripId(),event.movementId(),kind,UUID.randomUUID());
        when(occurrences.findLifecycle(eventId)).thenAnswer(i->Optional.of(lifecycleEvent));
        composition=new RetainedShipmentNotices(source,occurrences,shipments,recipients,identity,notices,true);
    }
    @Test void transferBindingReadUsesOneLiveSourceBracketWithoutNestedRediscovery(){
        business();lifecycle(LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT);
        var reads=new java.util.concurrent.atomic.AtomicInteger();
        when(occurrences.findLifecycle(eventId)).thenAnswer(i->{reads.incrementAndGet();return Optional.of(lifecycleEvent);});
        when(shipments.read(any(),eq(shipment),eq(Set.of(parcel)))).thenAnswer(i->{
            var proof=(ShipmentNoticeBindings.Access)i.getArgument(0);int before=reads.get();
            proof.requireCurrent(resource(),shipment,Set.of(parcel));proof.requireCurrent(resource(),shipment,Set.of(parcel));
            assertEquals(before,reads.get(),"Bound metadata callbacks must not rediscover the retained event inside the source bracket");
            return scope;
        });
        assertEquals(ShipmentNotices.Outcome.PUBLISHED,process());
        assertEquals(owner,last.get().recipientId());assertEquals(ShipmentNotices.Type.RECEIVING,last.get().type());
    }
    @Test void transferSourceChangeAcrossOwningReadFailsBeforeAnyRecipientEffect(){
        business();lifecycle(LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT);
        var available=new java.util.concurrent.atomic.AtomicBoolean(true);
        when(occurrences.findLifecycle(eventId)).thenAnswer(i->available.get()?Optional.of(lifecycleEvent):Optional.empty());
        when(shipments.read(any(),eq(shipment),eq(Set.of(parcel)))).thenAnswer(i->{
            ((ShipmentNoticeBindings.Access)i.getArgument(0)).requireCurrent(resource(),shipment,Set.of(parcel));
            available.set(false);return scope;
        });
        assertThrows(ShipmentNotices.Failure.class,this::process);verifyNoInteractions(notices);
        assertTrue(order.isEmpty(),"Changed source must fail before Identity or Merchant admission");
    }
    @Test void owningBindingCallbackExpiresBeforeNotificationWorkEvenOnSameTransaction(){
        business();lifecycle(LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT);
        var saved=new AtomicReference<ShipmentNoticeBindings.Access>();
        when(shipments.read(any(),eq(shipment),eq(Set.of(parcel)))).thenAnswer(i->{
            var proof=(ShipmentNoticeBindings.Access)i.getArgument(0);saved.set(proof);proof.requireCurrent(resource(),shipment,Set.of(parcel));return scope;
        });
        doAnswer(i->{
            assertTrue(live);assertNotNull(saved.get());
            assertThrows(ShipmentNotices.Failure.class,()->saved.get().requireCurrent(resource(),shipment,Set.of(parcel)),"An escaped metadata callback is not an issued live source proof");
            return UUID.randomUUID();
        }).when(notices).enqueue(any(),any());
        assertEquals(ShipmentNotices.Outcome.PUBLISHED,process());
    }
    private void verifyPublishedTransferReplay(){
        var published=last();
        assertEquals(ShipmentNotices.SourceKind.TRANSFER,published.kind());
        clearInvocations(notices,recipients);
        order.clear();
        doAnswer(i->{
            var access=(ShipmentNotices.SourceAdmission)i.getArgument(0);
            assertEquals(ShipmentNotices.Verification.CURRENT,access.source(published));
            return access.recipient(published)==ShipmentNotices.Verification.CURRENT;
        }).when(notices).alreadyPublished(any(),eq(published));
        assertEquals(ShipmentNotices.Outcome.NO_WORK,process());
        verify(notices).alreadyPublished(any(),eq(published));
        verify(notices,never()).enqueue(any(),any());
        verify(notices,never()).publish(any(),any());
        assertEquals("IDENTITY_LOCKED",order.getFirst());
        if(published.ownerKind()==ShipmentNotices.OwnerKind.BUSINESS){
            verify(recipients).current(any(),eq(org),eq(owner),eq(facility));
            member=false;
            try{
                assertEquals(ShipmentNotices.Outcome.BLOCKED,process());
                verify(notices,never()).enqueue(any(),any());
                verify(notices).publish(any(),eq(published));
            }finally{member=true;}
        }else verifyNoInteractions(recipients);
    }
    @Test void personalAndBusinessUseOwningSourceReferencesAndLiveIdentityBeforeAnyNoticeEffect(){
        assertEquals(ShipmentNotices.Outcome.PUBLISHED,process());assertEquals(owner,last.get().recipientId());assertEquals(ShipmentNotices.OwnerKind.PERSONAL,last.get().ownerKind());
        assertEquals(List.of("IDENTITY_LOCKED","NOTICE_ENQUEUE","NOTICE_PUBLISH"),order);
        verifyPublishedTransferReplay();
        order.clear();business();assertEquals(ShipmentNotices.Outcome.PUBLISHED,process());assertEquals(ShipmentNotices.OwnerKind.BUSINESS,last.get().ownerKind());assertEquals(org,last.get().organizationId());assertEquals(facility,last.get().facilityId());
        assertTrue(order.indexOf("IDENTITY_LOCKED")<order.indexOf("MERCHANT_CURRENT"));assertTrue(order.indexOf("MERCHANT_CURRENT")<order.indexOf("NOTICE_ENQUEUE"));
        verify(occurrences,never()).read(anyLong(),anyInt());
        lifecycle(LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT);
        order.clear();assertEquals(ShipmentNotices.Outcome.PUBLISHED,process());
        assertEquals(ShipmentNotices.Type.RECEIVING,last.get().type());assertEquals(ShipmentNotices.SourceKind.TRANSFER,last.get().kind());
        assertEquals(owner,last.get().recipientId());assertEquals(org,last.get().organizationId());
        assertTrue(order.indexOf("IDENTITY_LOCKED")<order.indexOf("MERCHANT_CURRENT"));
        tx.executeWithoutResult(s->composition.requireSourceCurrent(last.get()));
        verifyPublishedTransferReplay();
        for(var type:List.of(LinehaulOccurrences.LifecycleType.DEPARTED,LinehaulOccurrences.LifecycleType.ARRIVED)){
            lifecycle(type,LinehaulOccurrences.CauseKind.TRANSPORT_EVENT);clearInvocations(notices);
            assertEquals(ShipmentNotices.Outcome.NO_WORK,process());verifyNoInteractions(notices);
        }
    }
    @Test void revokedIdentityOrBusinessReadNeverCreatesANewNoticeOrFallsBackToAnotherRecipient(){
        eligible=false;assertEquals(ShipmentNotices.Outcome.BLOCKED,process());verify(notices,never()).enqueue(any(),any());assertEquals(owner,last.get().recipientId());
        eligible=true;member=false;business();assertEquals(ShipmentNotices.Outcome.BLOCKED,process());verify(notices,never()).enqueue(any(),any());assertEquals(owner,last.get().recipientId());
        when(recipients.initialOwnerReference(any(),eq(org))).thenReturn(Optional.empty());clearInvocations(notices);assertEquals(ShipmentNotices.Outcome.NO_WORK,process());verifyNoInteractions(notices);
        when(recipients.initialOwnerReference(any(),eq(org))).thenReturn(Optional.of(owner));
        lifecycle(LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT);
        assertEquals(ShipmentNotices.Outcome.BLOCKED,process());verify(notices,never()).enqueue(any(),any());
        assertEquals(owner,last.get().recipientId());
    }
    @Test void changedSourceScopeForeignEventAndUnavailableIdentityCannotBecomeNotificationAuthority(){
        when(occurrences.find(eventId)).thenReturn(Optional.empty());assertThrows(ShipmentNotices.Failure.class,this::process);verifyNoInteractions(notices);
        when(occurrences.find(eventId)).thenAnswer(i->Optional.of(event));scope=new ShipmentNoticeBindings.Scope(UUID.randomUUID(),ShipmentNoticeBindings.OwnerKind.PERSONAL,owner,null,null);assertThrows(ShipmentNotices.Failure.class,this::process);verifyNoInteractions(notices);
        scope=new ShipmentNoticeBindings.Scope(shipment,ShipmentNoticeBindings.OwnerKind.PERSONAL,owner,null,null);
        identityUnavailable=true;assertThrows(ShipmentNotices.Failure.class,this::process);verifyNoInteractions(notices);identityUnavailable=false;
        doAnswer(i->{event=new LinehaulOccurrences.Occurrence(eventId,8,shipment,List.of(parcel),event.type(),event.occurredAt(),event.siteCode(),event.tripId(),event.movementId());
            ((ShipmentNotices.SourceAdmission)i.getArgument(0)).requireCurrent();return UUID.randomUUID();}).when(notices).enqueue(any(),any());
        assertThrows(ShipmentNotices.Failure.class,this::process);verify(notices,never()).publish(any(),any());
        lifecycle(LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,LinehaulOccurrences.CauseKind.TRANSPORT_EVENT);
        clearInvocations(notices);assertThrows(ShipmentNotices.Failure.class,this::process);verifyNoInteractions(notices);
    }
    @Test void escapedOrWrongPhysicalProofAndForgedStoredSourceAreDeniedWithoutHumanImpersonation(){
        assertThrows(ShipmentNotices.Failure.class,()->composition.process(eventId));assertEquals(ShipmentNotices.Outcome.PUBLISHED,process());
        assertThrows(ShipmentNotices.Failure.class,()->tx.execute(s->{escaped.get().requireCurrent();return null;}));
        var retained=last.get();tx.execute(s->{composition.requireSourceCurrent(retained);return null;});
        UUID foreign=UUID.randomUUID();var forged=new ShipmentNotices.Source(retained.eventId(),retained.kind(),retained.shipmentId(),retained.ownerKind(),foreign,null,null,foreign,retained.type());
        assertThrows(ShipmentNotices.Failure.class,()->tx.execute(s->{composition.requireSourceCurrent(forged);return null;}));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);assertThrows(ShipmentNotices.Failure.class,this::process);
    }
    @Test void businessIdentityProofCannotMultiplyInitialOwnerDiscovery(){
        var original=identity;
        identity=new CustomerRecipientEligibility(){
            public <T>T read(References proof,List<UUID> ids,Function<View,T> work){
                return original.read(proof,ids,view->{
                    for(int i=0;i<16;i++)view.requireCurrent(resource());
                    return work.apply(view);
                });
            }
        };
        composition=new RetainedShipmentNotices(source,occurrences,shipments,recipients,identity,notices);
        business();clearInvocations(recipients,occurrences);
        assertEquals(ShipmentNotices.Outcome.PUBLISHED,process());
        // Live Identity checks must still reach the genuine source proof, but
        // they must not repeatedly discover an immutable initial-Owner reference.
        verify(occurrences,atLeast(16)).find(eventId);
        verify(recipients,atLeastOnce()).current(any(),eq(org),eq(owner),eq(facility));
        verify(recipients,atMost(3)).initialOwnerReference(any(),eq(org));
    }
    @Test void changedInitialOwnerReferenceCannotEscapeTheIdentityCallback(){
        business();UUID foreign=UUID.randomUUID();
        doAnswer(i->{
            var admission=(ShipmentNotices.SourceAdmission)i.getArgument(0);
            var event=(ShipmentNotices.Source)i.getArgument(1);
            assertEquals(ShipmentNotices.Verification.CURRENT,admission.recipient(event));
            when(recipients.initialOwnerReference(any(),eq(org))).thenReturn(Optional.of(foreign));
            return ShipmentNotices.Outcome.PUBLISHED;
        }).when(notices).publish(any(),any());
        assertThrows(ShipmentNotices.Failure.class,this::process);
        verify(notices).publish(any(),any());
        assertEquals(owner,last.get().recipientId());
    }


    CompletedDeliveryOccurrences delivery;List<CompletedDeliveryOccurrences.Event> completed;Set<UUID> wholeParcels;
    final UUID otherParcel=UUID.randomUUID(),finalEvent=UUID.randomUUID();
    CompletedDeliveryOccurrences.Event deliveryEvent(UUID id,long position,UUID parcel){
        return new CompletedDeliveryOccurrences.Event(id,position,UUID.randomUUID(),new StationParcelReads.Binding(parcel,shipment),
            new CourierDeliveryCompletions.Reference(UUID.randomUUID(),1),UUID.randomUUID(),UUID.randomUUID(),event.occurredAt());
    }
    void delivery(){
        delivery=mock(CompletedDeliveryOccurrences.class);var first=deliveryEvent(eventId,7,parcel);var last=deliveryEvent(finalEvent,8,otherParcel);
        completed=new ArrayList<>(List.of(first,last));wholeParcels=Set.of(parcel,otherParcel);
        when(delivery.find(any())).thenAnswer(i->completed.stream().filter(e->e.id().equals(i.getArgument(0))).findFirst());
        when(delivery.forShipment(eq(shipment),anyLong(),eq(50))).thenAnswer(i->{long after=i.getArgument(1);var found=completed.stream().filter(e->e.position()>after).toList();return new CompletedDeliveryOccurrences.Page(found,found.isEmpty()?after:found.getLast().position());});
        when(shipments.read(any(),eq(shipment),anySet())).thenAnswer(i->{((ShipmentNoticeBindings.Access)i.getArgument(0)).requireCurrent(resource(),shipment,i.getArgument(2));return scope;});
        when(shipments.whole(any(),eq(shipment),anySet())).thenAnswer(i->{((ShipmentNoticeBindings.Access)i.getArgument(0)).requireCurrent(resource(),shipment,i.getArgument(2));return new ShipmentNoticeBindings.Shipment(scope,wholeParcels,event.occurredAt().minusSeconds(60));});
        composition=new RetainedShipmentNotices(source,occurrences,shipments,recipients,identity,notices,true,()->delivery);
    }
    ShipmentNotices.Outcome deliver(UUID id){return tx.execute(s->composition.processDelivery(id));}
    @Test void deliveryNoticeUsesOnlyTheFinalGenuineEventAfterEveryImmutableParcelHasCompleted(){
        delivery();var last=completed.removeLast();assertEquals(ShipmentNotices.Outcome.NO_WORK,deliver(eventId));verifyNoInteractions(notices);
        completed.add(last);assertEquals(ShipmentNotices.Outcome.NO_WORK,deliver(eventId));verifyNoInteractions(notices);
        assertEquals(ShipmentNotices.Outcome.PUBLISHED,deliver(finalEvent));var source=last();
        assertEquals(finalEvent,source.eventId());assertEquals(ShipmentNotices.Type.DELIVERY_COMPLETED,source.type());assertEquals(ShipmentNotices.SourceKind.DELIVERY,source.kind());assertEquals(owner,source.recipientId());
        tx.executeWithoutResult(s->composition.requireSourceCurrent(source));
        var first=new ShipmentNotices.Source(eventId,source.kind(),shipment,source.ownerKind(),owner,null,null,owner,source.type());
        assertThrows(ShipmentNotices.Failure.class,()->tx.executeWithoutResult(s->composition.requireSourceCurrent(first)));
        verifyNoInteractions(recipients);
    }
    ShipmentNotices.Source last(){return last.get();}
    @Test void deliveryRecipientRevocationAndBusinessReadDenialNeverChooseAnotherOwner(){
        delivery();business();member=false;assertEquals(ShipmentNotices.Outcome.BLOCKED,deliver(finalEvent));verify(notices,never()).enqueue(any(),any());
        member=true;eligible=false;assertEquals(ShipmentNotices.Outcome.BLOCKED,deliver(finalEvent));verify(notices,never()).enqueue(any(),any());
        eligible=true;assertEquals(ShipmentNotices.Outcome.PUBLISHED,deliver(finalEvent));assertEquals(org,last().organizationId());assertEquals(owner,last().recipientId());
        clearInvocations(notices,recipients);
        doAnswer(i->{
            var access=(ShipmentNotices.SourceAdmission)i.getArgument(0);
            var event=(ShipmentNotices.Source)i.getArgument(1);
            assertEquals(last(),event);
            assertEquals(ShipmentNotices.Verification.CURRENT,access.source(event));
            return access.recipient(event)==ShipmentNotices.Verification.CURRENT;
        }).when(notices).alreadyPublished(any(),any());
        assertEquals(ShipmentNotices.Outcome.NO_WORK,deliver(finalEvent));
        verify(recipients).current(any(),eq(org),eq(owner),eq(facility));
        verify(notices,never()).enqueue(any(),any());verify(notices,never()).publish(any(),any());
        member=false;
        assertEquals(ShipmentNotices.Outcome.BLOCKED,deliver(finalEvent));
        verify(notices,never()).enqueue(any(),any());verify(notices).publish(any(),any());
        assertTrue(order.indexOf("IDENTITY_LOCKED")<order.indexOf("MERCHANT_CURRENT"));
    }
    @Test void deliveryWholeProofExpiresOnReturnAndFailureWithinSameTransaction(){
        business();
        delivery();
        var saved = new AtomicReference<ShipmentNoticeBindings.Access>();
        var subset = Set.of(otherParcel);
        doAnswer(i -> {
            ShipmentNoticeBindings.Access proof = i.getArgument(0);
            saved.set(proof);
            proof.requireCurrent(resource(), shipment, subset);
            assertThrows(ShipmentNotices.Failure.class, () -> proof.requireCurrent(resource(), shipment, wholeParcels));
            return new ShipmentNoticeBindings.Shipment(scope, wholeParcels, event.occurredAt().minusSeconds(60));
        }).when(shipments).whole(any(), eq(shipment), eq(subset));
        doAnswer(i -> {
            var proof = saved.get();
            assertNotNull(proof);
            assertThrows(ShipmentNotices.Failure.class, () -> proof.requireCurrent(resource(), shipment, subset));
            return UUID.randomUUID();
        }).when(notices).enqueue(any(), any());
        assertEquals(ShipmentNotices.Outcome.PUBLISHED, deliver(finalEvent));

        clearInvocations(notices);
        saved.set(null);
        doAnswer(i -> {
            saved.set(i.getArgument(0));
            saved.get().requireCurrent(resource(), shipment, subset);
            throw new ShipmentNoticeBindings.Unavailable();
        }).when(shipments).whole(any(), eq(shipment), eq(subset));
        tx.executeWithoutResult(status -> {
            assertThrows(ShipmentNotices.Failure.class, () -> composition.processDelivery(finalEvent));
            assertNotNull(saved.get());
            assertThrows(ShipmentNotices.Failure.class, () -> saved.get().requireCurrent(resource(), shipment, subset));
        });
        verifyNoInteractions(notices);
    }
    @Test void deliveryCurrentnessBracketsEachWholeReadWithoutDuplicateAdjacentEventLookup(){
        business();
        delivery();
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(i -> {
            reads.incrementAndGet();
            return completed.stream().filter(e -> e.id().equals(i.getArgument(0))).findFirst();
        }).when(delivery).find(any());
        doAnswer(i -> {
            var access = (ShipmentNoticeRecipients.Access)i.getArgument(0);
            int before = reads.get();
            access.requireCurrent(resource(), org);
            assertEquals(2, reads.get() - before, "One live lookup on each side of the owning read");
            return Optional.of(owner);
        }).when(recipients).initialOwnerReference(any(), eq(org));
        assertEquals(ShipmentNotices.Outcome.PUBLISHED, deliver(finalEvent));
        verify(recipients, atLeastOnce()).initialOwnerReference(any(), eq(org));
    }
    @Test void deliveryMissingForeignOrChangingWholeBindingCannotBecomeNoticeAuthority(){
        delivery();wholeParcels=Set.of(parcel);assertThrows(ShipmentNotices.Failure.class,()->deliver(finalEvent));verifyNoInteractions(notices);
        wholeParcels=Set.of(parcel,otherParcel);completed.clear();assertThrows(ShipmentNotices.Failure.class,()->deliver(finalEvent));verifyNoInteractions(notices);
        delivery();doAnswer(i->{wholeParcels=Set.of(parcel);((ShipmentNotices.SourceAdmission)i.getArgument(0)).requireCurrent();return UUID.randomUUID();}).when(notices).enqueue(any(),any());
        assertThrows(ShipmentNotices.Failure.class,()->deliver(finalEvent));verify(notices,never()).publish(any(),any());
        delivery();clearInvocations(notices);
        doAnswer(i->{
            ((ShipmentNoticeBindings.Access)i.getArgument(0)).requireCurrent(resource(),shipment,i.getArgument(2));
            doReturn(Optional.empty()).when(delivery).find(finalEvent);
            return new ShipmentNoticeBindings.Shipment(scope,wholeParcels,event.occurredAt().minusSeconds(60));
        }).when(shipments).whole(any(),eq(shipment),anySet());
        assertThrows(ShipmentNotices.Failure.class,()->deliver(finalEvent));verifyNoInteractions(notices);
    }
    @Test void deliveryReadinessRequiresALiveSourceEvenOnAnEmptyFeedAndEscapedProofIsInvalid(){
        delivery();when(occurrences.readLifecycle(0,1)).thenReturn(new LinehaulOccurrences.LifecyclePage(List.of(),null));
        when(delivery.read(0,1)).thenThrow(new CompletedDeliveryOccurrences.Unavailable());assertThrows(ShipmentNotices.Failure.class,()->tx.executeWithoutResult(s->composition.requireSourcesAvailable()));
        doReturn(new CompletedDeliveryOccurrences.Page(List.of(),0)).when(delivery).read(0,1);tx.executeWithoutResult(s->composition.requireSourcesAvailable());
        assertEquals(ShipmentNotices.Outcome.PUBLISHED,deliver(finalEvent));assertThrows(ShipmentNotices.Failure.class,()->tx.executeWithoutResult(s->escaped.get().requireCurrent()));
        doThrow(new CompletedDeliveryOccurrences.Unavailable()).when(delivery).find(finalEvent);
        assertThrows(ShipmentNotices.Failure.class,()->tx.executeWithoutResult(s->composition.requireSourceCurrent(last())));
    }
}
