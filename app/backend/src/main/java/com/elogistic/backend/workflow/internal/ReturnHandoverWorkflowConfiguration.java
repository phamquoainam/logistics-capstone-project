package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.ReturnHandovers;
import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.orders.api.ReturnHandoverReads;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** The host must provide genuine owning Orders coverage/approval; there is no fallback issuer. */
@Configuration(proxyBeanMethods=false)
@Profile("customer & identity & postgres & test & !prod & !production & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.return-handover-enabled",havingValue="true")
public class ReturnHandoverWorkflowConfiguration {
    @Bean ReturnHandoverWorkflow returnHandoverWorkflow(DataSource source,CustomerAdmission customers,
            OperationalStaffAdmission operations,ReturnHandoverReads.Approval approvals,ReturnHandovers handovers) {
        return new ReturnHandoverWorkflow(source,customers,operations,approvals,handovers);
    }
}
