package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.*;
import java.time.Instant;
import java.util.*;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Consumer contract fixtures, not genuine completion/Identity/Native acceptance. */
class CustomerDeliveryTrackingTests {
    UUID shipment = UUID.randomUUID(), p1 = UUID.randomUUID(), p2 = UUID.randomUUID();
    Instant accepted = Instant.parse("2026-12-06T01:00:00Z");
    JdbcDataSource ds; TransactionTemplate tx; PilotHandling handling;
    ShippingDrafts.Access personal; BusinessPreparations.Access business;
    Feed feed; CustomerDeliveryTracking tracking; boolean current;
    List<UUID> owned;
    final class Feed implements CompletedDeliveryOccurrences {
        List<Event> events = new ArrayList<>(); int calls, finds; Runnable onRead = () -> {};
        public Page read(long after, int limit) { throw new AssertionError("NO_GLOBAL_SCAN"); }
        public Optional<Event> find(UUID id) { finds++; onRead.run(); return events.stream().filter(e -> e.id().equals(id)).findFirst(); }
        public Page forShipment(UUID id, long after, int limit) {
            assertEquals(shipment, id); assertEquals(50, limit); calls++; onRead.run();
            var page = events.stream().filter(e -> e.position() > after).limit(limit).toList();
            return new Page(page, page.isEmpty() ? after : page.getLast().position());
        }
    }
    @BeforeEach void setup() {
        ds = new JdbcDataSource(); ds.setURL("jdbc:h2:mem:" + UUID.randomUUID());
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds)); tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        handling = mock(PilotHandling.class); feed = new Feed(); current = true; owned = List.of(p1, p2);
        personal = mock(ShippingDrafts.Access.class); business = mock(BusinessPreparations.Access.class);
        doAnswer(i -> { requireCurrent(); return null; }).when(personal).requireCurrent();
        doAnswer(i -> { requireCurrent(); return null; }).when(business).requireCurrent();
        when(handling.self(personal, shipment)).thenAnswer(i -> base());
        when(handling.businessSelf(business, shipment)).thenAnswer(i -> base());
        tracking = new CustomerDeliveryTracking(ds, handling, feed, true);
    }
    void requireCurrent() { if (!current) throw new SecurityException("CURRENT_SCOPE_REQUIRED"); }
    PilotHandling.Handling base() {
        return new PilotHandling.Handling(shipment, "AT_STATION", 1,
            owned.stream().map(id -> new PilotHandling.ParcelState(id, 1, "PRIVATE-BARCODE", "AT_STATION")).toList(),
            List.of(new PilotHandling.Event(UUID.randomUUID(), "CARRIER_ACCEPTED_AT_STATION", "PRIVATE-SITE", accepted, "LOCAL_TEST")), true, true);
    }
    CompletedDeliveryOccurrences.Event event(UUID parcel, long position, Instant time) {
        return new CompletedDeliveryOccurrences.Event(UUID.randomUUID(), position, UUID.randomUUID(),
            new StationParcelReads.Binding(parcel, shipment), new CourierDeliveryCompletions.Reference(UUID.randomUUID(), 1), UUID.randomUUID(), UUID.randomUUID(), time);
    }
    CustomerDeliveryTracking.Page read() { return tx.execute(s -> tracking.personalAfter(personal, shipment, null, 50)); }
    @Test void partialIsNotWholeShipmentAndFinalAnchorUsesCommitOrderIncludingClockSkew() {
        var first = event(p1, 7, accepted.plusSeconds(30)); feed.events.add(first);
        var partial = read(); assertFalse(partial.completion().complete()); assertNull(partial.completion().anchorEventId());
        var last = event(p2, 8, accepted.plusSeconds(10)); feed.events.add(last);
        var complete = read(); assertTrue(complete.completion().complete()); assertEquals(last.id(), complete.completion().anchorEventId());
        assertEquals(last.occurredAt(), complete.completion().occurredAt());
        assertEquals(List.of(first.id(), last.id()), complete.events().stream().map(CustomerDeliveryTracking.Milestone::id).toList());
    }
    @Test void personalBusinessWireContainsOnlyAuthorizedMilestonesAndReloadIsStable() throws Exception {
        feed.events.add(event(p1, 1, accepted)); feed.events.add(event(p2, 2, accepted));
        var page = read(); assertEquals(page, read()); assertEquals(page, tx.execute(s -> tracking.businessAfter(business, shipment, null, 50)));
        var mapper = JsonMapper.builder().build(); String raw = mapper.writeValueAsString(page);
        assertEquals(Set.of("id", "type", "occurredAt", "parcelIds"), mapper.readTree(raw).get("events").get(0).propertyNames());
        for (String prohibited : List.of("PRIVATE", "sourcePosition", "courierId", "assignmentId", "releaseMovementId", "attemptId", "podId", "serverObjectId", "price")) assertFalse(raw.contains(prohibited));
        verify(personal, never()).meaningfulAction();
    }
    @Test void wrongOwnerAndForeignMerchantDenyBeforeAnySourceOrCursorLookup() {
        when(handling.self(personal, shipment)).thenThrow(new SecurityException("FOREIGN_OWNER"));
        when(handling.businessSelf(business, shipment)).thenThrow(new SecurityException("FOREIGN_MERCHANT"));
        assertThrows(SecurityException.class, () -> tx.execute(s -> tracking.personalAfter(personal, shipment, UUID.randomUUID(), 2)));
        assertThrows(SecurityException.class, () -> tx.execute(s -> tracking.businessAfter(business, shipment, UUID.randomUUID(), 2)));
        assertEquals(0, feed.calls); assertEquals(0, feed.finds);
    }
    @Test void missingDisabledOrRevokedSourceCannotReturnSuccessfulEmptyProjection() {
        feed.onRead = () -> { throw new CompletedDeliveryOccurrences.Unavailable(); };
        assertThrows(CustomerDeliveryTracking.Unavailable.class, this::read);
        feed.onRead = () -> current = false;
        assertThrows(SecurityException.class, this::read);
        current = true; var disabled = new CustomerDeliveryTracking(ds, handling, feed, false);
        assertThrows(CustomerDeliveryTracking.Unavailable.class, () -> tx.execute(s -> disabled.personalAfter(personal, shipment, null, 50)));
    }
    @Test void foreignOrDuplicateParcelAndEventFactsFailClosed() {
        var good = event(p1, 1, accepted);
        for (var invalid : List.of(List.of(event(UUID.randomUUID(), 1, accepted)), List.of(good, event(p1, 2, accepted)), List.of(good, good), List.of(event(p1, 1, accepted.minusSeconds(1))))) {
            feed.events = new ArrayList<>(invalid); assertThrows(CustomerDeliveryTracking.Unavailable.class, this::read);
        }
    }
    @Test void cursorUsesOwnRetainedEventAndNeverExposesGlobalPosition() {
        var first = event(p1, 10, accepted); var second = event(p2, 40, accepted); feed.events.addAll(List.of(first, second));
        var page = tx.execute(s -> tracking.personalAfter(personal, shipment, null, 1)); assertEquals(first.id(), page.nextEventId());
        var next = tx.execute(s -> tracking.personalAfter(personal, shipment, page.nextEventId(), 1)); assertEquals(second.id(), next.events().getFirst().id()); assertNull(next.nextEventId());
        assertThrows(CustomerDeliveryTracking.InvalidCursor.class, () -> tx.execute(s -> tracking.personalAfter(personal, shipment, UUID.randomUUID(), 1)));
        assertThrows(CustomerDeliveryTracking.InvalidCursor.class, () -> tx.execute(s -> tracking.personalAfter(personal, shipment, new UUID(0, 0), 1)));
    }
    @Test void originalReadCommittedTransactionAndUnchangedOwningScopeAreMandatory() {
        assertThrows(CustomerDeliveryTracking.Unavailable.class, () -> tracking.personalAfter(personal, shipment, null, 50));
        var repeatable = new TransactionTemplate(new DataSourceTransactionManager(ds)); repeatable.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(CustomerDeliveryTracking.Unavailable.class, () -> repeatable.execute(s -> tracking.personalAfter(personal, shipment, null, 50)));
        feed.onRead = () -> owned = List.of(p1);
        assertThrows(CustomerDeliveryTracking.Unavailable.class, this::read);
    }
    @Test void allParcelSummaryUsesBoundedIndexedPagesAndNoReadMutation() {
        var ids = new ArrayList<UUID>(); for (int i = 1; i <= 101; i++) { var parcel = UUID.randomUUID(); ids.add(parcel); feed.events.add(event(parcel, i, accepted)); }
        owned = List.copyOf(ids); var page = read(); assertTrue(page.completion().complete()); assertEquals(50, page.events().size()); assertEquals(3, feed.calls); assertEquals(0, feed.finds);
        assertEquals(feed.events.getLast().id(), page.completion().anchorEventId()); verify(personal, never()).meaningfulAction();
    }
}
