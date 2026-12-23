package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.PendingCodBookings;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.pricing.api.BusinessQuotes.CodSelection;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** Issued-port fixtures only. No claim of database, funds or custody acceptance. */
final class StationCodFixture implements PendingCodBookings.BeforeRelease {
    final Object holder;
    final List<Binding> group;
    boolean nonCod, unavailable;
    int financeReads;
    StationParcelReads.Access escaped;

    StationCodFixture(Object holder, List<Binding> group) {
        this.holder = holder;
        this.group = List.copyOf(group);
    }

    CodDispatchChecks checks() {
        return new CodDispatchChecks(this, proof -> {
            var load = proof.apply(holder);
            assertEquals(group.getFirst().shipmentId(), load.shipmentId());
            financeReads++;
            if (unavailable) throw new IllegalStateException("FINANCE_UNAVAILABLE");
        }, "TEST");
    }

    public Optional<List<Binding>> requiredGroup(StationParcelReads.Access access, Binding anchor) {
        access.requireCurrent(holder);
        access.requireHeld(anchor);
        return nonCod ? Optional.empty() : Optional.of(group);
    }

    public PendingCodBookings.Booking requireComplete(StationParcelReads.Access access, String environment,
                                                        List<Binding> selected) {
        assertEquals("TEST", environment);
        assertEquals(group, selected);
        access.requireCurrent(holder);
        selected.forEach(access::requireHeld);
        escaped = access;
        var selection = new CodSelection(800000, "VND", "BUSINESS_COD_CASH_V1", environment,
                Instant.EPOCH, Instant.parse("2100-01-01T00:00:00Z"));
        return new PendingCodBookings.Booking(group.getFirst().shipmentId(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), selection, group.stream().map(Binding::parcelId).toList());
    }
}
