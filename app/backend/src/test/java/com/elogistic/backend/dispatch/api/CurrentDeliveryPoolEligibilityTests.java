package com.elogistic.backend.dispatch.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CurrentDeliveryPoolEligibilityTests {
    private static final UUID SITE = UUID.randomUUID();
    private static final StationParcelReads.Binding TARGET =
        new StationParcelReads.Binding(UUID.randomUUID(), UUID.randomUUID());
    private static final StationParcelReads.Binding OTHER =
        new StationParcelReads.Binding(UUID.randomUUID(), UUID.randomUUID());
    private static final List<StationParcelReads.Binding> REQUESTED = List.of(TARGET, OTHER);
    private static final Object TRANSACTION = new Object();

    @Test
    void onlyVerifiedNoneForExactBindingIsEligible() {
        var view = new TestView(new CurrentDeliveryFacts.Available(snapshot(
            List.of(fact(TARGET, noneAssignment(), noneDelivery()), fact(OTHER, noneAssignment(), noneDelivery()))
        )));

        var decision = evaluate(view, REQUESTED, TARGET);

        assertEquals(CurrentDeliveryPoolEligibility.Outcome.ELIGIBLE, decision.outcome());
        assertNull(decision.unavailableReason());
        assertEquals(2, view.currentChecks);
    }

    @Test
    void activeAssignmentBlocksPoolEligibility() {
        var view = new TestView(new CurrentDeliveryFacts.Available(snapshot(
            List.of(fact(TARGET, assigned(), noneDelivery()), fact(OTHER, noneAssignment(), noneDelivery()))
        )));

        var decision = evaluate(view, REQUESTED, TARGET);

        assertEquals(CurrentDeliveryPoolEligibility.Outcome.ACTIVE_ASSIGNMENT_PRESENT, decision.outcome());
    }

    @Test
    void terminalDeliveryBlocksPoolEligibility() {
        var view = new TestView(new CurrentDeliveryFacts.Available(snapshot(
            List.of(fact(TARGET, noneAssignment(), delivered()), fact(OTHER, noneAssignment(), noneDelivery()))
        )));

        var decision = evaluate(view, REQUESTED, TARGET);

        assertEquals(CurrentDeliveryPoolEligibility.Outcome.TERMINAL_DELIVERY_PRESENT, decision.outcome());
    }

    @Test
    void bothAssignmentAndDeliveryBlockersAreRetained() {
        var view = new TestView(new CurrentDeliveryFacts.Available(snapshot(
            List.of(fact(TARGET, assigned(), delivered()), fact(OTHER, noneAssignment(), noneDelivery()))
        )));

        var decision = evaluate(view, REQUESTED, TARGET);

        assertEquals(CurrentDeliveryPoolEligibility.Outcome.BOTH_BLOCKERS_PRESENT, decision.outcome());
    }

    @Test
    void unavailableFactsNeverBecomeEligible() {
        var reason = CurrentDeliveryFacts.UnavailableReason.SOURCE_UNAVAILABLE;
        var view = new TestView(new CurrentDeliveryFacts.Unavailable(reason));

        var decision = evaluate(view, REQUESTED, TARGET);

        assertEquals(CurrentDeliveryPoolEligibility.Outcome.FACTS_UNAVAILABLE, decision.outcome());
        assertEquals(reason, decision.unavailableReason());
        assertEquals(2, view.currentChecks);
    }

    @Test
    void availableSnapshotMustMatchTheExactRequestedBindings() {
        var view = new TestView(new CurrentDeliveryFacts.Available(snapshot(
            List.of(fact(OTHER, noneAssignment(), noneDelivery()))
        )));

        assertThrows(IllegalArgumentException.class, () -> evaluate(view, REQUESTED, TARGET));
    }

    private static CurrentDeliveryPoolEligibility.Decision evaluate(
        TestView view,
        List<StationParcelReads.Binding> requested,
        StationParcelReads.Binding binding
    ) {
        return CurrentDeliveryPoolEligibility.evaluate(view, TRANSACTION, SITE, requested, binding);
    }

    private static CurrentDeliveryFacts.Snapshot snapshot(List<CurrentDeliveryFacts.ParcelFact> items) {
        return new CurrentDeliveryFacts.Snapshot(
            CurrentDeliveryFacts.SCHEMA,
            SITE,
            new CurrentDeliveryFacts.Source(UUID.randomUUID(), 1),
            new CurrentDeliveryFacts.Source(UUID.randomUUID(), 1),
            items
        );
    }

    private static CurrentDeliveryFacts.ParcelFact fact(
        StationParcelReads.Binding binding,
        CurrentDeliveryFacts.Observation<CurrentDeliveryFacts.ActiveAssignment> assignment,
        CurrentDeliveryFacts.Observation<CurrentDeliveryFacts.Delivered> delivery
    ) {
        return new CurrentDeliveryFacts.ParcelFact(binding, assignment, delivery);
    }

    private static CurrentDeliveryFacts.Observation<CurrentDeliveryFacts.ActiveAssignment> noneAssignment() {
        return new CurrentDeliveryFacts.None<>();
    }

    private static CurrentDeliveryFacts.Observation<CurrentDeliveryFacts.Delivered> noneDelivery() {
        return new CurrentDeliveryFacts.None<>();
    }

    private static CurrentDeliveryFacts.Observation<CurrentDeliveryFacts.ActiveAssignment> assigned() {
        return new CurrentDeliveryFacts.Present<>(
            new CurrentDeliveryFacts.ActiveAssignment(UUID.randomUUID(), UUID.randomUUID(), SITE, 1)
        );
    }

    private static CurrentDeliveryFacts.Observation<CurrentDeliveryFacts.Delivered> delivered() {
        return new CurrentDeliveryFacts.Present<>(
            new CurrentDeliveryFacts.Delivered(UUID.randomUUID(), UUID.randomUUID(), Instant.now())
        );
    }

    private static final class TestView implements CurrentDeliveryFacts.View {
        private final CurrentDeliveryFacts.Result result;
        private int currentChecks;

        private TestView(CurrentDeliveryFacts.Result result) {
            this.result = result;
        }

        @Override
        public CurrentDeliveryFacts.Result result() {
            return result;
        }

        @Override
        public void requireCurrent(Object physicalTransactionResource) {
            assertSame(TRANSACTION, physicalTransactionResource);
            currentChecks++;
        }

        @Override
        public void requireBinding(StationParcelReads.Binding binding) {
            assertTrue(REQUESTED.contains(binding));
        }
    }
}
