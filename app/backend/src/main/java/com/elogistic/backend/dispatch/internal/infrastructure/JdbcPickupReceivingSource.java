package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.Exclusive;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Dispatch;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Proof;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingInbox.Detail;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.*;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;

/** One command inside JdbcStationReceivingScope, with CHANGE held through commit by Workflow. */
final class JdbcPickupReceivingSource implements PickupAssignmentReads.Source {
    private final JdbcTemplate jdbc;
    private final Target target;
    private final Object resource;
    private final Exclusive change;
    private final Runnable current;
    private final Supplier<Detail> detail;
    private final Thread issuer = Thread.currentThread();
    private List<StationScan> scans;

    JdbcPickupReceivingSource(JdbcTemplate jdbc, Target target, Object resource, Exclusive change,
                              Runnable current, Supplier<Detail> detail) {
        this.jdbc = jdbc;
        this.target = target;
        this.resource = resource;
        this.change = change;
        this.current = current;
        this.detail = detail;
    }

    @Override public void requireCurrent(Object actual, UUID actor, Ref station) {
        if (issuer != Thread.currentThread() || resource == null || actual != resource || change == null
                || !target.actorId().equals(actor) || !target.station().equals(station)) throw unavailable();
        current.run();
        if (change.requireLocked(target.request().id()) != resource) throw unavailable();
    }

    private void check() { requireCurrent(resource, target.actorId(), target.station()); }

    // Match pickup_receiving_command. Waiters re-read history before consulting current custody.
    void lockCommand(UUID key) {
        check();
        jdbc.query("""
                SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(
                    'dispatch.station_command_receipt/v1:'||?::uuid::text||':'||?::uuid::text||':'||?::uuid::text,0))
                """, row -> {}, target.actorId(), target.station().id(), key);
        check();
    }

    @Override public Dispatch read(Ref attempt, Snapshot locked) {
        check();
        if (scans != null || !target.attempt().equals(attempt) || locked == null
                || !target.request().equals(locked.request()) || !target.station().equals(locked.station()))
            throw unavailable();
        // V89 binds the assignment to an immutable Orders revision, shipment and Station.
        // DETAIL admits this clerk and selects only committed COLLECTs without a receipt.
        var selected = detail.get();
        check();
        if (selected == null || !selected.batch().target().equals(target)
                || !selected.batch().shipmentId().equals(locked.booking().shipmentId())
                || selected.batch().expected() != locked.parcels().size()) throw unavailable();

        // Same keys and PostgreSQL UUID order as COLLECT. Read holders in a separate
        // READ COMMITTED statement after all waits have finished.
        jdbc.query("""
                SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(
                    'dispatch.delivery_assignment_revision/v1:'||parcel_id::text,0))
                FROM dispatch.pickup_attempt_item WHERE proof_id=? ORDER BY parcel_id
                """, row -> {}, target.proofId());
        check();
        var items = jdbc.query("""
                SELECT i.parcel_id, i.shipment_id, i.label_sha256, c.current_courier_id, c.custody_version
                FROM dispatch.pickup_attempt_item i
                JOIN dispatch.pickup_assignment_item d
                  ON (d.entry_id,d.parcel_id,d.shipment_id)=(i.assignment_id,i.parcel_id,i.shipment_id)
                JOIN dispatch.pilot_custody c ON (c.parcel_id,c.shipment_id)=(i.parcel_id,i.shipment_id)
                WHERE i.proof_id=? AND i.action_id=i.proof_id AND i.assignment_id=? AND i.assignment_version=?
                  AND i.shipment_id=? AND c.acceptance_id IS NULL AND c.scan_id IS NULL
                  AND c.current_holder_kind='COURIER' AND c.current_site_code IS NULL
                  AND c.current_movement_id IS NULL AND c.custody_version=1
                  AND c.current_courier_id=c.actor_id AND c.occurred_at=?
                ORDER BY i.parcel_id
                """, (r,n) -> new Row(new Binding(r.getObject(1, UUID.class), r.getObject(2, UUID.class)),
                        r.getString(3), r.getObject(4, UUID.class), r.getLong(5)),
                target.proofId(), target.assignment().id(), target.assignment().version(),
                selected.batch().shipmentId(), java.sql.Timestamp.from(selected.batch().recordedAt()));
        check();
        var evidence = reconcile(locked, selected, items);
        scans = evidence.scans();
        return evidence.dispatch();
    }

    record Row(Binding parcel, String digest, UUID courier, long version) {
        @Override public String toString() { return "PickupProofRow[redacted]"; }
    }
    record Evidence(Dispatch dispatch, List<StationScan> scans) {}

    static Evidence reconcile(Snapshot locked, Detail detail, List<Row> rows) {
        var batch = detail.batch();
        var target = batch.target();
        var remaining = new HashSet<>(locked.parcels());
        if (remaining.isEmpty() || remaining.size() != rows.size() || rows.size() != detail.parcels().size()
                || rows.size() != batch.expected() || !locked.request().equals(target.request())
                || !locked.station().equals(target.station())
                || !locked.booking().shipmentId().equals(batch.shipmentId())) throw unavailable();
        var active = new Handoff(revision(target.request()), revision(target.assignment()), batch.shipmentId(),
                batch.courierId(), target.station().id());
        var receiving = new Receiving(target.proofId(), target.station().id(), target.actorId());
        var committed = new ArrayList<Held>();
        var holders = new ArrayList<Held>();
        var scans = new ArrayList<StationScan>();
        for (int i = 0; i < rows.size(); i++) {
            var item = rows.get(i);
            var observed = detail.parcels().get(i);
            if (!remaining.remove(item.parcel()) || !item.parcel().equals(observed.parcel())
                    || !batch.courierId().equals(item.courier()) || item.version() != 1) throw unavailable();
            committed.add(new Held(item.parcel(), batch.courierId(), 1));
            holders.add(new Held(item.parcel(), item.courier(), item.version()));
            // The Station insert guard and DETAIL both require equality with this immutable digest.
            if (observed.scanId() != null) scans.add(new StationScan(observed.scanId(), receiving, item.parcel(),
                    observed.observedAt(), item.digest()));
        }
        if (!remaining.isEmpty() || scans.size() != batch.scanned()) throw unavailable();
        var proof = new Proof(target.attempt(), batch.recordedAt(), locked,
                new Collected(target.proofId(), active, committed));
        return new Evidence(new Dispatch(active, proof, holders), List.copyOf(scans));
    }

    List<StationScan> lockScans(List<UUID> selected) {
        check();
        if (scans == null || !scans.stream().map(StationScan::id).sorted().toList().equals(selected))
            throw unavailable();
        return scans;
    }

    private static Revision revision(Ref ref) { return new Revision(ref.id(), ref.version()); }
    private static IllegalStateException unavailable() { return new IllegalStateException("PICKUP_PROOF_UNAVAILABLE"); }
}
