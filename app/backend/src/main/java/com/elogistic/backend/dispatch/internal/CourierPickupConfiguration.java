package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.api.CourierPickupCommands;
import com.elogistic.backend.dispatch.api.CourierPickupReads;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.dispatch.api.PickupEligibility;
import com.elogistic.backend.dispatch.api.PickupTeamReads;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupTeamReads;
import com.elogistic.backend.dispatch.internal.infrastructure.PickupTeamAuthority;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupStationCommands;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupTask;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres")
public class CourierPickupConfiguration {
    private static final String READ = "shipping.pilot.courier-pickup-read-enabled";
    private static final String COMMAND = "shipping.pilot.courier-pickup-command-enabled";
    private static final String TEAM = "shipping.pilot.pickup-team-read-enabled";

    private static Supplier<Optional<String>> policy(Environment env, String mode, String flag) {
        String version = env.getProperty("shipping.pilot.pickup-policy-version", "");
        Supplier<Optional<String>> policy = () ->
                PickupAssignmentHistoryConfiguration.current(env, mode, version)
                        && "true".equals(env.getProperty(flag))
                        && "true".equals(env.getProperty("identity.courier-native.enabled"))
                        && mode.equals(env.getProperty("identity.courier-native.environment"))
                        && "NONE".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy", "NONE"))
                        ? Optional.of(version) : Optional.empty();
        if (policy.get().isEmpty()) throw new IllegalStateException("COURIER_PICKUP_CONFIGURATION_INVALID");
        return policy;
    }

    @Bean
    @ConditionalOnProperty(name = READ, havingValue = "true")
    CourierPickupReads courierPickupReads(DataSource source, Environment env, PickupRequestReads orders) {
        String mode = env.getProperty("shipping.pilot.environment", "");
        return new JdbcPickupTask(source, mode, orders, policy(env, mode, READ),
                () -> "true".equals(env.getProperty("shipping.pilot.courier-pickup-handover-enabled")));
    }

    @Bean
    @ConditionalOnProperty(name = TEAM, havingValue = "true")
    PickupTeamReads pickupTeamReads(DataSource source, Environment env, PickupRequestReads orders,
                                    PickupTeamAuthority authority) {
        String mode = env.getProperty("shipping.pilot.environment", "");
        var enabled = policy(env, mode, TEAM);
        String roster = env.getProperty("shipping.pilot.pickup-team-roster-json");
        var original = JdbcPickupTeamReads.parse(roster, mode);
        return new JdbcPickupTeamReads(source, mode, () -> {
            if (enabled.get().isEmpty() || !roster.equals(env.getProperty("shipping.pilot.pickup-team-roster-json")))
                throw new IllegalStateException("PICKUP_TEAM_UNAVAILABLE");
            return original;
        }, authority, orders);
    }

    @Bean
    @ConditionalOnProperty(name = COMMAND, havingValue = "true")
    CourierPickupCommands courierPickupCommands(DataSource source, Environment env, PickupRequestReads orders,
                                               @Qualifier("courierPickupLock") PickupAssignmentHistory.Change lock,
                                               CarrierNetworkReads network,
                                               @Qualifier("courierPickupEligibility") PickupEligibility eligibility) {
        String mode = env.getProperty("shipping.pilot.environment", "");
        var commands = new JdbcPickupStationCommands(source, mode, policy(env, mode, COMMAND),
                lock, orders, network, eligibility);
        // Keep the Dispatcher and read methods off the Spring command port.
        return new CourierPickupCommands() {
            public CommandReceipt execute(CourierAccess access, Ref assignment, UUID key, Command command) {
                return commands.execute(access, assignment, key, command);
            }

            public CommandReceipt lookup(CourierAccess access, UUID assignmentId, UUID key) {
                return commands.lookup(access, assignmentId, key);
            }
        };
    }
}
