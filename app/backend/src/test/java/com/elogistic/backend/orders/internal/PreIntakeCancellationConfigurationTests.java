package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.api.CustomerCancellations;
import com.elogistic.backend.orders.api.PreIntakeCancellations;
import java.util.HashMap;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PreIntakeCancellationConfigurationTests {
    private final DataSource source=mock(DataSource.class);

    private AnnotationConfigApplicationContext context(Map<String,Object> settings,String... profiles) {
        var context=new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles(profiles);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("isolated",settings));
        context.registerBean(DataSource.class,()->source);
        context.register(PreIntakeCancellationConfiguration.class);
        return context;
    }
    private Map<String,Object> policy() {
        return new HashMap<>(Map.of("shipping.pilot.environment","TEST","customer.rollout","SANDBOX",
            "identity.operations.enabled",true,"shipping.pilot.delivery-restrictions-enabled",true));
    }
    @Test void defaultAndExcludedProfilesDoNotRegisterTheWriter() {
        for(String excluded:new String[]{"none","prod","production","demo","migration"}) {
            String[] profiles=excluded.equals("none") ? new String[]{"customer","identity","postgres"}
                : new String[]{"customer","identity","postgres","pre-intake-test",excluded};
            try(var context=context(policy(),profiles)) {
                context.refresh();assertTrue(context.getBeansOfType(CustomerCancellations.class).isEmpty());
            }
        }
        verifyNoInteractions(source);
    }
    @Test void explicitTestProfileRequiresEveryPolicyAndUsesOneProviderForHttpAndIntake() {
        for(String missing:policy().keySet()) {
            var settings=policy();settings.remove(missing);
            try(var context=context(settings,"customer","identity","postgres","pre-intake-test")) {
                assertThrows(org.springframework.beans.BeansException.class,context::refresh);
            }
        }
        try(var context=context(policy(),"customer","identity","postgres","pre-intake-test")) {
            context.refresh();assertSame(context.getBean(CustomerCancellations.class),context.getBean(PreIntakeCancellations.class));
        }
        var bound=policy();bound.put("shipping.pilot.cancellation-database","argopost_admin_uat_abcdef012345");
        try(var context=context(bound,"customer","identity","postgres","pre-intake-test")) {
            context.refresh();assertNotNull(context.getBean(CustomerCancellations.class));
        }
        for(String unsafe:new String[]{"production","task_c_not_an_explicit_binding","argopost_admin_uat_abcdef012345;SELECT 1",""}) {
            bound.put("shipping.pilot.cancellation-database",unsafe);
            try(var context=context(bound,"customer","identity","postgres","pre-intake-test")) {
                assertThrows(org.springframework.beans.BeansException.class,context::refresh);
            }
        }
        verifyNoInteractions(source);
    }
}
