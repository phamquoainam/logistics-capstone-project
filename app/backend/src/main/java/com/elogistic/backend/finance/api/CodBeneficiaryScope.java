package com.elogistic.backend.finance.api;

import java.util.Collection;
import java.util.UUID;

/** Finance checks the immutable beneficiary registry, Identity owns people and duties. */
public interface CodBeneficiaryScope {
    void requireCurrent(Object resource, UUID beneficiary, boolean personal);

    interface PayoutPlan {
        boolean personal(Object resource, UUID beneficiary, UUID reviewer, Collection<UUID> participants,
                            UUID payer, UUID assignment, long version);
    }
}
