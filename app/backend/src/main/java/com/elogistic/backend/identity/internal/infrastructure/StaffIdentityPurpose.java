package com.elogistic.backend.identity.internal.infrastructure;

/** Fixed composition constants; never obtained from HTTP input or selected by another domain. */
enum StaffIdentityPurpose {
    SUPPORT(IdentitySessionStorage.STAFF), OPERATIONS(IdentitySessionStorage.OPS), PRICING(IdentitySessionStorage.PRICING), COURIER(IdentitySessionStorage.COURIER), FINANCE(IdentitySessionStorage.FINANCE);

    final IdentitySessionStorage storage;
    StaffIdentityPurpose(IdentitySessionStorage storage) { this.storage = storage; }
    String functionPart() { return name().toLowerCase(java.util.Locale.ROOT); }
}
