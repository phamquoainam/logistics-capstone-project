package com.elogistic.backend.finance.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** A single organization's frozen settlement for a business date. No command keys or actor identities. */
public interface CodSettlementHistory {
    Optional<History> onDate(CodSettlementAccess access, UUID organization, LocalDate day);

    enum Stage { PREPARED, APPROVED, PAYOUT_REQUESTED, SUCCEEDED, FAILED }
    record Event(UUID reference, Stage stage, Instant recordedAt, UUID resultReceipt) {
        public Event {
            if (!valid(reference) || stage == null || recordedAt == null
                    || ((stage == Stage.SUCCEEDED || stage == Stage.FAILED)
                        ? !valid(resultReceipt) : resultReceipt != null)) throw invalid();
        }
        @Override public String toString() { return "SettlementEvent[redacted]"; }
    }

    record Deduction(UUID charge, UUID evidence, long version, long amountVnd) {
        public Deduction {
            if (!valid(charge) || !valid(evidence) || version < 1 || amountVnd <= 0) throw invalid();
        }
        @Override public String toString() { return "ApprovedDeduction[redacted]"; }
    }

    record History(UUID organization, UUID period, UUID settlement, LocalDate businessDate,
                   List<MerchantCodStatement.Shipment> shipments, List<Deduction> deductions,
                   long grossVnd, long deductionsVnd, long netVnd, List<Event> events, String sourceDigest) {
        public History {
            shipments = List.copyOf(shipments);
            deductions = List.copyOf(deductions);
            events = List.copyOf(events);
            if (!valid(organization) || !valid(period) || !valid(settlement) || businessDate == null
                    || sourceDigest == null || !sourceDigest.matches("[0-9a-f]{64}")
                    || grossVnd <= 0 || deductionsVnd < 0 || netVnd < 0 || netVnd != grossVnd - deductionsVnd
                    || shipments.stream().map(MerchantCodStatement.Shipment::shipment).distinct().count()!=shipments.size()
                    || shipments.stream().mapToLong(MerchantCodStatement.Shipment::amountVnd).reduce(0,Math::addExact)!=grossVnd
                    || deductions.stream().map(Deduction::charge).distinct().count()!=deductions.size()
                    || deductions.stream().map(Deduction::evidence).distinct().count()!=deductions.size()
                    || deductions.stream().mapToLong(Deduction::amountVnd).reduce(0,Math::addExact)!=deductionsVnd
                    || events.isEmpty() || events.size() > (netVnd == 0 ? 2 : 4)
                    || events.stream().map(Event::reference).distinct().count()!=events.size()
                    || events.getFirst().stage() != Stage.PREPARED
                    || events.size() >= 2 && events.get(1).stage()!=Stage.APPROVED
                    || events.size() >= 3 && events.get(2).stage()!=Stage.PAYOUT_REQUESTED
                    || events.size() == 4 && events.getLast().resultReceipt()==null) throw invalid();
        }
        @Override public String toString() { return "SettlementHistory[redacted]"; }
    }

    private static boolean valid(UUID id) { return id != null && !id.equals(new UUID(0,0)); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("SETTLEMENT_HISTORY_UNAVAILABLE"); }
}
