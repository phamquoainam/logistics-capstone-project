package com.elogistic.backend.identity.internal.application.port;

import java.util.UUID;

/** Transport authentication only; publication still requires the scoped public callback. */
@FunctionalInterface
public interface PricingRequestAuthentication {
    UUID authenticate(String encodedAccess, UUID requestId);
}
