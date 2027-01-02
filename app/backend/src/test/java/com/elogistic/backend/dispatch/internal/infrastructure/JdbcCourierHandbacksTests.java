package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierHandbacks.Parcel;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.HandbackRequestReads.ExpiredSuccessor;
import java.time.Instant;
import java.util.Set;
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
    @Test void handbackReceiptAcceptsExactlyOnePositiveProofAcrossVersions() {
        var json=tools.jackson.databind.json.JsonMapper.builder().build();
        var row=json.createObjectNode().put("state","RECORDED").put("result",1).put("stored",1);
        assertFalse(JdbcCourierHandbackEvidence.verifiedTerms(row));
        assertTrue(JdbcCourierHandbackEvidence.verifiedTerms(row.put("verifiedNonCod",true)));
        assertFalse(JdbcCourierHandbackEvidence.verifiedTerms(row.put("verifiedHandbackTerms",true)));
        row.remove("verifiedNonCod");
        assertTrue(JdbcCourierHandbackEvidence.verifiedTerms(row));
        assertFalse(JdbcCourierHandbackEvidence.verifiedTerms(row.put("verifiedHandbackTerms",false)));
        assertFalse(JdbcCourierHandbackEvidence.verifiedTerms(row.put("verifiedHandbackTerms","true")));
    }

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

    @Test void expiredReleaseUsesOnlyTwelveOriginalFieldsAndRejectsAnotherAssignmentOrStation() {
        var now = Instant.parse("2026-12-19T00:00:00Z");
        var parcel = new Binding(randomUUID(), shipment);
        var movement = randomUUID();
        var first = new Release(parcel, ref(1), owner, movement, 5);
        var next = new Release(parcel, ref(2), owner, movement, 5);
        var v2 = new Revision(randomUUID(), 2);
        var v3 = new Revision(v2.id(), 3);
        var approval = new Revision(randomUUID(), 3);
        var item = new Item(next, ref(3), v3);
        var expired = new ExpiredSuccessor(new Item(first, ref(3), v2), approval, item);
        var selected = new Designation(ref(4), new Revision(site, 2), shipment, owner, List.of(item));
        var decision = new FailedDeliveryReads.Decision(approval, ref(3), FailedDeliveryReads.Kind.REATTEMPT_APPROVED);
        var failure = new FailedDeliveryReads.Failed(first,
                new FailedDeliveryReads.Source(v3, DeliveryReattemptLink.POLICY, 2), 1, ref(3), decision);
        var reason = FailedDeliveryReads.Reason.RECIPIENT_RESCHEDULED;
        var evidence = new FailedDeliveryReads.AttemptEvidence(failure, reason,
                FailedDeliveryReads.VerifiedContact.verify(FailedDeliveryReads.ContactOutcome.RECIPIENT_REQUESTED_RESCHEDULE,
                        FailedDeliveryReads.SiteVerification.NOT_VERIFIED), true, now.minusSeconds(86400));
        var link = new DeliveryReattemptLink(new ActiveAssignment(ref(2).id(), owner, site, 1),
                now.minusSeconds(1800), randomUUID(), evidence);
        var facts = JdbcCourierHandbackEvidence.expiredReleaseFacts(selected, link, expired, now);
        assertEquals(Set.of("parcel", "original", "version", "releaseKey", "firstAttempt", "approval",
                "revision", "firstReason", "firstAt", "assignedAt", "successor", "successorVersion"), facts.propertyNames());
        assertEquals(parcel.parcelId().toString(), facts.get("parcel").asString());
        assertEquals(ref(1).id().toString(), facts.get("original").asString());
        assertEquals(1, facts.get("version").asLong());
        assertEquals(link.originalOpsConfirmationKey().toString(), facts.get("releaseKey").asString());
        assertEquals(ref(3).id().toString(), facts.get("firstAttempt").asString());
        assertEquals(approval.id().toString(), facts.get("approval").asString());
        assertEquals(3, facts.get("revision").asLong());
        assertEquals(reason.name(), facts.get("firstReason").asString());
        assertEquals(evidence.failedAt().toString(), facts.get("firstAt").asString());
        assertEquals(link.assignedAt().toString(), facts.get("assignedAt").asString());
        assertEquals(ref(2).id().toString(), facts.get("successor").asString());
        assertEquals(1, facts.get("successorVersion").asLong());
        assertEquals(ref(2).id(), selection(selected).parcels().getFirst().assignmentId());
        for (var other : List.of(new ActiveAssignment(randomUUID(), owner, site, 1),
                new ActiveAssignment(ref(2).id(), owner, randomUUID(), 1))) {
            var wrong = new DeliveryReattemptLink(other, link.assignedAt(), link.originalOpsConfirmationKey(), evidence);
            assertThrows(IllegalStateException.class,
                    () -> JdbcCourierHandbackEvidence.expiredReleaseFacts(selected, wrong, expired, now));
        }
        var wrongApproval = new ExpiredSuccessor(expired.original(), new Revision(randomUUID(), 3), item);
        assertThrows(IllegalStateException.class,
                () -> JdbcCourierHandbackEvidence.expiredReleaseFacts(selected, link, wrongApproval, now));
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
