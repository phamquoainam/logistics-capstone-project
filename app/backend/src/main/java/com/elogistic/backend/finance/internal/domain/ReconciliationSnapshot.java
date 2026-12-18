package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationPreview;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay.EvidenceTime;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.Obligation;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.Observation;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Classify a complete locked journal. Only owning readers can supply the checks, never a Web request. */
public final class ReconciliationSnapshot {
    private ReconciliationSnapshot() {}

    public enum Restriction { CLEAR, DISPUTE, FINANCIAL_HOLD, RESTRICTED }
    public enum Result {
        MATCHED, DISPUTE, FINANCIAL_HOLD, RESTRICTED, DELIVERY_PENDING, POD_PENDING,
        COLLECTION_PENDING, SUBMISSION_PENDING, COUNT_PENDING, DISCREPANCY, AFTER_CUTOFF
    }

    /** The two IDs identify immutable rows, even if amounts and observation times coincide. */
    public record Review(UUID id, UUID actor) {
        public Review {
            if (id == null || actor == null || id.equals(new UUID(0,0)) || actor.equals(new UUID(0,0))) throw invalid();
        }
        @Override public String toString() { return "Review[redacted]"; }
    }

    /** Explicit observations only. An unavailable reader must abort instead of supplying empty observations. */
    public record Checks(Obligation obligation, Set<UUID> parcels, Map<UUID,EvidenceTime> pods,
                  Optional<EvidenceTime> delivered, Restriction restriction, EvidenceTime clearance,
                  Review organizationReview, Review obligationReview, Optional<Resolution> resolution) {
        public Checks(Obligation obligation, Set<UUID> parcels, Map<UUID,EvidenceTime> pods,
                      Optional<EvidenceTime> delivered, Restriction restriction, EvidenceTime clearance,
                      Review organizationReview, Review obligationReview) {
            this(obligation,parcels,pods,delivered,restriction,clearance,organizationReview,obligationReview,Optional.empty());
        }
        public Checks {
            Objects.requireNonNull(obligation);
            parcels = Set.copyOf(parcels);
            pods = Map.copyOf(pods);
            Objects.requireNonNull(delivered);
            Objects.requireNonNull(restriction);
            Objects.requireNonNull(clearance);
            Objects.requireNonNull(resolution);
            if (organizationReview.id().equals(obligationReview.id())) throw invalid();
            if (parcels.isEmpty() || parcels.contains(new UUID(0,0)) || !parcels.containsAll(pods.keySet()))
                throw invalid();
            var booked = obligation.time().occurredAt();
            if (delivered.filter(time -> time.occurredAt().isBefore(booked)).isPresent()
                    || pods.values().stream().anyMatch(time -> time.occurredAt().isBefore(booked))) throw invalid();
        }
        @Override public String toString() { return "ReconciliationChecks[redacted]"; }
    }

    /** Only the committed resolution and the exact pair of physical receipts can clear a discrepancy. */
    public record Resolution(UUID id, UUID source, UUID collection, UUID first, UUID second,
                             UUID correctionCashier, UUID reviewer, long difference, EvidenceTime time) {
        public Resolution {
            for (var value : List.of(id,source,collection,first,second,correctionCashier,reviewer))
                if (value.equals(new UUID(0,0))) throw invalid();
            if (first.equals(second) || correctionCashier.equals(reviewer) || difference<=0 || time==null)
                throw invalid();
        }
        void validate(CodRemittanceComparison.Line line, UUID originalCashier) {
            var count = line.count().orElseThrow(ReconciliationSnapshot::invalid);
            var due = line.submission().orElseThrow().dueVnd();
            if (!count.discrepancy().filter(source::equals).isPresent()
                    || !line.collection().collection().equals(collection)
                    || line.submission().orElseThrow().declaredVnd()!=due
                    || count.acceptedVnd()!=Math.min(due,count.countedVnd())
                    || Math.abs(due-count.countedVnd())!=difference
                    || time.occurredAt().isBefore(count.time().occurredAt())
                    || correctionCashier.equals(line.collection().courier())
                    || reviewer.equals(originalCashier) || reviewer.equals(line.collection().courier()))
                throw invalid();
        }
        @Override public String toString() { return "Resolution[redacted]"; }
    }

    public record Entry(Obligation obligation, Optional<CodRemittanceComparison.Line> cash, Result result,
                        Optional<Resolution> resolution) {
        @Override public String toString() { return "ReconciliationEntry[redacted]"; }
    }

    public record Snapshot(List<Entry> entries, long matchedVnd, Map<UUID,String> evidence, String digest) {
        public Snapshot {
            entries = List.copyOf(entries);
            evidence = Map.copyOf(evidence);
        }
        @Override public String toString() { return "ReconciliationSnapshot[redacted]"; }
    }

    public static Snapshot closeView(Object resource, CodReconciliationAccess issuer,
                              CodReconciliationAccess.Assignment assignment, CodReconciliationDay day,
                              List<Obligation> expected, List<Observation> observations,
                              Map<UUID,UUID> cashiers, List<Checks> verified) {
        var obligations = List.copyOf(expected);
        var rows = List.copyOf(observations);
        var actors = Map.copyOf(cashiers);
        verified = List.copyOf(verified);
        var reviewers = new HashSet<UUID>();
        for (var proof : verified) {
            reviewers.add(proof.organizationReview().actor());
            reviewers.add(proof.obligationReview().actor());
            proof.resolution().ifPresent(r -> reviewers.add(r.correctionCashier()));
        }
        CodRemittanceReport.checkClosingActors(resource, issuer, assignment, day, obligations, rows, actors, reviewers);
        return classifyAll(resource, issuer, assignment, day, obligations, rows, actors, verified);
    }

    public static CodReconciliationPreview.Summary preview(Object resource, CodReconciliationAccess issuer,
            CodReconciliationAccess.Assignment assignment, CodReconciliationDay day,
            List<Obligation> expected, List<Observation> observations, Map<UUID,UUID> cashiers, List<Checks> verified) {
        if (resource == null || assignment.action() != CodReconciliationAccess.Action.READ
                || !assignment.equals(issuer.requireCurrent(resource, assignment.organizationId())))
            throw new SecurityException();
        var obligations = List.copyOf(expected);
        var rows = List.copyOf(observations);
        var actors = Map.copyOf(cashiers);
        CodRemittanceReport.summarize(day, assignment.organizationId(), obligations, rows);
        CodRemittanceReport.participants(rows, actors);
        var view = classifyAll(resource, issuer, assignment, day, obligations, rows, actors, verified);
        int matched = Math.toIntExact(view.entries().stream().filter(e -> e.result() == Result.MATCHED).count());
        return new CodReconciliationPreview.Summary(assignment.organizationId(), day.date(), view.entries().size(),
                matched, view.matchedVnd(), view.digest());
    }

    private static Snapshot classifyAll(Object resource, CodReconciliationAccess issuer,
            CodReconciliationAccess.Assignment assignment, CodReconciliationDay day,
            List<Obligation> obligations, List<Observation> rows, Map<UUID,UUID> actors, List<Checks> verified) {
        var checks = new HashMap<UUID,Checks>();
        var parcels = new HashSet<UUID>();
        for (var check : List.copyOf(verified)) {
            if (checks.putIfAbsent(check.obligation().id(), check) != null) throw invalid();
            for (var id : check.parcels()) if (!parcels.add(id)) throw invalid();
        }
        var period = ReconciliationDigest.period(day, assignment);
        var evidence = new HashMap<UUID,String>();
        var cash = new HashMap<UUID,Optional<CodRemittanceComparison.Line>>();
        for (var row : rows) cash.put(row.obligation(), row.line());
        var entries = new ArrayList<Entry>();
        long matched = 0;
        for (var due : obligations.stream().sorted(Comparator.comparing(Obligation::id)).toList()) {
            if (!day.knownBeforeCutoff(due.time())) throw invalid();
            var proof = checks.remove(due.id());
            if (proof == null || !proof.obligation().equals(due)) throw invalid();
            var visible = cash.get(due.id()).flatMap(line -> CodRemittanceComparison.asOf(
                    day, assignment.organizationId(), line.collection(), line.submission(), line.count()));
            var result = classify(day, visible, proof);
            if (result == Result.MATCHED) matched = Math.addExact(matched, due.expectedVnd());
            var entry = new Entry(due, visible, result, proof.resolution());
            var clerk = visible.flatMap(CodRemittanceComparison.Line::count)
                    .map(count -> actors.get(count.receipt())).orElse(null);
            proof.resolution().ifPresent(r -> r.validate(visible.orElseThrow(ReconciliationSnapshot::invalid),clerk));
            for (var review : List.of(proof.organizationReview(), proof.obligationReview())) {
                if (proof.resolution().filter(r -> r.correctionCashier().equals(review.actor())).isPresent())
                    throw new SecurityException("RECONCILIATION_REVIEW_CONFLICT");
                if (review.actor().equals(clerk) || visible.filter(l -> review.actor().equals(l.collection().courier())).isPresent())
                    throw new SecurityException("RECONCILIATION_REVIEW_CONFLICT");
            }
            var digest = ReconciliationDigest.evidence(entry, proof, clerk);
            evidence.put(due.id(), digest);
            period.include(digest);
            entries.add(entry);
        }
        if (!checks.isEmpty() || entries.isEmpty()) throw invalid();
        if (!assignment.equals(issuer.requireCurrent(resource, assignment.organizationId()))) {
            throw new SecurityException("COD_RECONCILIATION_DENIED");
        }
        return new Snapshot(entries, matched, evidence, period.finish());
    }

    private static Result classify(CodReconciliationDay day, Optional<CodRemittanceComparison.Line> cash, Checks proof) {
        switch (proof.restriction()) {
            case DISPUTE -> { return Result.DISPUTE; }
            case RESTRICTED -> { return Result.RESTRICTED; }
            case FINANCIAL_HOLD -> { return Result.FINANCIAL_HOLD; }
            case CLEAR -> { if (!day.knownBeforeCutoff(proof.clearance())) return Result.AFTER_CUTOFF; }
        }
        if (proof.delivered().isEmpty()) return Result.DELIVERY_PENDING;
        if (!proof.parcels().equals(proof.pods().keySet())) return Result.POD_PENDING;
        if (cash.isEmpty()) return Result.COLLECTION_PENDING;
        var line = cash.orElseThrow();
        if (line.submission().isEmpty()) return Result.SUBMISSION_PENDING;
        if (line.count().isEmpty()) return Result.COUNT_PENDING;
        if (!line.amountsAgree()) {
            if (proof.resolution().isEmpty()) return Result.DISCREPANCY;
            if (!day.knownBeforeCutoff(proof.resolution().orElseThrow().time())) return Result.AFTER_CUTOFF;
        }
        var earliest = CodReconciliationDay.earliestMatchDay(day.zone(), proof.parcels(), proof.pods(),
                proof.delivered().orElseThrow(), line.collection().time(),
                line.submission().orElseThrow().time(), line.count().orElseThrow().time());
        return earliest.date().isAfter(day.date()) ? Result.AFTER_CUTOFF : Result.MATCHED;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("RECONCILIATION_INPUT_INVALID");
    }
}
