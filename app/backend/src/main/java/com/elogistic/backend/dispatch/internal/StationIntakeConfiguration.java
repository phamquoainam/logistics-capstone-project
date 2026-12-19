package com.elogistic.backend.dispatch.internal;
import com.elogistic.backend.dispatch.api.StationIntake;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationIntake;
import java.time.Clock;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.*;
import org.springframework.core.env.*;
@Configuration @Profile("customer")
public class StationIntakeConfiguration {
    @Bean com.elogistic.backend.dispatch.api.StationInventory stationInventory(DataSource source,Environment env,@Qualifier("identityHttpClock")Clock clock){
        String mode=env.getProperty("shipping.pilot.environment","DISABLED");
        boolean enabled=Set.of("LOCAL","TEST").contains(mode)&&"SANDBOX".equals(env.getProperty("customer.rollout"))
            &&env.getProperty("shipping.pilot.station-inventory-enabled",Boolean.class,false)
            &&env.getProperty("identity.operations.enabled",Boolean.class,false)
            &&!env.acceptsProfiles(Profiles.of("production","prod"));
        String policy=env.getProperty("shipping.pilot.pickup-policy-version","");
        boolean receiving=enabled && PickupReceivingConfiguration.current(env,mode,policy);
        return new com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationInventory(source,clock,enabled,mode,
            () -> receiving && PickupReceivingConfiguration.current(env,mode,policy));
    }
    @Bean com.elogistic.backend.dispatch.api.OperationalStationIntake operationalStationIntake(StationIntake intake){return (com.elogistic.backend.dispatch.api.OperationalStationIntake)intake;}
    @Bean @Primary StationIntake stationIntake(DataSource source,Environment env,@Qualifier("identityHttpClock")Clock clock,org.springframework.beans.factory.ObjectProvider<com.elogistic.backend.identity.api.staff.OperationalStaffAdmission> operations,com.elogistic.backend.orders.api.PilotHandling handling){String mode=env.getProperty("shipping.pilot.environment","DISABLED");boolean enabled=Set.of("LOCAL","TEST").contains(mode)&&"SANDBOX".equals(env.getProperty("customer.rollout"))&&!env.acceptsProfiles(Profiles.of("production","prod"));return new JdbcStationIntake(source,clock,enabled,mode,operations.getIfAvailable(),handling,enabled&&Boolean.parseBoolean(env.getProperty("shipping.pilot.business-intake-enabled","false")));}
}
