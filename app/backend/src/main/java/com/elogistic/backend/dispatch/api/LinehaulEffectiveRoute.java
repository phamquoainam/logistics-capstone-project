package com.elogistic.backend.dispatch.api;

import java.util.List;
import java.util.UUID;

/** Explicit current route projection. An immutable value never issues admission, currentness or movement authority. */
public record LinehaulEffectiveRoute(String schemaVersion,UUID tripId,long tripVersion,UUID assignmentId,long assignmentVersion,
    UUID manifestId,long manifestVersion,UUID sealId,RouteKind routeKind,long routeVersion,UUID routeRevisionId,
    UUID originalDestinationSiteId,StationNetworkRoutes.Route effectiveLeg,ContinuationStatus continuationStatus,List<Continuation> continuations) {
    public enum RouteKind { ORIGINAL, REROUTED }
    public enum ContinuationStatus { NOT_CAPTURED, APPROVED }
    /** Approved future physical links, not a completed journey or automatic Sorting/Trip. */
    public record Continuation(UUID finalSiteId,List<StationNetworkRoutes.Route> hops){public Continuation{hops=List.copyOf(hops);}}
    public LinehaulEffectiveRoute{continuations=List.copyOf(continuations);}
}
