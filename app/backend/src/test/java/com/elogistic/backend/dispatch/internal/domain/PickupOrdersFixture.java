package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.orders.api.PickupRequestReads;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

final class PickupOrdersFixture implements PickupRequestReads, PickupRequestReads.Access {
    private final Object resource;
    private final Snapshot booked;
    private final Purpose expected;
    Result value;
    boolean revoke;
    int checks, digestChecks;
    boolean unavailableDigest;
    static final String LEFT = "db938e6e81518350bf902d5339ad04250f7ae6d02a5f8e000fe9e07ac53ecb73";
    static final String RIGHT = "d4d3be66b4c5ceeedb28adb11e0e4d9b05747f388af516d39b66eadace488b82";

    PickupOrdersFixture(Object resource, Snapshot booked, Purpose expected) {
        this.resource = resource;
        this.booked = booked;
        this.expected = expected;
        value = new Current(booked, booked.booking(), booked.parcels().reversed());
    }

    public void requireCurrent(Object resource, Purpose purpose, Ref request, UUID stationId) {
        assertSame(this.resource, resource);
        assertEquals(expected, purpose);
        assertEquals(booked.request(), request);
        assertEquals(booked.station().id(), stationId);
    }

    private <T> T project(Access access, Purpose purpose, Ref request, Function<View,T> projection) {
        access.requireCurrent(resource, purpose, request, booked.station().id());
        return projection.apply(new View() {
            private boolean read;
            public Result result() { read = true; return value; }
            @Override public void requireReceivingScan(Object physical,
                    com.elogistic.backend.orders.api.StationParcelReads.Binding binding, String code) {
                assertSame(resource, physical);
                assertEquals(Purpose.RECEIVING, purpose);
                assertTrue(read);
                assertTrue(booked.parcels().contains(binding));
                var expected = booked.parcels().getFirst().equals(binding) ? "scan-A" : "scan-B";
                if (!expected.equals(code)) throw new IllegalArgumentException("PICKUP_SCAN_MISMATCH");
            }
            @Override public void requireRecordedReceivingScan(Object physical,
                    com.elogistic.backend.orders.api.StationParcelReads.Binding binding, String digest) {
                assertSame(resource, physical);
                assertEquals(Purpose.RECEIVING, purpose);
                assertTrue(read);
                assertTrue(booked.parcels().contains(binding));
                if (unavailableDigest) View.super.requireRecordedReceivingScan(physical, binding, digest);
                digestChecks++;
                var expected = booked.parcels().getFirst().equals(binding) ? LEFT : RIGHT;
                if (!expected.equals(digest)) throw new IllegalArgumentException("PICKUP_SCAN_MISMATCH");
            }
            public void requireCurrent(Object r) {
                assertSame(resource, r);
                if (revoke && read) throw new IllegalStateException("STALE_ORDERS");
                checks++;
            }
        });
    }

    public <T> T currentForAssignment(Access access, Ref request, Function<View,T> projection) {
        return project(access, Purpose.ASSIGNMENT, request, projection);
    }
    public <T> T currentForCollection(Access access, Ref request, Function<View,T> projection) {
        return project(access, Purpose.COLLECTION, request, projection);
    }
    public <T> T currentForReceiving(Access access, Ref request, Function<View,T> projection) {
        return project(access, Purpose.RECEIVING, request, projection);
    }
}
