package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.DeliveryAssignments.Item;
import com.elogistic.backend.dispatch.api.LinehaulReroutes.HolderKind;
import com.elogistic.backend.dispatch.internal.application.ReturnHandoverReview.*;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads.UnavailableReason;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads;
import com.elogistic.backend.orders.api.ReturnHandoverReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.application.ReturnHandoverReview.Clearance.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class ReturnHandoverReviewTests implements Evidence, ReturnHandoverReads {
    private final Object tx = new Object();
    private final Revision authorization = new Revision(randomUUID(), 2);
    private final UUID account = randomUUID(), shipment = randomUUID(), station = randomUUID();
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final Origin original = new DropOff(new Revision(station, 1));
    private final Business company = new Business(randomUUID(), randomUUID());
    private final Possession first = possession(a), second = possession(b);
    private final List<Observation> scanned = List.of(observe(second), observe(first));
    private Current approved = decision(company, original);
    private Result result = approved;
    private Physical actual = physical(approved, original, scanned);
    private boolean admitted = true, membership = true, active = true, changed, revokedAfterCheck;
    private int reads, locks, rechecks;

    private Current decision(Sender sender, Origin origin) {
        var booking = new Booking(new Revision(randomUUID(), 2), randomUUID(), shipment, sender, origin);
        return new Current(new Decision(authorization, booking, List.of(a, b)), new Recipient(account, sender));
    }

    private Possession possession(Binding binding) {
        return new Possession(new Item(binding, 3), HolderKind.SITE, station, randomUUID());
    }

    private static Observation observe(Possession held) {
        return new Observation(held, held, CLEAR, CLEAR, CLEAR);
    }

    private static Physical physical(Current current, Origin point, List<Observation> parcels) {
        return new Physical(current.decision(), point, current.recipient(), true, parcels);
    }

    @Override public void requireCurrent(Object resource, Revision reference) {
        assertSame(tx, resource);
        assertEquals(authorization, reference);
        if (!admitted) throw new SecurityException();
    }

    @Override public void requireHandover(Object resource, Current current) {
        assertSame(tx, resource);
        if (!active || !membership) throw new SecurityException();
    }

    @Override public Physical lock(Object resource, Revision reference) {
        requireCurrent(resource, reference);
        locks++;
        return actual;
    }

    @Override public void requireUnchanged(Object resource, Physical locked) {
        assertSame(tx, resource);
        assertSame(actual, locked);
        rechecks++;
        if (changed) throw new IllegalStateException();
        if (revokedAfterCheck) admitted = false;
    }

    @Override public <T> T read(Access access, Revision reference, Function<View, T> projection) {
        assertSame(this, access);
        assertEquals(authorization, reference);
        reads++;
        return projection.apply(new View() {
            public Result result() { return result; }
            public void requireCurrent(Object resource) { access.requireCurrent(resource, reference); }
            public void requireExact(Object resource, Origin point, UUID verifiedRecipient, List<Binding> parcels) {
                requireCurrent(resource);
                if (!approved.decision().booking().origin().equals(point) || !account.equals(verifiedRecipient)
                        || !approved.decision().equals(new Decision(reference, approved.decision().booking(), parcels)))
                    throw new SecurityException();
            }
        });
    }

    private void verify() { ReturnHandoverReview.verify(tx, authorization, this, this); }

    @Test void checksBothOriginsAndUnorderedFullSetsWithinOneObservation() {
        verify();
        var pickup = new Pickup(new Revision(randomUUID(), 3));
        approved = decision(new Personal(account), pickup);
        result = approved;
        actual = physical(approved, pickup, scanned);
        verify();
        assertEquals(2, locks);
        assertEquals(2, rechecks);
        assertFalse(actual.toString().contains(account.toString()));
        assertFalse(scanned.toString().contains(station.toString()));
    }

    @Test void rejectsUnauthorizedLookupAndUnavailableOrSupersededDecisionsBeforeLock() {
        admitted = false;
        assertThrows(SecurityException.class, this::verify);
        assertEquals(0, reads);
        admitted = true;
        result = new Unavailable(UnavailableReason.SOURCE_INCOMPLETE);
        assertThrows(IllegalStateException.class, this::verify);
        result = new Current(new Decision(new Revision(authorization.id(), 3),
                approved.decision().booking(), List.of(a, b)), approved.recipient());
        assertThrows(IllegalStateException.class, this::verify);
        assertEquals(0, locks);
    }

    @Test void requiresActivePointAndRecipientRightsAtTheExactFacility() {
        membership = false;
        assertThrows(SecurityException.class, this::verify);
        membership = true;
        active = false;
        assertThrows(SecurityException.class, this::verify);
        assertEquals(0, locks);
        active = true;
        for (var other : List.of(new Recipient(randomUUID(), company),
                new Recipient(account, new Business(company.organizationId(), randomUUID())),
                new Recipient(account, new Business(randomUUID(), company.facilityId())))) {
            actual = new Physical(approved.decision(), original, other, true, scanned);
            assertThrows(SecurityException.class, this::verify);
        }
    }

    @Test void rejectsReplacementBookingChangedOriginAndUnverifiedNonCod() {
        actual = physical(decision(company, original), original, scanned);
        assertThrows(SecurityException.class, this::verify);
        actual = physical(approved, new DropOff(new Revision(station, 2)), scanned);
        assertThrows(SecurityException.class, this::verify);
        actual = physical(approved, new Pickup(new Revision(station, 1)), scanned);
        assertThrows(SecurityException.class, this::verify);
        actual = new Physical(approved.decision(), original, approved.recipient(), false, scanned);
        assertThrows(IllegalStateException.class, this::verify);
    }

    @Test void neverCompletesAnIncompleteDuplicatedOrForeignSet() {
        actual = physical(approved, original, List.of(observe(first)));
        assertThrows(SecurityException.class, this::verify);
        actual = physical(approved, original, List.of(observe(first), observe(first)));
        assertThrows(IllegalArgumentException.class, this::verify);
        actual = physical(approved, original, List.of(observe(first), observe(possession(new Binding(randomUUID(), shipment)))));
        assertThrows(SecurityException.class, this::verify);
        actual = physical(approved, original, List.of(observe(first), observe(possession(new Binding(b.parcelId(), randomUUID())))));
        assertThrows(IllegalArgumentException.class, this::verify);
        assertEquals(0, rechecks);
    }

    @Test void comparesEveryCustodyVersionHolderAndMovementWithIndependentEvidence() {
        for (var other : List.of(
                new Possession(new Item(a, 4), first.kind(), station, first.movementId()),
                new Possession(first.parcel(), HolderKind.COURIER, station, first.movementId()),
                new Possession(first.parcel(), first.kind(), randomUUID(), first.movementId()),
                new Possession(first.parcel(), first.kind(), station, randomUUID()), second)) {
            actual = physical(approved, original, List.of(observe(second), new Observation(first, other, CLEAR, CLEAR, CLEAR)));
            assertThrows(IllegalStateException.class, this::verify);
        }
        // Both observations agree, but one parcel is still held at another site.
        var elsewhere = new Possession(first.parcel(), HolderKind.SITE, randomUUID(), first.movementId());
        actual = physical(approved, original, List.of(observe(second), observe(elsewhere)));
        assertThrows(IllegalStateException.class, this::verify);
        assertEquals(0, rechecks);
        assertThrows(IllegalArgumentException.class, () -> new Possession(first.parcel(), first.kind(), station, new UUID(0, 0)));
    }

    @Test void anyBlockedOrUnknownHoldRestrictionOrDisputeStopsTheSet() {
        for (var state : List.of(BLOCKED, UNAVAILABLE)) {
            for (var blocked : List.of(new Observation(first, first, state, CLEAR, CLEAR),
                    new Observation(first, first, CLEAR, state, CLEAR),
                    new Observation(first, first, CLEAR, CLEAR, state))) {
                actual = physical(approved, original, List.of(observe(second), blocked));
                assertThrows(IllegalStateException.class, this::verify);
            }
        }
        assertEquals(0, rechecks);
    }

    @Test void detectsPhysicalChangesAndLossOfAccessAfterExactComparison() {
        changed = true;
        assertThrows(IllegalStateException.class, this::verify);
        changed = false;
        revokedAfterCheck = true;
        assertThrows(SecurityException.class, this::verify);
        assertEquals(2, rechecks);
    }

    @Test void cannotSubstituteAResultForThePhysicalComparison() {
        var skipped = new ReturnHandoverReads() {
            @Override @SuppressWarnings("unchecked")
            public <T> T read(Access access, Revision reference, Function<View, T> projection) {
                return (T) Boolean.TRUE;
            }
        };
        assertThrows(IllegalStateException.class, () -> ReturnHandoverReview.verify(tx, authorization, this, skipped));
        assertEquals(0, locks);
    }

    @Test void duplicateAndExpiredProjectionsCannotReacquirePhysicalEvidence() {
        var twice = new ReturnHandoverReads() {
            Runnable escaped;
            @Override public <T> T read(Access access, Revision reference, Function<View, T> projection) {
                return ReturnHandoverReviewTests.this.read(access, reference, view -> {
                    var first = projection.apply(view);
                    escaped = () -> projection.apply(view);
                    assertThrows(IllegalStateException.class, escaped::run);
                    return first;
                });
            }
        };
        assertThrows(IllegalStateException.class, () -> ReturnHandoverReview.verify(tx, authorization, this, twice));
        assertThrows(IllegalStateException.class, twice.escaped::run);
        assertEquals(1, locks);
    }

    @Test void workerCannotOpenAComparisonForTheCallingTransaction() {
        var foreign = new ReturnHandoverReads() {
            @Override public <T> T read(Access access, Revision reference, Function<View, T> projection) {
                return java.util.concurrent.CompletableFuture
                        .supplyAsync(() -> ReturnHandoverReviewTests.this.read(access, reference, projection), Thread::startVirtualThread).join();
            }
        };
        var failure = assertThrows(java.util.concurrent.CompletionException.class,
                () -> ReturnHandoverReview.verify(tx, authorization, this, foreign));
        assertInstanceOf(IllegalStateException.class, failure.getCause());
        assertEquals(0, locks);
    }

    @Test void losingMembershipBeforeOrdersReturnsInvalidatesAnExactMatch() {
        var withdrawn = new ReturnHandoverReads() {
            @Override public <T> T read(Access access, Revision reference, Function<View, T> projection) {
                var matched = ReturnHandoverReviewTests.this.read(access, reference, projection);
                membership = false;
                return matched;
            }
        };
        assertThrows(SecurityException.class, () -> ReturnHandoverReview.verify(tx, authorization, this, withdrawn));
        assertEquals(1, locks);
    }
}
