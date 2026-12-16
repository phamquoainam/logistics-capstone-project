package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.PickupRequestReads.PoolCursor;
import com.elogistic.backend.orders.api.PickupRequestReads.PoolArea;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/** Open work at one admitted Station. A row is never authority to assign a Courier. */
public interface PickupPoolReads {
    record Query(Ref station, LocalDate date, PoolCursor after, int limit) {
        public Query {
            Objects.requireNonNull(station);
            if (limit < 1 || limit > 25) throw new IllegalArgumentException();
        }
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
}
