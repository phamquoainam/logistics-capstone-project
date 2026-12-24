package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.LinehaulHandover;
import com.elogistic.backend.dispatch.api.LinehaulPlanning;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Compares the current finite Station grants inside an already admitted Identity callback.
 * Neither an assignment nor a receipt supplies the other party's permissions.
 */
public final class StationReceivingScope {
    public enum Operation {
        PICKUP_ASSIGNMENT_READ("PICKUP_ASSIGNMENT_READ"),
        PICKUP_ASSIGNMENT_WRITE("PICKUP_ASSIGNMENT_READ", "PICKUP_ASSIGNMENT_WRITE"),
        PICKUP_TASK_READ("PICKUP_TASK_READ"),
        PICKUP_TASK_CONFIRM("PICKUP_TASK_READ", "PICKUP_CONFIRM"),
        PICKUP_READ("PICKUP_RECEIVING_READ"),
        PICKUP_CONFIRM("PICKUP_RECEIVING_READ", "PICKUP_RECEIVING_CONFIRM"),
        HANDBACK_READ("STATION_HANDBACK_READ"),
        HANDBACK_CONFIRM("STATION_HANDBACK_READ", "STATION_HANDBACK_CONFIRM"),
        COURIER_HANDBACK_LOOKUP("DELIVERY_HANDBACK_CONFIRM"),
        COURIER_HANDBACK("DELIVERY_HANDBACK_CONFIRM"),
        COURIER_HISTORY("COD_REMITTANCE_READ"),
        SUBMIT("COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT"),
        SHIFT_ASSIGN("COD_CASHIER_ASSIGN"),
        SHIFT_OPEN("COD_CASHIER_READ", "COD_CASHIER_COUNT", "COD_CASHIER_CLOSE"),
        CASHIER_HISTORY("COD_CASHIER_READ"),
        COUNT("COD_CASHIER_READ", "COD_CASHIER_COUNT"),
        CLOSE("COD_CASHIER_READ", "COD_CASHIER_CLOSE"),
        COD_READ("DELIVERY_ASSIGNMENT_READ", "DELIVERY_CONFIRM", "COD_COLLECTION_READ"),
        COD_CONFIRM("DELIVERY_ASSIGNMENT_READ", "DELIVERY_CONFIRM", "COD_COLLECTION_READ", "COD_COLLECTION_CONFIRM");

        public boolean remittance() { return cashier() || this == COURIER_HISTORY || this == SUBMIT; }
        private boolean cashier() { return this == CASHIER_HISTORY || this == COUNT || this == CLOSE; }
        public boolean finiteStation() { return cod() || remittance() || this == SHIFT_ASSIGN || this == SHIFT_OPEN; }
        public boolean cod() { return this == COD_READ || this == COD_CONFIRM; }
        public boolean courierHandback() { return this == COURIER_HANDBACK_LOOKUP || this == COURIER_HANDBACK; }

        public boolean courierTask() {
            return this == PICKUP_TASK_READ || this == PICKUP_TASK_CONFIRM;
        }

        public boolean collection() {
            return courierTask() || this == PICKUP_ASSIGNMENT_READ || this == PICKUP_ASSIGNMENT_WRITE;
        }

        private final Set<String> permissions;
        Operation(String... required) {
            var permissions = new java.util.HashSet<>(Set.of(required));
            if (!permissions.contains("COD_CASHIER_READ")) permissions.add("SITE_READ");
            this.permissions = Set.copyOf(permissions);
        }
    }

    /** Single current active STATION with SITE_READ, resolved under the Network lock. */
    public record Station(String environment, UUID id, long version, Instant observedAt, List<Grant> grants) {
        public Station { grants = List.copyOf(grants); }
    }

    private final Operation operation;
    private final String environment;
    private final UUID actor;
    private final UUID site;
    private final long version;
    private final Map<String, Grant> grants;
    private final Map<String, Grant> confirmation;
    private boolean projected;

    private StationReceivingScope(Operation operation, String environment, UUID actor, UUID site, Station station) {
        if (operation == null || !("LOCAL".equals(environment) || "TEST".equals(environment))
                || !valid(actor) || !valid(site) || station == null || station.version() < 1) throw new ScopeChanged();
        this.operation = operation;
        this.environment = environment;
        this.actor = actor;
        this.site = site;
        this.version = station.version();
        this.grants = current(station, operation);
        this.confirmation = operation == Operation.PICKUP_READ ? confirmation(station) : Map.of();
    }

    public static StationReceivingScope ops(Operation operation, String environment, LinehaulHandover.OpsAccess access,
                                            Object resource, UUID site, Station station) {
        if (access == null || !valid(access.sessionId()) || !valid(access.requestId()) || access.securityVersion() < 1
                || operation == null || operation.finiteStation() || operation.courierTask() || operation.courierHandback()) throw new ScopeChanged();
        return new StationReceivingScope(operation, environment, account(access, resource), site, station);
    }

    /** A target is not a logged-in actor. Only an admitted dispatcher may verify the target's task grants. */
    public java.util.function.Consumer<Station> pickupAssignee(UUID courier, Station station) {
        if (operation != Operation.PICKUP_ASSIGNMENT_WRITE || actor.equals(courier)
                || station == null || station.version() != version) throw new ScopeChanged();
        return new StationReceivingScope(Operation.PICKUP_TASK_CONFIRM, environment, courier, site, station)::requireUnchanged;
    }

    /** Site admission only. CUR-05 must still bind the current assignment to this Courier in the callback. */
    public static StationReceivingScope pickupTask(Operation operation, String environment,
                                                   DeliveryAssignments.CourierAccess access, Object resource,
                                                   UUID site, Station station) {
        if (operation == null || !operation.courierTask() || access == null || !valid(access.sessionId())
                || !valid(access.requestId()) || access.securityVersion() < 1) throw new ScopeChanged();
        return new StationReceivingScope(operation, environment, account(access, resource), site, station);
    }

    public static StationReceivingScope shift(Operation operation, String environment, CourierSites.Access access,
                                               Object resource, UUID site, Station station) {
        boolean admitted = switch (access) {
            case LinehaulHandover.OpsAccess manager -> operation == Operation.SHIFT_ASSIGN
                    && valid(manager.sessionId()) && valid(manager.requestId()) && manager.securityVersion() > 0;
            case RemittanceStations.Actor cashier -> operation == Operation.SHIFT_OPEN && cashier.cashier()
                    && valid(cashier.sessionId()) && valid(cashier.requestId()) && cashier.securityVersion() > 0;
            default -> false;
        };
        if (!"TEST".equals(environment) || !admitted) throw new ScopeChanged();
        return new StationReceivingScope(operation, environment, account(access, resource), site, station);
    }

    public java.util.function.Consumer<Station> cashierTarget(UUID cashier, Station station) {
        if (operation != Operation.SHIFT_ASSIGN || actor.equals(cashier)
                || station == null || station.version() != version) throw new ScopeChanged();
        return new StationReceivingScope(Operation.SHIFT_OPEN, environment, cashier, site, station)::requireUnchanged;
    }

    public static StationReceivingScope remittance(Operation operation, String environment,
            RemittanceStations.Actor access, Object resource, UUID site, Station station) {
        if (!"TEST".equals(environment) || operation == null || !operation.remittance()
                || access == null || access.cashier() != operation.cashier() || !valid(access.sessionId())
                || !valid(access.requestId()) || access.securityVersion() < 1) throw new ScopeChanged();
        return new StationReceivingScope(operation, environment, account(access, resource), site, station);
    }

    public void requireRemittancePermission(String permission) {
        if (!operation.remittance() || permission == null || !grants.containsKey(permission)) throw new ScopeChanged();
    }

    public static StationReceivingScope cod(Operation operation, String environment, LinehaulPlanning.CourierAccess access,
                                             Object resource, UUID site, Station station) {
        if (operation == null || !operation.cod() || access == null || access instanceof LinehaulHandover.OpsAccess
                || !valid(access.sessionId()) || !valid(access.requestId()) || access.securityVersion() < 1)
            throw new ScopeChanged();
        return new StationReceivingScope(operation, environment, account(access, resource), site, station);
    }

    /** Site admission for an immutable V93 lookup only. This scope cannot confirm a handback. */
    public static StationReceivingScope courierLookup(String environment, DeliveryAssignments.CourierAccess access,
                                                     Object resource, UUID site, Station station) {
        if (access == null || !valid(access.sessionId()) || !valid(access.requestId()) || access.securityVersion() < 1)
            throw new ScopeChanged();
        return new StationReceivingScope(Operation.COURIER_HANDBACK_LOOKUP, environment,
                account(access, resource), site, station);
    }

    public static StationReceivingScope courier(String environment, DeliveryAssignments.CourierAccess access,
                                                Object resource, ActiveAssignment assignment, Station station) {
        if (access == null || !valid(access.sessionId()) || !valid(access.requestId()) || access.securityVersion() < 1)
            throw new ScopeChanged();
        var actor = account(access, resource);
        if (assignment == null || !assignment.courierId().equals(actor)) throw new ScopeChanged();
        return new StationReceivingScope(Operation.COURIER_HANDBACK, environment, actor, assignment.siteId(), station);
    }

    private static UUID account(CourierSites.Access access, Object resource) {
        if (access == null || resource == null) throw new ScopeChanged();
        access.requireCurrent(resource);
        return access.accountId();
    }

    public void require(Operation expected, UUID account, UUID station, long siteVersion) {
        if (operation != expected || !actor.equals(account) || !site.equals(station) || siteVersion != version)
            throw new ScopeChanged();
    }

    /** Private transaction recheck. The Identity and assignment owners retain their own checks. */
    public void requireUnchanged(Station station) {
        if (!grants.equals(current(station, operation))) throw new ScopeChanged();
        if (projected && !confirmation.equals(confirmation(station))) throw new ScopeChanged();
    }

    /** A display hint on the clerk's own detail. Commands always need a new PICKUP_CONFIRM admission. */
    public boolean canConfirmPickup() {
        if (operation != Operation.PICKUP_READ) throw new ScopeChanged();
        projected = true;
        return !confirmation.isEmpty();
    }

    private Map<String, Grant> confirmation(Station station) {
        try { return current(station, Operation.PICKUP_CONFIRM); }
        catch (ScopeChanged readOnly) { return Map.of(); }
    }

    private Map<String, Grant> current(Station station, Operation operation) {
        if (station == null || !environment.equals(station.environment()) || !site.equals(station.id())
                || version != station.version() || station.observedAt() == null) throw new ScopeChanged();
        var active = new HashMap<String, Grant>();
        for (var row : station.grants()) {
            if (!actor.equals(row.accountId()) || !site.equals(row.siteId()) || !"ACTIVE".equals(row.state())
                    || row.permission() == null || !operation.permissions.contains(row.permission())) continue;
            if (!valid(row.id()) || row.version() < 1 || row.effectiveFrom() == null || row.effectiveTo() == null
                    || !row.effectiveFrom().isBefore(row.effectiveTo())
                    || operation.finiteStation() && (Instant.MIN.equals(row.effectiveFrom()) || Instant.MAX.equals(row.effectiveTo())))
                throw new ScopeChanged();
            if (station.observedAt().isBefore(row.effectiveFrom())
                    || !station.observedAt().isBefore(row.effectiveTo())) continue;
            if (active.putIfAbsent(row.permission(), row) != null) throw new ScopeChanged();
        }
        if (!active.keySet().equals(operation.permissions)
                || active.values().stream().map(Grant::id).distinct().count() != active.size()) throw new ScopeChanged();
        return Map.copyOf(active);
    }

    private static boolean valid(UUID id) {
        return id != null && (id.getLeastSignificantBits() != 0 || id.getMostSignificantBits() != 0);
    }
}
