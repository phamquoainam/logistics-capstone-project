package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Current Ops source for accepted routing amendments; context alone grants no movement or approval. */
public interface LinehaulReroutes {
    interface OpsAccess {
        UUID accountId(); UUID sessionId(); long securityVersion(); UUID requestId();
        void requireCurrent(Object physicalTransactionResource);
    }
    record Policy(long version,String profile,int maxContinuationLinks,int maxParcels,Instant expiresAt) {}
    record Basis(UUID reportId,long tripVersion,UUID assignmentId,long assignmentVersion,String kind,
                 Instant reportedAt,UUID routeRevisionId) {}
    enum HolderKind { SITE, COURIER }
    record Cargo(UUID parcelId,UUID shipmentId,long custodyVersion,HolderKind holderKind,
                 String siteCode,UUID courierId,UUID movementId) {}
    record OriginalFinal(UUID shipmentId,UUID finalSiteId,long finalSiteVersion,
                         List<StationNetworkRoutes.Route> originalContinuation) {
        public OriginalFinal { originalContinuation=List.copyOf(originalContinuation); }
    }
    /** Trip.route is the immutable original leg; effectiveRoute is the explicit current projection.
     * Cargo is current Dispatch custody, never historical S1 handling or delivery eligibility. */
    record Context(String schemaVersion,LinehaulPlanning.Trip trip,LinehaulEffectiveRoute effectiveRoute,
                   Policy policy,Basis basis,List<Cargo> cargo,String cargoRevision,List<UUID> visitedSiteIds,
                   List<OriginalFinal> originalFinals) {
        public Context { cargo=List.copyOf(cargo);visitedSiteIds=List.copyOf(visitedSiteIds);originalFinals=List.copyOf(originalFinals); }
    }
    /** Issued only inside the actual synchronous native source call, with private checks through commit.
     * Data, actor IDs, historical receipts and caller-authored callbacks cannot issue this proof. */
    interface TripView {
        Context context();
        void requireCurrent(Object physicalTransactionResource);
        void requireParcel(UUID parcelId,UUID shipmentId);
        void requireSite(UUID siteId);
    }
    <T>T context(OpsAccess access,UUID siteId,UUID tripId,UUID reportId,Function<TripView,T> projection);
    enum Code { VALIDATION_FAILED,SESSION_INVALID,AUTHORITY_REQUIRED,RESOURCE_NOT_FOUND,STATE_CONFLICT,
        IDEMPOTENCY_CONFLICT,ROUTE_STALE,PRECONDITION_STALE,TRANSFER_UNAVAILABLE }
    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code){super(code.name());this.code=code;}
        public Code code(){return code;}
    }
}
