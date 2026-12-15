package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * BC-074 Site permission check for submission, receipt access and replay.
 * Only use inside a live Courier admission. The owner must also verify the actual
 * parcel, current assignment, Station, holder and Orders evidence through commit.
 * Neither a grant list nor the retained comparison below is a bearer credential.
 */
public final class DeliveryFailureSiteScope {
    public static final String PERMISSION = "DELIVERY_FAILURE_CONFIRM";

    private final String environment;
    private final ActiveAssignment assignment;
    private final Map<String, Grant> grants;

    private DeliveryFailureSiteScope(String environment, ActiveAssignment assignment, Map<String, Grant> grants) {
        this.environment = environment;
        this.assignment = assignment;
        this.grants = Map.copyOf(grants);
    }

    /** Resolve afresh even for an original-key receipt. Never inherit DELIVERY_CONFIRM. */
    public static DeliveryFailureSiteScope require(String environment, CourierAccess courier, Object resource,
                                                   ActiveAssignment assignment, Collection<Grant> rows, Instant now) {
        if (!("LOCAL".equals(environment) || "TEST".equals(environment))
                || courier == null || resource == null || assignment == null) throw new ScopeChanged();
        courier.requireCurrent(resource);
        if (!assignment.courierId().equals(courier.accountId())) throw new ScopeChanged();
        return new DeliveryFailureSiteScope(environment, assignment, currentGrants(assignment, rows, now));
    }

    /** For the owner's private transaction check, alongside its separate session and holder checks. */
    public void requireUnchanged(String environment, ActiveAssignment current, Collection<Grant> rows, Instant now) {
        if (!this.environment.equals(environment) || !assignment.equals(current)
                || !grants.equals(currentGrants(current, rows, now))) throw new ScopeChanged();
    }

    private static Map<String, Grant> currentGrants(ActiveAssignment assignment, Collection<Grant> rows, Instant now) {
        if (rows == null || now == null) throw new ScopeChanged();
        var active = new HashMap<String, Grant>();
        for (var row : rows) {
            if (row == null) throw new ScopeChanged();
            if (!assignment.siteId().equals(row.siteId()) || !assignment.courierId().equals(row.accountId())
                    || !"ACTIVE".equals(row.state())) continue;
            String permission = row.permission();
            if (!"SITE_READ".equals(permission) && !"DELIVERY_ASSIGNMENT_READ".equals(permission)
                    && !PERMISSION.equals(permission)) continue;
            if (row.id() == null || row.id().equals(new UUID(0, 0)) || row.version() <= 0
                    || row.effectiveFrom() == null || row.effectiveTo() == null
                    || !row.effectiveFrom().isBefore(row.effectiveTo())) throw new ScopeChanged();
            if (now.isBefore(row.effectiveFrom()) || !now.isBefore(row.effectiveTo())) continue;
            if (active.putIfAbsent(permission, row) != null) throw new ScopeChanged();
        }
        if (active.size() != 3 || active.values().stream().map(Grant::id).distinct().count() != 3) throw new ScopeChanged();
        return active;
    }
}
