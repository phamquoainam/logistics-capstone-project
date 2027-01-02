package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Original receipt only. No current custody, address or task payload. */
public interface PickupAssignmentCommands {
    record Replacement(Ref previous, String reason, boolean revoke) {
        public Replacement(Ref previous, String reason) { this(previous, reason, false); }
        public Replacement {
            if (previous == null || previous.version() >= 9007199254740991L || reason == null
                    || reason.isBlank() || !reason.equals(reason.strip()) || reason.codePointCount(0, reason.length()) > 250
                    || reason.codePoints().anyMatch(c -> Character.isISOControl(c) || c >= 0xd800 && c <= 0xdfff))
                throw new IllegalArgumentException("PICKUP_REPLACEMENT_INVALID");
        }
        @Override public String toString() { return "Replacement[redacted]"; }
    }
    record Selection(Ref station, Ref request, UUID courierId, UUID operationKey, Replacement replacement) {
        public Selection(Ref station, Ref request, UUID courierId, UUID operationKey) {
            this(station,request,courierId,operationKey,null);
        }
        public Selection {
            Objects.requireNonNull(station);
            Objects.requireNonNull(request);
            if (courierId == null || operationKey == null || courierId.equals(new UUID(0, 0))
                    || operationKey.equals(new UUID(0, 0))) throw new IllegalArgumentException();
        }
    }
    record Receipt(Selection selection, Ref assignment, int parcelCount, Instant assignedAt) {
        public Receipt {
            if (selection == null || assignment == null || parcelCount < 1
                    || assignment.version() != (selection.replacement() == null ? 1 : selection.replacement().previous().version() + 1)
                    || selection.replacement() != null && selection.replacement().revoke()
                        != selection.replacement().previous().id().equals(assignment.id())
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
