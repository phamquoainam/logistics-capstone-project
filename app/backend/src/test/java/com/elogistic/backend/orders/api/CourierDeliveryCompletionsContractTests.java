package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Actual ABI/response contract; no writer, released permission or AV fixture is acceptance. */
class CourierDeliveryCompletionsContractTests {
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
