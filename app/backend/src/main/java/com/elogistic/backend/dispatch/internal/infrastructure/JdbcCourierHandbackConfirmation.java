package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.internal.application.CourierHandback;
import com.elogistic.backend.dispatch.internal.application.CourierHandback.Command;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.KeyState;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.domain.StationHandback;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.AttemptEvidence;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.HandbackRequestReads.Item;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;

/** Explicit TEST composition. Never register as an HTTP writer or automatically repeat
 * an unknown command. For lost responses use JdbcCourierHandbackRecovery only. */
public final class JdbcCourierHandbackConfirmation {
    @FunctionalInterface
    public interface Booking {
        /** Workflow verifies NON_COD under the original Booking locks and invokes verify exactly once. */
        void requireNonCod(CourierAccess actor, Object resource, Release release, Runnable current, Runnable verify);
    }

    private final JdbcCourierHandbackRecovery recovery;
    private final JdbcDeliveryAssignments assignments;
    private final BooleanSupplier enabled;
    private final HandbackRequestReads requests;
    private final HandbackRequestReads.History history;
    private final FailedDeliveryReads failures;
    private final Booking booking;

    public <T extends HandbackRequestReads & HandbackRequestReads.History & FailedDeliveryReads>
    JdbcCourierHandbackConfirmation(DataSource data, String environment, BooleanSupplier enabled, T orders,
                                    Booking booking) {
        this.recovery = new JdbcCourierHandbackRecovery(data, environment, enabled, orders);
        this.assignments = new JdbcDeliveryAssignments(data, environment, enabled);
        this.enabled = Objects.requireNonNull(enabled);
        this.requests = orders;
        this.history = orders;
        this.failures = orders;
        this.booking = Objects.requireNonNull(booking);
    }

    public Committed confirm(CourierAccess actor, Command command) {
        return recovery.withScope(actor, command, (scope, resource, locked) -> {
            if (locked.state() == KeyState.RECORDED)
                return JdbcCourierHandbackRecovery.recoverLocked(scope, resource, command, locked, history);
            if (locked.state() != KeyState.VERIFIED_UNUSED) throw new ScopeChanged();
            return assignments.withHandbackAssignments(actor, command.original().station().id(), enabled, proof ->
                    confirmUnused(actor, command, scope, resource, locked, proof));
        });
    }

    private Committed confirmUnused(CourierAccess actor, Command command, StationReceivingScope scope,
                                     Object resource, JdbcCourierHandbackEvidence.Locked locked,
                                     JdbcDeliveryAssignments.HandbackAssignments proof) {
        var selected = command.original();
        var thread = Thread.currentThread();
        class Admission implements CourierHandback.Issued, HandbackRequestReads.Access, FailedDeliveryReads.Access {
            private boolean live = true;
            private void current(Object actual) {
                if (!live || actual != resource || thread != Thread.currentThread()) throw new ScopeChanged();
                actor.requireCurrent(actual);
                proof.requireCurrent(actual);
                scope.require(StationReceivingScope.Operation.COURIER_HANDBACK, selected.courierId(),
                        selected.station().id(), selected.station().version());
            }
            public void requireCurrent(Object actual, Command target) {
                current(actual);
                if (!command.equals(target)) throw new ScopeChanged();
            }
            public void requireCurrent(Object actual, Revision request) {
                current(actual);
                if (!selected.request().equals(request)) throw new ScopeChanged();
            }
            public void requireCurrent(Object actual, Release release) {
                current(actual);
                if (selected.items().stream().noneMatch(item -> item.release().equals(release)))
                    throw new ScopeChanged();
            }
            public void requireDesignation(Object actual, Designation expected) {
                current(actual);
                if (!selected.equals(expected)) throw new ScopeChanged();
            }
            public KeyState lock(Command target) {
                requireCurrent(resource, target);
                return locked.state();
            }
            public Instant observedAt() {
                current(resource);
                return locked.observedAt();
            }
            public void requireExpiredHeld(Object actual, HandbackRequestReads.ExpiredSuccessor expired,
                                           AttemptEvidence approval) {
                var item = expired.effective();
                verifyBooking(actual, item, () -> {
                    var link = proof.requireExpiredLink(actual, selected.station(), expired, approval);
                    locked.requireExpiredRelease(actual, link, expired);
                });
            }
            public void requireHeld(Object actual, Item item, AttemptEvidence second, Optional<AttemptEvidence> approval) {
                verifyBooking(actual, item, () -> {
                    if (approval.isPresent()) {
                        proof.requireReattempt(actual, selected.station(), approval.get(), second,
                                locked::requireOriginalRelease);
                    } else if (item.history().version() != 3 || second.failure().confirmedAttempts() != 1
                            || !selected.station().equals(proof.requireAssignedStation(actual, item.release(),
                                    item.attempt(), item.history()))) throw new ScopeChanged();
                });
            }
            private void verifyBooking(Object actual, Item item, Runnable verify) {
                requireCurrent(actual, item.release());
                if (!selected.items().contains(item) || locked.state() != KeyState.VERIFIED_UNUSED)
                    throw new ScopeChanged();
                class Verification implements Runnable {
                    boolean open = true, checked;
                    public void run() {
                        current(actual);
                        if (!open || checked) throw new ScopeChanged();
                        open = false;
                        verify.run();
                        checked = true;
                    }
                }
                var verification = new Verification();
                try { booking.requireNonCod(actor, actual, item.release(), () -> current(actual), verification); }
                finally { verification.open = false; }
                if (!verification.checked) throw new ScopeChanged();
                current(actual);
            }
            public UUID record(Command target, StationHandback.Request request, Instant observedAt) {
                requireCurrent(resource, target);
                return locked.record(request, observedAt);
            }
            public CourierHandback.Saved original(Command target) {
                requireCurrent(resource, target);
                return new CourierHandback.Saved(command.key(), JdbcCourierHandbackRecovery.recoverLocked(
                        scope, resource, target, locked, history));
            }
        }
        var admission = new Admission();
        try {
            return CourierHandback.confirmIssued(scope, command, admission, requests, admission, failures, admission, resource);
        } finally { admission.live = false; }
    }
}
