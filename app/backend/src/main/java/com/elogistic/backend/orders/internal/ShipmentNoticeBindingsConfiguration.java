package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.api.ShipmentNoticeBindings;
import com.elogistic.backend.orders.internal.infrastructure.JdbcShipmentNoticeBindings;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;

@Configuration @Profile("customer & identity & !prod & !production")
@ConditionalOnProperty(name="shipping.pilot.shipment-notices-enabled",havingValue="true")
public class ShipmentNoticeBindingsConfiguration {
    @Bean ShipmentNoticeBindings shipmentNoticeBindings(DataSource source){return new JdbcShipmentNoticeBindings(source,true);}
}
