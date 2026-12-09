package com.elogistic.backend.identity.internal.infrastructure;

/** Fixed Identity-owned names only; never selected by an HTTP value or a business module. */
public enum IdentitySessionStorage {
    SYSTEM("auth_session", "refresh_token", "csrf_binding"),
    CUSTOMER("customer_auth_session", "customer_refresh_token", "customer_csrf_binding"),
    STAFF("auth_session", "refresh_token", "csrf_binding"),
    OPS("auth_session", "refresh_token", "csrf_binding"),
    COURIER("auth_session", "refresh_token", "csrf_binding"),
    PRICING("auth_session", "refresh_token", "csrf_binding"),
    FINANCE("auth_session", "refresh_token", "csrf_binding");

    final String session, refresh, csrf;
    IdentitySessionStorage(String session, String refresh, String csrf) {
        this.session = "identity." + session;
        this.refresh = "identity." + refresh;
        this.csrf = "identity." + csrf;
    }
    String audiencePredicate(String alias) {
        return this == CUSTOMER ? "TRUE" : (alias.isEmpty() ? "" : alias + ".") + "audience='" + name() + "'";
    }
}
