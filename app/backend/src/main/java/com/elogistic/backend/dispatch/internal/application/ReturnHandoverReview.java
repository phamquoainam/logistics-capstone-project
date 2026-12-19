package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.DeliveryAssignments.Item;
import com.elogistic.backend.dispatch.api.LinehaulReroutes.HolderKind;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads;
import com.elogistic.backend.orders.api.ReturnHandoverReads.Current;
import com.elogistic.backend.orders.api.ReturnHandoverReads.Decision;
import com.elogistic.backend.orders.api.ReturnHandoverReads.DropOff;
import com.elogistic.backend.orders.api.ReturnHandoverReads.Origin;
import com.elogistic.backend.orders.api.ReturnHandoverReads.Recipient;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** T14 inside an admitted transaction. A successful comparison is neither a receipt nor a custody change. */
final class ReturnHandoverReview {
    private ReturnHandoverReview() {}

    record Possession(Item parcel, HolderKind kind, UUID holderId, UUID movementId) {
        Possession {
            Objects.requireNonNull(parcel);
            Objects.requireNonNull(kind);
            requireId(holderId);
            requireId(movementId);
        }
        @Override public String toString() { return "ReturnPossession[redacted]"; }
    }

    /** Return-specific checks. Outbound delivery eligibility would block the authorized return itself. */
    enum Clearance { CLEAR, BLOCKED, UNAVAILABLE }

    record Observation(Possession presented, Possession locked, Clearance holds,
                       Clearance restrictions, Clearance disputes) {
        private Item verified(Origin origin) {
            if (presented == null || !presented.equals(locked))
                throw new IllegalStateException("RETURN_POSSESSION_CHANGED");
            // A Pickup origin identifies a request, not a Station. Only compare like identifiers.
            if (origin instanceof DropOff dropOff && locked.kind() == HolderKind.SITE
                    && !dropOff.originalStation().id().equals(locked.holderId()))
                throw new IllegalStateException("RETURN_POSSESSION_CHANGED");
            if (holds != Clearance.CLEAR || restrictions != Clearance.CLEAR || disputes != Clearance.CLEAR)
                throw new IllegalStateException("RETURN_CLEARANCE_REQUIRED");
            return locked.parcel();
        }
    }

    /** Frozen reverse movement and independent, verified physical observations. Never construct from HTTP. */
    record Physical(Decision original, Origin point, Recipient recipient, boolean verifiedNonCod,
                    List<Observation> observations) {
        Physical { observations = List.copyOf(observations); }
        @Override public String toString() { return "ReturnPhysical[redacted]"; }
    }

    /**
     * The issuer checks actor, active point, recipient identity and current membership/receiving rights.
     * Lock the original reverse movement, proof and current holders independently of the Orders projection.
     * Retain locks and private rechecks through commit on this resource and thread.
     */
    interface Evidence extends ReturnHandoverReads.Access {
        Physical lock(Object resource, Revision authorization);
        void requireUnchanged(Object resource, Physical physical);
    }

    static void verify(Object resource, Revision authorization, Evidence evidence, ReturnHandoverReads orders) {
        Objects.requireNonNull(resource);
        Objects.requireNonNull(authorization);
        evidence.requireCurrent(resource, authorization);
        // The source cannot replace an actual comparison with a positive return value.
        // Its callback is valid once, synchronously on the original transaction thread.
        var owner = Thread.currentThread();
        class Comparison {
            boolean open = true;
            boolean started;
            volatile boolean rejected;
            Current checked;

            Boolean compare(ReturnHandoverReads.View view) {
                if (Thread.currentThread() != owner || !open || started) {
                    rejected = true;
                    throw new IllegalStateException("RETURN_COMPARISON_EXPIRED");
                }
                started = true;
                checked = comparePhysical(resource, authorization, evidence, view);
                return true;
            }
        }
        var comparison = new Comparison();
        Boolean verified;
        try {
            verified = orders.read(evidence, authorization, comparison::compare);
        } finally {
            comparison.open = false;
        }
        if (!Boolean.TRUE.equals(verified) || comparison.rejected || comparison.checked == null)
            throw new IllegalStateException("RETURN_SOURCE_UNAVAILABLE");
        evidence.requireCurrent(resource, authorization);
        evidence.requireHandover(resource, comparison.checked);
        evidence.requireCurrent(resource, authorization);
    }

    private static Current comparePhysical(Object resource, Revision authorization, Evidence evidence,
                                           ReturnHandoverReads.View view) {
        view.requireCurrent(resource);
        if (!(view.result() instanceof Current current))
            throw new IllegalStateException("RETURN_SOURCE_UNAVAILABLE");
        if (!authorization.equals(current.decision().authorization()))
            throw new IllegalStateException("STALE_RETURN_DECISION");
        evidence.requireHandover(resource, current);
        var actual = evidence.lock(resource, authorization);
        if (actual == null || !actual.verifiedNonCod())
            throw new IllegalStateException("RETURN_NON_COD_REQUIRED");
        if (!current.decision().equals(actual.original()) || !current.recipient().equals(actual.recipient()))
            throw new SecurityException("RETURN_HANDOVER_MISMATCH");

        var origin = current.decision().booking().origin();
        var parcels = actual.observations().stream().map(row -> row.verified(origin).binding()).toList();
        view.requireExact(resource, actual.point(), actual.recipient().accountId(), parcels);
        evidence.requireUnchanged(resource, actual);
        view.requireCurrent(resource);
        return current;
    }

    private static void requireId(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw new IllegalArgumentException("RETURN_ID_REQUIRED");
    }
}
