package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.finance.CashierAdmission.ClosingRequest;
import com.elogistic.backend.identity.api.finance.CashierAdmission.ClosingOperation;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** No general-purpose session or shift command is exposed by the closing adapter. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.cashier-closing-enabled", havingValue = "true")
public class CashierClosingConfiguration {
    @Bean
    public CashierClosingWorkflow cashierClosingWorkflow(CashierAdmission.Closing issuer, RemittanceStations stations,
                                                    CourierAdmission courier) {
        return new CashierClosingWorkflow() {
            private RemittanceWorkflow bind(ClosingOperation operation, UUID station, UUID key) {
                return new RemittanceWorkflow(courier, issuer.bind(new ClosingRequest(operation, station, key)), stations);
            }

            public <T> T review(String encoded, UUID request, UUID station, RemittanceWorkflow.Work<T> work) {
                return bind(ClosingOperation.REVIEW, station, null).cashier(encoded, request, station,
                        RemittanceAccess.Action.CLOSE, work);
            }

            public <T> T confirm(String encoded, UUID request, UUID station, UUID key, RemittanceWorkflow.Work<T> work) {
                return bind(ClosingOperation.CONFIRM, station, key).cashier(encoded, request, station,
                        RemittanceAccess.Action.CLOSE, work);
            }

            public <T> T receipt(String encoded, UUID request, UUID station, UUID key, RemittanceWorkflow.Work<T> work) {
                return bind(ClosingOperation.RECEIPT, station, key).cashier(encoded, request, station,
                        RemittanceAccess.Action.CASHIER_HISTORY, work);
            }
        };
    }
}
