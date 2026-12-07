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
    static void verify(AdminOnboardingPostgresFixture fixture,DataSource source,JdbcCourierAdmission originalIssuer,
                       JdbcStationDeliveryRelease released,StationDeliveryRelease.Reference reference,
                       List<StationParcelReads.Label> labels,String login,String password)throws Exception {
        assertEquals(2,labels.size());assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
        var baseline=CourierCompletionWriterPostgresCases.unrelated(fixture);
        Path parent=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toRealPath();
        Path directory=Files.createDirectory(parent.resolve("courier-customer-https-"+UUID.randomUUID()));
        String storePassword=PostgresTestcontainersSupport.password();var certificate=AdminBrowserRuntime.certificate(directory,storePassword);
        var trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);trust.setCertificateEntry("owned-native-customer",certificate);
        var managers=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());managers.init(trust);
        var tls=SSLContext.getInstance("TLS");tls.init(null,managers.getTrustManagers(),new SecureRandom());
        int port;try(var listener=new ServerSocket()){listener.bind(new InetSocketAddress("127.0.0.1",0));port=listener.getLocalPort();}
        String origin="https://127.0.0.1:"+port;
        String external=System.getProperty("test.pod.real-av-port","");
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
            var environment=new StandardServletEnvironment();environment.getPropertySources().remove("systemEnvironment");environment.getPropertySources().addFirst(new MapPropertySource("owned-native-customer-https",properties));environment.setActiveProfiles("identity","postgres","customer","courier-producer-test");
            try(var host=new SpringApplicationBuilder(Host.class,
                    Class.forName("com.elogistic.backend.platform.internal.infrastructure.PodPrivateEvidenceConfiguration"),
                    Class.forName("com.elogistic.backend.platform.internal.infrastructure.ScreenedPodPrivateEvidenceInspection"))
                    .environment(environment).logStartupInfo(false).initializers(c->{c.getBeanFactory().registerSingleton("dataSource",source);c.getBeanFactory().registerSingleton("identityHttpClock",Clock.systemUTC());c.getBeanFactory().registerSingleton("ownedReleasedDeliveryAssignments",released);}).run();
                var client=HttpClient.newBuilder().sslContext(tls).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()) {
                var authenticated=call(client,origin,"POST","/api/v1/courier-auth/login",json(Map.of("email",login,"password",password)),"application/json",null,null,null);
                assertEquals(200,authenticated.statusCode(),"GENUINE_EXISTING_COURIER_HTTPS_LOGIN");
                var session=JSON.readTree(authenticated.body());String token=session.get("accessToken").asString(),refresh=session.get("refreshToken").asString();secret(token);secret(refresh);
                try {
                    assertEquals(200,call(client,origin,"GET","/api/v1/courier-auth/me",null,null,token,null,null).statusCode());
                    var output=new java.io.ByteArrayOutputStream();assertTrue(javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",output));byte[] image=output.toByteArray();
                    try {
                        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(image));
                        for(var label:labels) {
                            String route="/api/v1/courier/delivery-assignments/"+reference.assignmentId()+"/parcels/"+label.parcelId();
                            String detail=route+"/delivery?shipmentId="+label.shipmentId()+"&assignmentVersion="+reference.assignmentVersion();
                            assertEquals(401,call(client,origin,"GET",detail,null,null,null,null,null).statusCode());
                            var initial=call(client,origin,"GET",detail,null,null,token,null,null);assertEquals(200,initial.statusCode());assertEquals("NONE",JSON.readTree(initial.body()).get("state").asString());
                            var body=new HashMap<String,Object>();body.put("shipmentId",label.shipmentId());body.put("assignmentVersion",reference.assignmentVersion());body.put("mime","image/png");body.put("bytes",image.length);body.put("sha256",hash);
                            var invalid=new HashMap<>(body);invalid.put("serverObjectId",UUID.randomUUID());
                            assertEquals(400,call(client,origin,"POST",route+"/pod-reservations",json(invalid),"application/json",token,1L,UUID.randomUUID()).statusCode());
                            UUID reserveKey=UUID.randomUUID();var reservation=call(client,origin,"POST",route+"/pod-reservations",json(body),"application/json",token,1L,reserveKey);assertEquals(200,reservation.statusCode(),"REGISTERED_NATIVE_RESERVE");
                            var reserved=JSON.readTree(reservation.body());UUID pod=UUID.fromString(reserved.get("podId").asString());assertFalse(reserved.get("receipt").get("replayed").asBoolean());assertNotEquals(reserveKey.toString(),reserved.get("receipt").get("operationId").asString());assertFalse(reservation.body().contains("serverObjectId"));
                            var uploaded=call(client,origin,"PUT",route+"/pod/"+pod,image,"image/png",token,1L,UUID.randomUUID());assertEquals(200,uploaded.statusCode(),"REGISTERED_NATIVE_RAW_PUT");var accepted=JSON.readTree(uploaded.body());assertEquals(pod.toString(),accepted.get("podId").asString());assertEquals(1,accepted.get("completionVersion").asLong());assertFalse(uploaded.body().contains("serverObjectId"));
                            assertEquals("NONE",JSON.readTree(call(client,origin,"GET",detail,null,null,token,null,null).body()).get("state").asString(),"Accepted POD alone is not Delivered");
                            UUID completeKey=UUID.randomUUID();byte[] completion=json(Map.of("shipmentId",label.shipmentId(),"assignmentVersion",reference.assignmentVersion(),"podId",pod,"delivered",true));
                            var completed=call(client,origin,"POST",route+"/delivered",completion,"application/json",token,1L,completeKey);assertEquals(200,completed.statusCode(),"REGISTERED_NATIVE_COMPLETE");var result=JSON.readTree(completed.body());assertEquals("DELIVERED",result.get("detail").get("state").asString());assertEquals(2,result.get("detail").get("completionVersion").asLong());assertFalse(result.get("receipt").get("replayed").asBoolean());assertNotEquals(completeKey.toString(),result.get("receipt").get("operationId").asString());
                            var replay=call(client,origin,"POST",route+"/delivered",completion,"application/json",token,1L,completeKey);assertEquals(200,replay.statusCode());var duplicate=JSON.readTree(replay.body());assertTrue(duplicate.get("receipt").get("replayed").asBoolean());assertEquals(result.get("receipt").get("operationId"),duplicate.get("receipt").get("operationId"));
                        }
                    } finally {Arrays.fill(image,(byte)0);}
                } finally {
                    assertEquals(204,call(client,origin,"POST","/api/v1/courier-auth/logout",json(Map.of("refreshToken",refresh)),"application/json",null,null,null).statusCode());
                    assertEquals(401,call(client,origin,"GET","/api/v1/courier-auth/me",null,null,token,null,null).statusCode());
                }
            }
            assertEquals(baseline,CourierCompletionWriterPostgresCases.unrelated(fixture));
            var jdbc=new JdbcTemplate(source);assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_evidence WHERE retain_until=accepted_at+INTERVAL '7 days'",Integer.class));
            verifyCustomer(source,labels);
            assertEquals(baseline,CourierCompletionWriterPostgresCases.unrelated(fixture));
        }
    }
    private static void verifyCustomer(DataSource source,List<StationParcelReads.Label> labels)throws Exception {
        var occurrences=new JdbcCompletedDeliveryOccurrences(source,"TEST",()->true);
        var transport=new com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulOccurrences(source,true,"TEST",true);
        var notices=new RetainedShipmentNotices(source,transport,new JdbcShipmentNoticeBindings(source,true),
            new com.elogistic.backend.merchant.internal.infrastructure.JdbcShipmentNoticeRecipients(source,new com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces(source,true,"TEST"),true,"TEST"),
            new JdbcCustomerRecipientEligibility(source),new com.elogistic.backend.notifications.internal.infrastructure.JdbcShipmentNotices(source,Clock.systemUTC()),true,()->occurrences);
        var manager=new org.springframework.jdbc.datasource.DataSourceTransactionManager(source);
        var worker=new ShipmentNoticeReconciliation(manager,transport,notices,Clock.systemUTC(),true,()->occurrences);worker.reconcile();worker.reconcile();
        UUID shipment=labels.getFirst().shipmentId();var jdbc=new JdbcTemplate(source);
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE source_kind='DELIVERY' AND shipment_id=? AND notice_type='DELIVERY_COMPLETED' AND state='PUBLISHED' AND attempts=1 AND read_at IS NULL",Integer.class,shipment));
        UUID org=jdbc.queryForObject("SELECT organization_id FROM orders.pilot_shipment WHERE id=?",UUID.class,shipment);
        S003CustomerBrowserRuntime.verifyDeliveryTracking(source,shipment,org,new HashSet<>(labels.stream().map(StationParcelReads.Label::parcelId).toList()));
    }
}
