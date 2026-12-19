package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** One original submission, including after shift close. Backend contract only.
 * The issuer supplies the authenticated Courier and exact Station in a fresh transaction.
 * Hold authorization through commit. Do not publish any result before commit succeeds.
 */
public interface CourierRemittanceHistory {
    /** Observed values used for comparison only. The assignment version is from Delivery. */
    record Item(UUID collectionId, long assignmentVersion, long dueVnd, long declaredVnd) {
        public Item {
            if (collectionId == null || collectionId.equals(new UUID(0, 0)) || assignmentVersion <= 0
                    || dueVnd <= 0 || declaredVnd < 0) throw invalid();
        }
        @Override public String toString() { return "OriginalRemittanceItem[redacted]"; }
    }

    record Original(Reference shift, Reference shiftAssignment, List<Item> items) {
        public Original {
            if (shift == null || shiftAssignment == null || items == null || items.isEmpty()) throw invalid();
            items = List.copyOf(items);
            var ids = new HashSet<UUID>();
            for (var item : items) if (!ids.add(item.collectionId())) throw invalid();
        }
        @Override public String toString() { return "OriginalRemittance[redacted]"; }
    }

    /** Only a proven pending count is empty. Never expose grants, Cashier, internal evidence or keys. */
    record ReceiptLine(UUID collectionId, long declaredVnd, Optional<Allocation> count) {
        public ReceiptLine { Objects.requireNonNull(count); }
        @Override public String toString() { return "ReceiptLine[redacted]"; }
    }

    record Allocation(UUID receiptId, Instant countedAt, long countedVnd, long acceptedVnd,
                      long outstandingVnd, long excessVnd, boolean discrepancy) {
        @Override public String toString() { return "Allocation[redacted]"; }
    }

    record Receipt(UUID requestId, Instant submittedAt, List<ReceiptLine> lines) {
        public Receipt { lines = List.copyOf(lines); }
        @Override public String toString() { return "CourierReceipt[redacted]"; }
    }

    Receipt lookup(RemittanceAccess access, UUID courier, UUID station, UUID originalKey, Original original);

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("COD_REMITTANCE_REVIEW_INVALID");
    }
}
