package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Current assignment and terminal-delivery facts; this port grants no write authority. */
public interface CurrentDeliveryFacts {
    String SCHEMA = "CURRENT_DELIVERY_FACTS_1";

    enum UnavailableReason {
        SOURCE_UNAVAILABLE, SOURCE_INCOMPLETE, SOURCE_STALE, OUTSIDE_POLICY_SCOPE, UNSUPPORTED_FACT
    }

    record Source(UUID reference, long revision) {
        public Source {
            requireId(reference, "DELIVERY_FACT_SOURCE_REQUIRED");
            if (revision < 1) throw new IllegalArgumentException("DELIVERY_FACT_REVISION_REQUIRED");
        }
    }

    record ActiveAssignment(UUID id, UUID courierId, UUID siteId, long version) {
        public ActiveAssignment {
            requireId(id, "DELIVERY_ASSIGNMENT_REQUIRED");
            requireId(courierId, "DELIVERY_COURIER_REQUIRED");
            requireId(siteId, "DELIVERY_ASSIGNMENT_SITE_REQUIRED");
            if (version < 1) throw new IllegalArgumentException("DELIVERY_ASSIGNMENT_VERSION_REQUIRED");
        }
    }

    record Delivered(UUID attemptId, UUID eventId, Instant occurredAt) {
        public Delivered {
            requireId(attemptId, "DELIVERY_ATTEMPT_REQUIRED");
            requireId(eventId, "DELIVERY_EVENT_REQUIRED");
            Objects.requireNonNull(occurredAt, "DELIVERY_EVENT_TIME_REQUIRED");
        }
    }

    sealed interface Observation<T> permits Present, None {}

    record Present<T>(T value) implements Observation<T> {
        public Present {
            Objects.requireNonNull(value);
        }
    }

    record None<T>() implements Observation<T> {}

    record ParcelFact(
        StationParcelReads.Binding binding,
        Observation<ActiveAssignment> assignment,
        Observation<Delivered> terminalDelivery
    ) {
        public ParcelFact {
            Objects.requireNonNull(binding);
            requireId(binding.parcelId(), "DELIVERY_FACT_PARCEL_REQUIRED");
            requireId(binding.shipmentId(), "DELIVERY_FACT_SHIPMENT_REQUIRED");
            Objects.requireNonNull(assignment);
            Objects.requireNonNull(terminalDelivery);
        }
    }

    record Snapshot(
        String schemaVersion,
        UUID siteId,
        Source assignmentSource,
        Source terminalDeliverySource,
        List<ParcelFact> items
    ) {
        public Snapshot {
            if (!SCHEMA.equals(schemaVersion)) {
                throw new IllegalArgumentException("DELIVERY_FACT_SCHEMA_INVALID");
            }
            requireId(siteId, "DELIVERY_FACT_SITE_REQUIRED");
            Objects.requireNonNull(assignmentSource);
            Objects.requireNonNull(terminalDeliverySource);
            items = List.copyOf(items);
            if (items.size() > 50
                || new HashSet<>(items.stream().map(item -> item.binding().parcelId()).toList()).size() != items.size()) {
                throw new IllegalArgumentException("DELIVERY_FACT_BINDINGS_INVALID");
            }
        }

        public void requireExactRequest(UUID requestedSiteId, List<StationParcelReads.Binding> exactBindings) {
            requireId(requestedSiteId, "DELIVERY_FACT_SITE_REQUIRED");
            var requested = List.copyOf(exactBindings);
            if (!siteId.equals(requestedSiteId)
                || !items.stream().map(ParcelFact::binding).toList().equals(requested)) {
                throw new IllegalArgumentException("DELIVERY_FACT_BINDINGS_INVALID");
            }
        }
    }

    sealed interface Result permits Available, Unavailable {}

    record Available(Snapshot snapshot) implements Result {
        public Available {
            Objects.requireNonNull(snapshot);
        }
    }

    record Unavailable(UnavailableReason reason) implements Result {
        public Unavailable {
            Objects.requireNonNull(reason);
        }
    }

    interface View {
        Result result();
        void requireCurrent(Object physicalTransactionResource);
        void requireBinding(StationParcelReads.Binding binding);
    }

    /**
     * The provider must attest both sources even for an empty binding list and
     * return exactly the requested bindings in input order. It must keep the
     * view bound to the issued access and same live transaction.
     */
    <T> T read(
        DestinationDeliveryFacts.Access access,
        UUID siteId,
        List<StationParcelReads.Binding> exactBindings,
        Function<View, T> projection
    );

    private static void requireId(UUID id, String error) {
        if (id == null || id.equals(new UUID(0, 0))) throw new IllegalArgumentException(error);
    }
}
