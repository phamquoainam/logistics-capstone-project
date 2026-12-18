package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.identity.internal.application.port.*;
import jakarta.servlet.http.HttpServletRequest;
import com.elogistic.backend.identity.api.finance.CashierAdmission.OpeningOperation;
import com.elogistic.backend.identity.api.finance.CashierAdmission.HolderOperation;
import com.elogistic.backend.identity.api.finance.CashierAdmission.HolderRequest;
import com.elogistic.backend.identity.api.finance.CashierAdmission.ClosingOperation;
import com.elogistic.backend.identity.api.finance.CashierAdmission.ClosingRequest;
import com.elogistic.backend.identity.api.finance.CashierAdmission.OpeningRequest;
import com.elogistic.backend.identity.api.finance.CashierAdmission.CountRequest;
import com.elogistic.backend.identity.api.finance.CashierAdmission.Operation;
import java.util.Collections;
import java.util.Objects;
import java.util.UUID;

/** Staff-only request scope; never enters Customer ThreadLocal or accepts Customer cookies. */
public final class ProductionStaffRequestAdmission implements CustomerRequestAdmission,StaffRequestContext {
    private record State(Request request, UUID session, HttpServletRequest http, Runnable recheck, UUID reconciliation) {}

    /** Called only by the TEST Finance filter. Pin the exact read and original key until commit. */
    void bindReconciliationRead(String path) {
        var state = current.get();
        var http = financeRequest();
        var org = reconciliationOrganization();
        if (org == null) throw invalid();
        boolean keyed = path.endsWith("/receipt");
        var original = originalKey(http, keyed);
        Runnable check = () -> {
            if (!"POST".equals(http.getMethod()) || !(http.getContextPath() + path).equals(http.getRequestURI())
                    || !Objects.equals(original, originalKey(http, keyed))) throw invalid();
        };
        check.run();
        current.set(new State(state.request(), state.session(), http, check, org));
    }

    UUID boundReconciliationOrganization() {
        var state = current.get();
        if (state == null || state.reconciliation() == null) throw invalid();
        state.recheck().run();
        return state.reconciliation();
    }

    UUID reconciliationOrganization() {
        var http = financeRequest();
        var path = http.getRequestURI().substring(http.getContextPath().length());
        String prefix = "/api/v1/finance-operations/organizations/";
        if (!"POST".equals(http.getMethod()) || !path.startsWith(prefix)) return null;
        int end = path.indexOf('/', prefix.length());
        if (end != prefix.length() + 36 || !java.util.Set.of("/reconciliation/receipt",
                "/reconciliation/history", "/reconciliation/exceptions").contains(path.substring(end))) return null;
        String value = path.substring(prefix.length(), end);
        try {
            UUID org = UUID.fromString(value);
            return org.toString().equals(value) && !org.equals(new UUID(0,0)) ? org : null;
        } catch (IllegalArgumentException invalid) { return null; }
    }

    void bindCashierAssignment(String path, java.util.function.BooleanSupplier enabled) {
        var state = current.get();
        if (state == null || !"__Host-argopost.ops.csrf".equals(csrfCookie)) throw invalid();
        var http = state.http();
        boolean keyed = path.endsWith("/confirm") || path.endsWith("/receipt");
        var original = originalKey(http, keyed);
        Runnable check = () -> {
            if (!enabled.getAsBoolean() || !"POST".equals(http.getMethod())
                    || !(http.getContextPath() + path).equals(http.getRequestURI())
                    || !Objects.equals(original, originalKey(http, keyed))) throw invalid();
        };
        check.run();
        current.set(new State(state.request(), state.session(), http, check, null));
    }
    private final ThreadLocal<State> current=new ThreadLocal<>();
    private final IdentityBrowserState browser;
    private final String origin;
    private final String csrfCookie;
    public ProductionStaffRequestAdmission(IdentityBrowserState browser,String origin) {
        this(browser,origin,false);
    }
    public ProductionStaffRequestAdmission(IdentityBrowserState browser,String origin,boolean operations) {
        this(browser,origin,operations?"__Host-argopost.ops.csrf":"__Host-argopost.staff.csrf");
    }
    private ProductionStaffRequestAdmission(IdentityBrowserState browser,String origin,String csrfCookie) {
        this.csrfCookie=csrfCookie;this.browser=Objects.requireNonNull(browser);this.origin=ProductionCustomerRequestAdmission.requireOrigin(origin);
    }
    public static ProductionStaffRequestAdmission pricing(IdentityBrowserState browser,String origin) {
        return new ProductionStaffRequestAdmission(browser,origin,"__Host-argopost.pricing.csrf");
    }
    public static ProductionStaffRequestAdmission finance(IdentityBrowserState browser,String origin) {
        return new ProductionStaffRequestAdmission(browser,origin,"__Host-argopost.finance.csrf");
    }
    AutoCloseable enter(UUID request,String access,UUID session,HttpServletRequest http) {
        if(request==null || access==null || session==null || http==null || current.get()!=null)throw invalid();
        current.set(new State(new Request(request,access),session,http,() -> {},null));return current::remove;
    }
    @Override public Request current(){State state=current.get();if(state==null)throw invalid();return state.request();}
    /** The isolated Cashier issuer requires the Finance cookie even for receipt lookups. */
    public void authorizeCashier(UUID request, UUID session) {
        if (!"__Host-argopost.finance.csrf".equals(csrfCookie)) throw invalid();
        authorize(request, session);
        var http = current.get().http();
        if ("GET".equals(http.getMethod())) {
            if (!Collections.list(http.getHeaders("Origin")).equals(java.util.List.of(origin))) throw invalid();
            browser.verify(ProductionAuthenticationHttp.cookie(http, csrfCookie),
                    ProductionAuthenticationHttp.single(http, "X-CSRF-Token"), session, false);
        } else if (!"POST".equals(http.getMethod())) throw invalid();
    }

    /** Only this exact JSON read can enter the isolated Cashier issuer. */
    static UUID journalStation(HttpServletRequest http) {
        return station(http, "/remittances/journal");
    }

    private static UUID station(HttpServletRequest http, String suffix) {
        if (!"POST".equals(http.getMethod())) return null;
        String uri = http.getRequestURI().substring(http.getContextPath().length());
        String prefix = "/api/v1/finance-operations/sites/";
        if (!uri.startsWith(prefix) || !uri.endsWith(suffix)
                || uri.length() != prefix.length() + 36 + suffix.length()) return null;
        String raw = uri.substring(prefix.length(), prefix.length() + 36);
        try {
            var id = UUID.fromString(raw);
            return id.toString().equals(raw) && !id.equals(new UUID(0, 0)) ? id : null;
        } catch (IllegalArgumentException malformed) { return null; }
    }

    static Operation countOperation(HttpServletRequest http) {
        if (station(http, "/remittances/count/preview") != null) return Operation.PREVIEW;
        if (station(http, "/remittances/count/confirm") != null) return Operation.CONFIRM;
        if (station(http, "/remittances/count/receipt") != null) return Operation.RECEIPT;
        return null;
    }

    static OpeningOperation openingOperation(HttpServletRequest http) {
        if (station(http, "/remittances/opening/current") != null) return OpeningOperation.CURRENT;
        if (station(http, "/remittances/opening/confirm") != null) return OpeningOperation.CONFIRM;
        if (station(http, "/remittances/opening/receipt") != null) return OpeningOperation.RECEIPT;
        return null;
    }

    public OpeningRequest requestedOpening() {
        var http = financeRequest();
        var op = openingOperation(http);
        if (op == null) throw invalidMetadata();
        var site = station(http, "/remittances/opening/" + op.name().toLowerCase(java.util.Locale.ROOT));
        return new OpeningRequest(op, site, originalKey(http, op != OpeningOperation.CURRENT));
    }

    static ClosingOperation closingOperation(HttpServletRequest http) {
        if (station(http, "/remittances/closing/review") != null) return ClosingOperation.REVIEW;
        if (station(http, "/remittances/closing/confirm") != null) return ClosingOperation.CONFIRM;
        if (station(http, "/remittances/closing/receipt") != null) return ClosingOperation.RECEIPT;
        return null;
    }

    public ClosingRequest requestedClosing() {
        var http = financeRequest();
        var op = closingOperation(http);
        if (op == null) throw invalidMetadata();
        var site = station(http, "/remittances/closing/" + op.name().toLowerCase(java.util.Locale.ROOT));
        return new ClosingRequest(op, site, originalKey(http, op != ClosingOperation.REVIEW));
    }

    static HolderOperation holderOperation(HttpServletRequest http) {
        if (station(http, "/remittances/holder") != null) return HolderOperation.DECLARE;
        if (station(http, "/remittances/holder/receipt") != null) return HolderOperation.RECEIPT;
        return null;
    }

    public HolderRequest requestedHolder() {
        var http = financeRequest();
        var operation = holderOperation(http);
        if (operation == null) throw invalidMetadata();
        String suffix = operation == HolderOperation.DECLARE ? "/remittances/holder" : "/remittances/holder/receipt";
        return new HolderRequest(operation, station(http, suffix), originalKey(http, true));
    }

    public CountRequest requestedCount() {
        var http = financeRequest();
        var op = countOperation(http);
        if (op == null) throw invalidMetadata();
        var site = station(http, "/remittances/count/" + op.name().toLowerCase(java.util.Locale.ROOT));
        return new CountRequest(op, site, originalKey(http, op != Operation.PREVIEW));
    }

    private HttpServletRequest financeRequest() {
        var state = current.get();
        if (state == null || !"__Host-argopost.finance.csrf".equals(csrfCookie)) throw invalid();
        return state.http();
    }

    private static UUID originalKey(HttpServletRequest http, boolean keyed) {
        var keys = Collections.list(http.getHeaders("Idempotency-Key"));
        if (http.getQueryString() != null || !http.getParameterMap().isEmpty()
                || http.getHeader("If-Match") != null || http.getContentType() == null
                || Collections.list(http.getHeaders("Content-Type")).size() != 1
                || !"application/json".equalsIgnoreCase(http.getContentType().split(";", 2)[0].trim())
                || keys.size() != (keyed ? 1 : 0)) throw invalidMetadata();
        try {
            UUID key = keys.isEmpty() ? null : UUID.fromString(keys.getFirst());
            if (key != null && (!key.toString().equals(keys.getFirst()) || key.equals(new UUID(0,0))))
                throw invalidMetadata();
            return key;
        } catch (IllegalArgumentException malformed) { throw invalidMetadata(); }
    }

    private static IdentityCommandFailure invalidMetadata() {
        return new IdentityCommandFailure(IdentityCommandFailure.Code.VALIDATION_FAILED);
    }

    public UUID requestedJournalStation() {
        var state = current.get();
        if (state == null || !"__Host-argopost.finance.csrf".equals(csrfCookie)) throw invalid();
        var http = state.http();
        var station = journalStation(http);
        if (station == null || http.getQueryString() != null || !http.getParameterMap().isEmpty()
                || http.getHeader("Idempotency-Key") != null || http.getHeader("If-Match") != null
                || http.getContentType() == null
                || !"application/json".equalsIgnoreCase(http.getContentType().split(";", 2)[0].trim()))
            throw new IdentityCommandFailure(IdentityCommandFailure.Code.VALIDATION_FAILED);
        return station;
    }

    @Override public void authorize(UUID request,UUID session) {
        State state=current.get();if(state==null || !state.request().requestId().equals(request) || !state.session().equals(session))throw invalid();
        state.recheck().run();
        var http=state.http();boolean mutation=!http.getMethod().equals("GET");
        var origins=Collections.list(http.getHeaders("Origin"));var bearers=Collections.list(http.getHeaders("Authorization"));
        if(!http.isSecure() || http.getParameter("access_token")!=null || origins.size()>1 || mutation&&origins.size()!=1
            || !origins.isEmpty()&&!origin.equals(origins.getFirst()) || bearers.size()!=1
            || !bearers.getFirst().regionMatches(true,0,"Bearer ",0,7) || !bearers.getFirst().substring(7).equals(state.request().encodedAccess()))throw invalid();
        if(mutation)browser.verify(ProductionAuthenticationHttp.cookie(http,csrfCookie),ProductionAuthenticationHttp.single(http,"X-CSRF-Token"),session,false);
    }
    private static IdentityCommandFailure invalid(){return new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);}
}
