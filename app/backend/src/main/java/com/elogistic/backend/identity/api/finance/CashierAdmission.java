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

    enum ClosingOperation { REVIEW, CONFIRM, RECEIPT }

    record ClosingRequest(ClosingOperation operation, UUID station, UUID key) {
        public ClosingRequest {
            if (operation == null || station == null || station.equals(new UUID(0, 0))
                    || (operation == ClosingOperation.REVIEW) != (key == null) || new UUID(0, 0).equals(key))
                throw new IllegalArgumentException("CASHIER_CLOSING_REQUEST_INVALID");
        }
        @Override public String toString() { return "ClosingRequest[redacted]"; }
    }

    interface Closing {
        CashierAdmission bind(ClosingRequest expected);
    }

    enum HolderOperation { DECLARE, RECEIPT }

    record HolderRequest(HolderOperation operation, UUID station, UUID key) {
        public HolderRequest {
            if (operation == null || station == null || key == null
                    || station.equals(new UUID(0, 0)) || key.equals(new UUID(0, 0)))
                throw new IllegalArgumentException("CASHIER_HOLDER_REQUEST_INVALID");
        }
        @Override public String toString() { return "HolderRequest[redacted]"; }
    }

    interface Holder {
        CashierAdmission bind(HolderRequest expected);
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
