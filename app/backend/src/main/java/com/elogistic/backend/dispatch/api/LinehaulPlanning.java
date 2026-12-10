package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Accepted LOCAL/TEST planning only. Assignment is never custody or transport proof. */
public interface LinehaulPlanning {
    interface OpsAccess extends StationManifest.Access {}
    interface CourierAccess extends CourierSites.Access {
        UUID sessionId(); long securityVersion(); UUID requestId();
    }
    record Seal(UUID id,long manifestVersion,Instant sealedAt) {}
    record Assignment(UUID id,long version,UUID driverId,String driverDisplayName) {}
    record Item(UUID parcelId,UUID shipmentId,String barcode) {}
    record Trip(UUID id,String code,long version,String state,UUID manifestId,long manifestVersion,Seal seal,
                StationNetworkRoutes.Route route,Assignment assignment,List<Item> items,Instant createdAt,Instant updatedAt,String provenance) {
        public Trip { items=List.copyOf(items); }
        public Trip labels(List<Item> labelled) { return new Trip(id,code,version,state,manifestId,manifestVersion,seal,route,assignment,labelled,createdAt,updatedAt,provenance); }
    }
    record Summary(UUID id,String code,long version,String state,UUID manifestId,long manifestVersion,
                   StationNetworkRoutes.Route route,Assignment assignment,Instant createdAt,Instant updatedAt,UUID sealId,int itemCount) {}
    record Page(UUID siteId,List<Summary> items,long total,UUID nextAfter,boolean canPrepare) {public Page{items=List.copyOf(items);}}
    record CourierPage(List<Summary> items,long total,UUID nextAfter) {public CourierPage{items=List.copyOf(items);}}
    /** Explicit current routing. The nested Trip/Summary route stays the immutable original leg. */
    record RoutedTrip(String schemaVersion,Trip trip,LinehaulEffectiveRoute effectiveRoute) {}
    record RoutedSummary(Summary trip,LinehaulEffectiveRoute effectiveRoute) {}
    record RoutedPage(String schemaVersion,List<RoutedSummary> items,long total,UUID nextAfter) {
        public RoutedPage { items=List.copyOf(items); }
    }
    /** Live current assignment/exact-set and causal-holder proof, never present Site custody. */
    interface RoutedTripView {
        RoutedTrip routedTrip();
        void requireCurrent(Object physicalTransactionResource);
        void requireExpected(UUID parcelId,UUID shipmentId);
    }
    default RoutedPage courierRoutedList(CourierAccess access,UUID after,int limit){throw new Failure(Code.TRANSFER_UNAVAILABLE);}
    default <T>T courierRoutedDetail(CourierAccess access,UUID trip,Function<RoutedTripView,T> work){throw new Failure(Code.TRANSFER_UNAVAILABLE);}
    record Eligible(UUID id,String code,long version,StationNetworkRoutes.Route route,Seal seal,int itemCount) {}
    record EligiblePage(UUID siteId,List<Eligible> items,long total,UUID nextAfter) {public EligiblePage{items=List.copyOf(items);}}
    record Driver(UUID accountId,String displayName,String eligibilityRevision) {}
    record Drivers(List<Driver> items,long total,UUID nextAfter) {public Drivers{items=List.copyOf(items);}}
    /** Internal closed input. HTTP never accepts expectedVersion, actor, route, coverage or Parcel facts in a body. */
    record Command(UUID tripId,long expectedVersion,UUID manifestId,long manifestVersion,UUID sealId,UUID driverId) {}
    record Receipt(UUID operationId,UUID targetId,String operation,long committedVersion,String outcome,boolean replayed) {}
    record Result(Trip trip,Receipt receipt) {}
    /** Issued only during a genuine native Courier callback on its exact physical connection. */
    interface TripView {
        Trip trip(); void requireCurrent(Object physicalTransactionResource); void requireHeld(UUID parcelId,UUID shipmentId);
    }
    /** Pre-write REASSIGN facts issued only inside the original native command.
     * Closes before mutation; recorded proof and owner SQL retain post-write checks. */
    interface ReassignmentView {
        Trip trip();
        void requireCurrent(Object physicalTransactionResource);
    }
    default <T>T reassignWithSource(OpsAccess access,UUID site,UUID key,Command input,
        Function<ReassignmentView,StationSorting.CoverageWindow> coverage,Function<RecordedView,T> work){throw new Failure(Code.TRANSFER_UNAVAILABLE);}
    /** Live own original-key receipt proof, independent of present possession. */
    interface RecordedView {
        Result result();
        void requireCurrent(Object physicalTransactionResource);
        void requireRecorded(UUID parcelId,UUID shipmentId);
    }
    default <T>T command(OpsAccess access,UUID site,UUID key,String operation,Command input,
        Function<StationNetworkRoutes.Route,StationSorting.CoverageWindow> coverage,Function<RecordedView,T> work){throw new Failure(Code.TRANSFER_UNAVAILABLE);}
    default <T>T recover(OpsAccess access,UUID site,UUID key,Function<RecordedView,T> work){throw new Failure(Code.TRANSFER_UNAVAILABLE);}
    Page list(OpsAccess access,UUID site,String code,UUID driver,UUID after,int limit);
    Trip detail(OpsAccess access,UUID site,UUID trip);
    EligiblePage eligible(OpsAccess access,UUID site,UUID after,int limit);
    Drivers drivers(OpsAccess access,UUID site,UUID manifest,UUID after,int limit);
    Result command(OpsAccess access,UUID site,UUID key,String operation,Command input,Function<StationNetworkRoutes.Route,StationSorting.CoverageWindow> coverage);
    Result recover(OpsAccess access,UUID site,UUID originalKey);
    CourierPage courierList(CourierAccess access,UUID after,int limit);
    <T>T courierDetail(CourierAccess access,UUID trip,Function<TripView,T> work);
    enum Code {VALIDATION_FAILED,SESSION_INVALID,AUTHORITY_REQUIRED,RESOURCE_NOT_FOUND,STATE_CONFLICT,
        IDEMPOTENCY_CONFLICT,ROUTE_STALE,PRECONDITION_STALE,TRANSFER_UNAVAILABLE}
    final class Failure extends RuntimeException {
        private final Code code;public Failure(Code code){super(code.name());this.code=code;}public Code code(){return code;}
    }
}
