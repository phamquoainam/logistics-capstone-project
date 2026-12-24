package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.CashierShiftAccess;
import java.util.UUID;

/** A single authenticated Station operation. Finance verifies the complete assignment
 * history in this callback. An original key never substitutes for current authority.
 */
public interface CashierOpeningWorkflow {
    @FunctionalInterface
    interface Work<T> {
        T apply(UUID actor, CashierShiftAccess staff);
    }

    <T> T current(String encoded, UUID request, UUID station, Work<T> work);
    <T> T confirm(String encoded, UUID request, UUID station, UUID key, Work<T> work);
    <T> T receipt(String encoded, UUID request, UUID station, UUID key, Work<T> work);
}
