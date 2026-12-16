package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.dispatch.api.PickupEligibility;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Collection verifies the booked route. It cannot select a Courier or allocate capacity. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = "shipping.pilot.courier-pickup-command-enabled", havingValue = "true")
public class CourierPickupWorkflowConfiguration {
    @Bean
    PickupAssignmentHistory.Change courierPickupLock(DataSource source) {
        return PickupRequestLock.change(source);
    }

    @Bean
    PickupEligibility courierPickupEligibility(OperationsCoverageReads coverage, CarrierNetworkReads network) {
        return new PickupDispatchContext(coverage, network, Optional::empty);
    }
}
