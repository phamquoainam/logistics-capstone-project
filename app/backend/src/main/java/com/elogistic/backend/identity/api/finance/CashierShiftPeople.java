package com.elogistic.backend.identity.api.finance;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Internal port. No person identifier is returned to the caller or accepted from a client. */
public interface CashierShiftPeople {
    record Candidate(UUID accountId, String displayName) {
        public Candidate {
            if (accountId == null || accountId.equals(new UUID(0, 0)) || displayName == null
                    || displayName.isBlank() || displayName.codePoints().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("INVALID_CASHIER_CANDIDATE");
        }
        @Override public String toString() { return "CashierCandidate[redacted]"; }
    }

    /** Explicit TEST adapter only. Discovery cannot authorize an assignment. */
    interface Directory extends CashierShiftPeople {
        <T> T withManager(Object resource, UUID manager, UUID station,
                          Function<java.util.function.Consumer<Object>, T> work);
        List<Candidate> candidates(Object resource, UUID manager, UUID station,
                                   java.util.function.Predicate<UUID> eligible);
    }

    interface Proof {
        Object resource();
        void requireDistinct(List<UUID> assigningActors);
        default void requireDistinctSubmitter(UUID courierId) {
            throw new SecurityException("COUNT_SUBMITTER_REQUIRED");
        }
    }
    <T> T manager(UUID manager, UUID station, UUID cashier, Function<Proof, T> work);
    <T> T cashier(UUID cashier, UUID station, Function<Proof, T> work);
}
