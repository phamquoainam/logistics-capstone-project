package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.None;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.Present;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.KeyState;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Reattempt;
import com.elogistic.backend.dispatch.internal.domain.StationHandback;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.AttemptEvidence;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.HandbackRequestReads.Item;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * CUR-07, Courier half of BC-077. The workflow resolves the original designation
 * from server history, never from a handset assertion of history or possession.
 * The caller owns rollback, owner rechecks through commit and publication after commit.
 * No Station scan, movement or return decision is part of this operation.
 */
public final class CourierHandback {
    private CourierHandback() {}

    public record Command(UUID key, Designation original, boolean confirmed) {
        public Command {
            if (!valid(key) || original == null || !confirmed)
                throw new IllegalArgumentException("COURIER_HANDBACK_CONFIRMATION_REQUIRED");
        }
        @Override public String toString() { return "CourierHandbackCommand[redacted]"; }
    }

    /** The key and immutable designation are retained even after Station receipt. */
    public record Saved(UUID key, Committed courier) {
        @Override public String toString() { return "CourierHandbackSaved[redacted]"; }
    }

    /**
     * Independent scalars from the V95 confirmation, never populated from the command.
     * The adapter supplies the full immutable V93 designation from its own source.
     * A valid Network Station FK alone does not bind this receipt to that designation.
     */
    public record StoredConfirmation(UUID id, Revision request, UUID shipmentId, UUID courierId,
                                     Revision station, int itemCount, String environment,
                                     UUID operationKey, Instant confirmedAt) {
        private void requireHeader(Command expected) {
            var designated = expected.original();
            require("TEST".equals(environment) && valid(id) && expected.key().equals(operationKey)
                    && designated.request().equals(request) && request.version() == 1
                    && designated.shipmentId().equals(shipmentId) && designated.courierId().equals(courierId)
                    && designated.station().equals(station) && designated.items().size() == itemCount
                    && confirmedAt != null && confirmedAt.getNano() % 1_000 == 0);
        }

        public Saved bind(Command expected, Designation designated, boolean verifiedHandbackTerms) {
            require(expected != null && expected.original().equals(designated) && verifiedHandbackTerms);
            requireHeader(expected);
            var receipt = new StationHandback.Confirmation(id, CourierHandback.request(designated), courierId, confirmedAt);
            return new Saved(operationKey, new Committed(designated, verifiedHandbackTerms, receipt));
        }
        @Override public String toString() { return "StoredConfirmation[redacted]"; }
    }

    /** Bind current native admission, Station grants, exact owner/key and thread to the transaction.
     * Recovery requires current authority for the original operation, never current possession. */
    public interface History {
        void requireCurrent(Object resource, Command command);
        Saved original(Command command);
    }

    /**
     * Private V95 issuer. Match the original command receipt as well as its confirmation.
     * Retain admission, Station, command, confirmation and independent non-COD checks
     * through commit. A missing source or an unverified mode cannot return a row.
     */
    public record ConfirmationEvidence(StoredConfirmation row, boolean verifiedHandbackTerms) {
        @Override public String toString() { return "ConfirmationEvidence[redacted]"; }
    }

    @FunctionalInterface
    public interface ConfirmationSource {
        ConfirmationEvidence requireRecorded(Object resource, Command command);
    }

    /** Recovery only. No lookup of present custody and no use as a Current or scan proof. */
    public static History recordedHistory(StationReceivingScope scope, Object resource, Command command,
                                          ConfirmationSource confirmations, HandbackRequestReads.History orders) {
        require(scope != null && resource != null && command != null && confirmations != null && orders != null);
        var thread = Thread.currentThread();
        return new History() {
            private StoredConfirmation recorded;
            private boolean verifiedHandbackTerms;

            public void requireCurrent(Object actual, Command target) {
                require(thread == Thread.currentThread() && resource == actual && command.equals(target));
                var expected = command.original();
                scope.require(StationReceivingScope.Operation.COURIER_HANDBACK, expected.courierId(),
                        expected.station().id(), expected.station().version());
                var proof = confirmations.requireRecorded(resource, command);
                require(proof != null && proof.verifiedHandbackTerms());
                var row = proof.row();
                require(row != null && (recorded == null || recorded.equals(row)));
                row.requireHeader(command);
                verifiedHandbackTerms = proof.verifiedHandbackTerms();
                recorded = row;
            }

            public Saved original(Command target) {
                requireCurrent(resource, target);
                class Lookup implements HandbackRequestReads.ReceiptAccess {
                    boolean open = true;
                    boolean checked;
                    public void requireRecorded(Object actual, UUID key, Designation expected) {
                        require(open && command.key().equals(key) && command.original().equals(expected));
                        requireCurrent(actual, target);
                        checked = true;
                    }
                }
                var lookup = new Lookup();
                Designation designation;
                try {
                    designation = orders.original(lookup, command.key(), command.original());
                } finally {
                    lookup.open = false;
                }
                require(lookup.checked);
                requireCurrent(resource, target);
                return recorded.bind(command, designation, verifiedHandbackTerms);
            }
        };
    }

    /** Read under lock, including current effective assignment, terminal state and original movement.
     * The owner checks non-COD, no accepted POD and the original release through commit. */
    public record Locked(Instant observedAt, boolean verifiedHandbackTerms, Map<Binding, StationHandback.Current> held,
                         Map<Binding, Reattempt> retries) {
        public Locked {
            held = Map.copyOf(held);
            retries = Map.copyOf(retries);
        }
        @Override public String toString() { return "LockedHandback[redacted]"; }
    }

    public interface Writer extends History {
        /** Lock the actor key and unique request together. Missing evidence is never VERIFIED_UNUSED. */
        KeyState lock(Command command);
        UUID record(Command command, StationHandback.Request request, Instant observedAt);
    }

    public interface Store extends Writer {
        Map<Binding, CourierDeliveryCompletions.Detail> lockCompletions(Command command);
        Locked lockPhysical(Command command);
    }

    /** Scoped issuer for the V95 owner proof. Verify the same Station, active assignment,
     * exact holder, original movement and non-COD Booking through commit. For a second
     * attempt the Station owner must also check the original load, receipt and audit. */
    public interface Issued extends Writer {
        Instant observedAt();
        default void requireExpiredHeld(Object resource, HandbackRequestReads.ExpiredSuccessor expired,
                                        AttemptEvidence approval) { throw unavailable(); }
        void requireHeld(Object resource, Item item, AttemptEvidence current,
                         java.util.Optional<AttemptEvidence> approval);
    }

    @FunctionalInterface
    private interface Observation {
        Instant verify(HandbackRequestReads.View view, HandbackRequestReads.Current current);
    }

    /** The failure belongs to the original Release. Only the effective assignment can prove possession. */
    public static HandbackRequestReads.ExpiredSuccessor requireExpiredFailure(
            Object resource, HandbackRequestReads.View view, HandbackRequestReads.Current current,
            FailedDeliveryReads failures, Runnable requireAccess) {
        var expired = current.expired().orElseThrow(CourierHandback::unavailable);
        var item = expired.effective();
        require(expired.equals(view.requireExpiredSuccessor(resource, item)));
        var retained = current.evidence().get(item.release().binding());
        var original = expired.original().release();
        var thread = Thread.currentThread();
        class OriginalAccess implements FailedDeliveryReads.Access {
            boolean live = true, entered, verified;
            public void requireCurrent(Object actual, FailedDeliveryReads.Release expected) {
                require(live && thread == Thread.currentThread() && actual == resource && original.equals(expected));
                requireAccess.run();
                view.requireCurrent(actual);
            }
        }
        var access = new OriginalAccess();
        try {
            access.requireCurrent(resource, original);
            var result = failures.read(access, original, issued -> {
                access.requireCurrent(resource, original);
                require(!access.entered && issued != null);
                access.entered = true;
                issued.requireCurrent(resource);
                boolean matches = retained.failure().equals(issued.result())
                        && issued.evidence().filter(retained::equals).isPresent();
                issued.requireCurrent(resource);
                access.verified = matches;
                return matches;
            });
            require(access.verified && Boolean.TRUE.equals(result));
            access.requireCurrent(resource, original);
            return expired;
        } finally { access.live = false; }
    }

    public static Committed confirmIssued(StationReceivingScope scope, Command command, Issued store,
                                          HandbackRequestReads requests, HandbackRequestReads.Access access,
                                          FailedDeliveryReads failures, FailedDeliveryReads.Access failureAccess,
                                          Object resource) {
        return confirm(scope, command, store, requests, access, failures, failureAccess, resource, (view, current) -> {
            var observed = store.observedAt();
            require(observed != null);
            if (current.expired().isPresent()) {
                var expired = requireExpiredFailure(resource, view, current, failures,
                        () -> access.requireDesignation(resource, command.original()));
                var retained = current.evidence().get(expired.effective().release().binding());
                require(!retained.failedAt().isAfter(observed));
                store.requireExpiredHeld(resource, expired, retained);
                view.requireCurrent(resource);
                return observed;
            }
            for (var item : command.original().items()) {
                view.requireCurrent(resource);
                var proof = view.requireUndelivered(resource, item);
                var retained = current.evidence().get(item.release().binding());
                require(proof != null && retained.equals(proof.current()) && !retained.failedAt().isAfter(observed)
                        && proof.approval().isPresent() == (retained.failure().confirmedAttempts() == 2));
                store.requireHeld(resource, item, retained, proof.approval());
                view.requireCurrent(resource);
            }
            return observed;
        });
    }

    public static Committed confirm(StationReceivingScope scope, Command command, Store store,
                                    HandbackRequestReads requests, HandbackRequestReads.Access access,
                                    FailedDeliveryReads failures, FailedDeliveryReads.Access failureAccess,
                                    Object resource) {
        return confirm(scope, command, store, requests, access, failures, failureAccess, resource, (view, current) -> {
            var designation = command.original();
            require(current.expired().isEmpty()); // Only the V95 issuer can verify the original Release.
            var details = store.lockCompletions(command);
            require(details != null && details.keySet().equals(current.evidence().keySet()));
            for (var item : designation.items()) {
                var release = item.release();
                var detail = details.get(release.binding());
                require(detail != null && release.binding().equals(detail.binding())
                        && release.assignment().id().equals(detail.reference().assignmentId())
                        && release.assignment().version() == detail.reference().assignmentVersion()
                        && detail.state() == TerminalDeliveryFacts.State.NONE && detail.acceptedPodId() == null);
            }
            check(scope, command, store, resource);
            var physical = store.lockPhysical(command);
            require(physical != null && physical.verifiedHandbackTerms() && physical.observedAt() != null
                    && physical.held().keySet().equals(current.evidence().keySet()));
            int retries = 0;
            for (var item : designation.items()) {
                var binding = item.release().binding();
                var evidence = current.evidence().get(binding);
                failureAccess.requireCurrent(resource, item.release());
                verifyHeld(designation, item, physical, evidence);
                if (evidence.failure().confirmedAttempts() == 2) retries++;
            }
            require(retries == physical.retries().size());
            return physical.observedAt();
        });
    }

    private static Committed confirm(StationReceivingScope scope, Command command, Writer store,
                                     HandbackRequestReads requests, HandbackRequestReads.Access access,
                                     FailedDeliveryReads failures, FailedDeliveryReads.Access failureAccess,
                                     Object resource, Observation observation) {
        check(scope, command, store, resource);
        var state = store.lock(command);
        check(scope, command, store, resource);
        if (state == KeyState.RECORDED) return recover(scope, command, store, resource);
        require(state == KeyState.VERIFIED_UNUSED);
        var designation = command.original();
        var issuer = Thread.currentThread();
        access.requireCurrent(resource, designation.request());
        var saved = requests.read(access, designation.request(), view -> {
            require(issuer == Thread.currentThread() && view != null);
            view.requireCurrent(resource);
            if (!(view.result() instanceof HandbackRequestReads.Current current)
                    || !designation.equals(current.designation())) throw unavailable();
            access.requireDesignation(resource, designation);
            if (current.expired().isEmpty()) for (var item : designation.items()) {
                var retained = current.evidence().get(item.release().binding());
                require(retained.failure().source().policy().equals(DeliveryReattemptLink.POLICY)
                        && retained.failure().source().maxAttempts() == DeliveryReattemptLink.MAX_ATTEMPTS);
                failureAccess.requireCurrent(resource, item.release());
                var verified = failures.read(failureAccess, item.release(), issued -> {
                    require(issuer == Thread.currentThread() && issued != null);
                    issued.requireCurrent(resource);
                    boolean matches = retained.failure().equals(issued.result())
                            && issued.evidence().filter(retained::equals).isPresent();
                    issued.requireCurrent(resource);
                    return matches;
                });
                require(Boolean.TRUE.equals(verified));
            }
            check(scope, command, store, resource);
            var observed = observation.verify(view, current);
            var request = request(designation);
            view.requireCurrent(resource);
            access.requireDesignation(resource, designation);
            requireFailureAccess(failureAccess, resource, designation);
            check(scope, command, store, resource);
            var id = store.record(command, request, observed);
            require(valid(id));
            check(scope, command, store, resource);
            view.requireCurrent(resource);
            access.requireDesignation(resource, designation);
            requireFailureAccess(failureAccess, resource, designation);
            return new StationHandback.Confirmation(id, request, designation.courierId(), observed);
        });
        require(saved != null);
        access.requireCurrent(resource, designation.request());
        var original = recover(scope, command, store, resource);
        require(saved.equals(original.confirmed()));
        return original;
    }

    // A current designation does not prove continued access to each failure.
    // Only recheck inside the live designation callback. Never retain an expired Orders view.
    private static void requireFailureAccess(FailedDeliveryReads.Access access, Object resource, Designation designation) {
        for (var item : designation.items()) access.requireCurrent(resource, item.release());
    }

    public static Committed recover(StationReceivingScope scope, Command command, History history, Object resource) {
        check(scope, command, history, resource);
        var row = history.original(command);
        check(scope, command, history, resource);
        require(row != null && command.key().equals(row.key()) && row.courier() != null);
        var courier = row.courier();
        var confirmed = courier.confirmed();
        require(courier.verifiedHandbackTerms() && command.original().equals(courier.original())
                && confirmed != null && valid(confirmed.id()) && confirmed.confirmedAt() != null
                && command.original().courierId().equals(confirmed.courierId())
                && request(command.original()).equals(confirmed.request()));
        return courier;
    }

    private static void check(StationReceivingScope scope, Command command, History history, Object resource) {
        require(scope != null && command != null && history != null && resource != null);
        var selected = command.original();
        scope.require(StationReceivingScope.Operation.COURIER_HANDBACK, selected.courierId(),
                selected.station().id(), selected.station().version());
        history.requireCurrent(resource, command);
    }

    private static ActiveAssignment assignment(Designation designation, Item item) {
        var ref = item.release().assignment();
        return new ActiveAssignment(ref.id(), designation.courierId(), designation.station().id(), ref.version());
    }

    private static StationHandback.Request request(Designation designation) {
        var items = designation.items().stream().map(item -> new StationHandback.Expected(
                new DeliveryAssignments.Item(item.release().binding(), item.release().custodyVersion()),
                item.release().movementId(), item.attempt().id(), item.attempt().version(),
                assignment(designation, item))).toList();
        return new StationHandback.Request(designation.request().id(), designation.request().version(),
                designation.station().id(), designation.shipmentId(), designation.courierId(), items);
    }

    private static void verifyHeld(Designation designation, Item item, Locked locked, AttemptEvidence evidence) {
        var release = item.release();
        var held = locked.held().get(release.binding());
        var expected = assignment(designation, item);
        require(!evidence.failedAt().isAfter(locked.observedAt()) && held != null && held.delivery() != null
                && release.binding().equals(held.delivery().binding())
                && held.delivery().terminalDelivery() instanceof None<?>
                && held.delivery().assignment() instanceof Present<?> active && expected.equals(active.value())
                && release.courierId().equals(held.courierId()) && release.movementId().equals(held.movementId())
                && new DeliveryAssignments.Item(release.binding(), release.custodyVersion()).equals(held.held()));
        if (evidence.failure().confirmedAttempts() == 2) {
            var retry = locked.retries().get(release.binding());
            require(retry != null && retry.link() != null);
            require(retry.link().matchesHandback(expected, evidence, retry.load(), retry.receipt()));
        }
    }

    private static boolean valid(UUID id) { return id != null && !id.equals(new UUID(0, 0)); }
    private static void require(boolean condition) { if (!condition) throw unavailable(); }
    private static IllegalStateException unavailable() { return new IllegalStateException("COURIER_HANDBACK_UNAVAILABLE"); }
}
