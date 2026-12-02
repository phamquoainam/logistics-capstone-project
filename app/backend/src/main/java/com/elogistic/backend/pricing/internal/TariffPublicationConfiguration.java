package com.elogistic.backend.pricing.internal;

import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.internal.application.*;
import com.elogistic.backend.pricing.internal.infrastructure.*;
import java.time.Clock;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.*;
import org.springframework.core.env.*;

@Configuration @Profile("customer")
public class TariffPublicationConfiguration {
    static boolean enabled(Environment env){
        String enabled=env.getProperty("pricing.publication.enabled","false");
        if(!Set.of("true","false").contains(enabled))throw new IllegalStateException("PRICING_PUBLICATION_CONFIGURATION_INVALID");
        if(enabled.equals("false"))return false;
        var profiles=Set.of(env.getActiveProfiles());
        String environment=env.getProperty("shipping.pilot.environment","DISABLED");
        if(!profiles.containsAll(Set.of("customer","identity","postgres"))
            ||env.acceptsProfiles(Profiles.of("prod","production","demo","migration"))
            ||!"true".equals(env.getProperty("identity.pricing-publication.enabled","false"))
            ||!Set.of("LOCAL","TEST").contains(environment)
            ||!environment.equals(env.getProperty("identity.pricing-publication.environment"))
            ||!"SANDBOX".equals(env.getProperty("customer.rollout")))throw new IllegalStateException("PRICING_PUBLICATION_LOCAL_TEST_REQUIRED");
        return true;
    }
    @Bean TariffPublicationCommands tariffPublicationCommands(DataSource source,TariffPublicationExecution execution,
            JdbcPilotQuoteStore quotes,Environment env,@Qualifier("identityHttpClock") Clock clock){
        var store=new JdbcTariffPublicationStore(source,execution,quotes,clock);
        return new TariffPublicationCommandApplication(new TariffPublicationApplication(store,clock,UUID::randomUUID,enabled(env)),execution);
    }
}
