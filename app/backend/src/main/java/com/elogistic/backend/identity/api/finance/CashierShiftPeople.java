package com.elogistic.backend.identity.api.finance;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Internal port. No person identifier is returned to the caller or accepted from a client. */
public interface CashierShiftPeople {
    interface Proof {
        Object resource();
        void requireDistinct(List<UUID> assigningActors);
    }
    <T> T manager(UUID manager, UUID station, UUID cashier, Function<Proof, T> work);
    <T> T cashier(UUID cashier, UUID station, Function<Proof, T> work);
}
