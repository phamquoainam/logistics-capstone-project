package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.internal.domain.CodReconciliationDay.EvidenceTime;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Collection;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Count;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Line;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Submission;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.Obligation;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.Observation;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.Totals;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Checks;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Restriction;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Result;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Review;
import java.time.LocalDate;
import java.time.ZoneId;
import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationAccess.Action;
import com.elogistic.backend.finance.api.CodReconciliationAccess.Assignment;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.finance.internal.domain.CodRemittanceReport.summarize;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CodRemittanceReportTests {
    private final UUID reviewer = randomUUID();
    private final Review orgReview = new Review(randomUUID(),reviewer);
    private final Review itemReview = new Review(randomUUID(),reviewer);
    private final CodReconciliationDay day = new CodReconciliationDay(LocalDate.of(2026, 12, 18),
            ZoneId.of("Asia/Ho_Chi_Minh"));
    private final UUID org = randomUUID(), courier = randomUUID(), request = randomUUID(), receipt = randomUUID();
    private final EvidenceTime now = new EvidenceTime(day.start(), day.start());
    private final EvidenceTime late = new EvidenceTime(day.start(), day.cutoff());
    private final Obligation a = due(), b = due(), c = due();

    private Obligation due() {
        return new Obligation(org, randomUUID(), randomUUID(), 100, now);
    }

    private Collection cash(Obligation source, UUID collection) {
        return new Collection(org, source.shipment(), source.id(), collection, courier, 100, now);
    }

    private Observation counted(Obligation source, UUID id, UUID remittance, UUID proof,
                                long amount, Optional<UUID> discrepancy, EvidenceTime time) {
        var submission = new Submission(remittance, id, courier, 100, 100, now);
        var count = new Count(proof, remittance, id, amount, Math.min(amount, 100), discrepancy, time);
        return new Observation(source.id(), Optional.of(new Line(cash(source, id),
                Optional.of(submission), Optional.of(count))));
    }

    private Observation exact(Obligation source) {
        return counted(source, randomUUID(), request, receipt, 100, Optional.empty(), now);
    }

    private final Object tx = new Object();
    private final UUID actor = randomUUID(), cashier = randomUUID();
    private final Assignment closing = new Assignment(actor, randomUUID(), 2, org, Action.CLOSE);

    private final class Issuer implements CodReconciliationAccess {
        Assignment current = closing;
        List<UUID> verified;
        boolean revoked, alias, late;
        public Assignment requireCurrent(Object resource, UUID organization) {
            if (tx != resource || !org.equals(organization) || revoked) throw new SecurityException();
            return current;
        }
        public void requireDistinct(Object resource, UUID organization, List<UUID> participants) {
            requireCurrent(resource, organization);
            if (alias) throw new SecurityException();
            verified = participants;
            if (late) revoked = true;
        }
    }

    private final UUID parcel = randomUUID(), otherParcel = randomUUID();

    private Checks proof(Obligation obligation, Restriction restriction, Map<UUID,EvidenceTime> pods) {
        return new Checks(obligation, java.util.Set.of(parcel, otherParcel), pods, Optional.of(now), restriction, now, orgReview, itemReview);
    }

    private ReconciliationSnapshot.Snapshot snapshot(Checks proof) {
        return ReconciliationSnapshot.closeView(tx, new Issuer(), closing, day, List.of(a), List.of(exact(a)),
                Map.of(receipt, cashier), List.of(proof));
    }

    @Test void matchNeedsExactParcelDeliveryAndNoCurrentBlocksEvenWithCountedCash() {
        var complete = Map.of(parcel, now, otherParcel, now);
        var matched = snapshot(proof(a, Restriction.CLEAR, complete));
        assertEquals(100, matched.matchedVnd());
        assertEquals(Result.MATCHED, matched.entries().getFirst().result());
        assertThrows(UnsupportedOperationException.class, matched.entries()::clear);
        for (var block : List.of(Restriction.RESTRICTED, Restriction.FINANCIAL_HOLD, Restriction.DISPUTE)) {
            var excluded = snapshot(proof(a, block, complete));
            assertEquals(0, excluded.matchedVnd());
            assertEquals(block.name(), excluded.entries().getFirst().result().name());
        }
        assertEquals(Result.POD_PENDING, snapshot(proof(a, Restriction.CLEAR, Map.of(parcel, now)))
                .entries().getFirst().result());
        assertEquals(Result.DELIVERY_PENDING, snapshot(new Checks(a, complete.keySet(), complete,
                Optional.empty(), Restriction.CLEAR, now, orgReview, itemReview)).entries().getFirst().result());
        assertThrows(IllegalArgumentException.class, () -> snapshot(proof(b, Restriction.CLEAR, complete)));
        assertThrows(IllegalArgumentException.class, () -> proof(a, Restriction.CLEAR, Map.of(randomUUID(), now)));
        assertThrows(IllegalArgumentException.class, () -> ReconciliationSnapshot.closeView(tx, new Issuer(),
                closing, day, List.of(a), List.of(exact(a)), Map.of(receipt, cashier), List.of()));
    }

    @Test void midnightEvidenceAndLateClearanceCannotRetroactivelyMatch() {
        var pods = Map.of(parcel, now, otherParcel, late);
        var proof = proof(a, Restriction.CLEAR, pods);
        assertEquals(Result.AFTER_CUTOFF, snapshot(proof).entries().getFirst().result());
        assertEquals(Result.AFTER_CUTOFF, snapshot(new Checks(a, pods.keySet(), Map.of(parcel, now, otherParcel, now),
                Optional.of(now), Restriction.CLEAR, late, orgReview, itemReview)).entries().getFirst().result());
        var next = new CodReconciliationDay(day.date().plusDays(1), day.zone());
        var tomorrow = ReconciliationSnapshot.closeView(tx, new Issuer(), closing, next,
                List.of(a), List.of(exact(a)), Map.of(receipt, cashier), List.of(proof));
        assertEquals(100, tomorrow.matchedVnd());
    }

    @Test void pendingAndDiscrepantRowsSurviveAlongsideAnIndependentMatch() {
        var second = randomUUID();
        var third = randomUUID();
        var shortLine = counted(b, randomUUID(), request, receipt, 90, Optional.of(randomUUID()), now);
        var view = ReconciliationSnapshot.closeView(tx, new Issuer(), closing, day, List.of(b,c,a),
                List.of(exact(a), new Observation(c.id(), Optional.empty()), shortLine), Map.of(receipt, cashier),
                List.of(proof(a, Restriction.CLEAR, Map.of(parcel, now, otherParcel, now)),
                        new Checks(b, java.util.Set.of(second), Map.of(second, now), Optional.of(now), Restriction.CLEAR, now, orgReview, itemReview),
                        new Checks(c, java.util.Set.of(third), Map.of(third, now), Optional.of(now), Restriction.CLEAR, now, orgReview, itemReview)));
        assertEquals(100, view.matchedVnd());
        assertEquals(List.of(a.id(),b.id(),c.id()).stream().sorted().toList(),
                view.entries().stream().map(entry -> entry.obligation().id()).toList());
        var pending = view.entries().stream().filter(entry -> entry.obligation().equals(c)).findFirst().orElseThrow();
        assertEquals(Result.COLLECTION_PENDING, pending.result());
        assertTrue(pending.cash().isEmpty());
        assertTrue(view.entries().stream().anyMatch(entry -> entry.obligation().equals(b)
                && entry.result() == Result.DISCREPANCY));
    }

    @Test void snapshotBindsReceiptAndAssignmentEvenWhenMoneyIsUnchanged() {
        var first = exact(a);
        var second = exact(b);
        var proofA = proof(a, Restriction.CLEAR, Map.of(parcel, now, otherParcel, now));
        var p = randomUUID();
        var proofB = new Checks(b, java.util.Set.of(p), Map.of(p, now), Optional.of(now), Restriction.CLEAR, now, orgReview, itemReview);
        var value = ReconciliationSnapshot.closeView(tx, new Issuer(), closing, day, List.of(a,b),
                List.of(first,second), Map.of(receipt,cashier), List.of(proofA,proofB));
        assertEquals(64, value.digest().length());
        assertEquals(value, ReconciliationSnapshot.closeView(tx, new Issuer(), closing, day, List.of(b,a),
                List.of(second,first), Map.of(receipt,cashier), List.of(proofB,proofA)));
        var changed = ReconciliationSnapshot.closeView(tx, new Issuer(), closing, day, List.of(a,b),
                List.of(first,second), Map.of(receipt,randomUUID()), List.of(proofA,proofB));
        assertEquals(value.matchedVnd(), changed.matchedVnd());
        assertNotEquals(value.digest(), changed.digest());
        assertNotEquals(value.evidence(), changed.evidence());
        var issuer = new Issuer();
        issuer.current = new Assignment(actor, closing.assignmentId(), closing.version()+1, org, Action.CLOSE);
        var renewed = ReconciliationSnapshot.closeView(tx, issuer, issuer.current, day, List.of(a,b),
                List.of(first,second), Map.of(receipt,cashier), List.of(proofA,proofB));
        assertEquals(value.evidence(), renewed.evidence());
        assertNotEquals(value.digest(), renewed.digest());
    }

    @Test void closeChecksEveryParticipantOnceIncludingDiscrepancies() {
        var issuer = new Issuer();
        var shortItem = counted(b, randomUUID(), request, receipt, 80, Optional.of(randomUUID()), now);
        var report = CodRemittanceReport.checkClosingActors(tx, issuer, closing, day,
                List.of(a,b,c), List.of(exact(a), shortItem, new Observation(c.id(), Optional.empty())),
                Map.of(receipt, cashier), java.util.Set.of());
        assertEquals(1, report.discrepancies());
        assertEquals(1, report.awaitingCollection());
        assertEquals(List.of(cashier, courier).stream().sorted().toList(), issuer.verified);
        assertThrows(UnsupportedOperationException.class, issuer.verified::clear);
        assertFalse(closing.toString().contains(actor.toString()));
    }

    @Test void closeRejectsMissingSubstitutedOrSelfCountedReceipt() {
        var rows = List.of(exact(a));
        for (var wrong : List.of(Map.<UUID,UUID>of(), Map.of(receipt,courier),
                Map.of(randomUUID(),cashier), Map.of(receipt,cashier,randomUUID(),randomUUID()))) {
            assertThrows(IllegalArgumentException.class, () -> CodRemittanceReport.checkClosingActors(
                    tx,new Issuer(),closing,day,List.of(a),rows,wrong,java.util.Set.of()));
        }
        assertThrows(SecurityException.class, () -> CodRemittanceReport.checkClosingActors(
                tx,new Issuer(),closing,day,List.of(a),rows,Map.of(receipt,actor),java.util.Set.of()));
    }

    @Test void readOnlyStaleRevokedForeignOrAliasedCloserCannotClose() {
        var issuer = new Issuer();
        Runnable check = () -> CodRemittanceReport.checkClosingActors(tx,issuer,closing,day,
                List.of(a),List.of(exact(a)),Map.of(receipt,cashier),java.util.Set.of());
        issuer.current = new Assignment(actor,closing.assignmentId(),2,org,Action.READ);
        assertThrows(SecurityException.class, check::run);
        assertThrows(SecurityException.class, () -> CodRemittanceReport.checkClosingActors(
                tx,issuer,issuer.current,day,List.of(),List.of(),Map.of(),java.util.Set.of()));
        issuer.current = new Assignment(actor,closing.assignmentId(),3,org,Action.CLOSE);
        assertThrows(SecurityException.class, check::run);
        issuer.current = closing;
        issuer.alias = true;
        assertThrows(SecurityException.class, check::run);
        issuer.alias = false;
        issuer.late = true;
        assertThrows(SecurityException.class, check::run);
        assertThrows(SecurityException.class, check::run);
        issuer.revoked = false;
        assertThrows(SecurityException.class, () -> CodRemittanceReport.checkClosingActors(
                new Object(),issuer,closing,day,List.of(),List.of(),Map.of(),java.util.Set.of()));
    }

    @Test
    void oppositeDifferencesStayVisibleAlongsideAnIndependentMatchedLine() {
        var shortItem = counted(a, randomUUID(), request, receipt, 80, Optional.of(randomUUID()), now);
        var excess = counted(b, randomUUID(), request, receipt, 120, Optional.of(randomUUID()), now);
        var rows = List.of(excess, exact(c), shortItem);
        var report = summarize(day, org, List.of(a, b, c), rows);
        assertEquals(new Totals(300, 300, 300, 280, 20, 20, 0, 0, 0, 2, 1), report);
        assertEquals(report, summarize(day, org, List.of(c, a, b), rows));
        assertFalse(report.toString().contains("280"));
    }

    @Test
    void separatesConfirmedAbsenceUnsubmittedCashAndLateCountWithoutInventingShortage() {
        var missing = new Observation(a.id(), Optional.empty());
        var unsubmitted = new Observation(b.id(), Optional.of(new Line(cash(b, randomUUID()),
                Optional.empty(), Optional.empty())));
        var deferred = counted(c, randomUUID(), request, receipt, 100, Optional.empty(), late);
        var rows = List.of(deferred, unsubmitted, missing);
        var due = List.of(a, b, c);
        assertEquals(new Totals(300, 200, 0, 0, 0, 0, 1, 1, 1, 0, 0), summarize(day, org, due, rows));
        var next = new CodReconciliationDay(day.date().plusDays(1), day.zone());
        assertEquals(new Totals(300, 200, 100, 100, 0, 0, 1, 1, 0, 0, 1), summarize(next, org, due, rows));
    }

    @Test
    void rejectsMissingDuplicatedOrForeignObservationsAndWrongOrganization() {
        var due = List.of(a, b);
        var row = exact(a);
        rejects(due, List.of(row));
        rejects(due, List.of(row, row));
        rejects(due, List.of(row, exact(c)));
        rejects(due, List.of(row, new Observation(b.id(), exact(c).line())));
        assertThrows(IllegalArgumentException.class,
                () -> summarize(day, randomUUID(), due, List.of(row, exact(b))));
    }

    @Test
    void rejectsReuseOfShipmentCollectionAndDiscrepancyReferences() {
        var due = List.of(a, b);
        var collision = new Obligation(org, a.shipment(), b.id(), 100, now);
        rejects(List.of(a, collision), List.of(exact(a), exact(collision)));
        var common = randomUUID();
        var first = counted(a, common, request, receipt, 100, Optional.empty(), now);
        rejects(due, List.of(first, counted(b, common, request, receipt, 100, Optional.empty(), now)));
        var issue = Optional.of(randomUUID());
        rejects(due, List.of(counted(a, randomUUID(), request, receipt, 90, issue, now),
                counted(b, randomUUID(), request, receipt, 80, issue, now)));
    }

    @Test
    void oneReceiptCannotCoverTwoRequestsOrPartOfOneBatch() {
        var due = List.of(a, b);
        var first = exact(a);
        rejects(due, List.of(first, counted(b, randomUUID(), randomUUID(), receipt, 100, Optional.empty(), now)));
        rejects(due, List.of(first, counted(b, randomUUID(), request, randomUUID(), 100, Optional.empty(), now)));
        rejects(due, List.of(first, counted(b, randomUUID(), request, receipt, 100, Optional.empty(), late)));
    }

    @Test
    void rejectsChangedObligationAndStopsOnArithmeticOverflow() {
        var changed = new Obligation(org, a.shipment(), a.id(), 101, now);
        rejects(List.of(changed), List.of(exact(a)));
        var huge = new Obligation(org, a.shipment(), a.id(), Long.MAX_VALUE, now);
        var rows = List.of(new Observation(a.id(), Optional.empty()), new Observation(b.id(), Optional.empty()));
        assertThrows(ArithmeticException.class, () -> summarize(day, org, List.of(huge, b), rows));
    }

    @Test
    void cutoffCannotHideForeignEvidenceAndDoesNotCountFutureObligations() {
        var future = new Obligation(org, a.shipment(), a.id(), 100, late);
        var due = List.of(future);
        var report = summarize(day, org, due, List.of(exact(future)));
        assertEquals(new Totals(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), report);
        var other = new Collection(randomUUID(), a.shipment(), a.id(), randomUUID(), courier, 100, late);
        var row = new Observation(a.id(), Optional.of(new Line(other, Optional.empty(), Optional.empty())));
        rejects(due, List.of(row));
    }

    private void rejects(List<Obligation> expected, List<Observation> observed) {
        assertThrows(IllegalArgumentException.class, () -> summarize(day, org, expected, observed));
    }
}
