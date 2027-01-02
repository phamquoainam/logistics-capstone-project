package com.elogistic.backend.orders.internal.domain;

import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.AttemptEvidence;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Failed;
import com.elogistic.backend.orders.api.FailedDeliveryReads.NoDecision;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Result;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.orders.api.HandbackDesignationEvidence;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.Map;
import java.time.Duration;
import java.time.Instant;

import static com.elogistic.backend.orders.api.DeliveryRestrictionReads.UnavailableReason.*;

/** Internal review categories, not a client reason or contact code list. */
public final class FailedDeliveryPolicy {
    private FailedDeliveryPolicy() {}

    private static final DeliveryRestrictionReads.Policy DEC16 =
            new DeliveryRestrictionReads.Policy("DEC-16", "2026-12-13");
    private static final int DEC16_MAX_ATTEMPTS = 3;

    private static final DeliveryRestrictionReads.Policy CUR07 =
            new DeliveryRestrictionReads.Policy("CUR-07", "2026-12-15");
    private static final int CUR07_MAX_ATTEMPTS = 2;
    private static final Duration CUR07_WINDOW = Duration.ofHours(24);

    public enum Review { REATTEMPT_REVIEW, HAND_BACK_REQUEST_ONLY, RETURN_REVIEW, ADDRESS_VERIFICATION, BLOCKED }

    /** Historical DEC-16 only. Never reinterpret a new cohort when the server clock is missing. */
    public static Review review(Result result, AttemptEvidence current, DeliveryRestrictionReads.Result restrictions) {
        if (!matches(result, current, restrictions)
                || !DEC16.equals(current.failure().source().policy())
                || current.failure().source().maxAttempts() != DEC16_MAX_ATTEMPTS) return Review.BLOCKED;
        var failed = current.failure();
        return switch (current.reason()) {
            case WRONG_ADDRESS -> Review.ADDRESS_VERIFICATION;
            case REFUSED -> Review.RETURN_REVIEW;
            case RECIPIENT_RESCHEDULED, SITE_INACCESSIBLE, COD_PAYMENT_REFUSED, COD_PAYMENT_UNAVAILABLE,
                    INCOMPLETE_ADDRESS, DAMAGED, OTHER -> Review.BLOCKED;
            case UNREACHABLE, RECIPIENT_ABSENT -> failed.confirmedAttempts() >= failed.source().maxAttempts()
                    ? Review.RETURN_REVIEW : reviewRestrictions(restrictions);
        };
    }

    /** Reconcile independently locked Orders records. A failure alone cannot supply the designation. */
    public static HandbackRequestReads.Result handback(Revision request, Revision station,
            HandbackRequestReads.Designation locked, Map<StationParcelReads.Binding, AttemptEvidence> retained) {
        if (locked == null || retained == null) return new HandbackRequestReads.Unavailable(SOURCE_UNAVAILABLE);
        if (!locked.request().equals(request) || !locked.station().equals(station))
            return new HandbackRequestReads.Unavailable(SOURCE_STALE);
        if (locked.items().size() != retained.size()) return new HandbackRequestReads.Unavailable(SOURCE_INCOMPLETE);
        for (var item : locked.items()) {
            var proof = retained.get(item.release().binding());
            if (proof == null) return new HandbackRequestReads.Unavailable(SOURCE_INCOMPLETE);
            if (!currentPolicy(proof.failure())) return new HandbackRequestReads.Unavailable(POLICY_INCOMPATIBLE);
        }
        try {
            return new HandbackRequestReads.Current(locked, retained);
        } catch (IllegalArgumentException mismatch) {
            return new HandbackRequestReads.Unavailable(SOURCE_STALE);
        }
    }

    private static boolean currentPolicy(Failed failed) {
        return CUR07.equals(failed.source().policy()) && failed.source().maxAttempts() == CUR07_MAX_ATTEMPTS;
    }

    /** Approval does not restart the clock. Only a new write needs this check. */
    public static boolean successorWriteAllowed(Instant firstFailure, Instant approvedAt, Instant serverNow) {
        return firstFailure != null && approvedAt != null && serverNow != null
                && !approvedAt.isBefore(firstFailure) && !serverNow.isBefore(approvedAt)
                && Duration.between(firstFailure,serverNow).compareTo(CUR07_WINDOW) < 0;
    }

    /** CUR-07 for new non-COD cohorts only. Dispatch must still verify the live assignment and holder. */
    public static Review reviewCurrent(Result result, AttemptEvidence current,
                                       DeliveryRestrictionReads.Result restrictions, Instant serverNow) {
        if (!matches(result, current, restrictions)
                || !currentPolicy(current.failure())
                || serverNow == null || serverNow.isBefore(current.failedAt())) return Review.BLOCKED;
        // Only attempt one can qualify, so a later timestamp cannot extend the first window.
        if (current.failure().confirmedAttempts() >= CUR07_MAX_ATTEMPTS
                || Duration.between(current.failedAt(), serverNow).compareTo(CUR07_WINDOW) >= 0)
            return Review.HAND_BACK_REQUEST_ONLY;
        return switch (current.reason()) {
            case REFUSED -> Review.HAND_BACK_REQUEST_ONLY;
            case RECIPIENT_ABSENT, RECIPIENT_RESCHEDULED -> reviewRestrictions(restrictions);
            case WRONG_ADDRESS, UNREACHABLE, SITE_INACCESSIBLE, INCOMPLETE_ADDRESS, DAMAGED, OTHER,
                    COD_PAYMENT_UNAVAILABLE, COD_PAYMENT_REFUSED -> Review.BLOCKED;
        };
    }

    /**
     * Additional veto for a failed-attempt command. The owning workflow must first
     * verify the live assignment and possession, including the original release
     * link on reattempt. This check never authorizes a write or proves failure.
     */
    public static boolean completionOpenForFailure(CourierDeliveryCompletions.View view, Object resource,
                                                   CourierDeliveryCompletions.Reference currentAssignment,
                                                   StationParcelReads.Binding binding, long expectedVersion) {
        if (view == null || resource == null || currentAssignment == null || binding == null || expectedVersion < 1)
            return false;
        view.requireCurrent(resource);
        var detail = view.detail();
        view.requireCurrent(resource);
        return detail != null && currentAssignment.equals(detail.reference()) && binding.equals(detail.binding())
                && detail.completionVersion() == expectedVersion && detail.state() == TerminalDeliveryFacts.State.NONE
                && detail.acceptedPodId() == null;
    }

    private static boolean matches(Result result, AttemptEvidence current, DeliveryRestrictionReads.Result restrictions) {
        return result instanceof Failed failed && failed.disposition() instanceof NoDecision
                && current != null && failed.equals(current.failure())
                && restrictions instanceof DeliveryRestrictionReads.Available available
                && failed.release().binding().equals(available.snapshot().binding());
    }

    private static Review reviewRestrictions(DeliveryRestrictionReads.Result restrictions) {
        if (!(restrictions instanceof DeliveryRestrictionReads.Available available)) return Review.BLOCKED;
        var facts = available.snapshot();
        return restrictionsClear(facts) ? Review.REATTEMPT_REVIEW : Review.BLOCKED;
    }

    private static boolean restrictionsClear(DeliveryRestrictionReads.Snapshot facts) {
        return clear(facts.restriction()) && clear(facts.hold()) && clear(facts.cancellation())
                && clear(facts.returnDisposition());
    }

    private static boolean clear(DeliveryRestrictionReads.Check check) {
        return check.disposition() == DeliveryRestrictionReads.Disposition.CLEAR;
    }

    /** Locked Orders observations. Neither a copied candidate nor a station ID authorizes a write. */
    public record Candidate(Failed current, AttemptEvidence evidence, DeliveryRestrictionReads.Result restrictions) {}

    /** Only the Orders writer can allocate the next request revision. It must serialize with
     * reattempt approval and recheck all sources through commit. No Station selector is accepted. */
    public static HandbackRequestReads.Designation designate(Object resource, Revision request,
            Map<Binding, Candidate> locked, HandbackDesignationEvidence proof, Instant serverNow) {
        if (resource == null || request == null || locked == null || locked.isEmpty() || proof == null)
            throw new IllegalStateException("HANDBACK_SOURCE_REQUIRED");
        proof.requireCurrent(resource);
        var observed = Map.copyOf(locked);
        List<Binding> ordered = observed.keySet().stream()
                .sorted(java.util.Comparator.comparing(Binding::parcelId)).toList();
        var items = new java.util.ArrayList<HandbackRequestReads.Item>();
        Revision station = null;
        for (var binding : ordered) {
            var candidate = observed.get(binding);
            var failed = candidate.current();
            if (failed == null || !binding.equals(failed.release().binding())
                    || reviewCurrent(failed, candidate.evidence(), candidate.restrictions(), serverNow)
                            != Review.HAND_BACK_REQUEST_ONLY
                    || !(candidate.restrictions() instanceof DeliveryRestrictionReads.Available available)
                    || !restrictionsClear(available.snapshot()))
                throw new IllegalStateException("HANDBACK_NOT_AUTHORIZED");
            var item = new HandbackRequestReads.Item(failed.release(), failed.attempt(), failed.source().history());
            var site = proof.requireAssignedStation(resource, item.release(), item.attempt(), item.history());
            if (site == null || station != null && !station.equals(site))
                throw new IllegalStateException("HANDBACK_STATION_UNAVAILABLE");
            station = site;
            items.add(item);
        }
        proof.requireReceivingStation(resource, station);
        var first = items.getFirst().release();
        var designation = new HandbackRequestReads.Designation(request, station, first.binding().shipmentId(),
                first.courierId(), items);
        proof.requireCurrent(resource);
        return designation;
    }
}
