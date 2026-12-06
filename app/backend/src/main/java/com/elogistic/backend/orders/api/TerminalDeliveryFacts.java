package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Owning terminal source. Read proofs confer no delivery or custody authority. */
public interface TerminalDeliveryFacts {
    record Source(UUID reference, long revision) {}
    enum State { NONE, DELIVERED }
    enum UnavailableReason { SOURCE_UNAVAILABLE, SOURCE_INCOMPLETE, OUTSIDE_POLICY_SCOPE }
    record Fact(StationParcelReads.Binding binding, State state, UUID attemptId, UUID eventId, Instant occurredAt) {}
    record Snapshot(Source source, List<Fact> items) {
        public Snapshot { items = List.copyOf(items); }
    }
    sealed interface Result permits Available, Unavailable {}
    record Available(Snapshot snapshot) implements Result {}
    record Unavailable(UnavailableReason reason) implements Result {}
    interface View {
        Result result();
        void requireCurrent(Object resource);
    }
    /** Fresh receipt and complete set, valid only inside its original transaction. */
    interface BookingView {
        UUID shipmentId();
        UUID operationKey();
        List<StationParcelReads.Binding> bindings();
        void requireCurrent(Object resource);
    }
    <T> T read(StationParcelReads.Access access, List<StationParcelReads.Binding> bindings, Function<View, T> projection);
    void initializeFresh(UUID shipmentId, UUID operationKey, java.util.function.Consumer<BookingView> initialization);
}
