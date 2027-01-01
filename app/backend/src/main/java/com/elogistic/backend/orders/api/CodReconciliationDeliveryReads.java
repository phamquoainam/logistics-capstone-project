package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable;

/** Retained V74 evidence for one collected V91 obligation. Never a Courier operation or a POD download. */
public interface CodReconciliationDeliveryReads {
    /** Issued by the owning Finance workflow, bound to its original R24 resource and current receipt. */
    @FunctionalInterface
    interface Access {
        Collection requireCurrent(Object resource);
    }

    record Item(UUID parcel, UUID attempt, UUID pod) {
        public Item { check(parcel); check(attempt); check(pod); }
        @Override public String toString() { return "CodItem[redacted]"; }
    }

    record Collection(UUID organization, UUID shipment, UUID obligation, UUID receipt, UUID group,
                      UUID courier, Instant collectedAt, List<Item> items, UUID personalAccount) {
        public Collection(UUID organization, UUID shipment, UUID obligation, UUID receipt, UUID group,
                      UUID courier, Instant collectedAt, List<Item> items) {
            this(organization,shipment,obligation,receipt,group,courier,collectedAt,items,null);
        }
        public Collection {
            check(organization); check(shipment); check(obligation); check(receipt); check(group); check(courier);
            if (collectedAt == null || items == null || items.isEmpty()) throw new Unavailable();
            items = List.copyOf(items);
            var parcels = new HashSet<UUID>();
            var attempts = new HashSet<UUID>();
            var pods = new HashSet<UUID>();
            for (var item : items) {
                if (!parcels.add(item.parcel()) || !attempts.add(item.attempt()) || !pods.add(item.pod()))
                    throw new Unavailable();
            }
        }
        @Override public String toString() { return "CodCollection[redacted]"; }
    }

    record Timing(UUID parcel, Instant deliveredAt, Instant deliveryRecordedAt, Instant terminalRecordedAt,
                  Instant podAcceptedAt, Instant podRecordedAt) {
        public Timing {
            check(parcel);
            if (deliveredAt == null || deliveryRecordedAt == null || terminalRecordedAt == null
                    || podAcceptedAt == null || podRecordedAt == null || podAcceptedAt.isAfter(deliveredAt)
                    || deliveryRecordedAt.isBefore(deliveredAt) || terminalRecordedAt.isBefore(deliveredAt)
                    || podRecordedAt.isBefore(podAcceptedAt)) throw new Unavailable();
        }
        @Override public String toString() { return "CodDeliveryTiming[redacted]"; }
    }

    /** Returns the complete booked set or throws Unavailable. Missing evidence never proves absence. */
    List<Timing> requireCollected(Access access);

    record Pending(UUID organization, UUID shipment, UUID obligation, UUID quote, UUID bookingKey, UUID personalAccount) {
        public Pending(UUID organization, UUID shipment, UUID obligation, UUID quote, UUID bookingKey) {
            this(organization,shipment,obligation,quote,bookingKey,null);
        }
        public Pending { check(organization); check(shipment); check(obligation); check(quote); check(bookingKey); }
        @Override public String toString() { return "CodPending[redacted]"; }
    }

    interface Cancellations { java.util.Set<UUID> cancelled(Object resource, java.util.Set<UUID> shipments); }
    interface PendingAccess { Pending requireCurrent(Object resource); }
    interface PendingReads { List<UUID> requirePending(PendingAccess access); }

    private static void check(UUID id) {
        if (id == null || id.equals(new UUID(0,0))) throw new Unavailable();
    }
}
