package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.finance.api.CourierCodCollections.Result;
import com.elogistic.backend.finance.api.CourierCodCollections.Recorded;
import com.elogistic.backend.finance.api.CourierCodCollections.ReleasedParcel;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Original-command recovery has no writer, live custody or pending-delivery dependency. */
public final class CourierCodReceiptLookup {
    private final DeliveryAssignments assignments;
    private final CourierCodRecovery recovery;
    private final Runnable policy;

    CourierCodReceiptLookup(DeliveryAssignments assignments, CourierCodRecovery recovery, Runnable policy) {
        this.assignments = assignments;
        this.recovery = recovery;
        this.policy = policy;
    }

    public Result find(CourierDeliveryCompletionCommands.Access access, UUID assignmentId, UUID key) {
        policy.run();
        // The path selects a current authorized assignment. The issued assignment supplies
        // the Station. Finance and Orders independently re-establish the full original binding.
        return assignments.courierDetail(access, assignmentId, view -> {
            var current = view.assignment();
            if (!current.id().equals(assignmentId) || !current.courierId().equals(access.accountId())
                    || current.state() != DeliveryAssignments.State.ASSIGNED) throw new SecurityException();
            var receipt = recovery.recover(access, current.siteId(), key);
            if (receipt instanceof Recorded saved) {
                var load = saved.original().delivery();
                if (!current.id().equals(load.assignment().id()))
                    throw new DeliveryAssignments.Failure(DeliveryAssignments.Code.IDEMPOTENCY_CONFLICT);
                if (load.assignment().version() != current.version() || !load.siteId().equals(current.siteId())
                        || !current.courierId().equals(load.courierId())) throw new SecurityException();
                Map<UUID, Long> expected = load.parcels().stream().collect(
                        Collectors.toMap(ReleasedParcel::parcelId, ReleasedParcel::custodyVersion));
                for (var item : current.items()) {
                    if (!load.shipmentId().equals(item.binding().shipmentId())
                            || !expected.remove(item.binding().parcelId(), Math.incrementExact(item.custodyVersion())))
                        throw new SecurityException();
                    view.requireAssigned(item.binding());
                }
                if (!expected.isEmpty()) throw new SecurityException();
            }
            if (!current.equals(view.assignment())) throw new SecurityException();
            policy.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { policy.run(); }
            });
            return receipt;
        });
    }
}
