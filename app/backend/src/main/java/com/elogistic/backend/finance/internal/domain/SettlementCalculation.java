package com.elogistic.backend.finance.internal.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** DEC-19. Pure VND calculation over complete, owner-verified inputs. No authority to close or pay. */
public final class SettlementCalculation {
    private SettlementCalculation() {}

    public enum Status { READY_FOR_APPROVAL, ZERO_NET, REVIEW_REQUIRED }
    public enum Control { CLEAR, BLOCKED }
    public enum Allocation { UNALLOCATED, ALLOCATED }

    /** Immutable Finance control, including a revision even when the outcome did not change. */
    public record Decision(UUID id, long revision, Control state) {
        public Decision {
            requireIds(id);
            if (revision < 1 || state == null) throw invalid();
        }
        @Override public String toString() { return "SettlementDecision[redacted]"; }
    }

    public record ClosedLine(UUID shipment, UUID obligation, long vnd) {
        public ClosedLine {
            requireIds(shipment, obligation);
            if (vnd <= 0) throw invalid();
        }
        @Override public String toString() { return "ClosedLine[redacted]"; }
    }

    /** The period reader supplies the complete closed MATCHED set, before current holds. */
    public record Period(UUID organization, UUID id, LocalDate businessDate, String snapshotDigest,
                  Set<ClosedLine> matched, long matchedVnd, Decision merchant) {
        public Period {
            requireIds(organization, id);
            if (businessDate == null || businessDate.getYear() < 1 || businessDate.getYear() > 9999
                    || snapshotDigest == null || !snapshotDigest.matches("[0-9a-f]{64}")) throw invalid();
            matched = Set.copyOf(matched);
            if (matched.isEmpty() || matchedVnd < 1 || merchant == null) throw invalid();
        }
        @Override public String toString() { return "SettlementPeriod[redacted]"; }
    }

    public record Matched(UUID organization, UUID period, UUID shipment, UUID obligation, long vnd,
                   Decision current, Allocation allocation) {
        public Matched {
            requireIds(organization, period, shipment, obligation);
            if (vnd <= 0 || current == null || allocation == null) throw invalid();
        }
        @Override public String toString() { return "MatchedObligation[redacted]"; }
    }

    /** Approved deduction against the original charge. The same evidence cannot fund a second deduction. */
    public record Deduction(UUID organization, UUID charge, UUID evidence, long version, long approvedVnd,
                     long chargeVnd, long paidVnd, long deductedVnd, Control current, Allocation evidenceUse) {
        public Deduction {
            requireIds(organization, charge, evidence);
            if (version < 1 || approvedVnd < 1 || chargeVnd < 1 || paidVnd < 0 || paidVnd > chargeVnd
                    || deductedVnd < 0 || deductedVnd > chargeVnd - paidVnd
                    || approvedVnd > chargeVnd - paidVnd - deductedVnd
                    || current != Control.CLEAR || evidenceUse != Allocation.UNALLOCATED) throw invalid();
        }
        @Override public String toString() { return "SettlementDeduction[redacted]"; }
    }

    /** Explicitly sourced even when zero deductions apply. Never default missing history to an empty list. */
    public record Deductions(UUID organization, UUID period, List<Deduction> entries) {
        public Deductions {
            requireIds(organization, period);
            entries = List.copyOf(entries);
        }
        @Override public String toString() { return "SettlementDeductions[redacted]"; }
    }

    public static final class Preview {
        private final Period period;
        private final List<Matched> reviewedItems;
        private final List<Matched> items;
        private final List<Deduction> deductions;
        private final long grossVnd;
        private final long deductionsVnd;
        private final String sourceDigest;

        private Preview(Period period, List<Matched> items, List<Deduction> deductions, long gross, long withheld) {
            this.period = period;
            this.reviewedItems = items.stream().sorted(Comparator.comparing(Matched::obligation)).toList();
            this.items = reviewedItems.stream().filter(row -> row.current().state() == Control.CLEAR).toList();
            this.deductions = deductions;
            this.grossVnd = gross;
            this.deductionsVnd = withheld;
            this.sourceDigest = digest(this, items);
        }

        public Period period() { return period; }
        /** Internal audit input only. Excluded rows are not allocations or statement items. */
        public List<Matched> reviewedItems() { return reviewedItems; }
        public String sourceDigest() { return sourceDigest; }
        public List<Matched> items() { return items; }
        public List<Deduction> deductions() { return deductions; }
        public long grossVnd() { return grossVnd; }
        public long deductionsVnd() { return deductionsVnd; }
        public long netVnd() { return grossVnd - deductionsVnd; }
        public Status status() {
            if (netVnd() < 0) return Status.REVIEW_REQUIRED;
            return netVnd() == 0 ? Status.ZERO_NET : Status.READY_FOR_APPROVAL;
        }
        @Override public String toString() { return "SettlementPreview[redacted]"; }
    }

    public static Preview calculate(Period period, List<Matched> matched, Deductions charges) {
        if (period == null || matched == null || charges == null || period.merchant().state() != Control.CLEAR
                || !period.organization().equals(charges.organization()) || !period.id().equals(charges.period()))
            throw invalid();
        var rows = List.copyOf(matched);
        if (rows.size() != period.matched().size()) throw invalid();
        Set<UUID> obligations = new HashSet<>(), shipments = new HashSet<>();
        long total = 0, gross = 0, withheld = 0;
        for (var row : rows) {
            if (!period.organization().equals(row.organization()) || !period.id().equals(row.period())
                    || !period.matched().contains(new ClosedLine(row.shipment(), row.obligation(), row.vnd()))
                    || !obligations.add(row.obligation()) || !shipments.add(row.shipment())
                    || row.allocation() != Allocation.UNALLOCATED) throw invalid();
            total = Math.addExact(total, row.vnd());
            if (row.current().state() == Control.CLEAR) gross = Math.addExact(gross, row.vnd());
        }
        if (total != period.matchedVnd() || gross == 0) throw invalid();
        Set<UUID> seenCharges = new HashSet<>(), approvals = new HashSet<>();
        for (var line : charges.entries()) {
            if (!period.organization().equals(line.organization())
                    || !seenCharges.add(line.charge()) || !approvals.add(line.evidence())) throw invalid();
            withheld = Math.addExact(withheld, line.approvedVnd());
        }
        return new Preview(period, rows, charges.entries(), gross, withheld);
    }

    /** Commit to the FIN-04 snapshot and exact approved allocations, regardless of query order. */
    private static String digest(Preview preview, List<Matched> reviewed) {
        MessageDigest hash;
        try {
            hash = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        var period = preview.period();
        var merchant = period.merchant();
        include(hash, "DEC-19/settlement/v2", "VND", period.organization(), period.id(), period.businessDate(),
                period.snapshotDigest(), period.matchedVnd(), reviewed.size(),
                merchant.id(), merchant.revision(), merchant.state());
        // Held lines are excluded from payout but still part of the reviewed decision set.
        reviewed.stream().sorted(Comparator.comparing(Matched::obligation)).forEach(line ->
                include(hash, line.obligation(), line.shipment(), line.vnd(), line.current().id(),
                        line.current().revision(), line.current().state()));
        include(hash, preview.deductions().size());
        preview.deductions().stream().sorted(Comparator.comparing(Deduction::charge)).forEach(line ->
                include(hash, line.charge(), line.evidence(), line.version(), line.approvedVnd(),
                        line.chargeVnd(), line.paidVnd(), line.deductedVnd()));
        return HexFormat.of().formatHex(hash.digest());
    }

    // Only canonical scalar values. Domain records intentionally redact their string representation.
    private static void include(MessageDigest hash, Object... values) {
        for (var value : values) {
            var bytes = value.toString().getBytes(StandardCharsets.UTF_8);
            hash.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
            hash.update(bytes);
        }
    }

    private static void requireIds(UUID... ids) {
        for (UUID id : ids) if (id == null || id.equals(new UUID(0,0))) throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("SETTLEMENT_INPUT_UNVERIFIED");
    }
}
