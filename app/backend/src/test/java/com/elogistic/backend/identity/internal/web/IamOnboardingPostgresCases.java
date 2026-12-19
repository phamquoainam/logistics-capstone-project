package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.*;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.testsupport.*;
import jakarta.servlet.http.Cookie;
import java.security.*;
import java.security.interfaces.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Existing owned PG lifecycle, canonical Root setup, real crypto/CSRF/limiter and loopback SMTP.
 * Servlet secure metadata here is not a real HTTPS/browser deployment claim. */
public final class IamOnboardingPostgresCases implements AutoCloseable {
    private static final String ORIGIN="https://iam.example.invalid",USERS="/api/v1/admin/users",ACCEPT="/api/v1/auth/invitations/accept";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final AdminOnboardingPostgresFixture fixture;
    private final JdbcTemplate jdbc;
    private final DataSource source;
    private final UUID realm;
    private final String password;
    private final MockMvc mvc;
    private final CustomerSmtpTestInbox inbox;
    private final IamInvitationJobs jobs;
    private final ProductionAccessAdmission admission;
    private final ProductionAccessTokens accessTokens;
    public IamOnboardingPostgresCases(PostgreSQLContainer container,UUID realm)throws Exception{
        this.realm=realm;fixture=new AdminOnboardingPostgresFixture(container,realm,false);password=PostgresTestcontainersSupport.password();
        var db=fixture.database();source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());jdbc=new JdbcTemplate(source);Clock clock=Clock.systemUTC();
        try(var pending=fixture.pendingToken(fixture.rootAccount())){byte[] token=pending.token();try{new LocalAdminInvitationActivation(source,fixture.protection(),clock,"TEST",true).accept(pending.proof(),token,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(token,(byte)0);}}
        fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Synthetic isolated IAM fixture activation"));
        admission=new ProductionAccessAdmission(new JdbcAccessSessionTiming(source));var requests=admission;var store=new JdbcIdentitySessionStore(source,new AdminSessionPolicy(source,true,"TEST"));
        var current=new IdentityCurrentSessions(store,requests,clock);byte[] secret=new byte[32];new SecureRandom().nextBytes(secret);var limiter=new JdbcIdentityRateLimiter(source,secret);Arrays.fill(secret,(byte)0);
        var browser=new JdbcIdentityBrowserState(source);var sessionAdmission=new ProductionSessionAdmission(browser,limiter);
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var pair=generator.generateKeyPair();
        accessTokens=new ProductionAccessTokens("https://issuer.example.invalid","iam-test","synthetic",(RSAPrivateKey)pair.getPrivate(),Map.of("synthetic",(RSAPublicKey)pair.getPublic()),clock);var tokens=accessTokens;
        var auth=new ProductionAuthenticationHttp(new IdentitySessions(store,new ProtectedSessionCredentials(),sessionAdmission,clock),sessionAdmission,browser,limiter,tokens,ORIGIN,clock);
        inbox=new CustomerSmtpTestInbox(3,false,false,250,null,120000);
        var transport=new SmtpCustomerDelivery(new SmtpCustomerDelivery.Settings("127.0.0.1",inbox.port(),SmtpCustomerDelivery.Mode.TEST_LOOPBACK,null,null,"iam-sender@example.invalid",Set.of("example.invalid"),ORIGIN,true),clock);
        var policy=new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(30));
        var outbox=new JdbcInvitationOutbox(source,fixture.protection(),policy,clock);
        jobs=new IamInvitationJobs(outbox,transport,()->Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.local_admin_environment_matches('TEST')",Boolean.class)),clock);jobs.maintain();
        var issuer=jobs.guard(new SecureInvitationIssuer(fixture.protection(),outbox));
        var administration=ProductionIdentityAdministrationComposition.create(source,requests,issuer,clock,Duration.ofHours(24));
        var iam=new ProductionIamInvitationHttp(ProductionIdentityProvisionComposition.create(source,issuer,clock,Duration.ofHours(24)),administration,ProductionIdentityActivationComposition.create(source,fixture.protection(),clock,Duration.ofHours(24)),requests,browser,limiter,ORIGIN,jobs::ready);
        mvc=MockMvcBuilders.standaloneSetup(new ProductionIdentityReads(current,administration,requests,ProductionIdentityGrantComposition.create(source,clock,Duration.ofHours(24))))
            .setControllerAdvice(new ProductionIdentityErrors()).addFilters(new ProductionReadGuard(tokens,requests,current,ORIGIN).browser(auth).iamInvitations(iam).staffDirectory(new ProductionStaffDirectoryHttp(ProductionIdentityAdministrationComposition.staffDirectory(source,requests,clock,new JdbcStaffDirectoryProjection(source,"TEST")),administration)).securityEvents(new ProductionSecurityEventsHttp(ProductionIdentityAdministrationComposition.securityEvents(source,requests,clock,new JdbcSecurityEventProjection(source,"TEST")),administration)).iamOperations(new ProductionIamOperationsHttp(ProductionIdentityAdministrationComposition.iamOperations(source,requests,clock,new JdbcIamOperationsProjection(source,"TEST")),administration))).build();
    }
    private Cookie cookie(MockHttpServletResponse response){return response.getHeaders("Set-Cookie").stream().filter(v->v.startsWith("__Host-elogistics.csrf=")).findFirst().map(v->new Cookie("__Host-elogistics.csrf",v.substring(v.indexOf('=')+1,v.indexOf(';')))).orElseThrow();}
    private MockHttpServletResponse csrf()throws Exception{return mvc.perform(get("/api/v1/auth/csrf").secure(true)).andReturn().getResponse();}
    private MockHttpServletResponse loginResponse(UUID account)throws Exception{
        var csrf=csrf();String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,account);
        var response=mvc.perform(post("/api/v1/auth/login").secure(true).header("Origin",ORIGIN).header("X-CSRF-Token",JSON.readTree(csrf.getContentAsString()).get("csrfToken").asString()).cookie(cookie(csrf)).contentType("application/json").content(JSON.writeValueAsString(Map.of("username",username,"password",password)))).andReturn().getResponse();
        assertEquals(200,response.getStatus(),"SYSTEM_LOGIN_EXPECTED");return response;
    }
    private String login(UUID account)throws Exception{return JSON.readTree(loginResponse(account).getContentAsString()).get("accessToken").asString();}
    private Cookie refreshCookie(MockHttpServletResponse response){var raw=response.getHeaders("Set-Cookie").stream().filter(v->v.startsWith("__Host-elogistics.refresh=")).findFirst().orElseThrow();return new Cookie("__Host-elogistics.refresh",raw.substring(raw.indexOf('=')+1,raw.indexOf(';')));}
    private MockHttpServletResponse sessionPost(String operation,Cookie refresh)throws Exception{
        var csrf=mvc.perform(get("/api/v1/auth/csrf").secure(true).cookie(refresh)).andReturn().getResponse();
        return mvc.perform(post("/api/v1/auth/"+operation).secure(true).cookie(refresh,cookie(csrf)).header("Origin",ORIGIN).header("X-CSRF-Token",JSON.readTree(csrf.getContentAsString()).get("csrfToken").asString())).andReturn().getResponse();
    }
    private MockHttpServletResponse write(String access,String path,UUID key,String match,Object body)throws Exception{
        jobs.maintain();var request=post(path).secure(true).header("Origin",ORIGIN).header("Authorization","Bearer "+access).header("Idempotency-Key",key).contentType("application/json").content(JSON.writeValueAsString(body));if(match!=null)request.header("If-Match",match);return mvc.perform(request).andReturn().getResponse();
    }
    private MockHttpServletResponse accept(String token,UUID key)throws Exception{
        jobs.maintain();var csrf=csrf();return mvc.perform(post(ACCEPT).secure(true).header("Origin",ORIGIN).header("X-CSRF-Token",JSON.readTree(csrf.getContentAsString()).get("csrfToken").asString()).cookie(cookie(csrf)).header("Idempotency-Key",key).contentType("application/json").content(JSON.writeValueAsString(Map.of("token",token,"password",password)))).andReturn().getResponse();
    }
    private Map<String,Object> input(String suffix){return Map.of("username","synthetic.iam."+suffix,"displayName","Synthetic IAM","email","iam-"+suffix+"@example.invalid","grants",List.of(Map.of("role","IDENTITY_MANAGEMENT","scopeType","IDENTITY","scopeId",realm)));}
    private UUID target(MockHttpServletResponse response)throws Exception{assertEquals(201,response.getStatus(),"IAM_CREATE_EXPECTED");assertEquals("no-store",response.getHeader("Cache-Control"));UUID id=UUID.fromString(JSON.readTree(response.getContentAsString()).get("id").asString());assertEquals(USERS+"/"+id,response.getHeader("Location"));return id;}
    private String delivered(int count)throws Exception{
        jobs.maintain();assertTrue(jobs.sendOne(),"IAM_DELIVERY_EXPECTED");var messages=inbox.received();assertEquals(count,messages.size(),"IAM_INBOX_COUNT");
        var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(messages.getLast()));
        var match=java.util.regex.Pattern.compile("/admin/iam/activate#token=(v1\\.[a-f0-9-]{36}\\.[A-Za-z0-9_-]{43})").matcher(CustomerSmtpTestInbox.plainText(mail));assertTrue(match.find(),"IAM_MAIL_ENVELOPE_EXPECTED");return match.group(1);
    }
    public void provisionReplayResendActivationLoginQuotaAndPartition()throws Exception{
        String root=login(fixture.rootAccount());UUID createKey=UUID.randomUUID();var input=input("first");UUID first=target(write(root,USERS,createKey,null,input));assertEquals(first,target(write(root,USERS,createKey,null,input)));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.invitation_outbox WHERE account_id=?",Integer.class,first));
        String firstProof=delivered(1);UUID activationKey=UUID.randomUUID();var response=accept(firstProof,activationKey);assertEquals(204,response.getStatus());assertTrue(response.getHeaders("Set-Cookie").isEmpty());assertEquals(204,accept(firstProof,activationKey).getStatus());assertNotNull(login(first));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE target_id=? AND event_type='IDENTITY_INVITATION_ACCEPTED'",Integer.class,first));
        UUID second=target(write(root,USERS,UUID.randomUUID(),null,input("second")));String old=delivered(2),path=USERS+"/"+second+"/invitation";UUID resend=UUID.randomUUID();var reason=Map.of("reason","Synthetic resend");
        assertEquals(202,write(root,path,resend,"\"v1\"",reason).getStatus());assertEquals(202,write(root,path,resend,"\"v1\"",reason).getStatus());assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM identity.action_proof WHERE account_id=?",Integer.class,second));
        assertEquals(400,accept(old,UUID.randomUUID()).getStatus());String replacement=delivered(3);assertNotEquals(old,replacement);assertEquals(204,accept(replacement,UUID.randomUUID()).getStatus());assertNotNull(login(second));
        var unauthorized=new HashMap<>(input("denied"));unauthorized.put("grants",List.of(Map.of("role","FINANCE","scopeType","IDENTITY","scopeId",realm)));assertEquals(403,write(root,USERS,UUID.randomUUID(),null,unauthorized).getStatus());
        UUID reader=fixture.admin(Set.of("ADMIN_DASHBOARD_READ"),password);assertEquals(403,write(login(reader),USERS,UUID.randomUUID(),null,input("reader-denied")).getStatus());
        // Ordinary worker cannot consume a pending dedicated Admin invitation.
        var marked=fixture.admins().provision(new LocalAdminProvisioner.OfflineAdminProvision(UUID.randomUUID(),realm,"Synthetic pending dedicated Admin","dedicated@example.invalid",Set.of("ADMIN_DASHBOARD_READ"),"Synthetic partition check"));
        jobs.maintain();assertFalse(jobs.sendOne());assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.invitation_outbox WHERE account_id=? AND ciphertext IS NOT NULL",Integer.class,marked.accountId()));
        for(int n=0;n<3;n++)assertEquals(400,accept(firstProof,UUID.randomUUID()).getStatus());var limited=accept(firstProof,UUID.randomUUID());assertEquals(429,limited.getStatus());assertNotNull(limited.getHeader("Retry-After"));
        UUID expiring=target(write(root,USERS,UUID.randomUUID(),null,input("expires")));Clock later=Clock.offset(Clock.systemUTC(),Duration.ofHours(25));
        try(var maintenance=new IamInvitationJobs(new JdbcInvitationOutbox(source,fixture.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(30)),later),null,()->true,later)){
            maintenance.maintain();assertTrue(maintenance.ready());assertFalse(maintenance.sendOne());assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.invitation_outbox WHERE account_id=? AND ciphertext IS NULL AND nonce IS NULL",Integer.class,expiring));
            assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.invitation_outbox WHERE account_id=? AND ciphertext IS NOT NULL",Integer.class,marked.accountId()));
        }
    }
    @Override public void close()throws Exception{jobs.close();inbox.close();fixture.close();}
    private UUID activeStaff()throws Exception{
        var operator=fixture.staffOperator();var receipt=new LocalSupportStaffProvisioner(operator,fixture.protection()).provision(new LocalSupportStaffProvisioner.OfflineStaffProvision(UUID.randomUUID(),"Synthetic D4 Staff","d4-staff@example.invalid","Synthetic D4 source fixture"));
        var clock=Clock.systemUTC();var outbox=new JdbcInvitationOutbox(source,fixture.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2)),clock,com.elogistic.backend.identity.internal.domain.ActionProof.Purpose.STAFF_INV);
        var transport=new SmtpCustomerDelivery(new SmtpCustomerDelivery.Settings("127.0.0.1",inbox.port(),SmtpCustomerDelivery.Mode.TEST_LOOPBACK,null,null,"staff-sender@example.invalid",Set.of("example.invalid"),ORIGIN,true),clock);
        assertTrue(new StaffInvitationDeliveryWorker(outbox,transport).runOne(),"D4_REAL_SMTP_REQUIRED");
        var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(inbox.received().getLast()));
        var match=java.util.regex.Pattern.compile("/staff/activate#proofId=([a-f0-9-]{36})&token=([A-Za-z0-9_-]{43})").matcher(CustomerSmtpTestInbox.plainText(mail));assertTrue(match.find(),"D4_STAFF_MAIL_REQUIRED");
        byte[] token=match.group(2).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        try{new JdbcStaffInvitationActivation(source,fixture.protection(),clock).accept(UUID.fromString(match.group(1)),token,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(token,(byte)0);}
        return receipt.accountId();
    }
    private MockHttpServletResponse readStaff(String access,String path)throws Exception{return mvc.perform(get(path).secure(true).header("Authorization","Bearer "+access)).andReturn().getResponse();}
    private int staffAudits(){return jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type IN ('STAFF_DIRECTORY_READ','STAFF_IDENTITY_READ')",Integer.class);}
    public void staffDirectoryScopeMaskAuditAndRollback()throws Exception{
        String root=login(fixture.rootAccount()),base="/api/v1/admin/staff";assertEquals(503,readStaff(root,base+"/"+UUID.randomUUID()).getStatus());assertEquals(0,staffAudits());
        UUID active=activeStaff();var provisioner=new LocalSupportStaffProvisioner(fixture.staffOperator(),fixture.protection());
        var pending=provisioner.provision(new LocalSupportStaffProvisioner.OfflineStaffProvision(UUID.randomUUID(),"Synthetic pending D4 Staff","d4-pending@example.invalid","Synthetic D4 pending"));
        var cancelled=provisioner.provision(new LocalSupportStaffProvisioner.OfflineStaffProvision(UUID.randomUUID(),"Synthetic cancelled D4 Staff","d4-cancel@example.invalid","Synthetic D4 cancellation"));
        provisioner.disposition(new LocalSupportStaffProvisioner.OfflineStaffInvitationDisposition(UUID.randomUUID(),cancelled.accountId(),"CANCEL","Synthetic D4 cancellation"));
        var list=readStaff(root,base+"?limit=1");assertEquals(503,list.getStatus());assertFalse(list.getContentAsString().contains("items"));assertEquals(0,staffAudits());
        var detail=readStaff(root,base+"/"+active);assertEquals(200,detail.getStatus());assertEquals("no-store",detail.getHeader("Cache-Control"));var body=JSON.readTree(detail.getContentAsString());assertEquals("ACTIVE",body.get("item").get("accountStatus").asString());assertEquals("ACTIVE",body.get("item").get("principalState").asString());assertEquals("d•••@example.invalid",body.get("item").get("emailMasked").asString());assertFalse(detail.getContentAsString().contains("d4-staff@example.invalid"));assertEquals(1,staffAudits());
        assertEquals("PENDING",JSON.readTree(readStaff(root,base+"/"+pending.accountId()).getContentAsString()).get("item").get("principalState").asString());assertEquals("CANCELLED",JSON.readTree(readStaff(root,base+"/"+cancelled.accountId()).getContentAsString()).get("item").get("principalState").asString());
        int reads=staffAudits();for(UUID target:List.of(fixture.rootAccount(),UUID.randomUUID()))assertEquals(404,readStaff(root,base+"/"+target).getStatus());
        for(String query:List.of("?limit=0","?limit=51","?limit=1&limit=2","?environment=TEST","?after=invalid"))assertEquals(400,readStaff(root,base+query).getStatus());assertEquals(reads,staffAudits());
        UUID reader=fixture.admin(Set.of("ADMIN_DASHBOARD_READ"),password);assertEquals(403,readStaff(login(reader),base+"?environment=invalid").getStatus());assertEquals(reads,staffAudits());
        assertEquals(404,write(root,USERS+"/"+active+"/disable",UUID.randomUUID(),"\"v2\"",Map.of("reason","Synthetic cross-principal denial")).getStatus());
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.account_grant WHERE account_id=?",Integer.class,active));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.support_staff_grant WHERE account_id=?",Integer.class,active));
        assertThrows(IllegalStateException.class,()->new JdbcStaffDirectoryProjection(source,"LOCAL").requireAvailable());
        DataSource fault=new org.springframework.jdbc.datasource.DelegatingDataSource(source){
            @Override public java.sql.Connection getConnection()throws java.sql.SQLException{
                var actual=super.getConnection();return (java.sql.Connection)java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{java.sql.Connection.class},(proxy,method,args)->{
                    if(method.getName().equals("prepareStatement")&&args[0] instanceof String sql&&sql.contains("Authorized masked Staff directory read"))throw new java.sql.SQLException("Synthetic D4 audit outage","XX000");
                    try{return method.invoke(actual,args);}catch(java.lang.reflect.InvocationTargetException failure){throw failure.getCause();}
                });
            }
        };
        var failed=ProductionIdentityAdministrationComposition.staffDirectory(fault,admission,Clock.systemUTC(),new JdbcStaffDirectoryProjection(fault,"TEST"));UUID request=UUID.randomUUID();
        try(var scope=admission.enter(request,accessTokens.verify(root))){assertThrows(org.springframework.dao.DataAccessException.class,()->failed.getStaff(active,request));}
        assertEquals(reads,staffAudits());assertEquals("ACTIVE",jdbc.queryForObject("SELECT status FROM identity.user_account WHERE id=?",String.class,active));
        var moment=new java.util.concurrent.atomic.AtomicReference<>(Instant.now());
        Clock moving=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return moment.get();}};
        var actual=new JdbcStaffDirectoryProjection(source,"TEST");
        var expiring=new com.elogistic.backend.identity.internal.application.port.StaffDirectoryProjection(){
            public void requireAvailable(){actual.requireAvailable();}
            public Optional<IdentityStaffDirectoryQueries.Entry> detail(UUID id){var row=actual.detail(id);moment.set(moment.get().plusSeconds(901));return row;}
            public void audit(UUID actor,UUID target,UUID key,boolean detail,Instant now){actual.audit(actor,target,key,detail,now);}
        };
        var expires=ProductionIdentityAdministrationComposition.staffDirectory(source,admission,moving,expiring);UUID expiryRequest=UUID.randomUUID();
        try(var scope=admission.enter(expiryRequest,accessTokens.verify(root))){assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->expires.getStaff(active,expiryRequest)).code());}
        assertEquals(reads,staffAudits(),"Audit appended before final expiry denial must roll back in the same transaction");
    }
    public void staffDirectoryGenuineHttpsLifecycle()throws Exception{activeStaff();IamBrowserRuntime.run(source,fixture,password,true);assertTrue(staffAudits()>=2);}
    public void securityEventsOwnHistoryScopePaginationReplayAndRollback()throws Exception{
        var first=loginResponse(fixture.rootAccount());var oldRefresh=refreshCookie(first);assertEquals(200,sessionPost("refresh",oldRefresh).getStatus());assertEquals(401,sessionPost("refresh",oldRefresh).getStatus());
        var logout=loginResponse(fixture.rootAccount());assertEquals(204,sessionPost("logout",refreshCookie(logout)).getStatus());
        UUID other=fixture.admin(Set.of("ADMIN_DASHBOARD_READ"),password);String reader=login(other);String root=login(fixture.rootAccount());
        String from=Instant.now().minusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MICROS).toString(),to=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS).toString();
        String base="/api/v1/admin/security-events",query="?from="+from+"&to="+to;
        int expected=jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE actor_id=? AND target_id=? AND source='IDENTITY_APPLICATION' AND event_type IN ('IDENTITY_LOGIN','IDENTITY_REFRESH','IDENTITY_REFRESH_REPLAY','IDENTITY_LOGOUT')",Integer.class,fixture.rootAccount(),fixture.rootAccount());
        assertEquals(403,readStaff(reader,base+"?actorId=private").getStatus());assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type='SECURITY_SELF_EVENTS_READ'",Integer.class));
        var response=readStaff(root,base+query);assertEquals(200,response.getStatus());assertEquals("no-store",response.getHeader("Cache-Control"));var items=JSON.readTree(response.getContentAsString()).get("items");assertEquals(expected,items.size());assertEquals(3,items.get(0).size());assertFalse(response.getContentAsString().contains("Own SYSTEM session"));
        var seen=new HashSet<String>();for(var item:items){seen.add(item.get("id").asString());}for(String event:List.of("IDENTITY_LOGIN","IDENTITY_REFRESH","IDENTITY_REFRESH_REPLAY","IDENTITY_LOGOUT"))assertTrue(items.toString().contains(event));
        Set<String> otherEvents=new HashSet<>(jdbc.queryForList("SELECT id::text FROM identity.audit_entry WHERE actor_id=?",String.class,other));assertTrue(Collections.disjoint(seen,otherEvents));
        var types=new HashSet<String>();String cursor=null;int pages=0;var paged=new HashSet<String>();
        do{var page=JSON.readTree(readStaff(root,base+query+"&limit=1"+(cursor==null?"":"&before="+cursor)).getContentAsString());assertEquals(1,page.get("items").size());assertTrue(paged.add(page.get("items").get(0).get("id").asString()));types.add(page.get("items").get(0).get("type").asString());cursor=page.get("nextCursor").isNull()?null:page.get("nextCursor").asString();pages++;assertTrue(pages<=expected);}while(cursor!=null);
        assertEquals(seen,paged);assertEquals(4,types.size());
        var filtered=JSON.readTree(readStaff(root,base+query+"&type=IDENTITY_LOGOUT").getContentAsString()).get("items");assertEquals(1,filtered.size());
        int auditReads=jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type='SECURITY_SELF_EVENTS_READ' AND actor_id=? AND target_id=?",Integer.class,fixture.rootAccount(),fixture.rootAccount());assertEquals(pages+2,auditReads);
        for(String suffix:List.of("&actorId="+other,"&type=STAFF_LOGIN","&limit=0","&before=invalid","&limit=1&limit=2"))assertEquals(400,readStaff(root,base+query+suffix).getStatus());
        assertEquals(auditReads,jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type='SECURITY_SELF_EVENTS_READ'",Integer.class));
        UUID request=UUID.randomUUID();var actual=new JdbcSecurityEventProjection(source,"TEST");var time=new java.util.concurrent.atomic.AtomicReference<>(Instant.now());Clock moving=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){return this;}public Instant instant(){return time.get();}};
        var expiring=new com.elogistic.backend.identity.internal.application.port.SecurityEventProjection(){public void requireAvailable(){actual.requireAvailable();}public List<IdentitySecurityEventQueries.Event> events(UUID actor,Instant start,Instant end,String type,Instant before,UUID beforeId,int limit){return actual.events(actor,start,end,type,before,beforeId,limit);}public void audit(UUID actor,UUID key,Instant now){actual.audit(actor,key,now);time.set(time.get().plusSeconds(901));}};
        var app=ProductionIdentityAdministrationComposition.securityEvents(source,admission,moving,expiring);
        try(var scope=admission.enter(request,accessTokens.verify(root))){assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->app.listOwnEvents(new IdentitySecurityEventQueries.Query(request,from,to,null,null,25))).code());}
        assertEquals(auditReads,jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type='SECURITY_SELF_EVENTS_READ'",Integer.class),"Final expiry must roll back the read audit");
        assertThrows(IllegalStateException.class,()->new JdbcSecurityEventProjection(source,"LOCAL").requireAvailable());
        var unavailable=new org.springframework.jdbc.datasource.DelegatingDataSource(source){
            @Override public java.sql.Connection getConnection()throws java.sql.SQLException{
                var actual=super.getConnection();return (java.sql.Connection)java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{java.sql.Connection.class},(proxy,method,args)->{
                    if(method.getName().equals("prepareStatement")&&args[0] instanceof String sql&&sql.contains("Own SYSTEM session event history read"))throw new java.sql.SQLException("Synthetic audit outage","XX000");
                    try{return method.invoke(actual,args);}catch(java.lang.reflect.InvocationTargetException failure){throw failure.getCause();}
                });
            }
        };
        UUID faultRequest=UUID.randomUUID();var failed=ProductionIdentityAdministrationComposition.securityEvents(unavailable,admission,Clock.systemUTC(),new JdbcSecurityEventProjection(unavailable,"TEST"));
        try(var scope=admission.enter(faultRequest,accessTokens.verify(root))){assertThrows(org.springframework.dao.DataAccessException.class,()->failed.listOwnEvents(new IdentitySecurityEventQueries.Query(faultRequest,from,to,null,null,25)));}
        assertEquals(auditReads,jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type='SECURITY_SELF_EVENTS_READ'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE last_activity_at<>created_at",Integer.class));
    }
    public void realHttpsBrowserLifecycle()throws Exception{IamBrowserRuntime.run(source,fixture,password);}
    public void iamOperationsScopeTransportAuditAndRollback()throws Exception{
        String root=login(fixture.rootAccount());UUID target=target(write(root,USERS,UUID.randomUUID(),null,input("d7-primary")));String base=USERS+"/"+target;
        var pending=readStaff(root,base+"/invitation-delivery");assertEquals(200,pending.getStatus());assertTrue(pending.getContentAsString().contains("PENDING"));assertFalse(pending.getContentAsString().contains("destination"));assertFalse(pending.getContentAsString().contains("proof"));
        String old=delivered(1);var sent=readStaff(root,base+"/invitation-delivery");assertEquals("SENT",JSON.readTree(sent.getContentAsString()).get("invitation").get("status").asString());
        assertEquals(202,write(root,base+"/invitation",UUID.randomUUID(),"\"v1\"",Map.of("reason","Synthetic D7 resend")).getStatus());assertEquals("PENDING",JSON.readTree(readStaff(root,base+"/invitation-delivery").getContentAsString()).get("invitation").get("status").asString());
        String fresh=delivered(2);assertEquals(400,accept(old,UUID.randomUUID()).getStatus());assertEquals(204,accept(fresh,UUID.randomUUID()).getStatus());
        assertEquals(200,write(root,base+"/disable",UUID.randomUUID(),"\"v3\"",Map.of("reason","Synthetic private reason never projected")).getStatus());assertEquals(200,write(root,base+"/reactivate",UUID.randomUUID(),"\"v4\"",Map.of("reason","Synthetic reactivate")).getStatus());
        UUID other=target(write(root,USERS,UUID.randomUUID(),null,input("d7-other")));assertEquals(204,accept(delivered(3),UUID.randomUUID()).getStatus());String otherToken=login(other);assertEquals(200,write(otherToken,base+"/disable",UUID.randomUUID(),"\"v5\"",Map.of("reason","Other actor excluded")).getStatus());
        String from=Instant.now().minusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MICROS).toString(),to=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS).toString(),query="?from="+from+"&to="+to;
        var events=readStaff(root,base+"/my-administration-events"+query);assertEquals(200,events.getStatus());var items=JSON.readTree(events.getContentAsString()).get("items");assertEquals(4,items.size());for(var row:items){assertEquals(3,row.size());assertFalse(row.toString().contains("reason"));}assertFalse(events.getContentAsString().contains("Other actor"));
        Set<String> seen=new HashSet<>();String cursor=null;int pages=0;do{var page=JSON.readTree(readStaff(root,base+"/my-administration-events"+query+"&limit=1"+(cursor==null?"":"&before="+cursor)).getContentAsString());assertEquals(1,page.get("items").size());assertTrue(seen.add(page.get("items").get(0).get("id").asString()));cursor=page.get("nextCursor").isNull()?null:page.get("nextCursor").asString();assertTrue(++pages<=4);}while(cursor!=null);assertEquals(4,seen.size());
        assertEquals(1,JSON.readTree(readStaff(root,base+"/my-administration-events"+query+"&type=IDENTITY_ACCOUNT_DISABLED").getContentAsString()).get("items").size());
        for(String suffix:List.of("&actorId="+other,"&type=STAFF_LOGIN","&before=invalid","&limit=51","&limit=1&limit=2"))assertEquals(400,readStaff(root,base+"/my-administration-events"+query+suffix).getStatus());assertEquals(400,readStaff(root,base+"/invitation-delivery?from=private").getStatus());
        UUID reader=fixture.admin(Set.of("ADMIN_DASHBOARD_READ"),password);assertEquals(403,readStaff(login(reader),base+"/invitation-delivery").getStatus());for(UUID excluded:List.of(fixture.rootAccount(),reader,UUID.randomUUID()))assertEquals(404,readStaff(root,USERS+"/"+excluded+"/invitation-delivery").getStatus());assertEquals(404,readStaff(otherToken,USERS+"/"+other+"/invitation-delivery").getStatus());
        // Exercise actual transport state transitions without enabling or claiming from a read.
        UUID failedTarget=target(write(root,USERS,UUID.randomUUID(),null,input("d7-failure")));var worker=new JdbcInvitationOutbox(source,fixture.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(1)),Clock.systemUTC());var lease=worker.claim().orElseThrow();worker.complete(lease,JdbcInvitationOutbox.Outcome.TRANSIENT_FAILURE);
        var transientState=JSON.readTree(readStaff(root,USERS+"/"+failedTarget+"/invitation-delivery").getContentAsString()).get("invitation");assertEquals("TRANSIENT_FAILURE",transientState.get("lastOutcome").asString());assertEquals("PENDING",transientState.get("status").asString());Thread.sleep(1100);worker.complete(worker.claim().orElseThrow(),JdbcInvitationOutbox.Outcome.PERMANENT_FAILURE);assertEquals("FAILED",JSON.readTree(readStaff(root,USERS+"/"+failedTarget+"/invitation-delivery").getContentAsString()).get("invitation").get("status").asString());
        UUID exhausted=target(write(root,USERS,UUID.randomUUID(),null,input("d7-exhausted")));var oneAttempt=new JdbcInvitationOutbox(source,fixture.protection(),new JdbcInvitationOutbox.Policy(1,Duration.ofSeconds(30),Duration.ofSeconds(1)),Clock.systemUTC());oneAttempt.complete(oneAttempt.claim().orElseThrow(),JdbcInvitationOutbox.Outcome.TRANSIENT_FAILURE);assertEquals("ATTEMPTS_EXHAUSTED",JSON.readTree(readStaff(root,USERS+"/"+exhausted+"/invitation-delivery").getContentAsString()).get("invitation").get("lastOutcome").asString());
        UUID expired=target(write(root,USERS,UUID.randomUUID(),null,input("d7-expired")));assertEquals(200,write(root,USERS+"/"+expired+"/disable",UUID.randomUUID(),"\"v1\"",Map.of("reason","Synthetic invitation no longer eligible")).getStatus());jobs.maintain();var activity=jdbc.queryForList("SELECT id,last_activity_at FROM identity.auth_session ORDER BY id");assertEquals("EXPIRED",JSON.readTree(readStaff(root,USERS+"/"+expired+"/invitation-delivery").getContentAsString()).get("invitation").get("status").asString());
        int reads=jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type IN ('IAM_INVITATION_DELIVERY_READ','IAM_OWN_ADMIN_EVENTS_READ')",Integer.class);
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type IN ('IAM_INVITATION_DELIVERY_READ','IAM_OWN_ADMIN_EVENTS_READ') AND (actor_id<>? OR target_id IS NULL OR source<>'IDENTITY_APPLICATION')",Integer.class,fixture.rootAccount()));
        var actual=new JdbcIamOperationsProjection(source,"TEST");var time=new java.util.concurrent.atomic.AtomicReference<>(Instant.now());Clock moving=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){return this;}public Instant instant(){return time.get();}};
        var expiring=new com.elogistic.backend.identity.internal.application.port.IamOperationsProjection(){public void requireAvailable(){actual.requireAvailable();}public boolean ordinaryTarget(UUID t,UUID r){return actual.ordinaryTarget(t,r);}public Optional<IdentityIamOperationsQueries.Invitation> latestInvitation(UUID t,UUID r){return actual.latestInvitation(t,r);}public List<IdentityIamOperationsQueries.Event> events(UUID a,UUID t,Instant f,Instant end,String type,Instant b,UUID bi,int limit){return actual.events(a,t,f,end,type,b,bi,limit);}public void audit(UUID a,UUID t,UUID key,String event,Instant now){actual.audit(a,t,key,event,now);time.set(time.get().plusSeconds(901));}};
        UUID expiryRequest=UUID.randomUUID();var expiringApp=ProductionIdentityAdministrationComposition.iamOperations(source,admission,moving,expiring);try(var scope=admission.enter(expiryRequest,accessTokens.verify(root))){assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->expiringApp.invitationDelivery(target,expiryRequest)).code());}
        assertEquals(reads,jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type IN ('IAM_INVITATION_DELIVERY_READ','IAM_OWN_ADMIN_EVENTS_READ')",Integer.class));
        var outage=new org.springframework.jdbc.datasource.DelegatingDataSource(source){@Override public java.sql.Connection getConnection()throws java.sql.SQLException{var connection=super.getConnection();return (java.sql.Connection)java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{java.sql.Connection.class},(proxy,method,args)->{if(method.getName().equals("prepareStatement")&&args[0] instanceof String sql&&sql.startsWith("INSERT INTO identity.audit_entry"))throw new java.sql.SQLException("Synthetic D7 audit fault","XX000");try{return method.invoke(connection,args);}catch(java.lang.reflect.InvocationTargetException failure){throw failure.getCause();}});}};
        UUID outageRequest=UUID.randomUUID();var unavailable=ProductionIdentityAdministrationComposition.iamOperations(outage,admission,Clock.systemUTC(),new JdbcIamOperationsProjection(outage,"TEST"));try(var scope=admission.enter(outageRequest,accessTokens.verify(root))){assertThrows(org.springframework.dao.DataAccessException.class,()->unavailable.invitationDelivery(target,outageRequest));}assertEquals(reads,jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type IN ('IAM_INVITATION_DELIVERY_READ','IAM_OWN_ADMIN_EVENTS_READ')",Integer.class));
        assertThrows(IllegalStateException.class,()->new JdbcIamOperationsProjection(source,"LOCAL").requireAvailable());assertEquals(activity,jdbc.queryForList("SELECT id,last_activity_at FROM identity.auth_session ORDER BY id"),"D7 reads and rollback must not extend command-established activity timestamps");
        // Real plan evidence only; current small fixture is not a production throughput benchmark.
        var plans=Map.of("audit",jdbc.queryForList("EXPLAIN (FORMAT JSON) SELECT id,event_type,occurred_at FROM identity.audit_entry WHERE actor_id=? AND target_id=? ORDER BY occurred_at DESC,id DESC LIMIT 26",String.class,fixture.rootAccount(),target),"outbox",jdbc.queryForList("EXPLAIN (FORMAT JSON) SELECT created_at,status FROM identity.invitation_outbox WHERE account_id=? AND realm_id=? ORDER BY created_at DESC,id DESC LIMIT 1",String.class,target,realm));
        java.nio.file.Files.writeString(java.nio.file.Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY"),"d7-query-plans.json"),JSON.writeValueAsString(plans));
        verifyFailedInvitationRecovery(root, otherToken, exhausted, from);
    }

    private void verifyFailedInvitationRecovery(String actor, String other, UUID account, String from) throws Exception {
        String path = USERS + "/" + account;
        var failed = JSON.readTree(readStaff(actor, path + "/invitation-delivery").getContentAsString()).get("invitation");
        assertEquals("FAILED", failed.get("status").asString());
        assertEquals("ATTEMPTS_EXHAUSTED", failed.get("lastOutcome").asString());
        UUID key = UUID.randomUUID();
        String reason = "Synthetic manual recovery after exhausted delivery";
        var body = Map.of("reason", reason);
        assertEquals(202, write(actor, path + "/invitation", key, "\"v1\"", body).getStatus());
        assertEquals(202, write(actor, path + "/invitation", key, "\"v1\"", body).getStatus());
        assertEquals(409, write(actor, path + "/invitation", key, "\"v1\"", Map.of("reason", "Different reason")).getStatus());
        var replacement = JSON.readTree(readStaff(actor, path + "/invitation-delivery").getContentAsString()).get("invitation");
        assertEquals("PENDING", replacement.get("status").asString());
        assertEquals(0, replacement.get("attempts").asInt());
        assertEquals(List.of("FAILED", "PENDING"), jdbc.queryForList("""
                SELECT status FROM identity.invitation_outbox WHERE account_id=? AND realm_id=?
                ORDER BY created_at, id
                """, String.class, account, realm));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM identity.audit_entry WHERE actor_id=? AND target_id=?
                  AND event_type='IDENTITY_INVITATION_RESENT' AND reason=?
                """, Integer.class, fixture.rootAccount(), account, reason));
        String history = path + "/my-administration-events?from=" + from + "&to="
                + Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS) + "&type=IDENTITY_INVITATION_RESENT";
        var own = readStaff(actor, history);
        assertEquals(200, own.getStatus());
        assertEquals(1, JSON.readTree(own.getContentAsString()).get("items").size());
        assertFalse(own.getContentAsString().contains(reason));
        var independent = readStaff(other, history);
        assertEquals(200, independent.getStatus());
        assertEquals(0, JSON.readTree(independent.getContentAsString()).get("items").size());
    }
    public void iamOperationsReadTimeoutFailsClosedAndRecovers()throws Exception{
        String root=login(fixture.rootAccount());UUID target=target(write(root,USERS,UUID.randomUUID(),null,input("d7-timeout")));String path=USERS+"/"+target+"/invitation-delivery";
        assertEquals(200,readStaff(root,path).getStatus());int before=jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type='IAM_INVITATION_DELIVERY_READ'",Integer.class);
        var database=fixture.database();try(var lock=database.migrationConnection();var statement=lock.createStatement()){
            lock.setAutoCommit(false);statement.execute("SET ROLE "+database.owner());statement.execute("LOCK TABLE identity.invitation_outbox IN ACCESS EXCLUSIVE MODE");
            var result=readStaff(root,path);assertEquals(503,result.getStatus());assertFalse(result.getContentAsString().contains("invitation"));lock.rollback();
        }
        assertEquals(before,jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type='IAM_INVITATION_DELIVERY_READ'",Integer.class));assertEquals(200,readStaff(root,path).getStatus());assertEquals(before+1,jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE event_type='IAM_INVITATION_DELIVERY_READ'",Integer.class));
        jobs.close();assertEquals(200,readStaff(root,path).getStatus(),"Persisted state remains readable when delivery maintenance is stopped");
    }
    public void iamOperationsConcurrentReaderRevocationIsSerialized()throws Exception{
        String root=login(fixture.rootAccount());UUID reader=target(write(root,USERS,UUID.randomUUID(),null,input("d7-concurrent-reader")));assertEquals(204,accept(delivered(1),UUID.randomUUID()).getStatus());String readerToken=login(reader);UUID target=target(write(root,USERS,UUID.randomUUID(),null,input("d7-concurrent-target")));
        var reached=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);var started=new java.util.concurrent.CountDownLatch(1);var actual=new JdbcIamOperationsProjection(source,"TEST");
        var paused=new com.elogistic.backend.identity.internal.application.port.IamOperationsProjection(){
            public void requireAvailable(){actual.requireAvailable();}public boolean ordinaryTarget(UUID t,UUID r){return actual.ordinaryTarget(t,r);}
            public Optional<IdentityIamOperationsQueries.Invitation> latestInvitation(UUID t,UUID r){var value=actual.latestInvitation(t,r);reached.countDown();try{if(!release.await(10,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("D7_BARRIER_TIMEOUT");}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException("D7_BARRIER_INTERRUPTED");}return value;}
            public List<IdentityIamOperationsQueries.Event> events(UUID a,UUID t,Instant f,Instant end,String type,Instant b,UUID bi,int limit){return actual.events(a,t,f,end,type,b,bi,limit);}
            public void audit(UUID a,UUID t,UUID key,String event,Instant now){actual.audit(a,t,key,event,now);}
        };
        var app=ProductionIdentityAdministrationComposition.iamOperations(source,admission,Clock.systemUTC(),paused);var executor=java.util.concurrent.Executors.newFixedThreadPool(2);
        try{
            var read=executor.submit(()->{UUID key=UUID.randomUUID();try(var scope=admission.enter(key,accessTokens.verify(readerToken))){return app.invitationDelivery(target,key);}});assertTrue(reached.await(5,java.util.concurrent.TimeUnit.SECONDS),"D7_READ_BARRIER_REQUIRED");
            var revoke=executor.submit(()->{started.countDown();return mvc.perform(post(USERS+"/"+reader+"/disable").secure(true).header("Origin",ORIGIN).header("Authorization","Bearer "+root).header("Idempotency-Key",UUID.randomUUID()).header("If-Match","\"v2\"").contentType("application/json").content(JSON.writeValueAsString(Map.of("reason","Synthetic concurrent reader revocation")))).andReturn().getResponse().getStatus();});assertTrue(started.await(2,java.util.concurrent.TimeUnit.SECONDS));
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(2);boolean waiting=false;
            while(System.nanoTime()<deadline){waiting=jdbc.queryForObject("SELECT count(*)>0 FROM pg_locks WHERE locktype='advisory' AND NOT granted AND database=(SELECT oid FROM pg_database WHERE datname=current_database()) AND classid=CAST(? AS oid) AND objid=CAST(? AS oid)",Boolean.class,0x4944454eL,0x54495459L);if(waiting)break;Thread.sleep(20);}
            assertTrue(waiting,"REVOCATION_MUST_WAIT_FOR_CURRENT_READ_TRANSACTION");assertFalse(revoke.isDone());release.countDown();assertEquals(target,read.get(10,java.util.concurrent.TimeUnit.SECONDS).accountId());assertEquals(200,revoke.get(10,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(401,readStaff(readerToken,USERS+"/"+target+"/invitation-delivery").getStatus());assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE actor_id=? AND target_id=? AND event_type='IAM_INVITATION_DELIVERY_READ'",Integer.class,reader,target));
        }finally{release.countDown();executor.shutdownNow();assertTrue(executor.awaitTermination(10,java.util.concurrent.TimeUnit.SECONDS),"D7_OWNED_THREADS_STOPPED");}
    }
}
