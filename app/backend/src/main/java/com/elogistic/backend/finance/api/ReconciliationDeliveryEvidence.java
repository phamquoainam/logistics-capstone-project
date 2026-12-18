package com.elogistic.backend.finance.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Internal port. The workflow may relay only the receipt just verified in Finance's original transaction. */
@FunctionalInterface
public interface ReconciliationDeliveryEvidence {
    record Item(UUID parcel, UUID attempt, UUID pod) {
        @Override public String toString() { return "CollectionItem[redacted]"; }
    }
    record Receipt(UUID organization, UUID shipment, UUID obligation, UUID collection, UUID group,
                   UUID courier, Instant collectedAt, List<Item> items) {
        public Receipt { items = List.copyOf(items); }
        @Override public String toString() { return "CollectionReceipt[redacted]"; }
    }
    record Time(UUID parcel, Instant deliveredAt, Instant deliveryRecordedAt, Instant podAcceptedAt,
                Instant podRecordedAt) {
        @Override public String toString() { return "DeliveryTime[redacted]"; }
    }

    record Pending(UUID organization, UUID shipment, UUID obligation, UUID quote, UUID bookingKey) {
        @Override public String toString() { return "PendingObligation[redacted]"; }
    }
    interface PendingAccess { Pending requireCurrent(Object resource); }
    interface PendingReads { List<UUID> requirePending(PendingAccess access); }

    interface Access { Receipt requireCurrent(Object resource); }

    List<Time> verify(Access access);
}
