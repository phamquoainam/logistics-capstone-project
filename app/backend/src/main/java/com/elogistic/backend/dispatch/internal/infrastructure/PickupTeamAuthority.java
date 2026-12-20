package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Station issuer for BC-244 only. Called after server-side roster selection.
 * Require Native SITE_READ + PICKUP_TEAM_READ for the leader and independent
 * SITE_READ + PICKUP_TASK_READ plus current Identity for every member at the
 * exact Station revision. Bind the physical resource, thread and environment.
 * Retain private grant, name and Station checks through commit. Fail the entire
 * read on denial, changing evidence or a missing member. Never impersonate a member.
 */
@FunctionalInterface
public interface PickupTeamAuthority {
    Map<UUID, String> requireMembers(CourierAccess leader, Object resource, Ref station, List<UUID> members);
}
