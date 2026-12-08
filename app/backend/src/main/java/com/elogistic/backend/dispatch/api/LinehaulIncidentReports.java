package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Current assigned Driver declarations. A report never changes a transport or custody fact. */
public interface LinehaulIncidentReports {
    interface CourierAccess extends LinehaulPlanning.CourierAccess {}
    interface OpsAccess { UUID accountId(); UUID sessionId(); long securityVersion(); UUID requestId(); void requireCurrent(Object physicalTransactionResource); }
    enum Type { DELAY, INCIDENT, ROUTE_CHANGE_REQUEST }
    enum DeclarationKind { DRIVER_REPORTED }
    enum HandlingPolicyStatus { NOT_CONFIGURED }

    /** Internal closed command; HTTP supplies expectedVersion only through If-Match. */
    record Command(UUID tripId, long expectedVersion, UUID assignmentId,
                   long assignmentVersion, Type type, String reason) {}
    /** Observed by the owning server, never accepted from a request body. */
    record Evidence(UUID manifestId, long manifestVersion, UUID sealId,
                    String lifecycleState, UUID handoverId,
                    UUID departureEventId, UUID arrivalEventId) {}
    record Report(String schemaVersion, UUID reportId, UUID tripId,
                  long tripVersionAtReport, UUID assignmentId, long assignmentVersion,
                  long reportSequence, Type type, String reason,
                  DeclarationKind declarationKind, UUID reporterAccountId,
                  Instant reportedAt, Evidence evidence,
                  HandlingPolicyStatus handlingPolicyStatus) {}
    record Result(Report report, LinehaulPlanning.Receipt receipt) {}
    record History(String schemaVersion, UUID tripId, List<Report> items,
                   long total, Long nextAfterSequence) {
        public History { items = List.copyOf(items); }
    }
    record Inbox(String schemaVersion, UUID siteId, List<Report> items,
                 long total, UUID nextAfter) {
        public Inbox { items = List.copyOf(items); }
    }
    /** Minimal live own-assignment metadata; never a historical report or custody proof. */
    record TripContext(String schemaVersion, UUID tripId, String tripCode, long tripVersion,
                       String lifecycleState, UUID driverId, UUID assignmentId, long assignmentVersion,
                       UUID originSiteId, UUID destinationSiteId, UUID manifestId,
                       long manifestVersion, UUID sealId) {}
    record ContextPage(String schemaVersion, String availability, List<TripContext> items, UUID nextAfter) {
        public ContextPage { items = List.copyOf(items); }
    }
    <T> T courierContexts(CourierAccess access, UUID after, int limit,
                          Function<View<ContextPage>, T> work);
    /** Issued only during the original Native physical transaction callback.
     * An escaped snapshot is data, never authority. No outer history read is a
     * pre-write command proof; the owning report command checks its own source. */
    interface View<T> {
        T snapshot();
        void requireCurrent(Object physicalTransactionResource);
    }
    <T> T courierHistory(CourierAccess access, UUID tripId, Long afterSequence,
                         int limit, Function<View<History>, T> work);
    <T> T report(CourierAccess access, UUID originalKey, Command command,
                Function<View<Result>, T> work);
    <T> T recover(CourierAccess access, UUID originalKey,
                 Function<View<Result>, T> work);
    <T> T opsHistory(OpsAccess access, UUID siteId, UUID tripId, UUID after,
                    int limit, Function<View<Inbox>, T> work);
    <T> T opsDetail(OpsAccess access, UUID siteId, UUID reportId,
                   Function<View<Report>, T> work);
}
