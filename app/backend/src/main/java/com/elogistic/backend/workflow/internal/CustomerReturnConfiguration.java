package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.orders.api.CustomerReturnRequests;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods=false)
@Profile("customer & identity & postgres & test & !prod & !production & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.customer-return-enabled",havingValue="true")
public class CustomerReturnConfiguration {
    @Bean CustomerReturnWorkflow customerReturnWorkflow(DataSource source, CustomerAdmission admission,
            BusinessWorkspaces merchants, CustomerReturnRequests orders) {
        return new CustomerReturnWorkflow(source,admission,merchants,orders);
    }
}
