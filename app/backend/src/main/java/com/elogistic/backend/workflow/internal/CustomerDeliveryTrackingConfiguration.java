package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences;
import com.elogistic.backend.orders.api.PilotHandling;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.*;

/** Read composition only; owning source retains independent default-off policy. */
@Configuration @Profile("customer & identity")
public class CustomerDeliveryTrackingConfiguration {
    @Bean CustomerDeliveryTracking customerDeliveryTracking(DataSource source,PilotHandling handling,ObjectProvider<CompletedDeliveryOccurrences> providers) {
        // Preserve closed legacy Customer contexts that do not import the new
        // owning source. Missing source is checked only AFTER resource admission.
        var deliveries=new CompletedDeliveryOccurrences(){
            private CompletedDeliveryOccurrences current(){var value=providers.getIfAvailable();if(value==null)throw new CompletedDeliveryOccurrences.Unavailable();return value;}
            public Page read(long after,int limit){return current().read(after,limit);}
            public Page forShipment(java.util.UUID shipment,long after,int limit){return current().forShipment(shipment,after,limit);}
            public java.util.Optional<Event> find(java.util.UUID event){return current().find(event);}
        };
        return new CustomerDeliveryTracking(source,handling,deliveries,true);
    }
}
