package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Actual ABI/response contract; no writer, released permission or AV fixture is acceptance. */
class CourierDeliveryCompletionsContractTests {
    @Test void deliveryAddressIsBoundedRedactedAndContainsOnlyApprovedFields() {
        var mapper = JsonMapper.builder().build();
        var line = "Đ".repeat(499) + "🚚";
        var address = new CourierDeliveryCompletions.DeliveryAddress(line, "X".repeat(160), "Y".repeat(160));
        var wire = mapper.readTree(mapper.writeValueAsString(address));
        assertEquals(Set.of("addressLine", "locality", "administrativeArea"), wire.propertyNames());
        assertEquals(line, wire.get("addressLine").asString());
        assertEquals("DeliveryAddress[redacted]", address.toString());
        for (String bad : Arrays.asList(null, "", " ", " X", "X ", "a\nb", "a\u007fb", line + "Z")) {
            var failure = assertThrows(CourierDeliveryCompletions.Failure.class,
                () -> new CourierDeliveryCompletions.DeliveryAddress(bad, "X", "Y"));
            assertEquals(CourierDeliveryCompletions.Code.SOURCE_UNAVAILABLE, failure.code());
        }
        assertThrows(CourierDeliveryCompletions.Failure.class,
            () -> new CourierDeliveryCompletions.DeliveryAddress(line, "X".repeat(161), "Y"));
        assertThrows(CourierDeliveryCompletions.Failure.class,
            () -> new CourierDeliveryCompletions.DeliveryAddress(line, "X", "Y".repeat(161)));
    }

    @Test void completedDeliveryAndEventKeepTheirClosedMetadataProjections() {
        var mapper = JsonMapper.builder().build();
        var binding = new StationParcelReads.Binding(UUID.randomUUID(), UUID.randomUUID());
        var assignment = new CourierDeliveryCompletions.Reference(UUID.randomUUID(), 1);
        var detail = new CourierDeliveryCompletions.Detail(assignment, binding, 2,
            TerminalDeliveryFacts.State.DELIVERED, UUID.randomUUID(), Instant.EPOCH);
        var nativeDetail = CourierDeliveryCompletions.NativeDetail.from(detail);
        var event = new CompletedDeliveryOccurrences.Event(UUID.randomUUID(), 1, UUID.randomUUID(),
            binding, assignment, UUID.randomUUID(), UUID.randomUUID(), Instant.EPOCH);
        for (boolean replayed : List.of(false, true)) {
            var receipt = new CourierDeliveryCompletions.Receipt(event.attemptId(), binding.parcelId(),
                2, replayed, Instant.EPOCH);
            var result = new CourierDeliveryCompletions.NativeCompletion(nativeDetail, receipt);
            var wire = mapper.readTree(mapper.writeValueAsString(result));
            assertEquals(Set.of("detail", "receipt"), wire.propertyNames());
            assertEquals(Set.of("assignmentId", "assignmentVersion", "parcelId", "shipmentId",
                "completionVersion", "state", "acceptedPodId", "deliveredAt"), wire.get("detail").propertyNames());
            assertEquals(Set.of("operationId", "targetId", "committedVersion", "replayed", "recordedAt"),
                wire.get("receipt").propertyNames());
        }
        var retained = mapper.readTree(mapper.writeValueAsString(event));
        assertEquals(Set.of("id", "position", "attemptId", "binding", "assignment",
            "releaseMovementId", "courierId", "occurredAt"), retained.propertyNames());
        assertEquals(Set.of("parcelId", "shipmentId"), retained.get("binding").propertyNames());
        assertEquals(Set.of("assignmentId", "assignmentVersion"), retained.get("assignment").propertyNames());
    }

    @Test void serverReceiptsRejectOriginalKeyWrongTargetAndWrongCommandVersion() {
        UUID original = UUID.randomUUID(), server = UUID.randomUUID(), pod = UUID.randomUUID(), parcel = UUID.randomUUID();
        var reserved = new CourierDeliveryCompletions.Receipt(server, pod, 1, false, Instant.EPOCH);
        assertSame(reserved, reserved.requireBinding(CourierDeliveryCompletions.Operation.RESERVE, original, pod, parcel));
        assertSame(reserved, reserved.requireBinding(CourierDeliveryCompletions.Operation.ACCEPT, original, pod, parcel));
        var replay = new CourierDeliveryCompletions.Receipt(server, pod, 1, true, Instant.EPOCH);
        assertEquals(reserved.operationId(), replay.operationId()); assertEquals(reserved.recordedAt(), replay.recordedAt());
        assertThrows(IllegalArgumentException.class, () -> reserved.requireBinding(CourierDeliveryCompletions.Operation.RESERVE, server, pod, parcel));
        assertThrows(IllegalArgumentException.class, () -> reserved.requireBinding(CourierDeliveryCompletions.Operation.RESERVE, original, UUID.randomUUID(), parcel));
        assertThrows(IllegalArgumentException.class, () -> reserved.requireBinding(CourierDeliveryCompletions.Operation.COMPLETE, original, pod, parcel));
        var complete = new CourierDeliveryCompletions.Receipt(server, parcel, 2, false, Instant.EPOCH);
        assertSame(complete, complete.requireBinding(CourierDeliveryCompletions.Operation.COMPLETE, original, pod, parcel));
    }
    @Test void nativeProjectionCannotSerializeServerObjectContentOrOpaqueCapabilities() throws Exception {
        UUID object = UUID.randomUUID(), pod = UUID.randomUUID(), operation = UUID.randomUUID();
        var content = new CourierDeliveryCompletions.Content("image/png", 64, "a".repeat(64));
        var receipt = new CourierDeliveryCompletions.Receipt(operation, pod, 1, true, Instant.EPOCH);
        var internal = new CourierDeliveryCompletions.Reservation(pod, object, content, Instant.EPOCH.plusSeconds(30), receipt);
        var mapper = JsonMapper.builder().build(); String wire = mapper.writeValueAsString(CourierDeliveryCompletions.NativeReservation.from(internal));
        assertEquals(Set.of("podId", "expiresAt", "receipt"), mapper.readTree(wire).propertyNames());
        for (String privateValue : List.of(object.toString(), "serverObjectId", "expectedContent", "sha256", "screenedAt", "UploadPermit", "InspectedPod")) assertFalse(wire.contains(privateValue));
        assertEquals(pod.toString(), mapper.readTree(wire).get("podId").asString());
    }
}
