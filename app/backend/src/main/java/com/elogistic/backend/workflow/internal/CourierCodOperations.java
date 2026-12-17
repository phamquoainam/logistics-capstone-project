package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference;
import com.elogistic.backend.orders.api.PendingCodBookings;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Enter from an issued CourierAdmission transaction only. */
public final class CourierCodOperations {
    private final CourierCodLoad loads;
    private final CourierCodPending pending;
    private final CourierCodConfirmation confirmations;
    private final CourierCodReceiptLookup receipts;
    private final Runnable policy;
    private final PendingCodBookings.Modes modes;

    CourierCodOperations(CourierCodLoad loads, CourierCodPending pending, CourierCodConfirmation confirmations,
                         CourierCodReceiptLookup receipts, Runnable policy, PendingCodBookings.Modes modes) {
        this.modes = java.util.Objects.requireNonNull(modes);
        this.loads = loads;
        this.pending = pending;
        this.confirmations = confirmations;
        this.receipts = receipts;
        this.policy = policy;
    }

    public CourierCodPending.Detail read(CourierDeliveryCompletionCommands.Access admission, Reference assignment,
                                          UUID shipment) {
        return checked(() -> loads.withCurrent(admission, assignment, shipment,
                (resource, view, items) -> pending.read(resource, admission, shipment, view, items)));
    }

    public Result confirm(CourierDeliveryCompletionCommands.Access admission, Reference assignment,
                          UUID shipment, Submission submission) {
        return checked(() -> loads.withCurrent(admission, assignment, shipment,
                (resource, view, items) -> confirmations.confirm(resource, admission, shipment, view, items, submission),
                () -> receipts.find(admission, assignment.assignmentId(), shipment, submission.key())));
    }

    private <T> T checked(Supplier<T> work) {
        policy.run();
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("COD_TRANSACTION_REQUIRED");
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { policy.run(); }
        });
        T result = work.get();
        policy.run();
        return result;
    }

    public PendingCodBookings.Mode mode(CourierDeliveryCompletionCommands.Access admission, Reference assignment,
                                         Binding anchor) {
        return checked(() -> modes.verifyMode(admission, anchor, () -> {
            var current = loads.withCurrent(admission, assignment, anchor.shipmentId(), (resource, view, items) -> {
                if (!items.containsKey(anchor)) throw new SecurityException("COD_AUTHORITY_REQUIRED");
                return pending.read(resource, admission, anchor.shipmentId(), view, items);
            });
            if (!(current.result() instanceof Pending)) throw new IllegalStateException("COD_SOURCE_UNAVAILABLE");
        }, () -> loads.requireReleased(admission, assignment, anchor)));
    }
}
