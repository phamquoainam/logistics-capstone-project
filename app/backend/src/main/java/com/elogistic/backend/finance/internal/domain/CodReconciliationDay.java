package com.elogistic.backend.finance.internal.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** DEC-19 daily cutoff. This calendar neither posts entries nor authorizes a match or a payment. */
public record CodReconciliationDay(LocalDate date, ZoneId zone, Instant start, Instant cutoff) {
    public CodReconciliationDay(LocalDate date, ZoneId zone) {
        this(date,zone,date.atStartOfDay(zone).toInstant(),date.plusDays(1).atStartOfDay(zone).toInstant());
    }

    public CodReconciliationDay {
        Objects.requireNonNull(date);
        Objects.requireNonNull(zone);
        Instant midnight=date.atStartOfDay(zone).toInstant();
        if (start.isAfter(midnight) || !cutoff.isAfter(midnight)
                || cutoff.isAfter(date.plusDays(1).atStartOfDay(zone).toInstant())) {
            throw new IllegalArgumentException("Invalid reconciliation window");
        }
    }

    public boolean early() {
        return cutoff.isBefore(date.plusDays(1).atStartOfDay(zone).toInstant());
    }

    /** Use authoritative times. Never fill missing recording times from the clock or the event. */
    public record EvidenceTime(Instant occurredAt, Instant recordedAt) {
        public EvidenceTime {
            Objects.requireNonNull(occurredAt);
            Objects.requireNonNull(recordedAt);
        }

        private Instant availableAt() {
            return occurredAt.isAfter(recordedAt) ? occurredAt : recordedAt;
        }
    }

    /** The first report where a fact can be seen, including an outstanding or disputed charge. */
    public static CodReconciliationDay firstVisible(ZoneId zone, EvidenceTime fact) {
        return new CodReconciliationDay(fact.availableAt().atZone(zone).toLocalDate(), zone);
    }

    /** Earlier evidence stays relevant to later open periods. A closed period must never be recomputed. */
    public boolean knownBeforeCutoff(EvidenceTime fact) {
        return fact.availableAt().isBefore(cutoff());
    }

    /**
     * Lower bound only. Finance must bind these facts to a single verified shipment and its receipts.
     * Amounts, discrepancies, scope, holds and prior allocations remain independent checks.
     */
    public static CodReconciliationDay earliestMatchDay(
            ZoneId zone, Collection<UUID> expectedParcels, Map<UUID, EvidenceTime> parcelPods,
            EvidenceTime delivery, EvidenceTime collection, EvidenceTime submission, EvidenceTime cashCount) {
        var expected = Set.copyOf(expectedParcels);
        var pods = Map.copyOf(parcelPods);
        if (expected.isEmpty() || expected.size() != expectedParcels.size()
                || expected.contains(new UUID(0, 0)) || !expected.equals(pods.keySet())) {
            throw new IllegalArgumentException("Incomplete COD parcel evidence");
        }
        Instant latest = delivery.availableAt();
        for (var fact : List.of(collection, submission, cashCount)) {
            if (fact.availableAt().isAfter(latest)) latest = fact.availableAt();
        }
        for (var pod : pods.values()) {
            if (pod.availableAt().isAfter(latest)) latest = pod.availableAt();
        }
        return new CodReconciliationDay(latest.atZone(zone).toLocalDate(), zone);
    }
}
