package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupCourierSchedule;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupStationCommands;
import com.elogistic.backend.orders.api.PickupRequestReads;
import java.util.Optional;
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
@ConditionalOnProperty(name = "shipping.pilot.pickup-assignment-enabled", havingValue = "true")
public class PickupAssignmentConfiguration {
    @Bean
    PickupCourierSchedule pickupOperatorSchedule(Environment env) {
        return new PickupCourierSchedule() {
            public Optional<Roster> currentRoster() { return JdbcPickupCourierSchedule.operatorRoster(env); }
        };
    }

    @Bean
    PickupAssignmentCommands pickupAssignmentCommands(DataSource source, Environment env, PickupRequestReads orders,
            CarrierNetworkReads network,
            @Qualifier("dispatcherPickupLock") PickupAssignmentHistory.Change lock,
            @Qualifier("dispatcherPickupEligibility") PickupEligibility eligibility) {
        String mode = env.getProperty("shipping.pilot.environment", "");
        String version = env.getProperty("shipping.pilot.pickup-policy-version", "");
        Supplier<Optional<String>> policy = () -> PickupAssignmentHistoryConfiguration.current(env, mode, version)
                && "true".equals(env.getProperty("shipping.pilot.pickup-assignment-enabled"))
                && "true".equals(env.getProperty("identity.operations.enabled"))
                && mode.equals(env.getProperty("identity.operations.environment"))
                ? Optional.of(version) : Optional.empty();
        if (policy.get().isEmpty()) throw new IllegalStateException("PICKUP_ASSIGNMENT_CONFIGURATION_INVALID");
        var commands = new JdbcPickupStationCommands(source, mode, policy, lock, orders, network, eligibility);
        return new PickupAssignmentCommands() {
            public Receipt assign(PickupDispatcher access, Selection target) { return resolve(access, target, true); }
            public Receipt lookup(PickupDispatcher access, Selection target) { return resolve(access, target, false); }

            private Receipt resolve(PickupDispatcher access, Selection target, boolean submit) {
                FirstPickupAssignment.Lookup result;
                try {
                    result = submit
                            ? commands.assign(access, target.station(), target.request(), target.courierId(), target.operationKey())
                            : commands.recoverAssignment(access, target.station(), target.request(), target.courierId(), target.operationKey());
                } catch (IllegalStateException failure) {
                    throw switch (String.valueOf(failure.getMessage())) {
                        case "PICKUP_IDEMPOTENCY_CONFLICT" -> new Rejected(Code.IDEMPOTENCY_CONFLICT);
                        case "PICKUP_STALE_SELECTION" -> new Rejected(Code.PRECONDITION_STALE);
                        case "PICKUP_CANCELLED", "PICKUP_ALREADY_ASSIGNED", "PICKUP_SLOT_EXPIRED",
                                "PICKUP_COURIER_UNAVAILABLE" -> new Rejected(Code.STATE_CONFLICT);
                        default -> failure;
                    };
                }
                if (!submit && result == FirstPickupAssignment.Missing.VERIFIED_UNUSED)
                    throw new Rejected(Code.RESOURCE_NOT_FOUND);
                if (!(result instanceof FirstPickupAssignment.Receipt saved)
                        || !target.operationKey().equals(saved.key()) || !access.accountId().equals(saved.original().dispatcher())
                        || !target.courierId().equals(saved.original().courier())
                        || !target.station().equals(saved.original().selected().station())
                        || !target.request().equals(saved.original().selected().request()))
                    throw new IllegalStateException("PICKUP_ASSIGNMENT_UNAVAILABLE");
                return new Receipt(target, saved.assignment(), saved.original().selected().parcels().size(), saved.assignedAt());
            }
        };
    }
}
