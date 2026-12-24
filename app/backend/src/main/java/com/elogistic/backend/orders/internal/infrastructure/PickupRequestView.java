package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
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
    private final Ref request;
    private final UUID station;
    private final Result result;
    private final Supplier<Current> original;
    private final Function<Snapshot, BookedRoute> route;
    private final Runnable recheckSource;
    private boolean open = true;

    private PickupRequestView(Object resource, Access access, Purpose purpose, Ref request, UUID station,
                              Result result, Runnable recheckSource, Supplier<Current> original,
                              Function<Snapshot, BookedRoute> route) {
        this.resource = Objects.requireNonNull(resource);
        this.access = Objects.requireNonNull(access);
        this.purpose = Objects.requireNonNull(purpose);
        this.request = Objects.requireNonNull(request);
        this.station = Objects.requireNonNull(station);
        this.result = Objects.requireNonNull(result);
        this.original = Objects.requireNonNull(original);
        this.route = Objects.requireNonNull(route);
        if (result instanceof Current c && (!request.equals(c.snapshot().request())
                || !station.equals(c.snapshot().station().id()))
                || result instanceof Cancelled cancelled && !request.equals(cancelled.request()))
            throw new IllegalStateException("PICKUP_SCOPE_MISMATCH");
        this.recheckSource = Objects.requireNonNull(recheckSource);
    }

    static <T> T project(Object resource, Access access, Purpose purpose, Current current,
                         Runnable recheckSource, Function<View, T> projection) {
        return projectResult(resource, access, purpose, current.snapshot().request(), current.snapshot().station().id(),
                current, recheckSource, projection);
    }

    static <T> T projectResult(Object resource, Access access, Purpose purpose, Ref request, UUID station,
                               Result result, Runnable recheckSource, Function<View, T> projection) {
        return projectResult(resource, access, purpose, request, station, result, recheckSource,
                () -> { throw new IllegalStateException("PICKUP_BOOKING_UNAVAILABLE"); }, projection);
    }

    static <T> T projectResult(Object resource, Access access, Purpose purpose, Ref request, UUID station,
                               Result result, Runnable recheckSource, Supplier<Current> original,
                               Function<? super PickupRequestView, T> projection) {
        return projectResult(resource, access, purpose, request, station, result, recheckSource, original,
                snapshot -> { throw new IllegalStateException("PICKUP_ROUTE_UNAVAILABLE"); }, projection);
    }

    static <T> T projectResult(Object resource, Access access, Purpose purpose, Ref request, UUID station,
                               Result result, Runnable recheckSource, Supplier<Current> original,
                               Function<Snapshot, BookedRoute> route, Function<? super PickupRequestView, T> projection) {
        var view = new PickupRequestView(resource, access, purpose, request, station, result, recheckSource, original, route);
        try {
            view.requireCurrent(resource);
            T projected = projection.apply(view);
            view.requireCurrent(resource);
            return projected;
        } finally {
            view.open = false;
        }
    }

    <T> T courierSummary(Ref assignment, Function<Snapshot, T> projection) {
        return withOpenAssignment(assignment, "PICKUP_REQUEST_UNAVAILABLE",
                (locked, proof) -> projection.apply(locked));
    }

    <T> T courierDetail(Ref assignment, Function<Snapshot, PickupAddress> source,
                        BiFunction<Snapshot, PickupAddress, T> projection) {
        return withOpenAssignment(assignment, "PICKUP_ADDRESS_UNAVAILABLE", (locked, proof) -> {
            var address = source.apply(locked);
            if (address == null) throw new IllegalStateException("PICKUP_ADDRESS_UNAVAILABLE");
            requireCurrent(resource);
            proof.requireOpenAssignment(resource, assignment, locked);
            return projection.apply(locked, address);
        });
    }

    private <T> T withOpenAssignment(Ref assignment, String unavailable,
                                    BiFunction<Snapshot, CourierDetailAccess, T> projection) {
        requireCurrent(resource);
        if (purpose != Purpose.COURIER_DETAIL || !(access instanceof CourierDetailAccess detail)
                || !(result instanceof Current current) || assignment == null)
            throw new IllegalStateException(unavailable);
        Snapshot locked = current.snapshot();
        detail.requireOpenAssignment(resource, assignment, locked);
        requireCurrent(resource);
        T response = projection.apply(locked, detail);
        requireCurrent(resource);
        detail.requireOpenAssignment(resource, assignment, locked);
        return response;
    }

    @Override public BookedRoute bookedRoute(Object physical) {
        requireCurrent(physical);
        if ((purpose != Purpose.ASSIGNMENT && purpose != Purpose.COLLECTION)
                || !(result instanceof Current current)) throw new IllegalStateException("PICKUP_ROUTE_UNAVAILABLE");
        var booked = route.apply(current.snapshot());
        requireCurrent(physical);
        if (booked == null || !current.snapshot().booking().equals(booked.booking()))
            throw new IllegalStateException("PICKUP_ROUTE_UNAVAILABLE");
        return booked;
    }

    @Override public Current originalBooking(Object physical) {
        requireCurrent(physical);
        if ((purpose != Purpose.ASSIGNMENT && purpose != Purpose.COLLECTION)
                || !(result instanceof Current selected))
            throw new IllegalStateException("PICKUP_BOOKING_UNAVAILABLE");
        if (request.version() == 1) return selected;
        var first = original.get();
        requireCurrent(physical);
        if (first == null || !first.snapshot().request().equals(new Ref(request.id(), 1))
                || !first.snapshot().station().id().equals(station)
                || !first.snapshot().booking().equals(selected.snapshot().booking())
                || !first.snapshot().parcels().equals(selected.snapshot().parcels()))
            throw new IllegalStateException("PICKUP_BOOKING_MISMATCH");
        return first;
    }

    @Override public Result result() {
        requireCurrent(resource);
        return result;
    }

    @Override public void requireCurrent(Object physical) {
        if (Thread.currentThread() != thread || !open || physical != resource)
            throw new IllegalStateException("PICKUP_VIEW_EXPIRED");
        access.requireCurrent(resource, purpose, request, station);
        recheckSource.run();
        access.requireCurrent(resource, purpose, request, station);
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
        if (purpose != required || !(result instanceof Current current)) throw new IllegalStateException("PICKUP_SCAN_UNAVAILABLE");
        // Never decode a caller-supplied locator or search another request.
        if (expected == null || !current.snapshot().parcels().contains(expected)
                || !representation.apply(PilotLabelRenderer.barcode(expected.parcelId())).equals(supplied))
            throw new IllegalArgumentException("PICKUP_SCAN_MISMATCH");
        requireCurrent(physical);
    }
}
