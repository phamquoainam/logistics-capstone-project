package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference;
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

    CourierCodOperations(CourierCodLoad loads, CourierCodPending pending, CourierCodConfirmation confirmations,
                         CourierCodReceiptLookup receipts, Runnable policy) {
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
}
