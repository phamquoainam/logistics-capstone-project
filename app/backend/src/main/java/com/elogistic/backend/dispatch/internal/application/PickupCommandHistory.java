package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.internal.application.PickupCollection.*;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Original-key lookup only. An unavailable lookup never authorizes a fresh write. */
public final class PickupCommandHistory {
    private PickupCommandHistory() {}

    public sealed interface Outcome permits Scanned, Collected, Failed {}
    public record Scanned(UUID scanId, Binding parcel) implements Outcome {}
    public record Collected(UUID proofId, List<UUID> scanIds) implements Outcome {
        public Collected { scanIds = List.copyOf(scanIds); }
    }
    public record Failed(Reason reason) implements Outcome {}
    public record Receipt(UUID key, Target target, Instant recordedAt, Outcome outcome) {}

    public sealed interface Lookup permits Entry, Missing {}
    public enum Missing implements Lookup { VERIFIED_UNUSED, UNAVAILABLE }
    /** Original rows under the command lock. Never include credentials or raw codes. */
    public record Entry(Receipt receipt, Snapshot assigned, Instant startedAt, List<Recorded> scans,
                        String labelSha256) implements Lookup {
        public Entry { scans = List.copyOf(scans); }
    }

    public interface Source {
        /** Current access to this Courier's original action, Site, assignment, version and attempt.
         * The issuer must retain private action and transaction checks until commit. */
        void requireRecovery(Object resource, Target target);
        /** Serialize with the writer. Verify original command, audit and linked immutable proof.
         * A missing business row alone cannot establish VERIFIED_UNUSED. */
        Lookup lockAndRead(Object resource, UUID key, Target target);
    }

    public sealed interface Resolution permits Original, Status {}
    public record Original(Receipt receipt) implements Resolution {}
    public enum Status implements Resolution { UNUSED, UNAVAILABLE, CONFLICT }

    /** No fallback to submission from this read path, including on a verified unused key. */
    public static Resolution recover(Source source, Object resource, UUID key, Target target) {
        return lookup(source, resource, key, target, null);
    }

    /** Only UNUSED can proceed to a fresh currentForCollection review under the same lock. */
    public static Resolution retry(Source source, Object resource, UUID key, Target target, Command command) {
        return command == null ? Status.UNAVAILABLE : lookup(source, resource, key, target, command);
    }

    private static Resolution lookup(Source source, Object resource, UUID key, Target target, Command retry) {
        if (source == null || resource == null || target == null || !present(key)) return Status.UNAVAILABLE;
        source.requireRecovery(resource, target);
        var row = source.lockAndRead(resource, key, target);
        source.requireRecovery(resource, target);
        if (row == Missing.VERIFIED_UNUSED) return Status.UNUSED;
        if (!(row instanceof Entry entry) || !verified(entry, key, target)) return Status.UNAVAILABLE;
        var receipt = entry.receipt();
        if (retry != null && !sameCommand(retry, receipt.outcome(), entry.labelSha256())) return Status.CONFLICT;
        return new Original(receipt);
    }

    private static boolean verified(Entry entry, UUID key, Target target) {
        var receipt = entry.receipt();
        var assigned = entry.assigned();
        if (receipt == null || !key.equals(receipt.key()) || !target.equals(receipt.target())
                || receipt.outcome() == null || assigned == null || !target.request().equals(assigned.request())
                || !target.station().equals(assigned.station()) || entry.startedAt() == null
                || entry.startedAt().isBefore(assigned.slot().start()) || receipt.recordedAt() == null
                || receipt.recordedAt().isBefore(entry.startedAt())
                || !receipt.recordedAt().isBefore(assigned.slot().end())) return false;

        var ids = new HashSet<UUID>();
        var remaining = new HashSet<>(assigned.parcels());
        for (var scan : entry.scans()) {
            if (!scan.matches(target, entry.startedAt(), receipt.recordedAt()) || !ids.add(scan.id())
                    || !remaining.remove(scan.parcel())) return false;
        }
        if (receipt.outcome() instanceof Scanned scan) {
            if (entry.scans().size() != 1 || entry.labelSha256() == null
                    || !entry.labelSha256().matches("[0-9a-f]{64}")) return false;
            var actual = entry.scans().getFirst();
            return actual.id().equals(scan.scanId()) && actual.parcel().equals(scan.parcel())
                    && actual.observedAt().equals(receipt.recordedAt());
        }
        if (entry.labelSha256() != null) return false;
        if (receipt.outcome() instanceof Failed failure) return failure.reason() != null;
        return receipt.outcome() instanceof Collected success && present(success.proofId())
                && remaining.isEmpty() && ids.size() == success.scanIds().size()
                && ids.equals(new HashSet<>(success.scanIds()));
    }

    private static boolean sameCommand(Command command, Outcome original, String hash) {
        return switch (command) {
            case Scan scan -> original instanceof Scanned saved && saved.parcel().equals(scan.expected())
                    && scan.barcode() != null && scan.barcode().matches("AP-P-[0-9a-f]{32}")
                    && labelHash(scan.barcode()).equals(hash);
            case Fail fail -> original instanceof Failed saved && saved.reason() == fail.reason();
            case Confirm confirmation -> original instanceof Collected saved && confirmation.received()
                    && saved.scanIds().size() == confirmation.scanIds().size()
                    && new HashSet<>(saved.scanIds()).equals(new HashSet<>(confirmation.scanIds()));
        };
    }

    /** Hash only an exact label already checked by Orders. No trimming or case conversion. */
    public static String labelHash(String barcode) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(barcode.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("PICKUP_HASH_UNAVAILABLE");
        }
    }

    private static boolean present(UUID id) { return id != null && !id.equals(new UUID(0, 0)); }
}
