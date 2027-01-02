package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.FailureInput;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Receipt;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** BC-074. Explicit composition inside the originating native transaction.
 * Dispatch retains the current holder, assignment and grants. Orders retains
 * the Booking, policy, restrictions, terminal and absence of accepted POD.
 * Neither selection nor authorization is supplied by the Mobile observations. */
public final class CourierFailureAdmission {
    /** An empty COD result still requires an explicit non-COD proof. */
    @FunctionalInterface
    public interface BookingCheck {
        boolean nonCod(CourierDeliveryCompletions.Access admission, Binding anchor,
                       Runnable rejectCodLoad, Runnable verifyReleasedParcel);
        default Optional<List<Binding>> codGroup(CourierDeliveryCompletions.Access actor,Release release,Runnable verify) {
            return Optional.empty();
        }
    }

    private final String environment;
    private final BookingCheck booking;
    private final DeliveryFailureAccess access;
    private final CourierFailureCommands commands;

    public CourierFailureAdmission(String environment, BookingCheck booking, FailedDeliveryCommands orders,
                                   DeliveryFailureAccess access, DeliveryReattempts reattempts) {
        this(environment, booking, access, new CourierFailureCommands(orders, access, reattempts));
    }

    CourierFailureAdmission(String environment, BookingCheck booking, FailedDeliveryCommands orders,
                            DeliveryFailureAccess.Reporting reporting) {
        this(environment, booking, reporting.access(), new CourierFailureCommands(orders, reporting));
    }

    private CourierFailureAdmission(String environment, BookingCheck booking, DeliveryFailureAccess access,
                                    CourierFailureCommands commands) {
        if (!"TEST".equals(environment) && !"LOCAL".equals(environment)) throw new ScopeChanged();
        this.environment = environment;
        this.booking = Objects.requireNonNull(booking);
        this.access = Objects.requireNonNull(access);
        this.commands = commands;
    }

    public Receipt confirm(CourierAccess actor, UUID site, FailureInput input,
                           Optional<DeliveryReattempts.Request> predecessor) {
        return commands.confirm(actor, site, new Proof(actor, site, input), input, predecessor);
    }

    /** The second failure does not require the Dispatcher session or request. */
    public Receipt confirmReattempt(CourierAccess actor, UUID site, FailureInput input) {
        return commands.confirmReattempt(actor, site, new Proof(actor, site, input), input);
    }

    public Receipt recover(CourierAccess actor, UUID site, FailureInput original) {
        return commands.recover(actor, site, new Proof(actor, site, original), original);
    }

    /** Revalidate the original released parcel for the V93 source lookup.
     * The same live grants, Station and Booking proof are required on recovery. */
    Optional<List<Binding>> verifyInitialScope(CourierAccess actor, UUID site, Object resource, Release release) {
        Runnable current = () -> {
            actor.requireCurrent(resource);
            if (!release.courierId().equals(actor.accountId())) throw new ScopeChanged();
        };
        current.run();
        return verifyBooking(booking, environment, actor, resource, release, current,
                () -> access.require(actor, resource, site, release));
    }

    private final class Proof implements FailedDeliveryCommands.Authority {
        private final CourierAccess actor;
        private final UUID site;
        private final FailureInput input;

        Proof(CourierAccess actor, UUID site, FailureInput input) {
            this.actor = Objects.requireNonNull(actor);
            this.site = Objects.requireNonNull(site);
            this.input = Objects.requireNonNull(input);
        }

        private void current(Object resource, Release release) {
            actor.requireCurrent(resource);
            if (!input.release().equals(release) || !release.courierId().equals(actor.accountId()))
                throw new ScopeChanged();
        }

        @Override public void requireReceipt(Object resource, Release release, UUID key) {
            // Orders matches the entire original request. A lookup cannot open a new attempt.
            if (!input.originalKey().equals(key)) throw new ScopeChanged();
            current(resource, release);
        }

        @Override public void requireLineage(Object resource, Release original, Release effective, Revision decision) {
            // CourierFailureCommands has already verified the V94 successor, if any.
            current(resource, effective);
        }

        @Override public void requireCurrent(Object resource, Release release) {
            if (!input.release().equals(release)) throw new ScopeChanged();
            verifyInitialScope(actor, site, resource, release);
        }
    }

    static void verifyNonCod(BookingCheck booking, String environment, CourierAccess actor, Object resource,
                             Release release, Runnable current, Runnable verifyRelease) {
        if (verifyBooking(booking,environment,actor,resource,release,current,verifyRelease).isPresent())
            throw new ScopeChanged();
    }

    static List<Binding> failureGroup(BookingCheck booking,CourierAccess actor,Object resource,Release release,
                                      Runnable current,Runnable verify) {
        return verifyBooking(booking,"TEST",actor,resource,release,current,verify).orElse(List.of(release.binding()));
    }

    private static Optional<List<Binding>> verifyBooking(BookingCheck booking,String environment,CourierAccess actor,
                                      Object resource,Release release,Runnable current,Runnable verifyRelease) {
        var thread = Thread.currentThread();
        class Check implements CourierDeliveryCompletions.Access {
            boolean live = true;
            boolean released;
            boolean rejected;
            @Override public void requireCurrent(Object actual) {
                if (!live || thread != Thread.currentThread() || actual != resource || rejected)
                    throw new ScopeChanged();
                current.run();
            }
            public UUID accountId() { requireCurrent(resource); return actor.accountId(); }
            public UUID sessionId() { requireCurrent(resource); return actor.sessionId(); }
            public long securityVersion() { requireCurrent(resource); return actor.securityVersion(); }
            public UUID requestId() { requireCurrent(resource); return actor.requestId(); }
            public String environment() { requireCurrent(resource); return environment; }
            void reject() { rejected = true; throw new ScopeChanged(); }
            void verify() {
                requireCurrent(resource);
                verifyRelease.run();
                requireCurrent(resource);
                released = true;
            }
        }
        var check = new Check();
        try {
            var group="TEST".equals(environment)?booking.codGroup(check,release,check::verify):Optional.<List<Binding>>empty();
            if (group.isPresent()) {
                var items=group.orElseThrow();
                if (!items.contains(release.binding()) || items.stream().distinct().count()!=items.size()
                        || items.stream().anyMatch(b->!b.shipmentId().equals(release.binding().shipmentId())))
                    throw new ScopeChanged();
            } else if (!booking.nonCod(check,release.binding(),check::reject,check::verify)) throw new ScopeChanged();
            if (!check.released) throw new ScopeChanged();
            check.requireCurrent(resource);
            return group.map(items->items.stream().sorted(java.util.Comparator.comparing(Binding::parcelId)).toList());
        } finally {
            check.live = false;
        }
    }
}
