package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Reattempt;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Decision;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads.ExpiredSuccessor;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Target;
import com.elogistic.backend.orders.api.HandbackRequestReads.Undelivered;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Verify a pending V94 lineage privately or replay the releasing clerk's own V73 confirmation.
 * The V94 successor identifies the original load. Never recover a different actor's receipt. */
final class JdbcHandbackOriginalRelease {
    private JdbcHandbackOriginalRelease() {}

    private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();

    /** V95.13 returns a boolean, never the releasing operator, key, receipt or other parcels.
     * Called inside the locked pending projection before the command consumes it. V95.6 and
     * the journal retain their independent custody, receipt and admission checks to commit. */
    static void verifyPending(JdbcTemplate jdbc, Object tx, OpsAccess clerk,
                              com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Target target,
                              Undelivered proof) {
        clerk.requireCurrent(tx);
        var approval = proof.approval().orElseThrow();
        var first = approval.failure();
        var second = proof.current().failure();
        if (!(first.disposition() instanceof Decision decision)) throw unavailable();
        verifyLineage(jdbc, tx, clerk, target, first.release(), second.release(), first.source().history().id(),
                first.attempt().id(), decision.reference(), second.attempt().id());
    }

    static void verifyExpired(JdbcTemplate jdbc, Object tx, OpsAccess clerk, Target target, ExpiredSuccessor expired) {
        var first = expired.original();
        verifyLineage(jdbc, tx, clerk, target, first.release(), expired.effective().release(),
                first.history().id(), first.attempt().id(), expired.approval(), null);
    }

    private static void verifyLineage(JdbcTemplate jdbc, Object tx, OpsAccess clerk, Target target,
                                      Release prior, Release current, UUID source, UUID firstAttempt,
                                      Revision approval, UUID secondAttempt) {
        clerk.requireCurrent(tx);
        if (!target.clerk().equals(clerk.accountId())) throw unavailable();
        var input = JSON.createObjectNode();
        input.put("confirmation", target.confirmationId().toString());
        input.put("stationVersion", target.stationVersion());
        input.put("parcel", current.binding().parcelId().toString());
        input.put("shipment", current.binding().shipmentId().toString());
        input.put("movement", prior.movementId().toString());
        input.put("custodyVersion", prior.custodyVersion());
        input.put("original", prior.assignment().id().toString());
        input.put("version", prior.assignment().version());
        input.put("successor", current.assignment().id().toString());
        input.put("successorVersion", current.assignment().version());
        input.put("source", source.toString());
        input.put("firstAttempt", firstAttempt.toString());
        input.put("approval", approval.id().toString());
        input.put("revision", approval.version());
        if (secondAttempt != null) input.put("secondAttempt", secondAttempt.toString());
        var matched = jdbc.queryForObject("""
                SELECT dispatch.station_handback_read(?,?,?,'TEST',?,'STATION_ORIGINAL_PROOF',?::jsonb)::text
                """, String.class, clerk.accountId(), clerk.sessionId(), clerk.securityVersion(),
                target.station(), JSON.writeValueAsString(input));
        clerk.requireCurrent(tx);
        if (!"true".equals(matched)) throw unavailable();
    }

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
