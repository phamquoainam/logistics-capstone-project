package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CodSettlementHistory.Stage;

/** FIN-06, scoped to the approved freight in one verified DEC-19 view.
 * Never an organization balance, a new allocation or an authorization to pay. */
public record SettlementFreight(long outstandingVnd, long reservedVnd, long deductedVnd, long availableVnd) {
    public SettlementFreight {
        if (reservedVnd < 0 || deductedVnd < 0 || availableVnd < 0
                || outstandingVnd != Math.addExact(reservedVnd, availableVnd))
            throw new IllegalArgumentException("INVALID_SETTLEMENT_FREIGHT");
    }

    public static SettlementFreight preview(CodSettlementPreview.Summary preview) {
        return new SettlementFreight(preview.deductionsVnd(), 0, 0, preview.deductionsVnd());
    }

    /** JdbcSettlementHistory verifies the committed journal and independent result before returning History. */
    public static SettlementFreight history(CodSettlementHistory.History history) {
        var last = history.events().getLast();
        boolean applied = (last.stage() == Stage.SUCCEEDED && last.resultReceipt() != null)
                || (last.stage() == Stage.APPROVED && history.netVnd() == 0);
        long freight = history.deductionsVnd();
        return applied ? new SettlementFreight(0, 0, freight, 0)
                : new SettlementFreight(freight, freight, 0, 0);
    }

    @Override public String toString() { return "SettlementFreight[redacted]"; }
}
