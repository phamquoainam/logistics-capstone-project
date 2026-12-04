package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.orders.api.*;
import java.time.Instant;
import java.util.*;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Scoped source/admission fixtures, not genuine Identity or physical handover. */
class CustomerLinehaulTrackingTests {
    private final UUID shipment=UUID.randomUUID(), p1=UUID.randomUUID(), p2=UUID.randomUUID();
    private final Instant accepted=Instant.parse("2026-12-04T01:00:00Z");
    private JdbcDataSource source; private TransactionTemplate tx; private PilotHandling handling;
    private CustomerLinehaulTracking tracking; private Feed feed; private boolean current; private int checks;
    private ShippingDrafts.Access personal; private BusinessPreparations.Access business;

    private final class Feed implements LinehaulOccurrences {
        Page page; int calls; int finds; Long expectedAfter; Optional<Occurrence> cursor; Runnable onRead=()->{};
        LifecyclePage lifecyclePage;Optional<LifecycleOccurrence> lifecycleCursor;
        int lifecycleCalls,lifecycleFinds;Long expectedLifecycleAfter;
        public Page read(long after,int limit){throw new AssertionError("NO_GLOBAL_SCAN");}
        public Optional<Occurrence> find(UUID id){if(cursor==null)throw new AssertionError("NO_N_PLUS_ONE_LOOKUP");finds++;onRead.run();return cursor;}
        public Page forShipment(UUID id,long after,int limit){assertEquals(shipment,id);if(expectedAfter!=null)assertEquals(expectedAfter,after);calls++;onRead.run();return page;}
        public LifecyclePage readLifecycle(long after,int limit){throw new AssertionError("NO_GLOBAL_LIFECYCLE_SCAN");}
        public Optional<LifecycleOccurrence> findLifecycle(UUID id){lifecycleFinds++;onRead.run();return lifecycleCursor;}
        public LifecyclePage forShipmentLifecycle(UUID id,long after,int limit){assertEquals(shipment,id);if(expectedLifecycleAfter!=null)assertEquals(expectedLifecycleAfter,after);lifecycleCalls++;onRead.run();if(lifecyclePage==null)throw new Unavailable();return lifecyclePage;}
    }
    @BeforeEach void setup(){
        source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID());
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        current=true;checks=0;handling=mock(PilotHandling.class);feed=new Feed();
        personal=new ShippingDrafts.Access(){
            public UUID accountId(){requireCurrent();return shipment;}public UUID requestId(){requireCurrent();return shipment;}
            public void requireCurrent(){checks++;if(!current)throw new SecurityException("CURRENT_SCOPE_REQUIRED");}
            public void meaningfulAction(){throw new AssertionError("READ_ONLY");}
        };
        business=mock(BusinessPreparations.Access.class);doAnswer(i->{personal.requireCurrent();return null;}).when(business).requireCurrent();
        when(handling.self(personal,shipment)).thenAnswer(i->{personal.requireCurrent();return base();});
        when(handling.businessSelf(business,shipment)).thenAnswer(i->{business.requireCurrent();return base();});
        tracking=new CustomerLinehaulTracking(source,handling,feed,true);
        feed.page=new LinehaulOccurrences.Page(List.of(event(10,p1,accepted.plusSeconds(10)),event(11,p2,accepted.plusSeconds(5))),null);
    }
    private PilotHandling.Handling base(){return new PilotHandling.Handling(shipment,"AT_STATION",1,
        List.of(new PilotHandling.ParcelState(p1,1,"PRIVATE-BARCODE-1","AT_STATION"),new PilotHandling.ParcelState(p2,2,"PRIVATE-BARCODE-2","AT_STATION")),
        List.of(new PilotHandling.Event(UUID.randomUUID(),"CARRIER_ACCEPTED_AT_STATION","ORIGIN-SITE",accepted,"LOCAL_TEST")),true,true);}
    private LinehaulOccurrences.Occurrence event(long position,UUID parcel,Instant time){return new LinehaulOccurrences.Occurrence(UUID.randomUUID(),position,shipment,List.of(parcel),LinehaulOccurrences.Type.HANDOVER_CONFIRMED,time,"ORIGIN-SITE",UUID.randomUUID(),UUID.randomUUID());}
    private CustomerLinehaulTracking.Page read(){return tracking.personal(personal,shipment,0,50);}
    private LinehaulOccurrences.LifecycleOccurrence lifecycle(long position,LinehaulOccurrences.LifecycleType type,
            LinehaulOccurrences.CauseKind kind,UUID cause,UUID movement,UUID parcel){
        return new LinehaulOccurrences.LifecycleOccurrence(UUID.randomUUID(),position,shipment,List.of(parcel),type,
            accepted.plusSeconds(position),"HUB-SITE",UUID.randomUUID(),movement,kind,cause);
    }
    @Test void fullTerminalPageWithoutLookaheadIsValidAndCannotInventAnotherPage(){
        var personalPage=tx.execute(s->tracking.personal(personal,shipment,0,2));
        assertEquals(2,personalPage.events().size());assertNull(personalPage.nextPosition());
        var businessPage=tx.execute(s->tracking.business(business,shipment,0,2));assertEquals(personalPage,businessPage);
        feed.page=new LinehaulOccurrences.Page(feed.page.items(),11L);
        assertEquals(11L,tx.execute(s->tracking.personal(personal,shipment,0,2)).nextPosition());
    }

    @Test void personalBusinessUseOnlyIndexedSourceAndPreserveExactSubsetCausalOrderAndPrivacy()throws Exception{
        var page=tx.execute(s->read());assertEquals(List.of(p1),page.events().get(0).parcelIds());assertEquals(List.of(p2),page.events().get(1).parcelIds());
        assertTrue(page.events().get(0).occurredAt().isAfter(page.events().get(1).occurredAt()),"source position, never timestamp sort");
        assertEquals(feed.page.items().stream().map(LinehaulOccurrences.Occurrence::id).toList(),page.events().stream().map(CustomerLinehaulTracking.Milestone::id).toList());
        assertEquals(page,tx.execute(s->tracking.business(business,shipment,0,50)));assertEquals(page,tx.execute(s->read()),"replay is the same retained facts");
        assertNull(page.nextPosition());assertTrue(checks>=6);
        var mapper=JsonMapper.builder().build();var json=mapper.readTree(mapper.writeValueAsString(page));
        var fields=json.get("events").get(0).propertyNames();
        assertEquals(Set.of("id","type","occurredAt","siteCode","parcelIds"),fields);
        String raw=mapper.writeValueAsString(page);assertFalse(raw.contains("PRIVATE-BARCODE"));assertFalse(raw.contains("tripId"));assertFalse(raw.contains("movementId"));assertFalse(raw.contains("IN_TRANSIT"));assertFalse(raw.contains("DELIVERED"));
        UUID movement=UUID.randomUUID();
        feed.lifecyclePage=new LinehaulOccurrences.LifecyclePage(List.of(
            lifecycle(101,LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED,LinehaulOccurrences.CauseKind.OUTBOUND_HANDOVER,movement,movement,p1),
            lifecycle(102,LinehaulOccurrences.LifecycleType.DEPARTED,LinehaulOccurrences.CauseKind.TRANSPORT_EVENT,UUID.randomUUID(),movement,p1),
            lifecycle(103,LinehaulOccurrences.LifecycleType.ARRIVED,LinehaulOccurrences.CauseKind.TRANSPORT_EVENT,UUID.randomUUID(),movement,p1),
            lifecycle(104,LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT,UUID.randomUUID(),movement,p1)),null);
        int oldCalls=feed.calls;
        var lifecyclePage=tx.execute(s->tracking.personalLifecycleAfter(personal,shipment,null,50));
        assertEquals(List.of(CustomerLinehaulTracking.Type.HANDOVER_CONFIRMED,CustomerLinehaulTracking.Type.DEPARTED,
            CustomerLinehaulTracking.Type.ARRIVED,CustomerLinehaulTracking.Type.RECEIVING_CONFIRMED),lifecyclePage.events().stream().map(CustomerLinehaulTracking.Milestone::type).toList());
        assertTrue(lifecyclePage.events().stream().allMatch(e->e.parcelIds().equals(List.of(p1))));
        assertEquals(lifecyclePage,tx.execute(s->tracking.businessLifecycleAfter(business,shipment,null,50)));
        assertEquals(oldCalls,feed.calls);assertEquals(2,feed.lifecycleCalls);
        String lifecycleJson=mapper.writeValueAsString(lifecyclePage);
        for(String privateField:List.of("causeKind","causeId","movementId","tripId","DELIVERED","IN_TRANSIT"))assertFalse(lifecycleJson.contains(privateField));
    }
    @Test void ownerOrganizationAndCurrentRevocationDenyBeforeAnyReturnedProjection(){
        doThrow(new SecurityException("FOREIGN_OWNER")).when(handling).self(personal,shipment);
        assertThrows(SecurityException.class,()->tx.execute(s->read()));assertEquals(0,feed.calls);
        doThrow(new SecurityException("FOREIGN_ORGANIZATION")).when(handling).businessSelf(business,shipment);
        assertThrows(SecurityException.class,()->tx.execute(s->tracking.business(business,shipment,0,50)));assertEquals(0,feed.calls);
        assertThrows(SecurityException.class,()->tx.execute(s->tracking.personalLifecycleAfter(personal,shipment,null,50)));
        assertThrows(SecurityException.class,()->tx.execute(s->tracking.businessLifecycleAfter(business,shipment,null,50)));
        assertEquals(0,feed.lifecycleCalls);
        reset(handling);when(handling.self(personal,shipment)).thenAnswer(i->{personal.requireCurrent();return base();});
        feed.onRead=()->current=false;assertThrows(SecurityException.class,()->tx.execute(s->read()));
    }
    @Test void invalidForeignDuplicateAndUnavailablePagesFailClosedWithoutInventingWholeShipmentState(){
        var original=feed.page;
        for(var bad:List.of(
            new LinehaulOccurrences.Page(List.of(new LinehaulOccurrences.Occurrence(UUID.randomUUID(),10,UUID.randomUUID(),List.of(p1),LinehaulOccurrences.Type.HANDOVER_CONFIRMED,accepted,"ORIGIN-SITE",UUID.randomUUID(),UUID.randomUUID())),null),
            new LinehaulOccurrences.Page(List.of(event(10,UUID.randomUUID(),accepted)),null),
            new LinehaulOccurrences.Page(List.of(original.items().get(0),original.items().get(0)),null),
            new LinehaulOccurrences.Page(List.of(event(10,p1,accepted.minusSeconds(1))),null),
            new LinehaulOccurrences.Page(original.items(),11L))){
            feed.page=bad;assertThrows(CustomerLinehaulTracking.Unavailable.class,()->tx.execute(s->read()));
        }
        feed.onRead=()->{throw new LinehaulOccurrences.Unavailable();};assertThrows(CustomerLinehaulTracking.Unavailable.class,()->tx.execute(s->read()));
        feed.onRead=()->{};feed.page=new LinehaulOccurrences.Page(List.of(original.items().get(0)),10L);
        var partial=tx.execute(s->tracking.personal(personal,shipment,0,1));assertEquals(List.of(p1),partial.events().getFirst().parcelIds());assertEquals(10L,partial.nextPosition());
        assertThrows(IllegalArgumentException.class,()->tx.execute(s->tracking.personal(personal,shipment,-1,50)));
        assertThrows(IllegalArgumentException.class,()->tx.execute(s->tracking.personal(personal,shipment,0,51)));
        UUID movement=UUID.randomUUID(),cause=UUID.randomUUID();
        var good=lifecycle(101,LinehaulOccurrences.LifecycleType.DEPARTED,LinehaulOccurrences.CauseKind.TRANSPORT_EVENT,cause,movement,p1);
        var duplicateCause=lifecycle(102,LinehaulOccurrences.LifecycleType.ARRIVED,LinehaulOccurrences.CauseKind.TRANSPORT_EVENT,cause,movement,p1);
        for(var bad:List.of(new LinehaulOccurrences.LifecyclePage(List.of(good,duplicateCause),null),
            new LinehaulOccurrences.LifecyclePage(List.of(lifecycle(101,LinehaulOccurrences.LifecycleType.ARRIVED,LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT,cause,movement,p1)),null),
            new LinehaulOccurrences.LifecyclePage(List.of(lifecycle(101,LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT,cause,movement,UUID.randomUUID())),null))){
            feed.lifecyclePage=bad;assertThrows(CustomerLinehaulTracking.Unavailable.class,()->tx.execute(s->tracking.personalLifecycleAfter(personal,shipment,null,50)));
        }
        feed.lifecyclePage=null;assertThrows(CustomerLinehaulTracking.Unavailable.class,()->tx.execute(s->tracking.personalLifecycleAfter(personal,shipment,null,50)));
    }
    @Test void requiresSameActualReadCommittedTransactionAndNeverActivatesByConstructor(){
        assertThrows(CustomerLinehaulTracking.Unavailable.class,this::read);
        var disabled=new CustomerLinehaulTracking(source,handling,feed,false);assertThrows(CustomerLinehaulTracking.Unavailable.class,()->tx.execute(s->disabled.personal(personal,shipment,0,50)));assertEquals(0,feed.calls);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);assertThrows(CustomerLinehaulTracking.Unavailable.class,()->tx.execute(s->read()));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.execute(s->{Object bound=TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,new Object());
            try{assertThrows(CustomerLinehaulTracking.Unavailable.class,this::read);}finally{TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,bound);}return null;});
    }
    @Test void eventCursorReusesRetainedIdentityWithoutPositionDisclosureOrForeignScopeLookup(){
        var first=feed.page.items().getFirst();var second=feed.page.items().getLast();
        feed.cursor=Optional.of(first);feed.expectedAfter=first.position();feed.page=new LinehaulOccurrences.Page(List.of(second),null);
        var result=tx.execute(s->tracking.personalAfter(personal,shipment,first.id(),20));assertEquals(List.of(second.id()),result.events().stream().map(CustomerLinehaulTracking.Milestone::id).toList());assertEquals(1,feed.finds);
        assertEquals(result,tx.execute(s->tracking.businessAfter(business,shipment,first.id(),20)));
        // Identical stable event identity can have another position in V2. Only
        // the typed V2 indexed lookup supplies that position; never reuse V1's.
        var lifecycleCursor=new LinehaulOccurrences.LifecycleOccurrence(first.id(),1001,shipment,first.parcelIds(),
            LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED,first.occurredAt(),first.siteCode(),first.tripId(),first.movementId(),
            LinehaulOccurrences.CauseKind.OUTBOUND_HANDOVER,first.movementId());
        var received=lifecycle(1002,LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT,UUID.randomUUID(),first.movementId(),p2);
        feed.lifecycleCursor=Optional.of(lifecycleCursor);feed.expectedLifecycleAfter=1001L;feed.lifecyclePage=new LinehaulOccurrences.LifecyclePage(List.of(received),null);
        int legacyFinds=feed.finds;
        assertEquals(List.of(received.id()),tx.execute(s->tracking.personalLifecycleAfter(personal,shipment,first.id(),20)).events().stream().map(CustomerLinehaulTracking.Milestone::id).toList());
        assertEquals(1,feed.lifecycleFinds);assertEquals(legacyFinds,feed.finds);
        feed.lifecycleCursor=Optional.empty();assertThrows(CustomerLinehaulTracking.InvalidCursor.class,()->tx.execute(s->tracking.businessLifecycleAfter(business,shipment,first.id(),20)));
        feed.cursor=Optional.empty();assertThrows(CustomerLinehaulTracking.InvalidCursor.class,()->tx.execute(s->tracking.personalAfter(personal,shipment,first.id(),20)));
        feed.cursor=Optional.of(new LinehaulOccurrences.Occurrence(first.id(),10,UUID.randomUUID(),List.of(p1),first.type(),first.occurredAt(),first.siteCode(),first.tripId(),first.movementId()));
        assertThrows(CustomerLinehaulTracking.InvalidCursor.class,()->tx.execute(s->tracking.personalAfter(personal,shipment,first.id(),20)));
        int before=feed.finds;doThrow(new SecurityException("FOREIGN_OWNER")).when(handling).self(personal,shipment);
        assertThrows(SecurityException.class,()->tx.execute(s->tracking.personalAfter(personal,shipment,first.id(),20)));assertEquals(before,feed.finds);
        reset(handling);when(handling.self(personal,shipment)).thenAnswer(i->{personal.requireCurrent();return base();});
        feed.cursor=Optional.of(first);feed.onRead=()->current=false;
        assertThrows(SecurityException.class,()->tx.execute(s->tracking.personalAfter(personal,shipment,first.id(),20)));
    }
}
