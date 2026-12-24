package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import java.time.Instant;
import java.util.UUID;

/** Station and Cashier come from the issuer. Neither is selected by the form. */
public interface CashierOpenings {
    record Desk(Reference shift, Reference assignment, Instant start, Instant end, boolean open) {
        @Override public String toString() { return "OpeningDesk[redacted]"; }
    }
    record Receipt(Reference shift, Reference assignment, Instant recordedAt) {
        @Override public String toString() { return "OpeningReceipt[redacted]"; }
    }

    Desk current(CashierShiftAccess proof, UUID cashier, UUID station);
    Receipt confirm(CashierShiftAccess proof, UUID cashier, UUID station, UUID key, Reference shift, Reference assignment);
    Receipt receipt(CashierShiftAccess proof, UUID cashier, UUID station, UUID key, Reference shift, Reference assignment);
}
