package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Initial assignment and original receipt only. No current custody, address or task payload. */
public interface PickupAssignmentCommands {
    record Selection(Ref station, Ref request, UUID courierId, UUID operationKey) {
        public Selection {
            Objects.requireNonNull(station);
            Objects.requireNonNull(request);
            if (courierId == null || operationKey == null || courierId.equals(new UUID(0, 0))
                    || operationKey.equals(new UUID(0, 0))) throw new IllegalArgumentException();
        }
    }
    record Receipt(Selection selection, Ref assignment, int parcelCount, Instant assignedAt) {
        public Receipt {
            if (selection == null || assignment == null || assignment.version() != 1 || parcelCount < 1
                    || assignedAt == null) throw new IllegalStateException("PICKUP_ASSIGNMENT_UNAVAILABLE");
        }
    }

    enum Code { PRECONDITION_STALE, STATE_CONFLICT, IDEMPOTENCY_CONFLICT, RESOURCE_NOT_FOUND }
    final class Rejected extends RuntimeException {
        private final Code code;
        public Rejected(Code code) { super(code.name()); this.code = code; }
        public Code code() { return code; }
    }

    Receipt assign(PickupDispatcher access, Selection target);
    Receipt lookup(PickupDispatcher access, Selection target);
}
