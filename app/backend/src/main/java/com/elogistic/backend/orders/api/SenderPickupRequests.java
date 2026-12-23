package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.PickupRequestReads.*;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Sender access only. No assignment, packing, custody or Shipment cancellation authority. */
public interface SenderPickupRequests {
    record Sender(UUID actor, UUID organization, UUID facility, Booking booking) {
        public Sender {
            Objects.requireNonNull(actor);
            Objects.requireNonNull(booking);
            if (organization == null && facility != null) throw new IllegalArgumentException();
        }
        @Override public String toString() { return "PickupSender[redacted]"; }
    }

    enum Operation { CANCEL, RESCHEDULE }
    record Command(UUID key, long expected, Operation operation, Ref slot) {
        public Command {
            if (key == null || key.equals(new UUID(0,0)) || expected < 1 || expected == Long.MAX_VALUE
                    || operation == null || (operation == Operation.RESCHEDULE) != (slot != null))
                throw new IllegalArgumentException("PICKUP_CHANGE_INVALID");
        }
        @Override public String toString() { return "PickupCommand[redacted]"; }
    }
    record Receipt(long version, Operation operation, Instant recordedAt) {}
    record Locked(Current original, Current latest, boolean cancelled, BookedRoute route, Instant recordedAt) {}

    interface Access {
        void requireSender(Object resource, Sender sender);
        void lock(Object resource, UUID requestId);
        void requireLocked(Object resource, UUID requestId);
    }

    interface Change extends Access {
        /** Check current IAM, never-assigned history and, for rescheduling, the current receiving decision. */
        Snapshot authorize(Object resource, Locked state, Command command);
    }

    Locked current(Sender sender, Access access);
    Receipt change(Sender sender, Change access, Command command);
}
