package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.internal.domain.CodReconciliationDay.EvidenceTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * DEC-19 cash comparison for one V96 item from the authorized, current chain.
 * Independent of delivery, POD, holds, prior allocations and permission to close or pay.
 */
public final class CodRemittanceComparison {
    private CodRemittanceComparison() {}

    public record Collection(UUID organization, UUID shipment, UUID obligation, UUID collection,
                      UUID courier, long receivedVnd, EvidenceTime time) {
        public Collection {
            requireIds(organization, shipment, obligation, collection, courier);
            Objects.requireNonNull(time);
            if (receivedVnd <= 0) throw invalid();
        }
        @Override public String toString() { return "Collection[redacted]"; }
    }

    public record Submission(UUID request, UUID collection, UUID courier, long dueVnd,
                      long declaredVnd, EvidenceTime time) {
        public Submission {
            requireIds(request, collection, courier);
            Objects.requireNonNull(time);
            if (dueVnd <= 0 || declaredVnd < 0) throw invalid();
        }
        @Override public String toString() { return "Submission[redacted]"; }
    }

    public record Count(UUID receipt, UUID request, UUID collection, long countedVnd, long acceptedVnd,
                 Optional<UUID> discrepancy, EvidenceTime time) {
        public Count {
            requireIds(receipt, request, collection);
            Objects.requireNonNull(time);
            discrepancy.ifPresent(CodRemittanceComparison::requireIds);
            if (acceptedVnd < 0 || acceptedVnd > countedVnd) throw invalid();
        }
        @Override public String toString() { return "Count[redacted]"; }
    }

    /** No receipt means the cash position is unknown. Never manufacture a zero count. */
    public record Line(Collection collection, Optional<Submission> submission, Optional<Count> count) {
        public Line {
            Objects.requireNonNull(collection);
            Objects.requireNonNull(submission);
            Objects.requireNonNull(count);
            submission.ifPresent(s -> {
                if (!collection.collection().equals(s.collection()) || !collection.courier().equals(s.courier())
                        || s.dueVnd() != collection.receivedVnd()
                        || s.time().occurredAt().isBefore(collection.time().occurredAt())) throw invalid();
            });
            count.ifPresent(c -> {
                var s = submission.orElseThrow(CodRemittanceComparison::invalid);
                if (!s.request().equals(c.request()) || !s.collection().equals(c.collection())
                        || c.time().occurredAt().isBefore(s.time().occurredAt())
                        || c.acceptedVnd() > s.dueVnd()) throw invalid();
                boolean exact = s.declaredVnd() == s.dueVnd() && c.countedVnd() == s.dueVnd()
                        && c.acceptedVnd() == s.dueVnd();
                if (exact == c.discrepancy().isPresent()) throw invalid();
            });
        }

        Optional<Long> outstandingVnd() {
            return count.map(c -> collection.receivedVnd() - c.acceptedVnd());
        }

        Optional<Long> excessVnd() {
            return count.map(c -> c.countedVnd() - c.acceptedVnd());
        }

        boolean amountsAgree() {
            return count.isPresent() && count.get().discrepancy().isEmpty();
        }
    }

    /** Only for an open report. The reader supplies verified evidence, including explicit pending results. */
    static Optional<Line> asOf(CodReconciliationDay day, UUID organization, Collection collection,
                               Optional<Submission> submission, Optional<Count> count) {
        if (!collection.organization().equals(organization)) throw invalid();
        var verified = new Line(collection, submission, count);
        if (!day.knownBeforeCutoff(collection.time())) return Optional.empty();
        if (submission.isPresent() && !day.knownBeforeCutoff(submission.get().time())) {
            return Optional.of(new Line(collection, Optional.empty(), Optional.empty()));
        }
        if (count.isPresent() && !day.knownBeforeCutoff(count.get().time())) {
            return Optional.of(new Line(collection, submission, Optional.empty()));
        }
        return Optional.of(verified);
    }

    private static void requireIds(UUID... ids) {
        for (var id : ids) {
            if (id == null || (id.getLeastSignificantBits() | id.getMostSignificantBits()) == 0) throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Inconsistent COD remittance evidence");
    }
}
