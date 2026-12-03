package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Station Draft/Seal only. A sealed result is a handoff fact, never a departure. */
public interface StationManifest {
    interface Access extends StationSorting.Access {}
    record Selection(UUID parcelId,UUID decisionId,long decisionVersion,long handlingVersion) {}
    record Item(UUID parcelId,UUID shipmentId,UUID decisionId,long decisionVersion,long handlingVersion) {}
    record Seal(UUID id,UUID operationId,UUID actorId,Instant sealedAt,long manifestVersion) {}
    record Snapshot(UUID id,String code,UUID siteId,long version,String state,StationNetworkRoutes.Route route,
                    List<Item> items,UUID createdBy,Instant createdAt,UUID updatedBy,Instant updatedAt,Seal seal,String provenance) {
        public Snapshot {items=List.copyOf(items);}
    }
    record View(Snapshot manifest,boolean canWrite,boolean canSeal) {}
    record Summary(UUID id,String code,long version,String state,StationNetworkRoutes.Route route,int itemCount,
                   Instant createdAt,Instant updatedAt) {}
    record Page(UUID siteId,List<Summary> items,long total,UUID nextAfter,boolean canWrite,boolean canSeal) {public Page {items=List.copyOf(items);}}
    record Routes(List<StationNetworkRoutes.Route> items,UUID nextAfter) {public Routes {items=List.copyOf(items);}}
    record Eligible(List<Item> items,long total,UUID nextAfter) {public Eligible {items=List.copyOf(items);}}
    /** Every operation uses this closed canonical shape; CREATE has no manifestId and version0. */
    record Command(UUID manifestId,long expectedVersion,StationSorting.RouteReference route,List<Selection> items) {
        public Command {items=List.copyOf(items);}
    }
    /** Resolved using only live owning public ports within the original physical transaction. */
    record Facts(StationNetworkRoutes.Route route,StationSorting.CoverageWindow coverage,List<StationSorting.Facts> items) {public Facts {items=List.copyOf(items);}}
    record Receipt(UUID operationId,UUID targetId,String operation,long committedVersion,String outcome,boolean replayed) {}
    record Result(Snapshot manifest,Receipt receipt) {}
    Page list(Access access,UUID siteId,String code,String state,UUID linkId,UUID destinationSiteId,UUID after,int limit);
    View detail(Access access,UUID siteId,UUID manifestId);
    Routes routes(Access access,UUID siteId,UUID after,int limit);
    /** READ requires Manifest read; command metadata uses that command's explicit write/seal permission. */
    StationNetworkRoutes.Route route(Access access,UUID siteId,StationSorting.RouteReference reference,String operation);
    Eligible eligible(Access access,UUID siteId,StationSorting.RouteReference route,UUID editableManifestId,UUID parcelId,UUID after,int limit);
    Result command(Access access,UUID siteId,UUID originalKey,String operation,Command command,Supplier<Facts> facts);
    Result recover(Access access,UUID siteId,UUID originalKey);
    enum Code {VALIDATION_FAILED,AUTHORITY_REQUIRED,SESSION_INVALID,RESOURCE_NOT_FOUND,PRECONDITION_STALE,
        IDEMPOTENCY_CONFLICT,STATE_CONFLICT,ROUTE_STALE,MANIFEST_UNAVAILABLE}
    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code){super(code.name());this.code=code;}
        public Code code(){return code;}
    }
}
