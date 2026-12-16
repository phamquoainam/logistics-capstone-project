package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery.*;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.*;
import com.elogistic.backend.dispatch.internal.infrastructure.PickupReceivingHistory.*;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingCommands.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupReceivingHistoryTests {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SCAN = "PICKUP_RECEIVING_SCAN", CONFIRM = "PICKUP_RECEIVING_CONFIRM";
    private final UUID clerk = randomUUID(), site = randomUUID(), key = randomUUID();
    private final UUID courier = randomUUID(), shipment = randomUUID(), proofId = randomUUID();
    private final Target target = new Target(clerk, new Ref(site, 3), ref(), ref(), ref(), proofId);
    private final Handoff handoff = new Handoff(revision(target.request()), revision(target.assignment()),
            shipment, courier, site);
    private final Receiving receiving = new Receiving(proofId, site, clerk);
    private final Instant committed = Instant.parse("2026-12-16T01:23:45.123456Z");
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final Collected proof = new Collected(proofId, handoff, List.of(new Held(a, courier, 1), new Held(b, courier, 1)));
    private static final String LEFT = "db938e6e81518350bf902d5339ad04250f7ae6d02a5f8e000fe9e07ac53ecb73";
    private static final String RIGHT = "d4d3be66b4c5ceeedb28adb11e0e4d9b05747f388af516d39b66eadace488b82";
    private final RecordedScan first = new RecordedScan(randomUUID(), receiving, a, committed.plusSeconds(1), LEFT);
    private final RecordedScan last = new RecordedScan(randomUUID(), receiving, b, committed.plusSeconds(2), RIGHT);
    private final Receipt receipt = new Receipt(randomUUID(), randomUUID(), receiving, handoff, committed.plusSeconds(3),
            List.of(new ReceivedItem(first.id(), a, 1, 2), new ReceivedItem(last.id(), b, 1, 2)));

    private final Tracking tracking = new Tracking(randomUUID(), shipment, "SIM-DROP-A1", clerk, "TEST", receipt.confirmedAt());

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private static Revision revision(Ref ref) { return new Revision(ref.id(), ref.version()); }
    private String row(String operation, List<RecordedScan> scans, Receipt confirmation) {
        return JSON.writeValueAsString(new Entry(key, operation, target, committed, proof, List.of(a, b), scans,
                confirmation, confirmation == null ? null : tracking));
    }
    private Recovered read(String raw) { return PickupReceivingHistory.decode(raw, clerk, site, key, target); }
    private void reject(String raw) {
        var error = assertThrows(IllegalStateException.class, () -> read(raw));
        assertEquals("PICKUP_COMMAND_UNAVAILABLE", error.getMessage());
        assertNull(error.getCause());
    }

    @Test void recoversOnlyTheOriginalScanOrTheFullCommittedReceipt() {
        assertEquals("{\"key\":\"" + key + "\"}", PickupReceivingHistory.lookup(key));
        assertThrows(IllegalArgumentException.class, () -> PickupReceivingHistory.lookup(new UUID(0, 0)));
        assertEquals(new Scanned(key, target, first.id(), a, first.observedAt()), read(row(SCAN, List.of(first), null)));
        var result = row(CONFIRM, List.of(last, first), receipt);
        assertEquals(new Confirmed(key, target, receipt, tracking), read(result));
        // The stored receipt has no current-holder dependency or raw input label.
        assertFalse(result.contains("barcode"));
        assertEquals(new Confirmed(key, target, receipt, tracking), read(row(CONFIRM, List.of(first, last), receipt)));
    }

    @Test void actorSiteCommandAndOriginalTargetAreAllIndependentBindings() {
        var raw = row(CONFIRM, List.of(first, last), receipt);
        assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.decode(raw, randomUUID(), site, key, target));
        assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.decode(raw, clerk, randomUUID(), key, target));
        assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.decode(raw, clerk, site, randomUUID(), target));
        for (var id : List.of(target.request().id(), target.assignment().id(), target.attempt().id(), proofId))
            reject(raw.replace(id.toString(), randomUUID().toString()));
        // Consistent selection cannot authorize a different handoff embedded in the proof or receipt.
        for (var ref : List.of(target.request(), target.assignment())) {
            var revisedTarget = new Target(clerk, target.station(), ref == target.request() ? ref() : target.request(),
                    ref == target.assignment() ? ref() : target.assignment(), target.attempt(), proofId);
            var forged = JSON.writeValueAsString(new Entry(key, CONFIRM, revisedTarget, committed, proof, List.of(a, b),
                    List.of(first, last), receipt, tracking));
            assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.decode(forged, clerk, site, key, revisedTarget));
        }
        var revised = new Target(clerk, new Ref(site, 4), target.request(), target.assignment(), target.attempt(), proofId);
        assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.decode(raw, clerk, site, key, revised));
    }

    @Test void neverTurnsAPartialScanOrADifferentOperationIntoAReceipt() {
        reject(row(CONFIRM, List.of(first), receipt));
        reject(row(CONFIRM, List.of(first, first), receipt));
        reject(row(CONFIRM, List.of(first, last), null));
        reject(row(SCAN, List.of(first), receipt));
        reject(row(SCAN, List.of(first, last), null));
        reject(row("RECEIVING_CONFIRM", List.of(first, last), receipt));
        reject(row(SCAN, List.of(new RecordedScan(first.id(), receiving, new Binding(randomUUID(), shipment),
                first.observedAt(), LEFT)), null));
    }

    @Test void scanTimingAndCourierVersionMustMatchTheOriginalProof() {
        var early = new RecordedScan(first.id(), receiving, a, committed.minusNanos(1000), LEFT);
        reject(row(SCAN, List.of(early), null));
        reject(row(CONFIRM, List.of(early, last), receipt));
        var late = new RecordedScan(last.id(), receiving, b, receipt.confirmedAt().plusSeconds(1), RIGHT);
        reject(row(CONFIRM, List.of(first, late), receipt));
        var moved = new Collected(proofId, handoff, List.of(new Held(a, courier, 3), new Held(b, courier, 1)));
        reject(JSON.writeValueAsString(new Entry(key, SCAN, target, committed, moved, List.of(a, b), List.of(first), null, null)));
    }

    @Test void missingMalformedOrOverdisclosedResponsesAreNeverEvidenceOfSuccess() {
        String raw = row(SCAN, List.of(first), null);
        reject(null);
        reject("null");
        reject("{}");
        reject(raw + " {}");
        reject("{\"key\":\"" + key + "\"," + raw.substring(1));
        reject(raw.replace("\"observedAt\":", "\"barcode\":\"private-label\",\"observedAt\":"));
        reject(raw.replace("\"version\":3", "\"version\":3.1"));
        reject(raw.replace("\"version\":3", "\"version\":\"3\""));
    }

    private String withTracking(Tracking value) {
        return JSON.writeValueAsString(new Entry(key, CONFIRM, target, committed, proof, List.of(a, b),
                List.of(first, last), receipt, value));
    }

    @Test void writeDispositionIsRequiredAndNeverStoredInsideHistory() {
        var input = new Command(key, target, List.of(first.id(), last.id()));
        var original = row(CONFIRM, List.of(first, last), receipt);
        for (var replayed : List.of(true, false)) {
            var raw = "{\"replayed\":" + replayed + ",\"entry\":" + original + "}";
            var result = PickupReceivingHistory.submitted(raw, clerk, site, input);
            assertEquals(replayed, result.replayed());
            assertEquals(read(original), result.result());
            reject(raw);
        }
        for (var prefix : List.of("", "\"replayed\":null,", "\"replayed\":0,", "\"replayed\":\"false\",",
                "\"replayed\":true,\"replayed\":false,", "\"replayed\":true,\"extra\":1,")) {
            var raw = "{" + prefix + "\"entry\":" + original + "}";
            var error = assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.submitted(raw, clerk, site, input));
            assertNull(error.getCause());
        }
        assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.submitted(original, clerk, site, input));
    }

    @Test void onlyConfirmationCarriesTheOriginalEventIdentity() {
        reject(JSON.writeValueAsString(new Entry(key, SCAN, target, committed, proof, List.of(a, b),
                List.of(first), null, tracking)));
        reject(withTracking(null));
        for (var id : List.of(new UUID(0, 0), proofId, receipt.id(), receipt.movementId()))
            reject(withTracking(new Tracking(id, shipment, tracking.stationCode(), clerk, "TEST", receipt.confirmedAt())));
        assertEquals("Tracking[redacted]", tracking.toString());
    }

    @Test void trackingMustBindTheSameShipmentActorAndConfirmationInstant() {
        var id = tracking.eventId();
        var time = receipt.confirmedAt();
        var code = tracking.stationCode();
        reject(withTracking(new Tracking(id, randomUUID(), code, clerk, "TEST", time)));
        reject(withTracking(new Tracking(id, shipment, code, randomUUID(), "TEST", time)));
        reject(withTracking(new Tracking(id, shipment, code, clerk, "TEST", time.plusNanos(1000))));
        reject(withTracking(new Tracking(id, shipment, " ", clerk, "TEST", time)));
        reject(withTracking(new Tracking(id, shipment, code, clerk, "PRODUCTION", time)));
    }

    @Test void exactLabelDigestBindsScanReplayAndNeverEscapesThePrivateLookup() {
        var input = new Scan(key, target, a, "scan-A");
        var raw = row(SCAN, List.of(first), null);
        var result = new Scanned(key, target, first.id(), a, first.observedAt());
        assertEquals(new Recorded(result), PickupReceivingHistory.prior(raw, clerk, site, input));
        for (var changed : List.of(new Scan(key, target, b, "scan-A"), new Scan(key, target, a, "scan-B"),
                new Scan(key, target, a, "scan-A ")))
            assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.prior(raw, clerk, site, changed));
        for (var other : List.of(raw.replace(LEFT, RIGHT), raw.replace(LEFT, "broken"),
                row(CONFIRM, List.of(first, last), receipt)))
            assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.prior(other, clerk, site, input));
        assertFalse(JSON.writeValueAsString(result).contains(LEFT));
        assertFalse(raw.contains("scan-A"));
    }

    @Test void scanPayloadCarriesNoClientTimeLocationIdentityOrRawLabel() {
        var input = new Scan(key, target, a, "scan-A");
        var raw = PickupReceivingHistory.selection(input);
        assertTrue(raw.contains(LEFT));
        assertTrue(raw.contains(a.parcelId().toString()));
        assertTrue(raw.contains(target.attempt().id().toString()));
        assertTrue(raw.contains(target.proofId().toString()));
        for (var secret : List.of("scan-A", "observedAt", "scanId", clerk.toString(), key.toString(), site.toString()))
            assertFalse(raw.contains(secret));
        assertNotEquals(raw, PickupReceivingHistory.selection(new Scan(key, target, a, "scan-A ")));
        assertEquals(Absent.VERIFIED, PickupReceivingHistory.prior(
                "{\"state\":\"ABSENT\",\"key\":\"" + key + "\"}", clerk, site, input));
    }

    @Test void onlyExplicitAbsenceForTheOriginalKeyCanStartConfirmation() {
        var input = new Command(key, target, List.of(first.id(), last.id()));
        var absent = "{\"state\":\"ABSENT\",\"key\":\"" + key + "\"}";
        assertEquals(Absent.VERIFIED, PickupReceivingHistory.prior(absent, clerk, site, input));
        assertEquals(new Recorded(new Confirmed(key, target, receipt, tracking)), PickupReceivingHistory.prior(
                row(CONFIRM, List.of(first, last), receipt), clerk, site, input));
        for (var raw : List.of("null", "{}", absent + " {}", absent.replace("ABSENT", "UNAVAILABLE"),
                absent.replace(key.toString(), randomUUID().toString()), row(SCAN, List.of(first), null),
                absent.replace("{", "{\"extra\":1,"), absent.replace("{", "{\"state\":\"ABSENT\","))) {
            assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.prior(raw, clerk, site, input));
        }
        assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.prior(null, clerk, site, input));
    }

    @Test void confirmationRequiresEveryOriginalScanDigestEvenWhenTheReceiptLooksComplete() {
        var raw = row(CONFIRM, List.of(last, first), receipt);
        for (var label : List.of(LEFT, RIGHT)) {
            for (var bad : List.of("null", "\"\"", "\"broken\"", "\"" + label.toUpperCase(java.util.Locale.ROOT) + "\"")) {
                reject(raw.replace("\"" + label + "\"", bad));
            }
        }
        assertEquals(new Confirmed(key, target, receipt, tracking), read(raw));
    }

    @Test void historicalLookupRejectsAnotherSelectionBeforeReturningARecordedConfirmation() {
        var raw = row(CONFIRM, List.of(first, last), receipt);
        for (var ids : List.of(List.of(first.id()), List.of(last.id(), randomUUID()),
                List.of(first.id(), last.id(), randomUUID()))) {
            var changed = new Command(key, target, ids);
            assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.prior(raw, clerk, site, changed));
            assertThrows(IllegalStateException.class, () -> PickupReceivingHistory.decode(raw, clerk, site, key, target, changed));
        }
        var original = new Command(key, target, List.of(last.id(), first.id()));
        assertEquals(new Recorded(new Confirmed(key, target, receipt, tracking)),
                PickupReceivingHistory.prior(raw, clerk, site, original));
    }

    @Test void confirmationPayloadOmitsActorLocationAndRawLabelsAndNormalizesOrder() {
        var input = new Command(key, target, List.of(first.id(), last.id()));
        var raw = PickupReceivingHistory.selection(input);
        assertEquals(raw, PickupReceivingHistory.selection(new Command(key, target, input.scanIds().reversed())));
        assertFalse(raw.contains(clerk.toString()));
        assertFalse(raw.contains(site.toString()));
        assertFalse(raw.contains("barcode"));
        assertFalse(raw.contains(key.toString()));
        assertTrue(raw.contains(target.proofId().toString()));
        assertTrue(raw.contains(first.id().toString()));
        assertTrue(raw.contains(last.id().toString()));
    }
}
