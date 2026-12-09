package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.identity.api.customer.CustomerRecipientEligibility;
import com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients;
import com.elogistic.backend.notifications.api.ShipmentNotices;
import com.elogistic.backend.orders.api.ShipmentNoticeBindings;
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
    @Test void personalAndBusinessUseOwningSourceReferencesAndLiveIdentityBeforeAnyNoticeEffect(){
        assertEquals(ShipmentNotices.Outcome.PUBLISHED,process());assertEquals(owner,last.get().recipientId());assertEquals(ShipmentNotices.OwnerKind.PERSONAL,last.get().ownerKind());
        assertEquals(List.of("IDENTITY_LOCKED","NOTICE_ENQUEUE","NOTICE_PUBLISH"),order);
        order.clear();business();assertEquals(ShipmentNotices.Outcome.PUBLISHED,process());assertEquals(ShipmentNotices.OwnerKind.BUSINESS,last.get().ownerKind());assertEquals(org,last.get().organizationId());assertEquals(facility,last.get().facilityId());
        assertTrue(order.indexOf("IDENTITY_LOCKED")<order.indexOf("MERCHANT_CURRENT"));assertTrue(order.indexOf("MERCHANT_CURRENT")<order.indexOf("NOTICE_ENQUEUE"));
        verify(occurrences,never()).read(anyLong(),anyInt());
        lifecycle(LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT);
        order.clear();assertEquals(ShipmentNotices.Outcome.PUBLISHED,process());
        assertEquals(ShipmentNotices.Type.RECEIVING,last.get().type());assertEquals(ShipmentNotices.SourceKind.TRANSFER,last.get().kind());
        assertEquals(owner,last.get().recipientId());assertEquals(org,last.get().organizationId());
        assertTrue(order.indexOf("IDENTITY_LOCKED")<order.indexOf("MERCHANT_CURRENT"));
        tx.executeWithoutResult(s->composition.requireSourceCurrent(last.get()));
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

}
