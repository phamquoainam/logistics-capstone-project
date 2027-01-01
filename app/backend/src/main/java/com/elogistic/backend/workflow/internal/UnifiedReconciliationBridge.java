package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence;
import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods=false)
@org.springframework.context.annotation.Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="shipping.pilot.unified-cod-enabled", havingValue="true")
class UnifiedReconciliationBridge {
    @Bean ReconciliationDeliveryEvidence unifiedDeliveries(CodReconciliationDeliveryReads orders) {
        return new ReconciliationDeliveryBridge(orders);
    }
    @Bean ReconciliationDeliveryEvidence.PendingReads unifiedPendingReads(CodReconciliationDeliveryReads.PendingReads orders) {
        return ReconciliationDeliveryBridge.pending(orders);
    }
    @Bean ReconciliationDeliveryEvidence.Cancellations unifiedCancellationReads(CodReconciliationDeliveryReads.Cancellations orders) {
        return orders::cancelled;
    }
}
