package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read-only V96.1 projection. A caller cannot infer assignment authorization from this list. */
public interface CashierShiftDirectory {
    interface Access {
        void requireManager(Object resource, UUID stationId);
    }

    record Row(Reference shift, Reference assignment, UUID cashierId, Instant start, Instant end,
               String action, String reason, Instant recordedAt, boolean replaceable) {
        @Override public String toString() { return "ShiftRow[redacted]"; }
    }

    record Page(List<Row> rows, Optional<UUID> nextAfter) {
        public Page { rows = List.copyOf(rows); }
        @Override public String toString() { return "ShiftPage[redacted]"; }
    }

    Page list(Access access, UUID station, Optional<UUID> after);
    List<Row> history(Access access, UUID station, Reference current);
}
