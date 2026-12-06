package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Owning terminal predicates only; neither a Delivery/POD writer nor public disclosure. */
public interface TerminalDeliveryReads {
    String SCHEMA = "ORDERS_TERMINAL_DELIVERY_1";

    record Policy(String reference, String version) {
        public Policy {
            if (reference == null || reference.isBlank() || version == null || version.isBlank())
                throw new IllegalArgumentException("TERMINAL_POLICY_REQUIRED");
        }
    }

    /** Global source and policy attestation is required even for an empty request. */
    record Source(UUID reference, long revision, Policy policy) {
        public Source {
            id(reference); Objects.requireNonNull(policy);
            if (revision < 1) throw new IllegalArgumentException("TERMINAL_SOURCE_REVISION_REQUIRED");
        }
    }

    record Delivered(UUID attemptId, UUID eventId, Instant occurredAt) {
        public Delivered { id(attemptId); id(eventId); Objects.requireNonNull(occurredAt); }
    }

    sealed interface Observation permits Present, None {}
    record Present(Delivered value) implements Observation {
        public Present { Objects.requireNonNull(value); }
    }
    /** Only an authoritative, current, complete owning source may establish absence. */
    record None() implements Observation {}

    record Item(StationParcelReads.Binding binding, Observation terminalDelivery) {
        public Item { validBinding(binding); Objects.requireNonNull(terminalDelivery); }
    }

    record Snapshot(String schemaVersion, Source source, List<Item> items) {
        public Snapshot {
            if (!SCHEMA.equals(schemaVersion)) throw new IllegalArgumentException("TERMINAL_SCHEMA_INVALID");
            Objects.requireNonNull(source); items = List.copyOf(items);
            var parcels = new HashSet<UUID>();
            if (items.size() > 50 || items.stream().anyMatch(i -> !parcels.add(i.binding().parcelId())))
                throw new IllegalArgumentException("TERMINAL_BINDINGS_INVALID");
        }
        public void requireExactRequest(List<StationParcelReads.Binding> bindings) {
            var requested = List.copyOf(bindings);
            if (!items.stream().map(Item::binding).toList().equals(requested))
                throw new IllegalArgumentException("TERMINAL_BINDINGS_INVALID");
        }
    }

    enum UnavailableReason {
        SOURCE_UNAVAILABLE, SOURCE_INCOMPLETE, SOURCE_STALE,
        POLICY_UNAVAILABLE, POLICY_INCOMPATIBLE, OUTSIDE_POLICY_SCOPE
    }
    sealed interface Result permits Available, Unavailable {}
    record Available(Snapshot snapshot) implements Result {
        public Available { Objects.requireNonNull(snapshot); }
    }
    record Unavailable(UnavailableReason reason) implements Result {
        public Unavailable { Objects.requireNonNull(reason); }
    }
    interface View {
        Result result();
        void requireCurrent(Object physicalTransactionResource);
        void requireBinding(StationParcelReads.Binding binding);
    }

    /**
     * Same issued current-held Operations access, thread, connection and writable
     * READ_COMMITTED transaction. Both empty-source and exact item checks are
     * owning evidence, never bean presence, missing-row NONE or a write capability.
     * The public View expires after the callback; private owning source/policy
     * checks remain registered through commit without retaining an expired Access.
     */
    <T> T read(StationParcelReads.Access access, List<StationParcelReads.Binding> exactBindings,
               Function<View, T> projection);

    private static void validBinding(StationParcelReads.Binding binding) {
        Objects.requireNonNull(binding); id(binding.parcelId()); id(binding.shipmentId());
    }
    private static void id(UUID value) {
        if (value == null || value.equals(new UUID(0, 0)))
            throw new IllegalArgumentException("TERMINAL_ID_REQUIRED");
    }
}
