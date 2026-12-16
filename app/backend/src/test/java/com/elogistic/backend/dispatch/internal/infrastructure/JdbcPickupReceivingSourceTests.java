package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingInbox.*;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Receiving;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupReceivingSource.Row;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Result.*;
import static com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupReceivingSource.reconcile;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JdbcPickupReceivingSourceTests {
    private final UUID actor = randomUUID(), shipment = randomUUID(), driver = randomUUID();
    private final Instant at = Instant.parse("2026-12-16T02:00:00Z");
    private final Ref station = ref(), request = ref();
    private final Target target = new Target(actor, station, request, ref(), ref(), randomUUID());
    private final Booking booking = new Booking(ref(), randomUUID(), shipment);
    private final Slot slot = new Slot(ref(), at.minusSeconds(90), at.plusSeconds(90), ZoneId.of("Asia/Ho_Chi_Minh"));
    private final Binding first = new Binding(randomUUID(), shipment), second = new Binding(randomUUID(), shipment);
    private final Snapshot locked = new Snapshot(request, booking, ref(), station, slot, List.of(second, first));
    private final Parcel left = new Parcel(first, randomUUID(), at.plusSeconds(400));
    private final Parcel right = new Parcel(second, randomUUID(), at.plusSeconds(500));
    private final Row a = new Row(first, "a".repeat(64), driver, 1);
    private final Row b = new Row(second, "b".repeat(64), driver, 1);
    private final Object tx = new Object();
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private Detail detail(int scanned, Parcel last) {
        return new Detail(new Batch(target, shipment, driver, at, 2, scanned), List.of(left, last));
    }

    @Test void collectedLoadUsesTheCommittedProofAndTheOriginalClerksScanBindings() {
        var evidence = reconcile(locked, detail(2, right), List.of(a, b));
        var dispatch = evidence.dispatch();
        var receiving = new Receiving(target.proofId(), station.id(), actor);
        assertEquals(EXACT_SET, PickupInboundReconciliation.forConfirmation(receiving,
                dispatch.activeAssignment(), locked.parcels(), dispatch.committed().collected(),
                dispatch.holders(), evidence.scans()));
        assertEquals(left.scanId(), evidence.scans().getFirst().id());
        assertEquals(a.digest(), evidence.scans().getFirst().labelSha256());
        assertEquals(right.observedAt(), evidence.scans().getLast().observedAt());
        assertFalse(a.toString().contains(a.digest()));
        assertThrows(UnsupportedOperationException.class, evidence.scans()::clear);
    }

    @Test void aCollectedParcelNeverSynthesizesAnAbsentStationScan() {
        var part = detail(1, new Parcel(second, null, null));
        var evidence = reconcile(locked, part, List.of(a, b));
        var dispatch = evidence.dispatch();
        assertEquals(MISSING_SCAN, PickupInboundReconciliation.forConfirmation(
                new Receiving(target.proofId(), station.id(), actor), dispatch.activeAssignment(),
                locked.parcels(), dispatch.committed().collected(), dispatch.holders(), evidence.scans()));
        assertEquals(1, evidence.scans().size());
        assertThrows(IllegalStateException.class, () -> reconcile(locked, detail(1, right), List.of(a, b)));
    }

    @Test void rejectsChangedHolderLaterLegAndMissingOrCrossShipmentRows() {
        for (var rows : List.of(List.of(a), List.of(a, a), List.of(b, a),
                List.of(a, new Row(second, b.digest(), randomUUID(), 1)),
                List.of(a, new Row(second, b.digest(), driver, 3)),
                List.of(a, new Row(new Binding(second.parcelId(), randomUUID()), b.digest(), driver, 1)))) {
            assertThrows(IllegalStateException.class, () -> reconcile(locked, detail(2, right), rows));
        }
    }

    @Test void requestAndStationMustMatchTheLockedRevisionBeforeProofDisclosure() {
        var source = new JdbcPickupReceivingSource(jdbc, target, tx, id -> tx, () -> {},
                () -> fail("not the locked selection"));
        for (var stale : List.of(
                new Snapshot(new Ref(request.id(), 2), booking, locked.coverage(), station, slot, locked.parcels()),
                new Snapshot(request, booking, locked.coverage(), new Ref(station.id(), 2), slot, locked.parcels()))) {
            assertThrows(IllegalStateException.class, () -> source.read(target.attempt(), stale));
        }
        assertThrows(IllegalStateException.class, () -> source.read(ref(), locked));
        verifyNoInteractions(jdbc);
    }

    @Test void reassignedProofBindsBothAssignmentFieldsAndTheNewCourierBeforeReceiving() {
        var next = new Ref(randomUUID(), 2);
        var current = new Target(actor, station, request, next, target.attempt(), target.proofId());
        var selected = new Detail(new Batch(current, shipment, driver, at, 2, 2), List.of(left, right));
        // Deliberately keep the same proof and request so neither can mask a mixed assignment pair.
        for (var wrong : List.of(target.assignment(), new Ref(next.id(), 1), new Ref(target.assignment().id(), 2))) {
            var stale = new Target(actor, station, request, wrong, current.attempt(), current.proofId());
            var source = new JdbcPickupReceivingSource(jdbc, stale, tx, id -> tx, () -> {}, () -> selected);
            assertThrows(IllegalStateException.class, () -> source.read(stale.attempt(), locked));
        }
        verifyNoInteractions(jdbc);
        var priorCourier = randomUUID();
        var prior = new Detail(new Batch(current, shipment, priorCourier, at, 2, 2), List.of(left, right));
        assertThrows(IllegalStateException.class, () -> reconcile(locked, prior, List.of(a, b)));
        var source = new JdbcPickupReceivingSource(jdbc, current, tx, id -> tx, () -> {}, () -> selected);
        when(jdbc.query(contains("dispatch.pilot_custody"),
                org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<Row>>any(),
                eq(current.proofId()), eq(next.id()), eq(next.version()), eq(shipment), eq(java.sql.Timestamp.from(at))))
                .thenReturn(List.of(a, b));
        var assignment = source.read(current.attempt(), locked).activeAssignment();
        assertEquals(new PickupInboundReconciliation.Revision(next.id(), 2), assignment.assignment());
        assertEquals(driver, assignment.courierId());
        assertEquals(2, source.lockScans(List.of(left.scanId(), right.scanId()).stream().sorted().toList()).size());
    }

    @Test void onlyTheOriginalCommittedScanIdsCanBeUsedAndLateRevocationStopsReuse() {
        var revoked = new java.util.concurrent.atomic.AtomicBoolean();
        var adapter = new JdbcPickupReceivingSource(jdbc, target, tx, id -> {
            assertEquals(request.id(), id);
            return revoked.get() ? null : tx;
        }, () -> {}, () -> detail(2, right));
        when(jdbc.query(contains("dispatch.pilot_custody"),
                org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<Row>>any(), any(Object[].class)))
                .thenReturn(List.of(a, b));
        var selected = List.of(right.scanId(), left.scanId()).stream().sorted().toList();
        assertThrows(IllegalStateException.class, () -> adapter.lockScans(selected));
        assertEquals(target.proofId(), adapter.read(target.attempt(), locked).committed().collected().proofId());
        assertThrows(IllegalStateException.class, () -> adapter.lockScans(List.of(left.scanId())));
        assertThrows(IllegalStateException.class, () -> adapter.lockScans(List.of(left.scanId(), randomUUID())));
        assertEquals(2, adapter.lockScans(selected).size());
        revoked.set(true);
        assertThrows(IllegalStateException.class, () -> adapter.lockScans(selected));
    }

    @Test void foreignTransactionOrLostChangeLockCannotReachProofOrCommand() {
        var source = new JdbcPickupReceivingSource(jdbc, target, tx, id -> new Object(), () -> {},
                () -> fail("missing CHANGE"));
        assertThrows(IllegalStateException.class, () -> source.requireCurrent(new Object(), actor, station));
        assertThrows(IllegalStateException.class, () -> source.requireCurrent(tx, driver, station));
        assertThrows(IllegalStateException.class, () -> source.requireCurrent(tx, actor, ref()));
        assertThrows(IllegalStateException.class, () -> source.lockCommand(randomUUID()));
        assertThrows(IllegalStateException.class, () -> source.read(target.attempt(), locked));
        assertThrows(IllegalStateException.class, () -> source.lockScans(List.of(left.scanId(), right.scanId())));
        verifyNoInteractions(jdbc);
    }
}
