package com.elogistic.backend.dispatch.internal.application;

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

    public record Revision(UUID id, long version) {
        public Revision {
            if (!present(id) || version < 1) throw new IllegalArgumentException("INVALID_COUNTER_REVISION");
        }
    }

    /** A staffed carrier counter and an assigned Partner point cannot substitute for each other. */
    public sealed interface Counter permits Station, Partner {
        Revision station();
    }
    public record Station(Revision station) implements Counter {}
    public record Partner(Revision station, UUID organization, Revision point, Revision assignment) implements Counter {}

    /** The server retains this selection and the original cash operation key across retries. */
    public record Selection(Revision transaction, Counter counter, UUID actor, UUID paymentKey) {}

    /** Current operator and location returned by admission, including the independent Partner binding. */
    public record Admitted(String environment, UUID actor, Counter counter, OperationalSite station, Instant observedAt) {}

    /** No sender contact, document image or synthetic Customer principal is needed here. */
    public record Verification(Selection selection, boolean contactCheckedInPerson, boolean consentRecorded,
                               Instant verifiedAt) {}

    /** The consumed quote, independently observed by its owner. Never an estimate or a tariff hint. */
    public record ConsumedQuote(Revision transaction, Counter counter, UUID quote, UUID shipment, long amountVnd) {}
    public record Booking(Revision transaction, Counter counter, UUID quote, UUID shipment, long amountVnd,
                          boolean ordinaryGoods, boolean nonCod, Instant bookedAt, List<Binding> parcels) {
        public Booking { parcels = List.copyOf(parcels); }
    }

    /** Issued only for a committed simulated cash receipt. Unknown payment is never permission to retry. */
    public record CashReceipt(UUID id, UUID originalKey, Revision transaction, Counter counter, UUID quote,
                              UUID shipment, long amountVnd, Instant committedAt) {}

    /**
     * Only the issuing workflow can supply these locked observations. Recheck operation, actor,
     * assignment, point, environment, network eligibility, thread and physical resource through commit.
     * No default sources or runtime binding. A revoked admission must throw or return no scope.
     */
    public interface Sources {
        Admitted requireCurrent(Object resource, Selection selected);
        Verification verification(Revision transaction);
        Booking booking(Revision transaction);
        ConsumedQuote consumed(Revision transaction, UUID quote);
        CashReceipt cashReceipt(Revision transaction, UUID paymentKey);
        List<Binding> observedParcels(Revision transaction);
    }

    public static Result check(Object resource, Selection selected, Sources sources) {
        if (resource == null || selected == null || sources == null || selected.transaction() == null
                || !present(selected.actor()) || !present(selected.paymentKey())
                || selected.counter() == null || selected.counter().station() == null) return Result.UNAVAILABLE;
        var current = sources.requireCurrent(resource, selected);
        if (!matches(selected, current)) return Result.SCOPE_CHANGED;

        var result = compare(selected, sources, current);
        var latest = sources.requireCurrent(resource, selected);
        if (!matches(selected, latest) || latest.observedAt().isBefore(current.observedAt())
                || !latest.environment().equals(current.environment())
                || !latest.station().equals(current.station())) return Result.SCOPE_CHANGED;
        return result;
    }

    private static Result compare(Selection selected, Sources sources, Admitted current) {
        var id = selected.transaction();
        var verified = sources.verification(id);
        if (verified == null || !selected.equals(verified.selection()) || !verified.contactCheckedInPerson()
                || !verified.consentRecorded() || verified.verifiedAt() == null
                || verified.verifiedAt().isAfter(current.observedAt())) return Result.VERIFICATION_REQUIRED;

        var booked = sources.booking(id);
        if (booked == null || !id.equals(booked.transaction()) || !selected.counter().equals(booked.counter())
                || !booked.ordinaryGoods() || !booked.nonCod() || !present(booked.shipment())
                || !present(booked.quote()) || booked.amountVnd() <= 0 || booked.bookedAt() == null
                || booked.bookedAt().isBefore(verified.verifiedAt()) || booked.bookedAt().isAfter(current.observedAt())
                || !validLoad(booked)) return Result.BOOKING_MISMATCH;
        var quote = sources.consumed(id, booked.quote());
        if (quote == null || !id.equals(quote.transaction()) || !selected.counter().equals(quote.counter())
                || !booked.quote().equals(quote.quote()) || !booked.shipment().equals(quote.shipment())
                || booked.amountVnd() != quote.amountVnd()) return Result.BOOKING_MISMATCH;

        var paid = sources.cashReceipt(id, selected.paymentKey());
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
        if (authority.counter() instanceof Partner partner && (!present(partner.organization())
                || partner.point() == null || partner.assignment() == null)) return false;
        var site = authority.station();
        var revision = selected.counter().station();
        var at = authority.observedAt();
        return revision.id().equals(site.id()) && revision.version() == site.version()
                && "STATION".equals(site.type()) && "ACTIVE".equals(site.state())
                && site.effectiveFrom() != null && !at.isBefore(site.effectiveFrom())
                && (site.effectiveTo() == null || at.isBefore(site.effectiveTo()));
    }

    private static boolean validLoad(Booking booked) {
        var unique = new HashSet<UUID>();
        for (var parcel : booked.parcels()) {
            if (!booked.shipment().equals(parcel.shipmentId()) || !present(parcel.parcelId())
                    || !unique.add(parcel.parcelId())) return false;
        }
        return !unique.isEmpty();
    }

    private static boolean present(UUID id) { return id != null && !id.equals(new UUID(0, 0)); }
}
