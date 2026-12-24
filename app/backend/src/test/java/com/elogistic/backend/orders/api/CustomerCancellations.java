package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.CustomerReturnRequests.Access;
import java.time.Instant;
import java.util.*;

/** Isolated pre-Intake commands. An absent receipt never permits automatic submission. */
public interface CustomerCancellations {
    final class NotVisible extends IllegalStateException {
        public NotVisible() { super("CANCEL_SOURCE_UNAVAILABLE"); }
    }

    final class Ineligible extends RuntimeException {
        public Ineligible(Throwable cause) { super("CANCEL_NOT_ELIGIBLE", cause); }
    }

    record Command(UUID shipment, List<UUID> parcels, UUID originalKey) {
        public Command {
            Objects.requireNonNull(shipment);
            Objects.requireNonNull(originalKey);
            parcels=ordered(parcels);
        }
        @Override public String toString() { return "Cancellation[redacted]"; }
    }

    record Receipt(UUID id, Instant recordedAt) {
        @Override public String toString() { return "CancellationReceipt[redacted]"; }
    }

    @FunctionalInterface
    interface StatusAccess {
        StatusIdentity requireCurrent(Object resource, UUID shipment, UUID bookedFacility);
    }

    /** Identity only; a null Facility callback is discovery, never authorization to disclose. */
    record StatusIdentity(UUID account, UUID session, UUID organization) {
        public StatusIdentity { Objects.requireNonNull(account); Objects.requireNonNull(session); }
        @Override public String toString() { return "CancellationStatusIdentity[redacted]"; }
    }

    record Status(String status, UUID id, Instant recordedAt) {
        public Status {
            if (!"CANCELLED".equals(status)) throw new IllegalArgumentException();
            Objects.requireNonNull(id);
            Objects.requireNonNull(recordedAt);
        }
    }

    default Optional<Status> status(StatusAccess access, UUID shipment) {
        throw new IllegalStateException("CANCEL_SOURCE_UNAVAILABLE");
    }

    static List<UUID> ordered(List<UUID> input) {
        var ids=List.copyOf(input);
        if (ids.isEmpty() || ids.size()!=new HashSet<>(ids).size())
            throw new IllegalStateException("CANCEL_SOURCE_UNAVAILABLE");
        return ids.stream().sorted(Comparator.comparing(UUID::toString)).toList();
    }

    Optional<Receipt> receipt(Access access, Command command);
    Receipt cancel(Access access, Command command);
}
