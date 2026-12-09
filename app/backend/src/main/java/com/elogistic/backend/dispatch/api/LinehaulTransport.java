package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;

/** Assigned native Driver milestones. Departure/arrival never transfer custody. */
public interface LinehaulTransport {
    interface Access extends LinehaulPlanning.CourierAccess {}
    enum Operation { DEPART, ARRIVE }
    record Command(UUID tripId,long expectedVersion) {}
    record Event(UUID id,Operation operation,long tripVersion,Instant occurredAt,
                 UUID handoverId,UUID departureEventId) {}
    record Workspace(String schemaVersion,LinehaulPlanning.Trip trip,UUID handoverId,
                     Event departure,Event arrival,List<UUID> courierHeldParcelIds,
                     boolean canDepart,boolean canArrive) {
        public Workspace { courierHeldParcelIds=List.copyOf(courierHeldParcelIds); }
    }
    record Result(Workspace workspace,LinehaulPlanning.Receipt receipt) {}
    record RoutedCommand(UUID tripId,long expectedVersion,LinehaulHandover.RouteReference routing) {}
    /** Event route snapshots describe their original phase, never today's destination. */
    record RoutedWorkspace(String schemaVersion,LinehaulPlanning.Trip trip,UUID handoverId,
        Event departure,Event arrival,List<UUID> courierHeldParcelIds,boolean canDepart,boolean canArrive,
        LinehaulEffectiveRoute effectiveRoute,LinehaulEffectiveRoute departureRoute,LinehaulEffectiveRoute arrivalRoute) {
        public RoutedWorkspace {courierHeldParcelIds=List.copyOf(courierHeldParcelIds);}
        public Workspace workspace(){return new Workspace("LINEHAUL_TRANSPORT_1",trip,handoverId,departure,arrival,courierHeldParcelIds,canDepart,canArrive);}
        public RoutedWorkspace labels(Workspace labelled){return new RoutedWorkspace(schemaVersion,labelled.trip(),handoverId,departure,arrival,courierHeldParcelIds,canDepart,canArrive,effectiveRoute,departureRoute,arrivalRoute);}
    }
    record RoutedResult(RoutedWorkspace workspace,LinehaulPlanning.Receipt receipt) {}

    /** Issued only on the admitted Driver's live physical transaction. Immutable
     * expected membership and actual current holdings are separate proofs. */
    interface View {
        Workspace workspace();
        LinehaulPlanning.Receipt receipt();
        void requireCurrent(Object physicalTransactionResource);
        void requireExpected(UUID parcelId,UUID shipmentId);
        void requireHeld(UUID parcelId,UUID shipmentId);
    }
    interface RoutedView extends View {RoutedWorkspace routedWorkspace();}
    default LinehaulPlanning.RoutedPage routedList(Access a,UUID after,int limit){throw new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE);}
    default <T>T routedDetail(Access a,UUID trip,Function<RoutedView,T> work){throw new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE);}
    default <T>T routedCommand(Access a,UUID key,Operation operation,RoutedCommand command,Function<RoutedView,T> work){throw new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE);}
    default <T>T routedRecover(Access a,UUID key,Function<RoutedView,T> work){throw new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE);}
    LinehaulPlanning.CourierPage list(Access access,UUID after,int limit);
    <T>T detail(Access access,UUID tripId,Function<View,T> work);
    <T>T command(Access access,UUID originalKey,Operation operation,Command command,Function<View,T> work);
    <T>T recover(Access access,UUID originalKey,Function<View,T> work);
}
