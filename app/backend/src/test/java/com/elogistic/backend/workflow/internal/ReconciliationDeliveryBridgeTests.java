package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.Item;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.Receipt;
import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads.Timing;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class ReconciliationDeliveryBridgeTests {
    @Test void forwardsOnlyExactReceiptMembersAndUsesTheLaterTerminalPosting() {
        var holder = new Object();
        var at = Instant.parse("2026-12-17T16:59:59Z");
        var item = new Item(randomUUID(),randomUUID(),randomUUID());
        var original = new Receipt(randomUUID(),randomUUID(),randomUUID(),randomUUID(),
                randomUUID(),randomUUID(),at,List.of(item));
        var bridge = new ReconciliationDeliveryBridge(access -> {
            var input = access.requireCurrent(holder);
            assertEquals(original.collection(),input.receipt());
            assertEquals(original.group(),input.group());
            assertEquals(original.organization(),input.organization());
            assertEquals(original.courier(),input.courier());
            assertEquals(original.obligation(),input.obligation());
            assertEquals(original.shipment(),input.shipment());
            assertEquals(at,input.collectedAt());
            assertEquals(1,input.items().size());
            assertEquals(item.parcel(),input.items().getFirst().parcel());
            assertEquals(item.attempt(),input.items().getFirst().attempt());
            assertEquals(item.pod(),input.items().getFirst().pod());
            return List.of(new Timing(item.parcel(),at,at,at.plusSeconds(1),at.minusSeconds(1),at));
        });
        var row = bridge.verify(resource -> {
            assertSame(holder,resource);
            return original;
        }).getFirst();
        assertEquals(at.plusSeconds(1),row.deliveryRecordedAt());
        assertEquals(at,row.deliveredAt());
        assertEquals(at.minusSeconds(1),row.podAcceptedAt());
        assertEquals(at,row.podRecordedAt());
        assertFalse(row.toString().contains(item.parcel().toString()));
        assertThrows(SecurityException.class, () -> bridge.verify(r -> { throw new SecurityException(); }));
    }
}
