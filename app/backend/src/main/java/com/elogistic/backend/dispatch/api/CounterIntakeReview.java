package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.CounterBookingReads.*;
import java.util.function.Consumer;

import com.elogistic.backend.dispatch.api.OperationalStationIntake.OperationalSite;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/**
 * J3 evidence comparison inside a dedicated counter workflow. No booking, collection,
 * intake or Partner handoff authority. Never use these observations as HTTP inputs.
 */
public final class CounterIntakeReview {
    private CounterIntakeReview() {}

    public enum Result { UNAVAILABLE, SCOPE_CHANGED, VERIFICATION_REQUIRED, BOOKING_MISMATCH,
        PAYMENT_UNRESOLVED, PARCEL_MISMATCH, EVIDENCE_MATCH }

    /** The server retains this selection and the original cash operation key across retries. */
    public record Selection(Revision transaction, Counter counter, UUID actor, UUID paymentKey) {
        public Scope scope() { return new Scope(transaction, counter, actor); }
        @Override public String toString() { return "CounterSelection[redacted]"; }
    }

    /** Current operator and location returned by admission, including the independent Partner binding. */
    public record Admitted(String environment, UUID actor, Counter counter, OperationalSite station, Instant observedAt) {}

    /** No sender contact, document image or synthetic Customer principal is needed here. */
    public record Verification(Selection selection, boolean contactCheckedInPerson, boolean consentRecorded,
                               Instant verifiedAt) {}

    /** The consumed quote, independently observed by its owner. Never an estimate or a tariff hint. */
    public record ConsumedQuote(Revision transaction, Counter counter, UUID quote, UUID shipment, long amountVnd) {}

    /** Issued only for a committed simulated cash receipt. Unknown payment is never permission to retry. */
    public record CashReceipt(UUID id, UUID originalKey, Revision transaction, Counter counter, UUID quote,
                              UUID shipment, long amountVnd, Instant committedAt) {}

    /**
     * Only the issuing workflow can supply these locked observations. Recheck operation, actor,
     * assignment, point, environment, network eligibility, thread and physical resource through commit.
     * No default sources or runtime binding. A revoked admission must throw or return no scope.
     */
    public interface Evidence {
        Admitted requireCurrent(Object resource, Selection selected);
        Verification verification(Revision transaction);
        List<Binding> observedParcels(Revision transaction);
    }

    /** Invoked after live admission and contact verification. Reconcile scans within the same projection. */
    public interface Reader {
        void read(Admitted current, Consumer<Documents> projection);
    }

    public interface Documents {
        Booking booking(Revision transaction);
        ConsumedQuote consumed(Revision transaction, UUID quote);
        CashReceipt cashReceipt(Revision transaction, UUID paymentKey);
    }

    public static Result check(Object resource, Selection selected, Evidence sources, Reader reader) {
        if (resource == null || selected == null || sources == null || reader == null || selected.transaction() == null
                || !present(selected.actor()) || !present(selected.paymentKey())
                || selected.counter() == null || selected.counter().station() == null) return Result.UNAVAILABLE;
        var current = sources.requireCurrent(resource, selected);
        if (!matches(selected, current)) return Result.SCOPE_CHANGED;

        var result = compare(selected, sources, current, reader);
        if (!stillCurrent(resource, selected, current, sources)) return Result.SCOPE_CHANGED;
        return result;
    }

    public static boolean stillCurrent(Object resource, Selection selected, Admitted current, Evidence sources) {
        var latest = sources.requireCurrent(resource, selected);
        return matches(selected, latest) && !latest.observedAt().isBefore(current.observedAt())
                && latest.environment().equals(current.environment()) && latest.station().equals(current.station());
    }

    private static Result compare(Selection selected, Evidence sources, Admitted current, Reader reader) {
        var id = selected.transaction();
        var verified = sources.verification(id);
        if (verified == null || !selected.equals(verified.selection()) || !verified.contactCheckedInPerson()
                || !verified.consentRecorded() || verified.verifiedAt() == null
                || verified.verifiedAt().isAfter(current.observedAt())) return Result.VERIFICATION_REQUIRED;

        class Projection implements Consumer<Documents> {
            final Thread owner = Thread.currentThread();
            boolean open = true;
            Result result = Result.UNAVAILABLE;

            @Override public void accept(Documents docs) {
                if (Thread.currentThread() != owner || !open || docs == null)
                    throw new IllegalStateException("COUNTER_PROJECTION_INVALID");
                open = false;
                result = reconcile(selected, sources, current, verified, docs);
            }
        }
        var projection = new Projection();
        try {
            reader.read(current, projection);
            return projection.result;
        } finally {
            projection.open = false;
        }
    }

    private static Result reconcile(Selection selected, Evidence sources, Admitted current,
                                    Verification verified, Documents docs) {
        var id = selected.transaction();
        var booked = docs.booking(id);
        if (booked == null || !selected.scope().equals(booked.scope())
                || !booked.ordinaryGoods() || !booked.nonCod()
                || booked.bookedAt().isBefore(verified.verifiedAt()) || booked.bookedAt().isAfter(current.observedAt()))
            return Result.BOOKING_MISMATCH;
        var quote = docs.consumed(id, booked.quote());
        if (quote == null || !id.equals(quote.transaction()) || !selected.counter().equals(quote.counter())
                || !booked.quote().equals(quote.quote()) || !booked.shipment().equals(quote.shipment())
                || booked.amountVnd() != quote.amountVnd()) return Result.BOOKING_MISMATCH;

        var paid = docs.cashReceipt(id, selected.paymentKey());
        if (paid == null || !present(paid.id()) || !selected.paymentKey().equals(paid.originalKey())
                || !id.equals(paid.transaction()) || !selected.counter().equals(paid.counter())
                || !booked.quote().equals(paid.quote()) || !booked.shipment().equals(paid.shipment())
                || booked.amountVnd() != paid.amountVnd() || paid.committedAt() == null
                || paid.committedAt().isBefore(booked.bookedAt()) || paid.committedAt().isAfter(current.observedAt()))
            return Result.PAYMENT_UNRESOLVED;

        var observed = sources.observedParcels(id);
        if (observed == null) return Result.UNAVAILABLE;
        if (observed.size() != booked.parcels().size()
                || !new HashSet<>(observed).equals(new HashSet<>(booked.parcels()))) return Result.PARCEL_MISMATCH;
        return Result.EVIDENCE_MATCH;
    }

    private static boolean matches(Selection selected, Admitted authority) {
        if (authority == null || authority.observedAt() == null || authority.station() == null
                || !("LOCAL".equals(authority.environment()) || "TEST".equals(authority.environment()))
                || !selected.actor().equals(authority.actor()) || !selected.counter().equals(authority.counter()))
            return false;
        var site = authority.station();
        var revision = selected.counter().station();
        var at = authority.observedAt();
        return revision.id().equals(site.id()) && revision.version() == site.version()
                && "STATION".equals(site.type()) && "ACTIVE".equals(site.state())
                && site.effectiveFrom() != null && !at.isBefore(site.effectiveFrom())
                && (site.effectiveTo() == null || at.isBefore(site.effectiveTo()));
    }

    private static boolean present(UUID id) { return id != null && !id.equals(new UUID(0, 0)); }
}
