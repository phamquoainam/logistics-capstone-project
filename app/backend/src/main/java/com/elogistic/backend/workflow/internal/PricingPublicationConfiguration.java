package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.merchant.api.customer.PilotCoverage;
import com.elogistic.backend.pricing.api.TariffPublicationExecution;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.*;

@Configuration @Profile("customer")
public class PricingPublicationConfiguration {
    @Bean TariffPublicationExecution tariffPublicationExecution(PricingPublicationAdmission admission,
            @Qualifier("pricingRequests") StaffRequestContext requests, PilotCoverage coverage) {
        return new PricingPublicationExecution(admission,requests,coverage);
    }
}
