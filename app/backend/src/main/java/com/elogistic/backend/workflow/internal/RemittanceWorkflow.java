package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import java.util.Objects;
import java.util.UUID;

/** Internal composition only. Finance chooses the operation and verifies its shift and collections. */
public final class RemittanceWorkflow {
    @FunctionalInterface
    public interface Work<T> {
        T apply(UUID actor, RemittanceAccess access);
    }

    private final CourierAdmission couriers;
    private final CashierAdmission cashiers;
    private final RemittanceStations stations;

    public RemittanceWorkflow(CourierAdmission couriers, CashierAdmission cashiers, RemittanceStations stations) {
        this.couriers = Objects.requireNonNull(couriers);
        this.cashiers = Objects.requireNonNull(cashiers);
        this.stations = Objects.requireNonNull(stations);
    }

    public <T> T courier(String encoded, UUID request, UUID station, RemittanceAccess.Action action, Work<T> work) {
        if (action != RemittanceAccess.Action.COURIER_HISTORY && action != RemittanceAccess.Action.SUBMIT)
            throw denied();
        return couriers.execute(encoded, request, context -> join(new RemittanceStations.Actor() {
            public UUID accountId() { return context.actor().accountId(); }
            public UUID sessionId() { return context.sessionId(); }
            public long securityVersion() { return context.actor().securityVersion(); }
            public UUID requestId() { return context.requestId(); }
            public boolean cashier() { return false; }
            public void requireCurrent(Object resource) { couriers.requireCurrent(context, resource); }
        }, station, action, work));
    }

    public <T> T cashier(String encoded, UUID request, UUID station, RemittanceAccess.Action action, Work<T> work) {
        if (action != RemittanceAccess.Action.CASHIER_HISTORY && action != RemittanceAccess.Action.COUNT
                && action != RemittanceAccess.Action.CLOSE) throw denied();
        return cashiers.execute(encoded, request, session -> join(new RemittanceStations.Actor() {
            public UUID accountId() { return session.accountId(); }
            public UUID sessionId() { return session.sessionId(); }
            public long securityVersion() { return session.securityVersion(); }
            public UUID requestId() { return session.requestId(); }
            public boolean cashier() { return true; }
            public void requireCurrent(Object resource) { session.requireCurrent(resource); }
        }, station, action, work));
    }

    private <T> T join(RemittanceStations.Actor actor, UUID station, RemittanceAccess.Action action, Work<T> work) {
        var operation = RemittanceStations.Action.valueOf(action.name());
        var audience = actor.cashier() ? RemittanceAccess.Audience.FINANCE : RemittanceAccess.Audience.COURIER;
        return stations.withStation(actor, station, operation, proof ->
                work.apply(actor.accountId(), (resource, actual, account, site, permission) ->
                    proof.requireCurrent(resource, operation, account, site,
                            actual == audience && permission != null ? permission.name() : null)));
    }

    private static SecurityException denied() { return new SecurityException("COD_REMITTANCE_SCOPE_REQUIRED"); }
}
