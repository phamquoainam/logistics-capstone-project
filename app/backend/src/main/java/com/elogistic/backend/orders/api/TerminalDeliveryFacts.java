package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.Objects;
import java.util.HashSet;
import java.util.function.Function;

/** Owning terminal source. Read proofs confer no delivery or custody authority. */
public interface TerminalDeliveryFacts {
    record Source(UUID reference, long revision) {
        public Source { id(reference);if(revision<1)throw new IllegalArgumentException("TERMINAL_SOURCE_REVISION_REQUIRED"); }
    }
    enum State { NONE, DELIVERED }
    enum UnavailableReason { SOURCE_UNAVAILABLE, SOURCE_INCOMPLETE, OUTSIDE_POLICY_SCOPE }
    record Fact(StationParcelReads.Binding binding, State state, UUID attemptId, UUID eventId, Instant occurredAt) {
        public Fact {
            Objects.requireNonNull(binding);id(binding.parcelId());id(binding.shipmentId());Objects.requireNonNull(state);
            if(state==State.NONE){
                if(attemptId!=null||eventId!=null||occurredAt!=null)throw new IllegalArgumentException("TERMINAL_ABSENCE_METADATA_INVALID");
            }else{id(attemptId);id(eventId);Objects.requireNonNull(occurredAt);}
        }
    }
    record Snapshot(Source source, List<Fact> items) {
        public Snapshot {
            Objects.requireNonNull(source);items = List.copyOf(items);var parcels=new HashSet<UUID>();
            if(items.size()>50||items.stream().anyMatch(i->!parcels.add(i.binding().parcelId())))throw new IllegalArgumentException("TERMINAL_BINDINGS_INVALID");
        }
        public void requireExactRequest(List<StationParcelReads.Binding> bindings){
            if(!items.stream().map(Fact::binding).toList().equals(List.copyOf(bindings)))throw new IllegalArgumentException("TERMINAL_BINDINGS_INVALID");
        }
    }
    sealed interface Result permits Available, Unavailable {}
    record Available(Snapshot snapshot) implements Result {public Available{Objects.requireNonNull(snapshot);}}
    record Unavailable(UnavailableReason reason) implements Result {public Unavailable{Objects.requireNonNull(reason);}}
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
    private static void id(UUID value){
        if(value==null||value.equals(new UUID(0,0)))throw new IllegalArgumentException("TERMINAL_ID_REQUIRED");
    }
}
