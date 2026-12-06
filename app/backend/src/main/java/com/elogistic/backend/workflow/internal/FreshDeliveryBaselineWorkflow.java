package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignmentBaselines;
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
}
