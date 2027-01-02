package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.History;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands.Replacement;
import com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import java.time.Instant;
import java.util.UUID;

import static com.elogistic.backend.orders.api.PickupRequestReads.Purpose.ASSIGNMENT;

/** DSP-02. Each revision is a full assignment. Receipts never confer current authority. */
public final class FirstPickupAssignment {
    private FirstPickupAssignment() {}

    /** Actor and Station come from admission, the complete selection from the server. */
    public record Choice(UUID dispatcher, UUID station, UUID courier, Snapshot selected, Replacement replacement) {
        public Choice(UUID dispatcher, UUID station, UUID courier, Snapshot selected) {
            this(dispatcher, station, courier, selected, null);
        }
        public Choice {
            if (!valid(dispatcher) || !valid(station) || !valid(courier) || selected == null
                    || replacement != null && dispatcher.equals(courier)
                    || !station.equals(selected.station().id())) throw unavailable();
        }
        public long version() { return replacement == null ? 1 : replacement.previous().version() + 1; }
        public boolean revoking() { return replacement != null && replacement.revoke(); }
    }

    public sealed interface Lookup permits Receipt, Missing {}
    public enum Missing implements Lookup { VERIFIED_UNUSED, UNAVAILABLE }
    public record Receipt(UUID key, Choice original, Ref assignment, Instant assignedAt) implements Lookup {}

    /** One admitted transaction under the exclusive request lock, retained through commit. */
    public interface Store extends PickupRequestReads.Access {
        /** Check Dispatcher, Site, action, resource and access to the original receipt if present. */
        void requireDispatcher(Object resource, Choice choice);
        /** Lock this key for the actor and action. Verify source, audit and full immutable item set.
         * An absent assignment row cannot establish VERIFIED_UNUSED. */
        Lookup lockAndRead(Object resource, UUID key, Choice choice);
        LockedPickupHistory.Evidence completeHistory(UUID requestId);
        /** Lock the exact load, check custody, Coverage and Courier availability through commit. */
        PickupAssignmentPolicy.Current current(Choice choice);
        /** Must also verify the exact committed predecessor and absence of attempts. */
        default PickupAssignmentPolicy.Current currentForReplacement(Choice choice) { throw unavailable(); }
        SiteDetail station();
        /** Append the assignment, items and audit atomically. No custody write. */
        void insert(UUID key, Choice choice);
        default void revoke(UUID key, Choice choice) { throw unavailable(); }
    }

    /** Caller rolls back any exception and exposes the receipt only after commit. */
    public static Receipt submit(PickupRequestReads orders, Store store, Object resource, UUID key, Choice choice) {
        var prior = recover(store, resource, key, choice);
        if (prior instanceof Receipt original) return original;
        if (prior != Missing.VERIFIED_UNUSED) throw unavailable();
        if (choice.revoking()) {
            requireHistory(store, choice, choice.version() - 1);
            store.revoke(key, choice);
            if (!(recover(store, resource, key, choice) instanceof Receipt saved)) throw unavailable();
            requireHistory(store, choice, 0);
            return saved;
        }

        var result = PickupAssignmentPolicy.currentForAssignment(orders, store, resource, choice.selected(),
                choice.station(), choice.courier(), () -> {
                    requireAccess(store, resource, choice);
                    requireHistory(store, choice, choice.version() - 1);
                    return choice.replacement() == null ? store.current(choice) : store.currentForReplacement(choice);
                }, store::station, choice.replacement() != null);
        requireAccess(store, resource, choice);
        if (result == null) throw unavailable();
        if (result != PickupAssignmentPolicy.Result.ELIGIBLE)
            throw new IllegalStateException("PICKUP_" + result.name());

        store.insert(key, choice);
        if (!(recover(store, resource, key, choice) instanceof Receipt saved)) throw unavailable();
        requireHistory(store, choice, choice.version());
        requireAccess(store, resource, choice);
        return saved;
    }

    /** Lost response. Do not require an open slot or report the old assignment as currently active. */
    public static Lookup recover(Store store, Object resource, UUID key, Choice choice) {
        if (store == null || resource == null || !valid(key) || choice == null) throw unavailable();
        requireAccess(store, resource, choice);
        var row = store.lockAndRead(resource, key, choice);
        requireAccess(store, resource, choice);
        if (row instanceof Missing missing) return missing;
        if (!(row instanceof Receipt saved) || !key.equals(saved.key()) || saved.original() == null
                || saved.assignment() == null || saved.assignment().version() != saved.original().version()
                || saved.original().replacement() != null
                    && saved.original().revoking() != saved.original().replacement().previous().id().equals(saved.assignment().id())
                || saved.assignedAt() == null
                || !saved.assignedAt().isBefore(saved.original().selected().slot().end())) throw unavailable();
        if (!choice.equals(saved.original())) throw new IllegalStateException("PICKUP_IDEMPOTENCY_CONFLICT");
        return saved;
    }

    private static void requireAccess(Store store, Object resource, Choice choice) {
        store.requireDispatcher(resource, choice);
        store.requireCurrent(resource, ASSIGNMENT, choice.selected().request(), choice.station());
    }

    private static void requireHistory(Store store, Choice choice, long count) {
        var selected = choice.selected();
        var evidence = store.completeHistory(selected.request().id());
        var status = LockedPickupHistory.classify(selected, evidence);
        if (status == History.UNAVAILABLE) throw unavailable();
        if (count == 0 && status == History.ASSIGNED)
            throw new IllegalStateException("PICKUP_ALREADY_ASSIGNED");
        if (evidence.assignments() != count) throw new IllegalStateException("PICKUP_STALE_SELECTION");
    }

    private static boolean valid(UUID id) { return id != null && !id.equals(new UUID(0, 0)); }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_ASSIGNMENT_UNAVAILABLE");
    }
}
