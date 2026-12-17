package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.internal.domain.CashierCountReview.Observed;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Resolved from trusted deployment policy, never from the submitted breakdown. */
public final class CashierDenominations {
    private static final CashierDenominations SIMULATED_VND_1 = new CashierDenominations(
            List.of(1L, 1000L, 2000L, 5000L, 10000L, 20000L, 50000L, 100000L, 200000L, 500000L), 1000);

    private final List<Long> values;
    private final long unitLimit;

    private CashierDenominations(List<Long> values, long unitLimit) {
        this.values = values;
        this.unitLimit = unitLimit;
    }

    public static CashierDenominations require(String environment, String version) {
        if (("LOCAL".equals(environment) || "TEST".equals(environment)) && "SIMULATED_VND_1".equals(version))
            return SIMULATED_VND_1;
        throw new IllegalArgumentException("COD_DENOMINATION_POLICY_UNAVAILABLE");
    }

    /** Canonical storage order. Observed has checked duplicates, arithmetic and the explicit total. */
    public List<Long> quantities(Observed count) {
        var result = new ArrayList<>(Collections.nCopies(values.size(), 0L));
        for (var note : count.notes()) {
            int index = values.indexOf(note.denominationVnd());
            if (index < 0 || (index == 0 && note.quantity() >= unitLimit))
                throw new IllegalArgumentException("COD_DENOMINATION_INVALID");
            result.set(index, note.quantity());
        }
        return List.copyOf(result);
    }
}
