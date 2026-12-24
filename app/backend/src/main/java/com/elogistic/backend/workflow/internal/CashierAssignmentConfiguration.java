package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CashierShiftStations;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.finance.CashierShiftPeople;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;

/** Reuses the accepted Station Manager workflow with the installed TEST person source. */
@Configuration(proxyBeanMethods=false)
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.cashier-assignment-enabled",havingValue="true")
public class CashierAssignmentConfiguration {
    @Bean
    CashierAssignmentWorkflow cashierAssignmentWorkflow(OperationalStaffAdmission managers,
            CashierAdmission.Journal cashiers, CashierShiftStations stations,
            CashierShiftPeople.Directory people, RemittanceWorkflow remittance) {
        return new StationCashierAssignmentWorkflow(
                new CashierShiftWorkflow(managers,cashiers,stations,people,remittance));
    }
}
