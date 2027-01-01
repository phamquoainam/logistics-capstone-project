package com.elogistic.backend.finance.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Read-only projection. All amounts in VND. No internal identities, raw evidence or command keys. */
public record MerchantCodStatement(UUID organization, UUID settlement, LocalDate businessDate,
                                   List<Shipment> shipments, List<Deduction> deductions,
                                   long grossVnd, long deductionsVnd, long netVnd, Payment payment, UUID account) {
    public MerchantCodStatement(UUID organization, UUID settlement, LocalDate businessDate,
                                List<Shipment> shipments, List<Deduction> deductions,
                                long grossVnd, long deductionsVnd, long netVnd, Payment payment) {
        this(organization, settlement, businessDate, shipments, deductions, grossVnd, deductionsVnd, netVnd, payment, null);
    }

    /** Internal account binding is verified before projection. It is never part of the customer wire format. */
    public MerchantCodStatement forAccount(UUID accountId) {
        return new MerchantCodStatement(null, settlement, businessDate, shipments, deductions, grossVnd,
                deductionsVnd, netVnd, payment, accountId);
    }

    public enum Payment { NOT_REQUIRED, APPROVED, AWAITING_RESULT, FAILED, PAID }

    public record Shipment(UUID shipment, long amountVnd) {
        public Shipment {
            if (!valid(shipment) || amountVnd <= 0) throw invalid();
        }
        @Override public String toString() { return "StatementShipment[redacted]"; }
    }

    /** Only the charge reference authorized for this Merchant, never the internal approval proof. */
    public record Deduction(UUID charge, long amountVnd) {
        public Deduction {
            if (!valid(charge) || amountVnd <= 0) throw invalid();
        }
        @Override public String toString() { return "StatementDeduction[redacted]"; }
    }

    public MerchantCodStatement {
        shipments = List.copyOf(shipments);
        deductions = List.copyOf(deductions);
        if ((organization == null) == (account == null) || !valid(organization == null ? account : organization)
                || !valid(settlement) || businessDate == null || payment == null
                || grossVnd <= 0 || deductionsVnd < 0 || deductionsVnd > grossVnd || netVnd != grossVnd - deductionsVnd
                || (netVnd == 0) != (payment == Payment.NOT_REQUIRED)
                || shipments.stream().map(Shipment::shipment).distinct().count() != shipments.size()
                || deductions.stream().map(Deduction::charge).distinct().count() != deductions.size()
                || shipments.stream().mapToLong(Shipment::amountVnd).reduce(0, Math::addExact) != grossVnd
                || deductions.stream().mapToLong(Deduction::amountVnd).reduce(0, Math::addExact) != deductionsVnd)
            throw invalid();
    }

    private static boolean valid(UUID value) {
        return value != null && !value.equals(new UUID(0, 0));
    }
    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("STATEMENT_UNAVAILABLE");
    }
    @Override public String toString() { return "MerchantCodStatement[redacted]"; }
}
