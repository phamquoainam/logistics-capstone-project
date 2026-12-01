package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.identity.internal.web.*;
import java.time.Clock;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;

/** One DataSource and existing Identity algorithms; no operator credential or provisioning port in runtime. */
public final class ProductionPricingComposition {
    private ProductionPricingComposition(){}
    public record Services(PricingPublicationAdmission admission,StaffRequestContext requests,ProductionPricingGuard guard,StaffInvitationDeliveryWorker delivery){}
    public static Services create(DataSource source,ProductionAccessTokens tokens,InvitationProtection protection,
        IdentityRateLimiter limiter,SmtpCustomerDelivery transport,String origin,String environment,Clock clock,BooleanSupplier available){
        var browser=new JdbcIdentityBrowserState(source,IdentitySessionStorage.PRICING);
        var sessionAdmission=new ProductionSessionAdmission(browser,limiter,false,"PRICING:");
        var sessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.PRICING),new ProtectedSessionCredentials(),sessionAdmission,clock);
        var requestAdmission=ProductionStaffRequestAdmission.pricing(browser,origin);
        CustomerAccessVerifier verifier=encoded->{var c=tokens.verify(encoded);return new CustomerAccessVerifier.Claim(c.sessionId(),c.accountId(),c.authVersion(),c.issuedAt(),c.expiresAt());};
        var admission=new JdbcPricingPublicationAdmission(source,verifier,requestAdmission,clock,environment);
        var auth=new ProductionAuthenticationHttp(sessions,sessionAdmission,browser,limiter,tokens,origin,clock,ProductionAuthenticationHttp.Transport.PRICING);
        var activation=JdbcStaffInvitationActivation.pricing(source,protection,clock);
        var outbox=JdbcInvitationOutbox.pricing(source,protection,new JdbcInvitationOutbox.Policy(3,java.time.Duration.ofSeconds(30),java.time.Duration.ofSeconds(30)),clock);
        return new Services(admission,requestAdmission,new ProductionPricingGuard(tokens,requestAdmission,admission,admission::authenticate,auth,activation,browser,limiter,origin,environment,available),StaffInvitationDeliveryWorker.pricing(outbox,transport,available));
    }
}
