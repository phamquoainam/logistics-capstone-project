package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.DeliveryAssignments.Item;
import com.elogistic.backend.dispatch.api.LinehaulReroutes.HolderKind;
import com.elogistic.backend.dispatch.api.StationHandbackReads.*;
import com.elogistic.backend.dispatch.internal.application.ReturnHandoverReview.Possession;
import com.elogistic.backend.dispatch.internal.application.StationReceiptReview.Observation;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class StationReceiptReviewTests {
    private final UUID shipment = randomUUID();
    private final Revision station = new Revision(randomUUID(), 2);
    private final Revision action = new Revision(randomUUID(), 3);
    private final Received one = receipt(new Binding(randomUUID(), shipment));
    private final Received two = receipt(new Binding(randomUUID(), shipment));
    private final Selection selection = new Selection(action, shipment, List.of(expected(one), expected(two)));

    private Received receipt(Binding parcel) {
        return new Received(parcel, new Revision(randomUUID(), 1), randomUUID(), station, randomUUID(), 4, Instant.now());
    }
    private static Expected expected(Received row) { return new Expected(row.parcel().parcelId(), row.designation()); }
    private static Observation held(Received row) {
        return new Observation(row, new Possession(new Item(row.parcel(), row.custodyVersion()), HolderKind.SITE,
                row.station().id(), row.movementId()));
    }

    @Test void exactSelectionAllowsOneOrSeveralCommittedReceipts() {
        var result = StationReceiptReview.match(selection, List.of(held(two), held(one)));
        assertEquals(selection.parcels(), result.stream().map(StationReceiptReviewTests::expected).toList());
        assertThrows(UnsupportedOperationException.class, result::clear);
        var same = new Received(two.parcel(), one.designation(), one.receiptId(), station,
                one.movementId(), 5, one.confirmedAt());
        var pair = new Selection(action, shipment, List.of(expected(one), expected(same)));
        assertEquals(2, StationReceiptReview.match(pair, List.of(held(one), held(same))).size());
        assertFalse(result.toString().contains(shipment.toString()));
    }

    @Test void missingDuplicateOrDifferentDesignationFailsClosed() {
        assertThrows(IllegalArgumentException.class, () -> new Selection(action, shipment, List.of()));
        assertThrows(IllegalArgumentException.class, () ->
                new Selection(action, shipment, List.of(expected(one), expected(one))));
        assertThrows(IllegalStateException.class, () -> StationReceiptReview.match(selection, null));
        var changed = new Received(one.parcel(), new Revision(one.designation().id(), 2), one.receiptId(),
                station, one.movementId(), 4, one.confirmedAt());
        for (var rows : List.of(List.of(held(two)), List.of(held(one), held(one)),
                List.of(held(one), held(two), held(two)), List.of(held(changed), held(two)),
                List.of(held(receipt(one.parcel())), held(two)),
                List.of(held(receipt(new Binding(one.parcel().parcelId(), randomUUID()))), held(two)),
                List.of(new Observation(null, held(one).current()), held(two)))) {
            assertThrows(IllegalStateException.class, () -> StationReceiptReview.match(selection, rows));
        }
    }

    @Test void historicalReceiptCannotOverrideChangedOrUnavailableCustody() {
        var item = held(one).current().parcel();
        var movement = one.movementId();
        var site = station.id();
        for (var stale : java.util.Arrays.asList(null,
                new Possession(item, HolderKind.COURIER, randomUUID(), movement),
                new Possession(item, HolderKind.SITE, randomUUID(), movement),
                new Possession(item, HolderKind.SITE, site, randomUUID()),
                new Possession(new Item(one.parcel(), 5), HolderKind.SITE, site, movement),
                new Possession(new Item(two.parcel(), 4), HolderKind.SITE, site, movement))) {
            assertThrows(IllegalStateException.class, () -> StationReceiptReview.match(selection,
                    List.of(new Observation(one, stale), held(two))));
        }
    }

    @Test void contradictoryReceiptMovementOrDesignationIsRejected() {
        for (var invalid : List.of(
                new Received(two.parcel(), two.designation(), one.receiptId(), station, two.movementId(), 4, two.confirmedAt()),
                new Received(two.parcel(), two.designation(), two.receiptId(), station, one.movementId(), 4, two.confirmedAt()),
                new Received(two.parcel(), one.designation(), two.receiptId(), station, two.movementId(), 4, two.confirmedAt()),
                new Received(two.parcel(), one.designation(), one.receiptId(), station, one.movementId(), 4,
                        one.confirmedAt().plusSeconds(1)))) {
            var requested = new Selection(action, shipment, List.of(expected(one), expected(invalid)));
            assertThrows(IllegalStateException.class, () ->
                    StationReceiptReview.match(requested, List.of(held(one), held(invalid))));
        }
    }
}
