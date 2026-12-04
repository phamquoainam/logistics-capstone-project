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
    }
    @Test void exactReadOnlyPhysicalResourceIsMandatoryAndNoSnapshotIsolationIsSilentlyDowngraded(){
        assertThrows(PublicShipmentTracking.Failure.class,()->projection.read(new Object(),shipment,Set.of(p1),accepted));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);assertThrows(PublicShipmentTracking.Failure.class,this::read);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);tx.setReadOnly(false);assertThrows(PublicShipmentTracking.Failure.class,this::read);
        tx.setReadOnly(true);tx.execute(s->{assertThrows(PublicShipmentTracking.Failure.class,()->projection.read(new Object(),shipment,Set.of(p1),accepted));return null;});verifyNoInteractions(feed);
    }
}
