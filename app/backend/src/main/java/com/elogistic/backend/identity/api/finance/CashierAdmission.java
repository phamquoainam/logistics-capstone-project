package com.elogistic.backend.identity.api.finance;

import java.util.UUID;
import java.util.function.Function;

/** Identity session only. No Charges, Station or shift authority is conveyed by this callback. */
public interface CashierAdmission {
    /** TEST browser journal. The path identifies a resource, never a grant. */
    interface Journal extends CashierAdmission {
        UUID requestedStation();
    }

    interface Session {
        UUID accountId();
        UUID sessionId();
        UUID requestId();
        long securityVersion();
        void requireCurrent(Object resource);
    }

    <T> T execute(String encodedAccess, UUID request, Function<Session, T> work);
}
