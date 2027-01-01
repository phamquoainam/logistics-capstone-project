package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.pricing.api.PickupSelection;
import com.elogistic.backend.pricing.api.PilotQuotes;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class PickupShippingTests {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final UUID id = UUID.randomUUID();

    private PickupSelection.Choice parse(String addition) {
        return PickupShipping.choice(mapper.readTree("{\"originCode\":\"A\",\"destinationCode\":\"B\","
                + "\"ordinaryGoodsConfirmed\":true" + addition + "}"));
    }

    @Test void roadServicePreservesPickupAndExplicitCodWithoutAddingBookingFields() {
        var base = Map.of("originCode","SIM-A1","destinationCode","SIM-A2","ordinaryGoodsConfirmed",true);
        for (var code : java.util.List.of("ROAD_ECO","ROAD_EXPRESS")) {
            var body = mapper.valueToTree(base).deepCopy();
            var json = (tools.jackson.databind.node.ObjectNode) body;
            json.put("serviceCode",code);
            json.putObject("pickup").put("slotId",id.toString()).put("slotVersion",2);
            assertEquals(code,PickupShipping.service(json).name());
            assertEquals(new PickupSelection.Choice(id,2),PickupShipping.choice(json));
            json.put("codAmountVnd",345678);
            assertEquals(code,PickupShipping.service(json).name());
            assertEquals(new PickupSelection.Choice(id,2),PickupShipping.choice(json));
            assertEquals(345678L, PickupShipping.codAmount(json));
            assertFalse(PickupShipping.validShape(json,Set.of("quoteId")));
            json.remove("pickup");
            assertEquals(code,PickupShipping.service(json).name());
            json.put("serviceCode","ROAD_UNKNOWN");
            assertThrows(CustomerProfileHttp.HttpProblem.class,()->PickupShipping.service(json));
        }
    }

    @Test void exactSlotChoiceDistinguishesPickupFromLegacyDropOff() {
        assertNull(parse(""));
        String json = mapper.writeValueAsString(Map.of("slotId", id, "slotVersion", 2));
        assertEquals(new PickupSelection.Choice(id,2),parse(",\"pickup\":"+json));
        var catalog = new PilotQuotes.Route("dataset","A","B","INTRA","station");
        assertNull(PickupShipping.route(catalog).dropOffCode());
        assertEquals("station",catalog.dropOffCode());
        assertFalse(PickupShipping.validShape(mapper.readTree("{\"quoteId\":\"id\",\"pickup\":"+json+"}"),
                Set.of("quoteId")));
    }

    @Test void invalidOrCallerPricedSelectionsCannotFallBackToDropOff() {
        for (String extra : new String[]{",\"slotId\":\"bad\"",",\"pickup\":null",",\"pickup\":{}",
                ",\"pickup\":{\"slotId\":\""+id+"\",\"slotVersion\":1,\"stationId\":\""+id+"\"}",
                ",\"pickup\":{\"slotId\":\""+id+"\",\"slotVersion\":1,\"surchargeVnd\":0}"})
            assertEquals(400,assertThrows(CustomerProfileHttp.HttpProblem.class,() -> parse(extra)).status);
        for (String bad : new String[]{"0","-1","1.0","\"1\"","9007199254740992","null","true"})
            assertThrows(CustomerProfileHttp.HttpProblem.class,
                    () -> parse(",\"pickup\":{\"slotId\":\""+id+"\",\"slotVersion\":"+bad+"}"));
    }

    @Test void quoteResponsesHideRoutingProofAndFailuresDoNotExposeInternalData() {
        var now=Instant.EPOCH;
        var quote=Map.of("example","value");
        assertEquals(Set.of("quote","usable","serverTime"),PickupShipping.quoteView(quote,null,true,now).keySet());
        var selected = new PickupSelection(id,1,"TEST","A","ROAD_STANDARD","UTC",
                "2027-01-01T00:00:00.000000Z","2027-01-01T01:00:00.000000Z",UUID.randomUUID(),3,
                UUID.randomUUID(),7,"policy",0L);
        assertEquals(Set.of("startsAt","endsAt","zoneId","surchargeVnd"),PickupShipping.summary(selected).keySet());
        var shipment = Map.of("id", UUID.randomUUID());
        var obligation = Map.of("state", "UNPAID");
        var booked = PickupShipping.shipmentView(shipment, obligation, selected);
        assertEquals(Set.of("simulation", "shipment", "obligation", "pickup"), booked.keySet());
        assertSame(shipment, booked.get("shipment"));assertSame(obligation, booked.get("obligation"));
        assertEquals(PickupShipping.summary(selected), booked.get("pickup"));
        assertEquals(Set.of("simulation", "shipment", "obligation"),
                PickupShipping.shipmentView(shipment, obligation, null).keySet());
        assertEquals(503,assertThrows(CustomerProfileHttp.HttpProblem.class,() -> PickupShipping.require(null)).status);
        assertEquals(409,assertThrows(CustomerProfileHttp.HttpProblem.class,() ->
                PickupShipping.execute(() -> { throw new IllegalStateException("PICKUP_SLOT_UNAVAILABLE"); })).status);
        var error = assertThrows(CustomerProfileHttp.HttpProblem.class,() ->
                PickupShipping.execute(() -> { throw new IllegalStateException("PICKUP_OFFER_UNAVAILABLE"); }));
        assertEquals("PICKUP_UNAVAILABLE",error.getMessage());
        assertThrows(SecurityException.class,() -> PickupShipping.execute(() -> { throw new SecurityException(); }));
    }
}
