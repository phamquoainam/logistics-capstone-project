package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.orders.api.PublicShipmentTracking;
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

/** Explicit source fixtures. The public callback has no human/private authority. */
class PublicLinehaulMilestonesTests {
    final UUID shipment=UUID.randomUUID(),p1=UUID.randomUUID(),p2=UUID.randomUUID();
    final Instant accepted=Instant.parse("2026-12-04T01:00:00Z");
    JdbcDataSource source;TransactionTemplate tx;LinehaulOccurrences feed;PublicLinehaulMilestones projection;
    @BeforeEach void setup(){
        source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID());tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setReadOnly(true);tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);feed=mock(LinehaulOccurrences.class);projection=new PublicLinehaulMilestones(source,feed);
    }
    LinehaulOccurrences.Occurrence event(long position,UUID parcel,Instant time){return new LinehaulOccurrences.Occurrence(UUID.randomUUID(),position,shipment,List.of(parcel),LinehaulOccurrences.Type.HANDOVER_CONFIRMED,time,"PRIVATE-SITE",UUID.randomUUID(),UUID.randomUUID());}
    List<PublicShipmentTracking.Milestone> read(){return tx.execute(s->projection.read(TransactionSynchronizationManager.getResource(source),shipment,Set.of(p1,p2),accepted));}
    @Test void indexedCausalPagesReturnOnlyOneGenuineCoarseTimestampWithoutInternalMetadata(){
        var first=java.util.stream.LongStream.rangeClosed(1,50).mapToObj(n->event(n,p1,accepted.plusSeconds(n))).toList();
        var latest=event(51,p2,accepted.plusSeconds(2));
        when(feed.forShipment(shipment,0,50)).thenReturn(new LinehaulOccurrences.Page(first,50L));when(feed.forShipment(shipment,50,50)).thenReturn(new LinehaulOccurrences.Page(List.of(latest),null));
        var result=read();assertEquals(List.of(new PublicShipmentTracking.Milestone(PublicShipmentTracking.MilestoneType.HANDOVER_RECORDED,latest.occurredAt())),result);
        String json=JsonMapper.builder().build().writeValueAsString(result);for(String field:List.of(shipment.toString(),p1.toString(),p2.toString(),"PRIVATE-SITE","parcelIds","siteCode","tripId","movementId","position","POD","IN_TRANSIT","DELIVERED"))assertFalse(json.contains(field));
        verify(feed).forShipment(shipment,0,50);verify(feed).forShipment(shipment,50,50);verify(feed,never()).read(anyLong(),anyInt());verify(feed,never()).find(any());
        doReturn(new LinehaulOccurrences.Page(first,null)).when(feed).forShipment(shipment,0,50);
        assertEquals(first.getLast().occurredAt(),read().getFirst().occurredAt(),"A full terminal page is valid without lookahead");
        projection=new PublicLinehaulMilestones(source,feed,true);var movement=UUID.randomUUID();var trip=UUID.randomUUID();
        var types=List.of(LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED,LinehaulOccurrences.LifecycleType.DEPARTED,LinehaulOccurrences.LifecycleType.ARRIVED,LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED);
        var facts=new ArrayList<LinehaulOccurrences.LifecycleOccurrence>();
        for(int i=0;i<types.size();i++)facts.add(new LinehaulOccurrences.LifecycleOccurrence(UUID.randomUUID(),i+1,shipment,List.of(i==4?p2:p1),types.get(i),accepted.plusSeconds(i+1),"PRIVATE-SITE",trip,movement,
            i==0?LinehaulOccurrences.CauseKind.OUTBOUND_HANDOVER:i<3?LinehaulOccurrences.CauseKind.TRANSPORT_EVENT:LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT,i==0?movement:UUID.randomUUID()));
        when(feed.forShipmentLifecycle(shipment,0,50)).thenReturn(new LinehaulOccurrences.LifecyclePage(facts,null));
        var coarse=read();assertEquals(List.of(PublicShipmentTracking.MilestoneType.HANDOVER_RECORDED,PublicShipmentTracking.MilestoneType.DEPARTURE_RECORDED,PublicShipmentTracking.MilestoneType.ARRIVAL_RECORDED,PublicShipmentTracking.MilestoneType.RECEIVING_RECORDED),coarse.stream().map(PublicShipmentTracking.Milestone::type).toList());
        assertEquals(facts.getLast().occurredAt(),coarse.getLast().occurredAt());assertEquals(4,coarse.size(),"Latest genuine fact per type, not number of received Parcels");
        String publicJson=JsonMapper.builder().build().writeValueAsString(coarse);for(String secret:List.of(shipment.toString(),p1.toString(),p2.toString(),movement.toString(),trip.toString(),"PRIVATE-SITE","parcelIds","siteCode","causeId","position","IN_TRANSIT","DELIVERED"))assertFalse(publicJson.contains(secret));
        verify(feed).forShipmentLifecycle(shipment,0,50);verify(feed,never()).readLifecycle(anyLong(),anyInt());
    }
    @Test void malformedForeignDuplicateAndUnavailableSourceCannotPublishPartialOrInventedPublicProgress(){
        var event=event(1,p1,accepted.plusSeconds(1));
        for(var page:List.of(
            new LinehaulOccurrences.Page(List.of(new LinehaulOccurrences.Occurrence(event.id(),1,UUID.randomUUID(),event.parcelIds(),event.type(),event.occurredAt(),event.siteCode(),event.tripId(),event.movementId())),null),
            new LinehaulOccurrences.Page(List.of(event(1,UUID.randomUUID(),accepted)),null),new LinehaulOccurrences.Page(List.of(event,event),null),
            new LinehaulOccurrences.Page(List.of(event(1,p1,accepted.minusSeconds(1))),null),new LinehaulOccurrences.Page(List.of(event),1L))){
            when(feed.forShipment(shipment,0,50)).thenReturn(page);assertThrows(PublicShipmentTracking.Failure.class,this::read);
        }
        when(feed.forShipment(shipment,0,50)).thenThrow(new LinehaulOccurrences.Unavailable());assertThrows(PublicShipmentTracking.Failure.class,this::read);
        doReturn(new LinehaulOccurrences.Page(List.of(),null)).when(feed).forShipment(shipment,0,50);assertEquals(List.of(),read());
        projection=new PublicLinehaulMilestones(source,feed,true);UUID id=UUID.randomUUID(),trip=UUID.randomUUID(),movement=UUID.randomUUID();
        var receipt=new LinehaulOccurrences.LifecycleOccurrence(id,1,shipment,List.of(p1),LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,accepted.plusSeconds(2),"PRIVATE-SITE",trip,movement,LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT,UUID.randomUUID());
        for(var bad:List.of(
            new LinehaulOccurrences.LifecycleOccurrence(id,1,UUID.randomUUID(),receipt.parcelIds(),receipt.type(),receipt.occurredAt(),receipt.siteCode(),trip,movement,receipt.causeKind(),receipt.causeId()),
            new LinehaulOccurrences.LifecycleOccurrence(id,1,shipment,List.of(UUID.randomUUID()),receipt.type(),receipt.occurredAt(),receipt.siteCode(),trip,movement,receipt.causeKind(),receipt.causeId()),
            new LinehaulOccurrences.LifecycleOccurrence(id,1,shipment,receipt.parcelIds(),receipt.type(),receipt.occurredAt(),receipt.siteCode(),trip,movement,LinehaulOccurrences.CauseKind.OUTBOUND_HANDOVER,receipt.causeId()))){
            when(feed.forShipmentLifecycle(shipment,0,50)).thenReturn(new LinehaulOccurrences.LifecyclePage(List.of(bad),null));assertThrows(PublicShipmentTracking.Failure.class,this::read);
        }
        when(feed.forShipmentLifecycle(shipment,0,50)).thenReturn(new LinehaulOccurrences.LifecyclePage(List.of(receipt,receipt),null));assertThrows(PublicShipmentTracking.Failure.class,this::read);
        when(feed.forShipmentLifecycle(shipment,0,50)).thenThrow(new LinehaulOccurrences.Unavailable());assertThrows(PublicShipmentTracking.Failure.class,this::read);
    }
    @Test void exactReadOnlyPhysicalResourceIsMandatoryAndNoSnapshotIsolationIsSilentlyDowngraded(){
        assertThrows(PublicShipmentTracking.Failure.class,()->projection.read(new Object(),shipment,Set.of(p1),accepted));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);assertThrows(PublicShipmentTracking.Failure.class,this::read);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);tx.setReadOnly(false);assertThrows(PublicShipmentTracking.Failure.class,this::read);
        tx.setReadOnly(true);tx.execute(s->{assertThrows(PublicShipmentTracking.Failure.class,()->projection.read(new Object(),shipment,Set.of(p1),accepted));return null;});verifyNoInteractions(feed);
    }
}
