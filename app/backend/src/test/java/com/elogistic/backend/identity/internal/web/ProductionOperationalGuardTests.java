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
        Fixture(boolean available){
            SecurityContextHolder.clearContext();
            var now=Instant.now();when(tokens.verify(TOKEN)).thenReturn(new CurrentSessionAdmission.Context(session,UUID.randomUUID(),1,now,now.plusSeconds(300)));
            guard=new ProductionOperationalGuard(tokens,requests,staff,mock(ProductionAuthenticationHttp.class),mock(StaffInvitationActivation.class),browser,mock(IdentityRateLimiter.class),ORIGIN,"TEST",()->available);
        }
        MockHttpServletRequest request(String method,String path){
            var r=new MockHttpServletRequest(method,path);r.setSecure(true);r.setScheme("https");r.addHeader("Authorization","Bearer "+TOKEN);
            if(!method.equals("GET")){r.addHeader("Origin",ORIGIN);r.addHeader("X-CSRF-Token","synthetic-challenge");r.setCookies(new Cookie("__Host-argopost.ops.csrf","synthetic-cookie"));}
            return r;
        }
    }
    @Test void acceptedPlanningRoutesUseNativeAdmissionAndClearRequestAndSecurityContext()throws Exception{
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
    private static void checkReattemptRoutes() throws Exception {
        var path = BASE + "/delivery-assignments/" + TRIP + "/reattempt";
        for (var mode : List.of("TEST", "LOCAL")) {
            var f = new Fixture(true);
            var enabled = new java.util.concurrent.atomic.AtomicBoolean();
            var guard = new ProductionOperationalGuard(f.tokens, f.requests, f.staff,
                    mock(ProductionAuthenticationHttp.class), mock(StaffInvitationActivation.class), f.browser,
                    mock(IdentityRateLimiter.class), ORIGIN, mode, () -> true, () -> false, enabled::get);
            for (boolean on : List.of(false, true, false)) {
                enabled.set(on);
                for (var route : List.of(path, path + "/receipt", path + "/", path + "/receipt/confirm",
                        path.replace(TRIP, "unknown"), BASE + "/handbacks/confirm")) {
                    for (var method : List.of("POST", "GET")) {
                        boolean accepted = on && mode.equals("TEST") && method.equals("POST")
                                && (route.equals(path) || route.equals(path + "/receipt"));
                        var chain = new MockFilterChain();
                        var response = new MockHttpServletResponse();
                        guard.doFilter(f.request(method, route), response, chain);
                        assertEquals(accepted ? 200 : 403, response.getStatus(), method + route);
                        assertEquals(accepted, chain.getRequest() != null);
                        assertThrows(IdentityCommandFailure.class, f.requests::current);
                        assertNull(SecurityContextHolder.getContext().getAuthentication());
                    }
                }
                if (on && mode.equals("TEST")) {
                    for (String header : List.of("Origin", "X-CSRF-Token")) {
                        var request = f.request("POST", path);
                        request.removeHeader(header);
                        var chain = new MockFilterChain();
                        var response = new MockHttpServletResponse();
                        guard.doFilter(request, response, chain);
                        assertEquals(header.equals("Origin") ? 401 : 403, response.getStatus());
                        assertNull(chain.getRequest());
                    }
                }
            }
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

    @Test void handbackRequiresTestFlagForQueueScanAndRecovery() throws Exception {
        checkReattemptRoutes();

        var flag = new java.util.concurrent.atomic.AtomicBoolean(false);
        var f = new Fixture(true);
        var path = BASE + "/handbacks";
        for (String mode : List.of("TEST", "LOCAL")) {
            var guard = new ProductionOperationalGuard(f.tokens, f.requests, f.staff,
                    mock(ProductionAuthenticationHttp.class), mock(StaffInvitationActivation.class), f.browser,
                    mock(IdentityRateLimiter.class), ORIGIN, mode, () -> true, flag::get);
            for (boolean enabled : List.of(false, true, false)) {
                flag.set(enabled);
                for (var route : List.of(new String[]{"GET", path}, new String[]{"GET", path + "/" + TRIP},
                        new String[]{"POST", path + "/recovery"}, new String[]{"GET", path + "/recovery"},
                        new String[]{"POST", path + "/scans"}, new String[]{"POST", path + "/confirm"},
                        new String[]{"POST", path}, new String[]{"GET", path + "/" + TRIP + "/scans"},
                        new String[]{"GET", path + "/unknown"}, new String[]{"GET", path + "/"},
                        new String[]{"POST", path + "/" + TRIP + "/confirm"})) {
                    var chain = new MockFilterChain();
                    var response = new MockHttpServletResponse();
                    guard.doFilter(f.request(route[0], route[1]), response, chain);
                    boolean accepted = enabled && mode.equals("TEST")
                            && (route[0].equals("GET") && (route[1].equals(path) || route[1].equals(path + "/" + TRIP))
                                || route[0].equals("POST") && (route[1].equals(path + "/recovery") || route[1].equals(path + "/scans")
                                        || route[1].equals(path + "/confirm")));
                    assertEquals(accepted, chain.getRequest() != null, Arrays.toString(route));
                    assertEquals(accepted ? 200 : 403, response.getStatus());
                    assertEquals("no-store", response.getHeader("Cache-Control"));
                    assertThrows(IdentityCommandFailure.class, f.requests::current);
                    assertNull(SecurityContextHolder.getContext().getAuthentication());
                }
            }
        }
        var response = new MockHttpServletResponse();
        f.guard.doFilter(f.request("POST", path + "/recovery"), response, new MockFilterChain());
        assertEquals(403, response.getStatus());
        var protectedGuard = new ProductionOperationalGuard(f.tokens, f.requests, f.staff,
                mock(ProductionAuthenticationHttp.class), mock(StaffInvitationActivation.class), f.browser,
                mock(IdentityRateLimiter.class), ORIGIN, "TEST", () -> true, () -> true);
        for (var missing : List.of("Origin", "X-CSRF-Token")) {
            var request = f.request("POST", path + "/recovery");
            request.removeHeader(missing);
            var denied = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            protectedGuard.doFilter(request, denied, chain);
            assertNull(chain.getRequest());
            assertEquals(missing.equals("Origin") ? 401 : 403, denied.getStatus());
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        }
        response = new MockHttpServletResponse();
        f.guard.doFilter(f.request("GET", path), response, new MockFilterChain());
        assertEquals(403, response.getStatus());
    }
}
