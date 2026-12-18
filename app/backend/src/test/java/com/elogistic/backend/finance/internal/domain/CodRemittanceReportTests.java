package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.internal.domain.CodReconciliationDay.EvidenceTime;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Collection;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Count;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Line;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Submission;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.Obligation;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.Observation;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.Totals;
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

    @Test void closeChecksEveryParticipantOnceIncludingDiscrepancies() {
        var issuer = new Issuer();
        var shortItem = counted(b, randomUUID(), request, receipt, 80, Optional.of(randomUUID()), now);
        var report = CodRemittanceReport.checkClosingActors(tx, issuer, closing, day,
                List.of(a,b,c), List.of(exact(a), shortItem, new Observation(c.id(), Optional.empty())),
                Map.of(receipt, cashier));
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
                    tx,new Issuer(),closing,day,List.of(a),rows,wrong));
        }
        assertThrows(SecurityException.class, () -> CodRemittanceReport.checkClosingActors(
                tx,new Issuer(),closing,day,List.of(a),rows,Map.of(receipt,actor)));
    }

    @Test void readOnlyStaleRevokedForeignOrAliasedCloserCannotClose() {
        var issuer = new Issuer();
        Runnable check = () -> CodRemittanceReport.checkClosingActors(tx,issuer,closing,day,
                List.of(a),List.of(exact(a)),Map.of(receipt,cashier));
        issuer.current = new Assignment(actor,closing.assignmentId(),2,org,Action.READ);
        assertThrows(SecurityException.class, check::run);
        assertThrows(SecurityException.class, () -> CodRemittanceReport.checkClosingActors(
                tx,issuer,issuer.current,day,List.of(),List.of(),Map.of()));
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
                new Object(),issuer,closing,day,List.of(),List.of(),Map.of()));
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
