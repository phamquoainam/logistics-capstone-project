package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcCodReconciliationDeliveryReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPendingCodDeliveries;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@TestConfiguration(proxyBeanMethods = false)
public class ReconciliationOrdersTestConfiguration {
    private static BooleanSupplier retained(Environment env) {
        BooleanSupplier ready = () -> {
            try {
                return CourierDeliveryCompletionConfiguration.active(env, "TEST", false);
            } catch (IllegalStateException unavailable) {
                return false;
            }
        };
        if (!ready.getAsBoolean()) throw new IllegalStateException("DELIVERY_SOURCE_UNAVAILABLE");
        return ready;
    }

    @Bean CodReconciliationDeliveryReads collectedDeliveries(DataSource db, Environment env) {
        return new JdbcCodReconciliationDeliveryReads(db, retained(env));
    }

    @Bean CodReconciliationDeliveryReads.PendingReads pendingDeliveries(DataSource db, Environment env) {
        return new JdbcPendingCodDeliveries(db, retained(env));
    }
}
