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

    static List<UUID> ordered(List<UUID> input) {
        var ids=List.copyOf(input);
        if (ids.isEmpty() || ids.size()!=new HashSet<>(ids).size())
            throw new IllegalStateException("CANCEL_SOURCE_UNAVAILABLE");
        return ids.stream().sorted(Comparator.comparing(UUID::toString)).toList();
    }

    Optional<Receipt> receipt(Access access, Command command);
    Receipt cancel(Access access, Command command);
}
