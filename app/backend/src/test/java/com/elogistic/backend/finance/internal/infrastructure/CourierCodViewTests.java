package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CourierCodViewTests {
    private final Object resource = new Object();
    private final ReleasedParcel parcel = new ReleasedParcel(randomUUID(), randomUUID(), 2);
    private final Delivery delivery = new Delivery(randomUUID(), ref(), randomUUID(), randomUUID(), List.of(parcel));
    private final Terms terms = new Terms(ref(), delivery.shipmentId(), new Money(50000, "VND"),
            "test-v1", List.of(parcel.parcelId()));
    private final Pending pending = new Pending(terms, delivery, Method.SIMULATED_CASH);
    private boolean admitted = true, held = true, sourceCurrent = true;
    private Recorded authorizedReceipt;
    private final java.util.EnumSet<SitePermission> grants = java.util.EnumSet.allOf(SitePermission.class);
    private java.util.UUID actor = delivery.courierId(), site = delivery.siteId();

    private static Reference ref() { return new Reference(randomUUID(), 1); }

    private final Access access = new Access() {
        public void requireCurrent(Object actual) {
            assertSame(resource, actual);
            if (!admitted) throw new SecurityException();
        }
        public void requireSitePermission(Object physical, java.util.UUID courier, java.util.UUID station,
                                          SitePermission permission) {
            assertSame(resource, physical);
            if (!actor.equals(courier) || !site.equals(station) || !grants.contains(permission))
                throw new SecurityException();
        }
        public void requireDelivery(Delivery actual) {
            assertEquals(delivery, actual);
            if (!held) throw new SecurityException();
        }
        public void requireEvidence(Confirmation confirmation) { fail("Read cannot confirm a collection"); }
        public void requireReceipt(Recorded receipt) {
            if (!receipt.equals(authorizedReceipt)) throw new SecurityException();
        }
    };

    private Recorded receipt() {
        var attempt = ref();
        var pod = new ParcelPod(parcel.parcelId(), randomUUID(), attempt, delivery.assignment(), delivery.courierId());
        return new Recorded(randomUUID(), new Confirmation(randomUUID(), terms, delivery,
                new CashAcknowledgement(terms.expected(), true), new Evidence(attempt, List.of(pod))), Instant.EPOCH);
    }

    private void recheck() {
        if (!sourceCurrent) throw new IllegalStateException("STALE");
    }

    @Test void readsOnlyTheCurrentReleasedAmountAndExpiresAfterProjection() {
        var escaped = new AtomicReference<View>();
        var amount = CourierCodView.project(resource, access, delivery, pending, this::recheck, view -> {
            escaped.set(view);
            return ((Pending) view.result()).terms().expected();
        });
        assertEquals(terms.expected(), amount);
        assertThrows(IllegalStateException.class, escaped.get()::result);
        held = false;
        assertThrows(SecurityException.class, () ->
                CourierCodView.project(resource, access, delivery, pending, this::recheck, v -> fail()));
    }

    @Test void rejectsChangedCustodyVersionForPendingAndRecordedBeforeDisclosure() {
        var changed = new ReleasedParcel(parcel.parcelId(), parcel.movementId(), parcel.custodyVersion() + 1);
        var foreign = new Delivery(delivery.shipmentId(), delivery.assignment(), delivery.siteId(),
                delivery.courierId(), List.of(changed));
        authorizedReceipt = receipt();
        for (var result : List.<Result>of(pending, authorizedReceipt))
            assertThrows(IllegalStateException.class, () ->
                    CourierCodView.project(resource, access, foreign, result, this::recheck, v -> fail()));
    }

    @Test void afterDeliveryRequiresExactReceiptAuthorityEvenForOriginalCourier() {
        held = false;
        var saved = receipt();
        assertThrows(SecurityException.class, () ->
                CourierCodView.project(resource, access, delivery, saved, this::recheck, v -> fail()));
        authorizedReceipt = saved;
        assertSame(saved, CourierCodView.project(resource, access, delivery, saved, this::recheck, View::result));
        assertThrows(SecurityException.class, () ->
                CourierCodView.project(resource, access, delivery, saved, this::recheck, v -> {
                    var projected = v.result();
                    authorizedReceipt = null;
                    return projected;
                }));
    }

    @Test void missingFactsStayUnavailableAndStillRequireDeliveryScope() {
        for (var result : Unavailable.values())
            assertSame(result, CourierCodView.project(resource, access, delivery, result, this::recheck, View::result));
        held = false;
        assertThrows(SecurityException.class, () -> CourierCodView.project(resource, access, delivery,
                Unavailable.INCOMPLETE, this::recheck, v -> fail()));
    }

    @Test void foreignConnectionAndThreadCannotUseTheView() {
        CourierCodView.project(resource, access, delivery, pending, this::recheck, v -> {
            assertThrows(IllegalStateException.class, () -> v.requireCurrent(new Object()));
            CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class, v::result)).join();
            return v.result();
        });
    }

    @Test void rechecksAccessOnReadAndSourceBeforeReturning() {
        assertThrows(SecurityException.class, () ->
                CourierCodView.project(resource, access, delivery, pending, this::recheck, v -> {
                    admitted = false;
                    v.result();
                    return fail();
                }));
        admitted = true;
        assertThrows(IllegalStateException.class, () ->
                CourierCodView.project(resource, access, delivery, pending, this::recheck, v -> {
                    var projected = v.result();
                    sourceCurrent = false;
                    return projected;
                }));
    }

    @Test void exactStationReadAndConfirmAreIndependentAndCumulative() {
        authorizedReceipt = receipt();
        for (var permission : SitePermission.values()) {
            grants.remove(permission);
            assertThrows(SecurityException.class, () -> Operation.CONFIRM.requireScope(resource, access, delivery));
            assertThrows(SecurityException.class, () -> CourierCodView.project(
                    resource, access, delivery, authorizedReceipt, this::recheck, v -> fail("Receipt exposed")));
            if (permission == SitePermission.COD_COLLECTION_CONFIRM) {
                assertSame(pending, CourierCodView.project(resource, access, delivery, pending, this::recheck, View::result));
            } else {
                assertThrows(SecurityException.class, () -> CourierCodView.project(
                        resource, access, delivery, pending, this::recheck, v -> fail()));
            }
            grants.add(permission);
        }
        Operation.CONFIRM.requireScope(resource, access, delivery);
        site = randomUUID();
        assertThrows(SecurityException.class, () -> Operation.CONFIRM.requireScope(resource, access, delivery));
        site = delivery.siteId();
        actor = randomUUID();
        assertThrows(SecurityException.class, () -> CourierCodView.project(
                resource, access, delivery, pending, this::recheck, v -> fail()));
    }

    @Test void revocationDuringSourceCheckBlocksAmountAndReceipt() {
        authorizedReceipt = receipt();
        assertThrows(SecurityException.class, () -> CourierCodView.project(resource, access, delivery,
                authorizedReceipt, () -> grants.remove(SitePermission.COD_COLLECTION_CONFIRM),
                v -> fail("Receipt exposed after confirmation authority expired")));
        grants.add(SitePermission.COD_COLLECTION_CONFIRM);
        assertThrows(SecurityException.class, () -> CourierCodView.project(resource, access, delivery,
                authorizedReceipt, this::recheck, v -> {
                    Result original = v.result();
                    grants.remove(SitePermission.COD_COLLECTION_CONFIRM);
                    return original;
                }));
        grants.add(SitePermission.COD_COLLECTION_CONFIRM);
        for (Result result : List.of(pending, authorizedReceipt)) {
            grants.add(SitePermission.COD_COLLECTION_READ);
            assertThrows(SecurityException.class, () -> CourierCodView.project(resource, access, delivery,
                    result, () -> grants.remove(SitePermission.COD_COLLECTION_READ), v -> fail()));
        }
    }

    @Test void failedProjectionCannotLeakALiveView() {
        var escaped = new AtomicReference<View>();
        assertThrows(IllegalArgumentException.class, () ->
                CourierCodView.project(resource, access, delivery, pending, this::recheck, v -> {
                    escaped.set(v);
                    throw new IllegalArgumentException();
                }));
        assertThrows(IllegalStateException.class, escaped.get()::result);
    }
}
