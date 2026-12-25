package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Handback;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** Approval of one frozen failed-delivery request. No transfer, payout or physical receipt. */
public interface ReturnApprovals {
    record Command(Revision request, UUID originalKey) {
        public Command {
            if (Objects.requireNonNull(request).version()!=1) throw invalid();
            id(originalKey);
        }
        @Override public String toString() { return "ReturnApprovalCommand[redacted]"; }
    }
    record Duty(UUID actor, UUID session, long authVersion) {
        public Duty {
            id(actor);
            id(session);
            if (authVersion<1) throw invalid();
        }
        @Override public String toString() { return "ReturnDuty[redacted]"; }
    }
    record Receipt(Revision authorization, UUID receiptId, Instant decidedAt) {
        public Receipt {
            if (Objects.requireNonNull(authorization).version()!=2) throw invalid();
            id(receiptId);
            Objects.requireNonNull(decidedAt);
        }
        @Override public String toString() { return "ReturnApprovalReceipt[redacted]"; }
    }
    /** Issuer locks the OPS session and case duty before entry, retains authority independently
     * through commit, and checks active restrictions, disputes and original request admission. */
    interface Access extends RequestedReturns.Access {
        Duty requireDuty(Object resource, Revision request);
        @Override default UUID requireDecider(Object resource, Revision request) {
            return requireDuty(resource,request).actor();
        }
        void requireEligible(Object resource, Revision request, List<Handback> evidence);
    }
    /** Owning predicate for the original requester's current eligibility and complete source scope. */
    @FunctionalInterface interface Eligibility {
        void requireEligible(Object resource,Revision request,List<Handback> evidence);
    }
    /** Run the write only inside the original Station proof lifetime. */
    interface Evidence {
        Receipt withCurrent(Function<List<Handback>,Receipt> writer);
    }
    Receipt approve(Access access, Command command, Evidence evidence);
    /** Read-only issuer admission for the original decider. Lock the current OPS session,
     * ORDER_RETURN_DECIDE and exact case duty through commit even after the request closed.
     * Never relax the open-request guard of the writer to issue this proof. */
    interface ReceiptAccess {
        Duty requireReceiptDuty(Object resource, Command original);
    }
    /** Empty is unresolved. Never authorizes approval, routing or physical movement. */
    interface Receipts {
        Optional<Receipt> receipt(ReceiptAccess access, Command command);
    }
    private static void id(UUID id) {
        if (id==null || id.equals(new UUID(0,0))) throw invalid();
    }
    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("RETURN_APPROVAL_INVALID");
    }
}
