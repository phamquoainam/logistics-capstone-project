package com.elogistic.backend.finance.api;

import java.util.List;
import java.util.UUID;

/**
 * Issued by the owning workflow after session and Station admission. Implementations
 * must check the original transaction and actor, actual audience, active Station,
 * finite grants and versions. Each issuer retains its own private guards until commit.
 * No callback may be reconstructed from a client or retained beyond its owning scope.
 */
@FunctionalInterface
public interface RemittanceAccess {
    enum Permission {
        SITE_READ, COD_REMITTANCE_READ, COD_REMITTANCE_SUBMIT,
        COD_CASHIER_READ, COD_CASHIER_COUNT, COD_CASHIER_CLOSE
    }

    enum Audience { COURIER, FINANCE }

    void requireGrant(Object resource, Audience audience, UUID actor, UUID station, Permission permission);

    enum Action {
        COURIER_HISTORY(Audience.COURIER, Permission.SITE_READ, Permission.COD_REMITTANCE_READ),
        SUBMIT(Audience.COURIER, Permission.SITE_READ, Permission.COD_REMITTANCE_READ, Permission.COD_REMITTANCE_SUBMIT),
        CASHIER_HISTORY(Audience.FINANCE, Permission.COD_CASHIER_READ),
        COUNT(Audience.FINANCE, Permission.COD_CASHIER_READ, Permission.COD_CASHIER_COUNT),
        CLOSE(Audience.FINANCE, Permission.COD_CASHIER_READ, Permission.COD_CASHIER_CLOSE);

        private final Audience audience;
        private final List<Permission> required;

        Action(Audience audience, Permission... required) {
            this.audience = audience;
            this.required = List.of(required);
        }

        /** Always chosen by the owning operation. Never accept the action from request data. */
        public void requireScope(Object resource, RemittanceAccess access, UUID actor, UUID station) {
            if (resource == null || access == null || actor == null || station == null
                    || actor.equals(new UUID(0, 0)) || station.equals(new UUID(0, 0)))
                throw new SecurityException("COD_REMITTANCE_SCOPE_REQUIRED");
            for (var permission : required)
                access.requireGrant(resource, audience, actor, station, permission);
        }
    }
}
