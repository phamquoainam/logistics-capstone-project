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
        return new com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationInventory(source,clock,enabled,mode);
    }
    @Bean com.elogistic.backend.dispatch.api.OperationalStationIntake operationalStationIntake(StationIntake intake){return (com.elogistic.backend.dispatch.api.OperationalStationIntake)intake;}
    @Bean @Primary StationIntake stationIntake(DataSource source,Environment env,@Qualifier("identityHttpClock")Clock clock,
            org.springframework.beans.factory.ObjectProvider<com.elogistic.backend.identity.api.staff.OperationalStaffAdmission> operations,
            com.elogistic.backend.orders.api.PilotHandling handling,
            org.springframework.beans.factory.ObjectProvider<com.elogistic.backend.orders.api.PreIntakeCancellations> cancellations){
        String mode=env.getProperty("shipping.pilot.environment","DISABLED");
        boolean enabled=Set.of("LOCAL","TEST").contains(mode)&&"SANDBOX".equals(env.getProperty("customer.rollout"))
            &&!env.acceptsProfiles(Profiles.of("production","prod"));
        boolean business=enabled&&env.getProperty("shipping.pilot.business-intake-enabled",Boolean.class,false);
        var cancellation=cancellations.getIfAvailable();
        boolean roadCalendar=enabled && "TEST".equals(mode)
            && env.getProperty("shipping.pilot.service-booking-enabled",Boolean.class,false);
        java.util.function.BiConsumer<java.util.UUID,java.util.List<java.util.UUID>> check=cancellation==null ? null :
            (shipment,parcels)->cancellation.requireNotCancelled(
                org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source),shipment,parcels);
        return new JdbcStationIntake(source,clock,enabled,mode,operations.getIfAvailable(),handling,business,
            java.util.Optional.ofNullable(check),roadCalendar,
            com.elogistic.backend.platform.api.TestOperationsCalendar.enabled(env));
    }
}
