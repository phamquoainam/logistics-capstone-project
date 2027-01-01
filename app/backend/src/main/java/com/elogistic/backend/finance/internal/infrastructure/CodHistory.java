package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.api.MerchantStatementReads.History;
import com.elogistic.backend.finance.api.MerchantStatementReads.Reconciliation;
import com.elogistic.backend.finance.api.MerchantStatementReads.Totals;
import com.elogistic.backend.finance.api.MerchantStatementReads.Transaction;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Sum collections once per shipment. Only an approved statement can move gross into deductions and net. */
final class CodHistory {
    private static final int PAGE_SIZE = 20;
    private CodHistory() {}

    record Collection(UUID shipment, long amount, Instant collectedAt, boolean remitted,
                      Reconciliation status, MerchantCodStatement statement) {
        @Override public String toString() { return "Collection[redacted]"; }
    }

    record Document(MerchantCodStatement statement, Instant recordedAt, Set<MerchantCodStatement.Shipment> items) {
        Document(MerchantCodStatement statement, Instant recordedAt) {
            this(statement, recordedAt, Set.copyOf(statement.shipments()));
        }
        boolean includes(UUID shipment, long amount) {
            return items.contains(new MerchantCodStatement.Shipment(shipment, amount));
        }
        @Override public String toString() { return "Document[redacted]"; }
    }

    static History page(UUID organization, UUID account, int page, List<Collection> rows, List<Document> documents) {
        var entries = new ArrayList<Transaction>();
        var seen = new HashSet<UUID>();
        long collected = 0, pending = 0, held = 0, matched = 0, approved = 0, paid = 0, deductions = 0;
        for (var row : rows) {
            if (!seen.add(row.shipment()) || row.collectedAt() == null || row.status() == Reconciliation.CANCELLED)
                throw unavailable();
            long amount = row.amount();
            collected = Math.addExact(collected, amount);
            var statement = row.statement();
            if (statement == null) {
                if (row.status() == Reconciliation.HOLD) held = Math.addExact(held, amount);
                else if (row.status() == Reconciliation.MATCHED) matched = Math.addExact(matched, amount);
                else pending = Math.addExact(pending, amount);
            }
            entries.add(new Transaction(row.collectedAt(), row.shipment(), Long.toString(amount), row.status(),
                    statement == null ? null : statement.businessDate(), null, null, null));
        }
        for (var document : documents) {
            var statement = document.statement();
            deductions = Math.addExact(deductions, statement.deductionsVnd());
            if (statement.payment() == MerchantCodStatement.Payment.PAID)
                paid = Math.addExact(paid, statement.netVnd());
            else approved = Math.addExact(approved, statement.netVnd());
            entries.add(new Transaction(document.recordedAt(), null, Long.toString(statement.grossVnd()), null,
                    statement.businessDate(), statement.payment(),
                    Long.toString(statement.deductionsVnd()), Long.toString(statement.netVnd())));
        }
        long gross = Math.addExact(pending, Math.addExact(held, matched));
        if (Math.addExact(gross, Math.addExact(approved, Math.addExact(paid, deductions))) != collected)
            throw unavailable();
        entries.sort(Comparator.comparing(Transaction::recordedAt).reversed()
                .thenComparing(Transaction::shipment, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(Transaction::businessDate, Comparator.nullsFirst(Comparator.naturalOrder())));
        var totals = new Totals(Long.toString(collected), Long.toString(pending), Long.toString(held),
                Long.toString(matched), Long.toString(approved), Long.toString(paid), Long.toString(deductions));
        int from = Math.min(page * PAGE_SIZE, entries.size());
        return new History(organization, totals, page, entries.size(), entries.subList(from, Math.min(from + PAGE_SIZE, entries.size())), account);
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("STATEMENT_UNAVAILABLE"); }
}
