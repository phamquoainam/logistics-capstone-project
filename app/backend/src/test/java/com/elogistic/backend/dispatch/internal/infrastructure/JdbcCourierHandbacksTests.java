package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierHandbacks.Parcel;
import com.elogistic.backend.dispatch.api.CourierHandbacks.Selection;
import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.HandbackRequestReads.Item;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierHandbacks.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class JdbcCourierHandbacksTests {
    private final UUID site = randomUUID(), owner = randomUUID(), shipment = randomUUID();
    private final Access access = (resource, station, courier) -> {
        assertEquals(site, station);
        assertEquals(owner, courier);
    };

    private Revision ref(int n) { return new Revision(new UUID(0, n), 1); }

    private Optional<Selection> row(Revision ref) {
        return Optional.of(new Selection(site, 1, ref.id(), 1,
                List.of(new Parcel(randomUUID(), randomUUID(), 1))));
    }

    private Candidates source(int count) {
        return (auth, station, courier, after, limit, project) -> {
            auth.requireCurrent(this, station, courier);
            int offset = after.map(r -> (int) r.id().getLeastSignificantBits()).orElse(0);
            var refs = IntStream.rangeClosed(offset + 1, count).limit(limit).mapToObj(this::ref).toList();
            return project.apply(refs, count > limit + offset ? Optional.of(refs.getLast()) : Optional.empty());
        };
    }

    @Test void cursorNeverDisclosesAHiddenCandidateOrLosesTheNextVisibleOne() {
        var first = visible(source(35), access, site, owner, null,
                r -> r.id().getLeastSignificantBits() % 3 == 0 ? row(r) : Optional.empty());
        assertEquals(10, first.items().size());
        assertEquals(ref(30).id(), first.nextAfter());
        var last = visible(source(35), access, site, owner, first.nextAfter(),
                r -> r.id().getLeastSignificantBits() % 3 == 0 ? row(r) : Optional.empty());
        assertEquals(List.of(ref(33).id()), last.items().stream().map(Selection::requestId).toList());
        assertNull(last.nextAfter());
    }

    @Test void confirmedTailDoesNotExposeACursorOrPretendThereIsAnotherPage() {
        var result = visible(source(32), access, site, owner, null,
                r -> r.id().getLeastSignificantBits() <= 10 ? row(r) : Optional.empty());
        assertEquals(10, result.items().size());
        assertNull(result.nextAfter());
        assertTrue(visible(source(32), access, site, owner, null, r -> Optional.empty()).items().isEmpty());
    }

    @Test void sourceAbsenceOrFaultCannotBeAnEmptyInbox() {
        assertThrows(ScopeChanged.class, () -> visible((a,s,c,r,l,p) -> false, access, site, owner, null, this::row));
        assertThrows(IllegalStateException.class, () -> visible(source(2), access, site, owner, null, r -> {
            if (r.equals(ref(2))) throw new IllegalStateException();
            return row(r);
        }));
    }

    @Test void denyRepeatedProjectionAndNonAdvancingCursor() {
        assertThrows(ScopeChanged.class, () -> visible((a,s,c,r,l,p) -> {
            p.apply(List.of(), Optional.empty());
            return p.apply(List.of(), Optional.empty());
        }, access, site, owner, null, this::row));
        assertThrows(ScopeChanged.class, () -> visible((a,s,c,r,l,p) -> p.apply(List.of(ref(2)), r),
                access, site, owner, ref(2).id(), this::row));
    }

    @Test void rejectSubstitutedRequestOrStation() {
        assertThrows(ScopeChanged.class, () -> visible(source(1), access, site, owner, null, r -> row(ref(2))));
        assertThrows(ScopeChanged.class, () -> visible(source(1), access, site, owner, null, r ->
                Optional.of(new Selection(randomUUID(), 1, r.id(), 1, row(r).orElseThrow().parcels()))));
    }

    private Item item() {
        return new Item(new Release(new Binding(randomUUID(), shipment), new Revision(randomUUID(), 2),
                owner, randomUUID(), 3), new Revision(randomUUID(), 1), new Revision(randomUUID(), 3));
    }

    @Test void partialReorderedWrongParcelAndStaleAssignmentNeverMatchTheServerDesignation() {
        var d = new Designation(ref(1), new Revision(site, 4), shipment, owner, List.of(item(), item()));
        var original = selection(d);
        requireExact(original, d);
        var first = original.parcels().getFirst();
        var last = original.parcels().getLast();
        for (var invalid : List.of(List.of(first), List.of(last, first),
                List.of(new Parcel(randomUUID(), first.assignmentId(), 2), last),
                List.of(new Parcel(first.parcelId(), randomUUID(), 2), last),
                List.of(new Parcel(first.parcelId(), first.assignmentId(), 1), last))) {
            var error = assertThrows(DeliveryAssignments.Failure.class,
                    () -> requireExact(new Selection(site, 4, ref(1).id(), 1, invalid), d));
            assertEquals(DeliveryAssignments.Code.PRECONDITION_STALE, error.code());
        }
        assertThrows(DeliveryAssignments.Failure.class,
                () -> requireExact(new Selection(site, 3, ref(1).id(), 1, original.parcels()), d));
    }
}
