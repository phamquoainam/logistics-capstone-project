package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.GrantInput;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcWorkforceSiteAssignments;
import com.elogistic.backend.identity.api.StaffAdministration;
import com.elogistic.backend.identity.api.WorkforceCommands;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;

import static com.elogistic.backend.identity.internal.infrastructure.StationSortingCommandPostgresCases.grantAccess;

/** L010 in an owned PostgreSQL test. The caller admits SYSTEM and owns fixture cleanup. */
final class PickupWorkforceFixture {
    private static final Set<String> PERMISSIONS = Set.of("SITE_READ", "PICKUP_ASSIGNMENT_READ",
            "PICKUP_ASSIGNMENT_WRITE", "PICKUP_TASK_READ", "PICKUP_CONFIRM");
    private final JdbcStaffAdministration administration;
    private final JdbcWorkforceCommands commands;
    private final JdbcWorkforceSiteAssignments assignments;
    private final UUID request;

    PickupWorkforceFixture(DataSource source, JdbcStaffAdministration administration,
                           InvitationProtection protection, UUID request) {
        this.administration = administration;
        this.request = request;
        commands = new JdbcWorkforceCommands(source, administration, protection, () -> false, false, true);
        assignments = new JdbcWorkforceSiteAssignments(source, false, true);
    }

    record Issued(UUID assignmentId, WorkforceCommands.Receipt receipt) {}

    Issued grant(UUID key, UUID staff, long staffVersion, UUID station, String permission, Instant from, Instant until) {
        if (!PERMISSIONS.contains(permission)) throw new IllegalArgumentException("L010_PERMISSION_REQUIRED");
        return change(key, new WorkforceCommands.ScopeMutation(staff, staffVersion, "GRANT_SITE", station,
                null, permission, from, until, "Isolated Pickup assignment"));
    }

    Issued revoke(UUID key, Issued grant, long assignmentVersion) {
        if (!"GRANT_SITE".equals(grant.receipt().operation())) throw new IllegalArgumentException("L010_GRANT_REQUIRED");
        return change(key, new WorkforceCommands.ScopeMutation(grant.receipt().targetId(), assignmentVersion,
                "REVOKE_SITE", null, grant.assignmentId(), null, null, null, "Isolated Pickup cleanup"));
    }

    private Issued change(UUID key, WorkforceCommands.ScopeMutation input) {
        return administration.execute(request, input.accountId(), context -> {
            if (!"TEST".equals(context.environment())) throw new IllegalStateException("TEST_ONLY");
            var plan = commands.prepareScope(context, key, input);
            var result = new Issued(plan.assignmentId(), plan.receipt());
            if (result.receipt().replayed()) return result;
            var access = grantAccess(context, plan);
            if ("GRANT_SITE".equals(input.operation())) {
                assignments.grant(access, new GrantInput(input.siteId(), input.permission(),
                        input.effectiveFrom(), input.effectiveTo()));
            } else {
                assignments.revoke(access, input.expectedVersion());
            }
            return result;
        });
    }
}
