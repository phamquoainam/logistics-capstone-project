package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.internal.application.port.IdentityRateLimiter;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Deny-only unless explicitly enabled. Cookie/browser context never enters native auth. */
public final class ProductionCourierGuard extends OncePerRequestFilter {
    // Only fixed lifecycle events. Never record request data, session IDs or credentials.
    private static final org.slf4j.Logger REFRESH = org.slf4j.LoggerFactory.getLogger("com.elogistic.backend.identity.courier.refresh");
    private final ProductionAccessTokens tokens;
    private final ProductionCourierRequestAdmission requests;
    private final CourierAdmission admission;
    private final ProductionCourierAuthenticationHttp authentication;
    private final BooleanSupplier available;
    private ProductionCourierGuard(){tokens=null;requests=null;admission=null;authentication=null;available=()->false;}
    public static ProductionCourierGuard disabled(){return new ProductionCourierGuard();}
    public ProductionCourierGuard(ProductionAccessTokens tokens,ProductionCourierRequestAdmission requests,CourierAdmission admission,ProductionCourierAuthenticationHttp authentication,BooleanSupplier available) {
        this.tokens = Objects.requireNonNull(tokens);
        this.requests = Objects.requireNonNull(requests);
        this.admission = Objects.requireNonNull(admission);
        this.authentication = Objects.requireNonNull(authentication);
        this.available = Objects.requireNonNull(available);
        REFRESH.trace("READY");
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException{
        boolean refresh = REFRESH.isTraceEnabled() && "POST".equals(request.getMethod())
            && (request.getContextPath() + "/api/v1/courier-auth/refresh").equals(request.getRequestURI());
        if (refresh) REFRESH.trace("START");
        UUID id=UUID.randomUUID();response.setHeader("X-Request-Id",id.toString());response.setHeader("Cache-Control","no-store");response.setHeader("X-Content-Type-Options","nosniff");response.setHeader("Referrer-Policy","no-referrer");
        try{
            if(!available.getAsBoolean()){ProductionCourierAuthenticationHttp.deny(response,503,"SERVICE_UNAVAILABLE");return;}
            String path=ProductionCourierAuthenticationHttp.path(request);boolean auth=path.startsWith("/api/v1/courier-auth/")&&!path.equals("/api/v1/courier-auth/me");
            if(!ProductionCourierRequestAdmission.transport(request,auth)){ProductionCourierAuthenticationHttp.deny(response,403,"NATIVE_TRANSPORT_REQUIRED");return;}
            if(authentication.matches(request)){
                try(var ignored=requests.enter(id,request,null,null)){authentication.handle(request,response,id);}return;
            }
            if(auth){ProductionCourierAuthenticationHttp.deny(response,404,"RESOURCE_NOT_FOUND");return;}
            var headers=Collections.list(request.getHeaders("Authorization"));
            if(headers.size()!=1||!headers.getFirst().regionMatches(true,0,"Bearer ",0,7))throw invalid();
            String encoded=headers.getFirst().substring(7);var claim=tokens.verify(encoded);
            try(var ignored=requests.enter(id,request,encoded,claim.sessionId())){
                requests.authorize(id,claim.sessionId());
                if(path.equals("/api/v1/courier-auth/me")){
                    if(!request.getMethod().equals("GET")||!request.getParameterMap().isEmpty()||request.getInputStream().read()!=-1){ProductionCourierAuthenticationHttp.deny(response,400,"VALIDATION_FAILED");return;}
                    var subject=admission.execute(encoded,id,CourierAdmission.Context::actor);ProductionCourierAuthenticationHttp.json(response,subject);return;
                }
                if(!path.startsWith("/api/v1/courier/")){ProductionCourierAuthenticationHttp.deny(response,404,"RESOURCE_NOT_FOUND");return;}
                admission.execute(encoded,id,CourierAdmission.Context::actor);
                var security=SecurityContextHolder.createEmptyContext();security.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(requests.current(),"",List.of()));SecurityContextHolder.setContext(security);
                try{chain.doFilter(request,response);}finally{SecurityContextHolder.clearContext();}
            }
        }catch(IdentityRateLimiter.Exhausted failure){response.setHeader("Retry-After",Integer.toString(failure.retryAfter));ProductionCourierAuthenticationHttp.deny(response,429,"RATE_LIMITED");}
        catch(IdentityCommandFailure failure){String code=failure.code().name();int status=switch(code){case "VALIDATION_FAILED","TOKEN_INVALID_OR_EXPIRED"->400;case "IDEMPOTENCY_CONFLICT"->409;default->401;};ProductionCourierAuthenticationHttp.deny(response,status,status==401?"SESSION_INVALID":code);}
        catch(Exception failure){ProductionCourierAuthenticationHttp.deny(response,503,"SERVICE_UNAVAILABLE");}
        finally {
            if (refresh) REFRESH.trace(response.getStatus() == 401 ? "UNAUTHORIZED" : "FINISH");
        }
    }
    private static IdentityCommandFailure invalid(){return new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);}
}
