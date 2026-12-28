package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.internal.*;
import com.elogistic.backend.merchant.internal.CustomerProfileConfiguration;
import com.elogistic.backend.platform.internal.infrastructure.PublicMediaConfiguration;
import com.elogistic.backend.platform.internal.web.PublicMediaHttp;
import com.elogistic.backend.workflow.internal.web.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.jwk.*;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.*;
import org.springframework.core.env.MapPropertySource;
import org.springframework.web.context.support.StandardServletEnvironment;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Actual HTTPS production adapters + existing owned PG18 fixture + real SMTP inbox + built browser app.
 * No replacement API, extra container, persistent trust mutation, raw diagnostics or credentials in artifacts. */
final class S003CustomerBrowserRuntime {
    static final String EMAIL="browser-customer@example.invalid";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final List<String> CASES=List.of("retail guest registration uses the real HTTPS API", "verification consumes the actual SMTP message only after confirmation", "verified login has isolated customer cookies and no SYSTEM authority", "profile lost response resolves through the real committed receipt", "support and avatar settings reuse actual self profile without claiming unsupported workflows", "personal support ticket uses real staff assignment conversation review and closure", "business workspace uses real organization membership without reusing Personal facts", "organization support uses committed ticket conversation reports and notices on real HTTPS", "organization contacts and internal work persist through real scoped APIs without Carrier writes", "merchant facilities persist real site-bound parcel preparation and internal handover without Carrier acceptance", "organization team self permissions and invitation lifecycle use real HTTPS without Carrier writes", "personal address book persists CRUD and resolves a lost create through its real receipt", "personal shipping preparation persists address snapshots parcels and unknown-write recovery", "approved simulation quote booking persists shipment parcels and UNPAID obligation with receipt recovery", "station staff scans all parcel labels and atomically accepts custody with visible Personal tracking", "personal shipment ticket completes the real Agent lifecycle and denies a foreign Business binding", "Business shipment ticket completes the real Agent lifecycle and denies a foreign Personal binding", "merchant draft uses the real HTTPS API and resolves one lost write", "logout and recovery request use the actual verified destination", "recovery confirmation changes the credential with the actual second message", "fresh login rejects the old credential and revoked browser loses its workspace", "unknown email and invalid proof do not fabricate account activation");

    @TestConfiguration(proxyBeanMethods=false) @EnableAutoConfiguration
    // Keep the secured Tracking route present even when later producers are
    // off. The controller checks Shipment ownership before reporting unavailable.
    @Import({CustomerLinehaulTrackingHttp.class,
        com.elogistic.backend.dispatch.internal.DestinationDeliveryConfiguration.class,com.elogistic.backend.dispatch.internal.CurrentDeliveryConfiguration.class,com.elogistic.backend.orders.internal.TerminalDeliveryConfiguration.class,com.elogistic.backend.workflow.internal.FreshDeliveryBaselineWorkflow.class,com.elogistic.backend.platform.internal.infrastructure.PrivateEvidenceConfiguration.class,com.elogistic.backend.workflow.internal.web.ClaimEvidenceHttp.class,com.elogistic.backend.orders.internal.OrganizationClaimIntakeConfiguration.class,com.elogistic.backend.workflow.internal.web.OrganizationClaimIntakeHttp.class,ProductionStaffConfiguration.class,com.elogistic.backend.orders.internal.OrganizationSupportConfiguration.class,OrganizationSupportHttp.class,com.elogistic.backend.merchant.internal.OrganizationTeamConfiguration.class,OrganizationTeamHttp.class,com.elogistic.backend.workflow.internal.OrganizationTeamDeliveryConfiguration.class,com.elogistic.backend.workflow.internal.web.MerchantFacilitiesHttp.class,com.elogistic.backend.workflow.internal.web.MerchantFacilityWorkHttp.class,com.elogistic.backend.workflow.internal.web.BusinessReportingHttp.class,com.elogistic.backend.workflow.internal.web.OrganizationShipmentManagementHttp.class,com.elogistic.backend.workflow.internal.web.OrganizationContactsHttp.class,com.elogistic.backend.workflow.internal.web.OrganizationActionsHttp.class,com.elogistic.backend.workflow.internal.web.BusinessShippingHttp.class,com.elogistic.backend.orders.internal.BusinessPreparationConfiguration.class,com.elogistic.backend.workflow.internal.web.BusinessPreparationHttp.class,com.elogistic.backend.workflow.internal.web.BusinessImportHttp.class,com.elogistic.backend.merchant.internal.BusinessWorkspaceConfiguration.class,com.elogistic.backend.notifications.internal.BusinessDashboardConfiguration.class,BusinessWorkspaceHttp.class,com.elogistic.backend.orders.internal.SupportTicketConfiguration.class,com.elogistic.backend.workflow.internal.web.SupportTicketHttp.class,com.elogistic.backend.orders.internal.AnalyticsSourceConfiguration.class,com.elogistic.backend.finance.internal.AnalyticsFinanceConfiguration.class,com.elogistic.backend.notifications.internal.AnalyticsConfiguration.class,com.elogistic.backend.workflow.internal.web.PersonalAnalyticsHttp.class,com.elogistic.backend.dispatch.internal.StationIntakeConfiguration.class,com.elogistic.backend.workflow.internal.web.StationIntakeHttp.class,OperationalStationHttp.class,ProductionIdentityHttpConfiguration.class,ProductionCustomerConfiguration.class,CustomerProfileConfiguration.class,com.elogistic.backend.pricing.internal.PilotPricingConfiguration.class,com.elogistic.backend.orders.internal.PilotBookingConfiguration.class,com.elogistic.backend.finance.internal.PilotFinanceConfiguration.class,com.elogistic.backend.workflow.internal.web.PilotShippingHttp.class,com.elogistic.backend.orders.internal.ShippingDraftConfiguration.class,com.elogistic.backend.workflow.internal.web.ShippingDraftHttp.class,CustomerProfileHttp.class,PersonalAddressHttp.class,MerchantApplicationHttp.class,OnboardingHttpErrors.class,PublicMediaConfiguration.class,PublicMediaHttp.class})
    static class Host {
        @Bean static org.springframework.beans.factory.config.BeanPostProcessor operationsFailureLocation(){
            return new org.springframework.beans.factory.config.BeanPostProcessor(){
                @Override public Object postProcessAfterInitialization(Object bean,String name){
                    if(!(bean instanceof com.elogistic.backend.identity.api.staff.OperationalStaffAdmission))return bean;
                    return java.lang.reflect.Proxy.newProxyInstance(bean.getClass().getClassLoader(),
                        new Class<?>[]{com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.class},(proxy,method,args)->{
                            try{return method.invoke(bean,args);}
                            catch(java.lang.reflect.InvocationTargetException wrapped){
                                Throwable original=wrapped.getCause();
                                if(method.getName().equals("execute"))try{
                                    var frames=java.util.Arrays.stream(original.getStackTrace())
                                        .filter(frame->frame.getClassName().startsWith("com.elogistic.backend."))
                                        .limit(16).map(frame->frame.getClassName()+":"+frame.getLineNumber()).toList();
                                    String code=original instanceof com.elogistic.backend.identity.api.IdentityCommandFailure failure?failure.code().name():
                                        original instanceof com.elogistic.backend.orders.api.PilotHandlingFailure failure?failure.code().name():"OTHER";
                                    Files.writeString(Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")).resolve("operations-admission-safe.txt"),
                                        code+" "+String.join(",",frames)+"\n",java.nio.charset.StandardCharsets.UTF_8,
                                        java.nio.file.StandardOpenOption.CREATE,java.nio.file.StandardOpenOption.APPEND);
                                }catch(java.io.IOException diagnosticUnavailable){/* Preserve the original failure unchanged. */}
                                throw original;
                            }
                        });
                }
            };
        }
        @Bean WebMvcConfigurer customerAssets(){return new WebMvcConfigurer(){
            public void addViewControllers(ViewControllerRegistry routes){for(String path:List.of("/ops","/ops/login","/ops/activate","/ops/station","/ops/counter","/finance","/finance/support","/staff/login","/staff/activate","/staff/cases","/","/services","/tracking","/quote","/coverage","/stations","/news","/faq","/about","/support","/privacy","/terms","/shipping-policy","/organization-invitations/{id}","/login","/register","/verify-email","/recover","/recover/confirm","/personal","/personal/overview","/personal/overview/shipments","/personal/overview/status","/personal/overview/services","/personal/overview/routes","/personal/overview/fees","/personal/overview/parcels","/personal/profile","/personal/addresses","/personal/create","/personal/shipments","/personal/shipments/{id}","/personal/drafts/{id}","/personal/notifications","/personal/lookup","/personal/labels","/personal/action-required","/personal/reports","/personal/billing","/personal/security","/personal/settings","/personal/support","/operations/station","/operations/support","/personal/applications","/personal/applications/{id}","/merchant","/merchant/{org}/overview","/merchant/{org}/notifications","/merchant/{org}/lookup","/merchant/{org}/labels","/merchant/{org}/support","/merchant/{org}/team","/merchant/{org}/contacts","/merchant/{org}/facilities","/merchant/{org}/facilities/{id}","/merchant/{org}/create","/merchant/{org}/preparations","/merchant/{org}/imports","/merchant/{org}/shipments","/merchant/{org}/shipments/{id}"))routes.addViewController(path).setViewName("forward:/index.html");}
            public void addInterceptors(InterceptorRegistry interceptors){interceptors.addInterceptor(new HandlerInterceptor(){
                public boolean preHandle(jakarta.servlet.http.HttpServletRequest request,jakarta.servlet.http.HttpServletResponse response,Object handler){response.setHeader("Cache-Control","no-store");response.setHeader("Referrer-Policy","no-referrer");response.setHeader("X-Content-Type-Options","nosniff");return true;}
            });}
        };}
    }
    private static String randomKey(){byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);try{return Base64.getEncoder().encodeToString(bytes);}finally{Arrays.fill(bytes,(byte)0);}}
    private static String jwk(String id)throws Exception{
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var pair=generator.generateKeyPair();
        return new JWKSet(new RSAKey.Builder((RSAPublicKey)pair.getPublic()).privateKey((RSAPrivateKey)pair.getPrivate()).keyID(id).algorithm(JWSAlgorithm.RS256).keyUse(KeyUse.SIGNATURE).build()).toString(false);
    }
    private static int freeLoopbackPort()throws Exception{try(var socket=new ServerSocket()){socket.bind(new InetSocketAddress("127.0.0.1",0));return socket.getLocalPort();}}
    private static void finishOwned(Process process)throws Exception{
        if(process!=null && process.isAlive()){
            var children=process.toHandle().descendants().toList();for(int i=children.size()-1;i>=0;i--)children.get(i).destroyForcibly();process.destroyForcibly();assertTrue(process.waitFor(10,TimeUnit.SECONDS),"OWNED_BROWSER_PROCESS_CLEANUP_REQUIRED");
        }
    }
    private static X509Certificate certificate(Path directory,String password)throws Exception{
        Path store=directory.resolve("server.p12"),output=directory.resolve("keytool-private.log");
        String executable=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"keytool.exe":"keytool").toString();
        var command=new ProcessBuilder(executable,"-genkeypair","-alias","server","-keyalg","RSA","-keysize","3072","-validity","1","-dname","CN=localhost","-ext","SAN=DNS:localhost,IP:127.0.0.1","-ext","EKU=serverAuth","-storetype","PKCS12","-keystore",store.toString(),"-storepass:env","S003_OWNED_KEYSTORE_PASSWORD","-keypass:env","S003_OWNED_KEYSTORE_PASSWORD","-noprompt");
        command.environment().put("S003_OWNED_KEYSTORE_PASSWORD",password);command.redirectErrorStream(true).redirectOutput(output.toFile());Process child=command.start();
        try{assertTrue(child.waitFor(20,TimeUnit.SECONDS),"OWNED_TEST_CERTIFICATE_TIMEOUT");assertEquals(0,child.exitValue(),"OWNED_TEST_CERTIFICATE_FAILED");}finally{finishOwned(child);}
        var keys=KeyStore.getInstance("PKCS12");try(var input=Files.newInputStream(store)){keys.load(input,password.toCharArray());}
        var certificate=(X509Certificate)keys.getCertificate("server");certificate.checkValidity();
        String pem="-----BEGIN CERTIFICATE-----\n"+Base64.getMimeEncoder(64,new byte[]{'\n'}).encodeToString(certificate.getEncoded())+"\n-----END CERTIFICATE-----\n";Files.writeString(directory.resolve("server-cert.pem"),pem,StandardCharsets.US_ASCII,StandardOpenOption.CREATE_NEW);return certificate;
    }
    static Map<String,Object> properties(Path web,Path directory,String password,String origin,int port,int smtp)throws Exception{
        Map<String,Object> p=new HashMap<>();
        p.put("server.address","127.0.0.1");p.put("server.port",port);p.put("server.ssl.enabled",true);p.put("server.ssl.key-store",directory.resolve("server.p12").toUri().toString());p.put("server.ssl.key-store-type","PKCS12");p.put("server.ssl.key-store-password",password);p.put("server.ssl.enabled-protocols","TLSv1.2,TLSv1.3");p.put("server.forward-headers-strategy","NONE");
        p.put("spring.autoconfigure.exclude","org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration,org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration,org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration");
        p.put("spring.flyway.enabled",false);p.put("spring.sql.init.mode","never");p.put("spring.main.banner-mode","off");p.put("logging.level.root","WARN");p.put("spring.web.resources.static-locations",web.resolve("dist-customer").toUri().toString());p.put("spring.web.resources.cache.cachecontrol.no-store",true);p.put("server.error.include-message","never");p.put("server.error.include-stacktrace","never");p.put("public.media.mode","local");p.put("public.media.local-root",web.resolve("public/media").toString());
        p.put("identity.security.issuer","https://system-runtime.example.invalid");p.put("identity.security.audience","system-browser");p.put("identity.security.current-kid","system-test");p.put("identity.security.jwk-set",jwk("system-test"));p.put("identity.security.origin",origin);p.put("identity.security.limiter-hmac",randomKey());
        p.put("customer.rollout","SANDBOX");p.put("shipping.pilot.environment","TEST");p.put("support.tickets.environment","TEST");p.put("support.tickets.enabled",true);p.put("support.tickets.organization-enabled",true);p.put("business.team.enabled",true);p.put("business.workspace.enabled",true);p.put("business.workspace.environment","TEST");p.put("customer.security.issuer","https://customer-runtime.example.invalid");p.put("customer.security.audience","customer-browser");p.put("customer.security.current-kid","customer-test");p.put("customer.security.jwk-set",jwk("customer-test"));p.put("customer.security.origin",origin);p.put("customer.security.limiter-hmac",randomKey());
        p.put("customer.security.proof-verifier-keys",JSON.writeValueAsString(Map.of("v1",randomKey())));p.put("customer.security.delivery-encryption-keys",JSON.writeValueAsString(Map.of("e1",randomKey())));p.put("customer.security.current-proof-key","v1");p.put("customer.security.current-encryption-key","e1");
        p.put("merchant.customer-profile.receipt-keys",JSON.writeValueAsString(Map.of("m1",randomKey())));p.put("merchant.customer-profile.current-receipt-key","m1");
        p.put("customer.smtp.mode","TEST_LOOPBACK");p.put("customer.smtp.host","127.0.0.1");p.put("customer.smtp.port",smtp);p.put("customer.smtp.sender","no-reply@example.invalid");p.put("customer.smtp.approved-sender-domains","example.invalid");return p;
    }
    @TestConfiguration(proxyBeanMethods=false)
    @Import({Host.class,com.elogistic.backend.orders.internal.CourierDeliveryCompletionConfiguration.class,
        com.elogistic.backend.workflow.internal.CustomerDeliveryTrackingConfiguration.class,com.elogistic.backend.workflow.internal.CustomerLinehaulTrackingConfiguration.class,
        com.elogistic.backend.orders.internal.PublicShipmentTrackingConfiguration.class,
        com.elogistic.backend.workflow.internal.PublicShippingConfiguration.class,
        com.elogistic.backend.workflow.internal.PublicLinehaulTrackingConfiguration.class,
        com.elogistic.backend.dispatch.internal.LinehaulOccurrencesConfiguration.class,
        PublicShipmentTrackingHttp.class,ShipmentTrackingReferenceHttp.class,
        com.elogistic.backend.notifications.internal.ShipmentNoticeStorageConfiguration.class,
        com.elogistic.backend.orders.internal.ShipmentNoticeBindingsConfiguration.class,
        com.elogistic.backend.merchant.internal.ShipmentNoticeRecipientsConfiguration.class,
        com.elogistic.backend.workflow.internal.ShipmentNoticeConsumerConfiguration.class,ShipmentNoticesHttp.class})
    static class DeliveryReadHost {
        @Bean DeliveryNoticeReadProbe deliveryNoticeReadProbe() { return new DeliveryNoticeReadProbe(); }
        /** Passive test-only observation before the unchanged real resolver.
         * Always returns null; never changes workers, admission, response or deadlines. */
        @Bean WebMvcConfigurer deliveryFailureObservation(org.springframework.core.env.Environment environment){
            Path directory=Path.of(environment.getRequiredProperty("owned.delivery-diagnostics-directory")).toAbsolutePath().normalize();
            Path owned=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toAbsolutePath().normalize();
            if(!owned.equals(directory.getParent()))throw new IllegalStateException("OWNED_DELIVERY_DIAGNOSTIC_DIRECTORY_REQUIRED");
            return new WebMvcConfigurer(){
                private int observed;
                @Override public void extendHandlerExceptionResolvers(List<HandlerExceptionResolver> resolvers){
                    resolvers.add(0,(request,response,handler,failure)->{
                        synchronized(this){
                            if(observed++<64)try{
                                var stack=new StringWriter();failure.printStackTrace(new PrintWriter(stack));
                                String text=stack.toString();
                                Files.writeString(directory.resolve("delivery-http-exceptions-private.log"),
                                    "OBSERVATION_"+observed+"\n"+text.substring(0,Math.min(text.length(),32768))+"\n",
                                    StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                            }catch(IOException ignored){/* Observation must not replace the owning resolver. */}
                        }
                        return null;
                    });
                }
            };
        }
    }
    private static ConfigurableApplicationContext host(DataSource source,Map<String,Object> settings){return host(source,settings,Host.class);}
    private static ConfigurableApplicationContext host(DataSource source,Map<String,Object> settings,Class<?> type){
        var environment=new StandardServletEnvironment();environment.getPropertySources().remove("systemEnvironment");environment.getPropertySources().addFirst(new MapPropertySource("owned-spec003-runtime",settings));environment.setActiveProfiles("identity","postgres","customer");
        if(Boolean.TRUE.equals(settings.get("test.pre-intake-cancellation"))){
            if (!Boolean.TRUE.equals(settings.get("identity.operations.enabled"))
                    || !Boolean.TRUE.equals(settings.get("shipping.pilot.delivery-restrictions-enabled"))
                    || !"TEST".equals(settings.get("shipping.pilot.environment"))
                    || !"SANDBOX".equals(settings.get("customer.rollout"))) throw new IllegalStateException("D_TEST_SCOPE");
            environment.addActiveProfile("pre-intake-test");
            return new SpringApplicationBuilder(type,com.elogistic.backend.workflow.internal.web.CustomerCancellationHttp.class,
                    com.elogistic.backend.orders.internal.PreIntakeCancellationConfiguration.class)
                    .environment(environment).logStartupInfo(false).initializers(context->
                        context.getBeanFactory().registerSingleton("dataSource",source)).run();
        }
        return host(source,settings,type,null);
    }
    private static ConfigurableApplicationContext host(DataSource source,Map<String,Object> settings,Class<?> type,
            com.elogistic.backend.finance.internal.infrastructure.JdbcBusinessCodBookings.FreshCoverage coverage){
        return host(source,settings,type,coverage,null);
    }
    private static ConfigurableApplicationContext host(DataSource source,Map<String,Object> settings,Class<?> type,
            com.elogistic.backend.finance.internal.infrastructure.JdbcBusinessCodBookings.FreshCoverage coverage,
            ReturnCompletionPostgresCases returns){
        var environment=new StandardServletEnvironment();environment.getPropertySources().remove("systemEnvironment");environment.getPropertySources().addFirst(new MapPropertySource("owned-spec003-runtime",settings));environment.setActiveProfiles("identity","postgres","customer");
        return new SpringApplicationBuilder(type).environment(environment).logStartupInfo(false).initializers(context->{
            context.getBeanFactory().registerSingleton("dataSource",source);
            if(coverage!=null)context.getBeanFactory().registerSingleton("freshCodReviewCoverage",coverage);
            if(coverage instanceof com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage owned)
                owned.install(context);
            if(returns!=null)returns.capture(context);
        }).run();
    }

    /** Genuine Customer admission/HTTPS/PG against existing completed owned
     * records. Photo/attestation inputs upstream remain explicit components. */
    static void verifyDeliveryTracking(DataSource source,UUID shipment,UUID organization,Set<UUID> parcels)throws Exception{
        verifyCustomerTracking(source, shipment, organization, parcels, CustomerCheckpoint.COMPLETED);
    }

    static void verifyReleasedCustomerBrowser(DataSource source, UUID shipment, Set<UUID> parcels) throws Exception {
        Objects.requireNonNull(shipment);
        assertEquals(2, parcels.size());
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
        UUID organization = jdbc.queryForObject("SELECT organization_id FROM orders.pilot_shipment WHERE id=?",
            UUID.class, shipment);
        assertEquals(Boolean.getBoolean("test.onward.business-booking"), organization != null);
        verifyCustomerTracking(source, shipment, organization, parcels, CustomerCheckpoint.RELEASED);
    }

    private static java.time.Instant completedNoticeReadAt(DataSource source, UUID shipment, UUID notice,
                                                         UUID completionEvent) {
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
        var readAt = jdbc.queryForObject("""
                SELECT n.read_at FROM notification.shipment_notice n
                JOIN orders.pilot_shipment s ON s.id = n.shipment_id
                LEFT JOIN merchant.organization o ON o.id = s.organization_id
                LEFT JOIN merchant.membership m ON m.id = o.initial_owner_membership_id
                  AND m.organization_id = o.id AND m.role = 'OWNER'
                WHERE s.id = ? AND n.id = ? AND n.source_event_id = ?
                  AND n.source_kind = 'DELIVERY' AND n.notice_type = 'DELIVERY_COMPLETED'
                  AND n.owner_kind = s.owner_type
                  AND n.organization_id IS NOT DISTINCT FROM s.organization_id
                  AND n.facility_id IS NOT DISTINCT FROM s.facility_id
                  AND n.recipient_account_id = CASE WHEN s.owner_type = 'PERSONAL' THEN s.owner_id ELSE m.account_id END
                  AND n.state = 'PUBLISHED' AND n.read_at >= n.published_at
                """, java.sql.Timestamp.class, shipment, notice, completionEvent);
        assertNotNull(readAt);
        return readAt.toInstant();
    }

    private enum CustomerCheckpoint { RELEASED, COMPLETED }

    private static final String DELIVERY_SOURCE = "shipping.pilot.delivery-completed-source-enabled";

    // Only replay read-only queries. The live HTTP host and reconciliation worker
    // both read this property, even while an expected 503 is in flight.
    private static HttpResponse<String> verifySourceRecovery(ConcurrentMap<String, Object> settings,
            Callable<HttpResponse<String>> query) throws Exception {
        assertTrue(settings.replace(DELIVERY_SOURCE, true, false));
        try {
            assertEquals(503, query.call().statusCode());
        } finally {
            settings.put(DELIVERY_SOURCE, true);
        }
        var recovered = query.call();
        assertEquals(200, recovered.statusCode());
        return recovered;
    }

    private static void verifyCustomerTracking(DataSource source, UUID shipment, UUID organization,
            Set<UUID> parcels, CustomerCheckpoint checkpoint) throws Exception {
        Path root=Path.of("").toAbsolutePath().normalize().getParent().getParent(),web=root.resolve("app/frontend/web");
        Path directory=Files.createTempDirectory(Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))),"delivery-customer-read-");
        var settings = new ConcurrentHashMap<String, Object>();
        String phase="CERTIFICATE";
        String foreignEmail="delivery-isolation-"+UUID.randomUUID()+"@example.invalid";
        String foreignPassword=com.elogistic.backend.testsupport.PostgresTestcontainersSupport.password();
        try{
            // Enroll before starting the read host: two random-key SMTP workers
            // must never compete for the same verification outbox.
            if(shipment!=null && checkpoint==CustomerCheckpoint.COMPLETED){phase="FOREIGN_CUSTOMER_ENROLLMENT";registerVerifiedCustomer(source,foreignEmail,foreignPassword);}
            phase="CERTIFICATE";
            String password=randomKey();var cert=certificate(directory,password);String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()));int port=freeLoopbackPort();String origin="https://127.0.0.1:"+port;
            var trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);trust.setCertificateEntry("owned-delivery-customer",cert);
            var manager=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());manager.init(trust);var tls=SSLContext.getInstance("TLS");tls.init(null,manager.getTrustManagers(),new SecureRandom());
            try(var smtp=new CustomerSmtpTestInbox(1,false,false,250,null,120000)){
                settings.putAll(properties(web,directory,password,origin,port,smtp.port()));
                settings.put("owned.delivery-diagnostics-directory",directory.toString());
                settings.put(DELIVERY_SOURCE, true);
                // Reuse canonical retained-source prerequisites in this owned
                // closed TEST host; no shared target or Network mutation.
                for(String key:List.of("public-tracking-enabled","public-linehaul-tracking-enabled","public-delivery-tracking-enabled","linehaul-source-enabled","linehaul-lifecycle-source-enabled","station-inventory-enabled","station-sorting-enabled","station-manifest-enabled","linehaul-planning-enabled","linehaul-handover-enabled","linehaul-transport-enabled","linehaul-receiving-enabled"))settings.put("shipping.pilot."+key,true);
                // Storage-only preflight has no configured Staff realm. Its port
                // stays unavailable; only genuine completed cohorts admit the
                // already provisioned TEST Operations source configuration.
                if(shipment!=null){
                    settings.put("shipping.pilot.shipment-notices-enabled",true);settings.put("shipping.pilot.delivery-shipment-notices-enabled",true);
                    settings.put("identity.operations.enabled",true);settings.put("identity.operations.environment","TEST");settings.put("identity.admin-dashboard.environment","TEST");settings.put("merchant.network-coverage-write.enabled",true);
                    settings.put("identity.admin-dashboard.enabled",true);settings.put("dispatch.network-write.enabled",true);
                    settings.put("identity.courier-native.enabled",true);settings.put("identity.courier-native.environment","TEST");
                }
                settings.put("shipping.pilot.courier-pod-evidence-policy-reference","M4-COURIER-POD-LOCAL-20261206");settings.put("shipping.pilot.courier-pod-evidence-policy-version","1");
                phase="BOOT";
                try(var context=host(source,settings,DeliveryReadHost.class);var client=new WorkforceHttpsRuntime.Client(origin,tls,true)){
                    assertEquals(1,context.getBeansOfType(com.elogistic.backend.workflow.internal.CustomerDeliveryTracking.class).size());
                    if (checkpoint == CustomerCheckpoint.RELEASED) {
                        phase = "RELEASED_CUSTOMER_BROWSER";
                        try (var control = new InboxControl(smtp, origin, "customer@example.invalid", false)) {
                            context.getBean(DeliveryNoticeReadProbe.class).observeBrowser(directory, () ->
                                node(web, directory, origin, control, pin, "playwright-released-runtime.config.ts",
                                    organization, shipment, parcels));
                            var report = JSON.readTree(Files.readAllBytes(directory.resolve("safe-browser-results.json")));
                            assertEquals("passed", report.get("status").asString());
                            assertEquals(1, report.get("passed").asInt());
                            assertEquals(0, report.get("failed").asInt());
                            var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
                            assertEquals(1, jdbc.queryForObject("""
                                SELECT count(*) FROM notification.shipment_notice n
                                JOIN orders.pilot_shipment s ON s.id = n.shipment_id
                                LEFT JOIN merchant.organization o ON o.id = s.organization_id
                                LEFT JOIN merchant.membership m ON m.id = o.initial_owner_membership_id
                                  AND m.organization_id = o.id AND m.role = 'OWNER'
                                WHERE s.id = ? AND n.owner_kind = s.owner_type
                                  AND n.organization_id IS NOT DISTINCT FROM s.organization_id
                                  AND n.facility_id IS NOT DISTINCT FROM s.facility_id
                                  AND n.recipient_account_id = CASE WHEN s.owner_type = 'PERSONAL' THEN s.owner_id ELSE m.account_id END
                                  AND n.source_kind = 'TRANSFER'
                                  AND n.state = 'PUBLISHED' AND n.read_at >= n.published_at
                                """, Integer.class, shipment));
                        }
                        return;
                    }
                    var noticeProbe = context.getBean(DeliveryNoticeReadProbe.class);
                    if(shipment==null){
                        String deniedPath = "/api/v1/customer/shipment-notices/" + UUID.randomUUID() + "/read";
                        var denied = noticeProbe.observe(deniedPath, () -> client.call("POST", deniedPath, null, null, true, Map.of()));
                        assertEquals(401, denied.response().statusCode());
                        assertEquals("NO_MVC_HANDLER_OBSERVED", denied.report().get("dispatch"));
                        assertTrue(parcels.isEmpty());assertEquals(401,client.call("GET","/api/v1/customer/shipments/"+UUID.randomUUID()+"/tracking?schemaVersion=PRIVATE_DELIVERY_TRACKING_1",null,null,false,Map.of()).statusCode());
                        try(var anonymous=new WorkforceHttpsRuntime.Client(origin,tls,false)){assertEquals(404,anonymous.call("POST","/api/v1/public/tracking/lookup",Map.of("reference","AP-SIM-"+"a".repeat(32)),null,true,Map.of()).statusCode());}return;
                    }
                    phase="LOGIN";var csrf=client.call("GET","/api/v1/customer-auth/csrf",null,null,false,Map.of());assertEquals(200,csrf.statusCode());String challenge=JSON.readTree(csrf.body()).get("challenge").asString();
                    var login=client.call("POST","/api/v1/customer-auth/login",Map.of("email","customer@example.invalid","password","synthetic-session-password"),null,true,Map.of("X-CSRF-Token",challenge));assertEquals(200,login.statusCode());String access=JSON.readTree(login.body()).get("accessToken").asString();
                    String path=(organization==null?"/api/v1/customer":"/api/v1/merchant-organizations/"+organization)+"/shipments/"+shipment+"/tracking?schemaVersion=PRIVATE_DELIVERY_TRACKING_1&limit=1";
                    phase="READ";long firstStarted=System.nanoTime();var first=client.call("GET",path,null,access,false,Map.of());
                    if(first.statusCode()!=200)Files.writeString(directory.resolve("first-read-failure-private.json"),JSON.writeValueAsString(Map.of(
                        "status",first.statusCode(),"elapsedMillis",(System.nanoTime()-firstStarted)/1_000_000,
                        "body",first.body().substring(0,Math.min(first.body().length(),16384)))),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
                    assertEquals(200,first.statusCode());var one=JSON.readTree(first.body());
                    assertEquals(Set.of("schemaVersion","shipmentId","events","nextEventId","completion"),one.propertyNames());assertEquals(shipment.toString(),one.get("shipmentId").asString());assertTrue(one.get("completion").get("complete").asBoolean());assertEquals(1,one.get("events").size());
                    UUID firstId=UUID.fromString(one.get("events").get(0).get("id").asString());assertEquals(firstId.toString(),one.get("nextEventId").asString());
                    var second=client.call("GET",path+"&afterEvent="+firstId,null,access,false,Map.of());assertEquals(200,second.statusCode());var two=JSON.readTree(second.body());assertEquals(1,two.get("events").size());assertTrue(two.get("nextEventId").isNull());
                    var found=new HashSet<UUID>();for(var value:List.of(one,two)){
                        var event=value.get("events").get(0);assertEquals(Set.of("id","type","occurredAt","parcelIds"),event.propertyNames());assertEquals("DELIVERED",event.get("type").asString());assertEquals(1,event.get("parcelIds").size());assertTrue(found.add(UUID.fromString(event.get("parcelIds").get(0).asString())));
                    }
                    assertEquals(parcels,found);assertEquals(two.get("events").get(0).get("id"),two.get("completion").get("anchorEventId"));assertEquals(two.get("events").get(0).get("occurredAt"),two.get("completion").get("occurredAt"));assertEquals(one.get("completion"),two.get("completion"));
                    for(String field:List.of("siteCode","nextPosition","assignmentId","courierId","releaseMovementId","attemptId","podId","serverObjectId","sha256","price")){assertFalse(first.body().contains(field));assertFalse(second.body().contains(field));}
                    assertEquals("no-store",first.headers().firstValue("Cache-Control").orElseThrow());assertEquals("no-referrer",first.headers().firstValue("Referrer-Policy").orElseThrow());
                    assertEquals(one,JSON.readTree(client.call("GET",path,null,access,false,Map.of()).body()));
                    assertEquals(400,client.call("GET",path+"&afterEvent="+UUID.randomUUID(),null,access,false,Map.of()).statusCode());
                    String missing=path.replace(shipment.toString(),UUID.randomUUID().toString());assertEquals(404,client.call("GET",missing,null,access,false,Map.of()).statusCode());
                    phase="CURRENT_SOURCE";
                    var tracking = verifySourceRecovery(settings,
                        () -> client.call("GET", path, null, access, false, Map.of()));
                    assertEquals(one, JSON.readTree(tracking.body()));
                    try(var foreign=new WorkforceHttpsRuntime.Client(origin,tls,true)){assertEquals(401,foreign.call("GET",path,null,null,false,Map.of()).statusCode());}
                    phase="DELIVERY_NOTICE";
                    String inboxPath=organization==null?"/api/v1/customer/shipment-notices":"/api/v1/merchant-organizations/"+organization+"/shipment-notices";
                    var inbox=client.call("GET",inboxPath,null,access,false,Map.of());assertEquals(200,inbox.statusCode());
                    var inboxBody=JSON.readTree(inbox.body());var deliveryNotices=new ArrayList<tools.jackson.databind.JsonNode>();
                    for(var item:inboxBody.get("notices").get("items"))if(item.get("type").asString().equals("DELIVERY_COMPLETED")&&item.get("shipmentId").asString().equals(shipment.toString()))deliveryNotices.add(item);
                    assertEquals(1,deliveryNotices.size());var deliveredNotice=deliveryNotices.getFirst();assertTrue(deliveredNotice.get("readAt").isNull());
                    assertEquals(Set.of("id","shipmentId","type","publishedAt","readAt"),deliveredNotice.propertyNames());
                    phase="AUTHENTICATED_FOREIGN_OWNER";
                    try(var foreign=new WorkforceHttpsRuntime.Client(origin,tls,true)){
                        var foreignCsrf=foreign.call("GET","/api/v1/customer-auth/csrf",null,null,false,Map.of());assertEquals(200,foreignCsrf.statusCode());
                        String foreignChallenge=JSON.readTree(foreignCsrf.body()).get("challenge").asString();
                        var foreignLogin=foreign.call("POST","/api/v1/customer-auth/login",Map.of("email",foreignEmail,"password",foreignPassword),null,true,Map.of("X-CSRF-Token",foreignChallenge));assertEquals(200,foreignLogin.statusCode());
                        String foreignAccess=JSON.readTree(foreignLogin.body()).get("accessToken").asString();
                        assertEquals(200,foreign.call("GET","/api/v1/customer-auth/me",null,foreignAccess,false,Map.of()).statusCode());
                        var deniedTracking=foreign.call("GET",path,null,foreignAccess,false,Map.of());assertEquals(404,deniedTracking.statusCode());
                        String privateReference=path.substring(0,path.indexOf("/tracking?"))+"/tracking-reference";
                        var deniedReference=foreign.call("GET",privateReference,null,foreignAccess,false,Map.of());assertEquals(404,deniedReference.statusCode());
                        var foreignInbox=foreign.call("GET",inboxPath,null,foreignAccess,false,Map.of());assertEquals(organization==null?200:404,foreignInbox.statusCode());
                        var foreignUnread=foreign.call("GET",inboxPath+"/unread-count",null,foreignAccess,false,Map.of());assertEquals(organization==null?200:404,foreignUnread.statusCode());
                        if(organization==null){assertTrue(JSON.readTree(foreignInbox.body()).get("notices").get("items").isEmpty());assertEquals("0",JSON.readTree(foreignUnread.body()).get("unread").asString());}
                        var foreignWriteCsrf=foreign.call("GET","/api/v1/customer-auth/csrf",null,null,false,Map.of());assertEquals(200,foreignWriteCsrf.statusCode());
                        String foreignWriteChallenge=JSON.readTree(foreignWriteCsrf.body()).get("challenge").asString();
                        var deniedRead=foreign.call("POST",inboxPath+"/"+deliveredNotice.get("id").asString()+"/read",null,foreignAccess,true,Map.of("X-CSRF-Token",foreignWriteChallenge));assertEquals(404,deniedRead.statusCode());
                        for(var denied:List.of(deniedTracking,deniedReference,deniedRead)){
                            assertFalse(denied.body().contains(shipment.toString()));assertFalse(denied.body().contains(deliveredNotice.get("id").asString()));
                            for(UUID parcel:parcels)assertFalse(denied.body().contains(parcel.toString()));
                        }
                        assertEquals(1,new org.springframework.jdbc.core.JdbcTemplate(source).queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE id=? AND read_at IS NULL",Integer.class,UUID.fromString(deliveredNotice.get("id").asString())));
                        var foreignLogoutCsrf=foreign.call("GET","/api/v1/customer-auth/csrf",null,null,false,Map.of());assertEquals(200,foreignLogoutCsrf.statusCode());
                        assertEquals(204,foreign.call("POST","/api/v1/customer-auth/logout",null,foreignAccess,true,Map.of("X-CSRF-Token",JSON.readTree(foreignLogoutCsrf.body()).get("challenge").asString())).statusCode());
                        assertEquals(401,foreign.call("GET","/api/v1/customer-auth/me",null,foreignAccess,false,Map.of()).statusCode());
                    }
                    // Actual built Customer UI consumes these exact completed records.
                    // Keep the original API/PG assertions; the UI marks the same notice,
                    // then the original HTTP assertion verifies idempotent read persistence.
                    phase="CUSTOMER_BROWSER";
                    try(var control=new InboxControl(smtp,origin,"customer@example.invalid",false)){
                        noticeProbe.observeBrowser(directory, () ->
                            node(web,directory,origin,control,pin,"playwright-delivery-runtime.config.ts",organization,shipment,parcels));
                        var browser=JSON.readTree(Files.readAllBytes(directory.resolve("safe-browser-results.json")));
                        assertEquals("passed",browser.get("status").asString());assertEquals(1,browser.get("passed").asInt());assertEquals(0,browser.get("failed").asInt());
                    }
                    // Observe the UI write before any API replay can mark the notice itself.
                    phase="CUSTOMER_BROWSER_NOTICE_READBACK";
                    UUID noticeId = UUID.fromString(deliveredNotice.get("id").asString());
                    UUID completionEvent = UUID.fromString(two.get("completion").get("anchorEventId").asString());
                    var browserReadAt = completedNoticeReadAt(source, shipment, noticeId, completionEvent);
                    phase="DELIVERY_NOTICE";
                    var noticeCsrf=client.call("GET","/api/v1/customer-auth/csrf",null,null,false,Map.of());String noticeChallenge=JSON.readTree(noticeCsrf.body()).get("challenge").asString();
                    String readPath = inboxPath + "/" + noticeId + "/read";
                    DeliveryNoticeReadProbe.Post markRead = () -> client.call("POST", readPath, null, access, true,
                        Map.of("X-CSRF-Token", noticeChallenge));
                    var marked = noticeProbe.observe(readPath, markRead).requireSuccess(directory, 1);
                    var markedNotice=JSON.readTree(marked.body()).get("notice");assertFalse(markedNotice.get("readAt").isNull());
                    var replayed = noticeProbe.observe(readPath, markRead).requireSuccess(directory, 2);
                    assertEquals(markedNotice, JSON.readTree(replayed.body()).get("notice"));
                    assertEquals(browserReadAt, java.time.Instant.parse(markedNotice.get("readAt").asString()));
                    assertEquals(browserReadAt, completedNoticeReadAt(source, shipment, noticeId, completionEvent));
                    assertEquals(200,client.call("GET",inboxPath+"/unread-count",null,access,false,Map.of()).statusCode());
                    try(var unauthorized=new WorkforceHttpsRuntime.Client(origin,tls,true)){assertEquals(401,unauthorized.call("GET",inboxPath,null,null,false,Map.of()).statusCode());}
                    phase="DELIVERY_NOTICE_RECOVERY";
                    var restored = verifySourceRecovery(settings,
                        () -> client.call("GET", inboxPath, null, access, false, Map.of()));
                    int matches = 0;
                    for (var item : JSON.readTree(restored.body()).get("notices").get("items")) {
                        if ("DELIVERY_COMPLETED".equals(item.get("type").asString())
                                && shipment.toString().equals(item.get("shipmentId").asString())) {
                            assertEquals(markedNotice, item);
                            matches++;
                        }
                    }
                    assertEquals(1, matches);
                    assertEquals(browserReadAt, completedNoticeReadAt(source, shipment, noticeId, completionEvent));
                    phase="PUBLIC_REFERENCE";String referencePath=path.substring(0,path.indexOf("/tracking?"))+"/tracking-reference";
                    var referenceResponse=client.call("GET",referencePath,null,access,false,Map.of());assertEquals(200,referenceResponse.statusCode());
                    var referenceBody=JSON.readTree(referenceResponse.body());assertEquals(Set.of("reference"),referenceBody.propertyNames());String publicReference=referenceBody.get("reference").asString();assertTrue(publicReference.matches("APT-[0-9a-f]{64}"));
                    try(var anonymous=new WorkforceHttpsRuntime.Client(origin,tls,false)){
                        phase="PUBLIC_DELIVERY";var publicResponse=anonymous.call("POST","/api/v1/public/tracking/lookup",Map.of("reference",publicReference),null,true,Map.of());assertEquals(200,publicResponse.statusCode());
                        var view=JSON.readTree(publicResponse.body());assertEquals(Set.of("schemaVersion","progress","milestones","simulation"),view.propertyNames());assertEquals("PUBLIC_TRACKING_4",view.get("schemaVersion").asString());assertEquals("DELIVERED",view.get("progress").asString());assertTrue(view.get("simulation").asBoolean());
                        var milestones=view.get("milestones");assertTrue(milestones.size()>=3);assertTrue(milestones.size()<=7);var types=new HashSet<String>();
                        for(var milestone:milestones){assertEquals(Set.of("type","occurredAt"),milestone.propertyNames());assertTrue(types.add(milestone.get("type").asString()));assertDoesNotThrow(()->java.time.Instant.parse(milestone.get("occurredAt").asString()));}
                        assertEquals("BOOKING_CONFIRMED",milestones.get(0).get("type").asString());assertEquals("STATION_ACCEPTED",milestones.get(1).get("type").asString());assertEquals("DELIVERY_CONFIRMED",milestones.get(milestones.size()-1).get("type").asString());assertEquals(two.get("completion").get("occurredAt"),milestones.get(milestones.size()-1).get("occurredAt"));
                        assertFalse(publicResponse.body().contains(shipment.toString()));for(UUID parcel:parcels)assertFalse(publicResponse.body().contains(parcel.toString()));
                        for(String field:List.of("reference","shipmentId","parcelIds","siteCode","assignmentId","courierId","podId","serverObjectId","price","amountVnd"))assertFalse(publicResponse.body().contains("\""+field+"\""));
                        assertEquals("no-store",publicResponse.headers().firstValue("Cache-Control").orElseThrow());assertEquals("no-referrer",publicResponse.headers().firstValue("Referrer-Policy").orElseThrow());
                        assertEquals(view,JSON.readTree(anonymous.call("POST","/api/v1/public/tracking/lookup",Map.of("reference",publicReference),null,true,Map.of()).body()));
                        assertEquals(404,anonymous.call("POST","/api/v1/public/tracking/lookup",Map.of("reference",shipment.toString()),null,true,Map.of()).statusCode());assertEquals(404,anonymous.call("POST","/api/v1/public/tracking/lookup",Map.of("reference","APT-"+UUID.randomUUID().toString().replace("-","")+UUID.randomUUID().toString().replace("-","")),null,true,Map.of()).statusCode());
                        var restoredPublic = verifySourceRecovery(settings, () -> anonymous.call(
                            "POST", "/api/v1/public/tracking/lookup", Map.of("reference", publicReference), null, true, Map.of()));
                        assertEquals(view, JSON.readTree(restoredPublic.body()));
                    }
                    phase="LOGOUT";var logoutCsrf=client.call("GET","/api/v1/customer-auth/csrf",null,null,false,Map.of());assertEquals(200,logoutCsrf.statusCode());String logoutChallenge=JSON.readTree(logoutCsrf.body()).get("challenge").asString();assertEquals(204,client.call("POST","/api/v1/customer-auth/logout",null,access,true,Map.of("X-CSRF-Token",logoutChallenge)).statusCode());assertEquals(401,client.call("GET",path,null,access,false,Map.of()).statusCode());
                }
            }
        }catch(Throwable failure){try(var writer=new PrintWriter(Files.newBufferedWriter(directory.resolve("host-private.log")))){failure.printStackTrace(writer);}throw new AssertionError("DELIVERY_CUSTOMER_READ_FAILED_PHASE_"+phase);}
        finally{settings.clear();Files.deleteIfExists(directory.resolve("server.p12"));}
    }

    @TestConfiguration(proxyBeanMethods=false)
    @Import({Host.class,ProductionCourierConfiguration.class,
        com.elogistic.backend.dispatch.internal.LinehaulIncidentReportsConfiguration.class,
        com.elogistic.backend.workflow.internal.LinehaulIncidentWorkflow.class,
        com.elogistic.backend.workflow.internal.web.LinehaulIncidentHttp.class})
    static class IncidentReadHost {
        @Bean WebMvcConfigurer incidentAssets(){return new WebMvcConfigurer(){
            public void addViewControllers(ViewControllerRegistry routes){routes.addViewController("/ops/linehaul-incidents").setViewName("forward:/index.html");}
        };}
    }
    /** Real native JWT/API report then Ops browser reads the same owned PG Trip.
     * This is Source/Test composition, never installed Android/shared acceptance. */
    static void verifyLinehaulIncidentInbox(DataSource source,String username,String driverUsername,String accountPassword,UUID site,String siteCode,UUID trip,long version,UUID assignment,long assignmentVersion)throws Exception{
        Path root=Path.of("").toAbsolutePath().normalize().getParent().getParent(),web=root.resolve("app/frontend/web");
        Path directory=Files.createTempDirectory(Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))),"linehaul-incident-browser-");
        Map<String,Object> settings=new HashMap<>();String phase="CERTIFICATE";var watcher=Executors.newSingleThreadExecutor();
        try{
            assertTrue(Files.isRegularFile(web.resolve("dist-customer/index.html")));String password=randomKey();var cert=certificate(directory,password);
            String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()));int port=freeLoopbackPort();String origin="https://127.0.0.1:"+port;
            try(var smtp=new CustomerSmtpTestInbox(1,false,false,250,null,120000);var control=new InboxControl(smtp,origin)){
                settings=new ConcurrentHashMap<>(properties(web,directory,password,origin,port,smtp.port()));
                settings.put("identity.operations.enabled",true);settings.put("identity.operations.environment","TEST");settings.put("identity.admin-dashboard.environment","TEST");settings.put("identity.admin-dashboard.enabled",true);settings.put("dispatch.network-write.enabled",true);
                settings.put("identity.courier-native.enabled",true);settings.put("identity.courier-native.environment","TEST");settings.put("merchant.network-coverage-write.enabled",true);
                for(String key:List.of("station-inventory-enabled","station-sorting-enabled","station-manifest-enabled","linehaul-planning-enabled","linehaul-incident-reports-enabled"))settings.put("shipping.pilot."+key,true);
                Files.writeString(directory.resolve("incident-browser-private.json"),JSON.writeValueAsString(Map.of("email",username,"driverEmail",driverUsername,"password",accountPassword,"siteId",site,"siteCode",siteCode,"tripId",trip,"version",version,"assignmentId",assignment,"assignmentVersion",assignmentVersion)),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
                phase="BOOT";try(var context=host(source,settings,IncidentReadHost.class)){
                    assertEquals(1,context.getBeansOfType(com.elogistic.backend.dispatch.api.LinehaulIncidentReports.class).size());
                    // Only the new reader flag on this owned TEST host changes;
                    // no table/grant/network/clock/real target operation.
                    var live=settings;var disabled=watcher.submit(()->{
                        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(100);
                        while(!Files.exists(directory.resolve("incident-disable-request"))){if(System.nanoTime()>deadline)throw new IllegalStateException("OWNED_INCIDENT_FLAG_HANDSHAKE_TIMEOUT");Thread.sleep(25);}
                        live.put("shipping.pilot.linehaul-incident-reports-enabled",false);
                        Files.writeString(directory.resolve("incident-disabled-ack"),"DISABLED",StandardCharsets.US_ASCII,StandardOpenOption.CREATE_NEW);return null;
                    });
                    phase="BROWSER";node(web,directory,origin,control,pin,"playwright-linehaul-incident-runtime.config.ts");disabled.get(5,TimeUnit.SECONDS);
                    var result=JSON.readTree(Files.readAllBytes(directory.resolve("safe-browser-results.json")));assertEquals("passed",result.get("status").asString());assertEquals(1,result.get("passed").asInt());assertEquals(0,result.get("failed").asInt());
                }
            }
        }catch(Throwable failure){try(var writer=new PrintWriter(Files.newBufferedWriter(directory.resolve("host-private.log")))){failure.printStackTrace(writer);}throw new AssertionError("INCIDENT_BROWSER_RUNTIME_FAILED_PHASE_"+phase);}
        finally{watcher.shutdownNow();assertTrue(watcher.awaitTermination(5,TimeUnit.SECONDS));settings.clear();Files.deleteIfExists(directory.resolve("server.p12"));Files.deleteIfExists(directory.resolve("incident-browser-private.json"));}
    }

    /** Existing Native-created IDs, same packaged-JAR origin/TLS/PG; read-only Ops workflow.
     * No substitute Native write, test HTTP composition, private flag mutation or issuer. */
    static void verifyExistingLinehaulIncidentInbox(CourierNativeHttpsPreparation prepared,java.net.URI webOrigin,CustomerSmtpTestInbox smtp,
        UUID actor,String email,String password,UUID site,String siteCode,UUID trip,List<UUID> reportIds)throws Exception{
        prepared.requireCurrent();Path web=Path.of("../../app/frontend/web").toAbsolutePath().normalize();
        Path directory=prepared.directory,input=directory.resolve("incident-existing-private.json");
        assertFalse(reportIds.isEmpty());assertTrue(reportIds.size()<=25);assertEquals(reportIds.size(),new HashSet<>(reportIds).size());
        Files.writeString(input,JSON.writeValueAsString(Map.of("actorId",actor,"email",email,"password",password,"siteId",site,"siteCode",siteCode,"tripId",trip,"reportIds",reportIds)),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        try(var control=new InboxControl(smtp,webOrigin.toString())){
            String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(prepared.certificate.getPublicKey().getEncoded()));
            node(web,directory,webOrigin.toString(),control,pin,"playwright-linehaul-incident-existing-runtime.config.ts");
            var result=JSON.readTree(Files.readAllBytes(directory.resolve("safe-browser-results.json")));
            assertEquals("passed",result.get("status").asString());assertEquals(1,result.get("passed").asInt());assertEquals(0,result.get("failed").asInt());
            prepared.requireCurrent();
        }finally{Files.deleteIfExists(input);}
    }

    /** Actual accepted handling-v2 Ops UI on the SAME full-JAR origin/PG and original Native report IDs. */
    static void verifyExistingLinehaulIncidentHandling(CourierNativeHttpsPreparation prepared,java.net.URI webOrigin,CustomerSmtpTestInbox smtp,
        UUID actor,String email,String password,UUID origin,String originCode,UUID destination,String destinationCode,UUID trip,List<UUID> reportIds)throws Exception{
        prepared.requireCurrent();Path web=Path.of("../../app/frontend/web").toAbsolutePath().normalize();Path input=prepared.directory.resolve("incident-handling-existing-private.json");
        assertFalse(reportIds.isEmpty());assertTrue(reportIds.size()<=25);assertEquals(reportIds.size(),new HashSet<>(reportIds).size());
        Files.writeString(input,JSON.writeValueAsString(Map.of("actorId",actor,"email",email,"password",password,"originId",origin,"originCode",originCode,"destinationId",destination,"destinationCode",destinationCode,"tripId",trip,"reportIds",reportIds)),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        try(var control=new InboxControl(smtp,webOrigin.toString())){
            String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(prepared.certificate.getPublicKey().getEncoded()));
            node(web,prepared.directory,webOrigin.toString(),control,pin,"playwright-linehaul-handling-existing-runtime.config.ts");
            var result=JSON.readTree(Files.readAllBytes(prepared.directory.resolve("safe-browser-results.json")));assertEquals("passed",result.get("status").asString());assertEquals(1,result.get("passed").asInt());assertEquals(0,result.get("failed").asInt());prepared.requireCurrent();
        }finally{Files.deleteIfExists(input);}
    }

    /** Actual Receiving UI, same genuine arrived/rerouted Trip, same packaged Main/PG. */
    static void verifyExistingRoutedReceiving(CourierNativeHttpsPreparation prepared,java.net.URI webOrigin,CustomerSmtpTestInbox smtp,
        String email,String password,UUID originalReceiver,UUID receiver,String receiverCode,UUID trip,boolean complete)throws Exception{
        verifyExistingOpsPage(prepared,webOrigin,smtp,ExistingOpsPage.RECEIVING,
            Map.of("email",email,"password",password,"originalReceiver",originalReceiver,"receiver",receiver,"receiverCode",receiverCode,
                "tripId",trip,"complete",complete));
    }
    enum ExistingOpsPage {
        RECEIVING("receiving-existing-private.json", "playwright-linehaul-receiving-existing-runtime.config.ts"),
        FINAL_ELIGIBILITY("onward-final-private.json", "playwright-onward-final-existing-runtime.config.ts"),
        FINAL_ASSIGNMENT("onward-assignment-private.json", "playwright-onward-assignment-existing-runtime.config.ts"),
        COD_ASSIGNMENT("onward-assignment-private.json", "playwright-e-assignment-existing-runtime.config.ts"),
        COD_RELEASE("e-release-private.json", "playwright-onward-release-write-existing-runtime.config.ts"),
        FINAL_RELEASE("onward-release-private.json", "playwright-onward-release-existing-runtime.config.ts"),
        RELEASE_REASSIGNMENT("release-reassignment-private.json", "playwright-release-reassignment-existing-runtime.config.ts"),
        FINAL_RELEASE_WRITE("onward-release-write-private.json", "playwright-onward-release-write-existing-runtime.config.ts"),
        MANIFEST_CUSTODY("manifest-custody-private.json", "playwright-manifest-custody-existing-runtime.config.ts"),
        TRANSFER_CREATE("transfer-create-private.json", "playwright-transfer-create-runtime.config.ts"),
        TRANSFER_DRIVER_OUTAGE("transfer-driver-outage-private.json", "playwright-transfer-driver-outage-runtime.config.ts");
        final String inputName, config;
        ExistingOpsPage(String inputName, String config) { this.inputName=inputName; this.config=config; }
    }
    static void verifyExistingOpsPage(CourierNativeHttpsPreparation prepared,java.net.URI webOrigin,CustomerSmtpTestInbox smtp,
        ExistingOpsPage page,Map<String,Object> context)throws Exception{
        prepared.requireCurrent();Path web=Path.of("../../app/frontend/web").toAbsolutePath().normalize();
        Path input=prepared.directory.resolve(page.inputName);
        Files.writeString(input,JSON.writeValueAsString(context),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        try(var control=new InboxControl(smtp,webOrigin.toString())){
            String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(prepared.certificate.getPublicKey().getEncoded()));
            node(web,prepared.directory,webOrigin.toString(),control,pin,page.config);
            var result=JSON.readTree(Files.readAllBytes(prepared.directory.resolve("safe-browser-results.json")));
            assertEquals("passed",result.get("status").asString());assertEquals(1,result.get("passed").asInt());assertEquals(0,result.get("failed").asInt());prepared.requireCurrent();
        }finally{Files.deleteIfExists(input);}
    }

    static final class InboxControl implements AutoCloseable {
        private final HttpServer server;private final ExecutorService executor=Executors.newSingleThreadExecutor();private final String nonce=UUID.randomUUID().toString();
        InboxControl(CustomerSmtpTestInbox inbox,String origin)throws Exception{this(inbox,origin,EMAIL,false);}
        InboxControl(CustomerSmtpTestInbox inbox,String origin,String recipient,boolean staff)throws Exception{this(inbox,origin,recipient,staff,false);}
        InboxControl(CustomerSmtpTestInbox inbox,String origin,String recipient,boolean staff,boolean operations)throws Exception{
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.setExecutor(executor);
            server.createContext("/mail/",exchange->{
                try{
                    if(!exchange.getRequestMethod().equals("GET") || !nonce.equals(exchange.getRequestHeaders().getFirst("X-Owned-Inbox-Nonce")) || !Set.of("/mail/0","/mail/1","/mail/2").contains(exchange.getRequestURI().toString())){exchange.sendResponseHeaders(404,-1);return;}
                    int index=Integer.parseInt(exchange.getRequestURI().getPath().substring(6));var message=inbox.message(index);if(message.isEmpty()){exchange.sendResponseHeaders(202,-1);return;}
                    byte[] bytes=message.get();String code=null,invitation=null;
                    try{
                        var mime=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new ByteArrayInputStream(bytes));
                        if(mime.getAllRecipients().length!=1 || !recipient.equals(mime.getAllRecipients()[0].toString()))throw new IllegalStateException();
                        String content=CustomerSmtpTestInbox.plainText(mime);
                        if(staff){var link=java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(origin)+(operations?"/ops/activate":"/staff/activate")+"#proofId=[a-f0-9-]{36}&token=[A-Za-z0-9_-]{43}").matcher(content);if(!link.find())throw new IllegalStateException();invitation=link.group();}
                        else if(content.contains("#proofId="))throw new IllegalStateException();
                        else if(content.contains("/organization-invitations/")){var link=java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(origin)+"/organization-invitations/[a-f0-9-]{36}#proof=[A-Za-z0-9_-]{43}").matcher(content);if(!link.find())throw new IllegalStateException();invitation=link.group();}else{var otp=java.util.regex.Pattern.compile("(?m)^([0-9]{6})\\r?$").matcher(content);if(!otp.find())throw new IllegalStateException();code=otp.group(1);}
                    }finally{Arrays.fill(bytes,(byte)0);}
                    byte[] response=JSON.writeValueAsBytes(invitation==null?Map.of("code",code):Map.of("invitation",invitation));exchange.getResponseHeaders().set("Content-Type","application/json");exchange.getResponseHeaders().set("Cache-Control","no-store");exchange.sendResponseHeaders(200,response.length);exchange.getResponseBody().write(response);Arrays.fill(response,(byte)0);
                }catch(Exception invalid){exchange.sendResponseHeaders(503,-1);}finally{exchange.close();}
            });server.start();
        }
        String origin(){return "http://127.0.0.1:"+server.getAddress().getPort();}
        public void close()throws Exception{server.stop(0);executor.shutdownNow();assertTrue(executor.awaitTermination(5,TimeUnit.SECONDS),"OWNED_INBOX_CONTROL_CLEANUP_REQUIRED");}
    }
    @TestConfiguration(proxyBeanMethods=false)
    @Import({Host.class,StationCounterHttp.class})
    static class CounterHost {
        @Bean StationCounterHttp.Desk stationDesk(CounterBookingPostgresCases fixture,
                com.elogistic.backend.identity.api.staff.OperationalStaffAdmission staff) {
            return fixture.browserDesk(staff);
        }
    }

    static void runStationCounter(DataSource source, CounterBookingPostgresCases fixture,
            UUID station, UUID transaction, String staffPassword) throws Exception {
        Path web = Path.of("../frontend/web").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(web.resolve("dist-customer/index.html")));
        Path directory = Files.createTempDirectory(Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")), "counter-browser-");
        try (var smtp = new CustomerSmtpTestInbox(1,false,false,250,null,120000)) {
            String password = randomKey();
            var cert = certificate(directory,password);
            String pin = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()));
            int port = freeLoopbackPort();
            String origin = "https://127.0.0.1:" + port;
            var settings = properties(web,directory,password,origin,port,smtp.port());
            settings.put("identity.operations.enabled",true);
            settings.put("identity.operations.environment","TEST");
            settings.put("identity.staff.enabled",true);
            settings.put("identity.staff.environment","TEST");
            settings.put("support.tickets.organization-enabled",false);
            settings.put("shipping.pilot.station-counter-enabled",true);
            var environment = new StandardServletEnvironment();
            environment.getPropertySources().remove("systemEnvironment");
            environment.getPropertySources().addFirst(new MapPropertySource("owned-counter",settings));
            environment.setActiveProfiles("test","identity","postgres","customer");
            try (var context = new SpringApplicationBuilder(CounterHost.class).environment(environment)
                    .logStartupInfo(false).initializers(app -> {
                        app.getBeanFactory().registerSingleton("dataSource",source);
                        app.getBeanFactory().registerSingleton("counterFixture",fixture);
                    }).run()) {
                context.getBean(StationCounterHttp.class);
                var command = browserCommand(web,directory,origin,pin,"playwright-counter-runtime.config.ts");
                command.environment().put("J3_PASSWORD",staffPassword);
                command.environment().put("J3_STATION",station.toString());
                command.environment().put("J3_TRANSACTION",transaction.toString());
                var process = command.start();
                try {
                    var pdf = directory.resolve("labels.pdf");
                    var codes = directory.resolve("codes.json");
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(110);
                    while (!process.waitFor(150,TimeUnit.MILLISECONDS)) {
                        assertTrue(System.nanoTime()<deadline,"COUNTER_BROWSER_TIMEOUT");
                        if (Files.exists(codes) || !Files.isRegularFile(pdf,LinkOption.NOFOLLOW_LINKS)) continue;
                        assertTrue(Files.size(pdf) <= 4_194_304);
                        try (var document = org.apache.pdfbox.Loader.loadPDF(pdf.toFile())) {
                            assertEquals(2,document.getNumberOfPages());
                            var decoded = List.of(CounterBookingPostgresCases.readBarcode(document,0),
                                    CounterBookingPostgresCases.readBarcode(document,1));
                            Path tmp = Files.writeString(directory.resolve("codes.tmp"),
                                    JSON.writeValueAsString(decoded),StandardOpenOption.CREATE_NEW);
                            Files.move(tmp,codes,StandardCopyOption.ATOMIC_MOVE);
                        }
                    }
                    assertEquals(0,process.exitValue(),"COUNTER_BROWSER_FAILED");
                    var result = JSON.readTree(Files.readAllBytes(directory.resolve("safe-browser-results.json")));
                    assertEquals("passed",result.get("status").asString());
                    assertEquals(1,result.get("passed").asInt());
                    assertTrue(Files.isRegularFile(codes));
                } finally { finishOwned(process); }
            }
        } finally {
            for (String file : List.of("server.p12","labels.pdf","labels.pdf.part","codes.json","codes.tmp"))
                Files.deleteIfExists(directory.resolve(file));
        }
    }

    private static ProcessBuilder browserCommand(Path web,Path directory,String origin,String pin,String config)throws Exception{
        if(System.getenv("NODE_OPTIONS")!=null && !System.getenv("NODE_OPTIONS").isBlank())throw new IllegalStateException("UNTRUSTED_NODE_OPTIONS");
        Process check=new ProcessBuilder("node","--version").redirectErrorStream(true).start();try{String version=new String(check.getInputStream().readNBytes(128),StandardCharsets.UTF_8).strip();assertTrue(check.waitFor(10,TimeUnit.SECONDS));assertEquals("v24.13.0",version,"PINNED_BROWSER_NODE_REQUIRED");}finally{finishOwned(check);}
        var command=new ProcessBuilder("node",web.resolve("node_modules/@playwright/test/cli.js").toString(),"test","--config",web.resolve(config).toString()).directory(web.toFile()).redirectErrorStream(true).redirectOutput(directory.resolve("browser-private.log").toFile());
        var env=command.environment();env.keySet().removeIf(k->k.startsWith("PG_") || k.startsWith("IDENTITY_") || k.startsWith("CUSTOMER_") || Set.of("GITHUB_TOKEN","ACTIONS_RUNTIME_TOKEN","ACTIONS_ID_TOKEN_REQUEST_TOKEN").contains(k));
        env.put("S003_BROWSER_ORIGIN",origin);env.put("S003_BROWSER_CERT",directory.resolve("server-cert.pem").toString());env.put("S003_BROWSER_SPKI",pin);env.put("S003_BROWSER_PRIVATE_DIRECTORY",directory.toString());env.put("NODE_EXTRA_CA_CERTS",directory.resolve("server-cert.pem").toString());env.put("C04_SAFE_REPORT",directory.resolve("safe-browser-results.json").toString());
        return command;
    }
    private static void node(Path web,Path directory,String origin,InboxControl inbox,String pin)throws Exception{node(web,directory,origin,inbox,pin,"playwright-customer-runtime.config.ts");}
    private static void node(Path web,Path directory,String origin,InboxControl inbox,String pin,String config)throws Exception{
        node(web,directory,origin,inbox,pin,config,null);
    }
    private static void node(Path web,Path directory,String origin,InboxControl inbox,String pin,String config,UUID organization)throws Exception{
        node(web,directory,origin,inbox,pin,config,organization,null,Set.of());
    }
    private static void node(Path web,Path directory,String origin,InboxControl inbox,String pin,String config,UUID organization,UUID shipment,Set<UUID> parcels)throws Exception{
        node(web,directory,origin,inbox,pin,config,organization,shipment,parcels,false);
    }
    private static void node(Path web,Path directory,String origin,InboxControl inbox,String pin,String config,UUID organization,UUID shipment,Set<UUID> parcels,boolean codIntake)throws Exception{
        node(web,directory,origin,inbox,pin,config,organization,shipment,parcels,codIntake,false);
    }
    private static void node(Path web,Path directory,String origin,InboxControl inbox,String pin,String config,UUID organization,UUID shipment,Set<UUID> parcels,boolean codIntake,boolean cancellation)throws Exception{
        node(web,directory,origin,inbox,pin,config,organization,shipment,parcels,codIntake,cancellation,false,null,null);
    }
    private static void node(Path web,Path directory,String origin,InboxControl inbox,String pin,String config,UUID organization,UUID shipment,Set<UUID> parcels,boolean codIntake,boolean cancellation,boolean batch,java.time.Instant batchUntil,PickupDispatch dispatch)throws Exception{
        if(batch && (!codIntake || organization==null || !"playwright-operations-runtime.config.ts".equals(config)
                || shipment!=null || Boolean.getBoolean("test.e.business-clock") || !parcels.isEmpty()))
            throw new IllegalArgumentException("COD_BATCH_TEST_ONLY");
        if(cancellation && (codIntake || !"playwright-operations-runtime.config.ts".equals(config) || shipment!=null))throw new IllegalArgumentException("D_TEST_SCOPE");
        var command=browserCommand(web,directory,origin,pin,config);
        var env=command.environment();
        env.put("S003_BROWSER_INBOX",inbox.origin());env.put("S003_BROWSER_INBOX_NONCE",inbox.nonce);
        env.remove("S003_OPERATIONS_BUSINESS_ORGANIZATION");
        env.remove("S003_COD_INTAKE");
        env.remove("S003_COD_BATCH");
        env.remove("S003_PICKUP_DISPATCH_PASSWORD");
        if(dispatch!=null){
            assertEquals("playwright-pickup-booking-runtime.config.ts",config);
            env.put("S003_PICKUP_DISPATCH_PASSWORD",dispatch.password());
        }
        if(batch)env.put("S003_COD_BATCH","BL501");
        env.remove("S003_PRE_INTAKE_TEST");
        env.remove("S003_RETURN_SOURCE");
        if(Boolean.getBoolean("test.return-source")) {
            if(organization==null || codIntake || cancellation || !"playwright-operations-runtime.config.ts".equals(config))throw new IllegalArgumentException("RETURN_SOURCE_SCOPE");
            env.put("S003_RETURN_SOURCE","true");
        }
        if(cancellation)env.put("S003_PRE_INTAKE_TEST","true");
        if(codIntake)env.put("S003_COD_INTAKE","1");
        if(organization!=null)env.put("S003_OPERATIONS_BUSINESS_ORGANIZATION",organization.toString());
        env.remove("S003_DELIVERY_SHIPMENT");env.remove("S003_DELIVERY_PARCELS");
        if(shipment!=null){
            if(!Set.of("playwright-delivery-runtime.config.ts","playwright-released-runtime.config.ts").contains(config)||parcels.size()!=2)throw new IllegalArgumentException("OWNED_DELIVERY_BROWSER_BINDING_REQUIRED");
            env.put("S003_DELIVERY_SHIPMENT",shipment.toString());env.put("S003_DELIVERY_PARCELS",parcels.stream().map(UUID::toString).sorted().collect(java.util.stream.Collectors.joining(",")));
        }
        if(batchUntil!=null)assertTrue(java.time.Instant.now().isBefore(batchUntil),"BL501_BROWSER_EXPIRED");
        Process process=command.start();
        try{
            long timeout=TimeUnit.SECONDS.toMillis(180);
            if(batchUntil!=null)timeout=Math.min(timeout,java.time.Duration.between(java.time.Instant.now(),batchUntil).toMillis());
            assertTrue(timeout>0 && process.waitFor(timeout,TimeUnit.MILLISECONDS),"OWNED_BROWSER_TIMEOUT");
            assertEquals(0,process.exitValue(),"CUSTOMER_BROWSER_RUNTIME_FAILED");
        }finally{finishOwned(process);}
    }
    /** Explicit allowlisted checkpoints, independent of source-line shifts; never publish private errors or values. */
    private static String stationFailurePhase(Path directory)throws IOException{
      try {
        Path file=directory.resolve("label-failure-stage.json");
        if(!Files.isRegularFile(file)||Files.isSymbolicLink(file)||Files.size(file)>65536)return "BROWSER";
        var marker=JSON.readTree(Files.readAllBytes(file));if(!marker.isObject()||!marker.propertyNames().equals(Set.of("stage"))||!marker.path("stage").isString())return "BROWSER";
        String stage=marker.path("stage").asString();
        return Set.of("LABEL_NAVIGATION","LABEL_REQUEST","LABEL_RESPONSE_WAIT","LABEL_MIME","LABEL_PRIVACY","LABEL_ACTIONS","LABEL_DOWNLOAD","LABEL_FILE_BINDING","LABEL_FILE_MAGIC").contains(stage)||stage.matches("LABEL_HTTP_[1-5][0-9]{2}")?stage:"BROWSER";
      } catch(IOException|RuntimeException malformed) {
        // Optional diagnostics must neither mask the original failed test nor expose malformed private JSON.
        return "BROWSER";
      }
    }
    /** Validate actual browser-saved bytes against the owned PostgreSQL source, not a DevTools payload copy. */
    private static void verifyDownloadedLabels(DataSource source,Path directory)throws Exception{
        record Parcel(UUID id,String shipmentCode){}
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);
        var parcels=jdbc.query("SELECT p.id,s.code FROM orders.pilot_parcel p JOIN orders.pilot_shipment s ON s.id=p.shipment_id JOIN identity.user_account a ON a.id=s.owner_id WHERE a.email=? ORDER BY p.parcel_number",(r,n)->new Parcel(r.getObject(1,UUID.class),r.getString(2)),EMAIL);
        assertEquals(2,parcels.size(),"OWNED_BROWSER_LABEL_SOURCE_REQUIRED");
        Set<String> expected=new HashSet<>();for(var parcel:parcels)expected.add("AP-P-"+parcel.id().toString().replace("-",""));
        for(int read=0;read<5;read++){
            Path file=directory.resolve("customer-label-"+read+".pdf");assertTrue(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)&&!Files.isSymbolicLink(file),"OWNED_BROWSER_DOWNLOAD_REQUIRED");assertTrue(Files.size(file)>5&&Files.size(file)<=12*1024*1024,"BOUNDED_BROWSER_DOWNLOAD_REQUIRED");
            try(var pdf=org.apache.pdfbox.Loader.loadPDF(file.toFile())){
                assertEquals(parcels.size(),pdf.getNumberOfPages(),"BROWSER_LABEL_PAGE_COUNT_REQUIRED");String text=new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);assertTrue(text.contains("UNPAID")&&text.contains("LOCAL/TEST SIMULATION"),"BROWSER_LABEL_POLICY_REQUIRED");
                for(var parcel:parcels)assertTrue(text.contains(parcel.shipmentCode()),"BROWSER_LABEL_SHIPMENT_BINDING_REQUIRED");
                var renderer=new org.apache.pdfbox.rendering.PDFRenderer(pdf);Set<String> observed=new HashSet<>();
                for(int page=0;page<pdf.getNumberOfPages();page++){
                    var box=pdf.getPage(page).getMediaBox();assertEquals(100*72/25.4,box.getWidth(),0.1);assertEquals(150*72/25.4,box.getHeight(),0.1);
                    var image=renderer.renderImageWithDPI(page,300);var bitmap=new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(new com.google.zxing.client.j2se.BufferedImageLuminanceSource(image)));
                    var code=new com.google.zxing.MultiFormatReader().decode(bitmap,Map.of(com.google.zxing.DecodeHintType.POSSIBLE_FORMATS,List.of(com.google.zxing.BarcodeFormat.CODE_128),com.google.zxing.DecodeHintType.TRY_HARDER,true)).getText();assertTrue(expected.contains(code)&&observed.add(code),"BROWSER_LABEL_PARCEL_BINDING_REQUIRED");
                }
                assertEquals(expected,observed,"BROWSER_LABEL_COMPLETE_PARCEL_SET_REQUIRED");
            }
        }
    }
    private static void verifyDownloadedHandover(DataSource source,Path directory)throws Exception{
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);
        // Only the READY list determines the document, even when another
        // Operator subsequently books an unrelated parcel at this warehouse.
        var ids=jdbc.query("""
                SELECT c.parcel_id FROM orders.merchant_handover_preparation h
                JOIN merchant.facility f ON f.id=h.facility_id AND f.organization_id=h.organization_id
                JOIN orders.merchant_handover_shipment s ON s.batch_id=h.id AND s.active
                JOIN orders.merchant_handover_check c ON c.batch_id=h.id AND c.shipment_id=s.shipment_id
                WHERE f.code='BROWSER-WH-1' AND h.state='READY' AND c.result='PRESENT' AND c.cycle=h.cycle
                """,(r,n)->r.getObject(1,UUID.class));
        assertEquals(2,Set.copyOf(ids).size());
        assertEquals(2,ids.size());
        var other=jdbc.queryForObject("""
                SELECT p.id FROM orders.pilot_parcel p JOIN orders.pilot_shipment s ON s.id=p.shipment_id
                JOIN merchant.facility f ON f.id=s.facility_id AND f.organization_id=s.organization_id
                JOIN orders.organization_preparation d ON d.id=s.organization_preparation_id
                WHERE f.code='BROWSER-WH-1' AND d.source_order_reference='WH-XLSX-1'
                """, UUID.class);
        assertNotNull(other);
        assertFalse(ids.contains(other));
        Path file=directory.resolve("merchant-handover-real.pdf");
        assertTrue(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)&&!Files.isSymbolicLink(file));
        try(var pdf=org.apache.pdfbox.Loader.loadPDF(file.toFile())){
            assertEquals(1,pdf.getNumberOfPages());
            String text=new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
            assertTrue(text.contains("LOCAL/TEST SIMULATION")&&text.contains("NOT_CARRIER_ACCEPTANCE"));
            for(UUID id:ids) assertTrue(text.contains("AP-P-"+id.toString().replace("-","")));
            assertFalse(text.contains("AP-P-"+other.toString().replace("-","")));
            assertFalse(text.contains("Synthetic Warehouse Contact"));
        }
    }
    /** Focused Staff browser slice on the caller's already-owned isolated DB, never the demo DS. */
    static void runStaff(DataSource source,DataSource operator)throws Exception{
        Path root=Path.of("").toAbsolutePath().normalize().getParent().getParent(),web=root.resolve("app/frontend/web");
        Path base=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))),directory=Files.createTempDirectory(base,"staff-browser-");
        Map<String,Object> settings=new HashMap<>();String phase="CERTIFICATE";
        try{
            assertTrue(Files.isRegularFile(web.resolve("dist-customer/index.html")));
            String password=randomKey();var cert=certificate(directory,password);String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()));
            int port=freeLoopbackPort();String origin="https://127.0.0.1:"+port;
            try(var smtp=new CustomerSmtpTestInbox(1,false,false,250,null,120000);var control=new InboxControl(smtp,origin,"browser-cskh@example.invalid",true)){
                settings=properties(web,directory,password,origin,port,smtp.port());settings.put("identity.staff.enabled",true);settings.put("identity.staff.environment","TEST");
                var verifier=JSON.readTree((String)settings.get("customer.security.proof-verifier-keys")).get("v1").asString();var encryption=JSON.readTree((String)settings.get("customer.security.delivery-encryption-keys")).get("e1").asString();
                byte[] v=Base64.getDecoder().decode(verifier),e=Base64.getDecoder().decode(encryption);
                try{
                    var protection=new InvitationProtection(Map.of("v1",v),"v1",Map.of("e1",e),"e1");
                    new LocalSupportStaffProvisioner(operator,protection).provision(new LocalSupportStaffProvisioner.OfflineStaffProvision(UUID.randomUUID(),"Synthetic CSKH Browser","browser-cskh@example.invalid","Synthetic isolated browser verification"));
                }finally{Arrays.fill(v,(byte)0);Arrays.fill(e,(byte)0);}
                phase="BOOT";try(var context=host(source,settings)){
                    phase="BROWSER";node(web,directory,origin,control,pin,"playwright-staff-runtime.config.ts");
                    var result=JSON.readTree(Files.readAllBytes(directory.resolve("safe-browser-results.json")));
                    assertEquals("passed",result.get("status").asString());assertEquals(1,result.get("passed").asInt());assertEquals(0,result.get("failed").asInt());
                }
            }
        }catch(Throwable failure){
            try(var writer=new PrintWriter(Files.newBufferedWriter(directory.resolve("host-private.log")))){failure.printStackTrace(writer);}
            throw new AssertionError("STAFF_BROWSER_RUNTIME_FAILED_PHASE_"+phase);
        }finally{settings.clear();Files.deleteIfExists(directory.resolve("server.p12"));}
    }
    /** Explicit prerequisite for Network acceptance; existing fixture-based Ops cohorts are unchanged. */
    static void registerVerifiedOperationsCustomer(DataSource source)throws Exception{
        var control=operationsCustomerControlCredentials();registerVerifiedCustomer(source,control.login(),control.password());
    }
    /** Existing fixture input, never a new account or product credential provider. */
    static CourierNativeHttpsHost.Credentials operationsCustomerControlCredentials(){return new CourierNativeHttpsHost.Credentials("customer@example.invalid","synthetic-session-password");}
    /** Existing Operations browser input; never provisions another principal. */
    static CourierNativeHttpsHost.Credentials operationsStaffControlCredentials(){return new CourierNativeHttpsHost.Credentials("browser-operations@example.invalid","Synthetic browser Operations password!9");}
    /** Same genuine public enrollment/SMTP/verification, reusable only by owned test cases. */
    private static void registerVerifiedCustomer(DataSource source,String customerEmail,String customerPassword)throws Exception{
        Path root=Path.of("").toAbsolutePath().normalize().getParent().getParent(),web=root.resolve("app/frontend/web");
        Path directory=Files.createTempDirectory(Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))),"network-customer-enrollment-");
        Map<String,Object> settings=new HashMap<>();String password=randomKey();
        try{
            var cert=certificate(directory,password);int port=freeLoopbackPort();String origin="https://127.0.0.1:"+port;
            var trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);trust.setCertificateEntry("owned-network-customer",cert);
            var manager=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());manager.init(trust);var tls=SSLContext.getInstance("TLS");tls.init(null,manager.getTrustManagers(),new SecureRandom());
            try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null,120000)){
                settings=properties(web,directory,password,origin,port,inbox.port());
                try(var context=host(source,settings);var browser=new WorkforceHttpsRuntime.Client(origin,tls,true)){
                    var csrf=browser.call("GET","/api/v1/customer-auth/csrf",null,null,false,Map.of());assertEquals(200,csrf.statusCode());String challenge=JSON.readTree(csrf.body()).get("challenge").asString();
                    var registration=browser.call("POST","/api/v1/customer-auth/enrollments",Map.of("email",customerEmail,"password",customerPassword,"displayName","Owned Network Customer","consentVersion","S003-2026-10-27"),null,true,Map.of("X-CSRF-Token",challenge,"Idempotency-Key",UUID.randomUUID().toString()));assertEquals(202,registration.statusCode());String proofId=JSON.readTree(registration.body()).get("requestId").asString();
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);while(inbox.received().isEmpty()){assertTrue(System.nanoTime()<deadline,"NETWORK_CUSTOMER_GENUINE_SMTP_REQUIRED");Thread.sleep(50);}
                    byte[] bytes=inbox.received().getFirst().clone();String proof;
                    try{var mime=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new ByteArrayInputStream(bytes));assertEquals(1,mime.getAllRecipients().length);assertEquals(customerEmail,mime.getAllRecipients()[0].toString());String content=CustomerSmtpTestInbox.plainText(mime);var otp=java.util.regex.Pattern.compile("(?m)^([0-9]{6})\\r?$").matcher(content);assertTrue(otp.find(),"NETWORK_CUSTOMER_OTP_REQUIRED");proof=otp.group(1);}finally{Arrays.fill(bytes,(byte)0);}
                    var verified=browser.call("POST","/api/v1/customer-auth/verifications",Map.of("proofId",proofId,"proof",proof),null,true,Map.of("X-CSRF-Token",challenge,"Idempotency-Key",UUID.randomUUID().toString()));assertEquals(204,verified.statusCode());
                }
            }
        }finally{settings.clear();Files.deleteIfExists(directory.resolve("server.p12"));}
    }

    /** One real Ops invitation + Customer booking + site-bound intake; all targets owned by this fixture. */
    @TestConfiguration(proxyBeanMethods=false)
    @Import({Host.class, com.elogistic.backend.merchant.internal.OperationsCoverageConfiguration.class,
        com.elogistic.backend.dispatch.internal.infrastructure.JdbcCarrierNetworkReads.class,
        com.elogistic.backend.dispatch.internal.PickupAssignmentHistoryConfiguration.class,
        com.elogistic.backend.workflow.internal.PickupBookingWorkflow.class})
    static class PickupBookingHost {}

    @TestConfiguration(proxyBeanMethods=false)
    @Import({PickupBookingHost.class, com.elogistic.backend.dispatch.internal.PickupAssignmentConfiguration.class,
            com.elogistic.backend.workflow.internal.PickupAssignmentWorkflow.class,
            com.elogistic.backend.workflow.internal.PickupPoolWorkflow.class,
            com.elogistic.backend.workflow.internal.web.PickupAssignmentHttp.class,
            com.elogistic.backend.workflow.internal.web.PickupPoolHttp.class})
    static class PickupDispatchHost implements WebMvcConfigurer {
        public void addViewControllers(ViewControllerRegistry routes){
            routes.addViewController("/ops/pickup-requests").setViewName("forward:/index.html");
        }
    }
    record PickupDispatch(UUID station,com.elogistic.backend.dispatch.api.PickupCourierSchedule.Roster roster,
            com.elogistic.backend.dispatch.api.PickupPoolReads.Recovery consent,String password) {
        @Override public String toString(){return "PickupDispatch[redacted]";}
    }

    static void runPickupBooking(DataSource source, UUID slot) throws Exception {
        runPickupBooking(source,slot,null,null);
    }

    /** Customer UI on an owned fixture. A missed assignment needs consent, never a second booking. */
    static UUID runPickupBooking(DataSource source, UUID slot, UUID missedShipment, PickupDispatch dispatch) throws Exception {
        Path root=Path.of("").toAbsolutePath().normalize().getParent().getParent();
        Path web=root.resolve("app/frontend/web");
        Path directory=Files.createTempDirectory(Path.of(Objects.requireNonNull(
                System.getenv("TASK_C_PRIVATE_DIRECTORY"))),"pickup-booking-browser-");
        Map<String,Object> settings=new HashMap<>();
        try {
            assertTrue(Files.isRegularFile(web.resolve("dist-customer/index.html")));
            String password=randomKey();var cert=certificate(directory,password);
            String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()));
            int port=freeLoopbackPort();String origin="https://127.0.0.1:"+port;
            try(var smtp=new CustomerSmtpTestInbox(1,false,false,250,null,120000);
                var control=new InboxControl(smtp,origin,"customer@example.invalid",false)) {
                settings=properties(web,directory,password,origin,port,smtp.port());
                var jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);
                var now=java.time.Instant.now();
                var tariffs=jdbc.queryForList("SELECT version FROM pricing.pilot_tariff_version WHERE service_code='ROAD_STANDARD' AND effective_from<=? AND (effective_to IS NULL OR effective_to>?) ORDER BY effective_from DESC LIMIT 1",String.class,java.sql.Timestamp.from(now),java.sql.Timestamp.from(now));
                assertEquals(1,tariffs.size());
                settings.put("identity.admin-dashboard.environment","TEST");
                settings.put("identity.admin-dashboard.enabled",true);
                settings.put("dispatch.network-write.enabled",true);
                settings.put("identity.operations.enabled",true);settings.put("identity.operations.environment","TEST");
                settings.put("shipping.pilot.station-inventory-enabled",true);
                settings.put("merchant.network-coverage-write.enabled",true);
                settings.put("shipping.pilot.pickup-enabled",true);
                settings.put("shipping.pilot.pickup-policy-version","PICKUP-TEST-1");
                settings.put("shipping.pilot.pickup-tariff-version",tariffs.getFirst());
                if(missedShipment!=null || dispatch!=null) {
                    settings.put("shipping.pilot.service-booking-enabled",true);
                    settings.put("shipping.pilot.road-options-enabled",true);
                    settings.put("shipping.pilot.pickup-recovery-enabled",true);
                }
                if(dispatch!=null){
                    assertEquals("true",System.getenv("ARGOPOST_PICKUP_RECOVERY_TEST"));
                    settings.put("shipping.pilot.pickup-assignment-enabled",true);
                    settings.put("shipping.pilot.pickup-courier-roster-enabled",true);
                    settings.put("shipping.pilot.pickup-courier-roster-json",JSON.writeValueAsString(dispatch.roster()));
                    var assets=Path.of(System.getProperty("test.pickup.recovery.web",web.resolve("dist-customer").toString())).toRealPath();
                    assertTrue(Files.isRegularFile(assets.resolve("index.html"),LinkOption.NOFOLLOW_LINKS));
                    settings.put("spring.web.resources.static-locations",assets.toUri().toString());
                    Files.write(directory.resolve("pickup-dispatch-input.json"),JSON.writeValueAsBytes(Map.of(
                            "station",dispatch.station(),"consent",dispatch.consent(),
                            "courier",dispatch.roster().shifts().getFirst().courier())),StandardOpenOption.CREATE_NEW);
                }else if(missedShipment!=null){
                    Files.write(directory.resolve("pickup-consent-input.json"),
                            JSON.writeValueAsBytes(Map.of("shipmentId",missedShipment,"slotId",slot)),StandardOpenOption.CREATE_NEW);
                }
                settings.put("shipping.pilot.pickup-surcharge-vnd",0);
                settings.put("shipping.pilot.pickup-effective-from",now.minusSeconds(60).toString());
                settings.put("shipping.pilot.pickup-effective-to",now.plusSeconds(3600).toString());
                settings.put("shipping.pilot.current-delivery-facts-enabled",true);
                settings.put("shipping.pilot.current-delivery-facts-policy-reference","M4-CURRENT-DELIVERY-FACTS-20261206");
                settings.put("shipping.pilot.current-delivery-facts-policy-version","1");
                settings.put("shipping.pilot.delivery-restrictions-enabled",true);
                settings.put("shipping.pilot.delivery-restrictions-policy-reference","M3-OPS09A-LOCAL-20261204");
                settings.put("shipping.pilot.delivery-restrictions-policy-version","1");
                try(var context=host(source,settings,dispatch==null?PickupBookingHost.class:PickupDispatchHost.class)) {
                    assertNotNull(context.getBean(com.elogistic.backend.workflow.internal.PickupBookingWorkflow.class));
                    node(web,directory,origin,control,pin,"playwright-pickup-booking-runtime.config.ts",null,null,Set.of(),false,false,false,null,dispatch);
                    var result=JSON.readTree(Files.readAllBytes(directory.resolve("safe-browser-results.json")));
                    assertEquals("passed",result.path("status").asString());assertEquals(1,result.path("passed").asInt());
                    if(dispatch!=null)return UUID.fromString(Files.readString(directory.resolve("pickup-confirm-key.txt")));
                    if(missedShipment!=null) return null;
                    var trace=JSON.readTree(Files.readAllBytes(directory.resolve("pickup-booking-trace.json")));
                    UUID shipment=UUID.fromString(trace.path("shipmentId").asString());
                    assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_shipment WHERE id=?",Integer.class,shipment));
                    assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel WHERE shipment_id=?",Integer.class,shipment));
                    assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.pickup_request_revision WHERE shipment_id=? AND slot_id=? AND revision=1",Integer.class,shipment,slot));
                    assertEquals(slot,UUID.fromString(trace.path("slotId").asString()));
                    UUID nextSlot=UUID.fromString(trace.path("nextSlotId").asString());
                    assertNotEquals(slot,nextSlot);
                    assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.pickup_request_revision WHERE shipment_id=?",Integer.class,shipment));
                    assertEquals(1,jdbc.queryForObject("""
                            SELECT count(*) FROM orders.pickup_request_revision first_request
                            JOIN orders.pickup_request_revision changed USING (request_id,shipment_id,quote_id)
                            WHERE first_request.shipment_id=? AND first_request.operation='BOOK' AND first_request.revision=1
                              AND changed.operation='RESCHEDULE' AND changed.revision=2 AND changed.slot_id=? AND changed.slot_version=1
                            """,Integer.class,shipment,nextSlot));
                    assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.pickup_assignment WHERE shipment_id=? AND kind='BOOK'",Integer.class,shipment));
                    assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pickup_assignment WHERE shipment_id=? AND kind='ASSIGN'",Integer.class,shipment));
                    assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation WHERE shipment_id=? AND state='UNPAID'",Integer.class,shipment));
                    for(String[] tables:List.of(new String[]{"dispatch.delivery_assignment_revision","dispatch.delivery_assignment_source"},
                            new String[]{"orders.terminal_delivery_revision","orders.terminal_delivery_source"}))
                        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM "+tables[0]+" r JOIN "+tables[1]
                                +" s ON s.reference=r.source_reference WHERE r.shipment_id=? AND r.revision=1 AND r.observation='NONE'"
                                +" AND s.environment='TEST' AND s.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND s.policy_version='1'",Integer.class,shipment));
                    assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_restriction_revision WHERE shipment_id=? AND revision=1 AND source_kind='BOOKING_BASELINE' AND restriction_disposition='CLEAR' AND hold_disposition='CLEAR' AND cancellation_disposition='CLEAR' AND return_disposition='CLEAR' AND policy_reference='M3-OPS09A-LOCAL-20261204' AND policy_version='1'",Integer.class,shipment));
                    assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody",Integer.class));
                    Path labels=directory.resolve("pickup-booking-labels.pdf");
                    try(var pdf=org.apache.pdfbox.Loader.loadPDF(labels.toFile())) {
                        assertEquals(2,pdf.getNumberOfPages());
                        String text=new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
                        assertTrue(text.contains("UNPAID")&&text.contains("LOCAL/TEST SIMULATION"));
                        for(var parcel:jdbc.queryForList("SELECT id FROM orders.pilot_parcel WHERE shipment_id=?",UUID.class,shipment))
                            assertTrue(text.contains("AP-P-"+parcel.toString().replace("-","")));
                    }
                }
            }
        } finally {
            settings.clear();
            Files.deleteIfExists(directory.resolve("server.p12"));
            Files.deleteIfExists(directory.resolve("pickup-confirm-key.txt"));
        }
        return null;
    }

    static void runOperations(DataSource source,DataSource operator,UUID site)throws Exception{
        runOperations(source,operator,site,false);
    }
    static void runOperations(DataSource source,DataSource operator,UUID site,boolean freshRestrictions)throws Exception{
        runOperations(source,operator,site,freshRestrictions,null);
    }
    static void runOperations(DataSource source,DataSource operator,UUID site,boolean freshRestrictions,UUID organization)throws Exception{
        runOperations(source,operator,site,freshRestrictions,organization,false);
    }
    @TestConfiguration(proxyBeanMethods=false)
    @Import({Host.class,com.elogistic.backend.workflow.internal.BusinessCodBrowserConfiguration.class})
    static class CodIntakeHost {}
    static void runOperations(DataSource source,DataSource operator,UUID site,boolean freshRestrictions,UUID organization,boolean codIntake)throws Exception{
        runOperations(source,operator,site,freshRestrictions,organization,codIntake,null,null,null);
    }
    static void runOperations(DataSource source,DataSource operator,UUID site,boolean freshRestrictions,UUID organization,boolean codIntake,
            com.elogistic.backend.finance.internal.infrastructure.JdbcBusinessCodBookings.FreshCoverage coverage,
            ReturnCompletionPostgresCases returns,java.time.Instant batchUntil)throws Exception{
        if(returns!=null && (organization==null || codIntake || coverage!=null || !freshRestrictions))throw new IllegalArgumentException("RETURN_SOURCE_SCOPE");
        if(codIntake)assertNotNull(organization);
        if(coverage!=null && !codIntake)throw new IllegalArgumentException("COD_COVERAGE_BOOKING_REQUIRED");
        boolean batch=coverage instanceof com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage original
                && original.batchConfigured();
        if(batchUntil!=null) {
            assertTrue(batch);
            assertEquals(NativeCodFinalAcceptance.batchDeadline(java.time.Instant.now()),batchUntil);
        }
        if(batch && (Boolean.getBoolean("test.e.business-clock") || !"".equals(System.getProperty("test.pod.final-mode",""))
                || "1".equals(System.getenv("V1B_CAPTURE_OWNED_PG18"))))
            throw new IllegalStateException("COD_BATCH_SEPARATE_FROM_SINGLE");
        if(organization!=null&&!freshRestrictions)throw new IllegalArgumentException("FRESH_BUSINESS_RESTRICTION_REQUIRED");
        Path root=Path.of("").toAbsolutePath().normalize().getParent().getParent(),web=root.resolve("app/frontend/web");
        Path directory=Files.createTempDirectory(Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))),"operations-browser-");
        Map<String,Object> settings=new HashMap<>();String phase="CERTIFICATE";
        ExecutorService assignments=Executors.newSingleThreadExecutor();
        try{
            assertTrue(Files.isRegularFile(web.resolve("dist-customer/index.html")));String password=randomKey();var cert=certificate(directory,password);String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()));int port=freeLoopbackPort();String origin="https://127.0.0.1:"+port;
            try(var smtp=new CustomerSmtpTestInbox(1,false,false,250,null,120000);var control=new InboxControl(smtp,origin,"browser-operations@example.invalid",true,true)){
                settings=properties(web,directory,password,origin,port,smtp.port());settings.put("identity.operations.enabled",true);settings.put("identity.operations.environment","TEST");settings.put("identity.staff.enabled",true);settings.put("identity.staff.environment","TEST");settings.put("support.tickets.organization-enabled",false);
                if(organization!=null)settings.put("shipping.pilot.business-intake-enabled",true);
                if(codIntake)NativeCodCohortProof.configureBooking(settings);
                if(coverage!=null)settings.put("shipping.pilot.cod-review-coverage-enabled",true);
                if(freshRestrictions){settings.put("shipping.pilot.current-delivery-facts-enabled",true);settings.put("shipping.pilot.current-delivery-facts-policy-reference","M4-CURRENT-DELIVERY-FACTS-20261206");settings.put("shipping.pilot.current-delivery-facts-policy-version","1");settings.put("shipping.pilot.delivery-restrictions-enabled",true);settings.put("shipping.pilot.delivery-restrictions-policy-reference","M3-OPS09A-LOCAL-20261204");settings.put("shipping.pilot.delivery-restrictions-policy-version","1");}
                byte[] v=Base64.getDecoder().decode(JSON.readTree((String)settings.get("customer.security.proof-verifier-keys")).get("v1").asString()),e=Base64.getDecoder().decode(JSON.readTree((String)settings.get("customer.security.delivery-encryption-keys")).get("e1").asString());
                UUID actor;try{actor=LocalSupportStaffProvisioner.operations(operator,new InvitationProtection(Map.of("v1",v),"v1",Map.of("e1",e),"e1")).provision(new LocalSupportStaffProvisioner.OfflineStaffProvision(UUID.randomUUID(),"Synthetic Browser Operations","browser-operations@example.invalid","NWS isolated HTTPS invitation")).accountId();}finally{Arrays.fill(v,(byte)0);Arrays.fill(e,(byte)0);}
                // Test-only independent offline operator waits for genuine UI verification; runtime never self-grants.
                Future<?> granted=assignments.submit(()->{
                    try{var jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(100);
                        while(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.operations_staff_eligible(?)",Boolean.class,actor))){if(System.nanoTime()>deadline)throw new IllegalStateException("OPS_BROWSER_VERIFICATION_TIMEOUT");Thread.sleep(150);}
                        for(String permission:List.of("SITE_READ","STATION_INTAKE"))try(var c=operator.getConnection();var q=c.prepareStatement("SELECT * FROM dispatch.configure_local_operational_assignment(?,?,?,?,?,?,?,?,?)")){
                            var now=java.time.Instant.now();
                            var until=batchUntil==null?now.plusSeconds(3600):batchUntil;
                            assertTrue(now.isBefore(until),"OPS_BROWSER_ASSIGNMENT_EXPIRED");
                            q.setObject(1,UUID.randomUUID());q.setObject(2,actor);q.setObject(3,site);q.setString(4,permission);q.setString(5,"GRANT");q.setTimestamp(6,java.sql.Timestamp.from(now));q.setTimestamp(7,java.sql.Timestamp.from(until));q.setLong(8,0);q.setString(9,"NWS synthetic browser site assignment");try(var rows=q.executeQuery()){if(!rows.next())throw new IllegalStateException("OPS_BROWSER_ASSIGNMENT_REQUIRED");}}
                    }catch(Exception failed){throw new IllegalStateException("OPS_BROWSER_ASSIGNMENT_FAILED",failed);}
                });
                phase="BOOT";try(var context=host(source,settings,codIntake?CodIntakeHost.class:Host.class,coverage,returns)){
                    if(codIntake)assertNotNull(context.getBean(com.elogistic.backend.workflow.internal.BusinessCodBooking.class));
                    if(coverage!=null)assertSame(coverage,context.getBean(com.elogistic.backend.finance.internal.infrastructure.JdbcBusinessCodBookings.FreshCoverage.class));
                    if(freshRestrictions)assertNotNull(context.getBean(com.elogistic.backend.workflow.internal.FreshDeliveryBaselineWorkflow.class));
                    phase="BROWSER";node(web,directory,origin,control,pin,"playwright-operations-runtime.config.ts",organization,null,Set.of(),codIntake,false,batch,batchUntil,null);granted.get(5,TimeUnit.SECONDS);
                    var result=JSON.readTree(Files.readAllBytes(directory.resolve("safe-browser-results.json")));assertEquals("passed",result.get("status").asString());assertEquals(1,result.get("passed").asInt());assertEquals(0,result.get("failed").asInt());
                    var jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);
                    if(batchUntil!=null)assertEquals(2,jdbc.queryForObject("""
                            SELECT count(DISTINCT permission) FROM dispatch.operational_site_assignment
                            WHERE account_id=? AND site_id=? AND permission IN ('SITE_READ','STATION_INTAKE')
                              AND state='ACTIVE' AND effective_to=? AND effective_to>clock_timestamp()
                            """,Integer.class,actor,site,java.sql.Timestamp.from(batchUntil)));
                    assertEquals(batch?3:1,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_acceptance WHERE actor_id=?",Integer.class,actor));
                    assertEquals(batch?6:2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody",Integer.class));
                    assertEquals(batch?3:2,jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation WHERE state='UNPAID'",Integer.class));
                    if(freshRestrictions)for(String table:List.of("dispatch.delivery_assignment_revision","orders.terminal_delivery_revision"))assertEquals(batch?6:4,jdbc.queryForObject("SELECT count(*) FROM "+table+" WHERE observation='NONE' AND revision=1",Integer.class));
                    if(batch){
                        var ids=JSON.readTree(Files.readAllBytes(directory.resolve("cod-batch-intake-private.json")));
                        assertEquals(3,ids.size());
                        var distinct=new java.util.HashSet<UUID>();
                        for(var entry:ids) {
                            var shipment=UUID.fromString(entry.required("shipmentId").asString());
                            assertTrue(distinct.add(shipment));
                            assertEquals(2,jdbc.queryForObject("""
                                SELECT count(DISTINCT p.id) FROM dispatch.pilot_intake_acceptance a
                                JOIN orders.pilot_shipment s ON s.id=a.shipment_id
                                JOIN orders.pilot_parcel p ON p.shipment_id=s.id
                                JOIN dispatch.pilot_custody h ON h.parcel_id=p.id AND h.acceptance_id=a.id
                                    AND h.station_code='SIM-DROP-A1' AND h.actor_id=a.actor_id
                                JOIN finance.cod_obligation o ON o.shipment_id=s.id AND o.organization_id=s.organization_id
                                WHERE a.id=? AND a.actor_id=? AND a.shipment_id=? AND s.organization_id=?
                                  AND a.environment='TEST' AND a.parcel_count=2 AND a.inspection='MATCHED'
                                  AND o.environment='TEST' AND o.amount_vnd=345678
                                """,Integer.class,UUID.fromString(entry.required("acceptanceId").asString()),actor,shipment,organization));
                        }
                        return;
                    }
                    var trace=JSON.readTree(Files.readAllBytes(directory.resolve("personal-operations-trace.json")));UUID other=UUID.fromString(trace.get("otherShipmentId").asString());assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_scan WHERE shipment_id=?",Integer.class,other));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_acceptance WHERE shipment_id=?",Integer.class,other));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event WHERE shipment_id=?",Integer.class,other));assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel WHERE shipment_id=?",Integer.class,other));
                }
            }
        }catch(Throwable failure){try(var writer=new PrintWriter(Files.newBufferedWriter(directory.resolve("host-private.log")))){failure.printStackTrace(writer);}throw new AssertionError("OPERATIONS_BROWSER_RUNTIME_FAILED_PHASE_"+phase);}
        finally{assignments.shutdownNow();assertTrue(assignments.awaitTermination(5,TimeUnit.SECONDS));settings.clear();Files.deleteIfExists(directory.resolve("server.p12"));}
    }
    static void runClaims(DataSource source)throws Exception{
        Path root=Path.of("").toAbsolutePath().normalize().getParent().getParent(),web=root.resolve("app/frontend/web");
        Path directory=Files.createTempDirectory(Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))),"claim-browser-");Map<String,Object> settings=new HashMap<>();String phase="CERTIFICATE";
        try{
            assertTrue(Files.isRegularFile(web.resolve("dist-customer/index.html")));String password=randomKey();var cert=certificate(directory,password);String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()));int port=freeLoopbackPort();String origin="https://127.0.0.1:"+port;
            try(var smtp=new CustomerSmtpTestInbox(0,false,false,250,null);var control=new InboxControl(smtp,origin);var scanner=new com.elogistic.backend.testsupport.ClamAvTestDaemon()){
                settings=properties(web,directory,password,origin,port,smtp.port());settings.put("identity.staff.enabled",true);settings.put("identity.staff.environment","TEST");settings.put("support.claim-intakes.enabled",true);settings.put("support.claim-evidence.enabled",true);settings.put("support.claim-evidence.mode","filesystem");settings.put("support.claim-evidence.public-roots",web.toString());settings.put("support.claim-evidence.private-root",directory.resolve("private-evidence").toString());settings.put("support.claim-evidence.clamav-port",scanner.port());
                phase="BOOT";try(var context=host(source,settings)){phase="BROWSER";node(web,directory,origin,control,pin,"playwright-claim-runtime.config.ts");var result=JSON.readTree(Files.readAllBytes(directory.resolve("safe-browser-results.json")));assertEquals("passed",result.get("status").asString());assertEquals(1,result.get("passed").asInt());assertEquals(0,result.get("failed").asInt());}
            }
        }catch(Throwable failure){try(var writer=new PrintWriter(Files.newBufferedWriter(directory.resolve("host-private.log")))){failure.printStackTrace(writer);}throw new AssertionError("CLAIM_BROWSER_RUNTIME_FAILED_PHASE_"+phase);}finally{settings.clear();Files.deleteIfExists(directory.resolve("server.p12"));}
    }
    static void runCancellationOperations(DataSource source,DataSource operator,UUID site,boolean freshRestrictions,
                              UUID organization,boolean cancellation)throws Exception{
        if(!cancellation || !freshRestrictions)throw new IllegalArgumentException("D_TEST_SCOPE");
        if(cancellation)assertEquals(organization==null?"PERSONAL":"BUSINESS",System.getProperty("test.customer.cancellation"));
        if(organization!=null&&!freshRestrictions)throw new IllegalArgumentException("FRESH_BUSINESS_RESTRICTION_REQUIRED");
        Path root=Path.of("").toAbsolutePath().normalize().getParent().getParent(),web=root.resolve("app/frontend/web");
        Path directory=Files.createTempDirectory(Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))),"operations-browser-");
        Map<String,Object> settings=new HashMap<>();String phase="CERTIFICATE";
        ExecutorService assignments=Executors.newSingleThreadExecutor();
        try{
            assertTrue(Files.isRegularFile(web.resolve("dist-customer/index.html")));String password=randomKey();var cert=certificate(directory,password);String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()));int port=freeLoopbackPort();String origin="https://127.0.0.1:"+port;
            try(var smtp=new CustomerSmtpTestInbox(1,false,false,250,null,120000);var control=new InboxControl(smtp,origin,"browser-operations@example.invalid",true,true)){
                settings=properties(web,directory,password,origin,port,smtp.port());settings.put("identity.operations.enabled",true);settings.put("identity.operations.environment","TEST");settings.put("identity.staff.enabled",true);settings.put("identity.staff.environment","TEST");settings.put("support.tickets.organization-enabled",false);
                if(organization!=null)settings.put("shipping.pilot.business-intake-enabled",true);
                if(freshRestrictions){settings.put("shipping.pilot.current-delivery-facts-enabled",true);settings.put("shipping.pilot.current-delivery-facts-policy-reference","M4-CURRENT-DELIVERY-FACTS-20261206");settings.put("shipping.pilot.current-delivery-facts-policy-version","1");settings.put("shipping.pilot.delivery-restrictions-enabled",true);settings.put("shipping.pilot.delivery-restrictions-policy-reference","M3-OPS09A-LOCAL-20261204");settings.put("shipping.pilot.delivery-restrictions-policy-version","1");}
                byte[] v=Base64.getDecoder().decode(JSON.readTree((String)settings.get("customer.security.proof-verifier-keys")).get("v1").asString()),e=Base64.getDecoder().decode(JSON.readTree((String)settings.get("customer.security.delivery-encryption-keys")).get("e1").asString());
                UUID actor;try{actor=LocalSupportStaffProvisioner.operations(operator,new InvitationProtection(Map.of("v1",v),"v1",Map.of("e1",e),"e1")).provision(new LocalSupportStaffProvisioner.OfflineStaffProvision(UUID.randomUUID(),"Synthetic Browser Operations","browser-operations@example.invalid","NWS isolated HTTPS invitation")).accountId();}finally{Arrays.fill(v,(byte)0);Arrays.fill(e,(byte)0);}
                // Test-only independent offline operator waits for genuine UI verification; runtime never self-grants.
                Future<?> granted=assignments.submit(()->{
                    try{var jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(100);
                        while(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.operations_staff_eligible(?)",Boolean.class,actor))){if(System.nanoTime()>deadline)throw new IllegalStateException("OPS_BROWSER_VERIFICATION_TIMEOUT");Thread.sleep(150);}
                        for(String permission:List.of("SITE_READ","STATION_INTAKE"))try(var c=operator.getConnection();var q=c.prepareStatement("SELECT * FROM dispatch.configure_local_operational_assignment(?,?,?,?,?,?,?,?,?)")){
                            var now=java.time.Instant.now();q.setObject(1,UUID.randomUUID());q.setObject(2,actor);q.setObject(3,site);q.setString(4,permission);q.setString(5,"GRANT");q.setTimestamp(6,java.sql.Timestamp.from(now));q.setTimestamp(7,java.sql.Timestamp.from(now.plusSeconds(3600)));q.setLong(8,0);q.setString(9,"NWS synthetic browser site assignment");try(var rows=q.executeQuery()){if(!rows.next())throw new IllegalStateException("OPS_BROWSER_ASSIGNMENT_REQUIRED");}}
                    }catch(Exception failed){throw new IllegalStateException("OPS_BROWSER_ASSIGNMENT_FAILED",failed);}
                });
                var isolatedWeb=Path.of(System.getProperty("test.customer.cancellation.web", "")).toRealPath();
                if(!Files.isRegularFile(isolatedWeb.resolve("index.html"),LinkOption.NOFOLLOW_LINKS)
                        || Files.isSymbolicLink(isolatedWeb))throw new IllegalArgumentException("D_BUILT_WEB_REQUIRED");
                settings.put("spring.web.resources.static-locations",isolatedWeb.toUri().toString());
                if(cancellation)settings.put("test.pre-intake-cancellation",true);
                phase="BOOT";try(var context=host(source,settings)){
                    if(freshRestrictions)assertNotNull(context.getBean(com.elogistic.backend.workflow.internal.FreshDeliveryBaselineWorkflow.class));
                    phase="BROWSER";node(web,directory,origin,control,pin,"playwright-operations-runtime.config.ts",organization,null,Set.of(),false,cancellation);granted.get(5,TimeUnit.SECONDS);
                    var result=JSON.readTree(Files.readAllBytes(directory.resolve("safe-browser-results.json")));assertEquals("passed",result.get("status").asString());assertEquals(1,result.get("passed").asInt());assertEquals(0,result.get("failed").asInt());
                    var jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_acceptance WHERE actor_id=?",Integer.class,actor));assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation WHERE state='UNPAID'",Integer.class));
                    if(freshRestrictions)for(String table:List.of("dispatch.delivery_assignment_revision","orders.terminal_delivery_revision"))assertEquals(4,jdbc.queryForObject("SELECT count(*) FROM "+table+" WHERE observation='NONE' AND revision=1",Integer.class));
                    var trace=JSON.readTree(Files.readAllBytes(directory.resolve("personal-operations-trace.json")));UUID other=UUID.fromString(trace.get("otherShipmentId").asString());assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_scan WHERE shipment_id=?",Integer.class,other));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_acceptance WHERE shipment_id=?",Integer.class,other));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event WHERE shipment_id=?",Integer.class,other));assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel WHERE shipment_id=?",Integer.class,other));
                    if(cancellation){
                        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_revision WHERE kind='CANCEL'",Integer.class));
                        assertEquals(2,jdbc.queryForObject("""
                            SELECT count(DISTINCT i.parcel_id) FROM orders.shipment_action_revision r
                              JOIN orders.shipment_action_item i ON i.revision_id=r.revision_id AND i.shipment_id=r.shipment_id
                              JOIN orders.pilot_parcel p ON p.id=i.parcel_id AND p.shipment_id=r.shipment_id
                             WHERE r.kind='CANCEL' AND r.decision='CANCELLED' AND r.shipment_id=? AND r.audit_id IS NOT NULL
                            """,Integer.class,other));
                        // A pre-intake cancellation has no assignment ID to release. Follow both
                        // cancelled parcels, including immutable history, after the rejected rescan.
                        assertEquals(2,jdbc.queryForObject("""
                            SELECT count(*) FROM orders.pilot_parcel p
                              JOIN dispatch.delivery_assignment_revision initial
                                ON initial.parcel_id=p.id AND initial.shipment_id=p.shipment_id
                               AND initial.revision=1 AND initial.observation='NONE'
                             WHERE p.shipment_id=?
                               AND NOT EXISTS (SELECT FROM dispatch.pilot_custody c WHERE c.parcel_id=p.id)
                               AND NOT EXISTS (SELECT FROM dispatch.delivery_assignment_item a WHERE a.parcel_id=p.id)
                               AND NOT EXISTS (SELECT FROM dispatch.delivery_assignment_revision r
                                               WHERE r.parcel_id=p.id AND r.observation='ACTIVE')
                            """,Integer.class,other),"Cancelled parcels must have no custody or delivery assignment");
                    }
                }
            }
        }catch(Throwable failure){try(var writer=new PrintWriter(Files.newBufferedWriter(directory.resolve("host-private.log")))){failure.printStackTrace(writer);}throw new AssertionError("OPERATIONS_BROWSER_RUNTIME_FAILED_PHASE_"+phase);}
        finally{assignments.shutdownNow();assertTrue(assignments.awaitTermination(5,TimeUnit.SECONDS));settings.clear();Files.deleteIfExists(directory.resolve("server.p12"));}
    }
    static void run(DataSource source)throws Exception{
        Path root=Path.of("").toAbsolutePath().normalize().getParent().getParent(),web=root.resolve("app/frontend/web");
        Path base=System.getenv("TASK_C_PRIVATE_DIRECTORY")==null?root.resolve(".demo/spec003-implementation/runtime-private"):Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY"));Files.createDirectories(base);Path directory=Files.createTempDirectory(base,"customer-browser-");
        Path publicDirectory=System.getenv("RUNNER_TEMP")==null?directory:Path.of(System.getenv("RUNNER_TEMP")).resolve("d1-05-reports");Files.createDirectories(publicDirectory);Path report=publicDirectory.resolve("customer-browser-results.json");
        String phase="PREFLIGHT",category="NONE";boolean passed=false;List<Map<String,Object>> cases=new ArrayList<>();Map<String,Object> settings=new HashMap<>();
        try{
            assertTrue(Files.isRegularFile(web.resolve("dist-customer/index.html")),"BUILT_CUSTOMER_ARTIFACT_REQUIRED");assertTrue(Files.isRegularFile(web.resolve("node_modules/@playwright/test/cli.js")),"INSTALLED_BROWSER_DRIVER_REQUIRED");
            phase="CERTIFICATE";String password=randomKey();var cert=certificate(directory,password);String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()));int port=freeLoopbackPort();String origin="https://127.0.0.1:"+port;
            try(var smtp=new CustomerSmtpTestInbox(3,false,false,250,null,120000);var control=new InboxControl(smtp,origin)){
                settings=properties(web,directory,password,origin,port,smtp.port());settings.put("identity.staff.enabled",true);settings.put("identity.staff.environment","TEST");phase="BOOT";
                settings.put("support.tickets.sla-enabled",true);
                try(var context=host(source,settings)){
                    phase="BROWSER";node(web,directory,origin,control,pin);phase="LABEL_DOWNLOAD_PDF";verifyDownloadedLabels(source,directory);verifyDownloadedHandover(source,directory);phase="RECEIPT";Path result=directory.resolve("safe-browser-results.json");assertTrue(Files.size(result)<=65536);var json=JSON.readTree(Files.readAllBytes(result));assertEquals("passed",json.get("status").asString());assertEquals(CASES.size(),json.get("passed").asInt());assertEquals(0,json.get("failed").asInt());assertEquals(CASES.size(),json.get("cases").size());
                    int i=0;for(var item:json.get("cases")){assertEquals(CASES.get(i++),item.get("name").asString());assertEquals("passed",item.get("status").asString());assertEquals(0,item.get("errors").asInt());cases.add(Map.of("name",item.get("name").asString(),"status","passed"));}
                    phase="CLEANUP";
                }
            }
            passed=true;
        }catch(Throwable failure){
            // Never propagate request/response, key material or private browser error objects into Surefire.
            category=Set.of("AssertionFailedError","BeanCreationException","UnsatisfiedDependencyException","IllegalStateException","IOException").contains(failure.getClass().getSimpleName())?failure.getClass().getSimpleName():"RUNTIME_FAILURE";
            try(var writer=new PrintWriter(Files.newBufferedWriter(directory.resolve("host-private.log")))){failure.printStackTrace(writer);}
            throw new AssertionError("CUSTOMER_BROWSER_RUNTIME_FAILED_SEE_SANITIZED_PHASE");
        }finally{
            settings.clear();Files.deleteIfExists(directory.resolve("server.p12"));
            boolean browserFailed = !passed && phase.equals("BROWSER");
            if (browserFailed) phase = stationFailurePhase(directory);
            if(cases.isEmpty())try{
                Path safe=directory.resolve("safe-browser-results.json");
                if (Files.isRegularFile(safe, LinkOption.NOFOLLOW_LINKS) && Files.size(safe) <= 65536) {
                    var json=JSON.readTree(Files.readAllBytes(safe));
                    for(var item:json.get("cases")){
                        String name=item.get("name").asString(),status=item.get("status").asString();
                        if(cases.size()>CASES.size() || !CASES.contains(name) || !Set.of("passed","failed","timedOut","skipped","interrupted").contains(status))throw new IllegalStateException();
                        cases.add(Map.of("name",name,"status",status));
                    }
                    if (browserFailed && json.path("status").isString()
                            && "timedout".equals(json.path("status").asString())) {
                        category = "PLAYWRIGHT_GLOBAL_TIMEOUT";
                    }
                }
            }catch(Exception malformed){cases.clear();}
            String revision=System.getenv("GITHUB_SHA");if(revision==null || !revision.matches("[a-f0-9]{40}"))revision="LOCAL_UNPUBLISHED";
            Files.writeString(report,JSON.writeValueAsString(Map.of("status",passed?"PASS":"FAIL","phase",phase,"category",category,"execution","REAL_HTTPS_POSTGRES18_SMTP_BROWSER","revision",revision,"cases",cases))+"\n",StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
        }
    }
}
