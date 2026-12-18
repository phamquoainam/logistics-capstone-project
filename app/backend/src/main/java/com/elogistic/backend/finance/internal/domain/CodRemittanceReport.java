package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.internal.domain.CodReconciliationDay.EvidenceTime;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Count;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Line;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Submission;
import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationAccess.Assignment;
import java.util.Map;
import java.util.TreeSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Cash columns for a complete, authorized set of V91 obligations in one open report. */
public final class CodRemittanceReport {
    private CodRemittanceReport() {}

    public record Obligation(UUID organization, UUID shipment, UUID id, long expectedVnd, EvidenceTime time) {
        public Obligation {
            requireId(organization);
            requireId(shipment);
            requireId(id);
            Objects.requireNonNull(time);
            if (expectedVnd <= 0) throw inconsistent();
        }
        @Override public String toString() { return "Obligation[redacted]"; }
    }

    /** An empty line must be an explicit observation from the collection reader. */
    public record Observation(UUID obligation, Optional<Line> line) {
        public Observation {
            requireId(obligation);
            Objects.requireNonNull(line);
        }
        @Override public String toString() { return "Observation[redacted]"; }
    }

    public record Totals(long expectedVnd, long collectedVnd, long countedVnd, long acceptedVnd,
                  long shortageVnd, long excessVnd, int awaitingCollection, int awaitingSubmission,
                  int awaitingCount, int discrepancies, int amountsAgreed) {
        @Override public String toString() { return "RemittanceTotals[redacted]"; }
    }

    private record Request(UUID courier, EvidenceTime submitted, Optional<UUID> receipt,
                           Optional<EvidenceTime> counted) {}

    /** Validate the complete locked journal, including exceptions, before checking separation of duties.
     * The count receipt reader supplies one cashier for each distinct receipt, not one per line. */
    static Totals checkClosingActors(Object resource, CodReconciliationAccess access, Assignment issued,
                                     CodReconciliationDay day, List<Obligation> expected,
                                     List<Observation> observations, Map<UUID, UUID> cashierByReceipt, java.util.Set<UUID> reviewers) {
        if (resource == null || issued.action() != CodReconciliationAccess.Action.CLOSE
                || !issued.equals(access.requireCurrent(resource, issued.organizationId()))) throw denied();
        var obligations = List.copyOf(expected);
        var rows = List.copyOf(observations);
        var cashiers = Map.copyOf(cashierByReceipt);
        var totals = summarize(day, issued.organizationId(), obligations, rows);
        var actors = new TreeSet<>(participants(rows, cashiers));
        if (actors.isEmpty()) throw denied();
        actors.addAll(reviewers);
        if (actors.contains(issued.actorId())) throw denied();
        access.requireDistinct(resource, issued.organizationId(), List.copyOf(actors));
        if (!issued.equals(access.requireCurrent(resource, issued.organizationId()))) throw denied();
        return totals;
    }

    static List<UUID> participants(List<Observation> rows, Map<UUID, UUID> cashiers) {
        var actors = new TreeSet<UUID>();
        var receipts = new HashSet<UUID>();
        for (var row : rows) {
            if (row.line().isEmpty()) continue;
            var line = row.line().orElseThrow();
            actors.add(line.collection().courier());
            line.submission().ifPresent(s -> actors.add(s.courier()));
            line.count().ifPresent(c -> {
                var cashier = cashiers.get(c.receipt());
                requireId(cashier);
                if (cashier.equals(line.collection().courier())) throw inconsistent();
                receipts.add(c.receipt());
                actors.add(cashier);
            });
        }
        if (!receipts.equals(cashiers.keySet())) throw inconsistent();
        return List.copyOf(actors);
    }

    private static SecurityException denied() {
        return new SecurityException("COD_RECONCILIATION_CLOSE_DENIED");
    }

    /** Build totals before pagination. Neither verifies POD nor authorizes match, close or settlement. */
    public static Totals summarize(CodReconciliationDay day, UUID organization,
                            List<Obligation> obligations, List<Observation> observations) {
        Objects.requireNonNull(day);
        requireId(organization);
        var expected = List.copyOf(obligations);
        var observed = new HashMap<UUID, Optional<Line>>();
        for (var observation : List.copyOf(observations)) {
            if (observed.putIfAbsent(observation.obligation(), observation.line()) != null) throw inconsistent();
        }
        if (expected.size() != observed.size()) throw inconsistent();
        var shipments = new HashSet<UUID>();
        var collections = new HashSet<UUID>();
        var requests = new HashMap<UUID, Request>();
        var receiptOwners = new HashMap<UUID, UUID>();
        var discrepancies = new HashSet<UUID>();
        long due = 0, collected = 0, counted = 0, accepted = 0, shortage = 0, excess = 0;
        int noCollection = 0, noSubmission = 0, noCount = 0, agreed = 0;
        for (var obligation : expected) {
            var observation = observed.remove(obligation.id());
            if (observation == null || !organization.equals(obligation.organization())
                    || !shipments.add(obligation.shipment())) throw inconsistent();
            var visible = observation.flatMap(line -> {
                var cash = line.collection();
                if (!obligation.id().equals(cash.obligation()) || !obligation.shipment().equals(cash.shipment())
                        || obligation.expectedVnd() != cash.receivedVnd()
                        || cash.time().occurredAt().isBefore(obligation.time().occurredAt())
                        || !collections.add(cash.collection())) throw inconsistent();
                return CodRemittanceComparison.asOf(day, organization, cash, line.submission(), line.count());
            });
            // Check every binding before the calendar can hide an invalid observation.
            if (!day.knownBeforeCutoff(obligation.time())) continue;
            due = Math.addExact(due, obligation.expectedVnd());
            if (visible.isEmpty()) {
                noCollection++;
                continue;
            }
            var line = visible.orElseThrow();
            collected = Math.addExact(collected, line.collection().receivedVnd());
            if (line.submission().isEmpty()) {
                noSubmission++;
                continue;
            }
            Submission submission = line.submission().orElseThrow();
            var request = new Request(submission.courier(), submission.time(),
                    line.count().map(Count::receipt), line.count().map(Count::time));
            var prior = requests.putIfAbsent(submission.request(), request);
            if (prior != null && !prior.equals(request)) throw inconsistent();
            if (line.count().isEmpty()) {
                noCount++;
                continue;
            }
            var count = line.count().orElseThrow();
            var owner = receiptOwners.putIfAbsent(count.receipt(), submission.request());
            if (owner != null && !owner.equals(submission.request())) throw inconsistent();
            if (line.amountsAgree()) agreed++;
            else if (!discrepancies.add(count.discrepancy().orElseThrow())) throw inconsistent();
            counted = Math.addExact(counted, count.countedVnd());
            accepted = Math.addExact(accepted, count.acceptedVnd());
            shortage = Math.addExact(shortage, line.outstandingVnd().orElseThrow());
            excess = Math.addExact(excess, line.excessVnd().orElseThrow());
        }
        return new Totals(due, collected, counted, accepted, shortage, excess,
                noCollection, noSubmission, noCount, discrepancies.size(), agreed);
    }

    private static void requireId(UUID id) {
        if (id == null || (id.getMostSignificantBits() | id.getLeastSignificantBits()) == 0) throw inconsistent();
    }

    private static IllegalArgumentException inconsistent() {
        return new IllegalArgumentException("Inconsistent COD report sources");
    }
}
