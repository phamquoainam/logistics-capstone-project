package com.elogistic.backend.dispatch.api;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Read-only decision. No snapshot, cursor or eligible row authorizes a later write. */
public interface DestinationDeliveryEligibility {
    String SCHEMA = "DESTINATION_DELIVERY_ELIGIBILITY_1";
    enum Status { ELIGIBLE, INELIGIBLE, UNKNOWN }
    enum Reason {
        NOT_RECEIVED(true), INTERMEDIATE_SITE(true), WRONG_DESTINATION(true), ROUTE_MISMATCH(true),
        OPEN_DISCREPANCY(true), ACTIVE_RESTRICTION(true), ACTIVE_HOLD(true),
        EFFECTIVE_CANCELLATION(true), BLOCKING_PENDING_CANCELLATION(true), ACTIVE_RETURN(true),
        ACTIVE_ASSIGNMENT(true), TERMINAL_DELIVERY(true),
        PHYSICAL_SOURCE_INCOMPLETE(false), BOOKED_ROUTE_UNAVAILABLE(false), BOOKED_ROUTE_INCOMPLETE(false),
        RESTRICTION_SOURCE_INCOMPLETE(false), RESTRICTION_POLICY_INCOMPATIBLE(false),
        RESTRICTION_SOURCE_STALE(false), RESTRICTION_OUTSIDE_POLICY_SCOPE(false);
        private final boolean blocking;
        Reason(boolean blocking) { this.blocking = blocking; }
        public boolean blocking() { return blocking; }
    }
    record BookedRoute(String serviceCode, String datasetVersion, String destinationAreaCode) {}
    record Item(UUID parcelId, UUID shipmentId, String barcode, long custodyVersion,
                BookedRoute route, Status status, List<Reason> reasons) {
        public Item {
            Objects.requireNonNull(parcelId); Objects.requireNonNull(shipmentId);
            Objects.requireNonNull(barcode); Objects.requireNonNull(status);
            reasons = List.copyOf(reasons);
        }
    }
    record Page(String schemaVersion, DestinationDeliveryFacts.Site site, List<Item> items,
                long totalHeld, UUID nextAfter) {
        public Page {
            if (!SCHEMA.equals(schemaVersion)) throw new IllegalArgumentException("ELIGIBILITY_SCHEMA_INVALID");
            Objects.requireNonNull(site); items = List.copyOf(items);
        }
    }
    record Detail(String schemaVersion, DestinationDeliveryFacts.Site site, Item item) {
        public Detail {
            if (!SCHEMA.equals(schemaVersion)) throw new IllegalArgumentException("ELIGIBILITY_SCHEMA_INVALID");
            Objects.requireNonNull(site); Objects.requireNonNull(item);
        }
    }
    Page list(DestinationDeliveryFacts.Access access, UUID site, UUID parcel, UUID after, int limit);
    Detail detail(DestinationDeliveryFacts.Access access, UUID site, UUID parcel);
}
