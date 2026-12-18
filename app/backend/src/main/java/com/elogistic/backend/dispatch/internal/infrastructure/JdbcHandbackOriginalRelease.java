package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Reattempt;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Decision;
import com.elogistic.backend.orders.api.HandbackRequestReads.Undelivered;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Read the clerk's own V73 confirmation under current Release and Assignment authority.
 * The V94 successor identifies the original load. Never recover a different actor's receipt. */
final class JdbcHandbackOriginalRelease {
    private JdbcHandbackOriginalRelease() {}

    static Reattempt require(JdbcTemplate jdbc, Object tx, OpsAccess clerk, UUID site, Undelivered proof,
                             DeliveryAssignments assignments, StationDeliveryRelease releases) {
        clerk.requireCurrent(tx);
        var access = new StationDeliveryRelease.OpsAccess() {
            public UUID accountId() { return clerk.accountId(); }
            public UUID sessionId() { return clerk.sessionId(); }
            public long securityVersion() { return clerk.securityVersion(); }
            public UUID requestId() { return clerk.requestId(); }
            public void requireCurrent(Object resource) {
                if (resource != tx) throw unavailable();
                clerk.requireCurrent(resource);
            }
        };
        var original = proof.approval().orElseThrow().failure().release();
        var ref = new StationDeliveryRelease.Reference(original.assignment().id(), original.assignment().version());
        var load = assignments.detail(access, site, ref.assignmentId(), view -> {
            view.requireCurrent(tx);
            var header = view.assignment();
            if (!ref.assignmentId().equals(header.id()) || ref.assignmentVersion() != header.version()
                    || !site.equals(header.siteId()) || !original.courierId().equals(header.courierId())
                    || header.state() != DeliveryAssignments.State.ASSIGNED) throw unavailable();
            view.requireAssigned(original.binding());
            return new StationDeliveryRelease.Load(ref, site, header.courierId(), header.items());
        });
        var link = link(jdbc, site, proof);
        // Never stabilize, submit, or fall back to a current snapshot on a missing receipt.
        var command = new StationDeliveryRelease.Command(ref, StationDeliveryRelease.Operation.CONFIRM, null, true);
        var receipt = releases.opsCommand(access, site, link.originalOpsConfirmationKey(), command, pending -> {
            pending.requireCurrent(tx);
            return pending.replay().orElseThrow(JdbcHandbackOriginalRelease::unavailable);
        });
        clerk.requireCurrent(tx);
        if (!link.matchesHistory(load, receipt)) throw unavailable();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly || !link.equals(link(jdbc, site, proof))) throw unavailable();
            }
        });
        return new Reattempt(link, load, receipt);
    }

    private static DeliveryReattemptLink link(JdbcTemplate jdbc, UUID site, Undelivered proof) {
        var approved = proof.approval().orElseThrow();
        var first = approved.failure();
        if (!(first.disposition() instanceof Decision decision)) throw unavailable();
        var original = first.release().assignment();
        var release = proof.current().failure().release();
        var next = new ActiveAssignment(release.assignment().id(), release.courierId(), site,
                release.assignment().version());
        var rows = jdbc.query("""
                SELECT a.created_at, l.release_operation_id
                  FROM dispatch.delivery_reattempt_link l
                  JOIN dispatch.delivery_assignment a ON a.id=l.assignment_id AND a.version=l.assignment_version
                 WHERE a.id=? AND a.version=? AND a.site_id=? AND a.courier_id=?
                   AND a.environment='TEST' AND a.operation='CREATE' AND a.state='ASSIGNED'
                   AND l.original_id=? AND l.original_version=? AND l.source_id=? AND l.attempt_id=?
                   AND l.decision_id=? AND l.shipment_id=? AND l.parcel_id=? AND l.movement_id=? AND l.custody_version=?
                """, (row, index) -> new DeliveryReattemptLink(next, row.getTimestamp(1).toInstant(),
                        row.getObject(2, UUID.class), approved),
                next.id(), next.version(), site, next.courierId(), original.id(), original.version(),
                first.source().history().id(), first.attempt().id(), decision.reference().id(),
                release.binding().shipmentId(), release.binding().parcelId(), release.movementId(), release.custodyVersion());
        if (rows.size() != 1) throw unavailable();
        return rows.getFirst();
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("HANDBACK_RELEASE_UNAVAILABLE"); }
}
