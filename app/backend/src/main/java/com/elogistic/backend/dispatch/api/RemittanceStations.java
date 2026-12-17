package com.elogistic.backend.dispatch.api;

import java.util.UUID;
import java.util.function.Function;

/** Finite Station grants only. Finance owns shift assignment, selection and money. */
public interface RemittanceStations {
    enum Action { COURIER_HISTORY, SUBMIT, CASHIER_HISTORY, COUNT, CLOSE }
    interface Actor extends CourierSites.Access {
        UUID sessionId();
        long securityVersion();
        UUID requestId();
        boolean cashier();
    }
    interface Proof {
        void requireCurrent(Object resource, Action action, UUID actor, UUID station, String permission);
    }
    <T> T withStation(Actor actor, UUID station, Action action, Function<Proof, T> work);
}
