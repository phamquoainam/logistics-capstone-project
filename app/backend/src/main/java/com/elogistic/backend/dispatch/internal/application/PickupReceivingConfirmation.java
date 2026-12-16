package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Source;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery.Confirmed;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Receiving;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Result;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.StationScan;
import com.elogistic.backend.orders.api.PickupRequestReads;
import java.util.List;
import java.util.UUID;

/** Within one admitted Station confirmation transaction. Exceptions must abort the transaction. */
public final class PickupReceivingConfirmation {
    private PickupReceivingConfirmation() {}

    /** The server binds the target to the admitted actor, Station and original scan context. */
    public record Command(UUID key, Target target, List<UUID> scanIds) {
        public Command {
            if (!valid(key) || target == null || !valid(target.actorId()) || !valid(target.proofId())
                    || target.station() == null || target.attempt() == null || target.assignment() == null
                    || target.request() == null || scanIds == null || scanIds.isEmpty()
                    || !scanIds.stream().allMatch(PickupReceivingConfirmation::valid))
                throw new IllegalArgumentException("PICKUP_CONFIRM_INVALID");
            scanIds = scanIds.stream().sorted().toList();
            if (scanIds.stream().distinct().count() != scanIds.size())
                throw new IllegalArgumentException("PICKUP_CONFIRM_DUPLICATE_SCAN");
        }

        @Override public String toString() { return "PickupConfirmation[redacted]"; }
    }

    /** Only a verified absence permits a new operation. A failed lookup is never a miss. */
    public sealed interface Lookup permits Absent, Recorded {}
    public enum Absent implements Lookup { VERIFIED }
    public record Recorded(Confirmed result) implements Lookup {}

    /** Issued for this command only. Retain the private lock and validation through commit. */
    public interface Store {
        Lookup lookup();
        List<StationScan> lockedScans();
        Confirmed submit();
    }

    public static Confirmed confirm(Command command, Store store, PickupRequestReads orders,
                                    PickupRequestReads.Access access, Source dispatch, Object resource) {
        if (command == null || store == null || resource == null) throw unavailable();
        var prior = store.lookup();
        if (prior instanceof Recorded recorded) return exact(command, recorded.result());
        if (prior != Absent.VERIFIED) throw unavailable();

        var target = command.target();
        var inspection = PickupAssignmentReads.inspect(orders, access, dispatch, resource, target, store::lockedScans);
        if (inspection.result() != Result.EXACT_SET || inspection.facts() == null) throw unavailable();
        var facts = inspection.facts();
        var ids = facts.scans().stream().map(StationScan::id).sorted().toList();
        if (!command.scanIds().equals(ids)) throw unavailable();
        var result = exact(command, store.submit());
        var receiving = new Receiving(target.proofId(), target.station().id(), target.actorId());
        if (!PickupInboundReconciliation.matchesReceipt(result.receipt(), receiving, facts.proof(),
                facts.selected().parcels(), facts.scans())) throw unavailable();
        return result;
    }

    // Both paths compare against the original scan selection, independent of its ordering.
    private static Confirmed exact(Command command, Confirmed result) {
        if (result == null || !command.key().equals(result.key()) || !command.target().equals(result.target())
                || result.receipt() == null || !command.scanIds().equals(result.receipt().items().stream()
                        .map(PickupInboundReconciliation.ReceivedItem::scanId).sorted().toList())) throw unavailable();
        return result;
    }

    private static boolean valid(UUID id) {
        return id != null && (id.getMostSignificantBits() != 0 || id.getLeastSignificantBits() != 0);
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_CONFIRM_UNAVAILABLE");
    }
}
