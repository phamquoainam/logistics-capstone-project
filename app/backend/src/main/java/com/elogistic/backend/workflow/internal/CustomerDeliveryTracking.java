package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.BusinessPreparations;
import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences;
import com.elogistic.backend.orders.api.PilotHandling;
import com.elogistic.backend.orders.api.ShippingDrafts;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Owning-source composition only; retained-source activation remains independently
 * default-off. It creates no lifecycle facts, notice, custody or authority. */
public final class CustomerDeliveryTracking {
    public record Milestone(UUID id, String type, Instant occurredAt, List<UUID> parcelIds) {
        public Milestone { parcelIds = List.copyOf(parcelIds); }
        @Override public String toString() { return "CustomerDeliveryMilestone[redacted]"; }
    }
    /** Anchor is the actual last committed Parcel event, never a fabricated
     * Shipment event or maximum wall-clock timestamp. */
    public record Completion(boolean complete, UUID anchorEventId, Instant occurredAt) {}
    public record Page(List<Milestone> events, UUID nextEventId, Completion completion) {
        public Page { events = List.copyOf(events); }
    }
    public static final class Unavailable extends RuntimeException {
        public Unavailable() { super("TRACKING_SOURCE_UNAVAILABLE"); }
    }
    public static final class InvalidCursor extends RuntimeException {
        public InvalidCursor() { super("TRACKING_CURSOR_INVALID"); }
    }
    private final DataSource source;
    private final PilotHandling handling;
    private final CompletedDeliveryOccurrences deliveries;
    private final boolean enabled;
    public CustomerDeliveryTracking(DataSource source, PilotHandling handling,
                                    CompletedDeliveryOccurrences deliveries, boolean enabled) {
        this.source = Objects.requireNonNull(source);
        this.handling = Objects.requireNonNull(handling);
        this.deliveries = Objects.requireNonNull(deliveries);
        this.enabled = enabled;
    }
    public Page personalAfter(ShippingDrafts.Access access, UUID shipment, UUID afterEvent, int limit) {
        return read(access::requireCurrent, () -> handling.self(access, shipment), shipment, afterEvent, limit);
    }
    public Page businessAfter(BusinessPreparations.Access access, UUID shipment, UUID afterEvent, int limit) {
        return read(access::requireCurrent, () -> handling.businessSelf(access, shipment), shipment, afterEvent, limit);
    }
    private record Physical(ConnectionHolder holder, Connection connection, Thread thread) {}
    private Physical physical() {
        if (!enabled || !TransactionSynchronizationManager.isActualTransactionActive()
            || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)) throw new Unavailable();
        try {
            Connection connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED) throw new Unavailable();
            return new Physical(holder, connection, Thread.currentThread());
        } catch (SQLException failure) { throw new Unavailable(); }
    }
    private void same(Physical original) {
        Physical current = physical();
        if (current.holder() != original.holder() || current.connection() != original.connection()
            || current.thread() != original.thread()) throw new Unavailable();
    }
    private record Scope(Set<UUID> parcels, Instant acceptedAt) {}
    private Scope scope(PilotHandling.Handling owned, UUID shipment) {
        if (owned == null || !shipment.equals(owned.shipmentId()) || owned.parcels().isEmpty()
            || owned.parcels().size() > 200) throw new Unavailable();
        var parcels = new HashSet<UUID>();
        for (var parcel : owned.parcels()) {
            if (parcel == null || !id(parcel.parcelId()) || !parcels.add(parcel.parcelId())) throw new Unavailable();
        }
        var accepted = owned.events().stream().filter(e -> "CARRIER_ACCEPTED_AT_STATION".equals(e.type())).toList();
        if (accepted.size() > 1 || !accepted.isEmpty() && accepted.getFirst().occurredAt() == null) throw new Unavailable();
        return new Scope(Set.copyOf(parcels), accepted.isEmpty() ? null : accepted.getFirst().occurredAt());
    }
    private static boolean id(UUID value) { return value != null && !value.equals(new UUID(0, 0)); }
    private void valid(CompletedDeliveryOccurrences.Event event, Scope scope, UUID shipment) {
        if (event == null || !shipment.equals(event.binding().shipmentId())
            || !scope.parcels().contains(event.binding().parcelId()) || scope.acceptedAt() == null
            || event.occurredAt().isBefore(scope.acceptedAt())) throw new Unavailable();
    }
    private Page read(Runnable current, Supplier<PilotHandling.Handling> owned, UUID shipment, UUID afterEvent, int limit) {
        current.run(); Physical resource = physical();
        if (!id(shipment) || limit < 1 || limit > 50) throw new IllegalArgumentException("TRACKING_QUERY_INVALID");
        if (afterEvent != null && !id(afterEvent)) throw new InvalidCursor();
        // Genuine owning Personal/Business reader denies foreign resources before
        // any event or cursor lookup, including all-Parcel completion summaries.
        Scope scope = scope(owned.get(), shipment); current.run(); same(resource);
        try {
            long after = 0;
            CompletedDeliveryOccurrences.Event cursor = null;
            if (afterEvent != null) {
                var found = deliveries.find(afterEvent); current.run(); same(resource);
                if (found == null) throw new Unavailable();
                if (found.isEmpty() || !afterEvent.equals(found.get().id())
                    || !shipment.equals(found.get().binding().shipmentId())) throw new InvalidCursor();
                cursor = found.get(); valid(cursor, scope, shipment); after = cursor.position();
            }
            var all = new ArrayList<CompletedDeliveryOccurrences.Event>();
            var eventIds = new HashSet<UUID>(); var parcels = new HashSet<UUID>();
            long position = 0;
            while (true) {
                // Only the indexed exact-Shipment source, never a global feed.
                var page = deliveries.forShipment(shipment, position, 50); current.run(); same(resource);
                if (page == null || page.items().size() > 50) throw new Unavailable();
                for (var event : page.items()) {
                    valid(event, scope, shipment);
                    if (event.position() <= position || !eventIds.add(event.id())
                        || !parcels.add(event.binding().parcelId())) throw new Unavailable();
                    position = event.position(); all.add(event);
                }
                if (page.nextPosition() != position || all.size() > scope.parcels().size()) throw new Unavailable();
                if (page.items().size() < 50) break;
            }
            if (cursor != null && !all.contains(cursor)) throw new Unavailable();
            var remaining = new ArrayList<CompletedDeliveryOccurrences.Event>();
            for (var event : all) if (event.position() > after) remaining.add(event);
            var selected = remaining.subList(0, Math.min(limit, remaining.size()));
            var projected = selected.stream().map(e -> new Milestone(e.id(), "DELIVERED", e.occurredAt(), List.of(e.binding().parcelId()))).toList();
            UUID next = remaining.size() > selected.size() ? selected.getLast().id() : null;
            boolean complete = parcels.equals(scope.parcels());
            var anchor = complete ? all.getLast() : null;
            var completion = new Completion(complete, anchor == null ? null : anchor.id(), anchor == null ? null : anchor.occurredAt());
            if (!scope.equals(scope(owned.get(), shipment))) throw new Unavailable(); current.run(); same(resource);
            return new Page(projected, next, completion);
        } catch (CompletedDeliveryOccurrences.Unavailable failure) { throw new Unavailable(); }
    }
}
