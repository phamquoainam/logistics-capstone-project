package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration
@Profile("customer & identity")
public class DeliveryAssignmentWorkflowConfiguration {
    @Bean DeliveryAssignmentCommands deliveryAssignmentCommands(DeliveryAssignments assignments,DestinationDeliveryFacts physical,
            StationParcelRoutingReads routing,DeliveryRestrictionReads restrictions,TerminalDeliveryFacts terminal,Environment environment,
            Optional<DeliveryAssignmentGroups> groups){
        String reference=environment.getProperty("shipping.pilot.delivery-restrictions-policy-reference","");
        String version=environment.getProperty("shipping.pilot.delivery-restrictions-policy-version","");
        var policy=reference.isBlank()||version.isBlank()?null:new DeliveryRestrictionReads.Policy(reference,version);
        return new DeliveryAssignmentCommands(assignments,physical,routing,restrictions,policy,terminal,groups);
    }
}
