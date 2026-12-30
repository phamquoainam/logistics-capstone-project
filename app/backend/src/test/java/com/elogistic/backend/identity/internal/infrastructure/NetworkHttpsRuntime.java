package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.internal.*;
import com.elogistic.backend.identity.internal.web.*;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.workflow.internal.web.AdminBrowserRuntime;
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
import org.springframework.context.annotation.*;
import org.springframework.web.servlet.config.annotation.*;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.context.support.StandardServletEnvironment;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Actual HTTPS/SYSTEM/PG registry producer; real-browser acceptance is separate. */
final class NetworkHttpsRuntime {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final java.util.concurrent.atomic.AtomicLong READ_BUSY=new java.util.concurrent.atomic.AtomicLong();
    @TestConfiguration(proxyBeanMethods=false) @EnableAutoConfiguration
    @Import({WorkforceHttpsRuntime.Host.class,com.elogistic.backend.dispatch.internal.infrastructure.JdbcCarrierNetworkCommands.class,com.elogistic.backend.dispatch.internal.infrastructure.JdbcCarrierNetworkReads.class,com.elogistic.backend.workflow.internal.web.CarrierNetworkWriteHttp.class,com.elogistic.backend.workflow.internal.web.CarrierNetworkHttp.class,com.elogistic.backend.merchant.internal.infrastructure.JdbcCoverageAdministration.class,com.elogistic.backend.workflow.internal.web.NetworkCoverageWriteHttp.class,com.elogistic.backend.merchant.internal.infrastructure.JdbcNetworkCoverageReads.class,
        com.elogistic.backend.workflow.internal.web.NetworkCoverageReadHttp.class,com.elogistic.backend.workflow.internal.web.PublicNetworkHttp.class,com.elogistic.backend.workflow.internal.web.PublicShippingHttp.class,
        com.elogistic.backend.workflow.internal.NetworkCoverageComposition.class,com.elogistic.backend.workflow.internal.PublicShippingConfiguration.class,
        ProductionCustomerConfiguration.class,com.elogistic.backend.merchant.internal.CustomerProfileConfiguration.class,com.elogistic.backend.pricing.internal.PilotPricingConfiguration.class,
        com.elogistic.backend.workflow.internal.web.AdminDashboardHttp.class,com.elogistic.backend.notifications.internal.AdminDashboardConfiguration.class,
        com.elogistic.backend.orders.internal.infrastructure.JdbcAdminShipmentFacts.class,com.elogistic.backend.orders.internal.infrastructure.JdbcAdminOversightReads.class,
        com.elogistic.backend.finance.internal.infrastructure.JdbcAdminObligationFacts.class,com.elogistic.backend.merchant.internal.infrastructure.AdminApplicationSource.class,
        com.elogistic.backend.merchant.internal.infrastructure.JdbcPickupCalendar.class,
        com.elogistic.backend.workflow.internal.web.PickupCalendarHttp.class,
        com.elogistic.backend.dispatch.internal.infrastructure.AdminNetworkSource.class}) static class Host{
        @Bean static org.springframework.beans.factory.config.BeanPostProcessor safeAdmissionDiagnostics(){return new org.springframework.beans.factory.config.BeanPostProcessor(){public Object postProcessAfterInitialization(Object bean,String name){
            if(!(bean instanceof com.elogistic.backend.identity.api.admin.AdminAdmission))return bean;
            return java.lang.reflect.Proxy.newProxyInstance(bean.getClass().getClassLoader(),new Class<?>[]{com.elogistic.backend.identity.api.admin.AdminAdmission.class},(proxy,method,args)->{
                try{return method.invoke(bean,args);}catch(java.lang.reflect.InvocationTargetException wrapped){Throwable error=wrapped.getCause();
                    if(error instanceof com.elogistic.backend.identity.api.admin.AdminFailure failure&&"SERVICE_UNAVAILABLE".equals(failure.code()))try{
                        if(Arrays.stream(error.getStackTrace()).anyMatch(frame->frame.getClassName().equals("com.elogistic.backend.identity.internal.infrastructure.JdbcAdminAdmission")&&frame.getLineNumber()==47))READ_BUSY.incrementAndGet();
                        var frames=Arrays.stream(error.getStackTrace()).filter(frame->frame.getClassName().endsWith("JdbcAdminAdmission")).map(frame->frame.getClassName()+":"+frame.getLineNumber()).toList();
                        Files.writeString(Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")).resolve("network-admission-safe.txt"),"SERVICE_UNAVAILABLE "+String.join(",",frames)+"\n",java.nio.charset.StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                    }catch(java.io.IOException diagnosticUnavailable){/* No alteration of the original failure. */}
                    throw error;
                }
            });
        }};}
        @Bean WebMvcConfigurer assets(){return new WebMvcConfigurer(){public void addViewControllers(ViewControllerRegistry routes){for(String path:List.of("/admin","/admin/login","/admin/network","/quote"))routes.addViewController(path).setViewName("forward:/index.html");}};}
    }
    static void run(DataSource source,AdminOnboardingPostgresFixture fixture,String password,UUID writerId,UUID readerId,UUID otherId)throws Exception{
        run(source,fixture,password,writerId,readerId,otherId,null);
    }
    static void run(DataSource source,AdminOnboardingPostgresFixture fixture,String password,UUID writerId,UUID readerId,UUID otherId,UUID calendarSite)throws Exception{
        Path parent=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toRealPath(),dir=Files.createDirectory(parent.resolve("network-https-"+UUID.randomUUID()));
        String storePassword=PostgresTestcontainersSupport.password();var cert=AdminBrowserRuntime.certificate(dir,storePassword);var trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);trust.setCertificateEntry("owned-test",cert);var tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(trust);var tls=SSLContext.getInstance("TLS");tls.init(null,tm.getTrustManagers(),new SecureRandom());
        int port;try(var listener=new java.net.ServerSocket()){listener.bind(new InetSocketAddress("127.0.0.1",0));port=listener.getLocalPort();}String origin="https://127.0.0.1:"+port;
        Path web=Path.of("../frontend/web").toAbsolutePath().normalize();assertTrue(Files.isRegularFile(web.resolve("dist-customer/index.html")),"CURRENT_NETWORK_BROWSER_BUILD_REQUIRED");
        var properties=new HashMap<String,Object>();properties.put("server.address","127.0.0.1");properties.put("server.port",port);properties.put("server.ssl.enabled",true);properties.put("server.ssl.key-store",dir.resolve("server.p12").toUri().toString());properties.put("server.ssl.key-store-type","PKCS12");properties.put("server.ssl.key-store-password",storePassword);properties.put("server.forward-headers-strategy","NONE");
        properties.put("spring.autoconfigure.exclude","org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration,org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration,org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration");
        properties.put("spring.flyway.enabled",false);properties.put("spring.sql.init.mode","never");properties.put("spring.main.banner-mode","off");properties.put("logging.level.root","WARN");properties.put("server.error.include-message","never");properties.put("server.error.include-stacktrace","never");
        properties.put("spring.web.resources.static-locations",web.resolve("dist-customer").toUri().toString());properties.put("spring.web.resources.cache.cachecontrol.no-store",true);
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var system=generator.generateKeyPair();var staff=generator.generateKeyPair();
        properties.put("identity.security.issuer","https://system.example.invalid");properties.put("identity.security.audience","system-browser");properties.put("identity.security.current-kid","system-test");properties.put("identity.security.jwk-set",PricingHttpsRuntime.jwk(system,"system-test"));properties.put("identity.security.origin",origin);properties.put("identity.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));
        properties.put("customer.security.issuer","https://staff.example.invalid");properties.put("customer.security.audience","customer-browser");properties.put("customer.security.current-kid","staff-test");properties.put("customer.security.jwk-set",PricingHttpsRuntime.jwk(staff,"staff-test"));properties.put("customer.security.origin",origin);properties.put("customer.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));properties.putAll(fixture.runtimeSettings());
        properties.put("identity.admin-dashboard.enabled",true);properties.put("identity.admin-dashboard.environment","TEST");properties.put("customer.rollout","SANDBOX");properties.put("identity.workforce-management.enabled",true);
        for(String purpose:List.of("staff","operations","courier-native")){properties.put("identity."+purpose+".enabled",true);properties.put("identity."+purpose+".environment","TEST");}
        properties.put("shipping.pilot.environment","TEST");properties.put("merchant.customer-profile.current-receipt-key","network-test");properties.put("merchant.customer-profile.receipt-keys","{\"network-test\":\""+Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password()))+"\"}");
        properties.put("identity.workforce-management.enabled",false);properties.put("dispatch.network-write.enabled",true);properties.put("merchant.network-coverage-write.enabled",true);
        if(calendarSite!=null) {
            properties.put("shipping.pilot.pickup-calendar-enabled",true);
            properties.put("shipping.pilot.comparison-enabled",true);
            properties.put("shipping.pilot.service-booking-enabled",true);
        }
        try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null,120000)){
            properties.put("customer.smtp.mode","TEST_LOOPBACK");properties.put("customer.smtp.host","127.0.0.1");properties.put("customer.smtp.port",inbox.port());properties.put("customer.smtp.sender","network-sender@example.invalid");properties.put("customer.smtp.approved-sender-domains","example.invalid");
            var env=new StandardServletEnvironment();env.getPropertySources().remove("systemEnvironment");env.getPropertySources().addFirst(new MapPropertySource("owned-network-https",properties));env.setActiveProfiles("identity","postgres","customer");
            try(var host=new SpringApplicationBuilder(Host.class).environment(env).logStartupInfo(false).initializers(c->c.getBeanFactory().registerSingleton("dataSource",source)).run();
                var writer=new WorkforceHttpsRuntime.Client(origin,tls,true);var reader=new WorkforceHttpsRuntime.Client(origin,tls,true);var root=new WorkforceHttpsRuntime.Client(origin,tls,true);var other=new WorkforceHttpsRuntime.Client(origin,tls,true);var guest=new WorkforceHttpsRuntime.Client(origin,tls,false)){
                var jdbc=new JdbcTemplate(source);String access=login(writer,jdbc,writerId,password),readAccess=login(reader,jdbc,readerId,password);
                if(calendarSite!=null){
                    for (var service:List.of("ROAD_STANDARD","ROAD_ECO","ROAD_EXPRESS")) {
                        var response = guest.call("GET","/api/v1/public/network/coverage?fromAreaCode=SIM-A1&toAreaCode=SIM-A2&serviceCode="+service,
                                null,null,false,Map.of());
                        assertEquals(200,response.statusCode(),service);
                        var decision = JSON.readTree(response.body());
                        assertEquals(service,decision.get("serviceCode").asString());
                        assertEquals(calendarSite.toString(),decision.get("originSiteId").asString());
                        assertTrue(decision.get("quoteEligible").asBoolean());
                    }
                    var path="/api/v1/admin/carrier-sites/"+calendarSite+"/pickup-calendar";
                    var date=LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(14).toString();
                    var readPath=path+"?date="+date;
                    var current=read(reader,readPath,null,readAccess,false,Map.of());
                    assertEquals(200,current.statusCode());
                    var body=Map.of("operation","CLOSURE","date",date,"expectedVersion",0,"closed",true,
                            "stationVersion",JSON.readTree(current.body()).get("stationVersion").asLong(),"reason","Station maintenance");
                    var key=Map.of("Idempotency-Key",UUID.randomUUID().toString());
                    assertEquals(401,writer.call("POST",path,body,access,false,key).statusCode());
                    assertEquals(403,reader.call("POST",path,body,readAccess,true,key).statusCode());
                    for(boolean replay:List.of(false,true)){
                        var result=writer.call("POST",path,body,access,true,key);
                        assertEquals(200,result.statusCode());
                        assertEquals(replay,JSON.readTree(result.body()).get("replayed").asBoolean());
                    }
                    var readBack=read(reader,readPath,null,readAccess,false,Map.of());
                    assertEquals(200,readBack.statusCode());
                    assertTrue(JSON.readTree(readBack.body()).get("closed").asBoolean());
                    if (Boolean.getBoolean("test.pickup.calendar.web")) {
                        browser(web,dir,origin,cert,jdbc,password,writerId,readerId,calendarSite.toString(),fixture.database(),true);
                    }
                    return;
                }
                String rootAccess=login(root,jdbc,fixture.rootAccount(),password),otherAccess=login(other,jdbc,otherId,password);
                Instant starts=Instant.now().plusSeconds(120);var input=site("SIM-DROP-A1","STATION","SIM-A1",starts);String key=UUID.randomUUID().toString();var headers=Map.of("Idempotency-Key",key);
                assertEquals(403,reader.call("POST","/api/v1/admin/carrier-sites","{bad",readAccess,true,headers).statusCode());
                assertEquals(403,root.call("POST","/api/v1/admin/carrier-sites","{bad",rootAccess,true,headers).statusCode());
                assertEquals(401,writer.call("POST","/api/v1/admin/carrier-sites",input,access,false,headers).statusCode());
                assertEquals(401,writer.call("POST","/api/v1/admin/carrier-sites",input,null,true,headers).statusCode());
                assertEquals(400,writer.call("POST","/api/v1/admin/carrier-sites","{\"code\":\"A\",\"code\":\"B\"}",access,true,headers).statusCode());
                assertEquals(400,writer.call("POST","/api/v1/admin/carrier-sites"," ".repeat(32769),access,true,headers).statusCode());
                assertEquals(400,writer.call("POST","/api/v1/admin/carrier-sites",JSON.writeValueAsString(input)+" {}",access,true,headers).statusCode());
                var injected=new HashMap<String,Object>(input);injected.put("actorId",fixture.rootAccount());assertEquals(400,writer.call("POST","/api/v1/admin/carrier-sites",injected,access,true,headers).statusCode());
                var created=writer.call("POST","/api/v1/admin/carrier-sites",input,access,true,headers);assertEquals(201,created.statusCode(),"NETWORK_GENUINE_HTTPS_CREATE");String id=JSON.readTree(created.body()).get("targetId").asString();assertEquals("\"v1\"",created.headers().firstValue("ETag").orElse(""));assertEquals("/api/v1/admin/carrier-sites/"+id,created.headers().firstValue("Location").orElse(""));
                var replay=writer.call("POST","/api/v1/admin/carrier-sites",input,access,true,headers);assertEquals(201,replay.statusCode());assertTrue(JSON.readTree(replay.body()).get("replayed").asBoolean());
                assertEquals(200,read(writer,"/api/v1/admin/carrier-commands/"+key,null,access,false,Map.of()).statusCode());
                assertEquals(403,read(reader,"/api/v1/admin/carrier-commands/"+key+"?bad",null,readAccess,false,Map.of()).statusCode());
                assertEquals(404,read(reader,"/api/v1/admin/carrier-sites/"+id,null,readAccess,false,Map.of()).statusCode()); // Scheduled, not current-effective yet.
                var history=read(reader,"/api/v1/admin/carrier-sites/"+id+"/versions",null,readAccess,false,Map.of());assertEquals(200,history.statusCode());assertEquals(1,JSON.readTree(history.body()).get("items").get(0).get("version").asLong());
                assertEquals(403,read(other,"/api/v1/admin/carrier-sites/"+id+"/versions?limit=bad",null,otherAccess,false,Map.of()).statusCode());
                var revision=new HashMap<String,Object>(input);revision.remove("code");revision.remove("type");revision.put("name","Revised scheduled Station");revision.put("effectiveFrom",starts.plusSeconds(30).toString());String reviseKey=UUID.randomUUID().toString();
                assertEquals(428,writer.call("POST","/api/v1/admin/carrier-sites/"+id+"/versions","{bad",access,true,Map.of("Idempotency-Key",reviseKey)).statusCode());
                assertEquals(412,writer.call("POST","/api/v1/admin/carrier-sites/"+id+"/versions",revision,access,true,Map.of("Idempotency-Key",reviseKey,"If-Match","\"v9\"")).statusCode());
                var revised=writer.call("POST","/api/v1/admin/carrier-sites/"+id+"/versions",revision,access,true,Map.of("Idempotency-Key",reviseKey,"If-Match","\"v1\""));assertEquals(201,revised.statusCode());assertEquals("\"v2\"",revised.headers().firstValue("ETag").orElse(""));
                var first=read(reader,"/api/v1/admin/carrier-sites/"+id+"/versions?limit=1",null,readAccess,false,Map.of());assertEquals(200,first.statusCode());var page=JSON.readTree(first.body());assertEquals(2,page.get("items").get(0).get("version").asLong());assertEquals(2,page.get("nextBeforeVersion").asLong());
                var older=read(reader,"/api/v1/admin/carrier-sites/"+id+"/versions?before=2&limit=1",null,readAccess,false,Map.of());assertEquals(200,older.statusCode());assertEquals(1,JSON.readTree(older.body()).get("items").get(0).get("version").asLong());
                var hub=writer.call("POST","/api/v1/admin/carrier-sites",site("HTTPS-HUB-B1","HUB","SIM-B1",starts),access,true,Map.of("Idempotency-Key",UUID.randomUUID().toString()));assertEquals(201,hub.statusCode());String hubId=JSON.readTree(hub.body()).get("targetId").asString();
                var link=Map.of("fromSiteId",id,"toSiteId",hubId,"serviceCode","ROAD_STANDARD","datasetVersion","ARGO-SIM-COVERAGE-1","areaCode","SIM-A1","dropOffCode","SIM-DROP-A1","effectiveFrom",starts.plusSeconds(60).toString(),"reason","Owned HTTPS directed link");
                var linked=writer.call("POST","/api/v1/admin/carrier-links",link,access,true,Map.of("Idempotency-Key",UUID.randomUUID().toString()));assertEquals(201,linked.statusCode());String linkId=JSON.readTree(linked.body()).get("targetId").asString();
                var detail=read(reader,"/api/v1/admin/carrier-links/"+linkId,null,readAccess,false,Map.of());assertEquals(200,detail.statusCode());assertEquals("\"v1\"",detail.headers().firstValue("ETag").orElse(""));assertEquals(id,JSON.readTree(detail.body()).get("configuration").get("fromSiteId").asString());
                assertEquals(200,read(reader,"/api/v1/admin/carrier-links/"+linkId+"/versions",null,readAccess,false,Map.of()).statusCode());
                assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.carrier_site_version WHERE site_id=?",Integer.class,UUID.fromString(id)));assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.carrier_site_link WHERE link_id=?",Integer.class,UUID.fromString(linkId)));
                var coverage=Map.of("datasetVersion","ARGO-SIM-COVERAGE-1","serviceCode","ROAD_STANDARD","fromAreaCode","SIM-A1","toAreaCode","SIM-B1","originSiteId",id,"destinationSiteId",hubId,"linkId",linkId,"effectiveFrom",starts.plusSeconds(90).toString(),"effectiveTo",starts.plusSeconds(120).toString(),"reason","Owned HTTPS coverage draft");String coverageKey=UUID.randomUUID().toString();
                assertEquals(403,reader.call("POST","/api/v1/admin/network-coverage","{bad",readAccess,true,Map.of("Idempotency-Key",coverageKey)).statusCode());
                assertEquals(401,writer.call("POST","/api/v1/admin/network-coverage",coverage,access,false,Map.of("Idempotency-Key",coverageKey)).statusCode());
                var drafted=writer.call("POST","/api/v1/admin/network-coverage",coverage,access,true,Map.of("Idempotency-Key",coverageKey));assertEquals(201,drafted.statusCode());String coverageId=JSON.readTree(drafted.body()).get("targetId").asString();
                var found=read(writer,"/api/v1/admin/carrier-commands/"+coverageKey,null,access,false,Map.of());assertEquals(200,found.statusCode());assertEquals("COVERAGE_CREATE",JSON.readTree(found.body()).get("operation").asString());
                String publishKey=UUID.randomUUID().toString();assertEquals(428,writer.call("POST","/api/v1/admin/network-coverage/"+coverageId+"/publish","{bad",access,true,Map.of("Idempotency-Key",publishKey)).statusCode());
                assertEquals(412,writer.call("POST","/api/v1/admin/network-coverage/"+coverageId+"/publish",Map.of("reason","Owned HTTPS publish"),access,true,Map.of("Idempotency-Key",publishKey,"If-Match","\"v9\"")).statusCode());
                var published=writer.call("POST","/api/v1/admin/network-coverage/"+coverageId+"/publish",Map.of("reason","Owned HTTPS publish"),access,true,Map.of("Idempotency-Key",publishKey,"If-Match","\"v1\""));assertEquals(200,published.statusCode());assertEquals("\"v2\"",published.headers().firstValue("ETag").orElse(""));
                assertEquals(200,writer.call("POST","/api/v1/admin/network-coverage/"+coverageId+"/publish",Map.of("reason","Owned HTTPS publish"),access,true,Map.of("Idempotency-Key",publishKey,"If-Match","\"v1\"")).statusCode());
                var covRead=read(reader,"/api/v1/admin/network-coverage/"+coverageId,null,readAccess,false,Map.of());assertEquals(200,covRead.statusCode());assertEquals("PUBLISHED",JSON.readTree(covRead.body()).get("state").asString());assertEquals("\"v2\"",covRead.headers().firstValue("ETag").orElse(""));
                assertEquals(403,read(other,"/api/v1/admin/network-coverage?limit=bad",null,otherAccess,false,Map.of()).statusCode());
                assertEquals(400,read(reader,"/api/v1/admin/network-coverage?limit=51",null,readAccess,false,Map.of()).statusCode());
                String publicPath="/api/v1/public/network/coverage?fromAreaCode=SIM-A1&toAreaCode=SIM-B1&serviceCode=ROAD_STANDARD";
                var notYet=guest.call("GET",publicPath,null,null,false,Map.of());assertEquals(200,notYet.statusCode());assertFalse(JSON.readTree(notYet.body()).get("available").asBoolean());
                assertEquals(400,guest.call("GET",publicPath+"&actorId=forbidden",null,null,false,Map.of()).statusCode());
                assertEquals(403,guest.call("POST","/api/v1/public/network/coverage",Map.of(),null,true,Map.of()).statusCode());
                assertEquals(403,guest.call("GET",publicPath,null,null,false,Map.of("Origin","https://foreign.example.invalid")).statusCode());
                Instant publicStart=Instant.now().plusSeconds(12),publicSiteStart=publicStart.minusSeconds(8),publicLinkStart=publicStart.minusSeconds(4);
                var publicOrigin=writer.call("POST","/api/v1/admin/carrier-sites",site("PUBLIC-STATION-A1","STATION","SIM-A1",publicSiteStart),access,true,Map.of("Idempotency-Key",UUID.randomUUID().toString()));assertEquals(201,publicOrigin.statusCode());String publicOriginId=JSON.readTree(publicOrigin.body()).get("targetId").asString();
                var publicDestination=writer.call("POST","/api/v1/admin/carrier-sites",site("PUBLIC-HUB-B1","HUB","SIM-B1",publicSiteStart),access,true,Map.of("Idempotency-Key",UUID.randomUUID().toString()));assertEquals(201,publicDestination.statusCode());String publicDestinationId=JSON.readTree(publicDestination.body()).get("targetId").asString();
                var publicLink=writer.call("POST","/api/v1/admin/carrier-links",Map.of("fromSiteId",publicOriginId,"toSiteId",publicDestinationId,"serviceCode","ROAD_STANDARD","datasetVersion","ARGO-SIM-COVERAGE-1","areaCode","SIM-A1","dropOffCode","SIM-DROP-A1","effectiveFrom",publicLinkStart.toString(),"reason","Owned effective public configuration"),access,true,Map.of("Idempotency-Key",UUID.randomUUID().toString()));assertEquals(201,publicLink.statusCode());String publicLinkId=JSON.readTree(publicLink.body()).get("targetId").asString();
                var publicCoverage=writer.call("POST","/api/v1/admin/network-coverage",Map.of("datasetVersion","ARGO-SIM-COVERAGE-1","serviceCode","ROAD_STANDARD","fromAreaCode","SIM-A1","toAreaCode","SIM-B1","originSiteId",publicOriginId,"destinationSiteId",publicDestinationId,"linkId",publicLinkId,"effectiveFrom",publicStart.toString(),"effectiveTo",starts.plusSeconds(80).toString(),"reason","Owned public coverage draft"),access,true,Map.of("Idempotency-Key",UUID.randomUUID().toString()));assertEquals(201,publicCoverage.statusCode());String publicCoverageId=JSON.readTree(publicCoverage.body()).get("targetId").asString();
                var draftPublic=guest.call("GET","/api/v1/public/network/stations",null,null,false,Map.of());assertEquals(200,draftPublic.statusCode());assertEquals(0,JSON.readTree(draftPublic.body()).get("items").size());
                assertEquals(200,writer.call("POST","/api/v1/admin/network-coverage/"+publicCoverageId+"/publish",Map.of("reason","Owned effective public coverage"),access,true,Map.of("Idempotency-Key",UUID.randomUUID().toString(),"If-Match","\"v1\"")).statusCode());
                long deadline=System.nanoTime()+Duration.ofSeconds(16).toNanos();while(Instant.now().isBefore(publicStart)&&System.nanoTime()<deadline)Thread.sleep(50);assertFalse(Instant.now().isBefore(publicStart),"PUBLIC_EFFECTIVE_TIME_REQUIRED");
                var available=guest.call("GET",publicPath,null,null,false,Map.of());assertEquals(200,available.statusCode());var decision=JSON.readTree(available.body());assertTrue(decision.get("available").asBoolean());assertTrue(decision.get("quoteEligible").asBoolean());assertEquals(publicLinkId,decision.get("linkId").asString());assertEquals(1,decision.get("linkVersion").asLong());assertEquals("no-store",available.headers().firstValue("Cache-Control").orElse(""));assertTrue(available.headers().allValues("Set-Cookie").isEmpty());
                var publicSites=guest.call("GET","/api/v1/public/network/stations?areaCode=SIM-A1&serviceCode=ROAD_STANDARD&limit=1",null,null,false,Map.of());assertEquals(200,publicSites.statusCode());var publicRows=JSON.readTree(publicSites.body()).get("items");assertEquals(1,publicRows.size());assertEquals(publicOriginId,publicRows.get(0).get("id").asString());assertEquals(Set.of("id","code","name","type","locationText","areaCode","latitude","longitude","timezone","operatingHours","effectiveFrom","effectiveTo","provenance"),publicRows.get(0).propertyNames());
                var uncovered=guest.call("GET","/api/v1/public/network/coverage?fromAreaCode=SIM-A2&toAreaCode=SIM-B1&serviceCode=ROAD_STANDARD",null,null,false,Map.of());assertEquals(200,uncovered.statusCode());assertFalse(JSON.readTree(uncovered.body()).get("quoteEligible").asBoolean());
                var snapshot=host.getBean(com.elogistic.backend.workflow.internal.application.port.PublicShippingReads.class);var tariffReader=host.getBean(com.elogistic.backend.pricing.api.NetworkTariffAvailability.class);
                snapshot.readSnapshot(asOf->{
                    var valid=new com.elogistic.backend.pricing.api.NetworkTariffAvailability.Request("ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A1","SIM-B1",asOf);
                    var applicationClock=host.getBean("identityHttpClock",Clock.class);Instant beforeRead=applicationClock.instant();
                    var tariffState=tariffReader.current(valid).state();Instant afterRead=applicationClock.instant();
                    if(tariffState!=com.elogistic.backend.pricing.api.NetworkTariffAvailability.State.AVAILABLE){
                        // Observe the unchanged failed snapshot before asserting; never
                        // replace its timestamp, retry it or relax the future-time guard.
                        var observation=new LinkedHashMap<String,Object>();
                        observation.put("asOfAheadBeforeMicros",Duration.between(beforeRead,asOf).toNanos()/1000);
                        observation.put("asOfAheadAfterMicros",Duration.between(afterRead,asOf).toNanos()/1000);
                        observation.put("state",tariffState.name());
                        try{var catalog=host.getBean(com.elogistic.backend.merchant.api.customer.PilotCoverage.class).publicCatalog();observation.put("catalogDatasetMatches",catalog.datasetVersion().equals(valid.datasetVersion()));observation.put("catalogEffective",!catalog.effectiveFrom().isAfter(asOf));observation.put("catalogRouteMatches",catalog.routes().stream().anyMatch(route->route.originCode().equals(valid.fromAreaCode())&&route.destinationCode().equals(valid.toAreaCode())));}catch(RuntimeException unavailable){observation.put("catalogReadFailed",true);}
                        try{host.getBean(com.elogistic.backend.pricing.api.PublicPilotEstimates.class).rules(asOf);observation.put("rulesReadSucceeded",true);}catch(com.elogistic.backend.pricing.api.PilotQuoteFailure unavailable){observation.put("rulesFailure",unavailable.code().name());}
                        try{Files.writeString(parent.resolve("network-tariff-snapshot-safe.json"),JSON.writeValueAsString(observation));}catch(java.io.IOException unavailable){throw new java.io.UncheckedIOException(unavailable);}
                    }
                    assertEquals(com.elogistic.backend.pricing.api.NetworkTariffAvailability.State.AVAILABLE,tariffState);
                    for(var invalid:List.of(
                        new com.elogistic.backend.pricing.api.NetworkTariffAvailability.Request("UNMAPPED-DATASET","ROAD_STANDARD","SIM-A1","SIM-B1",asOf),
                        new com.elogistic.backend.pricing.api.NetworkTariffAvailability.Request("ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A2","SIM-B1",asOf),
                        new com.elogistic.backend.pricing.api.NetworkTariffAvailability.Request("ARGO-SIM-COVERAGE-1","UNKNOWN_SERVICE","SIM-A1","SIM-B1",asOf),
                        new com.elogistic.backend.pricing.api.NetworkTariffAvailability.Request("ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A1","SIM-B1",asOf.plusSeconds(3600)),
                        new com.elogistic.backend.pricing.api.NetworkTariffAvailability.Request("ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A1","SIM-B1",Instant.parse("2026-01-01T00:00:00Z")))){
                        var result=tariffReader.current(invalid);assertEquals(com.elogistic.backend.pricing.api.NetworkTariffAvailability.State.UNAVAILABLE,result.state());assertNull(result.tariffVersion());
                    }
                    return null;
                });
                var db=fixture.database();db.ownerExecute("REVOKE SELECT ON pricing.pilot_tariff_version FROM \""+db.runtime()+"\"");
                try{var unavailable=guest.call("GET",publicPath,null,null,false,Map.of());assertEquals(503,unavailable.statusCode());assertEquals("SOURCE_UNAVAILABLE",JSON.readTree(unavailable.body()).get("code").asString());assertNull(JSON.readTree(unavailable.body()).get("available"));}
                finally{db.ownerExecute("GRANT SELECT ON pricing.pilot_tariff_version TO \""+db.runtime()+"\"");}
                assertEquals(200,guest.call("GET",publicPath,null,null,false,Map.of()).statusCode());
                assertEquals(204,writer.call("POST","/api/v1/auth/logout",null,null,true,Map.of("X-CSRF-Token",writer.csrf())).statusCode());assertEquals(401,writer.call("POST","/api/v1/admin/carrier-sites",input,access,true,headers).statusCode());
                browser(web,dir,origin,cert,jdbc,password,writerId,readerId,id,fixture.database(),false);

            }
        }
    }
    /** Only the observed finite nonblocking read-admission contention is retryable.
     * Genuine503 evidence is retained; no mutation or framework retry is introduced. */
    private static HttpResponse<String> read(WorkforceHttpsRuntime.Client client,String path,Object body,String token,boolean sameOrigin,Map<String,String> headers)throws Exception{
        for(int attempt=0;;attempt++){
            long before=READ_BUSY.get();var response=client.call("GET",path,body,token,sameOrigin,headers);
            if(response.statusCode()!=503||attempt>=7||READ_BUSY.get()==before||!"SERVICE_UNAVAILABLE".equals(JSON.readTree(response.body()).path("code").asString()))return response;
            Thread.sleep(50);
        }
    }
    private static void browser(Path web,Path dir,String origin,java.security.cert.X509Certificate cert,JdbcTemplate jdbc,String password,UUID writer,UUID reader,String site,PostgresTestcontainersSupport.Database database,boolean calendar)throws Exception{
        String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()));
        Files.writeString(dir.resolve("fixture-login.json"),JSON.writeValueAsString(Map.of("username",jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,writer),"password",password,"readerUsername",jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,reader),"readerPassword",password,"siteId",site)),java.nio.charset.StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        var command=new ProcessBuilder("node",web.resolve("node_modules/@playwright/test/cli.js").toString(),"test","--config",web.resolve("playwright-network-runtime.config.ts").toString()).directory(web.toFile()).redirectErrorStream(true).redirectOutput(dir.resolve("browser-private.log").toFile());
        var child=command.environment();child.put("S003_BROWSER_ORIGIN",origin);child.put("S003_BROWSER_CERT",dir.resolve("server-cert.pem").toString());child.put("S003_BROWSER_SPKI",pin);child.put("S003_BROWSER_PRIVATE_DIRECTORY",dir.toString());child.put("NODE_EXTRA_CA_CERTS",dir.resolve("server-cert.pem").toString());child.put("C04_SAFE_REPORT",dir.resolve("safe-browser-results.json").toString());
        if(calendar) {
            child.put("PICKUP_SLOT_TEST_DATE",LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(9).toString());
            command.command().addAll(List.of("--grep","Station pickup capacity"));
        }
        var process=command.start();try{assertTrue(process.waitFor(180,java.util.concurrent.TimeUnit.SECONDS),"NETWORK_BROWSER_TIMEOUT");assertEquals(0,process.exitValue(),"NETWORK_BROWSER_RUNTIME_FAILED");}finally{if(process.isAlive()){process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();assertTrue(process.waitFor(10,java.util.concurrent.TimeUnit.SECONDS),"NETWORK_BROWSER_CLEANUP_FAILED");}}
        var report=JSON.readTree(Files.readString(dir.resolve("safe-browser-results.json")));assertEquals("passed",report.get("status").asString());assertEquals(calendar?1:3,report.get("passed").asInt());assertEquals(0,report.get("failed").asInt());
        if(calendar) {
            assertEquals(List.of(4,5),jdbc.queryForList("""
                    SELECT capacity FROM merchant.pickup_slot_revision WHERE station_id=? AND environment='TEST'
                    AND (starts_at AT TIME ZONE zone_id)::date=? ORDER BY revision
                    """,Integer.class,UUID.fromString(site),LocalDate.parse(child.get("PICKUP_SLOT_TEST_DATE"))));
            return;
        }
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.carrier_site_version v JOIN dispatch.carrier_site s ON s.id=v.site_id WHERE s.code='BROWSER-STATION-A'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.carrier_site_link l JOIN dispatch.carrier_site s ON s.id=l.from_site_id WHERE s.code='BROWSER-STATION-A'",Integer.class));
        UUID browserSite=jdbc.queryForObject("SELECT id FROM dispatch.carrier_site WHERE code='BROWSER-STATION-A'",UUID.class);
        // Coverage remains private to its existing owner; runtime never receives SELECT to make this assertion pass.
        try(var connection=database.migrationConnection()){
            connection.setReadOnly(true);connection.setAutoCommit(false);
            try(var statement=connection.createStatement()){statement.execute("SET LOCAL ROLE merchant_coverage_reader");}
            try(var query=connection.prepareStatement("SELECT count(*),count(*) FILTER(WHERE state='DRAFT'),count(*) FILTER(WHERE state='PUBLISHED') FROM merchant.network_coverage_version WHERE origin_site_id=?")){
                query.setObject(1,browserSite);try(var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(2,rows.getInt(1));assertEquals(1,rows.getInt(2));assertEquals(1,rows.getInt(3));}
            }
            connection.rollback();
        }
    }
    private static String login(WorkforceHttpsRuntime.Client client,JdbcTemplate jdbc,UUID actor,String password)throws Exception{String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,actor);var response=client.call("POST","/api/v1/auth/login",Map.of("username",username,"password",password),null,true,Map.of("X-CSRF-Token",client.csrf()));assertEquals(200,response.statusCode(),"NETWORK_GENUINE_SYSTEM_LOGIN");return JSON.readTree(response.body()).get("accessToken").asString();}
    private static Map<String,Object> site(String code,String type,String area,Instant starts){var value=new HashMap<String,Object>();value.put("code",code);value.put("type",type);value.put("name","Owned HTTPS "+code);value.put("locationText","Owned synthetic location");value.put("areaCode",area);value.put("timezone","Asia/Ho_Chi_Minh");value.put("operatingHours",Map.of("MON",List.of("08:00-17:00")));value.put("capabilities",type.equals("STATION")?List.of("SITE_READ","STATION_INTAKE"):List.of("SITE_READ"));value.put("state","ACTIVE");value.put("effectiveFrom",starts.toString());value.put("reason","Owned HTTPS registry configuration");return value;}
}
