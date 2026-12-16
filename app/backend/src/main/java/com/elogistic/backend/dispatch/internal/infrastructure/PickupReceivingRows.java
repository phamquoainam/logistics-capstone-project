package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingInbox.*;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.node.ObjectNode;

import static com.elogistic.backend.dispatch.internal.infrastructure.PickupReceivingHistory.JSON;

/** Strict projection of the three read modes. Never interpret an invalid result as an empty queue. */
final class PickupReceivingRows {
    private PickupReceivingRows() {}
    private record Window(UUID after, int limit) {}
    private record Locator(UUID proofId) {}
    private record Rows(List<Row> items, UUID nextAfter) {}
    private record Observation(UUID parcelId, UUID scanId, Instant observedAt) {}
    private record Row(UUID proofId, UUID attemptId, long attemptVersion, UUID assignmentId,
                       long assignmentVersion, UUID requestId, long requestVersion, long stationVersion,
                       UUID shipmentId, UUID courierId, Instant recordedAt, int expected, int scanned) {
        Batch bind(UUID clerk, UUID site) {
            if (!valid(clerk) || !valid(proofId) || !valid(shipmentId) || !valid(courierId)
                    || recordedAt == null || expected < 1 || scanned < 0 || scanned > expected) throw unavailable();
            var target = new Target(clerk, new Ref(site, stationVersion), new Ref(requestId, requestVersion),
                    new Ref(assignmentId, assignmentVersion), new Ref(attemptId, attemptVersion), proofId);
            return new Batch(target, shipmentId, courierId, recordedAt, expected, scanned);
        }
    }

    static String window(UUID after, int limit) {
        if (after != null && !valid(after) || limit < 1 || limit > 50)
            throw new IllegalArgumentException("PICKUP_PAGE_INVALID");
        return JSON.writeValueAsString(new Window(after, limit));
    }

    static String locator(UUID proofId) {
        if (!valid(proofId)) throw new IllegalArgumentException("PICKUP_PROOF_INVALID");
        return JSON.writeValueAsString(new Locator(proofId));
    }

    static Page page(String raw, UUID clerk, UUID site, UUID after, int limit) {
        try {
            var rows = JSON.readValue(raw, Rows.class);
            if (rows.items().size() > limit) throw unavailable();
            var items = new ArrayList<Batch>();
            var previous = after;
            for (var row : rows.items()) {
                // PostgreSQL sorts UUID bytes unsigned. UUID.compareTo uses signed longs.
                if (previous != null && previous.toString().compareTo(row.proofId().toString()) >= 0)
                    throw unavailable();
                items.add(row.bind(clerk, site));
                previous = row.proofId();
            }
            if (rows.nextAfter() != null && (items.size() != limit || !rows.nextAfter().equals(previous)))
                throw unavailable();
            return new Page(items, rows.nextAfter());
        } catch (RuntimeException invalid) {
            throw unavailable();
        }
    }

    static Detail detail(String raw, UUID clerk, UUID site, UUID proofId) {
        try {
            var tree = (ObjectNode) JSON.readTree(raw);
            var observations = JSON.treeToValue(tree.remove("parcels"), Observation[].class);
            var batch = JSON.treeToValue(tree, Row.class).bind(clerk, site);
            if (!batch.target().proofId().equals(proofId) || observations.length != batch.expected())
                throw unavailable();
            var ids = new HashSet<UUID>();
            var scans = new HashSet<UUID>();
            var parcels = new ArrayList<Parcel>();
            for (var row : observations) {
                if (!valid(row.parcelId()) || !ids.add(row.parcelId())) throw unavailable();
                if (row.scanId() == null) {
                    if (row.observedAt() != null) throw unavailable();
                } else if (!valid(row.scanId()) || !scans.add(row.scanId()) || row.observedAt() == null
                        || row.observedAt().isBefore(batch.recordedAt())) throw unavailable();
                parcels.add(new Parcel(new Binding(row.parcelId(), batch.shipmentId()), row.scanId(), row.observedAt()));
            }
            if (scans.size() != batch.scanned()) throw unavailable();
            return new Detail(batch, parcels);
        } catch (RuntimeException invalid) {
            throw unavailable();
        }
    }

    static ReceiptSummary receipt(String raw, UUID proofId) {
        try {
            var row = JSON.readValue(raw, ReceiptSummary.class);
            if (!valid(row.receiptId()) || !valid(row.proofId()) || !row.proofId().equals(proofId)
                    || !valid(row.shipmentId()) || row.stationVersion() < 1 || row.confirmedAt() == null
                    || row.parcelCount() < 1) throw unavailable();
            return row;
        } catch (RuntimeException invalid) {
            throw unavailable();
        }
    }

    private static boolean valid(UUID id) { return id != null && !id.equals(new UUID(0, 0)); }
    static IllegalStateException unavailable() { return new IllegalStateException("PICKUP_READ_UNAVAILABLE"); }
}
