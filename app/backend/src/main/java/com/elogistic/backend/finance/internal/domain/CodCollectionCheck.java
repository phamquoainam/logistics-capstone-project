package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CourierCodCollections.*;

/** Compare already authorized Finance facts. A match alone cannot issue a receipt. */
public final class CodCollectionCheck {
    private CodCollectionCheck() {}

    public enum ResultCode {
        MATCH, REPLAY, ALREADY_COLLECTED, KEY_CONFLICT, STALE_TERMS, WRONG_DELIVERY,
        AMOUNT_MISMATCH, METHOD_NOT_ALLOWED, UNAVAILABLE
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
        if (!pending.terms().expected().equals(command.observed())) return ResultCode.AMOUNT_MISMATCH;
        if (!pending.methods().contains(command.method())) return ResultCode.METHOD_NOT_ALLOWED;
        return ResultCode.MATCH;
    }
}
