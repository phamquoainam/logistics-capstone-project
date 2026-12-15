package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.UUID;

/** Minimal current Network facts for an already-held Station parcel, never a sort decision. */
public interface StationNetworkRoutes {
    /** Workflow must bridge the genuine synchronous Inventory view, which holds the Network lock. */
    interface Access {
        void requireCurrent(Object physicalTransactionResource);
        void requireHeld(UUID parcelId, UUID shipmentId, UUID originSiteId);
    }
    /** Combine immutable Orders destination/service with the current Merchant coverage reference.
     * This is an internal owner-port input, not a client-supplied claim of coverage availability. */
    record Candidate(UUID parcelId, UUID shipmentId, UUID originSiteId, UUID destinationSiteId,
                     UUID linkId, long linkVersion, String datasetVersion, String serviceCode,
                     String originAreaCode, String destinationAreaCode, String dropOffCode) {}
    /** Original Orders booking scope, separate from the actual current Hub/leg. */
    record BookedLeg(UUID parcelId,UUID shipmentId,UUID currentSiteId,String datasetVersion,
                     String serviceCode,String bookedOriginAreaCode,String bookedDestinationAreaCode,String bookedDropOffCode) {}
    record Route(UUID originSiteId, long originSiteVersion, UUID destinationSiteId,
                 String destinationCode, long destinationSiteVersion, UUID linkId, long linkVersion,
                 String datasetVersion, String serviceCode, String originAreaCode,
                 String destinationAreaCode, Instant effectiveFrom, Instant effectiveTo) {}
    /** Revalidate the exact direct link; does not infer a multi-hop route or authorize a mutation. */
    Route validate(Access access, Candidate candidate);
    /** One unambiguous, explicitly registered current Hub leg. No route graph,
     * inferred destination, customer coverage or custody is created here. */
    default Route next(Access access,BookedLeg booked){throw new Failure(Code.ROUTE_UNAVAILABLE);}

    /** Genuine current Ops Trip/assignment/Seal/exact-set/causal-holder proof.
     * The issuer retains IAM/Network/physical locks and private commit checks.
     * Inventory holding, caller IDs or a no-op wrapper never issue this access. */
    interface RerouteAccess {
        void requireCurrent(Object physicalTransactionResource);
        void requireParcel(UUID parcelId,UUID shipmentId);
        void requireSite(UUID siteId);
    }
    /** Owning workflow maps only verified immutable Orders booked routing values. */
    record RerouteParcel(UUID parcelId,UUID shipmentId,String datasetVersion,String serviceCode,
                         String bookedOriginAreaCode,String bookedDestinationAreaCode,String bookedDropOffCode) {}
    record LinkReference(UUID linkId,long linkVersion,UUID originSiteId,long originSiteVersion,
                         UUID destinationSiteId,long destinationSiteVersion) {}
    /** Exact registered physical links, never a movement, completed journey or custody proof. */
    record ReroutePath(UUID finalSiteId,long finalSiteVersion,java.util.List<Route> hops){public ReroutePath{hops=java.util.List.copyOf(hops);}}
    /** Before FIRST reroute only: verify the unique reachable Final through registered continuations
     * from the original next receiver to the Carrier-planned Final in booked AREA.
     * The returned links are a source witness, not an automatically selected future Trip.
     * Multiple valid paths to the SAME Final are allowed; distinct Finals deny.
     * Missing/ambiguous/ineligible sources fail closed; never infer a booked Station.
     * maxContinuationLinks comes from the actual accepted versioned policy. */
    default ReroutePath originalContinuation(RerouteAccess access,RerouteParcel parcel,
        UUID tripOrigin,UUID originalReceiver,java.util.Set<UUID> visitedSites,int maxContinuationLinks){throw new Failure(Code.ROUTE_UNAVAILABLE);}
    /** Explicit current direct diversion + continuation to the frozen genuine Final.
     * First selected link starts at Trip origin, followed by at most policy links.
     * visitedSites must come from owning actual custody history, never HTTP claims.
     * Owning workflow checks the complete Seal set and groups only identical booked
     * routing tuples; one successful representative does not attest another Parcel. */
    default ReroutePath alternateContinuation(RerouteAccess access,RerouteParcel parcel,
        UUID tripOrigin,UUID frozenFinal,java.util.List<LinkReference> selected,
        java.util.Set<UUID> visitedSites,int maxContinuationLinks){throw new Failure(Code.ROUTE_UNAVAILABLE);}
    enum Code { VALIDATION_FAILED, ROUTE_STALE, ROUTE_UNAVAILABLE }
    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) { super(code.name()); this.code=code; }
        public Code code() { return code; }
    }
}
