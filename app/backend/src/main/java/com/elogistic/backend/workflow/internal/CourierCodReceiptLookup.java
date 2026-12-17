package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.CourierCodCollections.Result;
import com.elogistic.backend.orders.api.OriginalCodDeliveryReads;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Original-command recovery has no writer, live assignment, custody or pending-delivery dependency. */
public final class CourierCodReceiptLookup {
    private final OriginalCodDeliveryReads history;
    private final CourierCodRecovery recovery;
    private final Runnable policy;

    CourierCodReceiptLookup(OriginalCodDeliveryReads history, CourierCodRecovery recovery, Runnable policy) {
        this.history = history;
        this.recovery = recovery;
        this.policy = policy;
    }

    public Result find(CourierDeliveryCompletionCommands.Access access, UUID assignmentId, UUID shipmentId, UUID key) {
        policy.run();
        UUID station = history.originalStation(access, assignmentId, shipmentId);
        // An issued Station proof still has to cover all five current grants before
        // Finance may read by original key and Orders may project the completed load.
        var receipt = recovery.recover(access, station, key);
        policy.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { policy.run(); }
        });
        return receipt;
    }
}
