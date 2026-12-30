package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.PickupRequestReads.PoolCursor;
import com.elogistic.backend.orders.api.PickupRequestReads.PoolArea;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Open work at one admitted Station. A row is never authority to assign a Courier. */
public interface PickupPoolReads {
    record Query(Ref station, LocalDate date, PoolCursor after, int limit, UUID requestId) {
        public Query(Ref station, LocalDate date, PoolCursor after, int limit) {
            this(station, date, after, limit, null);
        }
        public Query {
            Objects.requireNonNull(station);
            if (limit < 1 || limit > 25 || requestId != null && (after != null || requestId.equals(new UUID(0,0))))
                throw new IllegalArgumentException();
        }
        @Override public String toString() { return "PickupPoolQuery[redacted]"; }
    }

    record Row(Ref request, Slot slot, int parcelCount, PoolArea area) {
        public Row {
            Objects.requireNonNull(request);
            Objects.requireNonNull(slot);
            Objects.requireNonNull(area);
            if (parcelCount < 1) throw new IllegalArgumentException();
        }
    }

    /** A filtered window may be empty with a continuation. Only null means exhausted. */
    record Page(Ref station, List<Row> items, PoolCursor next) {
        public Page {
            Objects.requireNonNull(station);
            items = List.copyOf(items);
        }
    }

    Page list(PickupDispatcher dispatcher, Query query);

    /** Overdue requests are unassigned but no longer in the assignable pool. */
    record Summary(long open, long due, long overdue) {}
    default Summary summary(PickupDispatcher dispatcher, Ref station) {
        throw new IllegalStateException("PICKUP_POOL_UNAVAILABLE");
    }

    record Recovery(UUID consentId, UUID requestId, long requestVersion, java.time.Instant start,
                    java.time.Instant end, String zone) {}

    default List<Recovery> recoveries(PickupDispatcher dispatcher, Ref station) {
        throw new IllegalStateException("PICKUP_RECOVERY_UNAVAILABLE");
    }

    default Recovery confirm(PickupDispatcher dispatcher, Ref station, UUID consent, UUID key) {
        throw new IllegalStateException("PICKUP_RECOVERY_UNAVAILABLE");
    }

    record Candidates(Ref station, Ref request, UUID after, int limit, Ref previous) {
        public Candidates(Ref station, Ref request, UUID after, int limit) {
            this(station, request, after, limit, null);
        }
        public Candidates {
            Objects.requireNonNull(station);
            Objects.requireNonNull(request);
            if (limit < 1 || limit > 25 || new UUID(0, 0).equals(after)) throw new IllegalArgumentException();
        }
    }

    record Courier(UUID id, String displayName) {
        public Courier {
            if (id == null || id.equals(new UUID(0, 0)) || displayName == null || displayName.isBlank()
                    || !displayName.equals(displayName.strip()) || displayName.codePoints().anyMatch(Character::isISOControl))
                throw new IllegalStateException("PICKUP_CANDIDATES_UNAVAILABLE");
        }
        @Override public String toString() { return "PickupCourier[redacted]"; }
    }

    record Options(Ref station, Ref request, List<Courier> items, UUID nextAfter, UUID recommendedCourierId) {
        public Options(Ref station, Ref request, List<Courier> items, UUID nextAfter) {
            this(station, request, items, nextAfter, null);
        }
        public Options {
            Objects.requireNonNull(station);
            Objects.requireNonNull(request);
            items = List.copyOf(items);
        }
        @Override public String toString() { return "PickupOptions[redacted]"; }
    }

    default Options candidates(PickupDispatcher dispatcher, Candidates query) {
        throw new IllegalStateException("PICKUP_CANDIDATES_UNAVAILABLE");
    }
}
