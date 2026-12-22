package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupStationReceiving.Detail;
import com.elogistic.backend.dispatch.api.PickupStationReceiving.Receipt;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Isolated full-JAR Pickup test callback. The owner supplies real workflow clients and cleanup.
 * No account, grant, extension, automatic COLLECT, handover, or claim of device acceptance here. */
final class PickupNativeHttpsRuntime {
    private PickupNativeHttpsRuntime() {}

    record Assigned(Ref station, Ref request, Ref assignment, UUID shipment, UUID courier, Set<UUID> parcels) {
        Assigned {
            Objects.requireNonNull(station);
            Objects.requireNonNull(request);
            Objects.requireNonNull(assignment);
            Objects.requireNonNull(shipment);
            Objects.requireNonNull(courier);
            parcels = Set.copyOf(parcels);
            if (parcels.isEmpty()) throw new IllegalArgumentException("PICKUP_PARCELS_REQUIRED");
        }
        @Override public String toString() { return "Assigned[redacted]"; }
    }

    /** Bound before the first browser write from the existing Booking and roster. */
    record Plan(Ref station, Ref request, UUID shipment, UUID courier, Set<UUID> parcels) {
        Plan {
            Objects.requireNonNull(station);
            Objects.requireNonNull(request);
            parcels = Set.copyOf(parcels);
            if (parcels.size() != 2 || parcels.contains(new UUID(0, 0))
                    || List.of(shipment, courier).contains(new UUID(0, 0)))
                throw new IllegalArgumentException("PICKUP_TWO_LABEL_PLAN_REQUIRED");
        }
        void requireMatch(Assigned value) {
            if (!station.equals(value.station()) || !request.equals(value.request())
                    || !shipment.equals(value.shipment()) || !courier.equals(value.courier())
                    || !parcels.equals(value.parcels()) || value.assignment().version() != 1)
                throw new IllegalStateException("PICKUP_ASSIGNMENT_PLAN_MISMATCH");
        }
        @Override public String toString() { return "Plan[redacted]"; }
    }

    /** Exact paths only while the corresponding synchronous Web step is running.
     * The JAR always enforces the original session, station, key and payload. */
    static final class WebSteps {
        private static final JsonMapper JSON = JsonMapper.builder()
                .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
        private final Plan plan;
        private volatile com.elogistic.backend.dispatch.api.PickupStationReceiving.Selection receiving;
        private volatile Set<String> posts = Set.of();
        private boolean started;
        private Assigned assigned;

        WebSteps(Plan plan) { this.plan = Objects.requireNonNull(plan); }
        boolean permits(URI request) {
            return request.getRawQuery() == null && request.getRawPath().equals(request.getPath())
                    && posts.contains(request.getPath());
        }
        // Validate the planned cohort before relay. A mismatch after POST would be too late.
        boolean matches(URI uri, List<String> versions, byte[] bytes) {
            if (!permits(uri)) return false;
            try {
                var body = JSON.readTree(bytes);
                if (!body.isObject() || !body.path("stationVersion").isIntegralNumber()
                        || body.path("stationVersion").asLong(-1) != plan.station().version()) return false;
                if (uri.getPath().endsWith("/assignments"))
                    return body.size() == 2 && List.of("\"" + plan.request().version() + "\"").equals(versions)
                            && plan.courier().toString().equals(body.path("courierId").asString(""));
                var pending = receiving;
                if (pending == null || !same(body.path("request"), pending.request())
                        || !same(body.path("assignment"), pending.assignment())
                        || !same(body.path("attempt"), pending.attempt())) return false;
                if (uri.getPath().endsWith("/recovery")) return body.size() == 4;
                if (uri.getPath().endsWith("/confirm"))
                    return body.size() == 5 && body.path("scanIds").isArray()
                            && body.path("scanIds").size() == plan.parcels().size();
                String parcel = body.path("parcelId").asString("");
                return body.size() == 7 && plan.shipment().toString().equals(body.path("shipmentId").asString(""))
                        && plan.parcels().stream().anyMatch(id -> id.toString().equals(parcel))
                        && ("AP-P-" + parcel.replace("-", "")).equals(body.path("barcode").asString(""));
            } catch (RuntimeException malformed) {
                return false;
            }
        }

        private static boolean same(JsonNode value, Ref ref) {
            return value.isObject() && value.size() == 2 && ref.id().toString().equals(value.path("id").asString(""))
                    && value.path("version").isIntegralNumber() && value.path("version").asLong(-1) == ref.version();
        }

        private String site() { return "/api/v1/ops/sites/" + plan.station().id(); }

        Assigned assign(Journey journey, URI origin, Instant until) throws Exception {
            if (started) throw new IllegalStateException("PICKUP_ASSIGNMENT_ALREADY_STARTED");
            started = true;
            posts = Set.of(site() + "/pickup-requests/" + plan.request().id() + "/assignments");
            try {
                var result = journey.assign(origin, until);
                plan.requireMatch(result);
                assigned = result;
                return result;
            } finally { posts = Set.of(); }
        }

        Receipt receive(Journey journey, Detail pending) throws Exception {
            if (assigned == null) throw new IllegalStateException("PICKUP_ASSIGNMENT_REQUIRED");
            var original = assigned;
            assigned = null;
            requirePending(original, pending);
            String root = site() + "/pickup-receiving/" + pending.batch().selection().proofId();
            receiving = pending.batch().selection();
            posts = Set.of(root + "/scans", root + "/confirm", root + "/recovery");
            try {
                return journey.receiveAtStation(pending);
            } finally {
                posts = Set.of();
                receiving = null;
            }
        }
    }

    interface Journey {
        Assigned assign(URI origin, Instant deadline) throws Exception;
        void collectOnDevice(Assigned assigned, Instant deadline) throws Exception;
        Detail readPending(Assigned assigned) throws Exception;
        Receipt receiveAtStation(Detail pending) throws Exception;
        // Current authenticated GET item from the device. No session data leaves the consumer.
        JsonNode refreshOnDevice(Assigned assigned, Instant deadline) throws Exception;
    }

    private static final String PILOT = "shipping.pilot.";
    private static final Set<String> INPUTS = Set.of("cohort", "policy-version", "tariff-version", "surcharge-vnd",
            "effective-from", "effective-to", "courier-roster-json");

    static Map<String, Object> settings(Map<String, String> supplied, Instant now, Instant deadline) {
        var input = Map.copyOf(supplied);
        if (!input.keySet().equals(INPUTS) || !Set.of("PERSONAL", "BUSINESS").contains(input.get("cohort"))
                || !"0".equals(input.get("surcharge-vnd"))
                || input.values().stream().anyMatch(value -> value.isBlank() || !value.equals(value.strip())
                    || value.contains("${") || value.contains("\n") || value.contains("\r")))
            throw new IllegalArgumentException("EXPLICIT_PICKUP_INPUTS_REQUIRED");
        if (!now.isBefore(deadline) || Instant.parse(input.get("effective-from")).isAfter(now)
                || Instant.parse(input.get("effective-to")).isBefore(deadline))
            throw new IllegalArgumentException("PICKUP_POLICY_WINDOW_INVALID");
        // Only preflight the TEST envelope here. Dispatch owns parsing, shift validation and capacity.
        try {
            var roster = JsonMapper.builder().build().readTree(input.get("courier-roster-json"));
            if (!"TEST".equals(roster.path("environment").asString(""))
                    || !roster.path("shifts").isArray() || roster.path("shifts").isEmpty())
                throw new IllegalArgumentException();
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("PICKUP_TEST_ROSTER_REQUIRED");
        }
        var result = new HashMap<String, Object>();
        // PilotBookingConfiguration captures this at startup. Never carry Business intake over to Personal.
        result.put(PILOT + "business-intake-enabled", "BUSINESS".equals(input.get("cohort")));
        input.forEach((key, value) -> {
            if (!"cohort".equals(key)) result.put(PILOT + "pickup-" + key, value);
        });
        // The Pickup pool reads physical coverage through the existing TEST network configuration.
        // ProductionNetworkRequirements validates the paired switches. The Web relay stays Ops-only.
        for (String name : List.of("operations", "courier-native", "admin-dashboard")) {
            result.put("identity." + name + ".enabled", true);
            result.put("identity." + name + ".environment", "TEST");
        }
        result.put("dispatch.network-write.enabled", true);
        result.put("merchant.network-coverage-write.enabled", true);
        result.put(PILOT + "station-inventory-enabled", true);
        result.put(PILOT + "environment", "TEST");
        for (String name : List.of("pickup", "pickup-courier-roster", "pickup-assignment", "pickup-receiving",
                "courier-pickup-read", "courier-pickup-command", "courier-pickup-handover",
                "current-delivery-facts", "delivery-restrictions"))
            result.put(PILOT + name + "-enabled", true);
        result.put(PILOT + "current-delivery-facts-policy-reference", "M4-CURRENT-DELIVERY-FACTS-20261206");
        result.put(PILOT + "current-delivery-facts-policy-version", "1");
        result.put(PILOT + "delivery-restrictions-policy-reference", "M3-OPS09A-LOCAL-20261204");
        result.put(PILOT + "delivery-restrictions-policy-version", "1");
        return Map.copyOf(result);
    }

    static void exchange(Journey journey, URI origin, Instant deadline, Runnable current) throws Exception {
        exchange(journey, origin, deadline, current, null);
    }

    static void exchange(Journey journey, URI origin, Instant deadline, Runnable current, WebSteps web) throws Exception {
        current.run();
        var assigned = Objects.requireNonNull(web == null ? journey.assign(origin, deadline)
                : web.assign(journey, origin, deadline));
        current.run();
        journey.collectOnDevice(assigned, deadline);
        current.run();
        var pending = journey.readPending(assigned);
        requirePending(assigned, pending);
        current.run();
        requireHandover(journey.refreshOnDevice(assigned, deadline), assigned, pending, null);
        current.run();
        var receipt = web == null ? journey.receiveAtStation(pending) : web.receive(journey, pending);
        requireReceipt(assigned, pending, receipt);
        current.run();
        requireHandover(journey.refreshOnDevice(assigned, deadline), assigned, pending, receipt);
        current.run();
    }

    static void requireHandover(JsonNode item, Assigned assigned, Detail pending, Receipt receipt) {
        if (!item.isObject() || !Set.copyOf(item.propertyNames()).equals(Set.of("assignmentId", "assignmentVersion",
                "stationId", "parcelIds", "collectedAt", "receiptId", "receivedAt"))
                || !assigned.assignment().id().toString().equals(item.path("assignmentId").asString(""))
                || !item.path("assignmentVersion").isIntegralNumber()
                || item.path("assignmentVersion").asLong(-1) != assigned.assignment().version()
                || !assigned.station().id().toString().equals(item.path("stationId").asString(""))
                || !item.path("parcelIds").isArray()
                || !assigned.parcels().stream().map(UUID::toString).sorted().toList().equals(
                        item.path("parcelIds").valueStream().map(id -> id.asString("")).sorted().toList())
                || !pending.batch().recordedAt().equals(instant(item.path("collectedAt"))))
            throw new IllegalStateException("PICKUP_DEVICE_HANDOVER_MISMATCH");
        if (receipt == null) {
            if (!item.path("receiptId").isNull() || !item.path("receivedAt").isNull())
                throw new IllegalStateException("PICKUP_DEVICE_PENDING_REQUIRED");
        } else if (!receipt.receiptId().toString().equals(item.path("receiptId").asString(""))
                || !receipt.confirmedAt().equals(instant(item.path("receivedAt")))) {
            throw new IllegalStateException("PICKUP_DEVICE_RECEIPT_MISMATCH");
        }
    }

    private static Instant instant(JsonNode field) {
        try { return OffsetDateTime.parse(field.asString("")).toInstant(); }
        catch (DateTimeException invalid) { throw new IllegalStateException("PICKUP_DEVICE_TIME_INVALID"); }
    }

    static void requirePending(Assigned assigned, Detail pending) {
        var batch = pending.batch();
        var selected = batch.selection();
        var ids = new HashSet<UUID>();
        if (!pending.canConfirm() || batch.scanned() != 0 || batch.expected() != assigned.parcels().size()
                || !assigned.station().equals(selected.station()) || !assigned.request().equals(selected.request())
                || !assigned.assignment().equals(selected.assignment()) || !assigned.shipment().equals(batch.shipmentId())
                || !assigned.courier().equals(batch.courierId()) || batch.recordedAt() == null
                || pending.parcels().size() != batch.expected())
            throw new IllegalStateException("PICKUP_PENDING_PROOF_MISMATCH");
        for (var item : pending.parcels()) {
            if (item.scanId() != null || item.observedAt() != null || !ids.add(item.parcelId())
                    || !assigned.parcels().contains(item.parcelId()))
                throw new IllegalStateException("PICKUP_PENDING_PARCEL_MISMATCH");
        }
    }

    static void requireReceipt(Assigned assigned, Detail pending, Receipt receipt) {
        var batch = pending.batch();
        var selected = batch.selection();
        if (receipt.receiptId() == null || !selected.proofId().equals(receipt.proofId())
                || !assigned.shipment().equals(receipt.shipmentId()) || receipt.parcelCount() != batch.expected()
                || receipt.stationVersion() != selected.station().version()
                || receipt.confirmedAt() == null || receipt.confirmedAt().isBefore(batch.recordedAt()))
            throw new IllegalStateException("PICKUP_RECEIPT_MISMATCH");
    }

    static void requireTestBindings(java.sql.Connection connection) throws java.sql.SQLException {
        try (var query = connection.prepareStatement("""
                SELECT identity.local_staff_environment_matches('TEST')
                   AND identity.local_admin_environment_matches('TEST')
                """)) {
            query.setQueryTimeout(3);
            try (var rows = query.executeQuery()) {
                if (!rows.next() || !rows.getBoolean(1))
                    throw new IllegalStateException("PICKUP_TEST_BINDINGS_REQUIRED");
            }
        }
    }

    static void requireProtectedRoutes(HttpClient client, URI origin) throws java.io.IOException, InterruptedException {
        UUID station = UUID.randomUUID();
        for (String path : List.of("/api/v1/courier/pickup-assignments?limit=1",
                "/api/v1/courier/pickup-assignments/handovers?stationId=" + station + "&state=PENDING&limit=1",
                "/api/v1/ops/sites/" + station + "/pickup-receiving?limit=1")) {
            var response = client.send(HttpRequest.newBuilder(origin.resolve(path))
                    .timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() != 401 || !"no-store".equals(response.headers().firstValue("Cache-Control").orElse("")))
                throw new IllegalStateException("PICKUP_NATIVE_ROUTE_NOT_READY");
        }
    }

    static Path integratedJar() throws Exception {
        if (!Boolean.getBoolean("test.pod.full-application"))
            throw new IllegalStateException("PICKUP_PREPARED_FULL_JAR_REQUIRED");
        Path jar = Path.of(Objects.requireNonNull(System.getProperty("test.pod.full-application-jar"))).toRealPath();
        try (var archive = new java.util.jar.JarFile(jar.toFile())) {
            for (String type : List.of("workflow/internal/PickupBookingWorkflow",
                    "workflow/internal/web/PickupAssignmentHttp", "workflow/internal/web/PickupReceivingHttp",
                    "workflow/internal/web/CourierPickupCommandsHttp", "workflow/internal/web/CourierPickupHttp$HandoverPage",
                    "dispatch/internal/infrastructure/JdbcPickupCourierSchedule", "orders/internal/infrastructure/JdbcPickupRequestReads")) {
                if (archive.getJarEntry("BOOT-INF/classes/com/elogistic/backend/" + type + ".class") == null)
                    throw new IllegalStateException("INTEGRATED_PICKUP_JAR_REQUIRED");
            }
        }
        return jar;
    }

    /** Same PREPARED descriptor and trust profile as the other device journeys. Never starts a cohort. */
    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !"prepare".equals(args[0]))
            throw new IllegalArgumentException("Expected prepare <new-owned-directory>");
        CourierNativeHttpsPreparation.prepare(Path.of(args[1]), integratedJar());
    }

    static void run(AdminOnboardingPostgresFixture fixture, Path directory, Path web, Instant originalUntil,
                    Map<String, String> inputs, Plan plan, Journey journey) throws Exception {
        var steps = new WebSteps(plan);
        Objects.requireNonNull(web);
        if (CourierNativeOpsWebHost.verifyExpectedEntry(web).isEmpty())
            throw new IllegalStateException("PICKUP_WEB_ENTRY_REQUIRED");
        Objects.requireNonNull(journey);
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || !Boolean.getBoolean("test.pod.full-application") || directory.toString().isBlank())
            throw new IllegalStateException("PICKUP_PREPARED_FULL_JAR_REQUIRED");
        var flags = settings(inputs, Instant.now(), originalUntil);
        try (var connection = fixture.database().runtimeConnection()) {
            requireTestBindings(connection);
        }
        Path jar = integratedJar();
        try (var prepared = CourierNativeHttpsPreparation.forRun(directory.toString())) {
            if (prepared.jar == null || !prepared.jar.equals(jar))
                throw new IllegalStateException("PICKUP_PREPARED_JAR_CHANGED");
            var deadline = originalUntil.isBefore(prepared.certificate.getNotAfter().toInstant())
                    ? originalUntil : prepared.certificate.getNotAfter().toInstant();
            try (var inbox = new CustomerSmtpTestInbox(0, false, false, 250, null, 120000);
                 var frontend = CourierNativeOpsWebHost.pickup(prepared, web, deadline, steps)) {
                var origin = prepared.origin;
                var p = S003CustomerBrowserRuntime.properties(web, prepared.directory, prepared.password,
                        frontend.origin().toString(), origin.getPort(), inbox.port());
                for (String flag : List.of("support.tickets.enabled", "support.tickets.organization-enabled",
                        "business.team.enabled", "business.workspace.enabled")) p.put(flag, false);
                p.putAll(fixture.runtimeSettings());
                p.putAll(flags);
                p.put("identity.security.origin", frontend.origin().toString());
                p.put("customer.security.origin", frontend.origin().toString());
                p.put("PG_DB_URL", fixture.database().url());
                p.put("PG_RUNTIME_USER", fixture.database().runtime());
                p.put("PG_RUNTIME_PASSWORD", fixture.database().runtimePassword());
                try (var process = CourierCompletionFullBackendProcess.start(p, prepared.directory, prepared.tls(), origin.toString());
                     var client = HttpClient.newBuilder().sslContext(prepared.tls()).connectTimeout(Duration.ofSeconds(3))
                             .followRedirects(HttpClient.Redirect.NEVER).build()) {
                    requireProtectedRoutes(client, origin);
                    frontend.start(process::isAlive);
                    prepared.ready(deadline);
                    Runnable current = () -> {
                        prepared.requireCurrent();
                        if (!process.isAlive() || Thread.currentThread().isInterrupted())
                            throw new IllegalStateException("PICKUP_BACKEND_CLOSED");
                    };
                    var worker = new FutureTask<Void>(() -> {
                        exchange(journey, frontend.origin(), deadline, current, steps);
                        return null;
                    });
                    Thread.startVirtualThread(worker);
                    try {
                        worker.get(Duration.between(Instant.now(), deadline).toMillis(), TimeUnit.MILLISECONDS);
                    } finally {
                        worker.cancel(true);
                    }
                }
            }
        }
    }
}
