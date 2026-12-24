package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.merchant.api.CoverageAdministration;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.SenderPickupRequests.Command;
import com.elogistic.backend.orders.api.SenderPickupRequests.Operation;
import com.elogistic.backend.workflow.internal.PickupManagement;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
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
        return pickup == null ? null : selected(pickup);
    }

    private static PickupSelection.Choice selected(JsonNode pickup) {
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

    static void noQuery(HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw problem(400,"VALIDATION_FAILED");
    }

    static int page(HttpServletRequest request) {
        if (request.getParameterMap().isEmpty()) return 0;
        var values = request.getParameterValues("page");
        if (request.getParameterMap().size()!=1 || values==null || values.length!=1
                || !values[0].matches("0|[1-9][0-9]{0,3}")) throw problem(400,"VALIDATION_FAILED");
        return Integer.parseInt(values[0]);
    }

    static Command command(UUID key, long expected, JsonNode body) {
        try {
            if (body.isEmpty()) return new Command(key,expected,Operation.CANCEL,null);
            var choice = selected(body);
            return new Command(key,expected,Operation.RESCHEDULE,new Ref(choice.slotId(),choice.slotVersion()));
        } catch (IllegalArgumentException invalid) {
            throw problem(400,"VALIDATION_FAILED");
        }
    }

    static ResponseEntity<PickupManagement.Status> status(PickupManagement.Status status) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag("\"v"+status.version()+"\"").body(status);
    }

    static <T> ResponseEntity<T> response(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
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
            if ("PICKUP_STALE".equals(failure.getMessage())) throw problem(409,"PRECONDITION_STALE");
            if ("PICKUP_KEY_CONFLICT".equals(failure.getMessage())) throw problem(409,"IDEMPOTENCY_CONFLICT");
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

    static Map<String,Object> shipmentView(Object shipment, Object obligation, PickupSelection selected) {
        if (selected == null) return Map.of("simulation", true, "shipment", shipment, "obligation", obligation);
        return Map.of("simulation", true, "shipment", shipment, "obligation", obligation, "pickup", summary(selected));
    }

    static Map<String,Object> summary(PickupSelection selected) {
        return Map.of("startsAt", selected.startsAt(), "endsAt", selected.endsAt(), "zoneId", selected.zoneId(),
                "surchargeVnd", selected.surchargeVnd());
    }
}
