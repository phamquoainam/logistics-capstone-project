package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.StationHandbackReads;
import com.elogistic.backend.identity.api.customer.CustomerRecipientEligibility;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients;
import com.elogistic.backend.orders.api.*;
import java.util.UUID;
import java.util.function.BiFunction;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;

/** Composes owning providers only. No grant, case duty, coverage capture or mandate is issued. */
@Configuration(proxyBeanMethods=false)
@Profile("customer & identity & postgres & test & !prod & !production & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.return-handover-enabled",havingValue="true")
public class ReturnSourceWorkflowConfiguration {
    @Bean ReturnHandoverReads.RequesterAccess returnRequester(DataSource source,CustomerRecipientEligibility identities,
            BusinessWorkspaces merchants,ShipmentNoticeRecipients owners) {
        return new BusinessReturnRequester(source,identities,merchants,owners);
    }
    @Bean StationReturnApprovalWorkflow stationReturnApprovalWorkflow(DataSource source,OperationalStaffAdmission operations,
            RequestedReturns requests,ReturnApprovals approvals,ReturnApprovals.Eligibility eligibility,
            BiFunction<OpsAccess,UUID,StationHandbackReads> returnStationReads) {
        return new StationReturnApprovalWorkflow(source,operations,requests,approvals,eligibility,returnStationReads);
    }
    @Bean StationReturnPlanningWorkflow stationReturnPlanningWorkflow(DataSource source,OperationalStaffAdmission operations,
            ReturnHandoverReads.Approval approvals,ReturnRoutingReads.Services services,
            com.elogistic.backend.dispatch.api.StationInventory inventory,com.elogistic.backend.orders.api.StationParcelReads parcels,
            com.elogistic.backend.merchant.api.OperationsCoverageReads coverage,
            com.elogistic.backend.dispatch.api.StationNetworkRoutes network,com.elogistic.backend.dispatch.api.StationSorting sorting,
            com.elogistic.backend.dispatch.api.StationManifest manifests,com.elogistic.backend.dispatch.api.LinehaulPlanning planning,
            BiFunction<OpsAccess,UUID,StationHandbackReads> returnStationReads) {
        return new StationReturnPlanningWorkflow(source,operations,approvals,services,inventory,parcels,coverage,network,
                sorting,manifests,planning,returnStationReads);
    }
}
