package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts;
import com.elogistic.backend.dispatch.api.DestinationDeliveryEligibility;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** Uses owning activation/expected-policy configuration; creates no fallback provider or authority. */
@Configuration @Profile("customer & identity")
public class DestinationDeliveryEligibilityConfiguration {
    @Bean DestinationDeliveryEligibility destinationDeliveryEligibility(DestinationDeliveryFacts physical,
            StationParcelReads labels, StationParcelRoutingReads routing, DeliveryRestrictionReads restrictions,
            ObjectProvider<CurrentDeliveryFacts> current, Environment environment, ObjectProvider<CodDispatchChecks> cod) {
        String reference = environment.getProperty("shipping.pilot.delivery-restrictions-policy-reference", "");
        String version = environment.getProperty("shipping.pilot.delivery-restrictions-policy-version", "");
        DeliveryRestrictionReads.Policy expected = reference.isBlank() || version.isBlank() ? null
                : new DeliveryRestrictionReads.Policy(reference, version);
        return new DestinationDeliveryEligibilityWorkflow(physical, labels, routing, restrictions, expected, current.getIfAvailable(), cod.getIfAvailable());
    }
}
