package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands.*;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = "shipping.pilot.pickup-assignment-enabled", havingValue = "true")
public final class PickupAssignmentWorkflow {
    private final OperationalStaffAdmission ops;
    private final PickupAssignmentCommands commands;

    public PickupAssignmentWorkflow(OperationalStaffAdmission ops, PickupAssignmentCommands commands) {
        this.ops = ops;
        this.commands = commands;
    }

    @Bean
    static PickupAssignmentHistory.Change dispatcherPickupLock(DataSource source) {
        return PickupRequestLock.change(source);
    }

    @Bean
    static PickupEligibility dispatcherPickupEligibility(OperationsCoverageReads coverage, CarrierNetworkReads network,
            @Qualifier("pickupOperatorSchedule") PickupCourierSchedule roster) {
        return new PickupDispatchContext(coverage, network, roster::currentRoster);
    }

    public Receipt execute(StaffRequestContext.Request request, Supplier<Selection> input, boolean submit) {
        return ops.execute(request.encodedAccess(), request.requestId(), context -> {
            var access = PickupDispatchContext.dispatcher(ops, context);
            var target = input.get();
            var saved = submit ? commands.assign(access, target) : commands.lookup(access, target);
            ops.requireCurrent(context);
            if (saved == null || !target.equals(saved.selection()))
                throw new IllegalStateException("PICKUP_ASSIGNMENT_UNAVAILABLE");
            if (submit) ops.meaningfulAction(context);
            return saved;
        });
    }
}
