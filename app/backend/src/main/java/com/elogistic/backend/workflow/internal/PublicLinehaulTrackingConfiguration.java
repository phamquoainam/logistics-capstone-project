package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.orders.api.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.*;

@Configuration @Profile("customer & identity & !prod & !production")
@ConditionalOnProperty(name="shipping.pilot.public-linehaul-tracking-enabled",havingValue="true")
public class PublicLinehaulTrackingConfiguration {
    static boolean requested(Environment environment){return environment.getProperty("shipping.pilot.public-linehaul-tracking-enabled",Boolean.class,false);}
    static boolean deliveryRequested(Environment env){return env.getProperty("shipping.pilot.public-delivery-tracking-enabled",Boolean.class,false);}
    static void deliveryPolicy(Environment env){
        policy(env);
        if(!deliveryRequested(env)||!requested(env)||!env.getProperty("shipping.pilot.linehaul-lifecycle-source-enabled",Boolean.class,false)
            ||!env.getProperty("shipping.pilot.delivery-completed-source-enabled",Boolean.class,false)
            ||!"M4-COURIER-POD-LOCAL-20261206".equals(env.getProperty("shipping.pilot.courier-pod-evidence-policy-reference"))
            ||!"1".equals(env.getProperty("shipping.pilot.courier-pod-evidence-policy-version")))throw new IllegalStateException("PUBLIC_TRACKING_SOURCE_POLICY_UNAVAILABLE");
    }
    static void policy(Environment environment){
        if(!Set.of("LOCAL","TEST").contains(environment.getProperty("shipping.pilot.environment","DISABLED"))
            ||!"SANDBOX".equals(environment.getProperty("customer.rollout"))||environment.acceptsProfiles(Profiles.of("prod","production"))
            ||!environment.getProperty("shipping.pilot.public-tracking-enabled",Boolean.class,false)
            ||!environment.getProperty("shipping.pilot.linehaul-source-enabled",Boolean.class,false))throw new IllegalStateException("PUBLIC_TRACKING_SOURCE_POLICY_UNAVAILABLE");
    }
    @Bean @Primary PublicShipmentTracking sourceBoundPublicShipmentTracking(@Qualifier("publicShipmentTracking")PublicShipmentTracking base,DataSource source,LinehaulOccurrences occurrences,ObjectProvider<CompletedDeliveryOccurrences> deliveries,Environment environment){
        policy(environment);boolean lifecycle=environment.getProperty("shipping.pilot.linehaul-lifecycle-source-enabled",Boolean.class,false);
        var milestones=new PublicLinehaulMilestones(source,occurrences,lifecycle);
        boolean delivery=deliveryRequested(environment);if(delivery)deliveryPolicy(environment);
        var completed=new PublicDeliveryMilestones(source,milestones,()->{var value=deliveries.getIfAvailable();if(value==null)throw new CompletedDeliveryOccurrences.Unavailable();return value;},()->{try{deliveryPolicy(environment);return true;}catch(IllegalStateException unavailable){return false;}});
        return new PublicShipmentTracking(){
            public Reference personalReference(ShippingDrafts.Access access,UUID shipment){return base.personalReference(access,shipment);}
            public Reference businessReference(BusinessPreparations.Access access,UUID shipment){return base.businessReference(access,shipment);}
            public View lookup(String reference){if(delivery){deliveryPolicy(environment);return base.lookupDelivery(reference,completed);}return lifecycle?base.lookupLifecycle(reference,milestones):base.lookup(reference,milestones);}
        };
    }
}
