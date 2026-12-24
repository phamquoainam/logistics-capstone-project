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

    public enum HolderOperation { DECLARE, RECEIPT }

    /** Identity must bind the actual authenticated HTTPS request to this operation, Station and key. */
    @FunctionalInterface
    public interface HolderAdmission {
        CashierAdmission bind(HolderOperation operation, UUID station, UUID key);
    }

    public <T> T cashierHolder(HolderAdmission issuer, HolderOperation operation, String encoded, UUID request,
                               UUID station, UUID key, Work<T> work) {
        if (issuer == null || operation == null || station == null || key == null
                || station.equals(new UUID(0, 0)) || key.equals(new UUID(0, 0))) throw denied();
        var admission = issuer.bind(operation, station, key);
        if (admission == null) throw denied();
        // The journal session may only read the desk. Both holder operations require their own CLOSE admission.
        return new RemittanceWorkflow(couriers, admission, stations)
                .cashier(encoded, request, station, RemittanceAccess.Action.CLOSE, work);
    }

    public <T> T cashier(String encoded, UUID request, UUID station, RemittanceAccess.Action action, Work<T> work) {
        if (action != RemittanceAccess.Action.CASHIER_HISTORY && action != RemittanceAccess.Action.COUNT
                && action != RemittanceAccess.Action.CLOSE) throw denied();
        if (cashiers instanceof CashierAdmission.Journal journal
                && (action != RemittanceAccess.Action.CASHIER_HISTORY || !journal.requestedStation().equals(station)))
            throw denied();
        return cashiers.execute(encoded, request, session -> join(cashierActor(session), station, action, work));
    }

    static RemittanceStations.Actor cashierActor(CashierAdmission.Session session) {
        // Capture only immutable identifiers inside admission. Every use still validates the
        // live session and its physical transaction via requireCurrent, including at commit.
        var account = session.accountId();
        var sessionId = session.sessionId();
        var version = session.securityVersion();
        var request = session.requestId();
        return new RemittanceStations.Actor() {
            public UUID accountId() { return account; }
            public UUID sessionId() { return sessionId; }
            public long securityVersion() { return version; }
            public UUID requestId() { return request; }
            public boolean cashier() { return true; }
            public void requireCurrent(Object resource) { session.requireCurrent(resource); }
        };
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
