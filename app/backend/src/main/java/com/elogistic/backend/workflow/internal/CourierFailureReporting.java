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
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** BC-074. Resolve physical and historical facts in the issuing Courier transaction.
 * Only observations and the public assignment/parcel references cross the client boundary. */
public final class CourierFailureReporting {
    public record Observation(UUID key, Binding parcel, Revision assignment, long completionVersion,
                              Reason reason, ContactOutcome contact, SiteVerification site, boolean confirmed,
                              String note, java.time.Instant proposedAt) {
        public Observation(UUID key, Binding parcel, Revision assignment, long completionVersion,
                           Reason reason, ContactOutcome contact, SiteVerification site, boolean confirmed) {
            this(key,parcel,assignment,completionVersion,reason,contact,site,confirmed,null,null);
        }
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
            var first=selected.approval().isEmpty()?initial(actor,station,release):null;
            var group=first==null?Optional.<List<Binding>>empty():first.cod();
            if (group.isEmpty() && (observed.reason()==Reason.COD_PAYMENT_REFUSED
                    || observed.reason()==Reason.COD_PAYMENT_UNAVAILABLE)) throw new ScopeChanged();
            var members=group.orElse(List.of(observed.parcel()));
            var inputs=new java.util.ArrayList<FailureInput>();
            var anchor=input(observed,observed.key(),release,first==null?selected.approval().orElseThrow():first.revision());
            inputs.add(anchor);
            for (var item:members) {
                if (item.equals(observed.parcel())) continue;
                inputs.add(selections.withCurrent(actor,station,item,observed.assignment(),other->{
                    var actual=other.effective();
                    if (!item.equals(actual.binding()) || other.approval().isPresent()
                            || !actual.assignment().equals(release.assignment())
                            || !actual.movementId().equals(release.movementId())
                            || !actual.courierId().equals(release.courierId())) throw new ScopeChanged();
                    var proof=initial(actor,station,actual);
                    if (!proof.cod().equals(group)) throw new ScopeChanged();
                    // V93 keys are unique per Courier. Keep the submitted key on the anchor.
                    var key=UUID.nameUUIDFromBytes(("AND-038/"+observed.key()+"/"+item.parcelId())
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    return input(observed,key,actual,proof.revision());
                }));
            }
            Receipt result=null;
            for (var attempt:inputs) {
                var saved=recovery?admission.recover(actor,station,attempt)
                        :selected.approval().isPresent()?admission.confirmReattempt(actor,station,attempt)
                        :admission.confirm(actor,station,attempt,Optional.empty());
                if (saved==null) throw new IllegalStateException("MISSING_FAILURE_RECEIPT");
                if (attempt==anchor) result=saved;
            }
            return result;
        });
    }

    private static FailureInput input(Observation observed,UUID key,Release release,Revision history) {
        return new FailureInput(key,release,history,observed.completionVersion(),observed.reason(),
                observed.contact(),observed.site(),observed.confirmed(),observed.note(),observed.proposedAt());
    }

    private record Initial(Revision revision,Optional<List<Binding>> cod) {}

    private Initial initial(CourierAccess actor, UUID station, Release release) {
        var thread = Thread.currentThread();
        class Bound implements FailedDeliveryReads.Access {
            boolean active = true;
            Object holder;
            Optional<List<Binding>> group;
            @Override public void requireCurrent(Object resource, Release target) {
                if (!active || Thread.currentThread() != thread || resource == null
                        || holder != null && resource != holder || !release.equals(target)) throw new ScopeChanged();
                var checked=admission.verifyInitialScope(actor,station,resource,release);
                if (group!=null && !checked.equals(group)) throw new ScopeChanged();
                group=checked;
                holder = resource;
            }
        }
        var proof = new Bound();
        try {
            var revision = orders.initial(proof, release);
            if (proof.holder == null || revision == null || revision.version() != 1) throw new ScopeChanged();
            proof.requireCurrent(proof.holder, release);
            return new Initial(revision,proof.group);
        } finally {
            proof.active = false;
        }
    }
}
