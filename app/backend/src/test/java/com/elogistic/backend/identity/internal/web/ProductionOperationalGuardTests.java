package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.port.*;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Filter boundary units with mocked JWT/DB admission; real TLS/request/CSRF scope remains in use.
 * Genuine native HTTP/PG acceptance is separate from these namespace tests. */
final class ProductionOperationalGuardTests {
    private static final String ORIGIN="https://127.0.0.1:5173",TOKEN="scoped-unit-ops-bearer";
    private static final String SITE="10000000-0000-4000-8000-000000000001",TRIP="10000000-0000-4000-8000-000000000002";
    private static final String BASE="/api/v1/ops/sites/"+SITE;
    private static final class Fixture {
        final ProductionAccessTokens tokens=mock(ProductionAccessTokens.class);
        final IdentityBrowserState browser=mock(IdentityBrowserState.class);
        final OperationalStaffAdmission staff=mock(OperationalStaffAdmission.class);
        final ProductionStaffRequestAdmission requests=new ProductionStaffRequestAdmission(browser,ORIGIN,true);
        final UUID session=UUID.randomUUID();
        final ProductionOperationalGuard guard;
        Fixture(boolean available){this(available,()->false,()->false);}
        Fixture(boolean available,java.util.function.BooleanSupplier reattempt,java.util.function.BooleanSupplier handback){
            this(available,reattempt,handback,()->false);
        }
        Fixture(boolean available,java.util.function.BooleanSupplier reattempt,java.util.function.BooleanSupplier handback,
                java.util.function.BooleanSupplier returnHandover){
            this(available,reattempt,handback,returnHandover,false,"TEST");
        }
        Fixture(boolean available,java.util.function.BooleanSupplier reattempt,java.util.function.BooleanSupplier handback,
                java.util.function.BooleanSupplier returnHandover,boolean counter,String environment){
            SecurityContextHolder.clearContext();
            var now=Instant.now();when(tokens.verify(TOKEN)).thenReturn(new CurrentSessionAdmission.Context(session,UUID.randomUUID(),1,now,now.plusSeconds(300)));
            guard=new ProductionOperationalGuard(tokens,requests,staff,mock(ProductionAuthenticationHttp.class),mock(StaffInvitationActivation.class),browser,mock(IdentityRateLimiter.class),ORIGIN,environment,()->available,false,()->false,()->false,()->false,reattempt,handback,returnHandover,counter);
        }
        MockHttpServletRequest request(String method,String path){
            var r=new MockHttpServletRequest(method,path);r.setSecure(true);r.setScheme("https");r.addHeader("Authorization","Bearer "+TOKEN);
            if(!method.equals("GET")){r.addHeader("Origin",ORIGIN);r.addHeader("X-CSRF-Token","synthetic-challenge");r.setCookies(new Cookie("__Host-argopost.ops.csrf","synthetic-cookie"));}
            return r;
        }
    }
    @Test void pickupRevocationAndLookupRequireTestScopeAndBothDispatchFlags() throws Exception {
        var path=BASE+"/pickup-requests/"+TRIP+"/assignments/revoke";
        for (var endpoint:List.of(path,path+"/lookup")) {
            for (var mode:List.of("TEST","LOCAL")) for (int flags=0;flags<4;flags++) {
                var f=new Fixture(true);
                boolean assignment=(flags&1)!=0, replacement=(flags&2)!=0;
                var guard=new ProductionOperationalGuard(f.tokens,f.requests,f.staff,
                        mock(ProductionAuthenticationHttp.class),mock(StaffInvitationActivation.class),
                        f.browser,mock(IdentityRateLimiter.class),ORIGIN,mode,()->true,false,
                        ()->assignment,()->replacement,()->false);
                var chain=new MockFilterChain();
                var response=new MockHttpServletResponse();
                guard.doFilter(f.request("POST",endpoint),response,chain);
                if (mode.equals("TEST") && assignment && replacement) {
                    assertNotNull(chain.getRequest());
                    verify(f.browser).verify("synthetic-cookie","synthetic-challenge",f.session,false);
                    var query=f.request("POST",endpoint);
                    query.setQueryString("reason=ignored");
                    var denied=new MockHttpServletResponse();
                    guard.doFilter(query,denied,new MockFilterChain());
                    assertEquals(403,denied.getStatus());
                } else {
                    assertNull(chain.getRequest());
                    assertEquals(403,response.getStatus());
                }
            }
        }
    }
    @Test void counterRequiresExplicitTestAdmissionForExactlyEightPosts() throws Exception {
        String base=BASE+"/counter/"+TRIP+"/";
        assertThrows(IllegalArgumentException.class,()->new Fixture(true,()->false,()->false,()->false,true,"LOCAL"));
        for(String action:List.of("revision","quote","booking","payment","labels","scans","acceptance","receipt")){
            var f=new Fixture(true,()->false,()->false,()->false,true,"TEST");
            var chain=new MockFilterChain();
            f.guard.doFilter(f.request("POST",base+action),new MockHttpServletResponse(),chain);
            assertNotNull(chain.getRequest());
            verify(f.browser).verify("synthetic-cookie","synthetic-challenge",f.session,false);
            assertThrows(IdentityCommandFailure.class,f.requests::current);
            var off=new Fixture(true);
            var out=new MockHttpServletResponse();
            off.guard.doFilter(off.request("POST",base+action),out,new MockFilterChain());
            assertEquals(403,out.getStatus());
        }
        var on=new Fixture(true,()->false,()->false,()->false,true,"TEST");
        var query=on.request("POST",base+"receipt");
        query.setQueryString("key=unexpected");
        for(var req:List.of(query,on.request("GET",base+"labels"),on.request("POST",base+"refund"),
                on.request("POST",base+"receipt/"),on.request("POST",base+"payment/confirm"))){
            var out=new MockHttpServletResponse();
            on.guard.doFilter(req,out,new MockFilterChain());
            assertEquals(403,out.getStatus());
        }
        for(String missing:List.of("Origin","X-CSRF-Token","HTTPS")){
            var req=on.request("POST",base+"payment");
            if(missing.equals("HTTPS")){
                req.setScheme("http");
                req.setSecure(false);
                assertFalse(req.isSecure());
            }else req.removeHeader(missing);
            var chain=new MockFilterChain();
            on.guard.doFilter(req,new MockHttpServletResponse(),chain);
            assertNull(chain.getRequest(),missing);
        }
    }
    @Test void acceptedPlanningRoutesUseNativeAdmissionAndClearRequestAndSecurityContext()throws Exception{
        exceptionRoutesRequireTheirOwnSwitchAndRetainBrowserAdmission();
        returnRoutesKeepTheirOwnLiveTestSwitch();
        for(var route:List.of(new String[]{"GET",BASE+"/linehaul-incidents"},new String[]{"GET",BASE+"/linehaul-incidents/"+TRIP},new String[]{"GET",BASE+"/transfers"},new String[]{"GET",BASE+"/transfers/eligible-manifests"},
            new String[]{"GET",BASE+"/transfers/drivers"},new String[]{"GET",BASE+"/transfers/"+TRIP},
            new String[]{"GET",BASE+"/transfer-commands/"+TRIP},new String[]{"POST",BASE+"/transfers"},new String[]{"POST",BASE+"/transfers/"+TRIP+"/assignment"},
            new String[]{"GET",BASE+"/handovers"},new String[]{"GET",BASE+"/handover-commands/"+TRIP},new String[]{"GET",BASE+"/transfers/"+TRIP+"/handover"},
            new String[]{"POST",BASE+"/transfers/"+TRIP+"/handover/scans"},new String[]{"POST",BASE+"/transfers/"+TRIP+"/handover/confirmations"},
            new String[]{"GET",BASE+"/incoming-trips"},new String[]{"GET",BASE+"/receiving-commands/"+TRIP},
            new String[]{"GET",BASE+"/delivery-eligibility"},new String[]{"GET",BASE+"/delivery-eligibility/"+TRIP},
            new String[]{"GET",BASE+"/delivery-assignment-candidates"},
            new String[]{"GET",BASE+"/delivery-assignments"},new String[]{"GET",BASE+"/delivery-assignments/"+TRIP},
            new String[]{"GET",BASE+"/delivery-assignments/"+TRIP+"/release"},
            new String[]{"POST",BASE+"/delivery-assignments"},new String[]{"POST",BASE+"/delivery-assignments/"+TRIP+"/reassign"},
            new String[]{"POST",BASE+"/delivery-assignments/"+TRIP+"/revoke"},
            new String[]{"POST",BASE+"/delivery-assignments/"+TRIP+"/release/scans"},
            new String[]{"POST",BASE+"/delivery-assignments/"+TRIP+"/release/confirm"},
            new String[]{"GET",BASE+"/transfers/"+TRIP+"/receiving"},new String[]{"POST",BASE+"/transfers/"+TRIP+"/receiving/scans"},
            new String[]{"POST",BASE+"/transfers/"+TRIP+"/receiving/reconciliations"},new String[]{"POST",BASE+"/transfers/"+TRIP+"/receiving/confirmations"})){
            var f=new Fixture(true);var response=new MockHttpServletResponse();var calls=new java.util.concurrent.atomic.AtomicInteger();
            FilterChain chain=(request,output)->{calls.incrementAndGet();var nativeRequest=f.requests.current();assertEquals(TOKEN,nativeRequest.encodedAccess());
                assertEquals(nativeRequest,SecurityContextHolder.getContext().getAuthentication().getPrincipal());assertTrue(SecurityContextHolder.getContext().getAuthentication().isAuthenticated());
                verify(f.staff).execute(eq(TOKEN),eq(nativeRequest.requestId()),any());};
            f.guard.doFilter(f.request(route[0],route[1]),response,chain);assertEquals(1,calls.get(),Arrays.toString(route));assertEquals(200,response.getStatus());assertEquals("no-store",response.getHeader("Cache-Control"));
            if(route[0].equals("POST"))verify(f.browser).verify("synthetic-cookie","synthetic-challenge",f.session,false);else verifyNoInteractions(f.browser);
            assertThrows(IdentityCommandFailure.class,f.requests::current);assertNull(SecurityContextHolder.getContext().getAuthentication());
        }
    }
    private void exceptionRoutesRequireTheirOwnSwitchAndRetainBrowserAdmission()throws Exception{
        var reattempt=BASE+"/delivery-assignments/"+TRIP+"/reattempt";
        var routes=List.of(new String[]{"POST",reattempt},new String[]{"POST",reattempt+"/receipt"},
                new String[]{"GET",BASE+"/handbacks"},new String[]{"GET",BASE+"/handbacks/"+TRIP},
                new String[]{"POST",BASE+"/handbacks/scans"},new String[]{"POST",BASE+"/handbacks/confirm"},
                new String[]{"POST",BASE+"/handbacks/recovery"});
        for(var route:routes){
            boolean retry=route[1].contains("/reattempt");
            for(boolean ownSwitch:new boolean[]{false,true}){
                var enabled=new java.util.concurrent.atomic.AtomicBoolean(ownSwitch);
                var f=new Fixture(true,retry?enabled::get:()->true,retry?()->true:enabled::get);
                var r=f.request(route[0],route[1]);var response=new MockHttpServletResponse();
                var calls=new java.util.concurrent.atomic.AtomicInteger();
                f.guard.doFilter(r,response,(request,output)->{
                    calls.incrementAndGet();var admitted=f.requests.current();
                    assertEquals(TOKEN,admitted.encodedAccess());
                    assertEquals(admitted,SecurityContextHolder.getContext().getAuthentication().getPrincipal());
                    enabled.set(false);
                    assertThrows(IdentityCommandFailure.class,()->f.requests.authorize(admitted.requestId(),f.session));
                });
                assertEquals(ownSwitch?1:0,calls.get(),Arrays.toString(route));
                assertEquals(ownSwitch?200:403,response.getStatus(),Arrays.toString(route));
                if(!ownSwitch)verifyNoInteractions(f.staff);
                if(route[0].equals("POST"))verify(f.browser).verify("synthetic-cookie","synthetic-challenge",f.session,false);
                else verifyNoInteractions(f.browser);
                assertThrows(IdentityCommandFailure.class,f.requests::current);
                assertNull(SecurityContextHolder.getContext().getAuthentication());
            }
        }
        for(var route:List.of(new String[]{"GET",reattempt},new String[]{"DELETE",BASE+"/handbacks/"+TRIP},
                new String[]{"POST",BASE+"/handbacks/override"},new String[]{"POST",reattempt+"/override"},
                new String[]{"POST",BASE+"/delivery-assignments/unknown/reattempt"})){
            var f=new Fixture(true,()->true,()->true);var response=new MockHttpServletResponse();var chain=new MockFilterChain();
            f.guard.doFilter(f.request(route[0],route[1]),response,chain);
            assertEquals(403,response.getStatus());assertNull(chain.getRequest());verifyNoInteractions(f.staff);
        }
    }
    private void returnRoutesKeepTheirOwnLiveTestSwitch()throws Exception {
        for(String operation:List.of("current","complete","receipt","approval-current","approve","approval-receipt","planning/current","planning/command","planning/receipt"))for(boolean active:new boolean[]{false,true}) {
            var enabled=new java.util.concurrent.atomic.AtomicBoolean(active);
            var f=new Fixture(true,()->true,()->true,enabled::get);
            var response=new MockHttpServletResponse();var calls=new java.util.concurrent.atomic.AtomicInteger();
            var request=f.request("POST",BASE+"/returns/"+TRIP+"/"+operation);
            if(!operation.equals("current") && !operation.equals("approval-current"))request.addHeader("Idempotency-Key",UUID.randomUUID());
            f.guard.doFilter(request,response,(q,r)->{
                calls.incrementAndGet();var admitted=f.requests.current();
                assertEquals(TOKEN,admitted.encodedAccess());
                enabled.set(false);
                assertThrows(IdentityCommandFailure.class,()->f.requests.authorize(admitted.requestId(),f.session));
            });
            assertEquals(active?1:0,calls.get());assertEquals(active?200:403,response.getStatus());
            verify(f.browser).verify("synthetic-cookie","synthetic-challenge",f.session,false);
            assertThrows(IdentityCommandFailure.class,f.requests::current);assertNull(SecurityContextHolder.getContext().getAuthentication());
        }
        for(String path:List.of(BASE+"/returns/"+TRIP+"/override",BASE+"/returns/unknown/complete")) {
            var f=new Fixture(true,()->true,()->true,()->true);var response=new MockHttpServletResponse();var chain=new MockFilterChain();
            f.guard.doFilter(f.request("POST",path),response,chain);assertEquals(403,response.getStatus());assertNull(chain.getRequest());
        }
        var f=new Fixture(true,()->true,()->true,()->true);
        for(String verb:List.of("GET","PUT","DELETE")) {
            var response=new MockHttpServletResponse();var chain=new MockFilterChain();
            f.guard.doFilter(f.request(verb,BASE+"/returns/"+TRIP+"/current"),response,chain);
            assertEquals(403,response.getStatus());assertNull(chain.getRequest());
        }
        var request=f.request("POST",BASE+"/returns/"+TRIP+"/current");request.setQueryString("actorId="+SITE);
        var response=new MockHttpServletResponse();var chain=new MockFilterChain();f.guard.doFilter(request,response,chain);
        assertEquals(403,response.getStatus());assertNull(chain.getRequest());
    }
    @Test void unapprovedTransportOtherPortalAndUnsupportedVerbsCannotReachController()throws Exception{
        for(var route:List.of(new String[]{"POST",BASE+"/linehaul-incidents"},new String[]{"POST",BASE+"/linehaul-incidents/"+TRIP},new String[]{"PUT",BASE+"/linehaul-incidents/"+TRIP},new String[]{"DELETE",BASE+"/linehaul-incidents/"+TRIP},new String[]{"GET",BASE+"/linehaul-incidents/"+TRIP+"/acknowledge"},new String[]{"GET","/api/v1/courier/trips/"+TRIP+"/incidents"},new String[]{"POST",BASE+"/transfers/"+TRIP+"/handover"},new String[]{"POST",BASE+"/transfers/"+TRIP+"/depart"},
            new String[]{"POST",BASE+"/transfers/"+TRIP+"/arrival"},new String[]{"DELETE",BASE+"/transfers/"+TRIP},
            new String[]{"GET",BASE+"/transfers/drivers/"+TRIP},new String[]{"GET","/api/v1/courier/trips"},new String[]{"GET","/api/v1/admin/workforce"},
            new String[]{"POST",BASE+"/delivery-eligibility"},new String[]{"PATCH",BASE+"/delivery-eligibility/"+TRIP},
            new String[]{"GET",BASE+"/delivery-eligibility/"+TRIP+"/release"},new String[]{"GET",BASE+"/delivery-eligibility/unknown"},
            new String[]{"POST",BASE+"/delivery-assignment-candidates"},
            new String[]{"POST",BASE+"/delivery-assignments/"+TRIP},new String[]{"DELETE",BASE+"/delivery-assignments/"+TRIP},
            new String[]{"GET",BASE+"/delivery-assignments/"+TRIP+"/reassign"},
            new String[]{"POST",BASE+"/delivery-assignments/"+TRIP+"/release"},
            new String[]{"GET",BASE+"/delivery-assignments/"+TRIP+"/release/confirm"},
            new String[]{"POST",BASE+"/delivery-assignments/"+TRIP+"/release/override"})){
            var f=new Fixture(true);var response=new MockHttpServletResponse();var chain=new MockFilterChain();
            f.guard.doFilter(f.request(route[0],route[1]),response,chain);assertEquals(403,response.getStatus(),Arrays.toString(route));assertNull(chain.getRequest());verifyNoInteractions(f.staff);
            assertThrows(IdentityCommandFailure.class,f.requests::current);assertNull(SecurityContextHolder.getContext().getAuthentication());
        }
    }
    @Test void disabledMissingBearerAndRevokedNativeSessionRemainDenied()throws Exception{
        var disabled=new Fixture(false);var response=new MockHttpServletResponse();var chain=new MockFilterChain();disabled.guard.doFilter(disabled.request("GET",BASE+"/transfers"),response,chain);
        assertEquals(503,response.getStatus());assertNull(chain.getRequest());verifyNoInteractions(disabled.tokens,disabled.staff,disabled.browser);
        var missing=new Fixture(true);var r=missing.request("GET",BASE+"/transfers");r.removeHeader("Authorization");response=new MockHttpServletResponse();chain=new MockFilterChain();missing.guard.doFilter(r,response,chain);
        assertEquals(401,response.getStatus());assertNull(chain.getRequest());verifyNoInteractions(missing.tokens,missing.staff,missing.browser);
        var revoked=new Fixture(true);doThrow(new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID)).when(revoked.staff).execute(anyString(),any(UUID.class),any());
        response=new MockHttpServletResponse();chain=new MockFilterChain();revoked.guard.doFilter(revoked.request("GET",BASE+"/transfers"),response,chain);
        assertEquals(401,response.getStatus());assertNull(chain.getRequest());assertThrows(IdentityCommandFailure.class,revoked.requests::current);assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
