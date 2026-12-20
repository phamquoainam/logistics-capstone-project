package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.api.PickupStationReceiving;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = "shipping.pilot.pickup-receiving-enabled", havingValue = "true")
public class PickupReceivingWorkflowConfiguration {
    @Bean
    PickupReceivingWorkflow pickupReceivingWorkflow(DataSource source, OperationalStaffAdmission ops,
                                                     PickupStationReceiving receiving, CarrierNetworkReads network) {
        return new PickupReceivingWorkflow(ops, receiving, network, PickupRequestLock.change(source));
    }
}
