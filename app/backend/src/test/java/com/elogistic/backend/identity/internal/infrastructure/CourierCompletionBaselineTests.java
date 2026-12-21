package com.elogistic.backend.identity.internal.infrastructure;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CourierCompletionBaselineTests {
    @Test void keepsCodAndUnrelatedTablesWhenRemovingOnlyNativeDeliveryWrites() {
        var retained = Map.of(
            "commercial:orders.cod_delivery_attempt", "EMPTY",
            "commercial:finance.cod_collection", "EMPTY",
            "commercial:finance.cod_collection_item", "EMPTY",
            "commercial:finance.cod_obligation", "obligation",
            "commercial:orders.delivery_attempt_history", "history",
            "commercial:orders.delivery_pod_evidence_audit", "audit",
            "commercial:orders.delivery_pod_reservation_history", "reservation",
            "commercial:orders.terminal_delivery_revision_archive", "archive",
            "commercial:dispatch.delivery_attempt", "other-schema",
            "priorMovements", "custody");
        var snapshot = new TreeMap<>(retained);
        for (var key : Set.of("commercial:orders.delivery_pod_reservation",
                "commercial:orders.delivery_pod_evidence", "commercial:orders.delivery_attempt",
                "commercial:orders.terminal_delivery_revision", "orders.terminal_delivery_revision")) {
            snapshot.put(key, "before");
        }
        var original = Map.copyOf(snapshot);
        var actual = CourierCompletionWriterPostgresCases.completionBaseline(snapshot);
        assertEquals(retained, actual);
        assertEquals(original, snapshot);
    }

    @Test void neitherInventsMissingEvidenceNorMasksAPreviousCodWrite() {
        var key = "commercial:orders.cod_delivery_attempt";
        assertFalse(CourierCompletionWriterPostgresCases.completionBaseline(Map.of()).containsKey(key));
        var before = Map.of(key, "previous-attempt");
        assertEquals(before, CourierCompletionWriterPostgresCases.completionBaseline(before));
    }
}
