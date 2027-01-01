package com.elogistic.backend.identity.api.finance;

import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import java.util.Collection;
import java.util.UUID;
import java.util.function.Function;

/** One TEST duty bound to a live FINANCE request. A locator never grants access. */
public interface FinanceDutyAdmission {
    enum Action { READ, CLOSE, CONTROL_RECORD, CONTROL_RECEIPT, REVIEW_RECORD, REVIEW_RECEIPT, RESOLVE, RESOLUTION_RECEIPT,
        FREIGHT_APPROVE, FREIGHT_RECEIPT, SETTLEMENT, SETTLEMENT_PREPARE, SETTLEMENT_APPROVE, SETTLEMENT_PAYOUT }
    enum Kind { PERSONAL, MERCHANT }
    record Target(Action action, UUID scope, UUID key, UUID caseId, long caseRevision) {
        @Override public String toString() { return "FinanceTarget[redacted]"; }
    }
    record Grant(UUID actor, UUID assignment, long version, Kind kind, UUID beneficiary, UUID shipment) {
        @Override public String toString() { return "FinanceGrant[redacted]"; }
    }
    interface Proof {
        Grant requireCurrent(Object resource);
        void requireDistinct(Object resource, Collection<UUID> participants);
        Object resource();
    }
    <T> T execute(StaffRequestContext.Request request, Target target, Function<Proof,T> work);
    Kind requirePayoutPlan(Object resource, UUID beneficiary, UUID reviewer, Collection<UUID> participants,
                           UUID payer, UUID assignment, long version);
}
