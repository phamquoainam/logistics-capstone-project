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

    public java.util.List<Recovery> recoveries(StaffRequestContext.Request request,
            com.elogistic.backend.orders.api.PickupRequestReads.Ref station) {
        return ops.execute(request.encodedAccess(),request.requestId(),context -> {
            var page = pool.recoveries(PickupDispatchContext.dispatcher(ops,context),station);
            ops.requireCurrent(context);
            return page;
        });
    }

    public Recovery confirm(StaffRequestContext.Request request,
            com.elogistic.backend.orders.api.PickupRequestReads.Ref station, java.util.UUID consent, java.util.UUID key) {
        return ops.execute(request.encodedAccess(),request.requestId(),context -> {
            var recovered = pool.confirm(PickupDispatchContext.dispatcher(ops,context),station,consent,key);
            ops.requireCurrent(context);
            if (!consent.equals(recovered.consentId())) throw unavailable();
            ops.meaningfulAction(context);
            return recovered;
        });
    }

    public Page list(StaffRequestContext.Request request, Supplier<Query> input) {
        return ops.execute(request.encodedAccess(), request.requestId(), context -> {
            var access = PickupDispatchContext.dispatcher(ops, context);
            var query = input.get();
            var page = pool.list(access, query);
            ops.requireCurrent(context);
            if (page == null || !query.station().equals(page.station()) || page.items().size() > query.limit()
                    || page.next() != null && page.next().equals(query.after())
                    || query.requestId() != null && (page.next() != null || page.items().size() > 1
                        || page.items().stream().anyMatch(row -> !query.requestId().equals(row.request().id()))))
                throw new IllegalStateException("PICKUP_POOL_UNAVAILABLE");
            return page;
        });
    }

    public Options candidates(StaffRequestContext.Request request, Supplier<Candidates> input) {
        return ops.execute(request.encodedAccess(), request.requestId(), context -> {
            var access = PickupDispatchContext.dispatcher(ops, context);
            var query = input.get();
            var page = pool.candidates(access, query);
            ops.requireCurrent(context);
            if (page == null || !query.station().equals(page.station()) || !query.request().equals(page.request())
                    || page.items().size() > query.limit()) throw unavailable();
            var previous = query.after();
            for (var item : page.items()) {
                if (access.accountId().equals(item.id()) || previous != null
                        && previous.toString().compareTo(item.id().toString()) >= 0) throw unavailable();
                previous = item.id();
            }
            if (page.nextAfter() != null && (page.items().size() != query.limit()
                    || !page.nextAfter().equals(previous))) throw unavailable();
            if (page.recommendedCourierId() != null && (query.after() != null || page.nextAfter() != null
                    || page.items().stream().noneMatch(item -> item.id().equals(page.recommendedCourierId()))))
                throw unavailable();
            return page;
        });
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_CANDIDATES_UNAVAILABLE");
    }
}
