package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.FinanceChargeReads;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.BookingChargeFacts;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;

/** Disabled until the genuine Identity producer supplies its isolated request filter/context. */
@Configuration @Profile("customer")
@ConditionalOnProperty(name = "identity.finance-charges.enabled", havingValue = "true")
public class FinanceChargeConfiguration {
    @Bean FinanceChargeQueries financeChargeQueries(FinanceChargesAdmission admission,
            @Qualifier("financeRequests") StaffRequestContext requests, FinanceChargeReads charges, BookingChargeFacts bookings) {
        return new FinanceChargeQueries(admission, requests, charges, bookings);
    }
}
