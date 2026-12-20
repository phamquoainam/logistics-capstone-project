package com.elogistic.backend.pricing.api;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Owner-verified original tariff snapshot and consumption. Never use a new estimate or reprice at intake. */
public interface CounterQuoteReads {
    record Consumed(UUID transaction, long version, UUID station, Optional<UUID> partnerPoint,
                    UUID quote, UUID consumedBy, long amountVnd, Instant issuedAt, Instant expiresAt) {
        @Override public String toString() { return "CounterQuote[redacted]"; }
    }

    interface Access {
        void requireQuote(Object resource, UUID quote);
    }

    /** Check issued scope before reading, lock the consumed Quote and retain private checks through commit. */
    Consumed consumed(Access access, UUID quote);
}
