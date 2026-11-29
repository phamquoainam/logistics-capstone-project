package com.elogistic.backend.platform.internal.infrastructure;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods=false) @Profile("identity")
public class AdminConfigurationReadConfiguration {
    @Bean StartupConfigurationFacts adminConfigurationFacts(Environment environment,@Qualifier("identityHttpClock")Clock clock){return new StartupConfigurationFacts(environment,clock);}
}
