package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.finance.CashierAdmission.CountRequest;
import com.elogistic.backend.identity.api.finance.CashierAdmission.Operation;
import com.elogistic.backend.identity.api.finance.CashierShiftPeople;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** No general-purpose session or shift command is exposed by the count adapter. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.cashier-count-enabled", havingValue = "true")
public class CashierCountConfiguration {
    @Bean
    public CashierCountWorkflow cashierCountWorkflow(CashierAdmission.Count issuer, RemittanceStations stations,
                                                    CashierShiftPeople people, CourierAdmission courier) {
        return new CashierCountWorkflow() {
            private RemittanceWorkflow bind(Operation operation, UUID station, UUID key) {
                return new RemittanceWorkflow(courier, issuer.bind(new CountRequest(operation, station, key)), stations);
            }

            public <T> T preview(String encoded, UUID request, UUID station, CountWork<T> work) {
                return CashierShiftWorkflow.withCount(bind(Operation.PREVIEW, station, null), people,
                        encoded, request, station, work::apply);
            }

            public <T> T confirm(String encoded, UUID request, UUID station, UUID key, CountWork<T> work) {
                return CashierShiftWorkflow.withCount(bind(Operation.CONFIRM, station, key), people,
                        encoded, request, station, work::apply);
            }

            public <T> T receipt(String encoded, UUID request, UUID station, UUID key, RemittanceWorkflow.Work<T> work) {
                return bind(Operation.RECEIPT, station, key).cashier(encoded, request, station,
                        RemittanceAccess.Action.CASHIER_HISTORY, work);
            }
        };
    }
}
