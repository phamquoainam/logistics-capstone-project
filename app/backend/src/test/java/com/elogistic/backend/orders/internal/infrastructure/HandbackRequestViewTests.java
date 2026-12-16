package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.HandbackRequestReads.View;
import com.elogistic.backend.orders.api.HandbackRequestReads.Access;
import com.elogistic.backend.orders.api.HandbackRequestReads.Unavailable;
import com.elogistic.backend.orders.api.HandbackRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class HandbackRequestViewTests {
    private final Object resource = new Object();
    private final Revision request = revision();
    private final Binding parcel = new Binding(randomUUID(), randomUUID());
    private final String label = PilotLabelRenderer.barcode(parcel.parcelId());
    private final Current current = current();
    private boolean stale, revoked;
    private static Revision revision() { return new Revision(randomUUID(), 1); }

    private Current current() {
        var release = new Release(parcel, revision(), randomUUID(), randomUUID(), 2);
        var history = new Source(revision(), new DeliveryRestrictionReads.Policy("CUR-07", "2026-12-15"), 2);
        var failure = new Failed(release, history, 1, revision(), new NoDecision());
        var proof = new AttemptEvidence(failure, Reason.REFUSED,
                VerifiedContact.verify(ContactOutcome.RECIPIENT_REFUSED, SiteVerification.NOT_VERIFIED),
                true, Instant.EPOCH);
        var designated = new Designation(request, revision(), parcel.shipmentId(), release.courierId(),
                List.of(new Item(release, failure.attempt(), history.history())));
        return new Current(designated, Map.of(parcel, proof));
    }

    private class Read implements Access {
        public void requireCurrent(Object holder, Revision ref) {
            assertSame(resource, holder);
            assertEquals(request, ref);
        }
        public void requireDesignation(Object holder, Designation designation) {
            assertSame(resource, holder);
            assertSame(current.designation(), designation);
        }
    }
    private final Access station = new Read() {
        @Override public void requireStationScan(Object holder, Designation designation) {
            requireDesignation(holder, designation);
            if (revoked) throw new SecurityException();
        }
    };

    private void checkSource() { if (stale) throw new IllegalStateException(); }

    @Test void onlyExactDesignatedLabelOrRecordedDigestMatches() throws Exception {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(label.getBytes(StandardCharsets.UTF_8)));
        HandbackRequestView.project(resource, station, request, current, this::checkSource, view -> {
            view.requireStationScan(resource, parcel, label);
            view.requireRecordedStationScan(resource, parcel, digest);
            assertThrows(IllegalArgumentException.class, () -> view.requireStationScan(resource, parcel, digest));
            assertThrows(IllegalArgumentException.class, () -> view.requireRecordedStationScan(resource, parcel, label));
            assertThrows(IllegalArgumentException.class, () -> view.requireStationScan(resource, parcel, label+" "));
            for (var other : List.of(new Binding(randomUUID(), parcel.shipmentId()),
                    new Binding(parcel.parcelId(), randomUUID()))) {
                assertThrows(IllegalArgumentException.class, () -> view.requireStationScan(resource, other,
                        PilotLabelRenderer.barcode(other.parcelId())));
                assertThrows(IllegalArgumentException.class, () -> view.requireRecordedStationScan(resource, other, digest));
            }
            return null;
        });
    }

    @Test void readAccessMissingEvidenceAndStaleRequestNeverPermitScan() {
        assertThrows(SecurityException.class, () -> HandbackRequestView.project(resource, new Read(),
                request, current, this::checkSource, view -> {
                    view.requireStationScan(resource, parcel, label);
                    return null;
                }));
        assertThrows(IllegalStateException.class, () -> HandbackRequestView.project(resource, station,
                revision(), current, this::checkSource, View::result));
        var absent = new Unavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_INCOMPLETE);
        assertThrows(IllegalStateException.class, () -> HandbackRequestView.project(resource, station,
                request, absent, this::checkSource, view -> {
                    view.requireStationScan(resource, parcel, label);
                    return null;
                }));
    }

    @Test void checksThreadTransactionLifetimeAndRevocation() {
        assertThrows(SecurityException.class, () -> HandbackRequestView.project(resource, station,
                request, current, this::checkSource, view -> {
                    view.requireStationScan(resource, parcel, label);
                    revoked = true;
                    return null;
                }));
        revoked = false;
        var escaped = new AtomicReference<View>();
        assertThrows(IllegalStateException.class, () -> HandbackRequestView.project(resource, station,
                request, current, this::checkSource, view -> {
                    escaped.set(view);
                    assertThrows(IllegalStateException.class, () -> view.requireStationScan(new Object(), parcel, label));
                    CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class,
                            () -> view.requireStationScan(resource, parcel, label))).join();
                    revoked = true;
                    assertThrows(SecurityException.class, () -> view.requireStationScan(resource, parcel, label));
                    stale = true;
                    return null;
                }));
        stale = revoked = false;
        assertThrows(IllegalStateException.class, () -> escaped.get().requireStationScan(resource, parcel, label));
    }
}
