package com.elogistic.backend.finance.api;

import java.util.List;
import java.util.UUID;

/**
 * Scoped callback issued by Workforce for one Station, authenticated actor and target.
 * Never deserialize a proof or a list of assigning actors from a client. The issuer
 * guards the underlying people, membership and effective grants through commit.
 * COUNT additionally requires the independent RemittanceAccess check.
 */
public interface CashierShiftAccess {
    default void requireDistinctSubmitter(Object resource, UUID stationId, UUID cashierId, UUID courierId) {
        throw new SecurityException("COUNT_SUBMITTER_REQUIRED");
    }

    enum Action { ASSIGN, REASSIGN, OPEN, COUNT }

    void requireCurrent(Object resource, Action action, UUID actorId,
                        UUID stationId, UUID cashierId);

    /**
     * Called with every ASSIGN/REASSIGN actor in revision order, including repeats.
     * Only a new ASSIGN has no predecessors. Check the issuing manager independently.
     */
    void requireDistinct(Object resource, Action action, UUID actorId,
                         UUID stationId, UUID cashierId, List<UUID> assignmentActors);
}
