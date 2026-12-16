package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery.*;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.*;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Read-only recovery of the original Station command. Never a current holder or permission check. */
final class PickupReceivingHistory {
    private PickupReceivingHistory() {}

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .disable(tools.jackson.databind.MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .build();

    record Lookup(UUID key) {}
    // Historical responses deliberately exclude raw labels, session credentials and customer information.
    record RecordedScan(UUID id, Receiving receiving, Binding parcel, Instant observedAt) {
        StationScan asScan() { return new StationScan(id, receiving, parcel, observedAt); }
    }
    record Entry(UUID key, String operation, Target target, Instant proofCommittedAt,
                 Collected proof, List<Binding> booked, List<RecordedScan> scans, Receipt receipt) {}

    static String lookup(UUID key) {
        if (!valid(key)) throw new IllegalArgumentException("PICKUP_COMMAND_KEY_INVALID");
        return JSON.writeValueAsString(new Lookup(key));
    }

    static Recovered decode(String value, UUID actor, UUID site, UUID key, Target selected) {
        try {
            var row = JSON.readValue(value, Entry.class);
            var target = row.target();
            var receiving = new Receiving(target.proofId(), site, actor);
            var handoff = row.proof().handoff();
            if (!valid(key) || !key.equals(row.key()) || !receiving.valid() || !target.equals(selected)
                    || !actor.equals(target.actorId()) || !site.equals(target.station().id())
                    || target.attempt() == null || !matches(target.request(), handoff.request())
                    || !matches(target.assignment(), handoff.assignment()) || row.proofCommittedAt() == null)
                throw unavailable();

            var scans = row.scans().stream().map(RecordedScan::asScan).toList();
            for (var scan : scans) {
                if (scan.observedAt().isBefore(row.proofCommittedAt())) throw unavailable();
            }
            if ("PICKUP_RECEIVING_SCAN".equals(row.operation()) && row.receipt() == null
                    && scans.size() == 1 && PickupInboundReconciliation.matchesRecordedScan(
                            receiving, row.proof(), row.booked(), scans.getFirst())) {
                var scan = scans.getFirst();
                return new Scanned(key, target, scan.id(), scan.parcel(), scan.observedAt());
            }
            if ("PICKUP_RECEIVING_CONFIRM".equals(row.operation())
                    && PickupInboundReconciliation.matchesReceipt(row.receipt(), receiving, row.proof(), row.booked(), scans))
                return new Confirmed(key, target, row.receipt());
        } catch (RuntimeException invalid) {
            // Never attach a SQL result, barcode or parser diagnostic to an application error.
            throw unavailable();
        }
        throw unavailable();
    }

    private static boolean valid(UUID id) {
        return id != null && (id.getMostSignificantBits() != 0 || id.getLeastSignificantBits() != 0);
    }

    private static boolean matches(Ref ref, Revision revision) {
        return ref != null && revision != null && ref.id().equals(revision.id()) && ref.version() == revision.version();
    }

    static IllegalStateException unavailable() { return new IllegalStateException("PICKUP_COMMAND_UNAVAILABLE"); }
}
