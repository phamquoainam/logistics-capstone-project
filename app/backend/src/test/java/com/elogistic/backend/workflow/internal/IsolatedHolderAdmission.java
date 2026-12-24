package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.finance.CashierAdmission;
import java.util.Objects;

/** Explicit TEST driver adapter. Identity validates the current request and rechecks it through commit. */
public final class IsolatedHolderAdmission {
    private IsolatedHolderAdmission() {}

    public static RemittanceWorkflow.HolderAdmission from(CashierAdmission.Holder identity) {
        Objects.requireNonNull(identity);
        return (operation, station, key) -> {
            var expected = new CashierAdmission.HolderRequest(switch (operation) {
                case DECLARE -> CashierAdmission.HolderOperation.DECLARE;
                case RECEIPT -> CashierAdmission.HolderOperation.RECEIPT;
            }, station, key);
            return Objects.requireNonNull(identity.bind(expected));
        };
    }
}
