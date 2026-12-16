package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Callback over a complete verified Booking, after the owner has acquired the
 * request lock. The issuer retains private physical/source checks through commit.
 * This view can expire without invalidating those checks.
 */
final class PickupRequestView implements View {
    private final Object resource;
    private final Thread thread = Thread.currentThread();
    private final Access access;
    private final Purpose purpose;
    private final Current current;
    private final Runnable recheckSource;
    private boolean open = true;

    private PickupRequestView(Object resource, Access access, Purpose purpose, Current current, Runnable recheckSource) {
        this.resource = Objects.requireNonNull(resource);
        this.access = Objects.requireNonNull(access);
        this.purpose = Objects.requireNonNull(purpose);
        this.current = Objects.requireNonNull(current);
        this.recheckSource = Objects.requireNonNull(recheckSource);
    }

    static <T> T project(Object resource, Access access, Purpose purpose, Current current,
                         Runnable recheckSource, Function<View, T> projection) {
        var view = new PickupRequestView(resource, access, purpose, current, recheckSource);
        try {
            view.requireCurrent(resource);
            T result = projection.apply(view);
            view.requireCurrent(resource);
            return result;
        } finally {
            view.open = false;
        }
    }

    @Override public Result result() {
        requireCurrent(resource);
        return current;
    }

    @Override public void requireCurrent(Object physical) {
        if (Thread.currentThread() != thread || !open || physical != resource)
            throw new IllegalStateException("PICKUP_VIEW_EXPIRED");
        var snapshot = current.snapshot();
        access.requireCurrent(resource, purpose, snapshot.request(), snapshot.station().id());
        recheckSource.run();
    }

    @Override public void requireCollectionScan(Object physical, Binding expected, String barcode) {
        requireScan(physical, Purpose.COLLECTION, expected, barcode, UnaryOperator.identity());
    }

    @Override public void requireReceivingScan(Object physical, Binding expected, String barcode) {
        requireScan(physical, Purpose.RECEIVING, expected, barcode, UnaryOperator.identity());
    }

    @Override public void requireRecordedCollectionScan(Object physical, Binding expected, String labelSha256) {
        requireScan(physical, Purpose.COLLECTION, expected, labelSha256, PickupRequestView::labelDigest);
    }

    @Override public void requireRecordedReceivingScan(Object physical, Binding expected, String labelSha256) {
        requireScan(physical, Purpose.RECEIVING, expected, labelSha256, PickupRequestView::labelDigest);
    }

    private static String labelDigest(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("PICKUP_HASH_UNAVAILABLE", unavailable);
        }
    }

    private void requireScan(Object physical, Purpose required, Binding expected, String supplied,
                             UnaryOperator<String> representation) {
        requireCurrent(physical);
        if (purpose != required) throw new IllegalStateException("PICKUP_SCAN_UNAVAILABLE");
        // Never decode a caller-supplied locator or search another request.
        if (expected == null || !current.snapshot().parcels().contains(expected)
                || !representation.apply(PilotLabelRenderer.barcode(expected.parcelId())).equals(supplied))
            throw new IllegalArgumentException("PICKUP_SCAN_MISMATCH");
        requireCurrent(physical);
    }
}
