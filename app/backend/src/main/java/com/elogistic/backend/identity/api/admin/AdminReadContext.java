package com.elogistic.backend.identity.api.admin;

import java.util.Set;
import java.util.UUID;

/** Callback-scoped SYSTEM authority. Never an HTTP input or a persisted grant issuer. */
public interface AdminReadContext {
    UUID accountId(); UUID realmId(); String displayName(); String environment();
    String permissionVersion(); Set<String> permissions();
    /** Issuer-owned request/session binding for multi-admission reads; never an HTTP input. */
    default UUID sessionId(){throw new AdminFailure("ACCESS_DENIED");}
    default long authVersion(){throw new AdminFailure("ACCESS_DENIED");}
    void requireCurrent();
    default void require(String permission) { requireCurrent(); if(!permissions().contains(permission))throw new AdminFailure("ACCESS_DENIED"); }
    String ENTRY="ADMIN_DASHBOARD_READ",MERCHANT="ADMIN_MERCHANT_READ",NETWORK="ADMIN_NETWORK_READ",
        SHIPMENT="ADMIN_SHIPMENT_READ",FINANCE="ADMIN_FINANCE_READ",TECHNICAL="ADMIN_TECHNICAL_READ";
    Set<String> CODES=Set.of(ENTRY,MERCHANT,NETWORK,SHIPMENT,FINANCE,TECHNICAL);
    /** ADR-0026 explicit write grant; deliberately excluded from the six READ codes. */
    String NETWORK_WRITE="ADMIN_NETWORK_WRITE";
}
