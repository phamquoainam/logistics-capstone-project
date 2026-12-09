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
    record Selection(UUID shipmentId,List<StationNetworkRoutes.LinkReference> links){public Selection{links=List.copyOf(links);}}
    /** Exact original intent only. Source/currentness/actor/request metadata are never HTTP claims. */
    record Command(UUID tripId,UUID reportId,long expectedVersion,UUID assignmentId,long assignmentVersion,
                   UUID manifestId,long manifestVersion,UUID sealId,long routeVersion,UUID routeRevisionId,
                   String cargoRevision,String reason,List<Selection> selections){public Command{selections=List.copyOf(selections);}}
    /** Metadata snapshots from owning public sources, assembled inside the genuine pre-write callback. */
    record ParcelSource(UUID parcelId,UUID shipmentId,String serviceCode,String datasetVersion,String originCode,
                        String destinationCode,String classification,String dropOffCode,UUID restrictionSource,
                        long restrictionRevision,String policyReference,String policyVersion,String restriction,
                        String hold,String cancellation,String returnDisposition) {}
    record ShipmentSource(UUID shipmentId,List<UUID> parcelIds,OriginalFinal originalFinal,StationNetworkRoutes.ReroutePath alternate){public ShipmentSource{parcelIds=List.copyOf(parcelIds);}}
    record Preparation(long policyVersion,String cargoRevision,StationNetworkRoutes.Route effectiveLeg,
                       List<ShipmentSource> shipments,List<ParcelSource> parcels){public Preparation{shipments=List.copyOf(shipments);parcels=List.copyOf(parcels);}}
    record Revision(UUID id,UUID tripId,long tripVersion,long routeVersion,UUID previousRevisionId,UUID basisReportId,Instant approvedAt,Policy policy) {}
    /** Ops-only immutable receipt. Courier projects only effectiveRoute, never this reason/command. */
    record Result(Command command,LinehaulPlanning.Trip trip,LinehaulEffectiveRoute effectiveRoute,
                  Revision revision,LinehaulPlanning.Receipt receipt) {}
    record History(List<Result> items,Long nextRouteVersion){public History{items=List.copyOf(items);}}
    interface RecordedView {
        Result result();void requireCurrent(Object physicalTransactionResource);void requireRecorded(UUID parcelId,UUID shipmentId);
    }
    default <T>T approve(OpsAccess access,UUID site,UUID originalKey,Command command,
                         Function<TripView,Preparation> source,Function<RecordedView,T> work){throw new Failure(Code.TRANSFER_UNAVAILABLE);}
    default <T>T recover(OpsAccess access,UUID site,UUID originalKey,Function<RecordedView,T> work){throw new Failure(Code.TRANSFER_UNAVAILABLE);}
    default History history(OpsAccess access,UUID site,UUID trip,long afterRouteVersion,int limit){throw new Failure(Code.TRANSFER_UNAVAILABLE);}
    enum Code { VALIDATION_FAILED,SESSION_INVALID,AUTHORITY_REQUIRED,RESOURCE_NOT_FOUND,STATE_CONFLICT,
        IDEMPOTENCY_CONFLICT,ROUTE_STALE,PRECONDITION_STALE,TRANSFER_UNAVAILABLE }
    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code){super(code.name());this.code=code;}
        public Code code(){return code;}
    }
}
