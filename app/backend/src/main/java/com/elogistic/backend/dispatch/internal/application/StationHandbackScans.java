package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.CourierSource;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.KeyState;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Physical;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Target;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Result;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Scan;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Supplier;

/** BC-077. Stage one verified label in the caller's transaction. Only confirm can move a parcel. */
public final class StationHandbackScans {
    private StationHandbackScans() {}

    public record Recorded(Target target, UUID key, Scan scan) {
        @Override public String toString() { return "RecordedHandbackScan[redacted]"; }
    }

    public interface Store extends CourierSource {
        /** Bind the scan operation, actor, request and connection. Retain private checks through commit. */
        void requireCurrent(Object resource, Target target, UUID key);
        KeyState lockScanKey(Target target, UUID key);
        Recorded originalScan(UUID key);
        /** Lock all earlier scans for this confirmation and clerk, holders and assignments through commit. */
        Physical lockForScan(Target target);
        /** Append once under the key and parcel locks. Failures must abort the caller transaction. */
        void append(Recorded row);
    }

    /** Publish only the opaque scan ID after commit. A retry verifies the original payload under current rights. */
    public static UUID register(StationReceivingScope scope, Target target, UUID key, Binding expected, String label,
                         Store store, HandbackRequestReads requests, HandbackRequestReads.Access admission,
                         FailedDeliveryReads orders, FailedDeliveryReads.Access access, Object resource) {
        if (scope == null || target == null || target.request() == null || !valid(target.confirmationId())
                || !valid(key) || expected == null || label == null || label.isBlank()
                || store == null || resource == null) throw unavailable();
        scope.require(StationReceivingScope.Operation.HANDBACK_CONFIRM, target.clerk(), target.station(),
                target.stationVersion());
        store.requireCurrent(resource, target, key);
        var state = store.lockScanKey(target, key);
        store.requireCurrent(resource, target, key);
        if (state == KeyState.RECORDED) {
            var original = store.originalScan(key);
            store.requireCurrent(resource, target, key);
            if (original == null || !key.equals(original.key()) || !target.equals(original.target())) throw unavailable();
            var scan = original.scan();
            if (scan == null || !valid(scan.id()) || scan.scannedAt() == null
                    || !target.confirmationId().equals(scan.confirmationId()) || !target.clerk().equals(scan.clerkId())
                    || !target.station().equals(scan.stationId()) || !expected.equals(scan.binding())
                    || !digest(label).equals(scan.labelSha256())) throw unavailable();
            return scan.id();
        }
        if (state != KeyState.VERIFIED_UNUSED) throw unavailable();

        class Locked implements Supplier<Physical> {
            Physical facts;
            @Override public Physical get() {
                if (facts != null) throw unavailable();
                facts = store.lockForScan(target);
                return facts;
            }
        }
        var locked = new Locked();
        var result = StationHandbackReview.inspectScan(scope, target, store, requests, admission, orders,
                access, resource, locked, expected, label);
        if (result != Result.SCAN_CANDIDATE || locked.facts == null) throw unavailable();
        var scan = new Scan(UUID.randomUUID(), target.confirmationId(), target.station(), target.clerk(),
                expected, locked.facts.observedAt(), digest(label));
        var row = new Recorded(target, key, scan);
        store.requireCurrent(resource, target);
        store.requireCurrent(resource, target, key);
        store.append(row);
        store.requireCurrent(resource, target, key);
        var saved = store.originalScan(key);
        store.requireCurrent(resource, target, key);
        if (!row.equals(saved)) throw unavailable();
        return scan.id();
    }

    private static boolean valid(UUID id) {
        return id != null && !id.equals(new UUID(0, 0));
    }

    public static String digest(String label) {
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(label)) throw unavailable();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(label.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("HANDBACK_SCAN_UNAVAILABLE");
    }
}
