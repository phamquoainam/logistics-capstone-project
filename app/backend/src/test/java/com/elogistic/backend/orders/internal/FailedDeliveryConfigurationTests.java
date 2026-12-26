package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FailedDeliveryConfigurationTests {
    private final DataSource source=mock(DataSource.class);
    private AnnotationConfigApplicationContext host(boolean enabled,String mode,String... profiles) {
        var context=new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles(profiles);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("isolated",Map.of(
            "shipping.pilot.environment",mode,"customer.rollout","SANDBOX",
            "shipping.pilot.courier-failure-enabled",enabled)));
        context.registerBean(DataSource.class,()->source);
        context.register(FailedDeliveryConfiguration.class);return context;
    }
    @Test void defaultOffAndExcludedProfilesRegisterNoSource() {
        try(var context=host(false,"TEST","customer","identity","postgres","test")) {
            context.refresh();assertTrue(context.getBeansOfType(FailedDeliveryCommands.class).isEmpty());
        }
        for(String profile:new String[]{"prod","production","demo","migration"}) {
            try(var context=host(true,"TEST","customer","identity","postgres","test",profile)) {
                context.refresh();assertTrue(context.getBeansOfType(FailedDeliveryCommands.class).isEmpty());
            }
        }
        verifyNoInteractions(source);
    }
    @Test void explicitTestCompositionUsesOneOwningReaderWriterAndRejectsOtherEnvironments() {
        try(var context=host(true,"TEST","customer","identity","postgres","test")) {
            context.refresh();assertSame(context.getBean(FailedDeliveryCommands.class),context.getBean(FailedDeliveryReads.class));
        }
        try(var context=host(true,"PRODUCTION","customer","identity","postgres","test")) {
            assertThrows(org.springframework.beans.BeansException.class,context::refresh);
        }
        verifyNoInteractions(source);
    }

    @Test void returnFlagCannotInventAnOriginalDropOffSource() {
        for(boolean supplied:new boolean[]{false,true}) {
            try(var context=host(true,"TEST","customer","identity","postgres","test")) {
                context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("returns",Map.of(
                        "shipping.pilot.customer-return-enabled",true)));
                if(supplied)context.registerBean(com.elogistic.backend.orders.api.CustomerReturnRequests.DropOffOrigin.class,
                        ()->mock(com.elogistic.backend.orders.api.CustomerReturnRequests.DropOffOrigin.class));
                if(supplied){context.refresh();assertEquals(1,context.getBeansOfType(com.elogistic.backend.orders.api.CustomerReturnRequests.class).size());}
                else assertThrows(org.springframework.beans.BeansException.class,context::refresh);
            }
        }
        verifyNoInteractions(source);
    }
}
