package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.identity.internal.ProductionAdminConfigurationReadBinding;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.identity.internal.web.ProductionReadGuard;
import com.elogistic.backend.platform.api.AdminConfigurationFacts;
import com.elogistic.backend.platform.internal.infrastructure.StartupConfigurationFacts;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;

/** Uses the existing owned three-suite PG lifecycle and genuine dedicated Admin provisioning. */
public final class AdminConfigurationPostgresCases implements AutoCloseable {
    private final AdminDashboardPostgresCases h;
    public AdminConfigurationPostgresCases(Database database,UUID realm)throws Exception{h=new AdminDashboardPostgresCases(database,realm);}
    @Override public void close()throws Exception{h.close();}
    private MockEnvironment environment(String target){var e=new MockEnvironment();e.setActiveProfiles("identity","postgres");return e.withProperty(StartupConfigurationFacts.ENABLED,"true").withProperty("customer.rollout","SANDBOX").withProperty("server.ssl.enabled","true").withProperty("identity.admin-dashboard.enabled","true").withProperty("identity.admin-dashboard.environment",target);}
    private StartupConfigurationFacts source(){var source=new StartupConfigurationFacts(environment("TEST"),h.clock);source.capture();return source;}
    private void compose(AdminAdmission admission,AdminConfigurationFacts source){h.mvc=MockMvcBuilders.standaloneSetup(new AdminConfigurationHttp(admission,source,h.clock)).addFilters(new ProductionReadGuard(h.tokens,h.requests,h.sessions,AdminDashboardPostgresCases.ORIGIN).browser(h.auth)).build();}
    public void scopeSnapshotBindingAndNoWrites()throws Exception{
        var raw=source();int[] reads={0};compose(h.admission,access->{assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly());assertEquals(java.sql.Connection.TRANSACTION_REPEATABLE_READ,TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());reads[0]++;return raw.read(access);});
        var admin=h.login(h.admin);var limited=h.login(h.account(Set.of(AdminReadContext.ENTRY)));
        var audit=h.jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry",Long.class);var activity=h.jdbc.queryForList("SELECT id,last_activity_at,idle_expires_at FROM identity.auth_session ORDER BY id");
        var first=h.read(admin,AdminConfigurationHttp.PATH);assertEquals(200,first.getStatus());var json=AdminDashboardPostgresCases.JSON.readTree(first.getContentAsString());assertEquals(8,json.get("flags").size());assertEquals("NOT_INFERRED",json.get("coverage").get("runtimeHealth").asString());
        var next=h.read(admin,AdminConfigurationHttp.PATH);assertEquals(200,next.getStatus());assertEquals(json.get("capturedAt"),AdminDashboardPostgresCases.JSON.readTree(next.getContentAsString()).get("capturedAt"));assertNotEquals(first.getHeader("X-Request-Id"),next.getHeader("X-Request-Id"));
        int count=reads[0];assertEquals(403,h.read(limited,AdminConfigurationHttp.PATH+"?key=private").getStatus());assertEquals(count,reads[0]);assertEquals(400,h.read(admin,AdminConfigurationHttp.PATH+"?key=private").getStatus());assertEquals(count,reads[0]);
        assertEquals(audit,h.jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry",Long.class));assertEquals(activity,h.jdbc.queryForList("SELECT id,last_activity_at,idle_expires_at FROM identity.auth_session ORDER BY id"));
        for(String target:List.of("TEST","LOCAL"))try(var context=new AnnotationConfigApplicationContext()){
            context.setEnvironment(environment(target));context.registerBean("dataSource",javax.sql.DataSource.class,()->h.source);context.register(ProductionAdminConfigurationReadBinding.class);
            if(target.equals("TEST"))assertDoesNotThrow(context::refresh);else assertThrows(org.springframework.beans.BeansException.class,context::refresh);
        }
    }
    public void finalExpirySourceFailureAndClockBackFailClosed()throws Exception{
        var time=new AtomicReference<>(Instant.now());h.clock=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return time.get();}};h.compose(true,"TEST");var raw=source();var mode=new AtomicReference<>("NORMAL");
        compose(h.admission,access->{var snapshot=raw.read(access);switch(mode.get()){case "FAIL"->throw new AdminConfigurationFacts.Unavailable();case "EXPIRE"->time.set(time.get().plus(Duration.ofMinutes(16)));case "BACK"->time.set(snapshot.capturedAt().minusSeconds(1));default->{}}return snapshot;});
        var browser=h.login(h.admin);var before=time.get();long audit=h.jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry",Long.class);var activity=h.jdbc.queryForList("SELECT id,last_activity_at,idle_expires_at FROM identity.auth_session ORDER BY id");
        for(String failure:List.of("FAIL","EXPIRE","BACK")){time.set(before);mode.set(failure);var response=h.read(browser,AdminConfigurationHttp.PATH);assertEquals(failure.equals("EXPIRE")?401:503,response.getStatus());assertFalse(response.getContentAsString().contains("flags"));}
        time.set(before);mode.set("NORMAL");assertEquals(200,h.read(browser,AdminConfigurationHttp.PATH).getStatus());assertEquals(audit,h.jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry",Long.class));assertEquals(activity,h.jdbc.queryForList("SELECT id,last_activity_at,idle_expires_at FROM identity.auth_session ORDER BY id"));
    }
    public void timeoutRecoveryAndConcurrentRevocationSerialize()throws Exception{
        var raw=source();var browser=h.login(h.admin);var config=new com.zaxxer.hikari.HikariConfig();config.setJdbcUrl(h.db.url());config.setUsername(h.db.runtime());config.setPassword(h.db.runtimePassword());config.setMaximumPoolSize(2);config.setMinimumIdle(0);config.setConnectionTimeout(500);config.setValidationTimeout(500);config.setPoolName("owned-d8-read-pool");
        try(var pool=new com.zaxxer.hikari.HikariDataSource(config)){
            var admission=new JdbcAdminAdmission(pool,h.requests,h.requests::currentRequestId,new AdminSessionPolicy(pool,true,"TEST"),h.clock);compose(admission,raw);assertEquals(200,h.read(browser,AdminConfigurationHttp.PATH).getStatus());
            try(var held=pool.getConnection()){long start=System.nanoTime();assertEquals(503,h.read(browser,AdminConfigurationHttp.PATH).getStatus());assertTrue(System.nanoTime()-start<Duration.ofSeconds(5).toNanos());assertTrue(held.isValid(1));}
            assertEquals(200,h.read(browser,AdminConfigurationHttp.PATH).getStatus());
        }
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);compose(h.admission,access->{var snapshot=raw.read(access);entered.countDown();try{if(!release.await(10,TimeUnit.SECONDS))throw new AssertionError("D8_SOURCE_WAIT_TIMEOUT");}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError("D8_INTERRUPTED");}return snapshot;});
        var executor=Executors.newFixedThreadPool(2);
        try{
            var read=executor.submit(()->h.read(browser,AdminConfigurationHttp.PATH).getStatus());assertTrue(entered.await(5,TimeUnit.SECONDS));
            var writerStarted=new CountDownLatch(1);var revoke=executor.submit(()->{writerStarted.countDown();var admins=h.onboarding().admins();return admins.revoke(new LocalAdminProvisioner.OfflineAdminRevoke(UUID.randomUUID(),h.admin,admins.status(h.admin).currentVersion(),"Synthetic D8 concurrent revoke"));});
            assertTrue(writerStarted.await(5,TimeUnit.SECONDS));assertThrows(TimeoutException.class,()->revoke.get(200,TimeUnit.MILLISECONDS));release.countDown();assertEquals(200,read.get(10,TimeUnit.SECONDS));revoke.get(10,TimeUnit.SECONDS);assertEquals(401,h.read(browser,AdminConfigurationHttp.PATH).getStatus());
        }finally{release.countDown();executor.shutdownNow();assertTrue(executor.awaitTermination(10,TimeUnit.SECONDS));}
    }
}
