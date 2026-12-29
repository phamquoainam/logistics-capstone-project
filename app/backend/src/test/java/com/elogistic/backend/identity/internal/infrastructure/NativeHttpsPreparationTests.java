package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.api.PickupStationReceiving.*;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** TLS/descriptor/lifetime component fixtures only; no business cohort, grant or device. */
class NativeHttpsPreparationTests {
    @TempDir Path root;
    final JsonMapper json=JsonMapper.builder().build();
    CourierNativeHttpsPreparation prepare()throws Exception{return CourierNativeHttpsPreparation.prepare(root.resolve("prepared-"+UUID.randomUUID()),null);}
    @Test void preparedMaterialHasPublicBindingsButNoAuthorityOrBusinessCredentials()throws Exception{
        try(var p=prepare()){
            var d=json.readTree(Files.readString(p.descriptor));assertEquals(1,d.get("schemaVersion").asInt());assertEquals("PREPARED",d.get("phase").asString());assertEquals("SOURCE_TEST",d.get("mode").asString());assertEquals("TEST",d.get("environment").asString());assertTrue(d.get("authorityExpiresAt").isNull());assertEquals(p.origin.toString(),d.get("origin").asString());assertEquals(CourierNativeHttpsPreparation.sha(p.certificate.getEncoded()),d.get("certificateDerSha256").asString());assertEquals(CourierNativeHttpsPreparation.helperHash(),d.get("helperSha256").asString());assertFalse(Files.exists(p.directory.resolve("cohort-consumed.marker")));assertFalse(Files.readString(p.descriptor).contains(p.password));assertThrows(IllegalStateException.class,p::requireCurrent);
        }
    }
    @Test void readyKeepsOriginalDeadlineAndCannotRenewOrSurviveClose()throws Exception{
        var p=prepare();Instant original=Instant.now().plusSeconds(30);p.ready(original);assertEquals(original.toString(),json.readTree(Files.readString(p.descriptor)).get("authorityExpiresAt").asString());p.requireCurrent();assertThrows(AssertionError.class,()->p.ready(original.plusSeconds(900)));p.close();assertEquals("CLOSED",json.readTree(Files.readString(p.descriptor)).get("phase").asString());assertFalse(Files.exists(p.directory.resolve("server.p12")));assertFalse(Files.exists(p.directory.resolve("handle-private.properties")));assertThrows(IllegalStateException.class,p::requireCurrent);p.close();
    }
    @Test void dispatchRequiresOriginalConsumedPreparedArtifactAndLiveDeadline()throws Exception{
        var jar=Files.writeString(root.resolve("test.jar"),"original");
        var other=Files.writeString(root.resolve("other.jar"),"original");
        var end=Instant.now().plusSeconds(60);
        try(var p=CourierNativeHttpsPreparation.prepare(root.resolve("jar-host"),jar)){
            assertThrows(AssertionError.class,()->p.requirePreparedJar(jar,end));
            Files.createFile(p.directory.resolve("cohort-consumed.marker"));
            p.requirePreparedJar(jar,end);
            assertThrows(AssertionError.class,()->p.requirePreparedJar(other,end));
            assertThrows(AssertionError.class,()->p.requirePreparedJar(jar,Instant.EPOCH));
            Files.writeString(jar,"changed");
            assertThrows(AssertionError.class,()->p.requirePreparedJar(jar,end));
            Files.writeString(jar,"original");
            p.ready(end);
            assertThrows(AssertionError.class,()->p.requirePreparedJar(jar,end));
        }
    }
    @Test void expiredOriginalScopeCannotBecomeReady()throws Exception{
        try(var p=prepare()){assertThrows(AssertionError.class,()->p.ready(Instant.now().minusSeconds(1)));assertEquals("PREPARED",json.readTree(Files.readString(p.descriptor)).get("phase").asString());assertThrows(IllegalStateException.class,p::requireCurrent);}
    }
    @Test void changedPreparedPublicBindingCannotBeLoadedAsTheOriginal()throws Exception{
        try(var p=prepare()){String original=Files.readString(p.descriptor);String replacement=original.replace(p.origin.toString(),"https://127.0.0.1:1");assertNotEquals(original,replacement);Files.writeString(p.descriptor,replacement);assertThrows(AssertionError.class,()->CourierNativeHttpsPreparation.load(p.directory));Files.writeString(p.descriptor,original);var reloaded=CourierNativeHttpsPreparation.load(p.directory);assertEquals(p.origin,reloaded.origin);assertEquals(p.metadata,reloaded.metadata);}
    }
    @Test void legacyConsumerStaysCompatibleAndDeadlineAwareConsumerRejectsMissingDeadline()throws Exception{
        var calls=new AtomicInteger();ReleasedCompletionCohortConsumer old=(f,s,i,r,ref,l,n,p)->calls.incrementAndGet();Instant original=Instant.now().plusSeconds(30);old.accept(null,null,null,null,null,List.of(),null,null,original);assertEquals(1,calls.get());var observed=new AtomicReference<Instant>();ReleasedCompletionCohortConsumer.DeadlineAware aware=(f,s,i,r,ref,l,n,p,until)->observed.set(until);assertThrows(IllegalStateException.class,()->aware.accept(null,null,null,null,null,List.of(),null,null));aware.accept(null,null,null,null,null,List.of(),null,null,original);assertSame(original,observed.get());
    }
    private static void verifyOneShotRevocation() throws Exception {
        var actions = new AtomicInteger();
        var active = new AtomicBoolean(true);
        Runnable current = () -> {
            if (!active.get()) throw new IllegalStateException("expired");
        };
        var once = new NativeDeliveryRevocation.Once(current, actions::incrementAndGet);
        try (once; var pool = Executors.newSingleThreadExecutor()) {
            assertThrows(IllegalStateException.class, once::requireCompleted);
            var failure = assertThrows(ExecutionException.class, () -> pool.submit(once).get(5, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertEquals(0, actions.get());
            once.run();
            once.requireCompleted();
            assertThrows(IllegalStateException.class, once::run);
        }
        var escaped = new NativeDeliveryRevocation.Once(current, actions::incrementAndGet);
        escaped.close();
        assertThrows(IllegalStateException.class, escaped::run);
        active.set(false);
        try (var expired = new NativeDeliveryRevocation.Once(current, actions::incrementAndGet)) {
            assertThrows(IllegalStateException.class, expired::run);
            assertThrows(IllegalStateException.class, expired::requireCompleted);
        }
        active.set(true);
        try (var failed = new NativeDeliveryRevocation.Once(current, () -> { throw new IllegalArgumentException(); })) {
            assertThrows(IllegalArgumentException.class, failed::run);
            assertThrows(IllegalStateException.class, failed::requireCompleted);
            assertThrows(IllegalStateException.class, failed::run);
        }
        assertEquals(1, actions.get());
    }

    @Test void escapedOrForeignThreadHostCannotExposeCohortCredentials()throws Exception{
        verifyOneShotRevocation();
        var p=prepare();var ref=new StationDeliveryRelease.Reference(UUID.randomUUID(),1);UUID shipment=UUID.randomUUID(),a=UUID.randomUUID(),b=UUID.randomUUID();var labels=List.of(new StationParcelReads.Label(a,shipment,"AP-P-"+a.toString().replace("-","")),new StationParcelReads.Label(b,shipment,"AP-P-"+b.toString().replace("-","")));var host=new CourierNativeHttpsHost(p,ref,labels,"synthetic@example.invalid","x".repeat(43));
        try(host){host.activate(()->true,Instant.now().plusSeconds(30));assertEquals(ref,host.reference());assertFalse(host.credentials().toString().contains("x".repeat(43)));try(var pool=Executors.newSingleThreadExecutor()){var failure=assertThrows(ExecutionException.class,()->pool.submit(host::credentials).get(5,TimeUnit.SECONDS));assertInstanceOf(IllegalStateException.class,failure.getCause());}}
        assertThrows(IllegalStateException.class,host::credentials);
    }
    @Test void tripSpecificHostKeepsOriginalDeadlineAndCannotExposeCredentialsAfterProcessOrCallbackEnds()throws Exception{
        var p=prepare();Instant original=Instant.now().plusSeconds(30);var alive=new AtomicBoolean(true);
        var t=new com.elogistic.backend.dispatch.api.LinehaulIncidentReports.TripContext("LINEHAUL_INCIDENT_CONTEXT_1",UUID.randomUUID(),"Synthetic Trip",1,"ASSIGNED",UUID.randomUUID(),UUID.randomUUID(),1,UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),1,UUID.randomUUID());
        var host=new LinehaulIncidentNativeHttpsHost(p,t,"synthetic@example.invalid","x".repeat(43),alive::get,original);
        try(host){
            var observed=new AtomicInteger();LinehaulIncidentNativeHttpsHost.Consumer oldConsumer=h->{assertSame(host,h);observed.incrementAndGet();};
            oldConsumer.accept(host);oldConsumer.afterHandling(host);assertEquals(1,observed.get(),"Existing SAM consumer keeps its original single callback");
            var followed=new LinehaulIncidentNativeHttpsHost.Consumer(){public void accept(LinehaulIncidentNativeHttpsHost h){h.requireCurrent();observed.incrementAndGet();}public void afterHandling(LinehaulIncidentNativeHttpsHost h){h.requireCurrent();observed.incrementAndGet();}};
            followed.accept(host);followed.afterHandling(host);assertEquals(3,observed.get());
            assertFalse(host.incidentHandling());assertSame(t,host.context());assertEquals(original.toString(),json.readTree(Files.readString(p.descriptor)).get("authorityExpiresAt").asString());assertFalse(host.credentials().toString().contains("x".repeat(43)));
            assertThrows(AssertionError.class,()->new LinehaulIncidentNativeHttpsHost(p,t,"synthetic@example.invalid","x".repeat(43),alive::get,original.plusSeconds(30)));
            try(var pool=Executors.newSingleThreadExecutor()){var failure=assertThrows(ExecutionException.class,()->pool.submit(host::credentials).get(5,TimeUnit.SECONDS));assertInstanceOf(IllegalStateException.class,failure.getCause());}
            alive.set(false);assertThrows(IllegalStateException.class,host::credentials);
        }
        assertThrows(IllegalStateException.class,host::context);assertFalse(Files.exists(p.directory.resolve("server.p12")));
    }

    @Test void authOnlyHostKeepsOriginalDeadlineOwnerProcessAndClosureWithoutTripContext()throws Exception{
        var p=prepare();Instant original=Instant.now().plusSeconds(30);var alive=new AtomicBoolean(true);
        try(var control=new CourierNativeIdentityControl(UUID.randomUUID(),UUID.randomUUID(),original,()->{throw new IllegalStateException("UNIT_SOURCE_NOT_INSTALLED");},()->{throw new IllegalStateException("UNIT_SOURCE_NOT_INSTALLED");},()->{throw new IllegalStateException("UNIT_REVOKER_NOT_INSTALLED");});
            var host=new CourierNativeAuthOnlyHttpsHost(p,"synthetic@example.invalid","x".repeat(43),alive::get,original,control)){
            assertEquals(p.origin,host.origin());assertEquals(original.toString(),json.readTree(Files.readString(p.descriptor)).get("authorityExpiresAt").asString());
            assertFalse(host.credentials().toString().contains("x".repeat(43)));assertThrows(IllegalStateException.class,host::identitySnapshot);
            try(var pool=Executors.newSingleThreadExecutor()){
                var failure=assertThrows(ExecutionException.class,()->pool.submit(host::credentials).get(5,TimeUnit.SECONDS));assertInstanceOf(IllegalStateException.class,failure.getCause());
                failure=assertThrows(ExecutionException.class,()->pool.submit(()->{host.close();return true;}).get(5,TimeUnit.SECONDS));assertInstanceOf(IllegalStateException.class,failure.getCause());
            }
            host.requireCurrent();alive.set(false);assertThrows(IllegalStateException.class,host::credentials);alive.set(true);
            host.close();assertThrows(IllegalStateException.class,host::credentials);assertThrows(IllegalStateException.class,host::customerControl);assertThrows(IllegalStateException.class,host::revokeAdmission);
            assertFalse(Files.exists(p.directory.resolve("server.p12")));assertEquals("CLOSED",json.readTree(Files.readString(p.descriptor)).get("phase").asString());
        }
    }

    @Test void owningOpsFrontendKeepsBoundAssetsActualTlsRelayAndClosedWriteBoundary()throws Exception{
        String base = "/api/v1/ops/sites/" + UUID.randomUUID() + "/";
        assertEquals("SITES", CourierNativeOpsWebHost.timingGroup("GET", "/api/v1/ops/sites"));
        assertEquals("ASSIGNMENTS", CourierNativeOpsWebHost.timingGroup("GET", base + "delivery-assignments"));
        assertEquals("ELIGIBILITY", CourierNativeOpsWebHost.timingGroup("GET", base + "delivery-eligibility"));
        assertEquals("CANDIDATES", CourierNativeOpsWebHost.timingGroup("GET", base + "delivery-assignment-candidates"));
        assertNull(CourierNativeOpsWebHost.timingGroup("POST", base + "delivery-assignments"));
        assertNull(CourierNativeOpsWebHost.timingGroup("GET", base + "delivery-assignments/" + UUID.randomUUID()));
        assertNull(CourierNativeOpsWebHost.timingGroup("GET", "/api/v1/ops-auth/me"));
        try(var p=prepare()){
            Path web=root.resolve("web"),assets=web.resolve("dist-customer");Files.createDirectories(assets.resolve("assets"));
            Files.writeString(assets.resolve("index.html"),"<main>Owned Ops UI</main>");Files.writeString(assets.resolve("assets/app.js"),"export const owned=true;");
            Files.createDirectories(assets.resolve("media"));
            byte[] logo=Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jwVQAAAAASUVORK5CYII=");
            Files.write(assets.resolve("media/argopost-logo-primary.png"),logo);
            Files.writeString(assets.resolve("media/private.txt"),"not an allowed media asset");
            Files.writeString(root.resolve("private.txt"),"not a public asset");
            var hits=new AtomicInteger();var backend=com.sun.net.httpserver.HttpsServer.create(new java.net.InetSocketAddress("127.0.0.1",p.origin.getPort()),0);
            backend.setHttpsConfigurator(new com.sun.net.httpserver.HttpsConfigurator(p.serverTls()));
            backend.createContext("/",x->{try(x){hits.incrementAndGet();assertEquals("Bearer component-opaque",x.getRequestHeaders().getFirst("Authorization"));byte[] body="actual upstream bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8);x.getResponseHeaders().set("Cache-Control","no-store");x.getResponseHeaders().add("Set-Cookie","__Host-component=x; Path=/; Secure; HttpOnly; SameSite=Strict");x.sendResponseHeaders(200,body.length);x.getResponseBody().write(body);}});backend.start();
            try(var client=java.net.http.HttpClient.newBuilder().sslContext(p.tls()).followRedirects(java.net.http.HttpClient.Redirect.NEVER).build();
                var host=new CourierNativeOpsWebHost(p,web,Instant.now().plusSeconds(30))){
                p.ready(Instant.now().plusSeconds(30));host.start(()->true);
                java.util.function.BiFunction<String,String,java.net.http.HttpResponse<String>> call=(method,path)->{
                    try{return client.send(java.net.http.HttpRequest.newBuilder(host.origin().resolve(path)).timeout(java.time.Duration.ofSeconds(5)).header("Authorization","Bearer component-opaque").method(method,java.net.http.HttpRequest.BodyPublishers.noBody()).build(),java.net.http.HttpResponse.BodyHandlers.ofString());}
                    catch(Exception e){throw new IllegalStateException(e);}
                };
                // A browser may preconnect for assets before sending its first API call.
                var sockets = p.tls().getSocketFactory();
                try (var first = (javax.net.ssl.SSLSocket)sockets.createSocket("127.0.0.1",host.origin().getPort());
                     var second = (javax.net.ssl.SSLSocket)sockets.createSocket("127.0.0.1",host.origin().getPort())) {
                    for (var socket : List.of(first, second)) {
                        socket.setSoTimeout(5000);
                        socket.startHandshake();
                    }
                    var login = java.net.http.HttpRequest.newBuilder(host.origin().resolve("/ops/login"))
                            .timeout(java.time.Duration.ofSeconds(5)).GET().build();
                    assertEquals("<main>Owned Ops UI</main>",client.send(login,java.net.http.HttpResponse.BodyHandlers.ofString()).body());
                }
                assertEquals("<main>Owned Ops UI</main>",call.apply("GET","/ops/linehaul-incidents").body());assertEquals(0,hits.get());
                assertEquals(200,call.apply("GET","/assets/app.js").statusCode());assertEquals(404,call.apply("GET","/assets/%2e%2e/%2e%2e/private.txt").statusCode());
                var media=client.send(java.net.http.HttpRequest.newBuilder(host.origin().resolve("/media/argopost-logo-primary.png")).timeout(java.time.Duration.ofSeconds(5)).GET().build(),java.net.http.HttpResponse.BodyHandlers.ofByteArray());
                assertEquals(200,media.statusCode());assertEquals("image/png",media.headers().firstValue("Content-Type").orElseThrow());assertArrayEquals(logo,media.body());
                assertEquals("no-store",media.headers().firstValue("Cache-Control").orElseThrow());assertEquals("nosniff",media.headers().firstValue("X-Content-Type-Options").orElseThrow());assertEquals(0,hits.get());
                assertEquals(404,call.apply("GET","/media/private.txt").statusCode());assertEquals(404,call.apply("GET","/media/missing.png").statusCode());assertEquals(404,call.apply("GET","/media/%2e%2e/private.txt").statusCode());assertEquals(404,call.apply("POST","/media/argopost-logo-primary.png").statusCode());
                var api=call.apply("GET","/api/v1/ops/sites");assertEquals(200,api.statusCode());assertEquals("actual upstream bytes",api.body());assertEquals("no-store",api.headers().firstValue("Cache-Control").orElseThrow());assertEquals(1,api.headers().allValues("Set-Cookie").size());assertEquals(1,hits.get());
                assertEquals(404,call.apply("POST","/api/v1/ops/sites/confirm").statusCode());assertEquals(404,call.apply("GET","/api/v1/system/iam").statusCode());assertEquals(404,call.apply("GET","/api/v1/ops/%2e%2e/system/iam").statusCode());assertEquals(1,hits.get());
                UUID assignmentSite=UUID.randomUUID();
                String assignmentPath="/api/v1/ops/sites/"+assignmentSite+"/delivery-assignments";
                assertEquals(404,call.apply("POST",assignmentPath).statusCode());assertEquals(1,hits.get());
                host.close();assertThrows(IllegalStateException.class,()->call.apply("GET","/api/v1/ops/sites"));
                // Explicit handling mode adds exactly its owning closed command route.
                try(var writer=new CourierNativeOpsWebHost(p,web,Instant.now().plusSeconds(30),true)){
                    writer.start(()->true);String command="/api/v1/ops/sites/"+UUID.randomUUID()+"/linehaul-incidents/"+UUID.randomUUID()+"/handling/commands";
                    var post=java.net.http.HttpRequest.newBuilder(writer.origin().resolve(command)).timeout(java.time.Duration.ofSeconds(5)).header("Authorization","Bearer component-opaque").POST(java.net.http.HttpRequest.BodyPublishers.ofString("owned exact command body")).build();
                    assertEquals(200,client.send(post,java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode());assertEquals(2,hits.get());
                    for(String forbidden:List.of("/api/v1/ops/sites/confirm",command+"/extra","/api/v1/system/iam")){
                        post=java.net.http.HttpRequest.newBuilder(writer.origin().resolve(forbidden)).timeout(java.time.Duration.ofSeconds(5)).header("Authorization","Bearer component-opaque").POST(java.net.http.HttpRequest.BodyPublishers.noBody()).build();
                        assertEquals(404,client.send(post,java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode());assertEquals(2,hits.get());
                    }
                }
                try(var writer=new CourierNativeOpsWebHost(p,web,Instant.now().plusSeconds(30),false,false,assignmentSite)){
                    writer.start(()->true);
                    var paths=List.of(assignmentPath,"/api/v1/ops/sites/"+UUID.randomUUID()+"/delivery-assignments",
                        assignmentPath+"/"+UUID.randomUUID()+"/reassign",assignmentPath+"/"+UUID.randomUUID()+"/release/confirm");
                    for(int i=0;i<paths.size();i++){
                        var post=java.net.http.HttpRequest.newBuilder(writer.origin().resolve(paths.get(i)))
                            .timeout(java.time.Duration.ofSeconds(5)).header("Authorization","Bearer component-opaque")
                            .POST(java.net.http.HttpRequest.BodyPublishers.noBody()).build();
                        assertEquals(i==0?200:404,client.send(post,java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode());
                        assertEquals(3,hits.get());
                    }
                }
                var releaseAssignment=UUID.randomUUID();
                String releasePath=assignmentPath+"/"+releaseAssignment+"/release";
                try(var writer=CourierNativeOpsWebHost.stationRelease(p,web,Instant.now().plusSeconds(30),assignmentSite,releaseAssignment)){
                    writer.start(()->true);
                    var allowed=List.of(releasePath+"/scans",releasePath+"/confirm");
                    var denied=List.of(assignmentPath,releasePath+"/extra",
                        assignmentPath+"/"+UUID.randomUUID()+"/release/confirm",
                        "/api/v1/ops/sites/"+UUID.randomUUID()+"/delivery-assignments/"+releaseAssignment+"/release/confirm",
                        "/api/v1/courier/delivery-assignments/"+releaseAssignment+"/release/confirm");
                    for(String path:java.util.stream.Stream.concat(allowed.stream(),denied.stream()).toList()){
                        var post=java.net.http.HttpRequest.newBuilder(writer.origin().resolve(path))
                            .timeout(java.time.Duration.ofSeconds(5)).header("Authorization","Bearer component-opaque")
                            .POST(java.net.http.HttpRequest.BodyPublishers.noBody()).build();
                        assertEquals(allowed.contains(path)?200:404,client.send(post,java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode());
                    }
                    assertEquals(5,hits.get());
                }
            }finally{backend.stop(0);}
        }
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void owningOpsFrontendRejectsStaleEntryBeforeStartupAndLaterBundleChanges() throws Exception {
        Path web = root.resolve("web");
        Path assets = Files.createDirectories(web.resolve("dist-customer/assets"));
        Path entry = assets.resolve("index-current.js");
        byte[] current = "export const receivingRetainsPendingDamage = true;".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Path index = assets.getParent().resolve("index.html");
        String html = "<script type=\"module\" crossorigin src=\"/assets/index-current.js\"></script>";
        Files.writeString(index, html);
        Files.writeString(entry, "export const receivingRetainsPendingDamage = false;");
        String key = CourierNativeOpsWebHost.EXPECTED_ENTRY_SHA256;
        String original = System.setProperty(key, CourierNativeHttpsPreparation.sha(current));
        try (var prepared = prepare()) {
            var stale = assertThrows(IllegalStateException.class, () -> CourierNativeOpsWebHost.verifyExpectedEntry(web));
            assertEquals("OWNED_WEB_ENTRY_SHA256_MISMATCH", stale.getMessage());
            assertThrows(IllegalStateException.class,
                () -> new CourierNativeOpsWebHost(prepared, web, Instant.now().plusSeconds(30)));
            Files.write(entry, current);
            Files.writeString(index, html + html);
            var ambiguous = assertThrows(IllegalStateException.class, () -> CourierNativeOpsWebHost.verifyExpectedEntry(web));
            assertEquals("OWNED_WEB_MODULE_ENTRY_AMBIGUOUS", ambiguous.getMessage());
            Files.writeString(index, html);
            assertEquals(2, CourierNativeOpsWebHost.verifyExpectedEntry(web).size());
            try (var host = new CourierNativeOpsWebHost(prepared, web, Instant.now().plusSeconds(30));
                 var client = java.net.http.HttpClient.newBuilder().sslContext(prepared.tls()).build()) {
                host.start(() -> true);
                var login = java.net.http.HttpRequest.newBuilder(host.origin().resolve("/ops/login")).GET().build();
                var script = java.net.http.HttpRequest.newBuilder(host.origin().resolve("/assets/index-current.js")).GET().build();
                var bytes = java.net.http.HttpResponse.BodyHandlers.ofByteArray();
                assertEquals(200, client.send(login, bytes).statusCode());
                var serving = client.send(script, bytes);
                assertEquals(200, serving.statusCode());
                assertArrayEquals(current, serving.body());
                Files.writeString(entry, "export const receivingRetainsPendingDamage = false;");
                assertEquals(503, client.send(script, bytes).statusCode());
                Files.writeString(index, html + "<!-- modified after binding -->");
                assertEquals(503, client.send(login, bytes).statusCode());
            }
        } finally {
            if (original == null) System.clearProperty(key);
            else System.setProperty(key, original);
        }
    }
    @Test void pickupStartupRequiresExplicitTestRosterRateAndOriginalPolicyWindow() {
        var start = Instant.parse("2026-12-16T10:00:00Z");
        var end = start.plusSeconds(1800);
        var config = new HashMap<>(Map.of("cohort", "PERSONAL", "policy-version", "PICKUP-TEST-1", "tariff-version", "ROAD-1",
                "surcharge-vnd", "0", "effective-from", start.toString(), "effective-to", end.toString(),
                "courier-roster-json", "{\"environment\":\"TEST\",\"version\":1,\"shifts\":[{}]}"));
        var flags = PickupNativeHttpsRuntime.settings(config, start, end);
        assertEquals("TEST", flags.get("identity.courier-native.environment"));
        assertEquals("TEST", flags.get("identity.admin-dashboard.environment"));
        for (String required : List.of("identity.operations.enabled", "identity.admin-dashboard.enabled",
                "dispatch.network-write.enabled", "merchant.network-coverage-write.enabled",
                "shipping.pilot.station-inventory-enabled"))
            assertEquals(true, flags.get(required), required);
        assertEquals(true, flags.get("shipping.pilot.courier-pickup-handover-enabled"));
        assertEquals(false, flags.get("shipping.pilot.business-intake-enabled"));
        assertFalse(flags.containsKey("shipping.pilot.pickup-cohort"));
        config.put("cohort", "BUSINESS");
        var business = PickupNativeHttpsRuntime.settings(config, start, end);
        var expected = new HashMap<>(flags);
        expected.put("shipping.pilot.business-intake-enabled", true);
        assertEquals(expected, business);
        config.put("cohort", "UNSPECIFIED");
        assertThrows(IllegalArgumentException.class, () -> PickupNativeHttpsRuntime.settings(config, start, end));
        config.put("cohort", "PERSONAL");
        assertEquals(flags, PickupNativeHttpsRuntime.settings(config, start, end));
        assertEquals("0", flags.get("shipping.pilot.pickup-surcharge-vnd"));
        assertEquals(true, flags.get("shipping.pilot.pickup-receiving-enabled"));
        assertFalse(flags.containsKey("shipping.pilot.courier-pod-evidence-enabled"));
        assertThrows(IllegalArgumentException.class, () -> PickupNativeHttpsRuntime.settings(config, start, end.plusSeconds(1)));
        for (var key : config.keySet()) {
            var missing = new HashMap<>(config);
            missing.remove(key);
            assertThrows(IllegalArgumentException.class, () -> PickupNativeHttpsRuntime.settings(missing, start, end));
        }
        config.put("surcharge-vnd", "1");
        assertThrows(IllegalArgumentException.class, () -> PickupNativeHttpsRuntime.settings(config, start, end));
        config.put("surcharge-vnd", "0");
        config.put("courier-roster-json", "{\"environment\":\"LOCAL\",\"shifts\":[{}]}");
        assertThrows(IllegalArgumentException.class, () -> PickupNativeHttpsRuntime.settings(config, start, end));
        config.put("courier-roster-json", "{\"environment\":\"TEST\",\"shifts\":[]}");
        assertThrows(IllegalArgumentException.class, () -> PickupNativeHttpsRuntime.settings(config, start, end));
    }

    @Test void pickupWebOnlyRelaysTheAssignedRequestThenTheVerifiedStationProof() throws Exception {
        var station = new Ref(UUID.randomUUID(), 3);
        var request = new Ref(UUID.randomUUID(), 1);
        var assignment = new Ref(UUID.randomUUID(), 1);
        var shipment = UUID.randomUUID();
        var courier = UUID.randomUUID();
        var parcels = Set.of(UUID.randomUUID(), UUID.randomUUID());
        var selected = new Selection(station, request, assignment, new Ref(UUID.randomUUID(), 1), UUID.randomUUID());
        var plan = new PickupNativeHttpsRuntime.Plan(station, request, shipment, courier, parcels);
        var web = new PickupNativeHttpsRuntime.WebSteps(plan);
        var assigned = new PickupNativeHttpsRuntime.Assigned(station, request, assignment, shipment, courier, parcels);
        assertThrows(IllegalStateException.class, () -> plan.requireMatch(new PickupNativeHttpsRuntime.Assigned(
                station, request, assignment, shipment, UUID.randomUUID(), parcels)));
        assertThrows(IllegalArgumentException.class, () -> new PickupNativeHttpsRuntime.Plan(
                station, request, shipment, courier, Set.of(UUID.randomUUID())));
        var now = Instant.now();
        var until = now.plusSeconds(60);
        var batch = new Batch(selected, shipment, courier, now, 2, 0);
        var detail = new Detail(batch, parcels.stream().map(p -> new Item(p, null, null)).toList(), true);
        String base = "/api/v1/ops/sites/" + station.id();
        String assign = base + "/pickup-requests/" + request.id() + "/assignments";
        String receive = base + "/pickup-receiving/" + selected.proofId();
        var assets = Files.createDirectories(root.resolve("dist-customer"));
        Files.writeString(assets.resolve("index.html"), "<main>Pickup</main>");
        try (var p = prepare();
             var client = java.net.http.HttpClient.newBuilder().sslContext(p.tls()).build();
             var host = CourierNativeOpsWebHost.pickup(p, root, until, web)) {
            var backend = com.sun.net.httpserver.HttpsServer.create(
                    new java.net.InetSocketAddress("127.0.0.1", p.origin.getPort()), 0);
            backend.setHttpsConfigurator(new com.sun.net.httpserver.HttpsConfigurator(p.serverTls()));
            var hits = new CopyOnWriteArrayList<String>();
            backend.createContext("/", x -> {
                try (x) {
                    hits.add(x.getRequestURI().getRawPath());
                    x.sendResponseHeaders(204, -1);
                }
            });
            backend.start();
            try {
                host.start(() -> true);
                class Browser implements PickupNativeHttpsRuntime.Journey {
                    void post(String path, int expected) throws Exception {
                        post(path, expected, Map.of());
                    }
                    void post(String path, int expected, Object body) throws Exception {
                        var req = java.net.http.HttpRequest.newBuilder(host.origin().resolve(path))
                                .timeout(java.time.Duration.ofSeconds(5))
                                .header("Content-Type", "application/json")
                                .header("If-Match", "\"1\"")
                                .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
                        assertEquals(expected, client.send(req, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode());
                    }
                    public PickupNativeHttpsRuntime.Assigned assign(java.net.URI origin, Instant end) throws Exception {
                        assertEquals(host.origin(), origin);
                        post(assign.replace(station.id().toString(), UUID.randomUUID().toString()), 404);
                        post(assign.replace(request.id().toString(), UUID.randomUUID().toString()), 404);
                        post(assign + "/reassign", 404);
                        post("/api/v1/admin/carrier-sites", 404);
                        post("/api/v1/admin/network-coverage", 404);
                        post(assign + "?other=1", 404);
                        post(assign.replace("/assignments", "/%61ssignments"), 404);
                        post(receive + "/confirm", 404);
                        post(assign, 404, Map.of("stationVersion", 3, "courierId", UUID.randomUUID()));
                        post(assign, 404, Map.of("stationVersion", 4, "courierId", courier));
                        post(assign, 204, Map.of("stationVersion", 3, "courierId", courier));
                        return assigned;
                    }
                    public void collectOnDevice(PickupNativeHttpsRuntime.Assigned a, Instant end) throws Exception {
                        post(assign, 404);
                        post(receive + "/scans", 404);
                    }
                    public Detail readPending(PickupNativeHttpsRuntime.Assigned a) { return detail; }
                    public Receipt receiveAtStation(Detail observed) throws Exception {
                        post(assign, 404);
                        post(receive.replace(selected.proofId().toString(), UUID.randomUUID().toString()) + "/confirm", 404);
                        var body = new HashMap<String, Object>();
                        body.put("stationVersion", 3);
                        body.put("request", request);
                        body.put("attempt", selected.attempt());
                        body.put("assignment", new Ref(UUID.randomUUID(), 1));
                        post(receive + "/recovery", 404, body);
                        body.put("assignment", assignment);
                        post(receive + "/recovery", 204, body);
                        var scan = new HashMap<>(body);
                        var parcel = parcels.iterator().next();
                        scan.put("shipmentId", UUID.randomUUID());
                        scan.put("parcelId", parcel);
                        scan.put("barcode", "AP-P-" + parcel.toString().replace("-", ""));
                        post(receive + "/scans", 404, scan);
                        scan.put("shipmentId", shipment);
                        scan.put("parcelId", UUID.randomUUID());
                        post(receive + "/scans", 404, scan);
                        scan.put("parcelId", parcel);
                        post(receive + "/scans", 204, scan);
                        body.put("scanIds", List.of(UUID.randomUUID(), UUID.randomUUID()));
                        post(receive + "/confirm", 204, body);
                        throw new IllegalStateException("RESPONSE_LOST");
                    }
                    public tools.jackson.databind.JsonNode refreshOnDevice(PickupNativeHttpsRuntime.Assigned a,
                                                                            Instant end) throws Exception {
                        post(receive + "/scans", 404);
                        var row = json.createObjectNode();
                        row.put("assignmentId", assignment.id().toString());
                        row.put("assignmentVersion", assignment.version());
                        row.put("stationId", station.id().toString());
                        var ids = row.putArray("parcelIds");
                        parcels.forEach(id -> ids.add(id.toString()));
                        row.put("collectedAt", now.toString());
                        row.putNull("receiptId");
                        row.putNull("receivedAt");
                        return row;
                    }
                }
                var browser = new Browser();
                browser.post(assign, 404);
                var lost = assertThrows(IllegalStateException.class, () ->
                        PickupNativeHttpsRuntime.exchange(browser, host.origin(), until, () -> {}, web));
                assertEquals("RESPONSE_LOST", lost.getMessage());
                browser.post(receive + "/confirm", 404);
                assertThrows(IllegalStateException.class, () -> web.assign(browser, host.origin(), until));
                assertThrows(IllegalStateException.class, () -> web.receive(browser, detail));
                assertEquals(List.of(assign, receive + "/recovery", receive + "/scans", receive + "/confirm"), hits);
            } finally { backend.stop(0); }
        }
    }

    @Test void pickupDeviceHandoffStopsBeforeStationOnChangedCohortOrExpiryAndChecksReceipt() throws Exception {
        var origin = java.net.URI.create("https://127.0.0.1:41234");
        var deadline = Instant.now().plusSeconds(60);
        var station = new Ref(UUID.randomUUID(), 3);
        var request = new Ref(UUID.randomUUID(), 1);
        var assignment = new Ref(UUID.randomUUID(), 2);
        var shipment = UUID.randomUUID();
        var courier = UUID.randomUUID();
        var parcel = UUID.randomUUID();
        var selection = new Selection(station, request, assignment, new Ref(UUID.randomUUID(), 1), UUID.randomUUID());
        var assigned = new PickupNativeHttpsRuntime.Assigned(station, request, assignment, shipment, courier, Set.of(parcel));
        var now = Instant.now();
        class Trace implements PickupNativeHttpsRuntime.Journey {
            final List<String> steps = new ArrayList<>();
            UUID pendingParcel = parcel, proof = selection.proofId(), driver = courier;
            UUID receiptId = UUID.randomUUID();
            boolean mismatch;
            public PickupNativeHttpsRuntime.Assigned assign(java.net.URI actual, Instant until) {
                assertEquals(origin, actual);
                assertEquals(deadline, until);
                steps.add("assign");
                return assigned;
            }
            public void collectOnDevice(PickupNativeHttpsRuntime.Assigned actual, Instant until) {
                assertSame(assigned, actual);
                assertEquals(deadline, until);
                steps.add("device");
            }
            public Detail readPending(PickupNativeHttpsRuntime.Assigned actual) {
                steps.add("pending");
                return new Detail(new Batch(selection, shipment, driver, now, 1, 0),
                        List.of(new Item(pendingParcel, null, null)), true);
            }
            public Receipt receiveAtStation(Detail pending) {
                steps.add("station");
                return new Receipt(receiptId, proof, shipment, station.version(), now, 1);
            }
            public tools.jackson.databind.JsonNode refreshOnDevice(PickupNativeHttpsRuntime.Assigned actual, Instant until) {
                assertEquals(deadline, until);
                boolean received = steps.contains("station");
                steps.add(received ? "received" : "pending-device");
                var item = json.createObjectNode();
                item.put("assignmentId", assignment.id().toString());
                item.put("assignmentVersion", assignment.version());
                item.put("stationId", station.id().toString());
                item.putArray("parcelIds").add(parcel.toString());
                item.put("collectedAt", now.toString());
                if (received) {
                    item.put("receiptId", (mismatch ? UUID.randomUUID() : receiptId).toString());
                    item.put("receivedAt", now.toString());
                } else {
                    item.putNull("receiptId");
                    item.putNull("receivedAt");
                }
                return item;
            }
        }
        var trace = new Trace();
        PickupNativeHttpsRuntime.exchange(trace, origin, deadline, () -> {});
        assertEquals(List.of("assign", "device", "pending", "pending-device", "station", "received"), trace.steps);
        var wrong = new Trace();
        wrong.pendingParcel = UUID.randomUUID();
        assertThrows(IllegalStateException.class, () -> PickupNativeHttpsRuntime.exchange(wrong, origin, deadline, () -> {}));
        assertEquals(List.of("assign", "device", "pending"), wrong.steps);
        var changed = new Trace();
        changed.driver = UUID.randomUUID();
        assertThrows(IllegalStateException.class, () -> PickupNativeHttpsRuntime.exchange(changed, origin, deadline, () -> {}));
        assertFalse(changed.steps.contains("station"));
        var stale = new Trace();
        stale.proof = UUID.randomUUID();
        assertThrows(IllegalStateException.class, () -> PickupNativeHttpsRuntime.exchange(stale, origin, deadline, () -> {}));
        assertFalse(stale.steps.contains("received"));
        var mismatch = new Trace();
        mismatch.mismatch = true;
        assertThrows(IllegalStateException.class, () -> PickupNativeHttpsRuntime.exchange(mismatch, origin, deadline, () -> {}));
        var expired = new Trace();
        assertThrows(IllegalStateException.class, () -> PickupNativeHttpsRuntime.exchange(expired, origin, deadline, () -> {
            if (expired.steps.contains("device")) throw new IllegalStateException("CLOSED");
        }));
        assertEquals(List.of("assign", "device"), expired.steps);
    }

}
