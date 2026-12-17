package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.PickupStationReceiving.Reason;
import com.elogistic.backend.dispatch.api.PickupStationReceiving.Rejected;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Source;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery.Confirmed;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Receiving;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Result;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.StationScan;
import com.elogistic.backend.orders.api.PilotHandling;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery.Recovered;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery.Scanned;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery.Tracking;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.UUID;

/** Within one admitted Station receiving transaction. Exceptions must abort the transaction. */
public final class PickupReceivingCommands {
    private PickupReceivingCommands() {}

    public sealed interface Input permits Command, Scan {
        UUID key();
        Target target();
    }

    public record Scan(UUID key, Target target, Binding parcel, String barcode) implements Input {
        public Scan {
            if (!valid(key) || !bound(target) || parcel == null || !valid(parcel.parcelId())
                    || !valid(parcel.shipmentId()) || barcode == null || barcode.isBlank()
                    || !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(barcode))
                throw new IllegalArgumentException("PICKUP_SCAN_INVALID");
        }

        @Override public String toString() { return "PickupScan[redacted]"; }
    }

    private static boolean bound(Target target) {
        return target != null && valid(target.actorId()) && valid(target.proofId()) && target.station() != null
                && target.attempt() != null && target.assignment() != null && target.request() != null;
    }

    /** The server binds the target to the admitted actor, Station and original scan context. */
    public record Command(UUID key, Target target, List<UUID> scanIds) implements Input {
        public Command {
            if (!valid(key) || !bound(target) || scanIds == null || scanIds.isEmpty()
                    || !scanIds.stream().allMatch(PickupReceivingCommands::valid))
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
    public record Recorded(Recovered result) implements Lookup {}

    /** The command owner decides this under the original operation-key lock. Never persist it on the receipt. */
    public record Submission(Recovered result, boolean replayed) {}

    /** Orders writes the one shipment event and its exact parcel set in this physical transaction. */
    @FunctionalInterface public interface TrackingWriter {
        void append(Object resource, Tracking event, List<Binding> parcels);

        /** Bind the event to the admitted request, not to input supplied by the caller of append. */
        static TrackingWriter orders(PilotHandling handling, PilotHandling.PickupConfirmation issued,
                                     UUID requestId, Target target) {
            if (handling == null || issued == null || !valid(requestId) || !bound(target)) throw unavailable();
            return (resource, event, parcels) -> {
                if (resource == null || event == null || !target.actorId().equals(event.actorId())) throw unavailable();
                requireIssued(issued, resource, target, requestId, event);
                var occurrence = new PilotHandling.PickupStationEvent(target.request(), target.station(),
                        event.eventId(), event.shipmentId(), event.stationCode(), event.actorId(),
                        event.environment(), event.occurredAt(), parcels);
                handling.acceptPickup(resource, issued, occurrence);
                requireIssued(issued, resource, target, requestId, event);
            };
        }

        private static void requireIssued(PilotHandling.PickupConfirmation issued, Object resource, Target target,
                                          UUID requestId, Tracking event) {
            issued.requireCurrent();
            issued.requireCurrent(resource, PickupRequestReads.Purpose.RECEIVING, target.request(), target.station().id());
            if (!target.actorId().equals(issued.actorId()) || !requestId.equals(issued.requestId())
                    || !event.stationCode().equals(issued.stationCode())) throw unavailable();
        }
    }

    /** Issued for this command only. Retain the private lock and validation through commit. */
    public interface Store {
        Lookup lookup();
        List<StationScan> lockedScans();
        Submission submit();
    }

    /** A historical scan lookup must bind the original label digest before returning Recorded. */
    public static Scanned scan(Scan command, Store store, PickupRequestReads orders,
                               PickupRequestReads.Access access, Source dispatch, Object resource) {
        if (command == null || store == null || resource == null) throw unavailable();
        var prior = store.lookup();
        if (prior instanceof Recorded recorded) return exact(command, recorded.result());
        if (prior != Absent.VERIFIED) throw unavailable();

        var review = PickupAssignmentReads.inspect(orders, access, dispatch, resource, command.target(), List::of, command);
        if (review.result() != Result.SCAN_MATCH) throw rejected(review.result());
        if (review.facts() == null) throw unavailable();
        var submitted = store.submit();
        if (submitted == null) throw unavailable();
        var result = exact(command, submitted.result());
        if (result.observedAt().isBefore(review.committedAt())) throw unavailable();
        return result;
    }

    private static Scanned exact(Scan command, Recovered value) {
        if (!(value instanceof Scanned scan) || !command.key().equals(scan.key())
                || !command.target().equals(scan.target()) || !command.parcel().equals(scan.parcel())
                || !valid(scan.scanId()) || scan.observedAt() == null) throw unavailable();
        return scan;
    }

    public static Confirmed confirm(Command command, Store store, TrackingWriter writer, PickupRequestReads orders,
                                    PickupRequestReads.Access access, Source dispatch, Object resource) {
        if (command == null || store == null || resource == null) throw unavailable();
        var prior = store.lookup();
        if (prior instanceof Recorded recorded) return requireExactConfirmation(command, recorded.result());
        if (prior != Absent.VERIFIED || writer == null) throw unavailable();

        var target = command.target();
        var inspection = PickupAssignmentReads.inspect(orders, access, dispatch, resource, target, store::lockedScans, null);
        if (inspection.result() != Result.EXACT_SET) throw rejected(inspection.result());
        if (inspection.facts() == null) throw unavailable();
        var facts = inspection.facts();
        var ids = facts.scans().stream().map(StationScan::id).sorted().toList();
        if (!command.scanIds().equals(ids)) throw unavailable();
        var submitted = store.submit();
        if (submitted == null) throw unavailable();
        var result = requireExactConfirmation(command, submitted.result());
        var receiving = new Receiving(target.proofId(), target.station().id(), target.actorId());
        if (!PickupInboundReconciliation.matchesReceipt(result.receipt(), receiving, facts.proof(),
                facts.selected().parcels(), facts.scans())) throw unavailable();
        if (!submitted.replayed()) writer.append(resource, result.tracking(), List.copyOf(facts.selected().parcels()));
        return result;
    }

    // Both paths compare against the original scan selection, independent of its ordering.
    public static Confirmed requireExactConfirmation(Command command, Recovered value) {
        if (!(value instanceof Confirmed result) || !command.key().equals(result.key()) || !command.target().equals(result.target())
                || result.tracking() == null || !result.tracking().matches(result.target(), result.receipt())
                || !command.scanIds().equals(result.receipt().items().stream()
                        .map(PickupInboundReconciliation.ReceivedItem::scanId).sorted().toList())) throw unavailable();
        return result;
    }

    private static boolean valid(UUID id) {
        return id != null && (id.getMostSignificantBits() != 0 || id.getLeastSignificantBits() != 0);
    }

    private static RuntimeException rejected(Result result) {
        return switch (result) {
            case DIFFERENT_STATION -> new ScopeChanged();
            case STALE_PICKUP -> new Rejected(Reason.PRECONDITION_STALE);
            case CUSTODY_MISMATCH -> new Rejected(Reason.STATE_CONFLICT);
            case UNEXPECTED_SCAN -> new Rejected(Reason.UNEXPECTED_SCAN);
            case DUPLICATE_SCAN -> new Rejected(Reason.DUPLICATE_SCAN);
            case MISSING_SCAN -> new Rejected(Reason.MISSING_SCAN);
            case SOURCE_UNAVAILABLE, SCAN_MATCH, EXACT_SET -> unavailable();
        };
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_COMMAND_UNAVAILABLE");
    }
}
