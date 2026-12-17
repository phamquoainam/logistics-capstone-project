package com.elogistic.backend.identity.api.finance;

import java.util.UUID;
import java.util.function.Function;

/** Identity session only. No Charges, Station or shift authority is conveyed by this callback. */
public interface CashierAdmission {
    /** TEST browser journal. The path identifies a resource, never a grant. */
    interface Journal extends CashierAdmission {
        UUID requestedStation();
    }

    enum Operation { PREVIEW, CONFIRM, RECEIPT }

    record CountRequest(Operation operation, UUID station, UUID key) {
        public CountRequest {
            if (operation == null || station == null || station.equals(new UUID(0, 0))
                    || (operation == Operation.PREVIEW) != (key == null) || new UUID(0, 0).equals(key))
                throw new IllegalArgumentException("CASHIER_COUNT_REQUEST_INVALID");
        }
        @Override public String toString() { return "CountRequest[redacted]"; }
    }

    /** The caller must bind the server-selected operation to the exact FINANCE request. */
    interface Count {
        CashierAdmission bind(CountRequest expected);
    }

    enum OpeningOperation { CURRENT, CONFIRM, RECEIPT }

    record OpeningRequest(OpeningOperation operation, UUID station, UUID key) {
        public OpeningRequest {
            if (operation == null || station == null || station.equals(new UUID(0, 0))
                    || (operation == OpeningOperation.CURRENT) != (key == null) || new UUID(0, 0).equals(key))
                throw new IllegalArgumentException("CASHIER_OPENING_REQUEST_INVALID");
        }
        @Override public String toString() { return "OpeningRequest[redacted]"; }
    }

    interface Opening {
        CashierAdmission bind(OpeningRequest expected);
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
