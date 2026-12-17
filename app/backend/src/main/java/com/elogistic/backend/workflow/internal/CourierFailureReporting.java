package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.DeliveryFailureAccess.Selections;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.FailureInput;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Receipt;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.ContactOutcome;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Reason;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.FailedDeliveryReads.SiteVerification;
import com.elogistic.backend.orders.api.FailureAttemptReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** BC-074. Resolve physical and historical facts in the issuing Courier transaction.
 * Only observations and the public assignment/parcel references cross the client boundary. */
public final class CourierFailureReporting {
    public record Observation(UUID key, Binding parcel, Revision assignment, long completionVersion,
                              Reason reason, ContactOutcome contact, SiteVerification site, boolean confirmed) {
        public Observation {
            Objects.requireNonNull(parcel);
            Objects.requireNonNull(assignment);
            if (key == null || key.equals(new UUID(0, 0)) || !confirmed || completionVersion != 1
                    || reason == null || contact == null || site == null)
                throw new IllegalArgumentException("INVALID_FAILURE_OBSERVATION");
        }
        @Override public String toString() { return "FailureObservation[redacted]"; }
    }

    private final Selections selections;
    private final FailureAttemptReads orders;
    private final CourierFailureAdmission admission;

    public CourierFailureReporting(Selections selections, FailureAttemptReads orders, CourierFailureAdmission admission) {
        this.selections = Objects.requireNonNull(selections);
        this.orders = Objects.requireNonNull(orders);
        this.admission = Objects.requireNonNull(admission);
    }

    public Receipt confirm(CourierAccess actor, UUID station, Observation observed) {
        return execute(actor, station, observed, false);
    }

    public Receipt recover(CourierAccess actor, UUID station, Observation original) {
        return execute(actor, station, original, true);
    }

    private Receipt execute(CourierAccess actor, UUID station, Observation observed, boolean recovery) {
        return selections.withCurrent(actor, station, observed.parcel(), observed.assignment(), selected -> {
            var release = selected.effective();
            if (!observed.parcel().equals(release.binding()) || !observed.assignment().equals(release.assignment())
                    || !release.courierId().equals(actor.accountId())) throw new ScopeChanged();
            Revision history = selected.approval().orElseGet(() -> initial(actor, station, release));
            var input = new FailureInput(observed.key(), release, history, observed.completionVersion(),
                    observed.reason(), observed.contact(), observed.site(), observed.confirmed());
            if (recovery) return admission.recover(actor, station, input);
            return selected.approval().isPresent() ? admission.confirmReattempt(actor, station, input)
                    : admission.confirm(actor, station, input, Optional.empty());
        });
    }

    private Revision initial(CourierAccess actor, UUID station, Release release) {
        var thread = Thread.currentThread();
        class Bound implements FailedDeliveryReads.Access {
            boolean active = true;
            Object holder;
            @Override public void requireCurrent(Object resource, Release target) {
                if (!active || Thread.currentThread() != thread || resource == null
                        || holder != null && resource != holder || !release.equals(target)) throw new ScopeChanged();
                admission.verifyInitialScope(actor, station, resource, release);
                holder = resource;
            }
        }
        var proof = new Bound();
        try {
            var revision = orders.initial(proof, release);
            if (proof.holder == null || revision == null || revision.version() != 1) throw new ScopeChanged();
            proof.requireCurrent(proof.holder, release);
            return revision;
        } finally {
            proof.active = false;
        }
    }
}
