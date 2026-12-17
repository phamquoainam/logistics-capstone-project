package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Target;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Receipt;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Scan;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.HandbackRequestReads.StationHistory;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;

/** Read only. Never resubmit a scan or confirmation after losing the response. */
public final class JdbcStationHandbackRecovery {
    private final JdbcStationHandbackJournal journal;

    public JdbcStationHandbackRecovery(DataSource source, BooleanSupplier enabled) {
        journal = new JdbcStationHandbackJournal(source, enabled);
    }

    /** A read-only acknowledgement. Never use it as Courier proof or as input for a new confirmation. */
    public record Acknowledged(UUID id, UUID movementId, Instant confirmedAt, int count) {
        @Override public String toString() { return "StationHandbackAcknowledged[redacted]"; }
    }

    /** A fresh Identity transaction. The caller retains only the original command locator. */
    public Acknowledged lookup(Object resource, OpsAccess actor, StationReceivingScope scope, Target target,
                               UUID key, UUID shipment, List<UUID> scanIds, StationHistory orders) {
        return journal.lookup(resource, actor, scope, target, key, shipment, List.copyOf(scanIds), orders);
    }

    public Receipt recover(Object resource, OpsAccess actor, StationReceivingScope scope, Target target,
                           UUID key, List<UUID> scanIds, Designation designated, Committed courier,
                           List<Scan> persistedScans) {
        var facts = new JdbcStationHandbackJournal.Evidence(designated, courier, persistedScans);
        var selected = List.copyOf(scanIds);
        return journal.with(resource, actor, scope, target, key, facts, selected, null, null, locked -> {
            locked.requireCommitted();
            return StationHandbackReview.recover(scope, target, key, selected, locked, resource);
        });
    }

    public Scan recoverScan(Object resource, OpsAccess actor, StationReceivingScope scope, Target target,
                            UUID key, Binding parcel, String digest, Designation designated, Committed courier) {
        var facts = new JdbcStationHandbackJournal.Evidence(designated, courier, List.of());
        return journal.with(resource, actor, scope, target, key, facts, null, parcel, digest, locked -> {
            locked.requireCommitted();
            return locked.scan(key);
        });
    }
}
