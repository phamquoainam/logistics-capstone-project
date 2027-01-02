package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.internal.infrastructure.DeliveryAssignmentNativePostgresCases.Terminal;
import com.elogistic.backend.orders.api.StationParcelReads.Label;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.identity.internal.infrastructure.DeliveryAssignmentNativePostgresCases.assertHandbackHistory;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HandbackTerminalHistoryTests {
    @Test void handbackRequiresBothOriginalHistoriesWithNoTerminalOutcome() {
        UUID shipment = UUID.randomUUID(), p = UUID.randomUUID(), q = UUID.randomUUID();
        var first = new Label(p, shipment, "first");
        var second = new Label(q, shipment, "second");
        var pair = List.of(first, second);
        var a = new Terminal(shipment, p, 1, "NONE");
        var b = new Terminal(shipment, q, 1, "NONE");
        var delivered = new Terminal(shipment, q, 2, "DELIVERED");
        assertHandbackHistory(pair, List.of(b, a));
        assertThrows(AssertionError.class, () -> assertHandbackHistory(List.of(first, first), List.of(a, a)));
        for (var rows : List.of(List.of(a), List.of(a, a), List.of(a, b, delivered), List.of(a, delivered),
                List.of(a, new Terminal(p, q, 1, "NONE")), List.of(a, new Terminal(shipment, q, 1, "DELIVERED")),
                List.of(a, new Terminal(shipment, q, 2, "NONE")), List.of(a, b, b))) {
            assertThrows(AssertionError.class, () -> assertHandbackHistory(pair, rows));
        }
    }
}
