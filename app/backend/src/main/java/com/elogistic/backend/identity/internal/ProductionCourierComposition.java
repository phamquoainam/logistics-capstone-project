package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.identity.internal.web.*;
import java.time.Clock;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;

/** Fixed native composition of the existing Identity engines. No browser credential store. */
public final class ProductionCourierComposition {
    private ProductionCourierComposition(){}
    public record Services(CourierAdmission admission,StaffRequestContext requests,ProductionCourierGuard guard,StaffInvitationDeliveryWorker delivery,StaffInvitationDeliveryWorker recoveryDelivery){}
    public static Services create(DataSource source,ProductionAccessTokens tokens,InvitationProtection protection,
            IdentityRateLimiter limiter,SmtpCustomerDelivery transport,Clock clock,BooleanSupplier available){
        return create(source, tokens, protection, limiter, transport, clock, available,
            com.elogistic.backend.identity.internal.domain.IdentitySession.ABSOLUTE);
    }
    static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, Clock clock, BooleanSupplier available,
            Duration lifetime) {
        return create(source, tokens, protection, limiter, transport, clock, available, lifetime, () -> false);
    }
    static Services create(DataSource source, ProductionAccessTokens tokens, InvitationProtection protection,
            IdentityRateLimiter limiter, SmtpCustomerDelivery transport, Clock clock, BooleanSupplier available,
            Duration lifetime, BooleanSupplier teamRead) {
        var requests=new ProductionCourierRequestAdmission(limiter);
        var sessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),requests,clock,lifetime);
        CustomerAccessVerifier verifier=encoded->{var claim=tokens.verify(encoded);return new CustomerAccessVerifier.Claim(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt());};
        var admission=new JdbcCourierAdmission(source,verifier,requests,clock,teamRead);
        var authentication=new ProductionCourierAuthenticationHttp(sessions,JdbcStaffInvitationActivation.courier(source,protection,clock),new JdbcCourierRecovery(source,protection,clock),limiter,tokens,clock);
        var outbox=JdbcInvitationOutbox.courier(source,protection,new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(30)),clock);
        var recoveryOutbox=JdbcInvitationOutbox.courierRecovery(source,protection,new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(30)),clock);
        return new Services(admission,requests,new ProductionCourierGuard(tokens,requests,admission,authentication,available),StaffInvitationDeliveryWorker.courier(outbox,transport,available),StaffInvitationDeliveryWorker.courierRecovery(recoveryOutbox,transport,available));
    }
}
