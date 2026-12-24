package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.internal.infrastructure.JdbcFailedDelivery;
import com.elogistic.backend.orders.internal.infrastructure.JdbcCustomerReturnRequests;
import com.elogistic.backend.orders.api.CustomerReturnRequests;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** Opt-in composition only. Source proof, migration and actor authority are still checked by their owners. */
@Configuration
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.courier-failure-enabled",havingValue="true")
public class FailedDeliveryConfiguration {
    private static boolean current(Environment env) {
        return "TEST".equals(env.getProperty("shipping.pilot.environment"))
            &&"SANDBOX".equals(env.getProperty("customer.rollout"))
            &&env.getProperty("shipping.pilot.courier-failure-enabled",Boolean.class,false);
    }
    @Bean JdbcFailedDelivery failedDeliveryStore(DataSource source,Environment env) {
        if(!current(env))throw new IllegalStateException("FAILED_DELIVERY_TEST_POLICY_REQUIRED");
        return new JdbcFailedDelivery(source,"TEST",()->current(env));
    }

    @Bean
    @ConditionalOnProperty(name="shipping.pilot.customer-return-enabled",havingValue="true")
    CustomerReturnRequests customerReturnRequests(DataSource source, Environment env,
            CustomerReturnRequests.DropOffOrigin origins) {
        if(!current(env))throw new IllegalStateException("FAILED_DELIVERY_TEST_POLICY_REQUIRED");
        return new JdbcCustomerReturnRequests(source,"TEST",()->current(env)
                &&env.getProperty("shipping.pilot.customer-return-enabled",Boolean.class,false),origins);
    }
}
