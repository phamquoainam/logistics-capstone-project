package com.elogistic.backend.finance.api;

/** One original R24 command. Only the owning transaction may return the committed result to the caller. */
@FunctionalInterface
public interface CodReconciliationClose {
    CodReconciliationReceipts.Receipt close(CodReconciliationAccess access, CodReconciliationReceipts.Original command);
}
