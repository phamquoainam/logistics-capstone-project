package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingCommands;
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

    static final JsonMapper JSON = JsonMapper.builder()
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
    record RecordedScan(UUID id, Receiving receiving, Binding parcel, Instant observedAt, String labelSha256) {
        StationScan asScan() { return new StationScan(id, receiving, parcel, observedAt, labelSha256); }
    }
    record Entry(UUID key, String operation, Target target, Instant proofCommittedAt,
                 Collected proof, List<Binding> booked, List<RecordedScan> scans, Receipt receipt, Tracking tracking) {}

    static String lookup(UUID key) {
        if (!valid(key)) throw new IllegalArgumentException("PICKUP_COMMAND_KEY_INVALID");
        return JSON.writeValueAsString(new Lookup(key));
    }

    private record Missing(String state, UUID key) {}
    private record Selection(Ref request, Ref assignment, Ref attempt, UUID proofId, long stationVersion,
                             List<UUID> scanIds) {}

    private record Observation(Ref request, Ref assignment, Ref attempt, UUID proofId, long stationVersion,
                               Binding parcel, String labelSha256) {}

    private static String digest(String label) {
        try {
            var hash = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(hash.digest(label.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw unavailable();
        }
    }

    static String selection(PickupReceivingCommands.Input input) {
        var t = input.target();
        if (input instanceof PickupReceivingCommands.Scan scan)
            return JSON.writeValueAsString(new Observation(t.request(), t.assignment(), t.attempt(), t.proofId(),
                    t.station().version(), scan.parcel(), digest(scan.barcode())));
        var command = (PickupReceivingCommands.Command) input;
        return JSON.writeValueAsString(new Selection(t.request(), t.assignment(), t.attempt(), t.proofId(),
                t.station().version(), command.scanIds()));
    }

    static PickupReceivingCommands.Lookup prior(String raw, UUID actor, UUID site,
                                                      PickupReceivingCommands.Input command) {
        try {
            var tree = JSON.readTree(raw);
            if (tree != null && tree.has("state")) {
                var missing = JSON.treeToValue(tree, Missing.class);
                if ("ABSENT".equals(missing.state()) && command.key().equals(missing.key()))
                    return PickupReceivingCommands.Absent.VERIFIED;
                throw unavailable();
            }
            var result = decode(raw, actor, site, command.key(), command.target(), command);
            return new PickupReceivingCommands.Recorded(result);
        } catch (RuntimeException invalid) {
            throw unavailable();
        }
    }

    private record Reply(boolean replayed, Entry entry) {}

    static PickupReceivingCommands.Submission submitted(String raw, UUID actor, UUID site,
                                                        PickupReceivingCommands.Input command) {
        try {
            var reply = JSON.readValue(raw, Reply.class);
            var result = verify(reply.entry(), actor, site, command.key(), command.target(), command);
            return new PickupReceivingCommands.Submission(result, reply.replayed());
        } catch (RuntimeException invalid) {
            throw unavailable();
        }
    }

    static Recovered decode(String value, UUID actor, UUID site, UUID key, Target selected) {
        return decode(value, actor, site, key, selected, null);
    }

    static Recovered decode(String value, UUID actor, UUID site, UUID key, Target selected,
                                    PickupReceivingCommands.Input input) {
        try {
            return verify(JSON.readValue(value, Entry.class), actor, site, key, selected, input);
        } catch (RuntimeException invalid) {
            throw unavailable();
        }
    }

    private static Recovered verify(Entry row, UUID actor, UUID site, UUID key, Target selected,
                                    PickupReceivingCommands.Input input) {
        try {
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
                if (scan.observedAt().isBefore(row.proofCommittedAt()) || scan.labelSha256() == null
                        || !scan.labelSha256().matches("[a-f0-9]{64}")) throw unavailable();
            }
            if ("PICKUP_RECEIVING_SCAN".equals(row.operation()) && row.receipt() == null && row.tracking() == null
                    && scans.size() == 1 && PickupInboundReconciliation.matchesRecordedScan(
                            receiving, row.proof(), row.booked(), scans.getFirst())) {
                var scan = scans.getFirst();
                var hash = row.scans().getFirst().labelSha256();
                if (input != null && (!(input instanceof PickupReceivingCommands.Scan expected)
                        || !expected.parcel().equals(scan.parcel()) || !digest(expected.barcode()).equals(hash)))
                    throw unavailable();
                return new Scanned(key, target, scan.id(), scan.parcel(), scan.observedAt());
            }
            if (!(input instanceof PickupReceivingCommands.Scan) && "PICKUP_RECEIVING_CONFIRM".equals(row.operation())
                    && row.tracking() != null && row.tracking().matches(target, row.receipt())
                    && PickupInboundReconciliation.matchesReceipt(row.receipt(), receiving, row.proof(), row.booked(), scans)) {
                var result = new Confirmed(key, target, row.receipt(), row.tracking());
                return input instanceof PickupReceivingCommands.Command command
                        ? PickupReceivingCommands.requireExactConfirmation(command, result) : result;
            }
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
