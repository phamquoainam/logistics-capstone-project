package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.merchant.api.customer.PilotCoverage;
import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.workflow.internal.application.port.PublicShippingReads;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Only approved simulation facts; anonymous estimates cannot authorize online Booking. */
@RestController @Profile("customer")
public final class PublicShippingHttp {
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private final PilotCoverage coverage;
    private final PublicPilotEstimates estimates;
    private final PublicShippingReads read;
    private final String origin;
    public PublicShippingHttp(PublicShippingReads read, PilotCoverage coverage, PublicPilotEstimates estimates,
                              @Value("${identity.security.origin}") String origin) {
        this.coverage = coverage; this.estimates = estimates; this.origin = origin;
        this.read = read;
    }
    private void boundary(HttpServletRequest request, boolean submit) {
        var origins = Collections.list(request.getHeaders("Origin"));
        if (!request.isSecure() || origins.size() > 1 || (submit && origins.isEmpty())
                || (!origins.isEmpty() && !origin.equals(origins.getFirst()))) throw new Failure(403, "ORIGIN_REJECTED");
        if (request.getQueryString() != null) throw new Failure(400, "VALIDATION_FAILED");
    }
    private <T> ResponseEntity<T> result(Supplier<T> operation) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header("X-Content-Type-Options", "nosniff").header("Referrer-Policy", "no-referrer")
            .body(read.read(operation));
    }
    @GetMapping("/api/v1/public/shipping/catalog")
    public ResponseEntity<Map<String,Object>> catalog(HttpServletRequest request) {
        boundary(request, false);
        return result(() -> {
            var tariff = estimates.rules();
            var catalog = new LinkedHashMap<String,Object>(Map.of("kind", "PUBLIC_SIMULATION_CATALOG", "simulation", true,
                "serviceCode", "ROAD_STANDARD", "coverage", coverage.publicCatalog(),
                "tariff", tariff, "bookingAllowed", false));
            var comparisons = estimates.comparisonServices(tariff);
            if (!comparisons.isEmpty()) catalog.put("comparisonServices", comparisons);
            return catalog;
        });
    }
    @PostMapping("/api/v1/public/shipping/estimates")
    public ResponseEntity<PublicPilotEstimates.Estimate> estimate(HttpServletRequest request) throws IOException {
        boundary(request, true);
        // Enforce the current tariff's parcel ceiling, including D1's five-parcel pilot limit.
        // The calculation revalidates the complete policy in its own read-only transaction.
        int maximumParcels = read.read(() -> estimates.rules().maxParcels());
        if (request.getContentType() == null || !request.getContentType().split(";", 2)[0].equalsIgnoreCase("application/json")) throw new Failure(400, "VALIDATION_FAILED");
        byte[] bytes = request.getInputStream().readNBytes(4097);
        try {
            if (bytes.length > 4096) throw new Failure(400, "VALIDATION_FAILED");
            JsonNode body;
            try { body = JSON.readTree(bytes); } catch (RuntimeException invalid) { throw new Failure(400, "VALIDATION_FAILED"); }
            if (body == null || !body.isObject()) throw new Failure(400, "VALIDATION_FAILED");
            var fields = new HashSet<>(body.propertyNames());
            var code = body.get("serviceCode");
            if (fields.remove("serviceCode") && (!code.isString() || !Set.of("ROAD_STANDARD", "ROAD_ECO", "ROAD_EXPRESS").contains(code.asString())))
                throw new Failure(400, "VALIDATION_FAILED");
            String selected = code == null ? "ROAD_STANDARD" : code.asString();
            if (!fields.equals(Set.of("originCode", "destinationCode", "ordinaryGoodsConfirmed", "parcels"))
                || !body.get("originCode").isString() || !body.get("destinationCode").isString()
                || !body.get("ordinaryGoodsConfirmed").isBoolean() || !body.get("parcels").isArray()
                || body.get("parcels").size() < 1 || body.get("parcels").size() > maximumParcels) throw new Failure(400, "VALIDATION_FAILED");
            if (!body.get("ordinaryGoodsConfirmed").asBoolean()) throw new Failure(409, "ORDINARY_GOODS_REQUIRED");
            List<PilotQuotes.Parcel> parcels = new ArrayList<>();
            for (var parcel : body.get("parcels")) {
                if (!parcel.isObject() || !parcel.propertyNames().equals(Set.of("weightGrams", "lengthMm", "widthMm", "heightMm"))) throw new Failure(400, "VALIDATION_FAILED");
                for (var field : parcel.properties()) if (!field.getValue().isIntegralNumber() || !field.getValue().canConvertToLong()) throw new Failure(400, "VALIDATION_FAILED");
                parcels.add(new PilotQuotes.Parcel(parcel.get("weightGrams").asLong(), parcel.get("lengthMm").asLong(), parcel.get("widthMm").asLong(), parcel.get("heightMm").asLong()));
            }
            String from = body.get("originCode").asString(), to = body.get("destinationCode").asString();
            if (!from.matches("[A-Z0-9-]{1,32}") || !to.matches("[A-Z0-9-]{1,32}")) throw new Failure(400, "VALIDATION_FAILED");
            return result(() -> {
                var route = coverage.publicCatalog().routes().stream().filter(r -> r.originCode().equals(from) && r.destinationCode().equals(to))
                    .findFirst().orElseThrow(() -> new Failure(409, "UNSUPPORTED_ROUTE"));
                return estimates.estimate(selected, route.classification(), List.copyOf(parcels));
            });
        } finally { Arrays.fill(bytes, (byte) 0); }
    }
    private static final class Failure extends RuntimeException {
        final int status; final String code;
        Failure(int status, String code) { super(code); this.status = status; this.code = code; }
    }
    @ExceptionHandler(Failure.class) ResponseEntity<Map<String,Object>> rejected(Failure failure) { return error(failure.status, failure.code); }
    @ExceptionHandler(PilotQuoteFailure.class) ResponseEntity<Map<String,Object>> pricing(PilotQuoteFailure failure) {
        return error(failure.code() == PilotQuoteFailure.Code.PILOT_DISABLED ? 503 : 409, failure.code().name());
    }
    @ExceptionHandler({IllegalStateException.class, org.springframework.dao.DataAccessException.class})
    ResponseEntity<Map<String,Object>> unavailable(RuntimeException failure) { return error(503, "SERVICE_UNAVAILABLE"); }
    private static ResponseEntity<Map<String,Object>> error(int status, String code) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Map.of("code", code, "requestId", UUID.randomUUID()));
    }
}
