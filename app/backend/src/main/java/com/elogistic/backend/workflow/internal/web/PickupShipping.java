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
import com.elogistic.backend.pricing.api.RoadService;
import com.elogistic.backend.merchant.api.customer.PilotCoverage;
import com.elogistic.backend.identity.api.customer.CustomerAdmission;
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
    private static final Set<String> QUOTE_FIELDS = Set.of("originCode","destinationCode","ordinaryGoodsConfirmed",
            "pickup","serviceCode","codAmountVnd");

    static void offers(Map<String,Object> result, Map<RoadService,PilotQuotes.Rules> rates,
                       PilotCoverage coverage,CustomerAdmission.Context context) {
        if (result.get("tariff") instanceof PilotQuotes.Rules standard && standard.local()!=null
            && !coverage.published(context,RoadService.ROAD_STANDARD.name(),"SIM-A1","SIM-A3"))
            result.put("tariff", standard.withoutLocal());
        if (rates.isEmpty()) return;
        var published=new java.util.EnumMap<RoadService,PilotQuotes.Rules>(RoadService.class);
        rates.forEach((service,rules)->{
            if (coverage.published(context,service.name(),"SIM-A1","SIM-A2")) {
                boolean local=rules.local()!=null && coverage.published(context,service.name(),"SIM-A1","SIM-A3");
                published.put(service,local ? rules : rules.withoutLocal());
            }
        });
        if (!published.isEmpty()) result.put("dropOffOffers",published);
    }

    static RoadService service(JsonNode body) {
        if (!body.has("serviceCode")) return null;
        if (!body.get("serviceCode").isString() || !validShape(body,QUOTE))
            throw problem(400,"VALIDATION_FAILED");
        return extraService(body.get("serviceCode").asString());
    }

    static RoadService quotedService(PickupSelection selection) {
        return RoadService.ROAD_STANDARD.name().equals(selection.serviceCode())
                ? null : extraService(selection.serviceCode());
    }

    private static RoadService extraService(String code) {
        return switch (code) {
            case "ROAD_ECO" -> RoadService.ROAD_ECO;
            case "ROAD_EXPRESS" -> RoadService.ROAD_EXPRESS;
            default -> throw problem(400,"VALIDATION_FAILED");
        };
    }

    record Query(String origin, String destination, int page, RoadService service) {}

    static void requireRoadOptions(PickupBookingWorkflow pickup, RoadService service, PilotQuotes.Route route) {
        if (service == null) return;
        if (pickup == null || !pickup.roadOptions() || !"SIM-A1".equals(route.originCode())
                || !"SIM-A2".equals(route.destinationCode()) || !"INTRA".equals(route.classification()))
            throw problem(400,"VALIDATION_FAILED");
    }

    static Query query(jakarta.servlet.http.HttpServletRequest request) {
        var params = request.getParameterMap();
        if (!Set.of("originCode","destinationCode","page","serviceCode").containsAll(params.keySet())
                || params.values().stream().anyMatch(values -> values.length != 1))
            throw problem(400, "VALIDATION_FAILED");
        String origin = request.getParameter("originCode");
        String destination = request.getParameter("destinationCode");
        String page = request.getParameter("page");
        if (origin == null || destination == null || origin.isBlank() || destination.isBlank()
                || origin.length() > 32 || destination.length() > 32
                || page != null && !page.matches("0|[1-9][0-9]{0,3}")) throw problem(400, "VALIDATION_FAILED");
        String code = request.getParameter("serviceCode");
        return new Query(origin, destination, page == null ? 0 : Integer.parseInt(page), code == null ? null : extraService(code));
    }

    static boolean validShape(JsonNode value, Set<String> expected) {
        return value != null && value.isObject() && (value.propertyNames().equals(expected)
                || QUOTE.equals(expected) && value.propertyNames().containsAll(QUOTE)
                    && QUOTE_FIELDS.containsAll(value.propertyNames()));
    }

    static Long codAmount(JsonNode body) {
        var amount = body.get("codAmountVnd");
        if (amount == null) return null;
        if (!amount.isIntegralNumber() || !amount.canConvertToLong() || amount.longValue() <= 0)
            throw problem(400,"VALIDATION_FAILED");
        return amount.longValue();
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

    static Map<String,Object> withCod(Map<String,Object> view, Long amount) {
        if (amount == null) return view;
        var result = new java.util.LinkedHashMap<>(view);
        result.put("codAmountVnd", amount);
        return result;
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
