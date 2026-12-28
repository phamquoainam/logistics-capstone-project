package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.IdentityCurrentSessionCommands;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Bearer-only production revision. No cookie/query/Demo principal authentication or forwarded-header trust. */
public final class ProductionReadGuard extends OncePerRequestFilter {
    private ProductionWorkforceHttp workforce;
    public ProductionReadGuard workforce(ProductionWorkforceHttp value){workforce=Objects.requireNonNull(value);return this;}
    private ProductionIamOperationsHttp iamOperations;
    public ProductionReadGuard iamOperations(ProductionIamOperationsHttp value){iamOperations=Objects.requireNonNull(value);return this;}
    private final ProductionAccessTokens tokens;
    private final ProductionAccessAdmission admission;
    private final IdentityCurrentSessionCommands sessions;
    private final String origin;
    private ProductionAuthenticationHttp authentication;
    private ProductionSecurityEventsHttp securityEvents;
    public ProductionReadGuard securityEvents(ProductionSecurityEventsHttp value){securityEvents=Objects.requireNonNull(value);return this;}
    private ProductionStaffDirectoryHttp staffDirectory;
    public ProductionReadGuard staffDirectory(ProductionStaffDirectoryHttp value){staffDirectory=Objects.requireNonNull(value);return this;}
    private ProductionAdminInvitationHttp invitations=ProductionAdminInvitationHttp.disabled();
    private ProductionIamInvitationHttp iamInvitations=ProductionIamInvitationHttp.disabled();
    public ProductionReadGuard iamInvitations(ProductionIamInvitationHttp value){iamInvitations=Objects.requireNonNull(value);return this;}
    public ProductionReadGuard invitations(ProductionAdminInvitationHttp invitations){this.invitations=Objects.requireNonNull(invitations);return this;}
    public ProductionReadGuard browser(ProductionAuthenticationHttp authentication){this.authentication=Objects.requireNonNull(authentication);return this;}
    public ProductionReadGuard(ProductionAccessTokens tokens,ProductionAccessAdmission admission,IdentityCurrentSessionCommands sessions,String origin) {
        this.tokens=Objects.requireNonNull(tokens);this.admission=Objects.requireNonNull(admission);this.sessions=Objects.requireNonNull(sessions);
        try {var uri=java.net.URI.create(origin);if(!"https".equals(uri.getScheme()) || uri.getHost()==null || uri.getRawUserInfo()!=null
                || uri.getRawQuery()!=null || uri.getRawFragment()!=null || !(uri.getRawPath()==null || uri.getRawPath().isEmpty()))throw new IllegalArgumentException();}
        catch(Exception invalid){throw new IllegalArgumentException("IDENTITY_ORIGIN_CONFIGURATION_INVALID");}
        this.origin=origin;
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
        UUID requestId=UUID.randomUUID();response.setHeader("Cache-Control","no-store");response.setHeader("X-Request-Id",requestId.toString());
        response.setHeader("X-Content-Type-Options","nosniff");response.setHeader("Referrer-Policy","no-referrer");
        if(invitations.matches(request)){invitations.handle(request,response,requestId);return;}
        if(iamInvitations.activation(request)){iamInvitations.handleActivation(request,response,requestId);return;}
        if(authentication!=null && authentication.matches(request)){authentication.handle(request,response);return;}
        try {
            if(!request.isSecure() || !(allowedMethod(request)||iamInvitations.administration(request)||(workforce!=null&&workforce.mutation(request)))){deny(response,401,"SESSION_INVALID");return;}
            var origins=Collections.list(request.getHeaders("Origin"));
            if(origins.size()>1 || (!origins.isEmpty() && !origin.equals(origins.getFirst())) || ((governanceWrite(request)||networkWrite(request)||(workforce!=null&&workforce.mutation(request)))&&origins.isEmpty())){deny(response,401,"SESSION_INVALID");return;}
            var headers=Collections.list(request.getHeaders("Authorization"));
            if(headers.size()!=1 || !headers.getFirst().regionMatches(true,0,"Bearer ",0,7) || request.getParameter("access_token")!=null){deny(response,401,"SESSION_INVALID");return;}
            var verified=tokens.verify(headers.getFirst().substring(7));
            try(var scope=admission.enter(requestId,verified)) {
                sessions.getIdentityMe(requestId); // current persisted authority before Spring/controller admission
                if(workforce!=null&&workforce.matches(request)){workforce.handle(request,response,requestId);return;}
                if(iamOperations!=null&&iamOperations.matches(request)){iamOperations.handle(request,response,requestId);return;}
                if(securityEvents!=null&&securityEvents.matches(request)){securityEvents.handle(request,response,requestId);return;}
                if(staffDirectory!=null&&staffDirectory.matches(request)){staffDirectory.handle(request,response,requestId);return;}
                if(iamInvitations.administration(request)){iamInvitations.handleAdministration(request,response,requestId);return;}
                var context=SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(verified,"",List.of()));SecurityContextHolder.setContext(context);
                chain.doFilter(request,response);
            } finally {SecurityContextHolder.clearContext();}
        } catch(com.elogistic.backend.identity.api.IdentityCommandFailure rejected) {if(!response.isCommitted())deny(response,401,"SESSION_INVALID");}
        catch(org.springframework.dao.DataAccessException unavailable){if(!response.isCommitted())deny(response,503,"SERVICE_UNAVAILABLE");}
        catch(RuntimeException rejected){if(!response.isCommitted())deny(response,401,"SESSION_INVALID");}
        catch(Exception rejected){throw new ServletException("IDENTITY_REQUEST_FAILED");}
    }
    private static boolean allowedMethod(HttpServletRequest request) {
        if("GET".equals(request.getMethod()))return true;
        String path=request.getRequestURI().substring(request.getContextPath().length());
        return ("PUT".equals(request.getMethod()) && path.matches("/api/v1/admin/users/[0-9a-fA-F-]{36}/grants"))
            || ("POST".equals(request.getMethod()) && path.matches("/api/v1/admin/users/[0-9a-fA-F-]{36}/(disable|reactivate)")) || governanceWrite(request) || networkWrite(request);
    }
    private static boolean networkWrite(HttpServletRequest request){
        String path=request.getRequestURI().substring(request.getContextPath().length());
        return "POST".equals(request.getMethod())&&(path.matches("/api/v1/admin/carrier-sites/[0-9a-f-]{36}/pickup-calendar")
            ||path.equals("/api/v1/admin/carrier-sites")||path.equals("/api/v1/admin/carrier-links")||path.matches("/api/v1/admin/carrier-(sites|links)/[0-9a-f-]{36}/versions")||path.equals("/api/v1/admin/network-coverage")||path.matches("/api/v1/admin/network-coverage/[0-9a-f-]{36}/publish"));
    }
    private static boolean governanceWrite(HttpServletRequest request){
        String path=request.getRequestURI().substring(request.getContextPath().length());
        // Exact approved M2-R01 routes inherit the existing bearer + same-Origin
        // boundary. This dispatch allowlist issues no Identity or Merchant permission.
        return "POST".equals(request.getMethod())&&(path.equals("/api/v1/admin/governance-reauthentications")
            ||path.matches("/api/v1/admin/merchant-(applications|organizations)/search")
            ||path.matches("/api/v1/admin/merchant-applications/[0-9a-f-]{36}/(review-assignment|review|request-information|rejection|approval|revision-comparisons|review-comments|comment-disclosures)")
            ||path.matches("/api/v1/admin/merchant-organizations/[0-9a-f-]{36}/(suspension|reinstatement|profile-disclosures|membership-disclosures)")
            ||path.matches("/api/v1/admin/merchant-organizations/[0-9a-f-]{36}/governance-cases")
            ||path.matches("/api/v1/admin/merchant-organizations/[0-9a-f-]{36}/governance-cases/[0-9a-f-]{36}/(assignment|review|request-information|resubmission|submission|cancellation|disclosures)"));
    }
    public static void deny(HttpServletResponse response,int status,String code) throws IOException {
        response.setStatus(status);response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":\""+code+"\",\"message\":\"Request rejected.\",\"requestId\":\""+response.getHeader("X-Request-Id")+"\"}");
    }
}
