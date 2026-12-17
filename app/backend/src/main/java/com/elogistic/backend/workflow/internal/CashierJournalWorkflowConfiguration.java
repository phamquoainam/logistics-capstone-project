package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Share the existing Courier and FINANCE Station issuer. No new session or command transport. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.cashier-journal-enabled", havingValue = "true")
public class CashierJournalWorkflowConfiguration {
    @Bean
    RemittanceWorkflow remittanceWorkflow(CourierAdmission courier, CashierAdmission.Journal journal,
                                           RemittanceStations stations) {
        return new RemittanceWorkflow(courier, journal, stations);
    }
}
