package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.CounterFeeReceipts;
import com.elogistic.backend.finance.api.CounterFeeReceipts.CommittedCash;
import com.elogistic.backend.orders.api.CounterBookingReads;
import com.elogistic.backend.orders.api.CounterBookingReads.Booking;
import com.elogistic.backend.orders.api.CounterBookingReads.Partner;
import com.elogistic.backend.orders.api.CounterBookingReads.Scope;
import com.elogistic.backend.pricing.api.CounterQuoteReads;
import com.elogistic.backend.pricing.api.CounterQuoteReads.Consumed;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * J3 read composition after the owning counter workflow has verified consent, contact
 * and current Station/Partner admission. The owner holds the transaction lock and
 * commit checks. Dispatch independently reconciles actual scans inside the projection.
 */
public final class CounterIntakeDocuments {
    public interface Admission {
        /** Verify the same actor, environment, transaction, point, payment key and live authorization. */
        void requireCurrent(Object physical, Scope selected, UUID originalKey);
    }

    public record Documents(Booking booking, Consumed quote, CommittedCash receipt) {
        @Override public String toString() { return "CounterDocuments[redacted]"; }
    }

    private final CounterBookingReads orders;
    private final CounterQuoteReads pricing;
    private final CounterFeeReceipts finance;

    public CounterIntakeDocuments(CounterBookingReads orders, CounterQuoteReads pricing, CounterFeeReceipts finance) {
        this.orders = Objects.requireNonNull(orders);
        this.pricing = Objects.requireNonNull(pricing);
        this.finance = Objects.requireNonNull(finance);
    }

    /** The original key and observation time come from the server. No fallback to payment creation. */
    public <T> T read(Object resource, Admission admission, Scope selected, UUID originalKey,
               Instant observedAt, Function<Documents, T> projection) {
        if (resource == null || admission == null || selected == null || !present(originalKey)
                || observedAt == null || projection == null)
            throw new IllegalStateException("COUNTER_SOURCE_UNAVAILABLE");
        var transaction = selected.transaction();
        var station = selected.counter().station().id();
        var point = selected.counter() instanceof Partner partner
                ? Optional.of(partner.point().id()) : Optional.<UUID>empty();
        var thread = Thread.currentThread();
        // Every owner must check the exact physical resource and selector while its read is active.
        class Guard {
            boolean open = true;
            boolean checked;

            void check(Object physical, boolean sameSelector) {
                if (Thread.currentThread() != thread || !open || physical != resource || !sameSelector)
                    throw new IllegalStateException("COUNTER_SOURCE_SCOPE_CHANGED");
                admission.requireCurrent(resource, selected, originalKey);
                checked = true;
            }

            <R> R load(Function<Guard, R> lookup) {
                try {
                    var value = lookup.apply(this);
                    if (!checked || value == null) throw new IllegalStateException("COUNTER_SOURCE_UNAVAILABLE");
                    return value;
                } finally {
                    open = false;
                    admission.requireCurrent(resource, selected, originalKey);
                }
            }
        }

        admission.requireCurrent(resource, selected, originalKey);
        Booking booking = new Guard().load(g -> orders.confirmed(
                (physical, scope) -> g.check(physical, selected.equals(scope)), selected));
        if (!selected.equals(booking.scope()) || !booking.ordinaryGoods() || !booking.nonCod()
                || booking.bookedAt().isAfter(observedAt))
            throw new IllegalStateException("COUNTER_BOOKING_MISMATCH");

        Consumed quote = new Guard().load(g -> pricing.consumed(
                (physical, id) -> g.check(physical, booking.quote().equals(id)), booking.quote()));
        if (!transaction.id().equals(quote.transaction()) || transaction.version() != quote.version()
                || !station.equals(quote.station()) || !point.equals(quote.partnerPoint())
                || !booking.quote().equals(quote.quote()) || !booking.shipment().equals(quote.consumedBy())
                || booking.amountVnd() != quote.amountVnd() || quote.issuedAt() == null || quote.expiresAt() == null
                || booking.bookedAt().isBefore(quote.issuedAt()) || !booking.bookedAt().isBefore(quote.expiresAt()))
            throw new IllegalStateException("COUNTER_QUOTE_MISMATCH");

        CommittedCash receipt = new Guard().load(g -> finance.byOriginalKey(
                (physical, id, version, key) -> g.check(physical, transaction.id().equals(id)
                        && transaction.version() == version && originalKey.equals(key)),
                transaction.id(), transaction.version(), originalKey));
        if (!present(receipt.receiptId()) || !originalKey.equals(receipt.originalKey())
                || !transaction.id().equals(receipt.transaction()) || transaction.version() != receipt.version()
                || !station.equals(receipt.station()) || !point.equals(receipt.partnerPoint())
                || !booking.quote().equals(receipt.quote()) || !booking.shipment().equals(receipt.shipment())
                || booking.amountVnd() != receipt.receivedVnd() || receipt.committedAt() == null
                || receipt.committedAt().isBefore(booking.bookedAt()) || receipt.committedAt().isAfter(observedAt))
            throw new IllegalStateException("COUNTER_PAYMENT_UNRESOLVED");

        try {
            return projection.apply(new Documents(booking, quote, receipt));
        } finally {
            admission.requireCurrent(resource, selected, originalKey);
        }
    }

    private static boolean present(UUID id) {
        return id != null && !id.equals(new UUID(0, 0));
    }
}
