package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.merchant.api.CoverageAdministration;
import com.elogistic.backend.pricing.api.PickupSelection;
import com.elogistic.backend.pricing.api.PilotQuotes;
import com.elogistic.backend.workflow.internal.PickupBookingWorkflow;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Sender transport only. Station, service and tariff are resolved server-side. */
final class PickupShipping {
    private PickupShipping() {}

    static final Set<String> QUOTE = Set.of("originCode", "destinationCode", "ordinaryGoodsConfirmed");
    private static final Set<String> PICKUP = Set.of("originCode", "destinationCode", "ordinaryGoodsConfirmed", "pickup");

    record Query(String origin, String destination, int page) {}

    static Query query(jakarta.servlet.http.HttpServletRequest request) {
        var params = request.getParameterMap();
        if (!Set.of("originCode","destinationCode","page").containsAll(params.keySet())
                || params.values().stream().anyMatch(values -> values.length != 1))
            throw problem(400, "VALIDATION_FAILED");
        String origin = request.getParameter("originCode");
        String destination = request.getParameter("destinationCode");
        String page = request.getParameter("page");
        if (origin == null || destination == null || origin.isBlank() || destination.isBlank()
                || origin.length() > 32 || destination.length() > 32
                || page != null && !page.matches("0|[1-9][0-9]{0,3}")) throw problem(400, "VALIDATION_FAILED");
        return new Query(origin, destination, page == null ? 0 : Integer.parseInt(page));
    }

    static boolean validShape(JsonNode value, Set<String> expected) {
        return value != null && value.isObject() && (value.propertyNames().equals(expected)
                || QUOTE.equals(expected) && value.propertyNames().equals(PICKUP));
    }

    static PickupSelection.Choice choice(JsonNode body) {
        if (!validShape(body, QUOTE) || !body.get("originCode").isString()
                || !body.get("destinationCode").isString() || !body.get("ordinaryGoodsConfirmed").isBoolean())
            throw problem(400, "VALIDATION_FAILED");
        var pickup = body.get("pickup");
        if (pickup == null) return null;
        if (!pickup.isObject() || !pickup.propertyNames().equals(Set.of("slotId", "slotVersion"))
                || !pickup.get("slotId").isString() || !pickup.get("slotVersion").isIntegralNumber())
            throw problem(400, "VALIDATION_FAILED");
        try {
            var slot = UUID.fromString(pickup.get("slotId").asString());
            long version = Long.parseLong(pickup.get("slotVersion").toString());
            if (!slot.toString().equals(pickup.get("slotId").asString()) || version > 9007199254740991L)
                throw new IllegalArgumentException();
            return new PickupSelection.Choice(slot, version);
        } catch (IllegalArgumentException invalid) {
            throw problem(400, "VALIDATION_FAILED");
        }
    }

    static PilotQuotes.Route route(PilotQuotes.Route catalog) {
        return new PilotQuotes.Route(catalog.datasetVersion(), catalog.originCode(), catalog.destinationCode(),
                catalog.classification(), null);
    }

    static PickupBookingWorkflow require(PickupBookingWorkflow workflow) {
        if (workflow == null) throw problem(503, "PICKUP_UNAVAILABLE");
        return workflow;
    }

    static <T> T execute(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (CoverageAdministration.Failure unavailable) {
            throw problem(503, "PICKUP_UNAVAILABLE");
        } catch (IllegalStateException failure) {
            if ("PICKUP_SLOT_UNAVAILABLE".equals(failure.getMessage()))
                throw problem(409, "PICKUP_SLOT_UNAVAILABLE");
            if (failure.getMessage() != null && failure.getMessage().startsWith("PICKUP_"))
                throw problem(503, "PICKUP_UNAVAILABLE");
            throw failure;
        }
    }

    static Map<String,Object> quoteView(Object quote, PickupSelection selected, boolean usable, Instant now) {
        if (selected == null) return Map.of("quote", quote, "usable", usable, "serverTime", now);
        return Map.of("quote", quote, "usable", usable, "serverTime", now, "pickup", summary(selected));
    }

    static Map<String,Object> summary(PickupSelection selected) {
        return Map.of("startsAt", selected.startsAt(), "endsAt", selected.endsAt(), "zoneId", selected.zoneId(),
                "surchargeVnd", selected.surchargeVnd());
    }
}
