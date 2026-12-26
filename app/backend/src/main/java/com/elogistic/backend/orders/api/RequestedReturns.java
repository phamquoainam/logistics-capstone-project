package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import java.util.List;
import java.util.UUID;
import java.util.Optional;
import java.util.function.Function;

/** Metadata for a locked request only. No approval, recipient disclosure or change of holder. */
public interface RequestedReturns {
    record Item(UUID parcel, Revision designation) {
        @Override public String toString() { return "ReturnItem[redacted]"; }
    }
    record Selection(Revision action, UUID shipment, UUID station, List<Item> items) {
        public Selection { items = List.copyOf(items); }
        @Override public String toString() { return "RequestedReturn[redacted]"; }
    }
    /** The issuer locks the OPS session and exact ORDER_RETURN_DECIDE duty first.
     * It must retain independent checks until transaction completion. */
    interface Access {
        UUID requireDecider(Object physical, Revision action);
    }
    interface View {
        Selection requireCurrent(Object physical);
    }
    <T> T withRequest(Access access, Revision action, Function<View,T> work);
    /** Immutable request Station for an independently authorized receipt lookup.
     * This does not reopen the request or weaken withRequest's writer guard. */
    default UUID receiptStation(Access access,Revision action) {
        throw new IllegalStateException("RETURN_REQUEST_UNAVAILABLE");
    }
    /** Current case-authorized state for screen reload; never returns the original command key. */
    default Optional<ReturnApprovals.Receipt> currentApproval(Access access,Revision action) {
        throw new IllegalStateException("RETURN_REQUEST_UNAVAILABLE");
    }
}
