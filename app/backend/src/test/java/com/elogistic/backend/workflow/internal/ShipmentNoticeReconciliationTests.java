package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.notifications.api.ShipmentNotices;
import com.elogistic.backend.orders.api.*;
import java.time.*;
import java.util.*;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real local transaction lifecycle, explicit retained-source/effect fixtures. */
class ShipmentNoticeReconciliationTests {
    final UUID id=UUID.randomUUID();final List<Long> reads=new ArrayList<>();
    final LinehaulOccurrences feed=mock(LinehaulOccurrences.class);final RetainedShipmentNotices effect=mock(RetainedShipmentNotices.class);
    DataSourceTransactionManager manager;ShipmentNoticeReconciliation worker;LinehaulOccurrences.Occurrence event;int committed;
    @BeforeEach void setup(){
        var source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID());manager=new DataSourceTransactionManager(source);
        event=new LinehaulOccurrences.Occurrence(id,7,UUID.randomUUID(),List.of(UUID.randomUUID()),LinehaulOccurrences.Type.HANDOVER_CONFIRMED,Instant.now(),"ORIGIN",UUID.randomUUID(),UUID.randomUUID());
        worker=new ShipmentNoticeReconciliation(manager,feed,effect,Clock.fixed(Instant.parse("2026-12-04T01:00:00Z"),ZoneOffset.UTC));
        when(feed.read(anyLong(),eq(10))).thenAnswer(i->{assertTrue(TransactionSynchronizationManager.isActualTransactionActive());long after=i.getArgument(0);reads.add(after);return new LinehaulOccurrences.Page(after==0?List.of(event):List.of(),null);});
        when(effect.process(id)).thenAnswer(i->{assertEquals(TransactionDefinition.ISOLATION_READ_COMMITTED,TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());return ShipmentNotices.Outcome.PUBLISHED;});
    }
    @Test void aBeforeCommitFailureCannotAdvanceTheCursorAndTheSameRetainedEventIsRetried(){
        boolean[] reject={true};
        doAnswer(i->{TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            public void beforeCommit(boolean readOnly){if(reject[0])throw new IllegalStateException("LATE_IDENTITY_RECHECK");}
            public void afterCommit(){committed++;}
        });return ShipmentNotices.Outcome.PUBLISHED;}).when(effect).process(id);
        assertThrows(IllegalStateException.class,worker::runBatch);assertEquals(0,committed);
        reject[0]=false;worker.runBatch();assertEquals(1,committed);assertEquals(List.of(0L,0L),reads);
        worker.runBatch();assertEquals(7L,reads.getLast());verify(effect,times(2)).process(id);
    }
    @Test void restartReplaysFromRetainedZeroAndPollingContinuesWithoutLookahead(){
        worker.runBatch();worker.runBatch();assertEquals(List.of(0L,7L),reads);
        var restart=new ShipmentNoticeReconciliation(manager,feed,effect,Clock.systemUTC());restart.runBatch();assertEquals(0L,reads.getLast());verify(effect,times(2)).process(id);
        // Durable inbox dedup is the storage contract, never an in-memory ID cache.
        restart.runBatch();assertEquals(7L,reads.getLast());
        var terminal=java.util.stream.LongStream.rangeClosed(1,10).mapToObj(n->new LinehaulOccurrences.Occurrence(UUID.randomUUID(),n,event.shipmentId(),event.parcelIds(),event.type(),event.occurredAt(),event.siteCode(),event.tripId(),UUID.randomUUID())).toList();
        doAnswer(i->{reads.add(0L);return new LinehaulOccurrences.Page(terminal,null);}).when(feed).read(0,10);
        doAnswer(i->{reads.add(10L);return new LinehaulOccurrences.Page(List.of(),null);}).when(feed).read(10,10);
        doReturn(ShipmentNotices.Outcome.NO_WORK).when(effect).process(any());
        var full=new ShipmentNoticeReconciliation(manager,feed,effect,Clock.systemUTC());full.runBatch();full.runBatch();assertEquals(10L,reads.getLast());
        var lifecycleReads=new ArrayList<Long>();
        var received=new LinehaulOccurrences.LifecycleOccurrence(id,70,event.shipmentId(),event.parcelIds(),LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,
            event.occurredAt(),event.siteCode(),event.tripId(),event.movementId(),LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT,UUID.randomUUID());
        when(feed.readLifecycle(anyLong(),eq(10))).thenAnswer(i->{long after=i.getArgument(0);lifecycleReads.add(after);return new LinehaulOccurrences.LifecyclePage(after==0?List.of(received):List.of(),null);});
        var lifecycle=new ShipmentNoticeReconciliation(manager,feed,effect,Clock.systemUTC(),true);lifecycle.runBatch();lifecycle.runBatch();
        assertEquals(List.of(0L,70L),lifecycleReads);
        new ShipmentNoticeReconciliation(manager,feed,effect,Clock.systemUTC(),true).runBatch();assertEquals(0L,lifecycleReads.getLast());
    }
    @Test void malformedFeedAndCallerOwnedTransactionCannotAcknowledgeOrPublishAnything(){
        when(feed.read(anyLong(),eq(10))).thenReturn(new LinehaulOccurrences.Page(List.of(event,event),null));
        assertThrows(IllegalStateException.class,worker::runBatch);verifyNoInteractions(effect);
        var outer=new TransactionTemplate(manager);outer.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        outer.execute(s->{assertThrows(IllegalStateException.class,worker::runBatch);return null;});verifyNoInteractions(effect);
    }

    @Test void deliveryCursorCommitsIndependentlyAndRestartsAtZeroWithoutLosingTheOriginalEvent(){
        var delivery=mock(CompletedDeliveryOccurrences.class);var cursors=new ArrayList<Long>();
        var delivered=new CompletedDeliveryOccurrences.Event(UUID.randomUUID(),41,UUID.randomUUID(),new StationParcelReads.Binding(UUID.randomUUID(),event.shipmentId()),
            new CourierDeliveryCompletions.Reference(UUID.randomUUID(),1),UUID.randomUUID(),UUID.randomUUID(),event.occurredAt());
        when(delivery.read(anyLong(),eq(10))).thenAnswer(i->{long after=i.getArgument(0);cursors.add(after);return new CompletedDeliveryOccurrences.Page(after==0?List.of(delivered):List.of(),after==0?41:after);});
        boolean[] reject={true};doAnswer(i->{TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            public void beforeCommit(boolean ro){if(reject[0])throw new IllegalStateException("DELIVERY_LATE_IDENTITY_REVOKED");}
            public void afterCommit(){committed++;}
        });return ShipmentNotices.Outcome.PUBLISHED;}).when(effect).processDelivery(delivered.id());
        var actual=new ShipmentNoticeReconciliation(manager,feed,effect,Clock.systemUTC(),false,()->delivery);
        assertThrows(IllegalStateException.class,actual::runDeliveryBatch);assertEquals(0,committed);
        reject[0]=false;actual.runDeliveryBatch();assertEquals(1,committed);assertEquals(List.of(0L,0L),cursors);
        actual.runDeliveryBatch();assertEquals(41,cursors.getLast());
        new ShipmentNoticeReconciliation(manager,feed,effect,Clock.systemUTC(),false,()->delivery).runDeliveryBatch();assertEquals(0,cursors.getLast());
        verify(effect,times(3)).processDelivery(delivered.id());verify(effect,never()).process(any());
    }
    @Test void deliveryFeedValidationAndDispatchOutageCannotAcknowledgeOrSuppressTheOtherNamespace(){
        var delivery=mock(CompletedDeliveryOccurrences.class);when(delivery.read(0,10)).thenReturn(new CompletedDeliveryOccurrences.Page(List.of(),0));
        var actual=new ShipmentNoticeReconciliation(manager,feed,effect,Clock.systemUTC(),false,()->delivery);
        doThrow(new LinehaulOccurrences.Unavailable()).when(feed).read(0,10);actual.reconcile();verify(delivery).read(0,10);verifyNoInteractions(effect);
        doReturn(new CompletedDeliveryOccurrences.Page(List.of(),9)).when(delivery).read(0,10);
        assertThrows(IllegalStateException.class,actual::runDeliveryBatch);verifyNoInteractions(effect);
        var outer=new TransactionTemplate(manager);outer.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        outer.executeWithoutResult(s->assertThrows(IllegalStateException.class,actual::runDeliveryBatch));
    }
}
