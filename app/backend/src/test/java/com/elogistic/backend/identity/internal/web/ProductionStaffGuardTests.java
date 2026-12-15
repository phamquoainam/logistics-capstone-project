package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.identity.internal.infrastructure.JdbcStaffInvitationActivation;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductionStaffGuardTests {
    private static final String ORIGIN="https://127.0.0.1:5173";
    @Test void disabledBoundaryFailsClosedBeforeAuthenticationOrController()throws Exception {
        var chain=new MockFilterChain();var response=new MockHttpServletResponse();
        ProductionStaffGuard.disabled().doFilter(request("GET","/api/v1/staff-auth/csrf"),response,chain);
        assertEquals(503,response.getStatus());assertTrue(response.getContentAsString().contains("STAFF_UNAVAILABLE"));
        assertEquals("no-store",response.getHeader("Cache-Control"));assertNull(chain.getRequest());
    }
    @Test void invitationAcceptRequiresTlsOriginStaffCsrfExactBodyAndRequestKey()throws Exception {
        var browser=mock(IdentityBrowserState.class);var activation=mock(JdbcStaffInvitationActivation.class);
        var limiter=mock(IdentityRateLimiter.class);var admission=mock(StaffAdmission.class);
        var requests=new ProductionStaffRequestAdmission(browser,ORIGIN);
        var guard=new ProductionStaffGuard(mock(ProductionAccessTokens.class),requests,admission,
            mock(ProductionAuthenticationHttp.class),activation,browser,limiter,ORIGIN,"TEST",()->true);
        var request=request("POST","/api/v1/staff-auth/invitations/accept");
        UUID proof=UUID.randomUUID(),key=UUID.randomUUID();
        request.addHeader("Origin",ORIGIN);request.addHeader("X-CSRF-Token","test-challenge");
        request.addHeader("Idempotency-Key",key.toString());request.setContentType("application/json");
        request.setContent(("{\"proofId\":\""+proof+"\",\"token\":\""+"a".repeat(43)+"\",\"password\":\"SyntheticPassword!9\"}").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var response=new MockHttpServletResponse();guard.doFilter(request,response,new MockFilterChain());
        assertEquals(204,response.getStatus());verify(browser).verify(null,"test-challenge",null,true);
        verify(activation).accept(eq(proof),any(byte[].class),eq("SyntheticPassword!9"),eq(key),any(UUID.class));
        assertFalse(response.getContentAsString().contains("SyntheticPassword"));
        reset(activation);
        var insecure=request("POST","/api/v1/staff-auth/invitations/accept");insecure.setSecure(false);
        response=new MockHttpServletResponse();guard.doFilter(insecure,response,new MockFilterChain());
        assertEquals(403,response.getStatus());verifyNoInteractions(activation);
        var query=request("POST","/api/v1/staff-auth/invitations/accept");query.addParameter("token","secret");query.addHeader("Origin",ORIGIN);
        response=new MockHttpServletResponse();guard.doFilter(query,response,new MockFilterChain());
        assertEquals(400,response.getStatus());verifyNoInteractions(activation);
    }
    @Test void runtimeEnvironmentFailureDoesNotIssueCsrfOrReadTokens()throws Exception {
        var auth=mock(ProductionAuthenticationHttp.class);var tokens=mock(ProductionAccessTokens.class);
        var browser=mock(IdentityBrowserState.class);
        var guard=new ProductionStaffGuard(tokens,new ProductionStaffRequestAdmission(browser,ORIGIN),mock(StaffAdmission.class),auth,
            mock(JdbcStaffInvitationActivation.class),browser,mock(IdentityRateLimiter.class),ORIGIN,"TEST",()->false);
        var response=new MockHttpServletResponse();guard.doFilter(request("GET","/api/v1/staff-auth/csrf"),response,new MockFilterChain());
        assertEquals(503,response.getStatus());verifyNoInteractions(auth,tokens,browser);
    }
    @Test void personalCommandReceiptRecoveryAdmitsOnlyClosedGetOperations()throws Exception {
        String key="10000000-0000-4000-8000-000000000001",base="/api/v1/support-operations/receipts/";
        for(String operation:List.of("ASSIGN","TRANSITION")){
            String path=base+operation+"/"+key;assertTrue(ProductionStaffGuard.personalOperation("GET",path));
            for(String method:List.of("POST","PUT","PATCH","DELETE","HEAD","OPTIONS"))assertFalse(ProductionStaffGuard.personalOperation(method,path));
            var response=new MockHttpServletResponse();var chain=new MockFilterChain();
            ProductionStaffGuard.disabled().doFilter(request("GET",path),response,chain);
            assertEquals(503,response.getStatus());assertEquals("no-store",response.getHeader("Cache-Control"));assertNull(chain.getRequest());
        }
        for(String path:List.of(base+"REPLY/"+key,base+"CARRIER_ASSIGN/"+key,base+"assign/"+key,base+"ASSIGN/"+key+"/extra",base+"ASSIGN/not-a-key","/api/v1/customer/support/receipts/ASSIGN/"+key))assertFalse(ProductionStaffGuard.personalOperation("GET",path));
        // Actual Spring FilterChainProxy with the owning production configuration:
        // both paths must hit the existing disabled SUPPORT guard before any handler.
        try(var context=new org.springframework.web.context.support.AnnotationConfigWebApplicationContext()){
            context.setServletContext(new MockServletContext());context.getEnvironment().setActiveProfiles("customer");
            context.register(ReceiptBoundaryConfiguration.class,com.elogistic.backend.identity.internal.ProductionStaffWebConfiguration.class);context.refresh();
            var filters=context.getBean(org.springframework.security.web.FilterChainProxy.class);
            for(String operation:List.of("ASSIGN","TRANSITION")){
                String path=base+operation+"/"+key;var input=request("GET",path);input.setServletPath(path);
                var response=new MockHttpServletResponse();var controller=new MockFilterChain();filters.doFilter(input,response,controller);
                assertEquals(503,response.getStatus());assertTrue(response.getContentAsString().contains("STAFF_UNAVAILABLE"));assertEquals("no-store",response.getHeader("Cache-Control"));assertNull(controller.getRequest());
            }
        }
    }
    @org.springframework.context.annotation.Configuration(proxyBeanMethods=false)
    @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
    static class ReceiptBoundaryConfiguration {
        @org.springframework.context.annotation.Bean com.elogistic.backend.identity.internal.ProductionStaffComposition.Services receiptBoundaryServices(){
            return new com.elogistic.backend.identity.internal.ProductionStaffComposition.Services(mock(StaffAdmission.class),mock(StaffRequestContext.class),ProductionStaffGuard.disabled(),null);
        }
    }
    private static MockHttpServletRequest request(String method,String path){var r=new MockHttpServletRequest(method,path);r.setSecure(true);r.setRemoteAddr("127.0.0.1");return r;}
}
