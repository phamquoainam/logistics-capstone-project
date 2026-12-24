package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.StationHandbackInbox;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationHandbackCommands;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationHandbackRecovery;
import com.elogistic.backend.dispatch.api.StationHandbackInbox.StationReceipt;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationHandbackQueue;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationReceivingScope;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Operation;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import java.util.Locale;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** The joined TEST host must provide its real Station issuer and Orders reader.
 * An incomplete host must fail startup rather than display an empty queue. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.station-handback-enabled", havingValue = "true")
public class StationHandbackConfiguration {
    @Bean
    JdbcStationHandbackQueue.Admission stationHandbackAdmission(DataSource source, Environment env) {
        if (!current(env)) throw new IllegalStateException("HANDBACK_CONFIGURATION_INVALID");
        var station = new JdbcStationReceivingScope(source, "TEST", () -> current(env));
        return new JdbcStationHandbackQueue.Admission() {
            public <T> T receive(com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess actor,
                    java.util.UUID site, JdbcStationHandbackQueue.Work<T> work) {
                return station.operations(actor, site, Operation.HANDBACK_CONFIRM,
                        (tx, clerk, scope) -> work.apply(tx, scope));
            }
        };
    }

    @Bean
    StationHandbackInbox stationHandbackInbox(DataSource source, Environment environment,
            HandbackRequestReads orders, JdbcStationHandbackQueue.Admission issuer) {
        if (!current(environment)) throw new IllegalStateException("HANDBACK_CONFIGURATION_INVALID");
        var queue = new JdbcStationHandbackQueue(source, () -> current(environment), orders);
        if (!(orders instanceof FailedDeliveryReads attempts)) return queue.bind(issuer);
        var commands = new JdbcStationHandbackCommands(source, () -> current(environment), orders, attempts);
        JdbcStationHandbackQueue.ScanWriter scan = (tx, actor, scope, station, input) -> commands.scanPending(tx, actor, scope,
                station, input.stationVersion(), input.confirmation(), input.key(),
                new Binding(input.parcel(), input.shipment()), input.label()).id();
        if (!(orders instanceof HandbackRequestReads.StationHistory history)) return queue.bind(issuer, scan);
        var reader = new JdbcStationHandbackRecovery(source, () -> current(environment));
        return queue.bind(issuer, scan, (tx, actor, scope, station, input) -> {
            var saved = commands.confirmPending(tx, actor, scope, station, input.stationVersion(),
                    input.confirmation(), input.shipment(), input.key(), input.scanIds(), input.confirmed());
            return new StationReceipt(saved.id(), saved.items().size());
        }, (tx, actor, scope, station, input) -> {
            var saved = reader.lookupRecorded(tx, actor, scope, station, input.stationVersion(),
                    input.confirmation(), input.key(), input.shipment(), input.scanIds(), history);
            return new StationReceipt(saved.id(), saved.count());
        });
    }

    static boolean current(Environment env) {
        var profiles = Set.of(env.getActiveProfiles());
        return profiles.containsAll(Set.of("customer", "identity", "postgres", "test"))
                && profiles.stream().noneMatch(p -> Set.of("production", "prod", "demo", "migration")
                        .contains(p.toLowerCase(Locale.ROOT)))
                && "SANDBOX".equals(env.getProperty("customer.rollout"))
                && "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "TEST".equals(env.getProperty("identity.operations.environment"))
                && "true".equals(env.getProperty("identity.operations.enabled"))
                && "true".equals(env.getProperty("shipping.pilot.station-handback-enabled"));
    }
}
