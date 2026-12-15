package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Explicit source fixtures, not genuine Delivery/POD/public runtime acceptance. */
class PublicDeliveryMilestonesTests {
    final UUID shipment=UUID.randomUUID(),p1=UUID.randomUUID(),p2=UUID.randomUUID();final Instant accepted=Instant.parse("2026-12-06T01:00:00Z");
    final AtomicBoolean enabled=new AtomicBoolean(true);JdbcDataSource source;TransactionTemplate tx;CompletedDeliveryOccurrences events;
    PublicShipmentTracking.RetainedMilestones transport;PublicDeliveryMilestones projection;
    @BeforeEach void setup(){
        source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID());tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setReadOnly(true);tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        events=mock(CompletedDeliveryOccurrences.class);transport=(r,s,p,a)->List.of(new PublicShipmentTracking.Milestone(PublicShipmentTracking.MilestoneType.RECEIVING_RECORDED,accepted.plusSeconds(5)));
        projection=new PublicDeliveryMilestones(source,transport,()->events,enabled::get);
    }
    CompletedDeliveryOccurrences.Event event(long position,UUID parcel,Instant at){return new CompletedDeliveryOccurrences.Event(UUID.randomUUID(),position,UUID.randomUUID(),new StationParcelReads.Binding(parcel,shipment),new CourierDeliveryCompletions.Reference(UUID.randomUUID(),1),UUID.randomUUID(),UUID.randomUUID(),at);}
    List<PublicShipmentTracking.Milestone> read(){return tx.execute(s->projection.read(TransactionSynchronizationManager.getResource(source),shipment,Set.of(p1,p2),accepted));}
    @Test void onlyAllImmutableParcelsYieldOneCoarseDeliveryTimeWithoutPrivateMetadata(){
        var first=event(1,p1,accepted.plusSeconds(3));var last=event(2,p2,accepted.plusSeconds(2));
        when(events.forShipment(shipment,0,50)).thenReturn(new CompletedDeliveryOccurrences.Page(List.of(first,last),2));
        var result=read();assertEquals(2,result.size());assertEquals("DELIVERY_CONFIRMED",result.getLast().type().name());assertEquals(last.occurredAt(),result.getLast().occurredAt());assertEquals(result,read());
        var json=JsonMapper.builder().build().readTree(JsonMapper.builder().build().writeValueAsString(result));for(var m:json)assertEquals(Set.of("type","occurredAt"),m.propertyNames());
        for(String secret:List.of(shipment.toString(),p1.toString(),p2.toString(),first.id().toString(),last.courierId().toString(),"parcelIds","siteCode","podId","attemptId","position","price"))assertFalse(json.toString().contains(secret));
        verify(events,never()).read(anyLong(),anyInt());verify(events,never()).find(any());
    }
    @Test void partialAndEmptySourcesNeverConfirmWholeDelivery(){
        var first=event(1,p1,accepted.plusSeconds(3));when(events.forShipment(shipment,0,50)).thenReturn(new CompletedDeliveryOccurrences.Page(List.of(first),1));
        assertEquals(List.of(PublicShipmentTracking.MilestoneType.RECEIVING_RECORDED),read().stream().map(PublicShipmentTracking.Milestone::type).toList());
        doReturn(new CompletedDeliveryOccurrences.Page(List.of(),0)).when(events).forShipment(shipment,0,50);assertEquals(1,read().size());
    }
    @Test void wrongBindingDuplicatesUnavailableAndUntrustedTransportCannotInventDelivery(){
        var first=event(1,p1,accepted.plusSeconds(3));var foreign=new CompletedDeliveryOccurrences.Event(UUID.randomUUID(),2,UUID.randomUUID(),new StationParcelReads.Binding(p2,UUID.randomUUID()),first.assignment(),first.releaseMovementId(),first.courierId(),first.occurredAt());
        for(var page:List.of(new CompletedDeliveryOccurrences.Page(List.of(first,event(2,p1,first.occurredAt())),2),new CompletedDeliveryOccurrences.Page(List.of(first,foreign),2),new CompletedDeliveryOccurrences.Page(List.of(event(1,UUID.randomUUID(),first.occurredAt())),1),new CompletedDeliveryOccurrences.Page(List.of(event(1,p1,accepted.minusSeconds(1))),1),new CompletedDeliveryOccurrences.Page(List.of(first),9))){
            doReturn(page).when(events).forShipment(shipment,0,50);assertThrows(PublicShipmentTracking.Failure.class,this::read);
        }
        doThrow(new CompletedDeliveryOccurrences.Unavailable()).when(events).forShipment(shipment,0,50);assertThrows(PublicShipmentTracking.Failure.class,this::read);
        projection=new PublicDeliveryMilestones(source,(r,s,p,a)->List.of(new PublicShipmentTracking.Milestone(PublicShipmentTracking.MilestoneType.DELIVERY_CONFIRMED,accepted)),()->events,enabled::get);
        assertThrows(PublicShipmentTracking.Failure.class,this::read);
    }
    @Test void exactReadOnlyResourceThreadAndLiveActivationAreMandatory()throws Exception{
        assertThrows(PublicShipmentTracking.Failure.class,()->projection.read(new Object(),shipment,Set.of(p1,p2),accepted));
        tx.setReadOnly(false);assertThrows(PublicShipmentTracking.Failure.class,this::read);tx.setReadOnly(true);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);assertThrows(PublicShipmentTracking.Failure.class,this::read);tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.execute(s->{Object resource=TransactionSynchronizationManager.getResource(source);var failed=new AtomicReference<Throwable>();var other=new Thread(()->{try{projection.read(resource,shipment,Set.of(p1,p2),accepted);}catch(Throwable e){failed.set(e);}});other.start();try{other.join();}catch(InterruptedException e){throw new AssertionError(e);}assertInstanceOf(PublicShipmentTracking.Failure.class,failed.get());return null;});
        enabled.set(false);assertThrows(PublicShipmentTracking.Failure.class,this::read);enabled.set(true);
        when(events.forShipment(shipment,0,50)).thenAnswer(i->{enabled.set(false);return new CompletedDeliveryOccurrences.Page(List.of(),0);});assertThrows(PublicShipmentTracking.Failure.class,this::read);
    }
    @Test void indexedShipmentPaginationUsesAllParcelsAndNeverScansTheGlobalFeed(){
        var parcels=new HashSet<UUID>();var all=new ArrayList<CompletedDeliveryOccurrences.Event>();for(int n=1;n<=101;n++){UUID p=UUID.randomUUID();parcels.add(p);all.add(event(n,p,accepted.plusSeconds(n)));}
        when(events.forShipment(shipment,0,50)).thenReturn(new CompletedDeliveryOccurrences.Page(all.subList(0,50),50));when(events.forShipment(shipment,50,50)).thenReturn(new CompletedDeliveryOccurrences.Page(all.subList(50,100),100));when(events.forShipment(shipment,100,50)).thenReturn(new CompletedDeliveryOccurrences.Page(all.subList(100,101),101));
        var result=tx.execute(s->projection.read(TransactionSynchronizationManager.getResource(source),shipment,parcels,accepted));assertEquals(all.getLast().occurredAt(),result.getLast().occurredAt());assertEquals("DELIVERY_CONFIRMED",result.getLast().type().name());
        verify(events).forShipment(shipment,0,50);verify(events).forShipment(shipment,50,50);verify(events).forShipment(shipment,100,50);verify(events,never()).read(anyLong(),anyInt());
    }
}
