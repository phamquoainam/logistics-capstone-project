package com.elogistic.backend.identity.internal.infrastructure;

import java.nio.file.Files;
import java.nio.file.Path;
import com.elogistic.backend.identity.internal.web.*;
import com.elogistic.backend.identity.internal.application.port.IdentityRateLimiter;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Explicit callback fixtures; these do not attest installed Native or IAM. */
class CourierNativeIdentityControlTests {
    @org.junit.jupiter.api.io.TempDir Path dir;

    @Test void refreshCountsOnlyExactPostsAndDistinguishesIncompleteAndDenied()throws Exception{
        var log = (ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(CourierNativeAuthOnlyHttpsHost.REFRESH_LOG);
        var old = log.getLevel();
        var encoder = new ch.qos.logback.classic.encoder.PatternLayoutEncoder();
        encoder.setContext(log.getLoggerContext());
        encoder.setPattern(CourierNativeAuthOnlyHttpsHost.CONSOLE_PATTERN);
        encoder.start();
        var events = new ch.qos.logback.core.FileAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        events.setContext(log.getLoggerContext());
        events.setEncoder(encoder);
        var file = dir.resolve("counts.log");
        String prefix = "TRACE " + log.getName() + " ";
        events.setFile(file.toString());
        var replies = new AtomicInteger();
        events.start();
        log.addAppender(events);
        log.setLevel(ch.qos.logback.classic.Level.TRACE);
        try {
            var auth = mock(ProductionCourierAuthenticationHttp.class);
            when(auth.matches(any())).thenCallRealMethod();
            doAnswer(call -> {
                MockHttpServletRequest request = call.getArgument(0);
                if (request.getRequestURI().endsWith("/refresh") && replies.getAndIncrement() == 0) {
                    assertEquals(new CourierNativeAuthOnlyHttpsHost.RefreshCounts(1,0,0), CourierNativeAuthOnlyHttpsHost.readCounts(file));
                    throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
                }
                return null;
            }).when(auth).handle(any(),any(),any());
            var guard = new ProductionCourierGuard(mock(ProductionAccessTokens.class),
                new ProductionCourierRequestAdmission(mock(IdentityRateLimiter.class)),mock(CourierAdmission.class),auth,()->true);
            assertEquals(new CourierNativeAuthOnlyHttpsHost.RefreshCounts(0,0,0), CourierNativeAuthOnlyHttpsHost.readCounts(file));
            for (String target : List.of("GET me", "POST logout", "POST refresh", "GET refresh", "POST refresh")) {
                String[] parts = target.split(" ");
                var request = new MockHttpServletRequest(parts[0],"/api/v1/courier-auth/" + parts[1]);
                request.setSecure(true);
                var response = new MockHttpServletResponse();
                guard.doFilter(request,response,(q,r)->fail("Not an application route"));
                if ("POST refresh".equals(target)) assertEquals(replies.get()==1 ? 401 : 200, response.getStatus());
            }
            assertEquals(new CourierNativeAuthOnlyHttpsHost.RefreshCounts(2,1,2),CourierNativeAuthOnlyHttpsHost.readCounts(file));
            var codes = Files.readAllLines(file).stream().map(line -> line.substring(prefix.length())).toList();
            assertEquals(List.of("READY","START","UNAUTHORIZED","START","FINISH"),codes);
        } finally {
            log.setLevel(old);
            log.detachAppender(events);
            events.stop();
            encoder.stop();
        }
        for (String input : List.of("WARN ignored\n", prefix+"READY\n"+prefix+"FINISH\n",
                prefix+"READY\n"+prefix+"START", prefix+"READY\n"+prefix+"READY\n")) {
            Files.writeString(file,input);
            assertThrows(IllegalStateException.class,()->CourierNativeAuthOnlyHttpsHost.readCounts(file));
        }
    }
    private final UUID driver=UUID.randomUUID(),grant=UUID.randomUUID(),site=UUID.randomUUID(),session=UUID.randomUUID(),operation=UUID.randomUUID();
    private CourierNativeIdentityControl.Snapshot sample(boolean revoked){
        Instant now=Instant.now();var g=new CourierNativeIdentityControl.Grant(grant,site,"LINEHAUL_INCIDENT_REPORT",revoked?"REVOKED":"ACTIVE",revoked?2:1,now.minusSeconds(1),now.plusSeconds(60));
        var s=new CourierNativeIdentityControl.Session(session,3,now.minusSeconds(1),now.plusSeconds(60),now.plusSeconds(30),revoked?now:null);
        return new CourierNativeIdentityControl.Snapshot(now,driver,revoked?5:4,revoked?4:3,"ACTIVE","COURIER","ACTIVE","TEST",true,true,List.of(g),List.of(s),List.of(),revoked?operation:null);
    }
    @Test void foreignThreadClosedAndExpiredControlsCannotReadCredentialsOrMutate()throws Exception{
        var calls=new AtomicInteger();CourierNativeIdentityControl.Reader r=()->{calls.incrementAndGet();return sample(false);};
        var control=new CourierNativeIdentityControl(driver,grant,Instant.now().plusSeconds(30),r,()->{calls.incrementAndGet();return null;},()->{calls.incrementAndGet();return operation;});
        var executor=Executors.newSingleThreadExecutor();try{assertEquals("NATIVE_IDENTITY_CONTROL_CLOSED",executor.submit(()->assertThrows(IllegalStateException.class,control::snapshot).getMessage()).get(5,TimeUnit.SECONDS));}finally{executor.shutdownNow();}
        control.close();assertThrows(IllegalStateException.class,control::customer);assertThrows(IllegalStateException.class,control::revoke);assertEquals(0,calls.get());
        try(var expired=new CourierNativeIdentityControl(driver,grant,Instant.now().minusSeconds(1),r,()->null,()->operation)){assertThrows(IllegalStateException.class,expired::snapshot);assertThrows(IllegalStateException.class,expired::revoke);}assertEquals(0,calls.get());
    }
    @Test void unavailableOrWrongPrincipalAndNoOpenNativeSessionNeverCauseARevocation()throws Exception{
        var writes=new AtomicInteger();var before=sample(false);
        var noSession=new CourierNativeIdentityControl.Snapshot(before.observedAt(),driver,4,3,"ACTIVE","COURIER","ACTIVE","TEST",true,true,before.grants(),List.of(),List.of(),null);
        try(var control=new CourierNativeIdentityControl(driver,grant,Instant.now().plusSeconds(30),()->noSession,()->new CourierNativeIdentityControl.CustomerInput(driver,new CourierNativeHttpsHost.Credentials("fixture","private")),()->{writes.incrementAndGet();return operation;})){
            assertEquals("OPEN_NATIVE_SESSION_REQUIRED",assertThrows(IllegalStateException.class,control::revoke).getMessage());assertEquals("CUSTOMER_CONTROL_UNAVAILABLE",assertThrows(IllegalStateException.class,control::customer).getMessage());
        }
        try(var missing=new CourierNativeIdentityControl(driver,grant,Instant.now().plusSeconds(30),()->null,()->null,()->{writes.incrementAndGet();return operation;})){assertEquals("NATIVE_IDENTITY_SOURCE_UNAVAILABLE",assertThrows(IllegalStateException.class,missing::snapshot).getMessage());}assertEquals(0,writes.get());
    }
}
