package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** One current Native Courier within the caller's transaction. Return only after commit. */
public interface CourierPickupCommands {
    enum Reason { SENDER_ABSENT, GOODS_NOT_READY, HANDOVER_REFUSED, INACCESSIBLE }
    sealed interface Command permits Scan, Confirm, Fail {}
    record Scan(Binding expected, String barcode) implements Command {
        @Override public String toString() { return "Scan[redacted]"; }
    }
    record Confirm(boolean received, List<UUID> scanIds) implements Command {
        public Confirm { scanIds = List.copyOf(scanIds); }
    }
    record Fail(Reason reason) implements Command {}

    enum Kind { SCAN, COLLECT, FAIL }
    /** Private proof, actor, contact, barcode and attempt never leave Dispatch. */
    record CommandReceipt(UUID operationKey, UUID assignmentId, long assignmentVersion, Kind kind, Instant recordedAt,
                  UUID scanId, UUID parcelId, Reason reason) {
        public CommandReceipt {
            Objects.requireNonNull(operationKey);
            Objects.requireNonNull(assignmentId);
            Objects.requireNonNull(recordedAt);
            if (assignmentVersion < 1 || kind == null || (kind == Kind.SCAN) != (scanId != null)
                    || (kind == Kind.SCAN) != (parcelId != null) || (kind == Kind.FAIL) != (reason != null))
                throw new IllegalStateException("PICKUP_RESULT_INVALID");
        }
        public boolean matches(Command input) {
            return switch (input) {
                case Scan scan -> kind == Kind.SCAN && parcelId.equals(scan.expected().parcelId());
                case Confirm confirm -> kind == Kind.COLLECT && confirm.received();
                case Fail fail -> kind == Kind.FAIL && reason == fail.reason();
            };
        }
    }

    enum Code { PRECONDITION_STALE, IDEMPOTENCY_CONFLICT, STATE_CONFLICT }
    final class Rejected extends IllegalStateException {
        private final Code code;
        public Rejected(Code code) {
            super("PICKUP_" + code.name());
            this.code = code;
        }
        public Code code() { return code; }
    }

    CommandReceipt execute(CourierAccess access, Ref assignment, UUID key, Command command);
    /** Resolve by original key only. Never submit during lookup. */
    CommandReceipt lookup(CourierAccess access, UUID assignmentId, UUID key);
}
