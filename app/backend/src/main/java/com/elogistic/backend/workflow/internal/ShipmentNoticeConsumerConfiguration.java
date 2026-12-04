package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.identity.api.customer.CustomerRecipientEligibility;
import com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients;
import com.elogistic.backend.notifications.api.ShipmentNotices;
import com.elogistic.backend.orders.api.ShipmentNoticeBindings;
import java.time.Clock;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration @Profile("customer & identity & !prod & !production")
@ConditionalOnProperty(name="shipping.pilot.shipment-notices-enabled",havingValue="true")
public class ShipmentNoticeConsumerConfiguration {
    static void policy(Environment environment){
        if(!Set.of("LOCAL","TEST").contains(environment.getProperty("shipping.pilot.environment","DISABLED"))
            ||!"SANDBOX".equals(environment.getProperty("customer.rollout"))
            ||!environment.getProperty("shipping.pilot.linehaul-source-enabled",Boolean.class,false))
            throw new IllegalStateException("SHIPMENT_NOTICE_POLICY_UNAVAILABLE");
    }
    @Bean RetainedShipmentNotices retainedShipmentNotices(DataSource source,LinehaulOccurrences occurrences,
        ShipmentNoticeBindings shipments,ShipmentNoticeRecipients recipients,CustomerRecipientEligibility identity,
        @Qualifier("shipmentNoticeStorage")ShipmentNotices storage,Environment environment){
        policy(environment);return new RetainedShipmentNotices(source,occurrences,shipments,recipients,identity,storage,
            environment.getProperty("shipping.pilot.linehaul-lifecycle-source-enabled",Boolean.class,false));
    }
    @Bean @Primary ShipmentNotices sourceBoundShipmentNotices(RetainedShipmentNotices composition,
        @Qualifier("shipmentNoticeStorage")ShipmentNotices storage){
        return new ShipmentNotices(){
            public void requireSourcesAvailable(){composition.requireSourcesAvailable();}
            public void requireSourceCurrent(Source event){composition.requireSourceCurrent(event);}
            public UUID enqueue(SourceAdmission access,Source event){return storage.enqueue(access,event);}
            public Outcome publish(SourceAdmission access,Source event){return storage.publish(access,event);}
            public Page list(InboxAccess access,int page){requireSourcesAvailable();return storage.list(access,page);}
            public long unread(InboxAccess access){requireSourcesAvailable();return storage.unread(access);}
            public Notice markRead(InboxAccess access,UUID notice){requireSourcesAvailable();return storage.markRead(access,notice);}
        };
    }
    @Bean ShipmentNoticeReconciliation shipmentNoticeReconciliation(PlatformTransactionManager manager,
        LinehaulOccurrences occurrences,RetainedShipmentNotices composition){return new ShipmentNoticeReconciliation(manager,occurrences,composition,Clock.systemUTC(),composition.usesLifecycleSource());}
}
