package com.elogistic.backend.finance.api;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Read-only Finance facts. Workflow supplies the genuine, callback-scoped Identity authority. */
public interface FinanceChargeReads {
    enum Kind { ORGANIZATION, FACILITY, PERSONAL_OBLIGATION, BUSINESS_OBLIGATION }
    record Scope(Kind kind, UUID id, UUID organizationId) {
        public Scope(Kind kind, UUID id) { this(kind,id,null); }
        public Scope {
            if (kind == null || id == null || id.equals(new UUID(0, 0))
                    || (kind == Kind.FACILITY ? organizationId == null || organizationId.equals(new UUID(0,0)) : organizationId != null)) throw invalid();
        }
    }
    interface Access {
        /** Owner verifies this exact physical transaction, including before disclosure. */
        void requireCurrent(Object physicalTransactionResource);
        Set<Scope> scopes();
        /** Current actor/session/Realm/environment/permission-version binding; never client input. */
        String cursorBinding();
        /** Actual stored row references, never an HTTP selector or a cached permit. */
        void require(Charge charge);
    }
    record Filter(UUID shipmentId, String ownerType, String state, Instant from, Instant until, int size) {
        public Filter {
            if (size < 1 || size > 100 || shipmentId != null && shipmentId.equals(new UUID(0, 0))
                    || ownerType != null && !Set.of("PERSONAL", "BUSINESS").contains(ownerType)
                    || state != null && !"UNPAID".equals(state)
                    || from != null && until != null && !from.isBefore(until)) throw invalid();
        }
    }
    record Charge(UUID id, String ownerType, UUID organizationId, UUID facilityId, UUID shipmentId,
                  UUID quoteId, long amountVnd, String currency, String state, String payer,
                  String method, String policyVersion, Instant createdAt) {
        @Override public String toString() { return "FinanceCharge[redacted]"; }
    }
    /** Confirmed movements for this obligation only. A reservation does not extinguish debt. */
    record Balance(long paidVnd, long deductedVnd, long reservedVnd, long releasedVnd, long outstandingVnd) {
        public Balance {
            if (paidVnd < 0 || deductedVnd < 0 || reservedVnd < 0 || releasedVnd < 0 || outstandingVnd < reservedVnd
                    || releasedVnd > 0 && (paidVnd != 0 || deductedVnd != 0 || outstandingVnd != 0))
                throw new Failure(Code.SERVICE_UNAVAILABLE);
        }
        @Override public String toString() { return "FreightBalance[redacted]"; }
    }
    java.util.Optional<Balance> balance(Access access, UUID id, boolean cancelledBeforeService);
    record Page(List<Charge> items, String nextCursor) {
        public Page { items = List.copyOf(items); }
        @Override public String toString() { return "FinanceChargesPage[redacted]"; }
    }
    enum Code { VALIDATION_FAILED, AUTHORITY_REQUIRED, RESOURCE_NOT_FOUND, CURSOR_STALE, SERVICE_UNAVAILABLE }
    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) { super(code.name()); this.code = code; }
        public Code code() { return code; }
    }
    static Failure invalid() { return new Failure(Code.VALIDATION_FAILED); }
    Page list(Access access, Filter filter, String cursor);
    Charge get(Access access, UUID id);
}
