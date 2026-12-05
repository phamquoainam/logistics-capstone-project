package com.elogistic.backend.merchant.internal;

import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcShipmentNoticeRecipients;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration @Profile("customer & identity & !prod & !production")
@ConditionalOnProperty(name="shipping.pilot.shipment-notices-enabled",havingValue="true")
public class ShipmentNoticeRecipientsConfiguration {
    @Bean ShipmentNoticeRecipients shipmentNoticeRecipients(DataSource source,BusinessWorkspaces workspaces,Environment environment){
        return new JdbcShipmentNoticeRecipients(source,workspaces,true,environment.getProperty("shipping.pilot.environment","DISABLED"));
    }
}
