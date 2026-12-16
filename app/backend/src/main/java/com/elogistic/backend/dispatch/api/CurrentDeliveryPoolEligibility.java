package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Evaluates only the assignment and terminal-delivery predicates for a pool row. */
public final class CurrentDeliveryPoolEligibility {
    public enum Outcome {
        ELIGIBLE,
        ACTIVE_ASSIGNMENT_PRESENT,
        TERMINAL_DELIVERY_PRESENT,
        BOTH_BLOCKERS_PRESENT,
        FACTS_UNAVAILABLE
    }

    public record Decision(Outcome outcome, CurrentDeliveryFacts.UnavailableReason unavailableReason) {
        public Decision {
            Objects.requireNonNull(outcome);
            if ((outcome == Outcome.FACTS_UNAVAILABLE) != (unavailableReason != null)) {
                throw new IllegalArgumentException("DELIVERY_FACT_DECISION_INVALID");
            }
        }
    }

    private CurrentDeliveryPoolEligibility() {}

    public static Decision evaluate(
        CurrentDeliveryFacts.View view,
        Object physicalTransactionResource,
        UUID requestedSiteId,
        List<StationParcelReads.Binding> exactBindings,
        StationParcelReads.Binding binding
    ) {
        Objects.requireNonNull(view, "DELIVERY_FACT_VIEW_REQUIRED");
        Objects.requireNonNull(physicalTransactionResource, "DELIVERY_FACT_TRANSACTION_REQUIRED");
        requireId(requestedSiteId, "DELIVERY_FACT_SITE_REQUIRED");
        Objects.requireNonNull(binding, "DELIVERY_FACT_BINDING_REQUIRED");

        var requested = List.copyOf(exactBindings);
        if (requested.size() > 50 || !requested.contains(binding)) {
            throw new IllegalArgumentException("DELIVERY_FACT_BINDINGS_INVALID");
        }

        view.requireCurrent(physicalTransactionResource);
        var result = Objects.requireNonNull(view.result(), "DELIVERY_FACT_RESULT_REQUIRED");
        Decision decision;
        if (result instanceof CurrentDeliveryFacts.Unavailable unavailable) {
            decision = new Decision(Outcome.FACTS_UNAVAILABLE, unavailable.reason());
        } else {
            var snapshot = ((CurrentDeliveryFacts.Available) result).snapshot();
            snapshot.requireExactRequest(requestedSiteId, requested);
            view.requireBinding(binding);
            var fact = snapshot.items().stream()
                .filter(item -> item.binding().equals(binding))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("DELIVERY_FACT_BINDING_MISSING"));
            boolean assigned = fact.assignment() instanceof CurrentDeliveryFacts.Present<?>;
            boolean delivered = fact.terminalDelivery() instanceof CurrentDeliveryFacts.Present<?>;
            var outcome = assigned
                ? (delivered ? Outcome.BOTH_BLOCKERS_PRESENT : Outcome.ACTIVE_ASSIGNMENT_PRESENT)
                : (delivered ? Outcome.TERMINAL_DELIVERY_PRESENT : Outcome.ELIGIBLE);
            decision = new Decision(outcome, null);
        }

        view.requireCurrent(physicalTransactionResource);
        return decision;
    }

    private static void requireId(UUID id, String error) {
        if (id == null || id.equals(new UUID(0, 0))) throw new IllegalArgumentException(error);
    }
}
