package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Dispatch-owned immutable decisions. Call only inside the live issued Inventory callback. */
public interface StationSorting {
    /** Server-derived binding from the live, approved Orders decision; never an HTTP facts DTO.
     * V102 keeps this sidecar private and independently validates current duty/source/route. */
    record ReturnPlan(com.elogistic.backend.orders.api.ReturnRoutingReads.Selection selected,
                      List<com.elogistic.backend.orders.api.ReturnRoutingReads.Handback> handbacks) {
        public ReturnPlan {
            java.util.Objects.requireNonNull(selected);
            handbacks=List.copyOf(handbacks).stream().sorted(java.util.Comparator.comparing(
                    row->row.parcel().parcelId().toString())).toList();
            if(selected.authorization().version()!=2 || !selected.parcels().equals(
                    handbacks.stream().map(com.elogistic.backend.orders.api.ReturnRoutingReads.Handback::parcel).toList()))
                throw new IllegalArgumentException("RETURN_PLAN_SET_REQUIRED");
        }
        @Override public String toString(){return "ReturnPlan[redacted]";}
    }
    interface Access {
        UUID accountId();
        UUID sessionId();
        long securityVersion();
        UUID requestId();
        void requireCurrent(Object physicalTransactionResource);
        void requireHeld(UUID parcelId, UUID shipmentId);
        /** Optional isolated Return path. Issuer checks the selected decision, exact committed
         * handbacks and original actor through commit. Normal forward operations keep null. */
        default ReturnPlan returnPlan(Object physicalTransactionResource) { return null; }
    }
    record RouteReference(UUID destinationSiteId, UUID linkId, long linkVersion,
                          long originSiteVersion, long destinationSiteVersion) {}
    record Command(UUID parcelId, long handlingVersion, RouteReference route,
                   long expectedDecisionVersion, String reason) {}
    /** Immutable source metadata from the owning Coverage port, never submitted by HTTP. */
    record CoverageWindow(UUID coverageId,long publishedVersion,Instant effectiveFrom,Instant effectiveTo) {}
    /** Immutable Orders facts plus current Coverage/Network validation, resolved by workflow. */
    record Facts(UUID parcelId, UUID shipmentId, long handlingVersion, String bookingDatasetVersion,
                 String dropOffCode, StationNetworkRoutes.Route route,CoverageWindow coverage) {}
    record Decision(UUID id, UUID parcelId, UUID shipmentId, UUID siteId, long version,
                    long handlingVersion, String bookingDatasetVersion, String dropOffCode,
                    StationNetworkRoutes.Route route, UUID actorId, Instant decidedAt,
                    String reason, String provenance) {}
    record State(Decision decision, boolean allocated, boolean canWrite) {}
    /** Current-site decision only; baseline preserves the global Parcel counter
     * without exposing another site's decision actor/reason. */
    record LegState(Decision decision,boolean allocated,boolean canWrite,long expectedDecisionVersion) {}
    record History(List<Decision> items, Long nextBeforeVersion) {
        public History { items=List.copyOf(items); }
    }
    record Receipt(UUID operationId, UUID targetId, long committedVersion,
                   String outcome, boolean replayed) {}
    record Result(Decision decision, Receipt receipt) {}
    State current(Access access, UUID siteId, UUID parcelId);
    default LegState currentLeg(Access access,UUID siteId,UUID parcelId){throw new Failure(Code.SORTING_UNAVAILABLE);}
    History history(Access access, UUID siteId, UUID parcelId, Long beforeVersion, int limit);
    /** Resolve fresh canonical facts only when the original command has not already committed. */
    Result confirm(Access access, UUID siteId, UUID operationKey, Command command, Supplier<Facts> facts);
    Result recover(Access access, UUID siteId, UUID originalKey);
    enum Code {
        VALIDATION_FAILED, AUTHORITY_REQUIRED, RESOURCE_NOT_FOUND, SESSION_INVALID,
        PRECONDITION_STALE, IDEMPOTENCY_CONFLICT, STATE_CONFLICT, ROUTE_STALE,
        ROUTE_UNAVAILABLE, SORTING_UNAVAILABLE
    }
    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) { super(code.name()); this.code=code; }
        public Code code() { return code; }
    }
}
