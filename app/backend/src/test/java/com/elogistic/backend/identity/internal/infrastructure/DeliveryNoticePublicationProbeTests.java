package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryNoticePublicationProbeTests {
    private final JdbcDataSource source = new JdbcDataSource();
    private final CompletedDeliveryOccurrences events = mock(CompletedDeliveryOccurrences.class);
    private final DeliveryNoticePublicationProbe probe = new DeliveryNoticePublicationProbe(events);
    private final UUID shipment = UUID.randomUUID(), first = UUID.randomUUID(), last = UUID.randomUUID();
    private final JdbcTemplate jdbc;

    DeliveryNoticePublicationProbeTests() {
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA notification");
        jdbc.execute("CREATE SCHEMA orders");
        jdbc.execute("CREATE TABLE orders.delivery_attempt(shipment_id UUID, event_id UUID, source_position BIGINT, outcome VARCHAR)");
        jdbc.execute("""
            CREATE TABLE notification.shipment_notice(shipment_id UUID, source_event_id UUID,
              source_kind VARCHAR, notice_type VARCHAR, channel VARCHAR, state VARCHAR,
              attempts INT, published_at TIMESTAMP, read_at TIMESTAMP)
            """);
        jdbc.update("INSERT INTO orders.delivery_attempt VALUES(?,?,7,'DELIVERED'),(?,?,8,'DELIVERED')",
            shipment, first, shipment, last);
    }

    private void add(UUID event, String state) {
        jdbc.update("INSERT INTO notification.shipment_notice VALUES(?,?,'DELIVERY','DELIVERY_COMPLETED','IN_APP',?,1,CURRENT_TIMESTAMP,NULL)",
            shipment, event, state);
    }

    private void rejected(String marker) {
        var failure = assertThrows(AssertionError.class, () -> probe.verifyBeforeCustomer(jdbc, shipment));
        assertTrue(failure.getMessage().contains(marker));
        for (var id : List.of(shipment, first, last)) assertFalse(failure.getMessage().contains(id.toString()));
    }

    @Test void onlyOneUnreadFirstPublicationForTheFinalEventPasses() {
        rejected("total=0");
        add(first, "PUBLISHED");
        rejected("matched=0");
        jdbc.update("UPDATE notification.shipment_notice SET source_event_id=?", last);
        probe.verifyBeforeCustomer(jdbc, shipment);
        jdbc.update("UPDATE notification.shipment_notice SET read_at=CURRENT_TIMESTAMP");
        rejected("alreadyRead=1");
        jdbc.update("UPDATE notification.shipment_notice SET attempts=2,read_at=NULL");
        rejected("firstAttempt=0");
        jdbc.update("UPDATE notification.shipment_notice SET attempts=1");
        for (String state : List.of("QUEUED", "BLOCKED", "FAILED")) {
            jdbc.update("UPDATE notification.shipment_notice SET state=?", state);
            rejected(state.toLowerCase(java.util.Locale.ROOT) + "=1");
        }
        add(last, "PUBLISHED");
        rejected("total=2");
        verifyNoInteractions(events);
    }

    @Test void originalFeedAndTransactionOutcomesAreObservedWithoutRetry() {
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var empty = new CompletedDeliveryOccurrences.Page(List.of(), 0);
        when(events.read(0,10)).thenReturn(empty);
        when(events.find(first)).thenReturn(Optional.empty());
        when(events.find(last)).thenThrow(new CompletedDeliveryOccurrences.Unavailable());
        assertSame(empty, probe.read(0,10));
        tx.executeWithoutResult(s -> { probe.find(first); probe.find(first); });
        assertThrows(CompletedDeliveryOccurrences.Unavailable.class, () -> tx.execute(s -> probe.find(last)));
        rejected("polls=1 events=0 lookups=3 summaries=0 unavailable=1 committed=1 rolledBack=1 unknown=0 beforeCommit=1");
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            probe.find(first);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { throw new IllegalStateException(); }
            });
        }));
        rejected("committed=1 rolledBack=2 unknown=0 beforeCommit=2");
        verify(events).read(0,10);
        verify(events,times(3)).find(first);
        verify(events).find(last);
        verifyNoMoreInteractions(events);
    }
}
