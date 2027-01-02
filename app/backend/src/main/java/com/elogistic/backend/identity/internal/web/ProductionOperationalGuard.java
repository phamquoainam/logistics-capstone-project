package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.port.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.json.JsonMapper;

/** Fixed Staff browser boundary. Disabled deployments never reach auth, DB mutation or controllers. */
public final class ProductionOperationalGuard extends OncePerRequestFilter {
    private static final String PATH_UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String SITE_PATH = "/api/v1/ops/sites/" + PATH_UUID;
    private static final String ASSIGNMENTS = SITE_PATH + "/delivery-assignments";
    private static final String REATTEMPT = ASSIGNMENTS + "/" + PATH_UUID + "/reattempt(?:/receipt)?";
    private static final String HANDBACKS = SITE_PATH + "/handbacks";
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private final ProductionAccessTokens tokens;
    private final ProductionStaffRequestAdmission requests;
    private final OperationalStaffAdmission staff;
    private final ProductionAuthenticationHttp authentication;
    private final StaffInvitationActivation activation;
    private final IdentityBrowserState browser;
    private final IdentityRateLimiter limiter;
    private final String origin,environment;
    private final BooleanSupplier available;
    private final BooleanSupplier cashierAssignment;
    private final BooleanSupplier reattempt, handback, returnHandover;
    private static final String CASHIER_SHIFTS = SITE_PATH + "/cashier-shifts/(?:candidates|list|history|confirm|receipt)";
    private final boolean pickupReceiving, stationCounter;
    private final BooleanSupplier pickupAssignment;
    private final BooleanSupplier pickupReassignment;
    private static final String PICKUP_REQUESTS = SITE_PATH + "/pickup-requests";
    private static final String PICKUP_ASSIGNMENT = PICKUP_REQUESTS + "/" + PATH_UUID + "/assignments";
    private static final String PICKUP = SITE_PATH + "/pickup-receiving";
    private ProductionOperationalGuard(){tokens=null;requests=null;staff=null;authentication=null;activation=null;browser=null;limiter=null;origin=null;environment=null;cashierAssignment=()->false;reattempt=()->false;handback=()->false;returnHandover=()->false;pickupReceiving=false;stationCounter=false;pickupAssignment=()->false;pickupReassignment=()->false;available=()->false;}
    public static ProductionOperationalGuard disabled(){return new ProductionOperationalGuard();}
    public ProductionOperationalGuard(ProductionAccessTokens tokens,ProductionStaffRequestAdmission requests,OperationalStaffAdmission staff,
        ProductionAuthenticationHttp authentication,StaffInvitationActivation activation,IdentityBrowserState browser,
        IdentityRateLimiter limiter,String origin,String environment,BooleanSupplier available){
        this(tokens,requests,staff,authentication,activation,browser,limiter,origin,environment,available,false);
    }
    public ProductionOperationalGuard(ProductionAccessTokens tokens,ProductionStaffRequestAdmission requests,OperationalStaffAdmission staff,
        ProductionAuthenticationHttp authentication,StaffInvitationActivation activation,IdentityBrowserState browser,
        IdentityRateLimiter limiter,String origin,String environment,BooleanSupplier available,boolean pickupReceiving){
        this(tokens,requests,staff,authentication,activation,browser,limiter,origin,environment,available,pickupReceiving,()->false);
    }
    public ProductionOperationalGuard(ProductionAccessTokens tokens,ProductionStaffRequestAdmission requests,OperationalStaffAdmission staff,
        ProductionAuthenticationHttp authentication,StaffInvitationActivation activation,IdentityBrowserState browser,
        IdentityRateLimiter limiter,String origin,String environment,BooleanSupplier available,boolean pickupReceiving,
        BooleanSupplier pickupAssignment){
        this(tokens,requests,staff,authentication,activation,browser,limiter,origin,environment,available,pickupReceiving,pickupAssignment,()->false);
    }
    public ProductionOperationalGuard(ProductionAccessTokens tokens,ProductionStaffRequestAdmission requests,OperationalStaffAdmission staff,
        ProductionAuthenticationHttp authentication,StaffInvitationActivation activation,IdentityBrowserState browser,
        IdentityRateLimiter limiter,String origin,String environment,BooleanSupplier available,boolean pickupReceiving,
        BooleanSupplier pickupAssignment,BooleanSupplier pickupReassignment){
        this(tokens, requests, staff, authentication, activation, browser, limiter, origin, environment, available,
                pickupReceiving, pickupAssignment, pickupReassignment, () -> false);
    }
    public ProductionOperationalGuard(ProductionAccessTokens tokens,ProductionStaffRequestAdmission requests,OperationalStaffAdmission staff,
        ProductionAuthenticationHttp authentication,StaffInvitationActivation activation,IdentityBrowserState browser,
        IdentityRateLimiter limiter,String origin,String environment,BooleanSupplier available,boolean pickupReceiving,
        BooleanSupplier pickupAssignment,BooleanSupplier pickupReassignment,BooleanSupplier cashierAssignment){
        this(tokens,requests,staff,authentication,activation,browser,limiter,origin,environment,available,
                pickupReceiving,pickupAssignment,pickupReassignment,cashierAssignment,()->false,()->false);
    }
    public ProductionOperationalGuard(ProductionAccessTokens tokens,ProductionStaffRequestAdmission requests,OperationalStaffAdmission staff,
        ProductionAuthenticationHttp authentication,StaffInvitationActivation activation,IdentityBrowserState browser,
        IdentityRateLimiter limiter,String origin,String environment,BooleanSupplier available,boolean pickupReceiving,
        BooleanSupplier pickupAssignment,BooleanSupplier pickupReassignment,BooleanSupplier cashierAssignment,
        BooleanSupplier reattempt,BooleanSupplier handback){
        this(tokens,requests,staff,authentication,activation,browser,limiter,origin,environment,available,
                pickupReceiving,pickupAssignment,pickupReassignment,cashierAssignment,reattempt,handback,()->false,false);
    }
    public ProductionOperationalGuard(ProductionAccessTokens tokens,ProductionStaffRequestAdmission requests,OperationalStaffAdmission staff,
        ProductionAuthenticationHttp authentication,StaffInvitationActivation activation,IdentityBrowserState browser,
        IdentityRateLimiter limiter,String origin,String environment,BooleanSupplier available,boolean pickupReceiving,
        BooleanSupplier pickupAssignment,BooleanSupplier pickupReassignment,BooleanSupplier cashierAssignment,
        BooleanSupplier reattempt,BooleanSupplier handback,BooleanSupplier returnHandover,boolean stationCounter){
        if(stationCounter && !"TEST".equals(environment))throw new IllegalArgumentException("COUNTER_TEST_ONLY");
        this.stationCounter=stationCounter;
        this.returnHandover=Objects.requireNonNull(returnHandover);
        this.reattempt=Objects.requireNonNull(reattempt);this.handback=Objects.requireNonNull(handback);
        this.cashierAssignment=Objects.requireNonNull(cashierAssignment);
        this.pickupReassignment=Objects.requireNonNull(pickupReassignment);
        this.pickupAssignment=Objects.requireNonNull(pickupAssignment);
        this.pickupReceiving=pickupReceiving;
        this.tokens=Objects.requireNonNull(tokens);this.requests=Objects.requireNonNull(requests);this.staff=Objects.requireNonNull(staff);
        this.authentication=Objects.requireNonNull(authentication);this.activation=Objects.requireNonNull(activation);
        this.browser=Objects.requireNonNull(browser);this.limiter=Objects.requireNonNull(limiter);
        this.origin=ProductionCustomerRequestAdmission.requireOrigin(origin);
        if(!Set.of("LOCAL","TEST").contains(environment))throw new IllegalArgumentException("STAFF_ENVIRONMENT_REQUIRED");
        this.environment=environment;this.available=Objects.requireNonNull(available);
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException {
        UUID requestId=UUID.randomUUID();response.setHeader("Cache-Control","no-store");response.setHeader("X-Request-Id",requestId.toString());
        response.setHeader("X-Content-Type-Options","nosniff");response.setHeader("Referrer-Policy","no-referrer");
        try {
            if(!available.getAsBoolean()){deny(response,503,"STAFF_UNAVAILABLE");return;}
            String path=request.getRequestURI().substring(request.getContextPath().length());
            if(authentication.matches(request)){authentication.handle(request,response);return;}
            if(request.getMethod().equals("POST")&&path.equals("/api/v1/ops-auth/invitations/accept")){
                accept(request,response,requestId);return;
            }
            var bearers=Collections.list(request.getHeaders("Authorization"));
            if(bearers.size()!=1 || !bearers.getFirst().regionMatches(true,0,"Bearer ",0,7))throw invalid();
            String encoded=bearers.getFirst().substring(7);var verified=tokens.verify(encoded);
            try(var ignored=requests.enter(requestId,encoded,verified.sessionId(),request)){
                requests.authorize(requestId,verified.sessionId());
                if(request.getMethod().equals("GET")&&path.equals("/api/v1/ops-auth/me")){
                    if(!request.getParameterMap().isEmpty()){deny(response,400,"VALIDATION_FAILED");return;}
                    var result=staff.execute(encoded,requestId,c->Map.of("accountId",c.actor().accountId(),"displayName",c.actor().displayName(),"principalType","STAFF","purpose","OPERATIONS","environment",environment));
                    response.setStatus(200);response.setContentType("application/json;charset=UTF-8");response.getWriter().write(JSON.writeValueAsString(result));return;
                }
                if ("TEST".equals(environment) && "POST".equals(request.getMethod())
                        && request.getQueryString()==null && returnHandover.getAsBoolean()
                        && path.matches(SITE_PATH+"/returns/"+PATH_UUID+"/(?:current|complete|receipt|approval-current|approve|approval-receipt|planning/(?:current|command|receipt))")) {
                    requests.bindDeliveryException(path,returnHandover);
                } else if ("TEST".equals(environment) && "POST".equals(request.getMethod())
                        && request.getQueryString()==null && path.matches(REATTEMPT) && reattempt.getAsBoolean()) {
                    requests.bindDeliveryException(path, reattempt);
                } else if ("TEST".equals(environment) && handback.getAsBoolean()
                        && (("GET".equals(request.getMethod()) && path.matches(HANDBACKS + "(?:/" + PATH_UUID + ")?"))
                            || ("POST".equals(request.getMethod()) && request.getQueryString()==null
                                && path.matches(HANDBACKS + "/(?:scans|confirm|recovery)")))) {
                    requests.bindDeliveryException(path, handback);
                } else if (path.matches(CASHIER_SHIFTS) && "POST".equals(request.getMethod())
                        && "TEST".equals(environment) && cashierAssignment.getAsBoolean()) {
                    requests.bindCashierAssignment(path, cashierAssignment);
                } else if(!operationsOperation(request.getMethod(),path,request.getQueryString())){deny(response,403,"AUTHORITY_REQUIRED");return;}
                staff.execute(encoded,requestId,OperationalStaffAdmission.Context::actor);
                var security=SecurityContextHolder.createEmptyContext();security.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(requests.current(),"",List.of()));SecurityContextHolder.setContext(security);
                try{chain.doFilter(request,response);}finally{SecurityContextHolder.clearContext();}
            }
        }catch(IdentityRateLimiter.Exhausted exhausted){response.setHeader("Retry-After",Integer.toString(exhausted.retryAfter));deny(response,429,"RATE_LIMITED");}
        catch(IdentityCommandFailure failure){
            String code=failure.code().name();int status=switch(code){case "CSRF_REJECTED","ORIGIN_REJECTED"->403;case "VALIDATION_FAILED"->400;case "IDEMPOTENCY_CONFLICT"->409;case "TOKEN_INVALID_OR_EXPIRED"->400;default->401;};
            deny(response,status,status==401?"SESSION_INVALID":code);
        }catch(Exception unavailable){deny(response,503,"STAFF_UNAVAILABLE");}
    }
    private boolean operationsOperation(String method,String path,String query){
        if (path.contains("/counter/")) {
            return stationCounter && "POST".equals(method) && query==null
                    && path.matches(SITE_PATH + "/counter/" + PATH_UUID
                            + "/(?:revision|quote|booking|payment|labels|scans|acceptance|receipt)");
        }
        if (path.contains("/pickup-recoveries")) {
            return "TEST".equals(environment) && pickupAssignment.getAsBoolean() && switch (method) {
                case "GET" -> path.matches(SITE_PATH + "/pickup-recoveries");
                case "POST" -> query == null && path.matches(SITE_PATH + "/pickup-recoveries/" + PATH_UUID);
                default -> false;
            };
        }
        if (path.contains("/pickup-requests")) {
            return pickupAssignment.getAsBoolean() && switch (method) {
                case "POST" -> path.matches(PICKUP_ASSIGNMENT)
                        || (query == null && (path.matches(PICKUP_ASSIGNMENT + "/reassign(?:/lookup)?")
                            || "TEST".equals(environment) && path.matches(PICKUP_ASSIGNMENT + "/revoke(?:/lookup)?"))
                            && pickupReassignment.getAsBoolean());
                case "GET" -> path.matches(PICKUP_REQUESTS)
                        || path.matches(PICKUP_REQUESTS + "/" + PATH_UUID + "/couriers")
                        || path.matches(PICKUP_ASSIGNMENT + "/commands/" + PATH_UUID);
                default -> false;
            };
        }
        if (pickupReceiving && path.contains("/pickup-receiving")) {
            return switch (method) {
                case "GET" -> path.matches(PICKUP + "(?:/" + PATH_UUID + "(?:/receipt)?)?");
                case "POST" -> path.matches(PICKUP + "/" + PATH_UUID + "/(?:scans|confirm|recovery)");
                default -> false;
            };
        }
        if ("TEST".equals(environment) && method.equals("GET")
                && path.matches(SITE_PATH + "/(?:dashboard|shipment-register(?:/" + PATH_UUID + ")?)")) return true;
        if (method.equals("GET") && path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/delivery-eligibility(?:/[0-9a-f-]{36})?")) return true;
        if (method.equals("GET") && (path.matches(SITE_PATH + "/delivery-assignment-candidates")
            || path.matches(ASSIGNMENTS + "(?:/" + PATH_UUID + "(?:/release)?)?"))) return true;
        if (method.equals("POST") && path.matches(ASSIGNMENTS + "(?:/" + PATH_UUID + "/(?:reassign|revoke|release/(?:scans|confirm)))?")) return true;
        if(method.equals("GET")&&(path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/linehaul-incident-cases")
            ||path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/incident-case-commands/[0-9a-f-]{36}")
            ||path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/linehaul-incidents/[0-9a-f-]{36}/handling(?:/history)?")))return true;
        if(method.equals("POST")&&path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/linehaul-incidents/[0-9a-f-]{36}/handling/commands"))return true;
        if(method.equals("GET")&&path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/linehaul-incidents(?:/[0-9a-f-]{36})?"))return true;
        if(method.equals("GET")&&(path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/incoming-trips")
            ||path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/receiving-commands/[0-9a-f-]{36}")
            ||path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/transfers/[0-9a-f-]{36}/receiving")))return true;
        if(method.equals("POST")&&path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/transfers/[0-9a-f-]{36}/receiving/(?:scans|reconciliations|confirmations)"))return true;
        if(method.equals("GET")&&(path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/handovers")
            ||path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/handover-commands/[0-9a-f-]{36}")
            ||path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/transfers/[0-9a-f-]{36}/handover")))return true;
        if(method.equals("POST")&&path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/transfers/[0-9a-f-]{36}/handover/(?:scans|confirmations)"))return true;
        if(method.equals("GET")&&(path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/transfers(?:/(?:eligible-manifests|drivers|[0-9a-f-]{36}))?")
            ||path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/transfer-commands/[0-9a-f-]{36}")))return true;
        if(method.equals("POST")&&path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/transfers(?:/[0-9a-f-]{36}/assignment)?"))return true;
        if(method.equals("GET")&&path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/manifests(?:/(?:routes|eligible|[0-9a-f-]{36}|commands/[0-9a-f-]{36}))?"))return true;
        if(method.equals("POST")&&path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/manifests(?:/[0-9a-f-]{36}/(?:items|seal))?"))return true;
        if(method.equals("GET")&&(path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/sorting(?:/[0-9a-f-]{36}(?:/history)?)?")
            ||path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/commands/[0-9a-f-]{36}")))return true;
        if(method.equals("POST")&&path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/sorting-decisions"))return true;
        if(method.equals("GET"))return path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/inventory(?:/[0-9a-f-]{36})?")||path.equals("/api/v1/ops/sites")||path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/parcels/AP-P-[0-9a-f]{32}")||path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/shipments/[0-9a-f-]{36}(?:/labels\\.pdf|/intake-receipt)?")||path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/receipts/[0-9a-f-]{36}");
        return method.equals("POST")&&(path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/scans")||path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/shipments/[0-9a-f-]{36}/acceptance"));
    }
    private void accept(HttpServletRequest request,HttpServletResponse response,UUID requestId)throws IOException {
        var origins=Collections.list(request.getHeaders("Origin"));
        if(!request.isSecure()||origins.size()!=1||!origin.equals(origins.getFirst())){deny(response,403,"ORIGIN_REJECTED");return;}
        if(!request.getParameterMap().isEmpty()){deny(response,400,"VALIDATION_FAILED");return;}
        browser.verify(ProductionAuthenticationHttp.cookie(request,"__Host-argopost.ops.csrf"),ProductionAuthenticationHttp.single(request,"X-CSRF-Token"),null,true);
        if(request.getContentType()==null||!request.getContentType().split(";",2)[0].equalsIgnoreCase("application/json")){deny(response,400,"VALIDATION_FAILED");return;}
        byte[] bytes=request.getInputStream().readNBytes(16385),token=null;
        try {
            if(bytes.length>16384)throw validation();var input=JSON.readTree(bytes);
            if(input==null||!input.isObject()||!input.propertyNames().equals(Set.of("proofId","token","password"))
                ||!input.get("proofId").isString()||!input.get("token").isString()||!input.get("password").isString())throw validation();
            UUID proof=uuid(input.get("proofId").asString()),key=uuid(ProductionAuthenticationHttp.single(request,"Idempotency-Key"));
            String supplied=input.get("token").asString();if(!supplied.matches("[A-Za-z0-9_-]{43}"))throw validation();
            token=supplied.getBytes(StandardCharsets.US_ASCII);
            limiter.reserve(List.of(new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.INVITATION_TOKEN,"OPS:"+proof),
                new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.RESEND_IP,"OPS:ACTIVATE:"+ProductionAuthenticationHttp.clientAddress(request))));
            activation.accept(proof,token,input.get("password").asString(),key,requestId);response.setStatus(204);
        }catch(IdentityCommandFailure failure){throw failure;}
        catch(IllegalArgumentException invalid){throw validation();}
        finally{Arrays.fill(bytes,(byte)0);if(token!=null)Arrays.fill(token,(byte)0);}
    }
    private static UUID uuid(String value){try{UUID id=UUID.fromString(value);if(!id.toString().equals(value)||id.equals(new UUID(0,0)))throw validation();return id;}catch(IllegalArgumentException invalid){throw validation();}}
    private static IdentityCommandFailure validation(){return new IdentityCommandFailure(IdentityCommandFailure.Code.VALIDATION_FAILED);}
    private static IdentityCommandFailure invalid(){return new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);}
    private static void deny(HttpServletResponse response,int status,String code)throws IOException{if(!response.isCommitted())ProductionReadGuard.deny(response,status,code);}
}
