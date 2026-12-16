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
    record Confirmed(UUID key, Target target, Receipt receipt) implements Recovered {}

    Recovered recoverPickup(OpsAccess ops, UUID site, UUID key, Target selected);
}
