package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.internal.application.CourierHandback;
import com.elogistic.backend.dispatch.internal.application.CourierHandback.Command;
import com.elogistic.backend.dispatch.internal.application.CourierHandback.StoredConfirmation;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.KeyState;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import java.sql.SQLException;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;

/** BC-077 isolated TEST composition. Execute inside the native transaction and
 * publish only after commit. The caller supplies the original server designation.
 * No current possession, new confirmation, retry or Station action on this path. */
public final class JdbcCourierHandbackRecovery {
    private final JdbcStationReceivingScope stations;
    private final JdbcCourierHandbackEvidence evidence;
    private final HandbackRequestReads.History orders;

    public JdbcCourierHandbackRecovery(DataSource source, String environment, BooleanSupplier enabled,
                                       HandbackRequestReads.History orders) {
        if (!"TEST".equals(environment)) throw new ScopeChanged();
        this.stations = new JdbcStationReceivingScope(source, environment, enabled);
        this.evidence = new JdbcCourierHandbackEvidence(source, enabled);
        this.orders = Objects.requireNonNull(orders);
    }

    public Committed recover(CourierAccess actor, Command command) {
        return withScope(actor, command, (scope, resource, locked) ->
                recoverLocked(scope, resource, command, locked, orders));
    }

    @FunctionalInterface
    interface Action {
        Committed apply(StationReceivingScope scope, Object resource, JdbcCourierHandbackEvidence.Locked locked);
    }

    Committed withScope(CourierAccess actor, Command command, Action action) {
        var original = command.original();
        // The assignment at failure supplies the actor and Station for admission
        // only. V93 independently proves every original assignment and revision.
        var atFailure = original.items().getFirst().release().assignment();
        var assignment = new ActiveAssignment(atFailure.id(), original.courierId(),
                original.station().id(), atFailure.version());
        if (actor == null || !original.courierId().equals(actor.accountId())) throw new ScopeChanged();
        // V95 acquires Identity before Network. Do not take the Station read lock first.
        try {
            return evidence.withKey(actor, command.key(), original, command.confirmed(), locked ->
                    stations.courier(actor, assignment, (resource, who, scope) ->
                            action.apply(scope, resource, locked)));
        } catch (DataAccessException failure) {
            if (failure.getMostSpecificCause() instanceof SQLException sql && "42501".equals(sql.getSQLState()))
                throw new ScopeChanged();
            throw failure;
        }
    }

    /** Also usable to verify readback in the original writer's live callback. */
    public static Committed recoverLocked(StationReceivingScope scope, Object resource, Command command,
                                          JdbcCourierHandbackEvidence.Locked locked, HandbackRequestReads.History orders) {
        var state = locked.state();
        if (state == KeyState.VERIFIED_UNUSED)
            throw new DeliveryAssignments.Failure(DeliveryAssignments.Code.RESOURCE_NOT_FOUND);
        if (state != KeyState.RECORDED) throw new IllegalStateException("COURIER_HANDBACK_UNAVAILABLE");
        CourierHandback.ConfirmationSource source = (actual, target) -> {
            var snapshot = locked.confirmation(actual, target.key(), target.original());
            var row = snapshot.row();
            return new CourierHandback.ConfirmationEvidence(new StoredConfirmation(row.id(), row.request(),
                    row.shipmentId(), row.courierId(), row.station(), row.itemCount(), row.environment(),
                    row.operationKey(), row.confirmedAt()), snapshot.verifiedHandbackTerms());
        };
        var history = CourierHandback.recordedHistory(scope, resource, command, source, orders);
        var recovered = CourierHandback.recover(scope, command, history, resource);
        if (!recovered.equals(locked.original())) throw new ScopeChanged();
        return recovered;
    }
}
