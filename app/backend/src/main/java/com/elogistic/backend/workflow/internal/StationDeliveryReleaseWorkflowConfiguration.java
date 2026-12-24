package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.orders.api.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration @Profile("customer & identity")
public class StationDeliveryReleaseWorkflowConfiguration {
    @Bean StationDeliveryReleaseCommands stationDeliveryReleaseCommands(StationDeliveryRelease release,DeliveryAssignments assignments,
        StationParcelReads parcels,StationParcelRoutingReads routing,DeliveryRestrictionReads restrictions,TerminalDeliveryFacts terminal,Environment env,
        ObjectProvider<CodDispatchChecks> cod,ObjectProvider<FailedDeliveryCommands> failures) {
        String reference=env.getProperty("shipping.pilot.delivery-restrictions-policy-reference","");
        String version=env.getProperty("shipping.pilot.delivery-restrictions-policy-version","");
        var policy=reference.isBlank()||version.isBlank()?null:new DeliveryRestrictionReads.Policy(reference,version);
        return new StationDeliveryReleaseCommands(release,assignments,parcels,routing,restrictions,policy,terminal,cod.getIfAvailable(),
            java.util.Optional.ofNullable(failures.getIfAvailable()));
    }
}
