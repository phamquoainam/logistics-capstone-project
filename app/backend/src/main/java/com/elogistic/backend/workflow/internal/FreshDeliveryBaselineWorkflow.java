package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignmentBaselines;
import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.api.CourierCodCollections.BookedLoad;
import com.elogistic.backend.finance.api.CourierCodCollections.Terms;
import com.elogistic.backend.orders.api.BusinessShipments.Shipment;
import com.elogistic.backend.workflow.internal.BusinessCodQuotePolicy.Policy;
import com.elogistic.backend.workflow.internal.BusinessCodQuotePolicy.Selection;
import java.time.Clock;
import java.util.function.Supplier;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Runs inside genuine Booking admission, after its fresh Orders/Finance writes. */
@Component
@Profile("customer & identity")
public final class FreshDeliveryBaselineWorkflow {
    private final TerminalDeliveryFacts terminal;
    private final DeliveryAssignmentBaselines assignments;

    public FreshDeliveryBaselineWorkflow(TerminalDeliveryFacts terminal, DeliveryAssignmentBaselines assignments) {
        this.terminal = terminal;
        this.assignments = assignments;
    }

    public void initializeFresh(UUID shipment, UUID operation) {
        terminal.initializeFresh(shipment, operation, assignments::initializeFresh);
    }

    /** Only after freight and the fresh Orders receipt. Never invoke on original-key replay. */
    Terms initializeFreshCod(UUID operation, Shipment booked, BusinessObligations.Access access,
                             Selection stored, String environment, Supplier<Policy> currentPolicy,
                             Clock clock, BusinessObligations.CodBookings finance) {
        if (!BusinessCodQuotePolicy.selection(booked.quote(), environment).equals(stored))
            throw new IllegalStateException("COD_FRESH_BOOKING_MISMATCH");
        var result = new java.util.concurrent.atomic.AtomicReference<Terms>();
        terminal.initializeFresh(booked.id(), operation, receipt -> {
            if (result.get() != null) throw new IllegalStateException("COD_DUPLICATE_INITIALIZATION");
            assignments.initializeFresh(receipt);
            result.set(finance.recordFresh((resource, reference) -> {
                var ids = booked.parcels().stream().map(p -> p.id()).toList();
                var terms = new Terms(reference, booked.id(), stored.amount(), stored.policy().edition().name(), ids);
                BusinessCodQuotePolicy.requireFreshTerms(resource, access, operation, receipt, booked,
                        currentPolicy.get(), stored, terms, clock.instant());
                return new BookedLoad(booked.id(), booked.organizationId(), stored.quoteId(), operation,
                        environment, terms.policyVersion(), terms.expected(), terms.bookedParcelIds());
            }));
        });
        if (result.get() == null) throw new IllegalStateException("COD_BASELINES_REQUIRED");
        return result.get();
    }
}
