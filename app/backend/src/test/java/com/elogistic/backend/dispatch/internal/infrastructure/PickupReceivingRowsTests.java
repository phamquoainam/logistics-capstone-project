package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingInbox.ReceiptSummary;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupReceivingRowsTests {
    private final UUID actor = randomUUID(), site = randomUUID(), courier = randomUUID(), shipment = randomUUID();
    private final UUID request = randomUUID(), assignment = randomUUID(), attempt = randomUUID();
    private final UUID proof = randomUUID(), parcel = randomUUID(), scan = randomUUID();
    private final Instant collected = Instant.parse("2026-12-16T03:00:00.123456Z");
    private final UUID zero = new UUID(0, 0);

    private String batch(UUID id) {
        return """
                {"proofId":"%s","attemptId":"%s","attemptVersion":4,
                 "assignmentId":"%s","assignmentVersion":3,"requestId":"%s","requestVersion":2,
                 "stationVersion":8,"shipmentId":"%s","courierId":"%s",
                 "recordedAt":"2026-12-16T10:00:00.123456+07:00","expected":2,"scanned":1}"""
                .formatted(id, attempt, assignment, request, shipment, courier);
    }

    private String page(String items, UUID next) {
        return "{\"items\":[" + items + "],\"nextAfter\":" + (next == null ? "null" : "\"" + next + "\"") + "}";
    }

    private String observation(UUID id, UUID scanId, Instant stamp) {
        return """
                {"parcelId":"%s","scanId":%s,"observedAt":%s}"""
                .formatted(id, scanId == null ? "null" : "\"" + scanId + "\"", stamp == null ? "null" : "\"" + stamp + "\"");
    }

    private String detail(String items) {
        var summary = batch(proof);
        return summary.substring(0, summary.length() - 1) + ",\"parcels\":[" + items + "]}";
    }

    private void reject(Runnable operation) {
        var failure = assertThrows(IllegalStateException.class, operation::run);
        assertEquals("PICKUP_READ_UNAVAILABLE", failure.getMessage());
        assertNull(failure.getCause());
    }

    @Test void readInputsAreBoundedAndContainOnlyTheRequestedLocator() {
        assertEquals("{\"after\":null,\"limit\":50}", PickupReceivingRows.window(null, 50));
        assertEquals("{\"proofId\":\"" + proof + "\"}", PickupReceivingRows.locator(proof));
        assertThrows(IllegalArgumentException.class, () -> PickupReceivingRows.locator(null));
        assertThrows(IllegalArgumentException.class, () -> PickupReceivingRows.locator(zero));
        assertThrows(IllegalArgumentException.class, () -> PickupReceivingRows.window(zero, 1));
        assertThrows(IllegalArgumentException.class, () -> PickupReceivingRows.window(null, 0));
        assertThrows(IllegalArgumentException.class, () -> PickupReceivingRows.window(null, 51));
    }

    @Test void pageUsesPostgresUuidOrderingAndTheLastVisibleProof() {
        var left = new UUID(Long.MAX_VALUE, 1);
        var right = new UUID(Long.MIN_VALUE, 1);
        var valid = page(batch(left) + "," + batch(right), right);
        var rows = PickupReceivingRows.page(valid, actor, site, null, 2);
        assertEquals(right, rows.nextAfter());
        assertEquals(left, rows.items().getFirst().target().proofId());
        assertThrows(UnsupportedOperationException.class, rows.items()::clear);
        reject(() -> PickupReceivingRows.page(valid, actor, site, left, 2));
        reject(() -> PickupReceivingRows.page(valid, actor, site, null, 1));
        reject(() -> PickupReceivingRows.page(valid, actor, site, null, 3));
        reject(() -> PickupReceivingRows.page(page(batch(right), left), actor, site, null, 1));
        reject(() -> PickupReceivingRows.page(page(batch(left) + "," + batch(left), null), actor, site, null, 2));
        reject(() -> PickupReceivingRows.page(page(batch(right) + "," + batch(left), null), actor, site, null, 2));
    }

    @Test void malformedOrOverdisclosedResultsCannotBecomeAnEmptyQueue() {
        assertTrue(PickupReceivingRows.page(page("", null), actor, site, null, 2).items().isEmpty());
        for (var bad : new String[]{null, "", "{}", "null", page("", null) + "{}",
                "{\"items\":[],\"items\":[],\"nextAfter\":null}", page(batch(zero), null),
                page(batch(proof).replace("\"scanned\":1", "\"scanned\":3"), null),
                page(batch(proof).replace("\"expected\":2", "\"expected\":\"2\""), null),
                page(batch(proof).replace("\"requestVersion\":2", "\"requestVersion\":0"), null),
                page(batch(proof).replace("\"expected\"", "\"key\":\"private\",\"expected\""), null)})
            reject(() -> PickupReceivingRows.page(bad, actor, site, null, 2));
    }

    @Test void detailBindsTheAdmittedClerkIndependentRevisionsAndObservedParcelSet() {
        var other = randomUUID();
        var first = observation(parcel, scan, collected.plusSeconds(1));
        var next = observation(other, null, null);
        var raw = detail(first + "," + next);
        var row = PickupReceivingRows.detail(raw, actor, site, proof);
        assertEquals(new Target(actor, new Ref(site, 8), new Ref(request, 2), new Ref(assignment, 3),
                new Ref(attempt, 4), proof), row.batch().target());
        assertEquals(collected, row.batch().recordedAt());
        assertEquals(courier, row.batch().courierId());
        assertEquals(new Binding(parcel, shipment), row.parcels().getFirst().parcel());
        assertEquals(scan, row.parcels().getFirst().scanId());
        assertNull(row.parcels().getLast().scanId());
        assertThrows(UnsupportedOperationException.class, row.parcels()::clear);
        reject(() -> PickupReceivingRows.detail(raw, actor, site, randomUUID()));
        reject(() -> PickupReceivingRows.detail(raw.replace("\"scanned\":1", "\"scanned\":0"), actor, site, proof));
        reject(() -> PickupReceivingRows.detail(raw.replace("\"scanned\"", "\"labelSha256\":\"secret\",\"scanned\""),
                actor, site, proof));
    }

    @Test void detailRejectsMissingDuplicateAndChronologicallyImpossibleScans() {
        var other = randomUUID();
        var first = observation(parcel, scan, collected);
        var next = observation(other, null, null);
        for (var items : new String[]{first, first + "," + observation(parcel, null, null),
                first + "," + observation(other, null, collected),
                observation(parcel, scan, null) + "," + next,
                observation(parcel, zero, collected) + "," + next,
                observation(parcel, scan, collected.minusNanos(1000)) + "," + next})
            reject(() -> PickupReceivingRows.detail(detail(items), actor, site, proof));
        var duplicate = detail(first + "," + observation(other, scan, collected)).replace("\"scanned\":1", "\"scanned\":2");
        reject(() -> PickupReceivingRows.detail(duplicate, actor, site, proof));
    }

    @Test void receiptIsHistoricalAndCannotExposeTheOriginalCommandOrCurrentHolder() {
        var receipt = randomUUID();
        var raw = """
                {"receiptId":"%s","proofId":"%s","shipmentId":"%s","stationVersion":7,
                 "confirmedAt":"2026-12-16T03:00:01.123456+00:00","parcelCount":2}""".formatted(receipt, proof, shipment);
        assertEquals(new ReceiptSummary(receipt, proof, shipment, 7, collected.plusSeconds(1), 2),
                PickupReceivingRows.receipt(raw, proof));
        reject(() -> PickupReceivingRows.receipt(raw, randomUUID()));
        for (var bad : new String[]{raw.replace("\"parcelCount\":2", "\"parcelCount\":0"),
                raw.replace("\"stationVersion\":7", "\"stationVersion\":0"),
                raw.replace(receipt.toString(), zero.toString()),
                raw.replace("\"proofId\"", "\"actorId\":\"private\",\"proofId\""),
                raw.replace("\"proofId\"", "\"currentHolder\":\"SITE\",\"proofId\"")})
            reject(() -> PickupReceivingRows.receipt(bad, proof));
    }
}
