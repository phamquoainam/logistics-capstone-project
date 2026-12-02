package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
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
    public record Services(FinanceChargesAdmission admission,StaffRequestContext requests,ProductionFinanceChargesGuard guard,StaffInvitationDeliveryWorker delivery){}
    public static Services create(DataSource source,ProductionAccessTokens tokens,InvitationProtection protection,
        IdentityRateLimiter limiter,SmtpCustomerDelivery transport,String origin,String environment,Clock clock,BooleanSupplier available){
        var browser=new JdbcIdentityBrowserState(source,IdentitySessionStorage.FINANCE);
        var sessionAdmission=new ProductionSessionAdmission(browser,limiter,false,"FINANCE:");
        var sessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.FINANCE),new ProtectedSessionCredentials(),sessionAdmission,clock);
        var requestAdmission=ProductionStaffRequestAdmission.finance(browser,origin);
        CustomerAccessVerifier verifier=encoded->{var c=tokens.verify(encoded);return new CustomerAccessVerifier.Claim(c.sessionId(),c.accountId(),c.authVersion(),c.issuedAt(),c.expiresAt());};
        var admission=new JdbcFinanceChargesAdmission(source,verifier,requestAdmission,clock,environment);
        var auth=new ProductionAuthenticationHttp(sessions,sessionAdmission,browser,limiter,tokens,origin,clock,ProductionAuthenticationHttp.Transport.FINANCE);
        var activation=JdbcStaffInvitationActivation.finance(source,protection,clock);
        var outbox=JdbcInvitationOutbox.finance(source,protection,new JdbcInvitationOutbox.Policy(3,java.time.Duration.ofSeconds(30),java.time.Duration.ofSeconds(30)),clock);
        return new Services(admission,requestAdmission,new ProductionFinanceChargesGuard(tokens,requestAdmission,admission,admission::authenticate,auth,activation,browser,limiter,origin,environment,available),StaffInvitationDeliveryWorker.finance(outbox,transport,available));
    }
}
