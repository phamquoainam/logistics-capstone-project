package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence;
import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration(proxyBeanMethods = false)
public class ReconciliationBridgeTestConfiguration {
    @Bean ReconciliationDeliveryBridge reconciliationDeliveryBridge(List<CodReconciliationDeliveryReads> sources) {
        if (sources.size() != 1) throw new IllegalStateException("DELIVERY_SOURCE_AMBIGUOUS");
        return new ReconciliationDeliveryBridge(sources.getFirst());
    }

    @Bean ReconciliationDeliveryEvidence.PendingReads pendingDeliveryEvidence(
            List<CodReconciliationDeliveryReads.PendingReads> sources) {
        if (sources.size() != 1) throw new IllegalStateException("PENDING_SOURCE_AMBIGUOUS");
        return ReconciliationDeliveryBridge.pending(sources.getFirst());
    }
}
