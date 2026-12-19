package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Handback;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Selection;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class ReturnPlanningTests {
    private final UUID shipment = UUID.randomUUID();
    private final Revision action = new Revision(UUID.randomUUID(), 2);
    private final Handback low = handback("7fffffff-ffff-ffff-ffff-ffffffffffff");
    private final Handback high = handback("80000000-0000-0000-0000-000000000000");
    private final Selection selected = new Selection(action, shipment, List.of(high.parcel(), low.parcel()));

    private Handback handback(String parcel) {
        return new Handback(new Binding(UUID.fromString(parcel), shipment), new Revision(UUID.randomUUID(), 1), UUID.randomUUID());
    }

    @Test void retainsParcelDesignationAndReceiptInPostgresOrder() {
        var body = JdbcStationHandbackJournal.planningInput(selected, List.of(high, low));
        var json = JsonMapper.builder().build().readTree(body);
        assertEquals(action.id().toString(), json.get("actionId").asString());
        assertEquals(2, json.get("revision").asInt());
        assertEquals(shipment.toString(), json.get("shipmentId").asString());
        var expected = json.get("expected");
        assertEquals(2, expected.size());
        for (int index = 0; index < 2; index++) {
            var item = index == 0 ? low : high;
            var row = expected.get(index);
            assertEquals(4, row.size());
            assertEquals(item.parcel().parcelId().toString(), row.get("parcelId").asString());
            assertEquals(item.designation().id().toString(), row.get("designationId").asString());
            assertEquals(item.designation().version(), row.get("designationVersion").asLong());
            assertEquals(item.receiptId().toString(), row.get("receiptId").asString());
        }
    }

    @Test void refusesMissingRepeatedForeignAndOtherDecisionRevisions() {
        var foreign = new Handback(new Binding(high.parcel().parcelId(), UUID.randomUUID()),
                high.designation(), high.receiptId());
        for (var rows : List.of(List.of(low), List.of(high, high), List.of(low, foreign)))
            assertThrows(IllegalStateException.class, () -> JdbcStationHandbackJournal.planningInput(selected, rows));
        var later = new Selection(new Revision(action.id(), 3), shipment, selected.parcels());
        assertThrows(IllegalStateException.class, () -> JdbcStationHandbackJournal.planningInput(later, List.of(low, high)));
    }
}
