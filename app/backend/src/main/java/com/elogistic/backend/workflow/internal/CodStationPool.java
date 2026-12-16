package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Internal group projection. Never return sibling identifiers, counts or amounts.
 * Keep each exact held view live until Orders and Finance have checked the group. */
final class CodStationPool {
    private final CodDispatchChecks cod;
    private final DestinationDeliveryFacts physical;
    private final DestinationPhysicalChecks routing;
    private final DestinationCurrentDeliveryChecks current;

    CodStationPool(CodDispatchChecks cod, DestinationDeliveryFacts physical,
                   DestinationPhysicalChecks routing, DestinationCurrentDeliveryChecks current) {
        this.cod = cod;
        this.physical = physical;
        this.routing = routing;
        this.current = current;
    }

    boolean complete(DestinationDeliveryFacts.Access actor, DestinationDeliveryFacts.View page,
                     DestinationCurrentDeliveryChecks.Verified delivery, List<Binding> group) {
        // Business preparation and label issuance admit at most five parcels.
        if (group.isEmpty() || group.size() > 5) throw unavailable();
        var views = new HashMap<Binding, DestinationDeliveryFacts.View>();
        for (var item : delivery.items()) {
            if (!group.contains(item.binding())) continue;
            if (!item.blockers().isEmpty() || !clear(page, item.binding())) return false;
            views.put(item.binding(), page);
        }
        if (views.isEmpty()) throw unavailable();
        var missing = group.stream().filter(b -> !views.containsKey(b)).toList();
        return withHeld(actor, page.page().site(), group, views, missing);
    }

    private boolean clear(DestinationDeliveryFacts.View view, Binding binding) {
        return routing.read(view, binding, result -> result instanceof DestinationPhysicalChecks.Verified verified
                && verified.blockers().isEmpty());
    }

    private boolean withHeld(DestinationDeliveryFacts.Access actor, DestinationDeliveryFacts.Site site,
                             List<Binding> group, Map<Binding, DestinationDeliveryFacts.View> views,
                             List<Binding> missing) {
        if (missing.isEmpty()) {
            var scope = new HeldScope(views);
            try {
                cod.requireComplete(scope, group);
                return true;
            } finally {
                scope.live = false;
            }
        }
        var next = missing.getFirst();
        // Exact LIST (not DETAIL) distinguishes a missing sibling from an authority failure.
        return physical.list(actor, site.id(), next.parcelId(), null, 1, view -> {
            var page = view.page();
            if (!site.equals(page.site()) || !DestinationDeliveryFacts.SCHEMA.equals(page.schemaVersion())
                    || !page.matchesWindow(next.parcelId(), null, 1)) throw unavailable();
            if (page.items().isEmpty()) return false;
            var row = page.items().getFirst();
            if (!next.equals(new Binding(row.parcelId(), row.shipmentId()))) throw unavailable();
            return current.compose(actor, site.id(), view, result -> {
                if (!(result instanceof DestinationCurrentDeliveryChecks.Verified verified)
                        || verified.items().size() != 1 || !next.equals(verified.items().getFirst().binding()))
                    throw unavailable();
                if (!verified.items().getFirst().blockers().isEmpty() || !clear(view, next)) return false;
                views.put(next, view);
                try {
                    return withHeld(actor, site, group, views, missing.subList(1, missing.size()));
                } finally {
                    views.remove(next);
                }
            });
        });
    }

    private static DestinationDeliveryFacts.Failure unavailable() {
        return new DestinationDeliveryFacts.Failure(DestinationDeliveryFacts.Code.ELIGIBILITY_UNAVAILABLE);
    }

    private static final class HeldScope implements StationParcelReads.Access {
        private final Map<Binding, DestinationDeliveryFacts.View> views;
        private final Thread owner = Thread.currentThread();
        private boolean live = true;
        private Object holder;

        HeldScope(Map<Binding, DestinationDeliveryFacts.View> views) {
            this.views = Map.copyOf(views);
        }

        public void requireCurrent(Object resource) {
            if (!live || Thread.currentThread() != owner || resource == null
                    || holder != null && holder != resource) throw unavailable();
            holder = resource;
            views.values().stream().distinct().forEach(view -> view.requireCurrent(resource));
        }

        public void requireHeld(Binding binding) {
            if (!live || Thread.currentThread() != owner || holder == null || !views.containsKey(binding))
                throw unavailable();
            views.get(binding).requireHeld(binding.parcelId(), binding.shipmentId());
        }
    }
}
