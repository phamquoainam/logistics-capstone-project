package com.elogistic.backend.finance.api;

import java.time.LocalDate;
import java.util.UUID;

/** Read-only, server-calculated totals from one immutable FIN-04 period and current Finance decisions. */
public interface CodSettlementPreview {
    record Summary(UUID organization, UUID period, LocalDate businessDate, int shipmentCount, int deductionCount,
                   long grossVnd, long deductionsVnd, String sourceDigest) {
        public Summary {
            if (invalid(organization) || invalid(period) || businessDate == null || businessDate.getYear() < 1
                    || businessDate.getYear() > 9999 || shipmentCount <= 0 || deductionCount < 0
                    || grossVnd < shipmentCount || deductionsVnd < deductionCount
                    || (deductionCount == 0) != (deductionsVnd == 0)
                    || sourceDigest == null || !sourceDigest.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("INVALID_SETTLEMENT_PREVIEW");
        }

        private static boolean invalid(UUID value) {
            return value == null || value.equals(new UUID(0, 0));
        }

        public long netVnd() { return grossVnd - deductionsVnd; }
        @Override public String toString() { return "SettlementSummary[redacted]"; }
    }

    Summary summarize(CodSettlementAccess access, UUID organization, LocalDate businessDate);
}
