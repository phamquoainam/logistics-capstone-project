package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcCodReconciliationDeliveryReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPendingCodDeliveries;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Configuration(proxyBeanMethods=false)
@org.springframework.context.annotation.Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="shipping.pilot.unified-cod-enabled", havingValue="true")
class UnifiedCodDeliveryEvidence {
    @Bean CodReconciliationDeliveryReads unifiedCollected(DataSource db,Environment env) {
        return new JdbcCodReconciliationDeliveryReads(db,()->CourierDeliveryCompletionConfiguration.active(env,"TEST",false));
    }
    @Bean CodReconciliationDeliveryReads.PendingReads unifiedPending(DataSource db,Environment env) {
        return new JdbcPendingCodDeliveries(db,()->CourierDeliveryCompletionConfiguration.active(env,"TEST",false));
    }
    @Bean CodReconciliationDeliveryReads.Cancellations unifiedCancellations(DataSource db,Environment env) {
        var jdbc=new NamedParameterJdbcTemplate(db);
        return (resource,shipments)->{
            if (resource==null || resource!=TransactionSynchronizationManager.getResource(db)
                    || !TransactionSynchronizationManager.isActualTransactionActive() || shipments.isEmpty()
                    || !CourierDeliveryCompletionConfiguration.active(env,"TEST",false)) throw new SecurityException();
            return Set.copyOf(jdbc.queryForList("""
                    SELECT DISTINCT shipment_id FROM orders.shipment_action_revision
                     WHERE shipment_id IN (:shipments) AND kind='CANCEL' AND decision='CANCELLED'
                    UNION SELECT shipment_id FROM orders.pickup_request_revision
                     WHERE shipment_id IN (:shipments) AND operation='CANCEL'
                    """, Map.of("shipments",shipments),UUID.class));
        };
    }
}
