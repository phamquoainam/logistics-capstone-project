package com.elogistic.backend.notifications.internal;

import com.elogistic.backend.notifications.api.ShipmentNotices;
import com.elogistic.backend.notifications.internal.infrastructure.JdbcShipmentNotices;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;

/** Existing approved V63 storage only. Source admission is supplied by Workflow. */
@Configuration @Profile("customer & identity & !prod & !production")
@ConditionalOnProperty(name="shipping.pilot.shipment-notices-enabled",havingValue="true")
public class ShipmentNoticeStorageConfiguration {
    @Bean("shipmentNoticeStorage") ShipmentNotices shipmentNoticeStorage(DataSource source){return new JdbcShipmentNotices(source,Clock.systemUTC());}
}
