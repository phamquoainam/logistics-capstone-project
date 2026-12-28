package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationDeliveryRelease;
import com.elogistic.backend.identity.internal.ProductionCourierConfiguration;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.internal.CourierDeliveryCompletionConfiguration;
import com.elogistic.backend.orders.internal.infrastructure.*;
import com.elogistic.backend.testsupport.*;
import com.elogistic.backend.workflow.internal.*;
import com.elogistic.backend.workflow.internal.web.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.net.ssl.*;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.context.support.StandardServletEnvironment;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Customer-side consumer of registered Native HTTPS, never a Mobile/camera UAT.
 * Existing upstream owns records/teardown. CI's controlled INSTREAM is explicit;
 * test.pod.real-av-port selects actual approved AV for coupled local acceptance.
 * No production/allowlist/role or shared-target activation is introduced. */
final class CourierCompletionCustomerNativeHttpsRuntime {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @TestConfiguration(proxyBeanMethods=false) @EnableAutoConfiguration
    @Import({ProductionCourierConfiguration.class,CourierDeliveryCompletionConfiguration.class,
        CourierDeliveryCompletionCommands.class,CourierDeliveryCompletionHttp.class,CourierPodInspection.class,OnboardingHttpErrors.class})
    static class Host {}

    private static HttpResponse<String> call(HttpClient client,String origin,String method,String path,byte[] body,
                                             String mime,String token,Long version,UUID key)throws Exception {
        var request=HttpRequest.newBuilder(URI.create(origin+path)).timeout(Duration.ofSeconds(10));
        if(token!=null)request.header("Authorization","Bearer "+token);
        if(mime!=null)request.header("Content-Type",mime);
        if(version!=null)request.header("If-Match","\""+version+"\"");
        if(key!=null)request.header("Idempotency-Key",key.toString());
        request.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(body));
        var response=client.send(request.build(),HttpResponse.BodyHandlers.ofString());
        assertEquals("no-store",response.headers().firstValue("Cache-Control").orElse(""));
        assertTrue(response.headers().allValues("Set-Cookie").isEmpty());return response;
    }
    private static byte[] json(Object value){return JSON.writeValueAsBytes(value);}
    private static void secret(String value)throws Exception {
        assertNotNull(value);assertFalse(value.isBlank());
        Path path=Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY"),"native-http-secrets.txt");
        Files.writeString(path,value+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND,LinkOption.NOFOLLOW_LINKS);
        if(Files.getFileStore(path).supportsFileAttributeView("posix"))Files.setPosixFilePermissions(path,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
    }
    static ReleasedCompletionCohortConsumer.DeadlineAware consumer(CourierNativeHttpsPreparation prepared,CourierNativeHttpsHost.Consumer consumer){
        boolean revoke = Boolean.getBoolean("test.onward.revoke-delivery-confirm");
        if (revoke != (consumer instanceof CourierNativeHttpsHost.RevocationConsumer)) {
            throw new IllegalArgumentException("Revocation requires explicit TEST mode and matching device consumer");
        }
        if (revoke) {
            return (ReleasedCompletionCohortConsumer.RevocationLoad)
                (fixture, source, issuer, release, reference, labels, login, password, until, releaseStep) ->
                    withHost(fixture, source, issuer, release, reference, labels, login, password, until, prepared,
                        consumer, assertInstanceOf(NativeDeliveryRevocation.class, releaseStep));
        }
        if (consumer instanceof CourierNativeHttpsHost.LoadConsumer load) {
            return (ReleasedCompletionCohortConsumer.NativeLoad)
                (fixture, source, issuer, release, reference, labels, login, password, until, releaseStep) ->
                    withHost(fixture, source, issuer, release, reference, labels, login, password, until, prepared, load, releaseStep);
        }
        return (fixture,source,issuer,released,reference,labels,login,password,until)->
            withHost(fixture,source,issuer,released,reference,labels,login,password,until,prepared,consumer,null);
    }
    /** Device consumers reuse the original genuine fixture and this one synchronous Host. */
    static NativeCodCohortProof.Receipt withHost(AdminOnboardingPostgresFixture fixture,DataSource source,JdbcCourierAdmission originalIssuer,
                         JdbcStationDeliveryRelease released,StationDeliveryRelease.Reference reference,
                         List<StationParcelReads.Label> labels,String login,String password,
                         Instant originalAuthorityUntil,CourierNativeHttpsPreparation prepared,
                         CourierNativeHttpsHost.Consumer consumer,
                         ReleasedCompletionCohortConsumer.ReleaseStep releaseStep)throws Exception {
        return withHost(fixture,source,released,reference,labels,login,password,originalAuthorityUntil,
                prepared,consumer,releaseStep,Map.of(),null);
    }

    // Read-only gate before device work. Each pair must be discoverable under the real Courier login.
    static void checkReleasedBatch(AdminOnboardingPostgresFixture fixture, DataSource source,
            CourierNativeHttpsHost.Credentials mobile, Instant until,
            Map<StationDeliveryRelease.Reference,List<StationParcelReads.Label>> checks,
            NativeCodCohortProof.Batch batch,CourierNativeHttpsPreparation android) throws Exception {
        assertTrue(Boolean.getBoolean("test.pod.full-application"));
        assertEquals(3,checks.size());
        assertEquals(3,checks.values().stream().map(NativeCodCohortProof::shipment).distinct().count());
        assertEquals(6,checks.values().stream().flatMap(List::stream).map(StationParcelReads.Label::parcelId).distinct().count());
        var first=checks.entrySet().iterator().next();
        try(var prepared=android!=null?android:CourierNativeHttpsPreparation.forRun("")) {
            assertEquals(android!=null,System.getProperty("test.bl501.device")!=null);
            withHost(fixture,source,null,first.getKey(),first.getValue(),mobile.login(),mobile.password(),
                    until,prepared,null,null,Collections.unmodifiableMap(new LinkedHashMap<>(checks)),batch);
        }
    }

    private static NativeCodCohortProof.Receipt withHost(AdminOnboardingPostgresFixture fixture,DataSource source,
                         JdbcStationDeliveryRelease released,StationDeliveryRelease.Reference reference,
                         List<StationParcelReads.Label> labels,String login,String password,
                         Instant originalAuthorityUntil,CourierNativeHttpsPreparation prepared,
                         CourierNativeHttpsHost.Consumer consumer,
                         ReleasedCompletionCohortConsumer.ReleaseStep releaseStep,
                         Map<StationDeliveryRelease.Reference,List<StationParcelReads.Label>> checks,
                         NativeCodCohortProof.Batch batch)throws Exception {
        assertEquals(2,labels.size());assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
        assertTrue(Instant.now().isBefore(Objects.requireNonNull(originalAuthorityUntil)),"ORIGINAL_COHORT_AUTHORITY_EXPIRED");
        var baseline=CourierCompletionWriterPostgresCases.unrelated(fixture);
        Path directory=prepared.directory;String storePassword=prepared.password;var certificate=prepared.certificate;
        var tls=prepared.tls();int port=prepared.origin.getPort();String origin=prepared.origin.toString();
        String external=System.getProperty("test.pod.real-av-port","");
        boolean fullApplication=Boolean.getBoolean("test.pod.full-application");
        var direct = consumer instanceof NativeCodCohortProof.CollectionDevice cod ? cod : null;
        var loadOnly = consumer instanceof NativeCodStation.LoadOnly load ? load : null;
        if (loadOnly != null) loadOnly.preflight(source,reference,labels,releaseStep,fullApplication,external);
        var frozen = loadOnly == null ? null : StationReleaseNativePostgresCases.immutable(fixture);
        if (consumer instanceof NativeCodCohortProof.Device)
            NativeCodCohortProof.requireDevice(direct,releaseStep,fullApplication,external);
        if(consumer!=null)assertTrue(fullApplication,"External Native consumers require the real packaged Backend");
        try(var controlled=external.isEmpty()?new ClamAvTestDaemon():null;
            var inbox=new CustomerSmtpTestInbox(0,false,false,250,null,120000)) {
            int avPort=controlled==null?Integer.parseInt(external):controlled.port();assertTrue(avPort>0&&avPort<65536);
            System.out.println(controlled==null?"NATIVE_CUSTOMER_HTTPS_REAL_AV_PRIVATE_BYTES_SYNTHETIC_PHOTO_ATTESTATION":"NATIVE_CUSTOMER_HTTPS_CONTROLLED_INSTREAM_COMPONENT_NOT_AV_CAMERA_UAT");
            var properties=new HashMap<String,Object>();
            properties.put("server.address","127.0.0.1");properties.put("server.port",port);properties.put("server.ssl.enabled",true);
            properties.put("server.ssl.key-store",directory.resolve("server.p12").toUri().toString());properties.put("server.ssl.key-store-type","PKCS12");properties.put("server.ssl.key-store-password",storePassword);properties.put("server.ssl.enabled-protocols","TLSv1.2,TLSv1.3");properties.put("server.forward-headers-strategy","NONE");
            properties.put("spring.autoconfigure.exclude","org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration,org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration,org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration");
            properties.put("spring.flyway.enabled",false);properties.put("spring.sql.init.mode","never");properties.put("spring.main.banner-mode","off");properties.put("logging.level.root","WARN");properties.put("server.error.include-message","never");properties.put("server.error.include-stacktrace","never");
            var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var system=generator.generateKeyPair();var pair=generator.generateKeyPair();
            properties.put("identity.security.issuer","https://system.example.invalid");properties.put("identity.security.audience","system-browser");properties.put("identity.security.jwk-set",PricingHttpsRuntime.jwk(system,"system-test"));
            properties.put("customer.security.issuer","https://staff.example.invalid");properties.put("customer.security.audience","customer-browser");properties.put("customer.security.current-kid","pricing-test");properties.put("customer.security.jwk-set",PricingHttpsRuntime.jwk(pair,"pricing-test"));properties.put("customer.security.origin",origin);properties.put("customer.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));
            properties.putAll(fixture.runtimeSettings());properties.put("customer.rollout","SANDBOX");properties.put("identity.courier-native.enabled",true);properties.put("identity.courier-native.environment","TEST");
            properties.put("customer.smtp.mode","TEST_LOOPBACK");properties.put("customer.smtp.host","127.0.0.1");properties.put("customer.smtp.port",inbox.port());properties.put("customer.smtp.sender","courier-sender@example.invalid");properties.put("customer.smtp.approved-sender-domains","example.invalid");
            properties.put("shipping.pilot.environment","TEST");
            for(String flag:List.of("courier-delivery-completions-enabled","delivery-completed-source-enabled","station-delivery-release-enabled","current-delivery-facts-enabled","delivery-restrictions-enabled","courier-pod-evidence-enabled"))properties.put("shipping.pilot."+flag,true);
            properties.put("shipping.pilot.courier-pod-evidence-policy-reference","M4-COURIER-POD-LOCAL-20261206");properties.put("shipping.pilot.courier-pod-evidence-policy-version","1");
            properties.put("shipping.pilot.station-delivery-release-policy-reference","M4-STATION-DELIVERY-RELEASE-LOCAL-20261206");properties.put("shipping.pilot.station-delivery-release-policy-version","1");
            properties.put("shipping.pilot.current-delivery-facts-policy-reference","M4-CURRENT-DELIVERY-FACTS-20261206");properties.put("shipping.pilot.current-delivery-facts-policy-version","1");
            properties.put("shipping.pilot.delivery-restrictions-policy-reference","M3-OPS09A-LOCAL-20261204");properties.put("shipping.pilot.delivery-restrictions-policy-version","1");
            properties.put("shipping.pilot.courier-pod-private-root",directory.resolve("pod").toString());properties.put("shipping.pilot.courier-pod-excluded-roots",directory.resolve("other").toString());properties.put("public.media.local-root",directory.resolve("public").toString());properties.put("support.claim-evidence.private-root",directory.resolve("claims").toString());properties.put("shipping.pilot.courier-pod-clamav-host","127.0.0.1");properties.put("shipping.pilot.courier-pod-clamav-port",avPort);
            if(fullApplication){
                properties.put("merchant.customer-profile.receipt-keys",JSON.writeValueAsString(Map.of("m1",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())))));
                properties.put("merchant.customer-profile.current-receipt-key","m1");
                properties.put("identity.security.current-kid","system-test");
                properties.put("identity.security.origin",origin);
                properties.put("identity.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));
                // Normal assignment detail also uses the existing guarded Orders label reader.
                properties.put("identity.operations.enabled",true);
                properties.put("identity.operations.environment","TEST");
                properties.put("shipping.pilot.station-inventory-enabled",true);
                // Only the pre-release LoadConsumer writes scans. Its booked route and
                // historical tariff readers require the same TEST mode and sorting gate.
                if (releaseStep != null) {
                    properties.put("identity.admin-dashboard.environment", "TEST");
                    properties.put("shipping.pilot.station-sorting-enabled", true);
                }
                properties.put("shipping.pilot.delivery-assignments-enabled",true);
                properties.put("shipping.pilot.delivery-assignments-policy-reference","M4-DELIVERY-ASSIGNMENT-LOCAL-20261206");
                properties.put("shipping.pilot.delivery-assignments-policy-version","1");
                properties.put("PG_DB_URL",fixture.database().url());properties.put("PG_RUNTIME_USER",fixture.database().runtime());properties.put("PG_RUNTIME_PASSWORD",fixture.database().runtimePassword());
            }
            var original = direct == null && loadOnly == null && checks.isEmpty() ? null :
                    NativeCodCohortProof.configure(source, labels, properties, baseline);
            if (loadOnly != null) loadOnly.requireOriginal(original);
            var until = NativeCodCohortProof.deadline(originalAuthorityUntil,original);
            NativeCodCohortProof.CollectionDevice device;
            var observed = new java.util.concurrent.atomic.AtomicReference<NativeCodCohortProof.Receipt>();
            StationDeliveryRelease.Workspace release;
            var environment=new StandardServletEnvironment();environment.getPropertySources().remove("systemEnvironment");environment.getPropertySources().addFirst(new MapPropertySource("owned-native-customer-https",properties));environment.setActiveProfiles("identity","postgres","customer","courier-producer-test");
            Class<?>[] sources=new Class<?>[]{Host.class,
                Class.forName("com.elogistic.backend.platform.internal.infrastructure.PodPrivateEvidenceConfiguration"),
                Class.forName("com.elogistic.backend.platform.internal.infrastructure.ScreenedPodPrivateEvidenceInspection")};
            var issued=new CourierNativeHttpsHost(prepared,reference,labels,login,password);
            try(issued){
            try(var full=fullApplication?CourierCompletionFullBackendProcess.start(properties,directory,tls,origin):null;
                var host=fullApplication?null:new SpringApplicationBuilder(sources)
                    .environment(environment).logStartupInfo(false).initializers(c->{c.getBeanFactory().registerSingleton("dataSource",source);c.getBeanFactory().registerSingleton("identityHttpClock",Clock.systemUTC());c.getBeanFactory().registerSingleton("ownedReleasedDeliveryAssignments",released);}).run();
                var client=HttpClient.newBuilder().sslContext(tls).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()) {
                if(fullApplication)System.out.println("NATIVE_FULL_BACKEND_JAR_MAIN_CLASSES_MATCH_NO_TEST_CLASSPATH_OR_INJECTED_RELEASE_PROVIDER");
                if (!checks.isEmpty()) {
                    assertTrue(fullApplication && consumer==null && releaseStep==null);
                    var workspaces=new LinkedHashMap<StationDeliveryRelease.Reference,StationDeliveryRelease.Workspace>();
                    var originals=new LinkedHashMap<StationDeliveryRelease.Reference,NativeCodCohortProof.Original>();
                    var movements=new HashSet<UUID>();
                    var couriers=new HashSet<UUID>();
                    var sites=new HashSet<UUID>();
                    for(var entry:checks.entrySet()) {
                        var booked=batch.current(entry.getValue());
                        assertEquals(original.from(),booked.from());
                        assertEquals(original.until(),booked.until());
                        var workspace=verifyNativeReadiness(client,origin,entry.getKey(),entry.getValue(),login,password,until,booked,null);
                        NativeCodCohortProof.pair(workspace,entry.getKey(),entry.getValue(),booked);
                        workspaces.put(entry.getKey(),workspace);
                        originals.put(entry.getKey(),booked);
                        assertTrue(movements.add(Objects.requireNonNull(workspace.completed().movementId())));
                        couriers.add(Objects.requireNonNull(workspace.load().courierId()));
                        sites.add(Objects.requireNonNull(workspace.load().siteId()));
                    }
                    assertEquals(1,couriers.size());
                    assertEquals(1,sites.size());
                    assertThrows(IllegalStateException.class,batch::requireComplete);
                    assertEquals(baseline,CourierCompletionWriterPostgresCases.unrelated(fixture));
                    if(System.getProperty("test.bl501.device")!=null) {
                        assertNull(controlled);
                        issued.activate(()->full.isAlive() && batch.deliveryCurrent(),until);
                        for(var entry:checks.entrySet()) {
                            issued.requireCurrent();
                            var ref=entry.getKey();
                            var items=entry.getValue();
                            var booked=originals.get(ref);
                            var workspace=workspaces.get(ref);
                            batch.begin(items,booked,baseline);
                            var binding=NativeCodCohortProof.pair(workspace,ref,items,booked);
                            var seen=new java.util.concurrent.atomic.AtomicReference<NativeCodCohortProof.Receipt>();
                            NativeCollectionOnly.collectBatch(issued,batch.completed(),ref,binding,()->{
                                issued.requireCurrent();
                                var recorded=batch.verify(ref,items,booked,workspace);
                                assertTrue(seen.compareAndSet(null,recorded));
                                return NativeCodCohortProof.collection(binding,recorded);
                            });
                            issued.requireCurrent();
                            assertNotNull(seen.get());
                            assertEquals(seen.get(),batch.verify(ref,items,booked,workspace));
                            var after=CourierCompletionWriterPostgresCases.unrelated(fixture);
                            batch.compare(baseline,after);
                            baseline=after;
                            verifyDeliveredOutsideStation(fixture,ref,items);
                        }
                        assertEquals(3,batch.requireComplete().size());
                        issued.requireCurrent();
                        System.out.println("BL501_THREE_NATIVE_RECEIPTS_SIX_PODS_VERIFIED");
                    } else return null;
                    device=null;
                    release=null;
                } else {
                var initial = fullApplication ? verifyNativeReadiness(client,origin,reference,labels,login,password,
                        until,loadOnly==null ? original : null,loadOnly) : null;
                issued.activate(fullApplication?full::isAlive:host::isActive,until);
                if (releaseStep != null) {
                    var receipts = ((CourierNativeHttpsHost.LoadConsumer) consumer).scanAndConfirmLoad(issued);
                    issued.requireCurrent();
                    if (loadOnly != null) {
                        assertEquals(frozen,StationReleaseNativePostgresCases.immutable(fixture));
                        assertEquals(baseline,CourierCompletionWriterPostgresCases.unrelated(fixture));
                        issued.requireCurrent();
                        loadOnly.release(receipts);
                    } else {
                        releaseStep.complete(receipts);
                    }
                    issued.requireCurrent();
                    baseline = CourierCompletionWriterPostgresCases.unrelated(fixture);
                }
                if (loadOnly != null) {
                    loadOnly.requireReleased();
                    assertEquals(frozen,StationReleaseNativePostgresCases.immutable(fixture));
                    loadOnly.requireOriginal(NativeCodCohortProof.readOriginal(source,original.shipment()));
                    issued.requireCurrent();
                    release=verifyNativeReadiness(client,origin,reference,labels,login,password,until,original,null);
                    issued.requireCurrent();
                    device=loadOnly.transfer(release,fullApplication,external);
                } else {
                    release=initial;
                    device=direct;
                }
                if (consumer instanceof CourierNativeHttpsHost.RevocationConsumer negative) {
                    assertInstanceOf(NativeDeliveryRevocation.class, releaseStep).exercise(issued, negative);
                } else if (device != null) {
                    var pairForDevice=NativeCodCohortProof.pair(release,reference,labels,original);
                    issued.requireCurrent();
                    device.collect(issued, pairForDevice, () -> {
                        var receipt = NativeCodCohortProof.reference(source, issued, original, release);
                        assertTrue(observed.compareAndSet(null, receipt), "COD_REFERENCE_ALREADY_READ");
                        return NativeCodCohortProof.collection(pairForDevice,receipt);
                    });
                    issued.requireCurrent();
                    assertNotNull(observed.get(), "COD_REFERENCE_NOT_OBSERVED");
                } else if (consumer == null) {
                    verifyHttp(issued, client, source, directory);
                } else {
                    consumer.accept(issued);
                }
                }
            }
            assertThrows(IllegalStateException.class,issued::requireCurrent,"A closed Host is never reusable Native authority");
            if(!checks.isEmpty()) {
                assertEquals(baseline,CourierCompletionWriterPostgresCases.unrelated(fixture));
                batch.afterHost(baseline);
                return null;
            }
            if (device != null) {
                assertEquals(observed.get(), NativeCodCohortProof.verify(source,reference,labels,original,release));
                var committed = CourierCompletionWriterPostgresCases.unrelated(fixture);
                NativeCodCohortProof.compare(baseline, committed);
                baseline = committed;
            }
            assertEquals(baseline,CourierCompletionWriterPostgresCases.unrelated(fixture));
            if (consumer instanceof CourierNativeHttpsHost.RevocationConsumer) {
                assertInstanceOf(NativeDeliveryRevocation.class, releaseStep);
                return null;
            }
            var jdbc=new JdbcTemplate(source);assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_evidence WHERE retain_until=accepted_at+INTERVAL '7 days'",Integer.class));
            verifyDeliveredOutsideStation(fixture,reference,labels);
            verifyCustomer(source,labels);
            assertEquals(baseline,CourierCompletionWriterPostgresCases.unrelated(fixture));
            if(device instanceof NativeCollectionOnly e){
                e.afterHost(original,observed.get(),baseline);
                assertEquals(observed.get(),NativeCodCohortProof.verify(source,reference,labels,original,release));
            }
            return observed.get();
            }
        }
    }
    // Read only the original request's outcome. A non-200 response must never trigger a replay.
    private static void observeCompletionFailure(DataSource source, Path directory, int parcelNumber,
            UUID pod, UUID operationKey, HttpResponse<String> response) {
        String code = "UNCLASSIFIED";
        try {
            var body = JSON.readTree(response.body());
            if (body != null && body.path("code").isString()) {
                code = switch (body.path("code").asString()) {
                    case "AUTHORITY_REQUIRED" -> "AUTHORITY_REQUIRED";
                    case "NATIVE_TRANSPORT_REQUIRED" -> "NATIVE_TRANSPORT_REQUIRED";
                    default -> "UNCLASSIFIED";
                };
            }
        } catch (RuntimeException ignored) { /* Never expose raw response content. */ }
        String persisted = "UNVERIFIED";
        try (var connection = source.getConnection()) {
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try (var check = connection.prepareStatement("""
                    SELECT EXISTS (SELECT 1 FROM orders.delivery_pod_evidence WHERE id = ?),
                           EXISTS (SELECT 1 FROM orders.delivery_attempt WHERE accepted_pod_id = ?),
                           EXISTS (SELECT 1 FROM orders.delivery_attempt WHERE accepted_pod_id = ? AND original_key = ?)
                    """)) {
                check.setObject(1, pod);
                check.setObject(2, pod);
                check.setObject(3, pod);
                check.setObject(4, operationKey);
                try (var row = check.executeQuery()) {
                    if (row.next() && row.getBoolean(1)) {
                        persisted = row.getBoolean(3) ? "MATCHING_ATTEMPT"
                            : row.getBoolean(2) ? "OTHER_ATTEMPT" : "POD_ONLY";
                    }
                }
            } finally { connection.rollback(); }
        } catch (java.sql.SQLException | RuntimeException ignored) { /* Unknown is never proof of rollback. */ }
        try {
            Files.write(directory.resolve("delivery-completion-failure-private.json"),
                JSON.writeValueAsBytes(Map.of("status", response.statusCode(), "parcelNumber", parcelNumber,
                    "code", code, "persisted", persisted)), StandardOpenOption.CREATE_NEW);
        } catch (java.io.IOException | RuntimeException ignored) { /* Preserve the original HTTP failure. */ }
    }

    private static void assertPodState(DataSource source, Path directory, UUID parcel, int accepted) throws Exception {
        var jdbc = new JdbcTemplate(source);
        assertEquals(accepted, jdbc.queryForObject(
                "SELECT count(*) FROM orders.delivery_pod_evidence WHERE parcel_id=? AND screening_status='CLEAN'", Integer.class, parcel));
        assertEquals(accepted, jdbc.queryForObject(
                "SELECT count(*) FROM orders.delivery_pod_evidence WHERE parcel_id=?", Integer.class, parcel));
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM orders.delivery_attempt WHERE parcel_id=?", Integer.class, parcel));
        Path root = directory.resolve("pod");
        var objects = jdbc.queryForList("SELECT server_object_id::text FROM orders.delivery_pod_evidence WHERE parcel_id=?",
                String.class, parcel);
        assertEquals(accepted, objects.size());
        try (var paths = Files.walk(root)) {
            assertEquals(objects, paths.filter(Files::isRegularFile).filter(p -> !p.equals(root.resolve(".private-evidence-identity")))
                    .map(root::relativize).map(Path::toString).toList(), "PRIVATE_FILE_INVENTORY");
        }
    }

    private static void verifyDestination(HttpClient client, String origin, String token, String detail,
                                          DataSource source, UUID shipment, String legacyBody) throws Exception {
        var legacy = JSON.readTree(legacyBody);
        assertFalse(legacy.has("deliveryAddress"));
        String destination = detail + "&view=destination";
        assertEquals(401, call(client, origin, "GET", destination, null, null, null, null, null).statusCode());
        assertEquals(400, call(client, origin, "GET", destination + "&view=destination",
            null, null, token, null, null).statusCode());
        var response = call(client, origin, "GET", destination, null, null, token, null, null);
        assertEquals(200, response.statusCode());
        var body = JSON.readTree(response.body());
        assertEquals(Set.of("detail", "deliveryAddress"), body.propertyNames());
        assertTrue(legacy.equals(body.get("detail")), "GET_DETAIL_UNCHANGED");
        var address = body.get("deliveryAddress");
        var fields = Set.of("addressLine", "locality", "administrativeArea");
        assertEquals(fields, address.propertyNames());
        var booked = new JdbcTemplate(source).queryForObject("""
            SELECT (draft_snapshot #> '{recipient,address}')::text FROM orders.pilot_shipment WHERE id=?
            """, String.class, shipment);
        var snapshot = JSON.readTree(booked);
        for (var field : fields) {
            assertTrue(address.get(field).isString() && address.get(field).equals(snapshot.get(field)),
                "DESTINATION_DIFFERS_FROM_BOOKING");
        }
    }

    private static void verifyHttp(CourierNativeHttpsHost issued,HttpClient client,DataSource source,Path directory)throws Exception {
        issued.requireCurrent();String origin=issued.origin().toString();var labels=issued.labels();var credentials=issued.credentials();
        String login=credentials.login(),password=credentials.password();
        var reference=issued.reference();
                var authenticated=call(client,origin,"POST","/api/v1/courier-auth/login",json(Map.of("email",login,"password",password)),"application/json",null,null,null);
                assertEquals(200,authenticated.statusCode(),"GENUINE_EXISTING_COURIER_HTTPS_LOGIN");
                var session=JSON.readTree(authenticated.body());String token=session.get("accessToken").asString(),refresh=session.get("refreshToken").asString();secret(token);secret(refresh);
                try {
                    assertEquals(200,call(client,origin,"GET","/api/v1/courier-auth/me",null,null,token,null,null).statusCode());
                    var output=new java.io.ByteArrayOutputStream();assertTrue(javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",output));byte[] image=output.toByteArray();
                    try {
                        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(image));
                        int parcelNumber = 0;
                        for(var label:labels) {
                            parcelNumber++;
                            String route="/api/v1/courier/delivery-assignments/"+reference.assignmentId()+"/parcels/"+label.parcelId();
                            String detail=route+"/delivery?shipmentId="+label.shipmentId()+"&assignmentVersion="+reference.assignmentVersion();
                            assertEquals(401,call(client,origin,"GET",detail,null,null,null,null,null).statusCode());
                            var initial=call(client,origin,"GET",detail,null,null,token,null,null);assertEquals(200,initial.statusCode());assertEquals("NONE",JSON.readTree(initial.body()).get("state").asString());
                            verifyDestination(client, origin, token, detail, source, label.shipmentId(), initial.body());
                            var body=new HashMap<String,Object>();body.put("shipmentId",label.shipmentId());body.put("assignmentVersion",reference.assignmentVersion());body.put("mime","image/png");body.put("bytes",image.length);body.put("sha256",hash);
                            var invalid=new HashMap<>(body);invalid.put("serverObjectId",UUID.randomUUID());
                            assertEquals(400,call(client,origin,"POST",route+"/pod-reservations",json(invalid),"application/json",token,1L,UUID.randomUUID()).statusCode());
                            if (parcelNumber == 1) {
                                var unsupported = new HashMap<>(body);
                                unsupported.put("mime", "application/pdf");
                                var refused = call(client, origin, "POST", route+"/pod-reservations", json(unsupported),
                                        "application/json", token, 1L, UUID.randomUUID());
                                assertEquals(400, refused.statusCode(), "UNSUPPORTED_POD_TYPE");
                                assertEquals(0, new JdbcTemplate(source).queryForObject(
                                        "SELECT count(*) FROM orders.delivery_pod_reservation WHERE parcel_id=?", Integer.class, label.parcelId()));
                                assertPodState(source, directory, label.parcelId(), 0);
                            }
                            UUID reserveKey=UUID.randomUUID();var reservation=call(client,origin,"POST",route+"/pod-reservations",json(body),"application/json",token,1L,reserveKey);assertEquals(200,reservation.statusCode(),"REGISTERED_NATIVE_RESERVE");
                            var reserved=JSON.readTree(reservation.body());UUID pod=UUID.fromString(reserved.get("podId").asString());assertFalse(reserved.get("receipt").get("replayed").asBoolean());assertNotEquals(reserveKey.toString(),reserved.get("receipt").get("operationId").asString());assertFalse(reservation.body().contains("serverObjectId"));
                            if (parcelNumber == 1) {
                                var wrongType = call(client, origin, "PUT", route+"/pod/"+pod, image,
                                        "image/jpeg", token, 1L, UUID.randomUUID());
                                assertEquals(400, wrongType.statusCode(), "POD_MIME_DISAGREES_WITH_RESERVATION");
                                assertPodState(source, directory, label.parcelId(), 0);
                                var wrongBytes = call(client, origin, "PUT", route+"/pod/"+pod, new byte[image.length],
                                        "image/png", token, 1L, UUID.randomUUID());
                                assertEquals(422, wrongBytes.statusCode(), "POD_BYTES_DISAGREE_WITH_RESERVATION");
                                assertEquals("POD_REJECTED", JSON.readTree(wrongBytes.body()).path("code").asString());
                                assertPodState(source, directory, label.parcelId(), 0);
                                var afterDenials = call(client, origin, "GET", detail, null, null, token, null, null);
                                assertEquals(200, afterDenials.statusCode());
                                assertEquals(JSON.readTree(initial.body()), JSON.readTree(afterDenials.body()));
                            }
                            UUID uploadKey = UUID.randomUUID();
                            var uploaded=call(client,origin,"PUT",route+"/pod/"+pod,image,"image/png",token,1L,uploadKey);assertEquals(200,uploaded.statusCode(),"REGISTERED_NATIVE_RAW_PUT");var accepted=JSON.readTree(uploaded.body());assertEquals(pod.toString(),accepted.get("podId").asString());assertEquals(1,accepted.get("completionVersion").asLong());assertFalse(uploaded.body().contains("serverObjectId"));
                            if (parcelNumber == 1) {
                                assertPodState(source, directory, label.parcelId(), 1);
                                var retry = call(client, origin, "PUT", route+"/pod/"+pod, image, "image/png", token, 1L, uploadKey);
                                assertEquals(200, retry.statusCode(), "ORIGINAL_UPLOAD_RETRY");
                                var replayed = JSON.readTree(retry.body()).get("receipt");
                                assertTrue(replayed.get("replayed").asBoolean());
                                assertEquals(accepted.get("receipt").get("operationId"), replayed.get("operationId"));
                                assertEquals(accepted.get("receipt").get("recordedAt"), replayed.get("recordedAt"));
                                assertPodState(source, directory, label.parcelId(), 1);
                            }
                            assertEquals("NONE",JSON.readTree(call(client,origin,"GET",detail,null,null,token,null,null).body()).get("state").asString(),"Accepted POD alone is not Delivered");
                            UUID completeKey=UUID.randomUUID();byte[] completion=json(Map.of("shipmentId",label.shipmentId(),"assignmentVersion",reference.assignmentVersion(),"podId",pod,"delivered",true));
                            var completed=call(client,origin,"POST",route+"/delivered",completion,"application/json",token,1L,completeKey);
                            if (completed.statusCode() != 200) {
                                observeCompletionFailure(source, directory, parcelNumber, pod, completeKey, completed);
                            }
                            assertEquals(200, completed.statusCode(), "REGISTERED_NATIVE_COMPLETE");
                            var result=JSON.readTree(completed.body());assertEquals("DELIVERED",result.get("detail").get("state").asString());assertEquals(2,result.get("detail").get("completionVersion").asLong());assertFalse(result.get("receipt").get("replayed").asBoolean());assertNotEquals(completeKey.toString(),result.get("receipt").get("operationId").asString());
                            var replay=call(client,origin,"POST",route+"/delivered",completion,"application/json",token,1L,completeKey);assertEquals(200,replay.statusCode());var duplicate=JSON.readTree(replay.body());assertTrue(duplicate.get("receipt").get("replayed").asBoolean());assertEquals(result.get("receipt").get("operationId"),duplicate.get("receipt").get("operationId"));
                            var after = call(client, origin, "GET", detail + "&view=destination", null, null, token, null, null);
                            assertEquals(200, after.statusCode());
                            var delivered = JSON.readTree(after.body());
                            assertEquals(Set.of("detail", "deliveryAddress"), delivered.propertyNames());
                            assertTrue(delivered.get("deliveryAddress").isNull());
                            assertFalse(result.get("detail").has("deliveryAddress"));
                            assertTrue(result.get("detail").equals(delivered.get("detail")));
                            assertTrue(duplicate.get("detail").equals(delivered.get("detail")));
                        }
                    } finally {Arrays.fill(image,(byte)0);}
                } finally {
                    assertEquals(204,call(client,origin,"POST","/api/v1/courier-auth/logout",json(Map.of("refreshToken",refresh)),"application/json",null,null,null).statusCode());
                    assertEquals(401,call(client,origin,"GET","/api/v1/courier-auth/me",null,null,token,null,null).statusCode());
                }
    }
    private static StationDeliveryRelease.Workspace verifyNativeReadiness(HttpClient client,String origin,StationDeliveryRelease.Reference reference,
                                              List<StationParcelReads.Label> labels,String login,String password,
                                              Instant originalAuthorityUntil, NativeCodCohortProof.Original original,
                                              NativeCodStation.LoadOnly loadOnly)throws Exception {
        assertTrue(Instant.now().isBefore(originalAuthorityUntil),"ORIGINAL_COHORT_AUTHORITY_EXPIRED");
        var authenticated=call(client,origin,"POST","/api/v1/courier-auth/login",json(Map.of("email",login,"password",password)),"application/json",null,null,null);
        assertEquals(200,authenticated.statusCode(),"FULL_BACKEND_READINESS_EXISTING_COURIER_LOGIN");
        var session=JSON.readTree(authenticated.body());String token=session.get("accessToken").asString(),refresh=session.get("refreshToken").asString();secret(token);secret(refresh);
        StationDeliveryRelease.Workspace release = null;
        try {
            var workspace = verifyAssignmentNavigation(client,origin,reference,labels,token);
            if (loadOnly != null) {
                assertNull(original);
                loadOnly.checkWorkspace(JSON.readValue(workspace,StationDeliveryRelease.Workspace.class),false);
            }
            if (original != null) {
                release = JSON.readValue(workspace, StationDeliveryRelease.Workspace.class);
                NativeCodCohortProof.requireReleased(release,reference,labels,original);
                NativeCodPreflight.verify(reference,labels,originalAuthorityUntil,original,path -> {
                    var result = call(client,origin,"GET",path,null,null,token,null,null);
                    assertEquals(200,result.statusCode(),"COD_READINESS_DENIED");
                    return JSON.readTree(result.body());
                });
            }
        }
        finally {
            assertEquals(204,call(client,origin,"POST","/api/v1/courier-auth/logout",json(Map.of("refreshToken",refresh)),"application/json",null,null,null).statusCode());
            assertEquals(401,call(client,origin,"GET","/api/v1/courier-auth/me",null,null,token,null,null).statusCode());
        }
        assertTrue(Instant.now().isBefore(originalAuthorityUntil),"ORIGINAL_COHORT_AUTHORITY_EXPIRED");
        return release;
    }
    private static String verifyAssignmentNavigation(HttpClient client,String origin,StationDeliveryRelease.Reference reference,
                                                   List<StationParcelReads.Label> labels,String token)throws Exception {
        String id=reference.assignmentId().toString();
        var sites=call(client,origin,"GET","/api/v1/courier/sites",null,null,token,null,null);assertEquals(200,sites.statusCode());
        var listed=call(client,origin,"GET","/api/v1/courier/delivery-assignments",null,null,token,null,null);assertEquals(200,listed.statusCode(),"NORMAL_APP_ASSIGNMENT_LIST");
        boolean found=false;for(var item:JSON.readTree(listed.body()).get("items"))if(id.equals(item.get("id").asString()))found=true;assertTrue(found,"Original current assignment must be discoverable through normal Home navigation");
        var detailed=call(client,origin,"GET","/api/v1/courier/delivery-assignments/"+id,null,null,token,null,null);assertEquals(200,detailed.statusCode(),"NORMAL_APP_ASSIGNMENT_DETAIL");
        var detail=JSON.readTree(detailed.body());assertEquals(id,detail.get("assignment").get("id").asString());assertEquals(reference.assignmentVersion(),detail.get("assignment").get("version").asLong());
        var expected=labels.stream().map(v->v.parcelId()+":"+v.shipmentId()+":"+v.barcode()).collect(java.util.stream.Collectors.toSet());var actual=new HashSet<String>();for(var item:detail.get("labels"))assertTrue(actual.add(item.get("parcelId").asString()+":"+item.get("shipmentId").asString()+":"+item.get("barcode").asString()));assertEquals(expected,actual);
        var released=call(client,origin,"GET","/api/v1/courier/delivery-assignments/"+id+"/release",null,null,token,null,null);assertEquals(200,released.statusCode(),"NORMAL_APP_RELEASE_WORKSPACE");
        var load=JSON.readTree(released.body()).get("load");assertEquals(id,load.get("reference").get("assignmentId").asString());assertEquals(reference.assignmentVersion(),load.get("reference").get("assignmentVersion").asLong());assertEquals(labels.size(),load.get("items").size());
        System.out.println("NATIVE_FULL_BACKEND_NORMAL_ASSIGNMENT_LIST_DETAIL_RELEASE_SAME_COHORT_PASS");
        return released.body();
    }
    // Independent observation after the HTTPS host has closed. Never create a
    // Station holder or manufacture an issued eligibility view after Release.
    private static void verifyDeliveredOutsideStation(AdminOnboardingPostgresFixture fixture,
            StationDeliveryRelease.Reference reference, List<StationParcelReads.Label> labels) throws Exception {
        assertEquals(2, labels.stream().map(StationParcelReads.Label::parcelId).distinct().count());
        try (var connection = fixture.database().migrationConnection()) {
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute("SET LOCAL ROLE " + fixture.database().owner());
            }
            try (var check = connection.prepareStatement("""
                    SELECT count(*)
                    FROM orders.delivery_attempt a
                    JOIN orders.terminal_delivery_revision t
                      ON t.parcel_id = a.parcel_id AND t.shipment_id = a.shipment_id
                     AND t.revision = a.result_version AND t.attempt_id = a.id
                     AND t.event_id = a.event_id AND t.occurred_at = a.occurred_at
                    JOIN dispatch.custody_movement m ON m.id = a.release_movement_id
                     AND m.delivery_assignment_id = a.assignment_id
                     AND m.movement_kind = 'STATION_DELIVERY_RELEASE'
                    JOIN dispatch.custody_movement_item i ON i.movement_id = m.id
                     AND i.parcel_id = a.parcel_id AND i.shipment_id = a.shipment_id
                     AND i.current_version = a.custody_version
                    JOIN dispatch.pilot_custody c ON c.parcel_id = a.parcel_id AND c.shipment_id = a.shipment_id
                    WHERE a.assignment_id = ? AND a.assignment_version = ?
                      AND a.parcel_id = ? AND a.shipment_id = ?
                      AND a.outcome = 'DELIVERED' AND t.observation = 'DELIVERED' AND t.revision = 2
                      AND c.current_holder_kind <> 'SITE' AND c.current_site_code IS NULL
                    """)) {
                check.setObject(1, reference.assignmentId());
                check.setLong(2, reference.assignmentVersion());
                for (var label : labels) {
                    check.setObject(3, label.parcelId());
                    check.setObject(4, label.shipmentId());
                    try (var rows = check.executeQuery()) {
                        assertTrue(rows.next());
                        assertEquals(1, rows.getInt(1), "Delivery must match its terminal fact and leave the Station pool");
                    }
                }
            } finally {
                connection.rollback();
            }
        }
    }

    private static void verifyCustomer(DataSource source,List<StationParcelReads.Label> labels)throws Exception {
        var occurrences=new DeliveryNoticePublicationProbe(new JdbcCompletedDeliveryOccurrences(source,"TEST",()->true));
        var transport=new com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulOccurrences(source,true,"TEST",true);
        var notices=new RetainedShipmentNotices(source,transport,new JdbcShipmentNoticeBindings(source,true),
            new com.elogistic.backend.merchant.internal.infrastructure.JdbcShipmentNoticeRecipients(source,new com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces(source,true,"TEST"),true,"TEST"),
            new JdbcCustomerRecipientEligibility(source),new com.elogistic.backend.notifications.internal.infrastructure.JdbcShipmentNotices(source,Clock.systemUTC()),true,()->occurrences);
        var manager=new org.springframework.jdbc.datasource.DataSourceTransactionManager(source);
        var worker=new ShipmentNoticeReconciliation(manager,transport,notices,Clock.systemUTC(),true,()->occurrences);worker.reconcile();worker.reconcile();
        UUID shipment=labels.getFirst().shipmentId();var jdbc=new JdbcTemplate(source);
        occurrences.verifyBeforeCustomer(jdbc,shipment);
        UUID org=jdbc.queryForObject("SELECT organization_id FROM orders.pilot_shipment WHERE id=?",UUID.class,shipment);
        S003CustomerBrowserRuntime.verifyDeliveryTracking(source,shipment,org,new HashSet<>(labels.stream().map(StationParcelReads.Label::parcelId).toList()));
    }
}
