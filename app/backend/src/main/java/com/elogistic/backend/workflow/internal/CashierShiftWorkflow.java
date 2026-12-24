package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CashierShiftStations;
import com.elogistic.backend.dispatch.api.LinehaulHandover;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.CashierShiftAccess.Action;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.finance.CashierShiftPeople;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/** Explicit TEST composition only. Finance owns the command, locked history and shift revisions. */
public final class CashierShiftWorkflow {
    @FunctionalInterface
    public interface CountWork<T> {
        T apply(UUID cashierId, RemittanceAccess remittance, CashierShiftAccess shift);
    }

    private final OperationalStaffAdmission managers;
    private final CashierAdmission cashiers;
    private final CashierShiftStations stations;
    private final CashierShiftPeople people;
    private final RemittanceWorkflow remittance;

    public CashierShiftWorkflow(OperationalStaffAdmission managers, CashierAdmission cashiers,
            CashierShiftStations stations, CashierShiftPeople people, RemittanceWorkflow remittance) {
        this.managers = Objects.requireNonNull(managers);
        this.cashiers = Objects.requireNonNull(cashiers);
        this.stations = Objects.requireNonNull(stations);
        this.people = Objects.requireNonNull(people);
        this.remittance = Objects.requireNonNull(remittance);
    }

    private LinehaulHandover.OpsAccess managerAccess(OperationalStaffAdmission.Context context) {
        var manager = context.actor().accountId();
        return new LinehaulHandover.OpsAccess() {
            public UUID accountId() { return manager; }
            public UUID sessionId() { return context.sessionId(); }
            public long securityVersion() { return context.actor().securityVersion(); }
            public UUID requestId() { return context.requestId(); }
            public void requireCurrent(Object resource) { managers.requireCurrent(context, resource); }
        };
    }

    /** The issuer verifies R19 independently of the number of current Cashiers. */
    public <T> T withDirectory(String encoded, UUID request, UUID station,
            java.util.function.Function<java.util.function.BiConsumer<Object, UUID>, T> work) {
        if (!(stations instanceof CashierShiftStations.Directory grants)
                || !(people instanceof CashierShiftPeople.Directory directory)) throw denied();
        return managers.execute(encoded, request, context -> {
            var manager = managerAccess(context);
            return grants.withManager(manager, station, (resource, guard) -> {
                return directory.withManager(resource, manager.accountId(), station, proof -> {
                    class Bound implements java.util.function.BiConsumer<Object, UUID> {
                        boolean used;
                        boolean failed;
                        public void accept(Object actual, UUID site) {
                            if (failed || !station.equals(site)) { failed = true; throw denied(); }
                            failed = true;
                            guard.accept(actual);
                            proof.accept(actual);
                            used = true;
                            failed = false;
                        }
                    }
                    var access = new Bound();
                    var result = work.apply(access);
                    if (!access.used || access.failed) throw denied();
                    access.accept(resource, station);
                    return result;
                });
            });
        });
    }

    public List<CashierShiftPeople.Candidate> candidates(String encoded, UUID request, UUID station) {
        if (!(stations instanceof CashierShiftStations.Directory grants)
                || !(people instanceof CashierShiftPeople.Directory directory)) throw denied();
        return managers.execute(encoded, request, context -> {
            var manager = managerAccess(context);
            return grants.candidates(manager, station, (resource, eligible) ->
                    List.copyOf(directory.candidates(resource, manager.accountId(), station, eligible)));
        });
    }

    public <T> T withAssignment(String encoded, UUID request, UUID station, UUID cashier, Action action,
                                BiFunction<UUID, CashierShiftAccess, T> work) {
        if (action != Action.ASSIGN && action != Action.REASSIGN) throw denied();
        return managers.execute(encoded, request, context -> {
            var manager = context.actor().accountId();
            var access = managerAccess(context);
            return stations.assign(access, station, cashier, check ->
                    people.manager(manager, station, cashier, proof ->
                            issue(action, manager, station, cashier, check, proof, work)));
        });
    }

    public <T> T withCashier(String encoded, UUID request, UUID station, Action action,
                             BiFunction<UUID, CashierShiftAccess, T> work) {
        if (action != Action.OPEN) throw denied();
        return open(cashiers, stations, people, encoded, request, station, work);
    }

    static <T> T open(CashierAdmission cashiers, CashierShiftStations stations, CashierShiftPeople people,
                      String encoded, UUID request, UUID station, BiFunction<UUID, CashierShiftAccess, T> work) {
        return cashiers.execute(encoded, request, session -> {
            var cashier = session.accountId();
            return stations.open(RemittanceWorkflow.cashierActor(session), station, check ->
                    people.cashier(cashier, station, proof ->
                            issue(Action.OPEN, cashier, station, cashier, check, proof, work)));
        });
    }

    public <T> T withCount(String encoded, UUID request, UUID station, CountWork<T> work) {
        return withCount(remittance, people, encoded, request, station, work);
    }

    static <T> T withCount(RemittanceWorkflow remittance, CashierShiftPeople people, String encoded,
                           UUID request, UUID station, CountWork<T> work) {
        return remittance.cashier(encoded, request, station, RemittanceAccess.Action.COUNT, (cashier, access) ->
                people.cashier(cashier, station, proof -> issue(Action.COUNT, cashier, station, cashier,
                        resource -> RemittanceAccess.Action.COUNT.requireScope(resource, access, cashier, station),
                        proof, (id, shift) -> work.apply(id, access, shift))));
    }

    private static <T> T issue(Action action, UUID actor, UUID site, UUID cashier, Consumer<Object> check,
                               CashierShiftPeople.Proof people, BiFunction<UUID, CashierShiftAccess, T> work) {
        var resource = Objects.requireNonNull(people.resource());
        var thread = Thread.currentThread();
        class Bound implements CashierShiftAccess {
            boolean active = true;
            boolean failed;
            List<UUID> checked;
            UUID submitter;
            @Override public void requireDistinctSubmitter(Object actual, UUID station, UUID target, UUID courier) {
                requireCurrent(actual, Action.COUNT, actor, station, target);
                failed = true;
                if (courier == null || courier.equals(new UUID(0, 0)) || courier.equals(target)
                        || submitter != null && !submitter.equals(courier)) throw denied();
                people.requireDistinctSubmitter(courier);
                submitter = courier;
                failed = false;
            }
            public void requireCurrent(Object actual, Action operation, UUID who, UUID station, UUID target) {
                if (!active || thread != Thread.currentThread()) throw denied();
                if (failed || resource != actual || operation != action || !actor.equals(who)
                        || !site.equals(station) || !cashier.equals(target)) {
                    failed = true;
                    throw denied();
                }
                if (resource != people.resource()) throw denied();
                check.accept(resource);
            }
            public void requireDistinct(Object actual, Action operation, UUID who, UUID station, UUID target,
                                        List<UUID> history) {
                requireCurrent(actual, operation, who, station, target);
                failed = true;
                if (history == null || (action == Action.ASSIGN) != history.isEmpty()) throw denied();
                var snapshot = List.copyOf(history);
                if (checked != null && !checked.equals(snapshot)) throw denied();
                people.requireDistinct(snapshot);
                checked = snapshot;
                failed = false;
            }
        }
        var proof = new Bound();
        try {
            proof.requireCurrent(resource, action, actor, site, cashier);
            T result = work.apply(actor, proof);
            if (proof.checked == null || action == Action.COUNT && proof.submitter == null) throw denied();
            if (action == Action.COUNT) proof.requireDistinctSubmitter(resource, site, cashier, proof.submitter);
            proof.requireDistinct(resource, action, actor, site, cashier, proof.checked);
            return result;
        } finally { proof.active = false; }
    }

    private static SecurityException denied() { return new SecurityException("CASHIER_SHIFT_SCOPE_REQUIRED"); }
}
