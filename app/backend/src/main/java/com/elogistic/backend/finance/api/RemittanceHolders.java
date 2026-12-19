package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One independent attestation per side and pending line. The admitted route chooses the side. */
public interface RemittanceHolders {
    enum Holder { COURIER, CASHIER, UNKNOWN }

    @FunctionalInterface
    interface People {
        /** Issuer guards the two underlying people and session through transaction completion. */
        void requireDistinct(Object resource, UUID station, UUID courier, UUID cashier);
    }

    @FunctionalInterface
    interface Issuer {
        /** Bind inside admission. Open the issuer callback anew for each locked pair, even in the same shift. */
        People bind(RemittanceAccess.Action action, UUID actor, UUID station, RemittanceAccess access);
    }

    final class Conflict extends IllegalStateException {
        public Conflict() { super("HOLDER_CONFLICT"); }
    }

    record Statement(Reference shift, Reference assignment, UUID requestId, UUID collectionId, Holder holder) {
        public Statement {
            Objects.requireNonNull(shift);
            Objects.requireNonNull(assignment);
            requireId(requestId);
            requireId(collectionId);
            Objects.requireNonNull(holder);
        }
        @Override public String toString() { return "Statement[redacted]"; }
    }

    record Receipt(UUID receiptId, Holder holder, Instant recordedAt) {
        public Receipt {
            requireId(receiptId);
            Objects.requireNonNull(holder);
            Objects.requireNonNull(recordedAt);
        }
        @Override public String toString() { return "Receipt[redacted]"; }
    }

    private static void requireId(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw new IllegalArgumentException("HOLDER_ID_REQUIRED");
    }

    Receipt declare(RemittanceAccess access, People people, UUID actor, UUID station, UUID key, Statement statement);
    Receipt receipt(RemittanceAccess access, People people, UUID actor, UUID station, UUID key, Statement statement);
}
