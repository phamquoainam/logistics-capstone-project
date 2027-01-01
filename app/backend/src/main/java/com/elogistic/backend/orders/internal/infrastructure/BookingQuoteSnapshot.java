package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.pricing.api.BusinessQuotes;
import com.elogistic.backend.pricing.api.PickupSelection;
import com.elogistic.backend.pricing.api.PilotQuotes;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Private persistence only. Default Quote serialization omits internal scheduling references. */
final class BookingQuoteSnapshot {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private BookingQuoteSnapshot() {}

    static String encode(PilotQuotes.Quote quote) {
        return encode(quote, quote.route(), quote.pickupSelection(), quote.codSelection());
    }

    static String encode(BusinessQuotes.Quote quote) {
        return encode(quote, quote.route(), quote.pickupSelection(), quote.codSelection());
    }

    private static String encode(Object quote, PilotQuotes.Route route, PickupSelection pickup, BusinessQuotes.CodSelection cod) {
        if (route == null || (pickup == null) != (route.dropOffCode() != null))
            throw new IllegalStateException("BOOKING_METHOD_MISMATCH");
        if (pickup == null && cod == null) return JSON.writeValueAsString(quote);
        if (pickup != null && !pickup.areaCode().equals(route.originCode())) throw new IllegalStateException("BOOKING_ROUTE_MISMATCH");
        ObjectNode snapshot = JSON.valueToTree(quote);
        if (pickup != null) snapshot.set("pickupSelection", JSON.valueToTree(pickup));
        if (cod != null) snapshot.set("codSelection", JSON.valueToTree(cod));
        return JSON.writeValueAsString(snapshot);
    }
}
