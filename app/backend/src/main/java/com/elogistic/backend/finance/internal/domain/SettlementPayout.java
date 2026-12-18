package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementAccess.Action;
import com.elogistic.backend.finance.api.CodSettlementAccess.Operation;
import java.util.Objects;
import java.util.UUID;

/**
 * DEC-19 payout decisions over one immutable settlement. Finance must authorize every call, including
 * recovery, and lock the latest journal and source versions. A decision never transfers funds.
 */
public final class SettlementPayout {
    enum Outcome { FAILED, SUCCEEDED }
    public enum Next { REQUEST_ONCE, LOOK_UP_ORIGINAL, KEEP_OUTSTANDING, ALREADY_PAID }

    /** Only the owner may supply the approved snapshot and underlying person, never a session or role id. */
    record Approval(UUID organization, UUID settlement, long revision, UUID approver, long netVnd, String sourceDigest) {
        Approval {
            ids(organization, settlement, approver);
            if (revision < 1 || netVnd <= 0 || sourceDigest == null
                    || !sourceDigest.matches("[0-9a-f]{64}")) throw invalid();
        }
        @Override public String toString() { return "SettlementApproval[redacted]"; }
    }

    record Command(UUID organization, UUID settlement, long approvedRevision, UUID executor, UUID key) {
        Command {
            ids(organization, settlement, executor, key);
            if (approvedRevision < 1) throw invalid();
        }
        @Override public String toString() { return "PayoutCommand[redacted]"; }
    }

    record Attempt(UUID id, Command original, long amountVnd) {
        Attempt {
            ids(id);
            if (original == null || amountVnd <= 0) throw invalid();
        }
        @Override public String toString() { return "PayoutAttempt[redacted]"; }
    }

    /** A verified definitive result for the original payment, not an acknowledgement of its request. */
    record Receipt(UUID id, UUID attempt, UUID organization, UUID settlement, long amountVnd, Outcome outcome) {
        Receipt {
            ids(id, attempt, organization, settlement);
            if (amountVnd <= 0 || outcome == null) throw invalid();
        }
        @Override public String toString() { return "PayoutReceipt[redacted]"; }
    }

    /** Only an explicit, authoritative absence under lock can authorize an initial attempt. */
    sealed interface History permits Unattempted, Pending, Resolved {
        Approval approval();
    }
    record Unattempted(Approval approval) implements History {
        Unattempted { Objects.requireNonNull(approval); }
    }
    record Pending(Approval approval, Attempt attempt) implements History {
        Pending {
            if (attempt == null) throw invalid();
            verify(approval, attempt.original());
            if (attempt.amountVnd() != approval.netVnd()) throw invalid();
        }
    }
    record Resolved(Pending request, Receipt receipt) implements History {
        public Approval approval() { return request.approval(); }
        Resolved {
            if (request == null || receipt == null || !receipt.attempt().equals(request.attempt().id())
                    || !receipt.organization().equals(request.approval().organization())
                    || !receipt.settlement().equals(request.approval().settlement())
                    || receipt.amountVnd() != request.approval().netVnd()) throw invalid();
        }
    }

    private SettlementPayout() {}

    /** The caller retains the organization lock and independently revalidates the live charge sources. */
    public static Next fromJournal(Object resource, CodSettlementAccess access, CodSettlementAccess.Assignment actor,
                                   UUID settlement, SettlementCalculation.Preview value,
                                   java.util.List<SettlementStatement.Entry> journal, SettlementStatement.Results results) {
        var entries = java.util.List.copyOf(journal);
        SettlementStatement.validate(settlement,value,entries);
        if (entries.size()<2 || value.netVnd()<=0 || actor.operation().action()!=Action.PAYOUT
                || !actor.operation().organization().equals(value.period().organization())) throw invalid();
        var command = new Command(value.period().organization(),settlement,entries.get(1).revision(),
                actor.actorId(),actor.operation().key());
        if (entries.size()>2 && (!actor.actorId().equals(entries.get(2).actor())
                || !command.key().equals(entries.get(2).key()))) throw invalid();
        if (entries.size()==4) {
            // Verify the underlying identities before consulting the private result source on replay.
            if (!actor.equals(access.requireCurrent(resource,actor.operation()))) throw denied();
            access.requireDistinct(resource,actor.operation(),entries.get(1).actor());
        }
        var history = SettlementStatement.history(settlement,value,entries,results);
        return decide(resource,access,history.approval(),command,history);
    }

    /** Check both account equality and Identity's private person mapping on every path, including replay. */
    static Next decide(Object resource, CodSettlementAccess access, Approval current, Command command, History history) {
        if (resource == null || access == null) throw denied();
        verify(current,command);
        var operation = new Operation(command.organization(), Action.PAYOUT, command.key());
        var admission = access.requireCurrent(resource,operation);
        if (admission == null || !operation.equals(admission.operation())
                || !command.executor().equals(admission.actorId())) throw denied();
        access.requireDistinct(resource,operation,current.approver());
        var next = resolve(current,command,history);
        if (!admission.equals(access.requireCurrent(resource,operation))) throw denied();
        return next;
    }

    private static SecurityException denied() {
        return new SecurityException("SETTLEMENT_AUTHORITY_REQUIRED");
    }

    private static Next resolve(Approval current, Command command, History history) {
        if (history == null || !current.equals(history.approval())) throw invalid();
        return switch (history) {
            case Unattempted none -> Next.REQUEST_ONCE;
            case Pending existing -> {
                requireOriginal(existing, command);
                yield Next.LOOK_UP_ORIGINAL;
            }
            case Resolved result -> {
                requireOriginal(result.request(), command);
                yield result.receipt().outcome() == Outcome.SUCCEEDED ? Next.ALREADY_PAID : Next.KEEP_OUTSTANDING;
            }
        };
    }

    private static void requireOriginal(Pending pending, Command command) {
        if (!pending.attempt().original().equals(command)) throw invalid();
    }

    private static void verify(Approval approval, Command command) {
        if (approval == null || command == null || !approval.organization().equals(command.organization())
                || !approval.settlement().equals(command.settlement())
                || approval.revision() != command.approvedRevision()) throw invalid();
        if (approval.approver().equals(command.executor())) throw new SecurityException("PAYOUT_SELF_EXECUTION");
    }

    private static void ids(UUID... ids) {
        for (UUID id : ids) if (id == null || id.equals(new UUID(0,0))) throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("PAYOUT_EVIDENCE_MISMATCH");
    }
}
