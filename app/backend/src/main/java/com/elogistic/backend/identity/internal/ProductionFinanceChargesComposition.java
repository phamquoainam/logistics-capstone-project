package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.identity.internal.web.*;
import java.time.Clock;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;

/** One DataSource and existing Identity algorithms; no operator credential or provisioning port in runtime. */
public final class ProductionFinanceChargesComposition {
    private ProductionFinanceChargesComposition(){}
    public record Services(FinanceChargesAdmission admission,StaffRequestContext requests,ProductionFinanceChargesGuard guard,StaffInvitationDeliveryWorker delivery,
                           CashierAdmission.Journal journal, CashierAdmission.Count count, CashierAdmission.Opening opening, CashierAdmission.Closing closing,
                           CashierAdmission.Holder holder) {
        public Services(FinanceChargesAdmission admission, StaffRequestContext requests,
                        ProductionFinanceChargesGuard guard, StaffInvitationDeliveryWorker delivery) {
            this(admission, requests, guard, delivery, null, null, null, null, null);
        }
    }
    public static Services create(DataSource source,ProductionAccessTokens tokens,InvitationProtection protection,
        IdentityRateLimiter limiter,SmtpCustomerDelivery transport,String origin,String environment,Clock clock,BooleanSupplier available){
        return create(source,tokens,protection,limiter,transport,origin,environment,clock,available,()->false);
    }
    public static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, String origin, String environment,
            Clock clock, BooleanSupplier available, BooleanSupplier journalEnabled) {
        return create(source, tokens, protection, limiter, transport, origin, environment, clock, available,
                journalEnabled, () -> false);
    }
    public static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, String origin, String environment,
            Clock clock, BooleanSupplier available, BooleanSupplier journalEnabled, BooleanSupplier countEnabled) {
        return create(source, tokens, protection, limiter, transport, origin, environment, clock, available,
                journalEnabled, countEnabled, () -> false);
    }
    public static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, String origin, String environment,
            Clock clock, BooleanSupplier available, BooleanSupplier journalEnabled, BooleanSupplier countEnabled,
            BooleanSupplier openingEnabled) {
        return create(source, tokens, protection, limiter, transport, origin, environment, clock, available,
                journalEnabled, countEnabled, openingEnabled, () -> false);
    }
    public static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, String origin, String environment,
            Clock clock, BooleanSupplier available, BooleanSupplier journalEnabled, BooleanSupplier countEnabled,
            BooleanSupplier openingEnabled, BooleanSupplier closingEnabled) {
        return create(source, tokens, protection, limiter, transport, origin, environment, clock, available,
                journalEnabled, countEnabled, openingEnabled, closingEnabled, () -> false);
    }
    public static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, String origin, String environment,
            Clock clock, BooleanSupplier available, BooleanSupplier journalEnabled, BooleanSupplier countEnabled,
            BooleanSupplier openingEnabled, BooleanSupplier closingEnabled, BooleanSupplier holderEnabled) {
        return create(source, tokens, protection, limiter, transport, origin, environment, clock, available,
                journalEnabled, countEnabled, openingEnabled, closingEnabled, holderEnabled, () -> false);
    }
    public static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, String origin, String environment,
            Clock clock, BooleanSupplier available, BooleanSupplier journalEnabled, BooleanSupplier countEnabled,
            BooleanSupplier openingEnabled, BooleanSupplier closingEnabled, BooleanSupplier holderEnabled,
            BooleanSupplier reconciliationReadEnabled) {
        return create(source, tokens, protection, limiter, transport, origin, environment, clock, available,
                journalEnabled, countEnabled, openingEnabled, closingEnabled, holderEnabled, reconciliationReadEnabled,
                () -> false, () -> false, () -> false);
    }
    public static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, String origin, String environment,
            Clock clock, BooleanSupplier available, BooleanSupplier journalEnabled, BooleanSupplier countEnabled,
            BooleanSupplier openingEnabled, BooleanSupplier closingEnabled, BooleanSupplier holderEnabled,
            BooleanSupplier reconciliationReadEnabled, BooleanSupplier previewEnabled,
            BooleanSupplier closeEnabled, BooleanSupplier settlementPreviewEnabled) {
        return create(source, tokens, protection, limiter, transport, origin, environment, clock, available,
                journalEnabled, countEnabled, openingEnabled, closingEnabled, holderEnabled, reconciliationReadEnabled,
                previewEnabled, closeEnabled, settlementPreviewEnabled, () -> false);
    }

    /** TEST host supplies finance.settlement.history.enabled independently of preview. */
    public static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, String origin, String environment,
            Clock clock, BooleanSupplier available, BooleanSupplier journalEnabled, BooleanSupplier countEnabled,
            BooleanSupplier openingEnabled, BooleanSupplier closingEnabled, BooleanSupplier holderEnabled,
            BooleanSupplier reconciliationReadEnabled, BooleanSupplier previewEnabled,
            BooleanSupplier closeEnabled, BooleanSupplier settlementPreviewEnabled,
            BooleanSupplier settlementHistoryEnabled) {
        return create(source, tokens, protection, limiter, transport, origin, environment, clock, available,
                journalEnabled, countEnabled, openingEnabled, closingEnabled, holderEnabled, reconciliationReadEnabled,
                previewEnabled, closeEnabled, settlementPreviewEnabled, settlementHistoryEnabled, () -> false, () -> false);
    }

    /** Separate TEST switches for receipt recovery and preparation. Neither permits approval or payout. */
    public static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, String origin, String environment,
            Clock clock, BooleanSupplier available, BooleanSupplier journalEnabled, BooleanSupplier countEnabled,
            BooleanSupplier openingEnabled, BooleanSupplier closingEnabled, BooleanSupplier holderEnabled,
            BooleanSupplier reconciliationReadEnabled, BooleanSupplier previewEnabled, BooleanSupplier closeEnabled,
            BooleanSupplier settlementPreviewEnabled, BooleanSupplier settlementHistoryEnabled,
            BooleanSupplier settlementReceiptEnabled, BooleanSupplier settlementPrepareEnabled) {
        return create(source, tokens, protection, limiter, transport, origin, environment, clock, available,
                journalEnabled, countEnabled, openingEnabled, closingEnabled, holderEnabled, reconciliationReadEnabled,
                previewEnabled, closeEnabled, settlementPreviewEnabled, settlementHistoryEnabled,
                settlementReceiptEnabled, settlementPrepareEnabled, () -> false, () -> false, () -> false);
    }

    public static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, String origin, String environment,
            Clock clock, BooleanSupplier available, BooleanSupplier journalEnabled, BooleanSupplier countEnabled,
            BooleanSupplier openingEnabled, BooleanSupplier closingEnabled, BooleanSupplier holderEnabled,
            BooleanSupplier reconciliationReadEnabled, BooleanSupplier previewEnabled, BooleanSupplier closeEnabled,
            BooleanSupplier settlementPreviewEnabled, BooleanSupplier settlementHistoryEnabled,
            BooleanSupplier settlementReceiptEnabled, BooleanSupplier settlementPrepareEnabled,
            BooleanSupplier settlementApproveEnabled, BooleanSupplier settlementPayoutEnabled,
            BooleanSupplier controlsEnabled) {
        return create(source,tokens,protection,limiter,transport,origin,environment,clock,available,
            journalEnabled,countEnabled,openingEnabled,closingEnabled,holderEnabled,reconciliationReadEnabled,
            previewEnabled,closeEnabled,settlementPreviewEnabled,settlementHistoryEnabled,settlementReceiptEnabled,
            settlementPrepareEnabled,settlementApproveEnabled,settlementPayoutEnabled,controlsEnabled,()->false,()->false);
    }

    public static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, String origin, String environment,
            Clock clock, BooleanSupplier available, BooleanSupplier journalEnabled, BooleanSupplier countEnabled,
            BooleanSupplier openingEnabled, BooleanSupplier closingEnabled, BooleanSupplier holderEnabled,
            BooleanSupplier reconciliationReadEnabled, BooleanSupplier previewEnabled, BooleanSupplier closeEnabled,
            BooleanSupplier settlementPreviewEnabled, BooleanSupplier settlementHistoryEnabled,
            BooleanSupplier settlementReceiptEnabled, BooleanSupplier settlementPrepareEnabled,
            BooleanSupplier settlementApproveEnabled, BooleanSupplier settlementPayoutEnabled,
            BooleanSupplier controlsEnabled,BooleanSupplier reviewsEnabled,BooleanSupplier freightEnabled, BooleanSupplier... exceptions) {
        if (exceptions.length>2) throw new IllegalArgumentException();
        BooleanSupplier resolution=exceptions.length>0 ? exceptions[0] : ()->false;
        BooleanSupplier corrections=exceptions.length==2 ? exceptions[1] : ()->false;
        var browser=new JdbcIdentityBrowserState(source,IdentitySessionStorage.FINANCE);
        var sessionAdmission=new ProductionSessionAdmission(browser,limiter,false,"FINANCE:");
        var sessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.FINANCE),new ProtectedSessionCredentials(),sessionAdmission,clock);
        var requestAdmission=ProductionStaffRequestAdmission.finance(browser,origin);
        CustomerAccessVerifier verifier=encoded->{var c=tokens.verify(encoded);return new CustomerAccessVerifier.Claim(c.sessionId(),c.accountId(),c.authVersion(),c.issuedAt(),c.expiresAt());};
        var admission=new JdbcFinanceChargesAdmission(source,verifier,requestAdmission,clock,environment);
        var auth=new ProductionAuthenticationHttp(sessions,sessionAdmission,browser,limiter,tokens,origin,clock,ProductionAuthenticationHttp.Transport.FINANCE);
        var activation=JdbcStaffInvitationActivation.finance(source,protection,clock);
        var outbox=JdbcInvitationOutbox.finance(source,protection,new JdbcInvitationOutbox.Policy(3,java.time.Duration.ofSeconds(30),java.time.Duration.ofSeconds(30)),clock);
        CashierAdmission.Journal journal = null;
        if ("TEST".equals(environment) && journalEnabled.getAsBoolean()) {
            var issuer = JdbcFinanceChargesAdmission.cashier(source, verifier, (request, session) -> {
                if (!available.getAsBoolean() || !journalEnabled.getAsBoolean())
                    throw new FinanceChargesAdmission.Failure(FinanceChargesAdmission.Code.AUTHORITY_REQUIRED);
                requestAdmission.requestedJournalStation();
                requestAdmission.authorizeCashier(request, session);
            }, clock);
            journal = new CashierAdmission.Journal() {
                public java.util.UUID requestedStation() { return requestAdmission.requestedJournalStation(); }
                public <T> T execute(String encoded, java.util.UUID request, java.util.function.Function<Session,T> work) {
                    return issuer.execute(encoded, request, work);
                }
            };
        }
        CashierAdmission.Count count = null;
        if ("TEST".equals(environment) && countEnabled.getAsBoolean()) {
            // Keep the original route, Station and key bound through the transaction's final check.
            count = expected -> JdbcFinanceChargesAdmission.cashier(source, verifier, (request, session) -> {
                if (!available.getAsBoolean() || !countEnabled.getAsBoolean()
                        || !requestAdmission.requestedCount().equals(expected))
                    throw new FinanceChargesAdmission.Failure(FinanceChargesAdmission.Code.AUTHORITY_REQUIRED);
                requestAdmission.authorizeCashier(request, session);
            }, clock);
        }
        CashierAdmission.Opening opening = null;
        if ("TEST".equals(environment) && openingEnabled.getAsBoolean()) {
            opening = expected -> JdbcFinanceChargesAdmission.cashier(source, verifier, (request, session) -> {
                if (!available.getAsBoolean() || !openingEnabled.getAsBoolean()
                        || !requestAdmission.requestedOpening().equals(expected))
                    throw new FinanceChargesAdmission.Failure(FinanceChargesAdmission.Code.AUTHORITY_REQUIRED);
                requestAdmission.authorizeCashier(request, session);
            }, clock);
        }
        CashierAdmission.Closing closing = null;
        if ("TEST".equals(environment) && closingEnabled.getAsBoolean()) {
            closing = expected -> JdbcFinanceChargesAdmission.cashier(source, verifier, (request, session) -> {
                if (!available.getAsBoolean() || !closingEnabled.getAsBoolean()
                        || !requestAdmission.requestedClosing().equals(expected))
                    throw new FinanceChargesAdmission.Failure(FinanceChargesAdmission.Code.AUTHORITY_REQUIRED);
                requestAdmission.authorizeCashier(request, session);
            }, clock);
        }
        CashierAdmission.Holder holder = null;
        if ("TEST".equals(environment) && holderEnabled.getAsBoolean()) {
            holder = expected -> JdbcFinanceChargesAdmission.cashier(source, verifier, (request, session) -> {
                if (!available.getAsBoolean() || !holderEnabled.getAsBoolean()
                        || !requestAdmission.requestedHolder().equals(expected))
                    throw new FinanceChargesAdmission.Failure(FinanceChargesAdmission.Code.AUTHORITY_REQUIRED);
                requestAdmission.authorizeCashier(request, session);
            }, clock);
        }
        CashierAdmission reconciliation = null;
        if ("TEST".equals(environment) && (reconciliationReadEnabled.getAsBoolean() || previewEnabled.getAsBoolean()
                || closeEnabled.getAsBoolean() || settlementPreviewEnabled.getAsBoolean()
                || settlementHistoryEnabled.getAsBoolean() || settlementReceiptEnabled.getAsBoolean()
                || settlementPrepareEnabled.getAsBoolean() || settlementApproveEnabled.getAsBoolean()
                || settlementPayoutEnabled.getAsBoolean() || controlsEnabled.getAsBoolean()
                || reviewsEnabled.getAsBoolean() || freightEnabled.getAsBoolean() || resolution.getAsBoolean()
                || corrections.getAsBoolean())) {
            reconciliation = JdbcFinanceChargesAdmission.cashier(source, verifier, (request, session) -> {
                if (!available.getAsBoolean())
                    throw new FinanceChargesAdmission.Failure(FinanceChargesAdmission.Code.AUTHORITY_REQUIRED);
                requestAdmission.authorizeCashier(request, session);
            }, clock);
        }
        var guard = new ProductionFinanceChargesGuard(tokens,requestAdmission,admission,admission::authenticate,
                auth,activation,browser,limiter,origin,environment,available,journalEnabled,journal,count,opening,closing,holder,reconciliation,
                reconciliationReadEnabled, previewEnabled, closeEnabled, settlementPreviewEnabled, settlementHistoryEnabled,
                settlementReceiptEnabled, settlementPrepareEnabled, settlementApproveEnabled, settlementPayoutEnabled,
                controlsEnabled,reviewsEnabled,freightEnabled,resolution,corrections);
        return new Services(admission, requestAdmission, guard,
                StaffInvitationDeliveryWorker.finance(outbox,transport,available), journal, count, opening, closing, holder);
    }
}
