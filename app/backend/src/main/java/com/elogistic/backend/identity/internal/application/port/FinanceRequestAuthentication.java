package com.elogistic.backend.identity.internal.application.port;

import java.util.UUID;

/** Transport authentication only; Charges reads still require the scoped public callback. */
@FunctionalInterface
public interface FinanceRequestAuthentication {
    UUID authenticate(String encodedAccess, UUID requestId);
}
