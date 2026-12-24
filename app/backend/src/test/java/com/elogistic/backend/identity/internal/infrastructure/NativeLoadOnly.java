package com.elogistic.backend.identity.internal.infrastructure;

import java.nio.file.*;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease.Load;
import com.elogistic.backend.orders.api.StationParcelReads.Label;
import java.util.*;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Private device operator: delegates all business writes to the installed app. */
public final class NativeLoadOnly implements NativeCodStation.FinalObserver {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private boolean used;

    @Override
    public synchronized CourierNativeHttpsHost.LoadReceipts scanVerifiedLoad(CourierNativeHttpsHost host,
            UUID trip, Load load, List<Label> issued) throws Exception {
        host.requireCurrent();
        if (used) throw new IllegalStateException("NO_LOAD_REPLAY");
        used = true;
        Path root = root();
        Path payload = root.resolve("native-ui-credentials-private.json");
        var labels = host.labels();
        assertTrue(issued.equals(labels) && load.reference().equals(host.reference()), "E_LOAD_BINDING");
        var descriptor = JSON.readTree(Files.readString(host.publicDescriptor()));
        var source = CourierNativeHttpsPreparation.sourceSha();
        assertEquals("TEST",descriptor.required("environment").asString());
        assertEquals("READY",descriptor.required("phase").asString());
        assertEquals(source,descriptor.required("sourceSha").asString());
        assertEquals(CourierNativeHttpsPreparation.helperHash(),descriptor.required("helperSha256").asString());
        var expiry = descriptor.required("authorityExpiresAt").asString();
        var binding = encodeVerified(trip,load,issued,source,expiry);
        Process observer = null;
        Process device = null;
        Path ready = root.resolve("native-load-observer-ready");
        Path keys = root.resolve("native-load-keys-private.json");
        for (var file : List.of(payload, ready, keys, root.resolve("native-ui-load-safe.json"))) {
            if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) throw new IllegalStateException("FRESH_LOAD_REQUIRED");
        }
        var output = Files.newOutputStream(payload, StandardOpenOption.CREATE_NEW, LinkOption.NOFOLLOW_LINKS);
        try {
            try (output) { writePayload(host, output); }
            host.requireCurrent();
            device = startDevice(root, payload, "prepare-load",binding,null);
            awaitDevice(host, device);
            var controller = Path.of(Objects.requireNonNull(System.getenv("CUR06_NATIVE_CONTROLLER"))).toRealPath();
            var node = Path.of(Objects.requireNonNull(System.getenv("CUR06_ROUTED_NODE"))).toRealPath();
            observer = new ProcessBuilder(node.toString(), controller.getParent().resolve("load-observer-private.cjs").toString(), payload.toString())
                .redirectErrorStream(true).redirectOutput(root.resolve("native-load-observer-private.log").toFile()).start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
            while (!Files.isRegularFile(ready, LinkOption.NOFOLLOW_LINKS)) {
                host.requireCurrent();
                assertTrue(observer.isAlive() && System.nanoTime() < deadline, "Native load observer readiness required");
                observer.waitFor(100, TimeUnit.MILLISECONDS);
            }
            host.requireCurrent();
            assertTrue(observer.isAlive());
            device = startDevice(root, payload, "scan-load",binding,observer);
            awaitDevice(host, device);
            assertTrue(observer.waitFor(10, TimeUnit.SECONDS));
            assertEquals(0, observer.exitValue());
            host.requireCurrent();
            var proof = JSON.readTree(Files.readString(root.resolve("native-ui-load-safe.json")));
            verifyResultBinding(JSON, proof, host.reference(), labels);
            assertEquals(trip.toString(),proof.required("tripId").asString());
            assertEquals(source,proof.required("source").asString());
            assertEquals(expiry,proof.required("originalExpiry").asString());
            assertEquals("ANDROID_NATIVE_PHOTO_SCAN",proof.required("cameraDecodeMode").asString());
            var observed = JSON.readTree(Files.readString(keys));
            var scans = new ArrayList<UUID>();
            for (var entry : observed.required("scans")) scans.add(UUID.fromString(entry.asString()));
            host.requireCurrent();
            return new CourierNativeHttpsHost.LoadReceipts(scans, UUID.fromString(observed.required("confirmation").asString()));
        } finally {
            try {
                try { stop(device); } finally { stop(observer); }
            } finally {
                try { Files.deleteIfExists(payload); } finally {
                    try { Files.deleteIfExists(keys); } finally { Files.deleteIfExists(ready); }
                }
            }
        }
    }

    @Override
    public void accept(CourierNativeHttpsHost host) {
        throw new IllegalStateException("LOAD_ONLY");
    }

    private static Path root() throws Exception {
        return Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toRealPath();
    }

    private static void writePayload(CourierNativeHttpsHost host, java.io.OutputStream output) throws Exception {
        var descriptor = JSON.readTree(Files.readString(host.publicDescriptor()));
        var values = new LinkedHashMap<String, Object>();
        values.put("descriptorPath", host.publicDescriptor().toString());
        values.put("originalExpiry", descriptor.required("authorityExpiresAt").asString());
        values.put("reference", host.reference());
        values.put("labels", host.labels());
        {
            var credentials = host.credentials();
            values.put("login", credentials.login());
            values.put("password", credentials.password());
        }
        try {
            output.write(JSON.writeValueAsBytes(values));
        } finally {
            values.clear();
        }
    }

    static byte[] encodeVerified(UUID trip, Load load, List<Label> labels, String source, String expiry) throws Exception {
        var shipment=NativeCodCohortProof.shipment(labels);
        NativeCodCohortProof.requirePair(labels,load.bindings().stream().map(b->b.parcelId()).toList());
        assertTrue(load.bindings().stream().allMatch(b->shipment.equals(b.shipmentId())));
        var items=load.items().stream().map(i->Map.of("parcelId",i.binding().parcelId(),
                "shipmentId",i.binding().shipmentId(),"custodyVersion",i.custodyVersion())).toList();
        return JSON.writeValueAsBytes(Map.of("tripId",trip,"reference",load.reference(),
                "labels",labels,"source",source,"originalExpiry",expiry,
                "siteId",load.siteId(),"courierId",load.courierId(),"items",items));
    }

    private static Process startDevice(Path root, Path payload, String stage, byte[] binding, Process observer) throws Exception {
        var command = new ProcessBuilder(Objects.requireNonNull(System.getenv("CUR06_NATIVE_PYTHON")), "-B",
            Objects.requireNonNull(System.getenv("CUR06_NATIVE_CONTROLLER")), "--payload", payload.toString(), "--stage", stage)
            .redirectErrorStream(true).redirectOutput(root.resolve("native-ui-" + stage + "-operator-private.log").toFile());
        command.environment().remove("E_OBSERVER_PID");
        if("scan-load".equals(stage)){
            assertTrue(observer!=null && observer.isAlive(), "LIVE_OBSERVER_REQUIRED");
            command.environment().put("E_OBSERVER_PID",Long.toString(observer.pid()));
        }else assertTrue(observer==null && "prepare-load".equals(stage));
        var process=command.start();
        try (var stdin=process.getOutputStream()) {
            stdin.write(binding);
        } catch (Exception failure) {
            stop(process);
            throw failure;
        }
        return process;
    }

    private static void awaitDevice(CourierNativeHttpsHost host, Process device) throws Exception {
        while (device.isAlive()) {
            host.requireCurrent();
            device.waitFor(100, TimeUnit.MILLISECONDS);
        }
        host.requireCurrent();
        assertEquals(0, device.exitValue(), "INSTALLED_NATIVE_DEVICE_STAGE_REQUIRED");
    }

    private static void stop(Process process) throws InterruptedException {
        if (process != null && process.isAlive()) {
            process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            process.waitFor(5, TimeUnit.SECONDS);
        }
    }
    private static void verifyResultBinding(JsonMapper json, tools.jackson.databind.JsonNode result,
            com.elogistic.backend.dispatch.api.StationDeliveryRelease.Reference reference,
            List<com.elogistic.backend.orders.api.StationParcelReads.Label> labels) throws Exception {
        var r=result.get("reference");assertNotNull(r);assertTrue(r.isObject());assertEquals(2,r.size());
        assertNotNull(r.get("assignmentId"));assertTrue(r.get("assignmentId").isString());
        assertNotNull(r.get("assignmentVersion"));assertTrue(r.get("assignmentVersion").isIntegralNumber());
        assertEquals(reference,json.treeToValue(r,com.elogistic.backend.dispatch.api.StationDeliveryRelease.Reference.class));
        var values=result.get("labels");assertNotNull(values);assertTrue(values.isArray());assertEquals(labels.size(),values.size());
        var actual=new ArrayList<com.elogistic.backend.orders.api.StationParcelReads.Label>();
        for(int i=0;i<values.size();i++){
            var value=values.get(i);assertTrue(value.isObject());assertEquals(3,value.size());
            for(var field:List.of("parcelId","shipmentId","barcode")){assertNotNull(value.get(field));assertTrue(value.get(field).isString());}
            actual.add(json.treeToValue(value,com.elogistic.backend.orders.api.StationParcelReads.Label.class));
        }
        assertEquals(labels,actual);
    }
}
