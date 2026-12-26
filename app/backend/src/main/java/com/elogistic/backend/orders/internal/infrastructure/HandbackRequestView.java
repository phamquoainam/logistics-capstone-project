package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.Function;

/** Only the Orders reader may open this view after locking the current designation.
 * The issuer independently retains IAM and source rechecks through commit. */
final class HandbackRequestView implements View {
    private final Object resource;
    private final Thread issuer = Thread.currentThread();
    private final Access access;
    private final Revision request;
    private final Result result;
    private final Runnable verifySource;
    private final Function<Item,Undelivered> proofs;
    private boolean open = true;
    private boolean checkedLabel;

    private HandbackRequestView(Object resource, Access access, Revision request, Result result,
                                Runnable verifySource, Function<Item,Undelivered> proofs) {
        this.proofs = Objects.requireNonNull(proofs);
        this.resource = Objects.requireNonNull(resource);
        this.access = Objects.requireNonNull(access);
        this.request = Objects.requireNonNull(request);
        this.result = Objects.requireNonNull(result);
        this.verifySource = Objects.requireNonNull(verifySource);
        if (result instanceof Current current && !request.equals(current.designation().request()))
            throw new IllegalStateException("HANDBACK_REQUEST_MISMATCH");
    }

    static <T> T project(Object resource, Access access, Revision request, Result result, Runnable verifySource,
                         Function<View,T> projection) {
        return project(resource, access, request, result, verifySource,
                item -> { throw new IllegalStateException("HANDBACK_PROOF_UNAVAILABLE"); }, projection);
    }

    static <T> T project(Object resource, Access access, Revision request, Result result, Runnable verifySource,
                         Function<Item,Undelivered> proofs, Function<View,T> projection) {
        var view = new HandbackRequestView(resource, access, request, result, verifySource, proofs);
        try {
            view.requireCurrent(resource);
            T projected = projection.apply(view);
            view.requireCurrent(resource);
            return projected;
        } finally {
            view.open = false;
        }
    }

    @Override public void requireCurrent(Object physical) {
        if (!open || issuer != Thread.currentThread() || physical != resource)
            throw new IllegalStateException("HANDBACK_VIEW_EXPIRED");
        access.requireCurrent(resource, request);
        verifySource.run();
        if (result instanceof Current current) {
            access.requireDesignation(resource, current.designation());
            if (checkedLabel) access.requireStationScan(resource, current.designation());
        }
        access.requireCurrent(resource, request);
    }

    @Override public Result result() {
        requireCurrent(resource);
        return result;
    }

    @Override public Undelivered requireUndelivered(Object physical, Item expected) {
        requireCurrent(physical);
        if (!(result instanceof Current current) || expected == null || !current.designation().items().contains(expected))
            throw new IllegalStateException("HANDBACK_ITEM_MISMATCH");
        var proof = proofs.apply(expected);
        if (proof == null || !proof.current().equals(current.evidence().get(expected.release().binding())))
            throw new IllegalStateException("HANDBACK_PROOF_UNAVAILABLE");
        requireCurrent(physical);
        return proof;
    }

    @Override public void requireStationScan(Object physical, Binding expected, String barcode) {
        verifyLabel(physical, expected, barcode, false);
    }

    @Override public void requireRecordedStationScan(Object physical, Binding expected, String labelSha256) {
        verifyLabel(physical, expected, labelSha256, true);
    }

    private void verifyLabel(Object physical, Binding expected, String supplied, boolean recorded) {
        requireCurrent(physical);
        if (!(result instanceof Current current)) throw new IllegalStateException("HANDBACK_SCAN_UNAVAILABLE");
        access.requireStationScan(resource, current.designation());
        if (expected == null || !current.evidence().containsKey(expected))
            throw new IllegalArgumentException("HANDBACK_SCAN_MISMATCH");
        String label = PilotLabelRenderer.barcode(expected.parcelId());
        if (!(recorded ? digest(label) : label).equals(supplied))
            throw new IllegalArgumentException("HANDBACK_SCAN_MISMATCH");
        checkedLabel = true;
        requireCurrent(physical);
    }

    private static String digest(String label) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(label.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("HANDBACK_SCAN_UNAVAILABLE", ex);
        }
    }
}
