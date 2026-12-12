package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.identity.api.customer.CustomerRecipientEligibility;
import com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients;
import com.elogistic.backend.notifications.api.ShipmentNotices;
import com.elogistic.backend.orders.api.ShipmentNoticeBindings;
import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences;
import java.util.*;
import javax.sql.DataSource;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Config/source probes only, not runtime source readiness or recipient proof. */
class ShipmentNoticeConsumerConfigurationTests {
    final LinehaulOccurrences occurrences=mock(LinehaulOccurrences.class);
    AnnotationConfigApplicationContext context(boolean enabled,boolean sourceEnabled,String... profiles){
        var context=new AnnotationConfigApplicationContext();context.getEnvironment().setActiveProfiles(profiles);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("scoped-test",Map.of(
            "shipping.pilot.shipment-notices-enabled",String.valueOf(enabled),"shipping.pilot.linehaul-source-enabled",String.valueOf(sourceEnabled),
            "shipping.pilot.environment","TEST","customer.rollout","SANDBOX")));
        var source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID());
        context.registerBean(DataSource.class,()->source);context.registerBean(org.springframework.transaction.PlatformTransactionManager.class,()->new DataSourceTransactionManager(source));
        context.registerBean(LinehaulOccurrences.class,()->occurrences);context.registerBean(ShipmentNoticeBindings.class,()->mock(ShipmentNoticeBindings.class));
        context.registerBean(ShipmentNoticeRecipients.class,()->mock(ShipmentNoticeRecipients.class));context.registerBean(CustomerRecipientEligibility.class,()->mock(CustomerRecipientEligibility.class));
        context.registerBean("shipmentNoticeStorage",ShipmentNotices.class,()->mock(ShipmentNotices.class));
        context.register(ShipmentNoticeConsumerConfiguration.class);return context;
    }
    @Test void defaultOffAndProductionProfilesCannotCreateTheConsumerOrReconciliationWorker(){
        for(boolean production:new boolean[]{false,true})try(var context=context(production,true,production?new String[]{"customer","identity","prod"}:new String[]{"customer","identity"})){
            context.refresh();assertFalse(context.containsBean("sourceBoundShipmentNotices"));assertTrue(context.getBeansOfType(RetainedShipmentNotices.class).isEmpty());assertTrue(context.getBeansOfType(ShipmentNoticeReconciliation.class).isEmpty());verifyNoInteractions(occurrences);
        }
        try(var context=context(true,false,"customer","identity")){assertThrows(org.springframework.beans.BeansException.class,context::refresh);}
    }
    @Test void enabledPolicyStillRequiresALiveSourceProbeAndSelectsOnlyTheSourceBoundInbox(){
        try(var context=context(true,true,"customer","identity")){
            context.refresh();assertEquals(1,context.getBeansOfType(ShipmentNoticeReconciliation.class).size());
            var inbox=context.getBeanProvider(ShipmentNotices.class).getIfAvailable();assertSame(context.getBean("sourceBoundShipmentNotices"),inbox);
            var tx=new TransactionTemplate(context.getBean(org.springframework.transaction.PlatformTransactionManager.class));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            when(occurrences.read(0,1)).thenThrow(new LinehaulOccurrences.Unavailable());assertThrows(ShipmentNotices.Failure.class,()->tx.execute(s->{inbox.requireSourcesAvailable();return null;}));
            doReturn(new LinehaulOccurrences.Page(List.of(),null)).when(occurrences).read(0,1);
            tx.execute(s->{inbox.requireSourcesAvailable();return null;});assertThrows(ShipmentNotices.Failure.class,inbox::requireSourcesAvailable);
        }
    }

    @Test void deliveryNoticeIsIndependentlyDefaultOffAndCannotActivateWithoutItsOwningSourcePolicy(){
        var delivery=mock(CompletedDeliveryOccurrences.class);
        try(var context=context(true,true,"customer","identity")){
            context.registerBean(CompletedDeliveryOccurrences.class,()->delivery);context.refresh();
            when(occurrences.read(0,1)).thenReturn(new LinehaulOccurrences.Page(List.of(),null));
            var tx=new TransactionTemplate(context.getBean(org.springframework.transaction.PlatformTransactionManager.class));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            tx.executeWithoutResult(s->context.getBean(ShipmentNotices.class).requireSourcesAvailable());verifyNoInteractions(delivery);
        }
        try(var context=context(true,true,"customer","identity","postgres")){
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("delivery-request",Map.of("shipping.pilot.delivery-shipment-notices-enabled",true)));
            context.registerBean(CompletedDeliveryOccurrences.class,()->delivery);assertThrows(org.springframework.beans.BeansException.class,context::refresh);
        }
    }
    @Test void enabledDeliverySourceIsProbedEvenForEmptyInboxesAndLivePolicyRemovalFailsClosed(){
        var delivery=mock(CompletedDeliveryOccurrences.class);
        try(var context=context(true,true,"customer","identity","postgres")){
            var flags=new HashMap<String,Object>();flags.put("shipping.pilot.delivery-shipment-notices-enabled",true);flags.put("shipping.pilot.delivery-completed-source-enabled",true);
            flags.put("shipping.pilot.courier-pod-evidence-policy-reference","M4-COURIER-POD-LOCAL-20261206");flags.put("shipping.pilot.courier-pod-evidence-policy-version","1");
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("delivery-request",flags));context.registerBean(CompletedDeliveryOccurrences.class,()->delivery);context.refresh();
            var tx=new TransactionTemplate(context.getBean(org.springframework.transaction.PlatformTransactionManager.class));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            when(occurrences.read(0,1)).thenReturn(new LinehaulOccurrences.Page(List.of(),null));when(delivery.read(0,1)).thenReturn(new CompletedDeliveryOccurrences.Page(List.of(),0));
            var inbox=context.getBean(ShipmentNotices.class);tx.executeWithoutResult(s->inbox.requireSourcesAvailable());verify(delivery).read(0,1);
            flags.put("shipping.pilot.delivery-completed-source-enabled",false);assertThrows(ShipmentNotices.Failure.class,()->tx.executeWithoutResult(s->inbox.requireSourcesAvailable()));
        }
    }
}
