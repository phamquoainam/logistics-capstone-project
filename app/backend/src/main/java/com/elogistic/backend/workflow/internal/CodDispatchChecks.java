package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.api.CourierCodCollections.BookedLoad;
import com.elogistic.backend.finance.api.CourierCodCollections.Money;
import com.elogistic.backend.orders.api.PendingCodBookings;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Orders and Finance predicates only. The consumer must independently verify
 * every physical, routing, terminal and assignment fact under one final Station. */
public final class CodDispatchChecks {
    private final PendingCodBookings.BeforeRelease orders;
    private final BusinessObligations.CodDispatch finance;
    private final String environment;

    public CodDispatchChecks(PendingCodBookings.BeforeRelease orders, BusinessObligations.CodDispatch finance,
                             String environment) {
        this.orders = Objects.requireNonNull(orders);
        this.finance = Objects.requireNonNull(finance);
        this.environment = environment;
    }

    /** Internal lookup across page boundaries. Empty means use the unchanged
     * non-COD checks. An exception is never a non-COD classification. */
    public Optional<List<Binding>> requiredGroup(StationParcelReads.Access access, Binding anchor) {
        local();
        validate(anchor);
        return orders.requiredGroup(access, anchor).map(items -> {
            var copy = List.copyOf(items);
            if (!copy.contains(anchor)) throw unavailable();
            exactShipment(copy);
            return copy;
        });
    }

    /** Only call with the full selected group and currently issued same-site proofs.
     * Run again for Assignment and Release, never rely on a pool page or cached result. */
    public void requireComplete(StationParcelReads.Access access, List<Binding> selected) {
        local();
        var items = List.copyOf(selected);
        var ids = exactShipment(items);
        var shipment = items.getFirst().shipmentId();
        var caller = Thread.currentThread();
        class Scope implements StationParcelReads.Access {
            Object holder;
            boolean live = true;
            boolean financeChecked;
            public void requireCurrent(Object actual) {
                if (!live || Thread.currentThread() != caller || actual == null
                        || holder != null && actual != holder) throw unavailable();
                access.requireCurrent(actual);
                holder = actual;
            }
            public void requireHeld(Binding b) {
                if (!items.contains(b)) throw unavailable();
                requireCurrent(holder);
                access.requireHeld(b);
            }
        }
        var scope = new Scope();
        try {
            var booking = orders.requireComplete(scope, environment, items);
            var selection = booking.selection();
            var edition = booking.personalAccountId() == null ? BusinessCodQuotePolicy.Edition.BUSINESS_COD_CASH_V1
                    : BusinessCodQuotePolicy.Edition.PERSONAL_COD_CASH_V1;
            if (!shipment.equals(booking.shipment()) || !ids.equals(booking.parcels())
                    || !environment.equals(selection.environment()) || !edition.name().equals(selection.policyVersion())
                    || selection.amountVnd() > edition.maximumVnd) throw unavailable();
            scope.requireCurrent(scope.holder);
            var bound = new BookedLoad(shipment, booking.organization(), booking.personalAccountId(), booking.quote(), booking.operation(),
                    environment, edition.name(), new Money(selection.amountVnd(), selection.currency()), ids);
            finance.requireUncollected(resource -> {
                scope.requireCurrent(resource);
                items.forEach(scope::requireHeld);
                scope.financeChecked = true;
                return bound;
            });
            if (!scope.financeChecked) throw unavailable();
            scope.requireCurrent(scope.holder);
        } finally {
            scope.live = false;
        }
    }

    void requireUncollected(PendingCodBookings.Booking booking,
                            com.elogistic.backend.orders.api.CourierDeliveryCompletions.Access actor) {
        local();
        var selection=booking.selection();
        if (!"TEST".equals(environment) || !environment.equals(actor.environment())
                || !environment.equals(selection.environment())) throw unavailable();
        var load=new BookedLoad(booking.shipment(),booking.organization(),booking.personalAccountId(),
                booking.quote(),booking.operation(),environment,selection.policyVersion(),
                new Money(selection.amountVnd(),selection.currency()),booking.parcels());
        finance.requireUncollected(holder->{ actor.requireCurrent(holder); return load; });
    }

    private void local() {
        if (!("LOCAL".equals(environment) || "TEST".equals(environment))) throw unavailable();
    }
    private static void validate(Binding b) {
        if (b == null || b.parcelId() == null || b.shipmentId() == null
                || b.parcelId().equals(new UUID(0, 0)) || b.shipmentId().equals(new UUID(0, 0))) throw unavailable();
    }
    private static List<UUID> exactShipment(List<Binding> items) {
        if (items.isEmpty()) throw unavailable();
        items.forEach(CodDispatchChecks::validate);
        var ids = items.stream().map(Binding::parcelId).sorted().toList();
        if (items.stream().anyMatch(b -> !b.shipmentId().equals(items.getFirst().shipmentId()))
                || ids.stream().distinct().count() != ids.size()) throw unavailable();
        return ids;
    }
    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_DISPATCH_UNAVAILABLE");
    }
}
