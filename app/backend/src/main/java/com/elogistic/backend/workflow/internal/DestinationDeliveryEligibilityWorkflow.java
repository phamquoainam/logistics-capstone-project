package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts;
import com.elogistic.backend.dispatch.api.DestinationDeliveryEligibility;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Composes public ports within the one native-issued physical read/transaction.
 * Each owning source retains its private consistency checks through commit. */
public final class DestinationDeliveryEligibilityWorkflow implements DestinationDeliveryEligibility {
    private final DestinationDeliveryFacts physical;
    private final StationParcelReads labels;
    private final DestinationPhysicalChecks routing;
    private final DestinationRestrictionChecks restrictions;
    private final DestinationCurrentDeliveryChecks current;

    private final CodDispatchChecks cod;

    public DestinationDeliveryEligibilityWorkflow(DestinationDeliveryFacts physical,
            StationParcelReads labels, StationParcelRoutingReads routing,
            DeliveryRestrictionReads restrictions, DeliveryRestrictionReads.Policy expectedPolicy,
            CurrentDeliveryFacts current) {
        this(physical, labels, routing, restrictions, expectedPolicy, current, null);
    }

    DestinationDeliveryEligibilityWorkflow(DestinationDeliveryFacts physical,
            StationParcelReads labels, StationParcelRoutingReads routing,
            DeliveryRestrictionReads restrictions, DeliveryRestrictionReads.Policy expectedPolicy,
            CurrentDeliveryFacts current, CodDispatchChecks cod) {
        this.cod = cod;
        this.physical = Objects.requireNonNull(physical);
        this.labels = Objects.requireNonNull(labels);
        this.routing = new DestinationPhysicalChecks(routing);
        this.restrictions = new DestinationRestrictionChecks(restrictions, expectedPolicy);
        this.current = new DestinationCurrentDeliveryChecks(physical, current);
    }
    private static DestinationDeliveryFacts.Failure unavailable() {
        return new DestinationDeliveryFacts.Failure(DestinationDeliveryFacts.Code.ELIGIBILITY_UNAVAILABLE);
    }
    private static void input(UUID site, UUID parcel, UUID after, int limit) {
        if (!id(site) || parcel != null && !id(parcel) || after != null && !id(after)
                || parcel != null && after != null || limit < 1 || limit > 50)
            throw new DestinationDeliveryFacts.Failure(DestinationDeliveryFacts.Code.VALIDATION_FAILED);
    }
    private static boolean id(UUID value) { return value != null && !value.equals(new UUID(0, 0)); }
    private static boolean text(String value) {
        return value != null && !value.isBlank() && value.length() <= 160
                && value.chars().noneMatch(Character::isISOControl);
    }
    @Override public Page list(DestinationDeliveryFacts.Access access, UUID site, UUID parcel, UUID after, int limit) {
        input(site, parcel, after, limit);
        return physical.list(access, site, parcel, after, limit, view -> project(access, site, parcel, after, limit, false, view));
    }
    @Override public Detail detail(DestinationDeliveryFacts.Access access, UUID site, UUID parcel) {
        input(site, parcel, null, 1);
        if (parcel == null) throw new DestinationDeliveryFacts.Failure(DestinationDeliveryFacts.Code.VALIDATION_FAILED);
        return physical.detail(access, site, parcel, view -> {
            Page page = project(access, site, parcel, null, 1, true, view);
            if (page.items().size() != 1 || !parcel.equals(page.items().getFirst().parcelId())
                    || page.totalHeld() != 1 || page.nextAfter() != null) throw unavailable();
            return new Detail(SCHEMA, page.site(), page.items().getFirst());
        });
    }
    private Page project(DestinationDeliveryFacts.Access nativeAccess, UUID site, UUID exact, UUID after,
            int limit, boolean detail, DestinationDeliveryFacts.View view) {
        if (view == null) throw unavailable();
        var page = view.page();
        if (page == null || !DestinationDeliveryFacts.SCHEMA.equals(page.schemaVersion())
                || page.site() == null || !site.equals(page.site().id()) || !text(page.site().code())
                || !text(page.site().areaCode()) || !java.util.Set.of("STATION", "HUB").contains(Objects.toString(page.site().type(), ""))
                || page.site().version() < 1 || page.site().version() > 9007199254740991L
                || !page.matchesWindow(exact, after, limit) || page.items().stream().anyMatch(Objects::isNull)
                || page.total() > 9007199254740991L
                || detail && (page.items().size() != 1 || page.total() != 1 || page.nextAfter() != null)) throw unavailable();
        UUID previous = after;
        for (var row : page.items()) {
            if (!id(row.parcelId()) || !id(row.shipmentId()) || row.custodyVersion() < 1 || row.custodyVersion() > 9007199254740991L
                    || exact != null && !exact.equals(row.parcelId())
                    || previous != null && row.parcelId().toString().compareTo(previous.toString()) <= 0) throw unavailable();
            previous = row.parcelId();
        }
        if (page.nextAfter() != null && (!id(page.nextAfter()) || !page.nextAfter().equals(previous))) throw unavailable();
        var bindings = page.items().stream()
                .map(row -> new StationParcelReads.Binding(row.parcelId(), row.shipmentId())).toList();
        if (bindings.stream().anyMatch(b -> !id(b.parcelId()) || !id(b.shipmentId()))
                || new HashSet<>(bindings.stream().map(StationParcelReads.Binding::parcelId).toList()).size() != bindings.size())
            throw unavailable();
        var thread = Thread.currentThread(); boolean[] live = {true};
        var access = new StationParcelReads.Access() {
            private void active() { if (!live[0] || Thread.currentThread() != thread) throw unavailable(); }
            public void requireCurrent(Object resource) { active(); view.requireCurrent(resource); }
            public void requireHeld(StationParcelReads.Binding binding) {
                active(); if (!bindings.contains(binding)) throw unavailable();
                view.requireHeld(binding.parcelId(), binding.shipmentId());
            }
        };
        try {
            // Keep current-delivery and global Orders availability projections
            // live across the response and any exact reads of off-page COD siblings.
            return current.compose(nativeAccess, site, view, currentResult -> {
                if (!(currentResult instanceof DestinationCurrentDeliveryChecks.Verified verified)) throw unavailable();
                return restrictions.readAvailability(access, availability -> {
                    if (!(availability instanceof DeliveryRestrictionReads.SourceAvailable)) throw unavailable();
                    List<StationParcelReads.Label> source = bindings.isEmpty() ? List.of() : labels.labels(access, bindings);
                    if (source == null || source.size() != bindings.size() || verified.items().size() != bindings.size()) throw unavailable();
                    var items = new ArrayList<Item>();
                    var checked = new java.util.HashMap<List<StationParcelReads.Binding>, Boolean>();
                    for (int i = 0; i < bindings.size(); i++) {
                        var binding = bindings.get(i); var held = page.items().get(i);
                        var label = source.get(i); var delivery = verified.items().get(i);
                        if (label == null || !binding.parcelId().equals(label.parcelId())
                                || !binding.shipmentId().equals(label.shipmentId()) || !binding.equals(delivery.binding())
                                || !("AP-P-" + binding.parcelId().toString().replace("-", "")).equals(label.barcode())) throw unavailable();
                        // Pickup intake and Handback cannot authorize delivery, even for a complete COD group.
                        if (cod != null && !held.nonDeliveryReceipt() && !held.pickupArrival()) {
                            var group = cod.requiredGroup(access, binding);
                            if (group.isPresent()) {
                                var members = group.orElseThrow();
                                if (bindings.stream().anyMatch(b -> binding.shipmentId().equals(b.shipmentId())
                                        && !members.contains(b))) throw unavailable();
                                boolean complete = checked.computeIfAbsent(members, key ->
                                        new CodStationPool(cod, physical, routing, current)
                                                .complete(nativeAccess, view, verified, key));
                                List<Reason> reasons = complete ? List.of() : List.of(Reason.RESTRICTION_OUTSIDE_POLICY_SCOPE);
                                items.add(routing.read(view, binding, route -> assess(page.site(), held, label, route,
                                        reasons, delivery)));
                                continue;
                            }
                        }
                        items.add(routing.read(view, binding, route -> restrictions.read(access, binding,
                                result -> assess(page.site(), held, label, route, restrictionReasons(result), delivery))));
                    }
                    if (!page.equals(view.page())) throw unavailable();
                    return new Page(SCHEMA, page.site(), items, page.total(), page.nextAfter());
                });
            });
        } finally { live[0] = false; }
    }
    private static List<Reason> restrictionReasons(DestinationRestrictionChecks.Result restrictions) {
        var reasons = new ArrayList<Reason>();
        if (restrictions instanceof DestinationRestrictionChecks.Verified verified)
            verified.blockers().forEach(blocker -> reasons.add(Reason.valueOf(blocker.name())));
        else {
            var reason = ((DestinationRestrictionChecks.Unavailable) restrictions).reason();
            reasons.add(switch (reason) {
                case SOURCE_INCOMPLETE -> Reason.RESTRICTION_SOURCE_INCOMPLETE;
                case POLICY_INCOMPATIBLE -> Reason.RESTRICTION_POLICY_INCOMPATIBLE;
                case SOURCE_STALE -> Reason.RESTRICTION_SOURCE_STALE;
                case OUTSIDE_POLICY_SCOPE -> Reason.RESTRICTION_OUTSIDE_POLICY_SCOPE;
                case SOURCE_UNAVAILABLE, POLICY_UNAVAILABLE -> throw unavailable();
            });
        }
        return List.copyOf(reasons);
    }

    private static Item assess(DestinationDeliveryFacts.Site site, DestinationDeliveryFacts.Held held,
            StationParcelReads.Label label, DestinationPhysicalChecks.Result physical,
            List<Reason> restrictions, DestinationCurrentDeliveryChecks.Item delivery) {
        var reasons = new LinkedHashSet<Reason>(); BookedRoute route = null;
        boolean completePhysical = !(physical instanceof DestinationPhysicalChecks.Unavailable missing
                && missing.reason() == DestinationPhysicalChecks.Reason.PHYSICAL_SOURCE_INCOMPLETE);
        if (completePhysical) {
            if (held.receiving() == null && !held.pickupArrival()) reasons.add(Reason.NOT_RECEIVED);
            if ("HUB".equals(site.type())) reasons.add(Reason.INTERMEDIATE_SITE);
            if (!held.discrepancies().isEmpty()) reasons.add(Reason.OPEN_DISCREPANCY);
        }
        if (physical instanceof DestinationPhysicalChecks.Verified verified) {
            var original = verified.original();
            route = new BookedRoute(original.serviceCode(), original.datasetVersion(), original.destinationCode());
            verified.blockers().forEach(blocker -> reasons.add(Reason.valueOf(blocker.name())));
        } else reasons.add(Reason.valueOf(((DestinationPhysicalChecks.Unavailable) physical).reason().name()));
        reasons.addAll(restrictions);
        if (held.pickupArrival()) reasons.add(Reason.RESTRICTION_OUTSIDE_POLICY_SCOPE);
        delivery.blockers().forEach(blocker -> reasons.add(Reason.valueOf(blocker.name())));
        Status status = reasons.stream().anyMatch(Reason::blocking) ? Status.INELIGIBLE
                : reasons.isEmpty() ? Status.ELIGIBLE : Status.UNKNOWN;
        return new Item(held.parcelId(), held.shipmentId(), label.barcode(), held.custodyVersion(), route, status, List.copyOf(reasons));
    }
}
