package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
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
public final class ProductionFinanceChargesGuard extends OncePerRequestFilter {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final ProductionAccessTokens tokens;
    private final ProductionStaffRequestAdmission requests;
    private final FinanceChargesAdmission staff;
    private final FinanceRequestAuthentication authenticator;
    private final ProductionAuthenticationHttp authentication;
    private final StaffInvitationActivation activation;
    private final IdentityBrowserState browser;
    private final IdentityRateLimiter limiter;
    private final String origin,environment;
    private final BooleanSupplier available, journalEnabled;
    private final CashierAdmission.Journal journal;
    private final CashierAdmission.Count count;
    private final CashierAdmission.Opening opening;
    private final CashierAdmission.Closing closing;
    private final CashierAdmission.Holder holder;
    private final CashierAdmission reconciliation;
    private final Map<ProductionStaffRequestAdmission.FinanceAction,BooleanSupplier> financeSwitches;
    private ProductionFinanceChargesGuard(){tokens=null;requests=null;staff=null;authenticator=null;authentication=null;activation=null;browser=null;limiter=null;origin=null;environment=null;opening=null;closing=null;holder=null;reconciliation=null;financeSwitches=Map.of();count=null;journal=null;available=journalEnabled=()->false;}
    public static ProductionFinanceChargesGuard disabled(){return new ProductionFinanceChargesGuard();}
    public ProductionFinanceChargesGuard(ProductionAccessTokens tokens,ProductionStaffRequestAdmission requests,FinanceChargesAdmission staff,FinanceRequestAuthentication authenticator,
        ProductionAuthenticationHttp authentication,StaffInvitationActivation activation,IdentityBrowserState browser,
        IdentityRateLimiter limiter,String origin,String environment,BooleanSupplier available){
        this(tokens, requests, staff, authenticator, authentication, activation, browser, limiter,
                origin, environment, available, () -> false, null);
    }
    public ProductionFinanceChargesGuard(ProductionAccessTokens tokens, ProductionStaffRequestAdmission requests,
            FinanceChargesAdmission staff, FinanceRequestAuthentication authenticator, ProductionAuthenticationHttp authentication,
            StaffInvitationActivation activation, IdentityBrowserState browser, IdentityRateLimiter limiter,
            String origin, String environment, BooleanSupplier available, BooleanSupplier journalEnabled,
            CashierAdmission.Journal journal) {
        this(tokens, requests, staff, authenticator, authentication, activation, browser, limiter,
                origin, environment, available, journalEnabled, journal, null, null);
    }
    public ProductionFinanceChargesGuard(ProductionAccessTokens tokens, ProductionStaffRequestAdmission requests,
            FinanceChargesAdmission staff, FinanceRequestAuthentication authenticator, ProductionAuthenticationHttp authentication,
            StaffInvitationActivation activation, IdentityBrowserState browser, IdentityRateLimiter limiter,
            String origin, String environment, BooleanSupplier available, BooleanSupplier journalEnabled,
            CashierAdmission.Journal journal, CashierAdmission.Count count, CashierAdmission.Opening opening) {
        this(tokens, requests, staff, authenticator, authentication, activation, browser, limiter, origin, environment,
                available, journalEnabled, journal, count, opening, null, null);
    }
    public ProductionFinanceChargesGuard(ProductionAccessTokens tokens, ProductionStaffRequestAdmission requests,
            FinanceChargesAdmission staff, FinanceRequestAuthentication authenticator, ProductionAuthenticationHttp authentication,
            StaffInvitationActivation activation, IdentityBrowserState browser, IdentityRateLimiter limiter,
            String origin, String environment, BooleanSupplier available, BooleanSupplier journalEnabled,
            CashierAdmission.Journal journal, CashierAdmission.Count count, CashierAdmission.Opening opening,
            CashierAdmission.Closing closing, CashierAdmission.Holder holder) {
        this(tokens, requests, staff, authenticator, authentication, activation, browser, limiter, origin,
                environment, available, journalEnabled, journal, count, opening, closing, holder, null);
    }
    public ProductionFinanceChargesGuard(ProductionAccessTokens tokens, ProductionStaffRequestAdmission requests,
            FinanceChargesAdmission staff, FinanceRequestAuthentication authenticator, ProductionAuthenticationHttp authentication,
            StaffInvitationActivation activation, IdentityBrowserState browser, IdentityRateLimiter limiter,
            String origin, String environment, BooleanSupplier available, BooleanSupplier journalEnabled,
            CashierAdmission.Journal journal, CashierAdmission.Count count, CashierAdmission.Opening opening,
            CashierAdmission.Closing closing, CashierAdmission.Holder holder,
            CashierAdmission reconciliation) {
        this(tokens, requests, staff, authenticator, authentication, activation, browser, limiter, origin,
                environment, available, journalEnabled, journal, count, opening, closing, holder, reconciliation,
                () -> reconciliation != null, () -> false, () -> false, () -> false, () -> false);
    }
    public ProductionFinanceChargesGuard(ProductionAccessTokens tokens, ProductionStaffRequestAdmission requests,
            FinanceChargesAdmission staff, FinanceRequestAuthentication authenticator, ProductionAuthenticationHttp authentication,
            StaffInvitationActivation activation, IdentityBrowserState browser, IdentityRateLimiter limiter,
            String origin, String environment, BooleanSupplier available, BooleanSupplier journalEnabled,
            CashierAdmission.Journal journal, CashierAdmission.Count count, CashierAdmission.Opening opening,
            CashierAdmission.Closing closing, CashierAdmission.Holder holder,
            CashierAdmission reconciliation, BooleanSupplier read, BooleanSupplier preview,
            BooleanSupplier close, BooleanSupplier settlement, BooleanSupplier settlementHistory) {
        this(tokens, requests, staff, authenticator, authentication, activation, browser, limiter, origin,
                environment, available, journalEnabled, journal, count, opening, closing, holder, reconciliation,
                read, preview, close, settlement, settlementHistory, () -> false, () -> false);
    }

    public ProductionFinanceChargesGuard(ProductionAccessTokens tokens, ProductionStaffRequestAdmission requests,
            FinanceChargesAdmission staff, FinanceRequestAuthentication authenticator, ProductionAuthenticationHttp authentication,
            StaffInvitationActivation activation, IdentityBrowserState browser, IdentityRateLimiter limiter,
            String origin, String environment, BooleanSupplier available, BooleanSupplier journalEnabled,
            CashierAdmission.Journal journal, CashierAdmission.Count count, CashierAdmission.Opening opening,
            CashierAdmission.Closing closing, CashierAdmission.Holder holder,
            CashierAdmission reconciliation, BooleanSupplier read, BooleanSupplier preview,
            BooleanSupplier close, BooleanSupplier settlement, BooleanSupplier settlementHistory,
            BooleanSupplier settlementReceipt, BooleanSupplier settlementPrepare) {
        this(tokens, requests, staff, authenticator, authentication, activation, browser, limiter, origin,
                environment, available, journalEnabled, journal, count, opening, closing, holder, reconciliation,
                read, preview, close, settlement, settlementHistory, settlementReceipt, settlementPrepare, () -> false, () -> false);
    }

    public ProductionFinanceChargesGuard(ProductionAccessTokens tokens, ProductionStaffRequestAdmission requests,
            FinanceChargesAdmission staff, FinanceRequestAuthentication authenticator, ProductionAuthenticationHttp authentication,
            StaffInvitationActivation activation, IdentityBrowserState browser, IdentityRateLimiter limiter,
            String origin, String environment, BooleanSupplier available, BooleanSupplier journalEnabled,
            CashierAdmission.Journal journal, CashierAdmission.Count count, CashierAdmission.Opening opening,
            CashierAdmission.Closing closing, CashierAdmission.Holder holder,
            CashierAdmission reconciliation, BooleanSupplier read, BooleanSupplier preview,
            BooleanSupplier close, BooleanSupplier settlement, BooleanSupplier settlementHistory,
            BooleanSupplier settlementReceipt, BooleanSupplier settlementPrepare,
            BooleanSupplier settlementApprove, BooleanSupplier settlementPayout) {
        this(tokens, requests, staff, authenticator, authentication, activation, browser, limiter, origin,
                environment, available, journalEnabled, journal, count, opening, closing, holder, reconciliation,
                read, preview, close, settlement, settlementHistory, settlementReceipt, settlementPrepare,
                settlementApprove, settlementPayout, () -> false);
    }

    public ProductionFinanceChargesGuard(ProductionAccessTokens tokens, ProductionStaffRequestAdmission requests,
            FinanceChargesAdmission staff, FinanceRequestAuthentication authenticator, ProductionAuthenticationHttp authentication,
            StaffInvitationActivation activation, IdentityBrowserState browser, IdentityRateLimiter limiter,
            String origin, String environment, BooleanSupplier available, BooleanSupplier journalEnabled,
            CashierAdmission.Journal journal, CashierAdmission.Count count, CashierAdmission.Opening opening,
            CashierAdmission.Closing closing, CashierAdmission.Holder holder,
            CashierAdmission reconciliation, BooleanSupplier read, BooleanSupplier preview,
            BooleanSupplier close, BooleanSupplier settlement, BooleanSupplier settlementHistory,
            BooleanSupplier settlementReceipt, BooleanSupplier settlementPrepare,
            BooleanSupplier settlementApprove, BooleanSupplier settlementPayout, BooleanSupplier controls) {
        this(tokens,requests,staff,authenticator,authentication,activation,browser,limiter,origin,environment,
            available,journalEnabled,journal,count,opening,closing,holder,reconciliation,read,preview,close,settlement,
            settlementHistory,settlementReceipt,settlementPrepare,settlementApprove,settlementPayout,controls,
            ()->false,()->false);
    }

    public ProductionFinanceChargesGuard(ProductionAccessTokens tokens, ProductionStaffRequestAdmission requests,
            FinanceChargesAdmission staff, FinanceRequestAuthentication authenticator, ProductionAuthenticationHttp authentication,
            StaffInvitationActivation activation, IdentityBrowserState browser, IdentityRateLimiter limiter,
            String origin, String environment, BooleanSupplier available, BooleanSupplier journalEnabled,
            CashierAdmission.Journal journal, CashierAdmission.Count count, CashierAdmission.Opening opening,
            CashierAdmission.Closing closing, CashierAdmission.Holder holder,
            CashierAdmission reconciliation, BooleanSupplier read, BooleanSupplier preview,
            BooleanSupplier close, BooleanSupplier settlement, BooleanSupplier settlementHistory,
            BooleanSupplier settlementReceipt, BooleanSupplier settlementPrepare,
            BooleanSupplier settlementApprove, BooleanSupplier settlementPayout, BooleanSupplier controls,
            BooleanSupplier reviews,BooleanSupplier freight, BooleanSupplier... exceptions) {
        if (exceptions.length>2) throw new IllegalArgumentException();
        BooleanSupplier resolution=exceptions.length>0 ? exceptions[0] : ()->false;
        BooleanSupplier corrections=exceptions.length==2 ? exceptions[1] : ()->false;
        this.financeSwitches = Map.ofEntries(
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.READ, read),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.PREVIEW, preview),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.CLOSE, close),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.SETTLEMENT, settlement),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.SETTLEMENT_HISTORY, settlementHistory),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.SETTLEMENT_RECEIPT, settlementReceipt),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.SETTLEMENT_PREPARE, settlementPrepare),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.SETTLEMENT_APPROVE, settlementApprove),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.SETTLEMENT_PAYOUT, settlementPayout),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.CONTROL_RECORD, controls),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.CONTROL_RECEIPT, controls),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.REVIEW_RECORD, reviews),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.REVIEW_RECEIPT, reviews),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.RESOLVE, resolution),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.RESOLUTION_RECEIPT, resolution),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.CORRECTION_PREVIEW, corrections),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.CORRECTION_CONFIRM, corrections),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.CORRECTION_RECEIPT, corrections),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.FREIGHT_APPROVE, freight),
                Map.entry(ProductionStaffRequestAdmission.FinanceAction.FREIGHT_RECEIPT, freight));
        this.reconciliation = reconciliation;
        this.holder = holder;
        this.closing = closing;
        this.opening = opening;
        this.count = count;
        this.journalEnabled = Objects.requireNonNull(journalEnabled);
        this.journal = journal;
        this.tokens=Objects.requireNonNull(tokens);this.requests=Objects.requireNonNull(requests);this.staff=Objects.requireNonNull(staff);
        this.authenticator=Objects.requireNonNull(authenticator);
        this.authentication=Objects.requireNonNull(authentication);this.activation=Objects.requireNonNull(activation);
        this.browser=Objects.requireNonNull(browser);this.limiter=Objects.requireNonNull(limiter);
        this.origin=ProductionCustomerRequestAdmission.requireOrigin(origin);
        if(!Set.of("LOCAL","TEST").contains(environment))throw new IllegalArgumentException("STAFF_ENVIRONMENT_REQUIRED");
        this.environment=environment;this.available=Objects.requireNonNull(available);
    }
    <T> T organizationFinance(com.elogistic.backend.identity.api.staff.StaffRequestContext.Request expected,
                             UUID organization, ProductionStaffRequestAdmission.FinanceAction action, UUID key,
                             java.util.function.Function<CashierAdmission.Session,T> work) {
        if (requests.personalBeneficiary()) throw new SecurityException();
        return beneficiaryFinance(expected,organization,action,key,work);
    }

    <T> T beneficiaryFinance(com.elogistic.backend.identity.api.staff.StaffRequestContext.Request expected,
                             UUID organization, ProductionStaffRequestAdmission.FinanceAction action, UUID key,
                             java.util.function.Function<CashierAdmission.Session,T> work) {
        if (!"TEST".equals(environment) || reconciliation == null || requests.current() != expected
                || !requests.matchesFinance(organization, action, key))
            throw new SecurityException();
        return reconciliation.execute(expected.encodedAccess(), expected.requestId(), work);
    }

    <T> T freightFinance(com.elogistic.backend.identity.api.staff.StaffRequestContext.Request expected,
            java.util.UUID obligation,ProductionStaffRequestAdmission.FinanceAction action,java.util.UUID key,
            java.util.function.Function<CashierAdmission.Session,T> work){
        if(!"TEST".equals(environment) || reconciliation==null || requests.current()!=expected
                || !requests.matchesFreight(obligation,action,key))throw new SecurityException();
        return reconciliation.execute(expected.encodedAccess(),expected.requestId(),work);
    }

    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException {
        boolean organizationPost = false;
        UUID requestId=UUID.randomUUID();response.setHeader("Cache-Control","no-store");response.setHeader("X-Request-Id",requestId.toString());
        response.setHeader("X-Content-Type-Options","nosniff");response.setHeader("Referrer-Policy","no-referrer");
        try {
            if(!available.getAsBoolean()){deny(response,503,"SERVICE_UNAVAILABLE");return;}
            String path=request.getRequestURI().substring(request.getContextPath().length());
            if(authentication.matches(request)){
                if(!request.getParameterMap().isEmpty() || (request.getMethod().equals("GET") || path.endsWith("/refresh") || path.endsWith("/logout")) && bodyPresent(request)) {deny(response,400,"VALIDATION_FAILED");return;}
                authentication.handle(request,response);return;
            }
            if(request.getMethod().equals("POST")&&path.equals("/api/v1/finance-auth/invitations/accept")){
                accept(request,response,requestId);return;
            }
            var bearers=Collections.list(request.getHeaders("Authorization"));
            if(bearers.size()!=1 || !bearers.getFirst().regionMatches(true,0,"Bearer ",0,7))throw invalid();
            String encoded=bearers.getFirst().substring(7);var verified=tokens.verify(encoded);
            try(var ignored=requests.enter(requestId,encoded,verified.sessionId(),request)){
                requests.authorize(requestId,verified.sessionId());
                if(request.getMethod().equals("GET")&&path.equals("/api/v1/finance-auth/me")){
                    if(!request.getParameterMap().isEmpty()||bodyPresent(request)){deny(response,400,"VALIDATION_FAILED");return;}
                    var result=staff.execute(encoded,requestId,c->Map.of("accountId",c.accountId(),"realmId",c.realmId(),"principalType","STAFF","purpose","FINANCE","environment",c.environment(),"permissions",c.permissions(),"permissionVersion",c.permissionVersion()));
                    response.setStatus(200);response.setContentType("application/json;charset=UTF-8");response.getWriter().write(JSON.writeValueAsString(result));return;
                }
                if ("TEST".equals(environment) && reconciliation != null && requests.bindFinance(path, financeSwitches)) {
                    organizationPost = true;
                    reconciliation.execute(encoded, requestId, CashierAdmission.Session::accountId);
                } else if ("TEST".equals(environment) && journal != null
                        && ProductionStaffRequestAdmission.journalStation(request) != null && journalEnabled.getAsBoolean()) {
                    requests.requestedJournalStation();
                    // A live FINANCE session only. The workflow performs Station admission in the Finance read.
                    journal.execute(encoded, requestId, CashierAdmission.Session::accountId);
                } else if ("TEST".equals(environment) && count != null
                        && ProductionStaffRequestAdmission.countOperation(request) != null) {
                    count.bind(requests.requestedCount()).execute(encoded, requestId, CashierAdmission.Session::accountId);
                } else if ("TEST".equals(environment) && opening != null
                        && ProductionStaffRequestAdmission.openingOperation(request) != null) {
                    opening.bind(requests.requestedOpening()).execute(encoded, requestId, CashierAdmission.Session::accountId);
                } else if ("TEST".equals(environment) && closing != null
                        && ProductionStaffRequestAdmission.closingOperation(request) != null) {
                    closing.bind(requests.requestedClosing()).execute(encoded, requestId, CashierAdmission.Session::accountId);
                } else if ("TEST".equals(environment) && holder != null
                        && ProductionStaffRequestAdmission.holderOperation(request) != null) {
                    holder.bind(requests.requestedHolder()).execute(encoded, requestId, CashierAdmission.Session::accountId);
                } else {
                    if(!chargesOperation(request.getMethod(),path)){deny(response,403,"AUTHORITY_REQUIRED");return;}
                    if(bodyPresent(request)){deny(response,400,"VALIDATION_FAILED");return;}
                    authenticator.authenticate(encoded,requestId);
                }
                var security=SecurityContextHolder.createEmptyContext();security.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(requests.current(),"",List.of()));SecurityContextHolder.setContext(security);
                try{chain.doFilter(request,response);}finally{SecurityContextHolder.clearContext();}
            }
        }catch(IdentityRateLimiter.Exhausted exhausted){response.setHeader("Retry-After",Integer.toString(exhausted.retryAfter));deny(response,429,"RATE_LIMITED");}
        catch(FinanceChargesAdmission.Failure failure){
            int status=switch(failure.code()){case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case SERVICE_UNAVAILABLE->503;};
            deny(response,status,failure.code().name());
        }catch(IdentityCommandFailure failure){
            String code=failure.code().name();int status=switch(code){case "CSRF_REJECTED","ORIGIN_REJECTED"->403;case "VALIDATION_FAILED"->400;case "IDEMPOTENCY_CONFLICT"->409;case "TOKEN_INVALID_OR_EXPIRED"->400;default->401;};
            deny(response,status,status==401?"SESSION_INVALID":code);
        }catch(Exception unavailable){
            Throwable cause=unavailable;
            for(int depth=0;depth<6&&cause!=null;depth++,cause=cause.getCause()){
                if (organizationPost && cause instanceof SecurityException) {
                    deny(response,403,"AUTHORITY_REQUIRED");
                    return;
                }
                if(cause instanceof FinanceChargesAdmission.Failure failure){
                    int status=switch(failure.code()){case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case SERVICE_UNAVAILABLE->503;};
                    deny(response,status,failure.code().name());return;
                }
            }
            deny(response,503,"SERVICE_UNAVAILABLE");
        }
    }
    // This authenticates transport only. Owning readers must use the public callback
    // and require the persisted target scope; no capability is inferred here.
    private static boolean chargesOperation(String method,String path){
        return method.equals("GET")&&(path.equals("/api/v1/finance-operations/charges")||path.startsWith("/api/v1/finance-operations/charges/"));
    }
    private static boolean bodyPresent(HttpServletRequest request){return request.getContentLengthLong()>0||request.getHeader("Transfer-Encoding")!=null;}
    private void accept(HttpServletRequest request,HttpServletResponse response,UUID requestId)throws IOException {
        var origins=Collections.list(request.getHeaders("Origin"));
        if(!request.isSecure()||origins.size()!=1||!origin.equals(origins.getFirst())){deny(response,403,"ORIGIN_REJECTED");return;}
        if(!request.getParameterMap().isEmpty()){deny(response,400,"VALIDATION_FAILED");return;}
        browser.verify(ProductionAuthenticationHttp.cookie(request,"__Host-argopost.finance.csrf"),ProductionAuthenticationHttp.single(request,"X-CSRF-Token"),null,true);
        if(request.getContentType()==null||!request.getContentType().split(";",2)[0].equalsIgnoreCase("application/json")){deny(response,400,"VALIDATION_FAILED");return;}
        byte[] bytes=request.getInputStream().readNBytes(16385),token=null;
        try {
            if(bytes.length>16384)throw validation();var input=JSON.readTree(bytes);
            if(input==null||!input.isObject()||!input.propertyNames().equals(Set.of("proofId","token","password"))
                ||!input.get("proofId").isString()||!input.get("token").isString()||!input.get("password").isString())throw validation();
            UUID proof=uuid(input.get("proofId").asString()),key=uuid(ProductionAuthenticationHttp.single(request,"Idempotency-Key"));
            String supplied=input.get("token").asString();if(!supplied.matches("[A-Za-z0-9_-]{43}"))throw validation();
            token=supplied.getBytes(StandardCharsets.US_ASCII);
            limiter.reserve(List.of(new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.INVITATION_TOKEN,"FINANCE:"+proof),
                new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.RESEND_IP,"FINANCE:ACTIVATE:"+ProductionAuthenticationHttp.clientAddress(request))));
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
