package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.api.OperationalStationIntake.SiteAccess;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Each port retains its native physical transaction and authorization checks. */
@Component
@Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.environment", havingValue = "TEST")
public final class OperationsDashboard {
    private final OperationalStaffAdmission ops;
    private final StationInventoryQueries inventory;
    private final DestinationDeliveryEligibility eligibility;
    private final DeliveryAssignments assignments;
    private final LinehaulIncidentHandlingWorkflow incidents;
    private final Optional<PickupPoolReads> pickups;
    private final Optional<StationHandbackInbox> handbacks;
    private final OperationsShipmentRegister register;

    public OperationsDashboard(OperationalStaffAdmission ops, StationInventoryQueries inventory,
            DestinationDeliveryEligibility eligibility, DeliveryAssignments assignments,
            LinehaulIncidentHandlingWorkflow incidents, Optional<PickupPoolReads> pickups,
            Optional<StationHandbackInbox> handbacks, OperationsShipmentRegister register) {
        this.ops = ops;
        this.inventory = inventory;
        this.eligibility = eligibility;
        this.assignments = assignments;
        this.incidents = incidents;
        this.pickups = pickups;
        this.handbacks = handbacks;
        this.register = register;
    }

    public java.util.List<OperationsShipmentRegister.Courier> couriers(Context context,SiteAccess access) {
        ops.requireCurrent(context);
        return register.couriers(context,access);
    }

    public Map<String,Long> metrics(Context context, SiteAccess access) {
        ops.requireCurrent(context);
        var result = new LinkedHashMap<String,Long>();
        var site = access.site();
        var id = site.id();
        var permissions = access.permissions();
        boolean station = "STATION".equals(site.type());
        boolean intake = station && site.capabilities().contains("STATION_INTAKE");
        boolean receiving = site.capabilities().contains("LINEHAUL_RECEIVING");
        boolean stock = (intake || receiving) && permissions.contains("STATION_INVENTORY_READ");
        if (stock) {
            try { result.put("inventory", inventory.list(context, id, null, null, 1).total()); }
            catch (StationInventory.Failure failure) {
                if (failure.code() != StationInventory.Code.INVENTORY_UNAVAILABLE) throw failure;
                result.put("inventory", null);
            }
            if (intake && permissions.contains("STATION_INTAKE") || receiving && permissions.contains("RECEIVING_READ"))
                result.putAll(register.exceptionCounts(context, access));
        }
        if (station && receiving) {
            var actor = actor(context);
            if (stock && permissions.contains("RECEIVING_READ") && permissions.contains("DELIVERY_ELIGIBILITY_READ")) {
                try { result.put("eligible", eligible(actor, id)); }
                catch (DestinationDeliveryFacts.Failure failure) {
                    if (failure.code() != DestinationDeliveryFacts.Code.ELIGIBILITY_UNAVAILABLE) throw failure;
                    result.put("eligible", null);
                }
            }
            if (permissions.contains("DELIVERY_ASSIGNMENT_READ")) {
                try { result.put("assignments", assignments.assignedParcelCount(actor, id)); }
                catch (DeliveryAssignments.Failure failure) {
                    if (failure.code() != DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE) throw failure;
                    result.put("assignments", null);
                }
            }
            // The current Station issuer requires both grants even for its pending queue.
            if (permissions.contains("STATION_HANDBACK_READ") && permissions.contains("STATION_HANDBACK_CONFIRM"))
                handbacks.ifPresent(inbox -> result.put("handbacks", pending(inbox, actor, id)));
        }
        if (permissions.contains("TRANSFER_INCIDENT_READ")) {
            try { incidentCounts(result, context, id); }
            catch (LinehaulPlanning.Failure failure) {
                if (failure.code() != LinehaulPlanning.Code.TRANSFER_UNAVAILABLE) throw failure;
                result.put("incidents", null);
                result.put("incidentOverdue", null);
            }
        }
        if (station && permissions.contains("PICKUP_ASSIGNMENT_READ")) {
            pickups.ifPresent(pool -> {
                var summary = pool.summary(PickupDispatchContext.dispatcher(ops, context), new Ref(id, site.version()));
                result.put("pickup", summary.open());
                result.put("pickupDue", summary.due());
                result.put("pickupOverdue", summary.overdue());
            });
        }
        ops.requireCurrent(context);
        return result;
    }

    private DeliveryAssignments.OpsAccess actor(Context context) {
        return new DeliveryAssignments.OpsAccess() {
            public UUID accountId() { ops.requireCurrent(context); return context.actor().accountId(); }
            public UUID sessionId() { ops.requireCurrent(context); return context.sessionId(); }
            public long securityVersion() { ops.requireCurrent(context); return context.actor().securityVersion(); }
            public UUID requestId() { ops.requireCurrent(context); return context.requestId(); }
            public void requireCurrent(Object resource) { ops.requireCurrent(context, resource); }
        };
    }

    private Long eligible(DeliveryAssignments.OpsAccess actor, UUID site) {
        UUID after = null;
        long count = 0, scanned = 0, total = -1;
        do {
            var page = eligibility.list(actor, site, null, after, 50);
            if (total < 0) total = page.totalHeld();
            if (total != page.totalHeld()) return null;
            for (var item : page.items()) {
                if (item.status() == DestinationDeliveryEligibility.Status.UNKNOWN) return null;
                if (item.status() == DestinationDeliveryEligibility.Status.ELIGIBLE) count++;
            }
            scanned += page.items().size();
            after = page.nextAfter();
        } while (after != null);
        return scanned == total ? count : null;
    }

    private static long pending(StationHandbackInbox inbox, DeliveryAssignments.OpsAccess actor, UUID site) {
        StationHandbackInbox.Cursor after = null;
        long count = 0;
        do {
            var page = inbox.pending(actor, site, after, 20);
            count += page.items().size();
            after = page.next();
        } while (after != null);
        return count;
    }

    private void incidentCounts(Map<String,Long> result, Context context, UUID site) {
        UUID after = null;
        long active = 0, overdue = 0, scanned = 0, total = -1;
        do {
            var page = incidents.inbox(context, site, after, 50);
            if (total < 0) total = page.total();
            if (total != page.total()) throw new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE);
            for (var row : page.items()) {
                if (row.incidentCase().state() == LinehaulIncidentHandling.State.RESOLVED) continue;
                active++;
                if (row.ackOverdue() || row.resolutionOverdue()) overdue++;
            }
            scanned += page.items().size();
            after = page.nextAfter();
        } while (after != null);
        result.put("incidents", scanned == total ? active : null);
        result.put("incidentOverdue", scanned == total ? overdue : null);
    }
}
