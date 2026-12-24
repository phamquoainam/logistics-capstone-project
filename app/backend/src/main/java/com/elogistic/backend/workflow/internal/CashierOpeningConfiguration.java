package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CashierShiftStations;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.finance.CashierAdmission.OpeningRequest;
import com.elogistic.backend.identity.api.finance.CashierAdmission.OpeningOperation;
import com.elogistic.backend.identity.api.finance.CashierShiftPeople;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Bind the assigned cashier and the exact operation. No assignment or closing command. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.cashier-opening-enabled", havingValue = "true")
public class CashierOpeningConfiguration {
    @Bean
    public CashierOpeningWorkflow cashierOpeningWorkflow(CashierAdmission.Opening issuer,
            CashierShiftStations stations, CashierShiftPeople people) {
        return new CashierOpeningWorkflow() {
            private <T> T execute(String token, UUID request, OpeningRequest binding, Work<T> work) {
                return CashierShiftWorkflow.open(issuer.bind(binding), stations, people, token,
                        request, binding.station(), work::apply);
            }
            public <T> T current(String token, UUID request, UUID station, Work<T> work) {
                return execute(token, request, new OpeningRequest(OpeningOperation.CURRENT, station, null), work);
            }
            public <T> T confirm(String token, UUID request, UUID station, UUID key, Work<T> work) {
                return execute(token, request, new OpeningRequest(OpeningOperation.CONFIRM, station, key), work);
            }
            public <T> T receipt(String token, UUID request, UUID station, UUID key, Work<T> work) {
                return execute(token, request, new OpeningRequest(OpeningOperation.RECEIPT, station, key), work);
            }
        };
    }
}
