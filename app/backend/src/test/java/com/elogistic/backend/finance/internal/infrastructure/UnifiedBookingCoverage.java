package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodBeneficiaryScope;
import javax.sql.DataSource;
import org.springframework.mock.env.MockEnvironment;

/** Bind the real persisted coverage writer without enabling any settlement actions. */
public final class UnifiedBookingCoverage {
    private UnifiedBookingCoverage() {}

    public static JdbcBusinessCodBookings bookings(DataSource source) {
        var env = new MockEnvironment()
                .withProperty("shipping.pilot.unified-cod-enabled","true")
                .withProperty("shipping.pilot.cod-review-coverage-enabled","true")
                .withProperty("shipping.pilot.environment","TEST")
                .withProperty("identity.finance-charges.environment","TEST")
                .withProperty("identity.finance-charges.enabled","true")
                .withProperty("customer.rollout","SANDBOX");
        CodBeneficiaryScope.PayoutPlan denied = (holder,owner,reviewer,actors,payer,assignment,version) -> {
            throw new AssertionError("Booking cannot authorize a payout");
        };
        var reviews = UnifiedCodConfiguration.persistentCodReviews(source,env,denied);
        var config = new UnifiedCodConfiguration(source,env,reviews,denied);
        return new JdbcBusinessCodBookings(source,"TEST",
                java.util.Optional.of(config.unifiedBookingEvidence(reviews)),true);
    }
}
