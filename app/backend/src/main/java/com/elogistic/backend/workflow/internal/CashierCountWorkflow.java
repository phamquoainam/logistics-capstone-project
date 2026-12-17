package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.RemittanceAccess;
import java.util.UUID;

/** Dedicated issuer. The operation, Station and original key come from the guarded request.
 * No proof escapes the authenticated callback or its original transaction.
 */
public interface CashierCountWorkflow {
    @FunctionalInterface
    interface CountWork<T> {
        T apply(UUID actor, RemittanceAccess access, CashierShiftAccess staff);
    }

    <T> T preview(String encoded, UUID request, UUID station, CountWork<T> work);
    <T> T confirm(String encoded, UUID request, UUID station, UUID key, CountWork<T> work);
    <T> T receipt(String encoded, UUID request, UUID station, UUID key, RemittanceWorkflow.Work<T> work);
}
