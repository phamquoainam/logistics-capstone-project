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
        Fixture(boolean available){ this(available, false); }
        Fixture(boolean available,boolean receiving){ this(available, receiving, () -> false); }
        Fixture(boolean available,boolean receiving,java.util.function.BooleanSupplier assignment){
            this(available, receiving, assignment, () -> false);
        }
        Fixture(boolean available,boolean receiving,java.util.function.BooleanSupplier assignment,
                java.util.function.BooleanSupplier reassignment){
            this(available, receiving, assignment, reassignment, () -> false);
        }
        Fixture(boolean available, boolean receiving, java.util.function.BooleanSupplier assignment,
                java.util.function.BooleanSupplier reassignment, java.util.function.BooleanSupplier cashier) {
            SecurityContextHolder.clearContext();
            var now=Instant.now();when(tokens.verify(TOKEN)).thenReturn(new CurrentSessionAdmission.Context(session,UUID.randomUUID(),1,now,now.plusSeconds(300)));
            guard=new ProductionOperationalGuard(tokens,requests,staff,mock(ProductionAuthenticationHttp.class),mock(StaffInvitationActivation.class),browser,mock(IdentityRateLimiter.class),ORIGIN,"TEST",()->available,receiving,assignment,reassignment,cashier);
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
    @Test void stationPickupOnlyAdmitsTheSixScopedRoutesWithStaffCsrf() throws Exception {
        String root = BASE + "/pickup-receiving", proof = root + "/" + TRIP;
        for (String[] route : List.of(new String[]{"GET",root},new String[]{"GET",proof},new String[]{"GET",proof+"/receipt"},
                new String[]{"POST",proof+"/scans"},new String[]{"POST",proof+"/confirm"},new String[]{"POST",proof+"/recovery"})) {
            var f = new Fixture(true,true);
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            f.guard.doFilter(f.request(route[0],route[1]),response,chain);
            assertNotNull(chain.getRequest());
            verify(f.staff).execute(eq(TOKEN),any(),any());
            if ("POST".equals(route[0])) verify(f.browser).verify("synthetic-cookie","synthetic-challenge",f.session,false);
            else verifyNoInteractions(f.browser);
            assertEquals("no-store",response.getHeader("Cache-Control"));
            assertNull(SecurityContextHolder.getContext().getAuthentication());
            assertThrows(IdentityCommandFailure.class,f.requests::current);
            rejected(new Fixture(true),route[0],route[1]);
        }
        for (String path : List.of(root, proof, proof+"/receipt", proof+"/cancel", root+"/invalid/scans", proof+"/confirm/extra"))
            rejected(new Fixture(true,true),"POST",path);
        rejected(new Fixture(true,true),"GET",proof+"/recovery");
        rejected(new Fixture(true,true),"DELETE",proof);
        var f = new Fixture(true,true);
        var missing = f.request("POST",proof+"/confirm");
        missing.removeHeader("X-CSRF-Token");
        var chain = new MockFilterChain();
        f.guard.doFilter(missing,new MockHttpServletResponse(),chain);
        assertNull(chain.getRequest());
        verifyNoInteractions(f.staff);
    }

    @Test void pickupAssignmentOnlyAdmitsPoolFirstAssignmentAndCommandLookup() throws Exception {
        String pool = BASE + "/pickup-requests";
        String base = pool + "/" + TRIP + "/assignments";
        String choices = pool + "/" + TRIP + "/couriers";
        String lookup = base + "/commands/" + UUID.randomUUID();
        for (var route : List.of(new String[]{"GET", pool}, new String[]{"GET", choices}, new String[]{"POST", base}, new String[]{"GET", lookup})) {
            var active = new java.util.concurrent.atomic.AtomicBoolean(true);
            var f = new Fixture(true, false, active::get);
            var chain = new MockFilterChain();
            var response = new MockHttpServletResponse();
            f.guard.doFilter(f.request(route[0], route[1]), response, chain);
            assertNotNull(chain.getRequest());
            verify(f.staff).execute(eq(TOKEN),any(),any());
            if ("POST".equals(route[0])) verify(f.browser).verify("synthetic-cookie","synthetic-challenge",f.session,false);
            else verifyNoInteractions(f.browser);
            assertEquals("no-store",response.getHeader("Cache-Control"));
            assertNull(SecurityContextHolder.getContext().getAuthentication());
            assertThrows(IdentityCommandFailure.class,f.requests::current);
            active.set(false);
            clearInvocations(f.staff);
            rejected(f, route[0], route[1]);
            rejected(new Fixture(true,true), route[0], route[1]);
        }
        for (var path : List.of(pool, choices, base + "/reassign", base + "/revoke", base + "/", lookup, base.replace(TRIP,"invalid"),
                base.replace(SITE, "invalid"), BASE + "/pickup-receiving/" + TRIP + "/confirm"))
            rejected(new Fixture(true,false,()->true), "POST", path);
        for (var path : List.of(choices + "/", choices + "/more", choices.replace(TRIP, "invalid"),
                choices.replace(SITE, "invalid"), pool + "/", pool + "/" + TRIP, pool.replace(SITE, "invalid"), pool + "-other", base, lookup + "/more", base + "/commands/not-a-key"))
            rejected(new Fixture(true,false,()->true), "GET", path);
        rejected(new Fixture(true,false,()->true), "DELETE", base);
        rejected(new Fixture(true,false,()->true), "PATCH", pool);
        var f = new Fixture(true,false,()->true);
        var missing = f.request("POST", base);
        missing.removeHeader("X-CSRF-Token");
        var chain = new MockFilterChain();
        f.guard.doFilter(missing,new MockHttpServletResponse(),chain);
        assertNull(chain.getRequest());
        verifyNoInteractions(f.staff);
    }

    @Test void pickupReplacementAndLookupRequireBothFlagsCurrentStaffCsrfAndExactPost() throws Exception {
        String base = BASE + "/pickup-requests/" + TRIP + "/assignments/reassign";
        for (String path : List.of(base, base + "/lookup")) {
            var enabled = new java.util.concurrent.atomic.AtomicBoolean(true);
            var f = new Fixture(true, false, () -> true, enabled::get);
            var chain = new MockFilterChain();
            var response = new MockHttpServletResponse();
            f.guard.doFilter(f.request("POST", path), response, chain);
            assertNotNull(chain.getRequest());
            verify(f.staff).execute(eq(TOKEN), any(), any());
            verify(f.browser).verify("synthetic-cookie", "synthetic-challenge", f.session, false);
            assertEquals("no-store", response.getHeader("Cache-Control"));
            assertNull(SecurityContextHolder.getContext().getAuthentication());
            assertThrows(IdentityCommandFailure.class, f.requests::current);
            clearInvocations(f.staff);
            enabled.set(false);
            rejected(f, "POST", path);
            rejected(new Fixture(true, true, () -> false, () -> true), "POST", path);
            enabled.set(true);
            for (String method : List.of("GET", "PATCH", "DELETE")) rejected(f, method, path);
            for (String invalid : List.of(path + "/", path + "/extra", path.replace(SITE, "bad"),
                    path.replace(TRIP, "bad"), path + "/commands/" + TRIP)) rejected(f, "POST", invalid);
            var query = f.request("POST", path);
            query.setQueryString("reason=invalid");
            var denied = new MockFilterChain();
            f.guard.doFilter(query, new MockHttpServletResponse(), denied);
            assertNull(denied.getRequest());
            for (String header : List.of("X-CSRF-Token", "Authorization")) {
                var missing = f.request("POST", path);
                missing.removeHeader(header);
                var blocked = new MockFilterChain();
                f.guard.doFilter(missing, new MockHttpServletResponse(), blocked);
                assertNull(blocked.getRequest());
            }
            verifyNoInteractions(f.staff);
        }
    }

    @Test void cashierAssignmentsOnlyAdmitTheFiveTestPostsAndRecheckKeyPathAndSwitch() throws Exception {
        String root = BASE + "/cashier-shifts/";
        for (var operation : List.of("candidates", "list", "history", "confirm", "receipt")) {
            String path = root + operation;
            rejected(new Fixture(true), "POST", path);
            var on = new java.util.concurrent.atomic.AtomicBoolean(true);
            var f = new Fixture(true, false, () -> false, () -> false, on::get);
            rejected(f, "GET", path);
            rejected(f, "POST", path + "/extra");
            rejected(f, "POST", path.replace(SITE, "invalid"));
            var http = f.request("POST", path);
            http.setContentType("application/json");
            if (operation.equals("confirm") || operation.equals("receipt")) http.addHeader("Idempotency-Key", TRIP);
            var response = new MockHttpServletResponse();
            var reached = new java.util.concurrent.atomic.AtomicBoolean();
            f.guard.doFilter(http, response, (req, res) -> {
                reached.set(true);
                var id = f.requests.current().requestId();
                f.requests.authorize(id, f.session);
                http.setRequestURI(path.replace(SITE, TRIP));
                assertThrows(IdentityCommandFailure.class, () -> f.requests.authorize(id, f.session));
                http.setRequestURI(path);
                on.set(false);
                assertThrows(IdentityCommandFailure.class, () -> f.requests.authorize(id, f.session));
                on.set(true);
                http.removeHeader("Idempotency-Key");
                http.addHeader("Idempotency-Key", SITE);
                assertThrows(IdentityCommandFailure.class, () -> f.requests.authorize(id, f.session));
            });
            assertTrue(reached.get());
            assertEquals(200, response.getStatus());
            assertEquals("no-store", response.getHeader("Cache-Control"));
            assertThrows(IdentityCommandFailure.class, f.requests::current);
            verify(f.browser, atLeastOnce()).verify("synthetic-cookie","synthetic-challenge",f.session,false);
        }
    }

    @Test void cashierAssignmentsRejectAmbiguousMetadataAndMissingBrowserProof() throws Exception {
        for (String error : List.of("unknown","query","read-key","missing","duplicate","invalid","zero","origin","tls","csrf")) {
            var f = new Fixture(true, false, () -> false, () -> false, () -> true);
            var http = f.request("POST", BASE + "/cashier-shifts/" + switch (error) {
                case "unknown" -> "delete";
                case "read-key" -> "history";
                default -> "confirm";
            });
            http.setContentType("application/json");
            if (!error.equals("missing")) http.addHeader("Idempotency-Key", switch (error) {
                case "invalid" -> "bad";
                case "zero" -> new UUID(0, 0).toString();
                default -> TRIP;
            });
            switch (error) {
                case "duplicate" -> http.addHeader("Idempotency-Key", TRIP);
                case "query" -> http.setQueryString("a=1");
                case "origin" -> http.removeHeader("Origin");
                case "tls" -> { http.setScheme("http"); http.setSecure(false); }
                case "csrf" -> doThrow(new IdentityCommandFailure(IdentityCommandFailure.Code.CSRF_REJECTED))
                        .when(f.browser).verify(any(),any(),any(),eq(false));
            }
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            f.guard.doFilter(http, response, chain);
            assertNull(chain.getRequest(), error);
            assertTrue(Set.of(400,401,403).contains(response.getStatus()), error);
            verifyNoInteractions(f.staff);
        }
    }

    private static void rejected(Fixture f,String method,String path) throws Exception {
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        f.guard.doFilter(f.request(method,path),response,chain);
        assertEquals(403,response.getStatus());
        assertNull(chain.getRequest());
        verifyNoInteractions(f.staff);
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
