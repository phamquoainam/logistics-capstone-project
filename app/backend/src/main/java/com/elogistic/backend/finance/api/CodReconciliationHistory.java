package com.elogistic.backend.finance.api;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Closed DEC-19 snapshots only. No original operation key, financial actor, or live eligibility. */
public interface CodReconciliationHistory {
    enum Filter { ALL, EXCLUDED }
    enum Outcome {
        MATCHED, DISPUTE, FINANCIAL_HOLD, RESTRICTED, DELIVERY_PENDING, POD_PENDING,
        COLLECTION_PENDING, SUBMISSION_PENDING, COUNT_PENDING, DISCREPANCY, AFTER_CUTOFF
    }

    record Query(UUID organization, LocalDate day, Filter filter, UUID afterShipment, int limit) {
        public Query {
            if (!valid(organization) || day == null || filter == null || limit < 1 || limit > 50
                    || afterShipment != null && !valid(afterShipment))
                throw new IllegalArgumentException("INVALID_RECONCILIATION_HISTORY");
        }
        @Override public String toString() { return "ReconciliationQuery[redacted]"; }
    }

    /** Missing evidence remains absent, including when a count of zero is also possible. */
    record Line(UUID shipment, long expectedVnd, UUID collection, Long collectedVnd,
                UUID countReceipt, Long acceptedVnd, Outcome outcome) {
        public Line {
            if (!valid(shipment) || expectedVnd <= 0 || outcome == null
                    || (collection == null) != (collectedVnd == null)
                    || (countReceipt == null) != (acceptedVnd == null)
                    || collection != null && (!valid(collection) || collectedVnd != expectedVnd)
                    || countReceipt != null && (!valid(countReceipt) || collection == null
                        || acceptedVnd < 0 || acceptedVnd > collectedVnd)
                    || !consistent(outcome,collection,countReceipt,acceptedVnd,expectedVnd)) throw unavailable();
        }

        private static boolean consistent(Outcome outcome, UUID collection, UUID count, Long accepted, long expected) {
            return switch (outcome) {
                case MATCHED -> Objects.equals(expected,accepted);
                case COLLECTION_PENDING -> collection == null;
                case SUBMISSION_PENDING, COUNT_PENDING -> collection != null && count == null;
                case DISCREPANCY -> count != null;
                // A non-cash blocker may take priority at any stage of collection.
                case DISPUTE, FINANCIAL_HOLD, RESTRICTED, DELIVERY_PENDING, POD_PENDING, AFTER_CUTOFF -> true;
            };
        }
        @Override public String toString() { return "ReconciliationLine[redacted]"; }
    }

    record Page(UUID organization, CodReconciliationReceipts.Receipt period, List<Line> lines, boolean hasMore) {
        public Page {
            lines = List.copyOf(lines);
            if (!valid(organization) || period == null || lines.size() > period.lines()
                    || hasMore && (lines.isEmpty() || lines.size() >= period.lines())) throw unavailable();
        }

        public void verify(Query query) {
            if (!organization.equals(query.organization()) || !period.day().equals(query.day())
                    || lines.size() > query.limit() || hasMore && lines.size() != query.limit()
                    || query.afterShipment() != null && lines.isEmpty()
                    || query.filter() == Filter.ALL && query.afterShipment() == null
                        && lines.size() != Math.min(query.limit(),period.lines())
                    || query.filter() == Filter.ALL && query.afterShipment() == null
                        && hasMore != (period.lines() > query.limit())) throw unavailable();
            long remaining = period.matchedVnd();
            UUID previous = query.afterShipment();
            for (var row : lines) {
                // PostgreSQL orders UUIDs by unsigned bytes, unlike UUID.compareTo.
                if (previous != null && previous.toString().compareTo(row.shipment().toString()) >= 0
                        || query.filter() == Filter.EXCLUDED && row.outcome() == Outcome.MATCHED)
                    throw unavailable();
                if (row.outcome() == Outcome.MATCHED) {
                    if (row.expectedVnd() > remaining) throw unavailable();
                    remaining -= row.expectedVnd();
                }
                previous = row.shipment();
            }
            if (query.filter() == Filter.ALL && query.afterShipment() == null && !hasMore && remaining != 0)
                throw unavailable();
        }
        @Override public String toString() { return "ReconciliationPage[redacted]"; }
    }

    Page history(CodReconciliationAccess access, Query query);

    private static boolean valid(UUID id) { return id != null && !id.equals(new UUID(0,0)); }
    private static CodReconciliationReceipts.Unavailable unavailable() {
        return new CodReconciliationReceipts.Unavailable();
    }
}
