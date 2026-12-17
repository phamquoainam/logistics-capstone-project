package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import java.util.UUID;

/** Compare already authorized Finance facts. A match alone cannot issue a receipt. */
public final class CodCollectionCheck {
    private CodCollectionCheck() {}

    public enum ResultCode {
        MATCH, REPLAY, ALREADY_COLLECTED, KEY_CONFLICT, STALE_TERMS, WRONG_DELIVERY,
        AMOUNT_MISMATCH, UNAVAILABLE
    }

    /**
     * Owner must check BOTH scoped key and obligation under transaction locks.
     * If either already exists, supply its authorized Recorded result instead of Pending.
     * A lost response never requires a second collection or a fresh POD.
     */
    public static ResultCode compare(Result source, Confirmation command) {
        if (command == null || source == null || source instanceof Unavailable) return ResultCode.UNAVAILABLE;
        if (source instanceof Recorded recorded) {
            var original = recorded.original();
            if (original.key().equals(command.key()))
                return original.equals(command) ? ResultCode.REPLAY : ResultCode.KEY_CONFLICT;
            return original.terms().obligation().id().equals(command.terms().obligation().id())
                    ? ResultCode.ALREADY_COLLECTED : ResultCode.UNAVAILABLE;
        }
        if (!(source instanceof Pending pending)) return ResultCode.UNAVAILABLE;
        if (!pending.delivery().equals(command.delivery())) return ResultCode.WRONG_DELIVERY;
        if (!pending.terms().equals(command.terms())) return ResultCode.STALE_TERMS;
        if (!pending.terms().expected().equals(command.cash().received())) return ResultCode.AMOUNT_MISMATCH;
        return ResultCode.MATCH;
    }

    /**
     * Per-collection comparison for Cashier review. The owner supplies the locked
     * sum already credited to this exact receipt and the independently counted cash.
     * No posting, cross-line offset, reassignment of surplus or remittance confirmation.
     */
    public static Count compareCount(Recorded receipt, UUID collectionId,
                                     UUID cashierId, long creditedVnd, long countedVnd) {
        if (receipt == null || !receipt.collectionId().equals(collectionId)
                || cashierId == null || cashierId.equals(new UUID(0, 0))
                || cashierId.equals(receipt.original().delivery().courierId()))
            throw new IllegalArgumentException("COD_COUNT_SCOPE_INVALID");
        return new Count(remainingVnd(receipt, creditedVnd), countedVnd);
    }

    static long remainingVnd(Recorded receipt, long creditedVnd) {
        long collected = receipt.original().terms().expected().minorUnits();
        if (creditedVnd < 0 || creditedVnd >= collected) throw new IllegalArgumentException("COD_COUNT_INVALID");
        return collected - creditedVnd;
    }

    public record Count(long dueVnd, long countedVnd) {
        public Count {
            if (dueVnd < 1 || countedVnd < 0) throw new IllegalArgumentException("COD_COUNT_INVALID");
        }
        public long outstandingVnd() { return Math.max(0, dueVnd - countedVnd); }
        public long unallocatedVnd() { return Math.max(0, countedVnd - dueVnd); }
        public boolean discrepancy() { return dueVnd != countedVnd; }
        @Override public String toString() { return "CodCount[redacted]"; }
    }
}
