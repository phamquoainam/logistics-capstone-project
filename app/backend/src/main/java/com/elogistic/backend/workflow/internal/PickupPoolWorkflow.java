package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.PickupPoolReads;
import com.elogistic.backend.dispatch.api.PickupPoolReads.*;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = "shipping.pilot.pickup-assignment-enabled", havingValue = "true")
public final class PickupPoolWorkflow {
    private final OperationalStaffAdmission ops;
    private final PickupPoolReads pool;

    public PickupPoolWorkflow(OperationalStaffAdmission ops, PickupPoolReads pool) {
        this.ops = ops;
        this.pool = pool;
    }

    public Page list(StaffRequestContext.Request request, Supplier<Query> input) {
        return ops.execute(request.encodedAccess(), request.requestId(), context -> {
            var access = PickupDispatchContext.dispatcher(ops, context);
            var query = input.get();
            var page = pool.list(access, query);
            ops.requireCurrent(context);
            if (page == null || !query.station().equals(page.station()) || page.items().size() > query.limit()
                    || page.next() != null && page.next().equals(query.after()))
                throw new IllegalStateException("PICKUP_POOL_UNAVAILABLE");
            return page;
        });
    }
}
