package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.finance.api.RemittanceHolders;

import java.util.Objects;

/** Explicit factory for the isolated admin TEST driver. Never registers a workforce or grants. */
public final class IsolatedHolderIssuer {
    private IsolatedHolderIssuer() {}

    public static RemittanceHolders.Issuer from(IsolatedCashierShiftPeople people) {
        Objects.requireNonNull(people);
        return (action, actor, station, access) -> {
            if ((action != Action.SUBMIT && action != Action.CLOSE)
                    || actor == null || station == null || access == null) throw new SecurityException();
            Thread owner = Thread.currentThread();
            return (resource, site, courier, cashier) -> {
                if (Thread.currentThread() != owner || !station.equals(site) || resource == null
                        || !actor.equals(action == Action.SUBMIT ? courier : cashier)) throw new SecurityException();
                people.withHolder(action, actor, station, access, pair -> {
                    pair.requireDistinct(resource, site, courier, cashier);
                    return true;
                });
            };
        };
    }
}
