package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Receipt;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.UUID;

/**
 * Own-command recovery only. An unverified lookup is never authorization to submit a new command.
 * Neither outcome says where a parcel is now.
 */
public interface PickupReceivingRecovery {
    sealed interface Recovered permits Scanned, Confirmed {
        UUID key();
        Target target();
    }
    record Scanned(UUID key, Target target, UUID scanId, Binding parcel, Instant observedAt) implements Recovered {}
    /** Internal reference for the Orders append in the same transaction. Never expose it as a new event on replay. */
    record Tracking(UUID eventId, UUID shipmentId, String stationCode, UUID actorId, String environment, Instant occurredAt) {
        public boolean matches(Target target, Receipt receipt) {
            return target != null && receipt != null && receipt.handoff() != null
                    && eventId != null && !eventId.equals(new UUID(0, 0)) && !eventId.equals(target.proofId())
                    && !eventId.equals(receipt.id()) && !eventId.equals(receipt.movementId())
                    && shipmentId != null && shipmentId.equals(receipt.handoff().shipmentId())
                    && actorId != null && actorId.equals(target.actorId())
                    && stationCode != null && stationCode.matches("[A-Z0-9][A-Z0-9-]{0,31}")
                    && ("LOCAL".equals(environment) || "TEST".equals(environment))
                    && occurredAt != null && occurredAt.equals(receipt.confirmedAt());
        }
        @Override public String toString() { return "Tracking[redacted]"; }
    }
    record Confirmed(UUID key, Target target, Receipt receipt, Tracking tracking) implements Recovered {}

    Recovered recoverPickup(OpsAccess ops, UUID site, UUID key, Target selected);
}
