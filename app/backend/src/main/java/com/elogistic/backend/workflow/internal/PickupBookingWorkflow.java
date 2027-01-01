package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.api.PilotObligations;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.BookedService;
import com.elogistic.backend.orders.api.BusinessPreparations;
import com.elogistic.backend.orders.api.BusinessShipments;
import com.elogistic.backend.orders.api.FreshPickupBookings;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.PilotShipments;
import com.elogistic.backend.orders.api.SenderPickupRequests;
import com.elogistic.backend.orders.api.ShippingDrafts;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.pricing.api.BusinessQuotes;
import com.elogistic.backend.pricing.api.PickupPolicy;
import com.elogistic.backend.pricing.api.PickupSelection;
import com.elogistic.backend.pricing.api.PilotQuotes;
import com.elogistic.backend.pricing.api.RoadService;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Only enabled with all owning sources present. Joins the current sender transaction. */
@org.springframework.stereotype.Component
@org.springframework.context.annotation.Profile("customer & identity")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
        name="shipping.pilot.pickup-enabled", havingValue="true")
public final class PickupBookingWorkflow {
    /** The issuer verifies the current sender, service, exact preparation and authorized
     * origin/destination under live Identity and Merchant scope. Retain private checks to commit. */
    interface Sender extends OperationsCoverageReads.PickupAccess, CarrierNetworkReads.Access {
        BookedService requireRoute(Object resource, Ref preparation, PilotQuotes.Route route);
    }

    interface Personal extends Sender, ShippingDrafts.Access, PilotObligations.Access {}
    interface Business extends Sender, BusinessObligations.Access {
        BusinessPreparations.Access preparation();
    }

    private interface MerchantPricing extends BusinessQuotes.Access, BusinessObligations.Access {}
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private BusinessCodBooking merchantCod;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private PersonalCodBooking personalCod;

    private final PickupPolicy policy;
    private final SenderPickupRequests amendments;
    private final DataSource source;
    private final OperationsCoverageReads coverage;
    private final CarrierNetworkReads network;
    private final FreshPickupBookings requests;
    private final FreshDeliveryBaselineWorkflow delivery;
    private final PickupAssignmentHistory.Factory history;

    PickupBookingWorkflow(DataSource source, OperationsCoverageReads coverage, CarrierNetworkReads network,
                          FreshPickupBookings requests, FreshDeliveryBaselineWorkflow delivery,
                          PickupAssignmentHistory.Factory history, PickupPolicy policy,
                          SenderPickupRequests amendments) {
        this.amendments = Objects.requireNonNull(amendments);
        this.policy = Objects.requireNonNull(policy);
        this.source = Objects.requireNonNull(source);
        this.coverage = Objects.requireNonNull(coverage);
        this.network = Objects.requireNonNull(network);
        this.requests = Objects.requireNonNull(requests);
        this.delivery = Objects.requireNonNull(delivery);
        this.history = Objects.requireNonNull(history);
    }

    public record Window(UUID slotId, long slotVersion, Instant startsAt, Instant endsAt, String zoneId) {}
    public record Schedule(List<Window> items, int page, boolean hasMore) {}

    public boolean roadOptions() { return policy.roadOptions(); }

    private String pickupService(String code) {
        if (policy.service().equals(code)) return code;
        if (policy.roadOptions() && ("ROAD_ECO".equals(code) || "ROAD_EXPRESS".equals(code))) return code;
        throw unavailable();
    }

    private String scheduledService(PilotQuotes.Rules rules) {
        if (rules == null) throw unavailable();
        if (policy.tariffVersion().equals(rules.version())) return policy.service();
        for (var extra : List.of(RoadService.ROAD_ECO, RoadService.ROAD_EXPRESS))
            if (extra.pilotVersion().equals(rules.version())) return pickupService(extra.name());
        if (policy.roadOptions() && rules.local()!=null) {
            for (var service:RoadService.values())
                if (service.publishedVersion(rules.version())) return pickupService(service.name());
        }
        throw unavailable();
    }

    public Schedule schedule(ShippingDrafts.Access actor, ShippingDrafts.Draft draft, PilotQuotes.Route route,
                             PilotQuotes.Rules rules, int page) {
        return schedule(new PickupSender.Personal(source, actor, draft, route, null, scheduledService(rules)),
                new Ref(draft.id(), draft.version()), route, rules, page);
    }

    public Schedule schedule(BusinessPreparations.Access actor, BusinessPreparations.Draft draft,
                             PilotQuotes.Route route, PilotQuotes.Rules rules, int page) {
        return schedule(new PickupSender.Business(source, actor, draft, route, null, false, scheduledService(rules)),
                new Ref(draft.id(), draft.version()), route, rules, page);
    }

    private Schedule schedule(PickupSender sender, Ref draft, PilotQuotes.Route route,
                              PilotQuotes.Rules rules, int page) {
        var resource = joined();
        var service = sender.requireRoute(resource, draft, route);
        if (!scheduledService(rules).equals(service.serviceCode())) throw unavailable();
        return schedule(sender,sender,service,page,null);
    }

    Schedule schedule(OperationsCoverageReads.ScheduleAccess sender, CarrierNetworkReads.Access access,
                      BookedService service, int page, Snapshot current) {
        var resource = joined();
        var schedule = coverage.schedule(sender, service, policy.environment(), page);
        if (schedule == null || schedule.observedAt().isBefore(policy.startsAt())
                || !schedule.observedAt().isBefore(policy.endsAt())) throw unavailable();
        var candidates = PickupSlotSelection.candidates(service, schedule, network, access,
                current == null ? null : current.station().id(), coverage.continuousPickup());
        var refs = candidates.stream().map(Slot::ref).toList();
        var available = requests.vacancies(resource, policy.environment(), policy.version(), refs, (physical, slot) -> {
            if (physical != resource || !refs.contains(slot)) throw unavailable();
            sender.requireService(physical, service);
        });
        sender.requireService(resource, service);
        return new Schedule(candidates.stream().filter(s -> current == null
                        ? available.contains(s.ref()) : current.slot().ref().id().equals(s.ref().id())
                        ? s.ref().version() > current.slot().ref().version() : available.contains(s.ref()))
                .map(s -> new Window(s.ref().id(), s.ref().version(), s.start(), s.end(), s.zone().getId()))
                .toList(), page, schedule.hasMore());
    }

    public PickupManagement manage(ShippingDrafts.Access actor, PilotShipments.Shipment shipment) {
        var quote = shipment.quote();
        var sender = new SenderPickupRequests.Sender(shipment.accountId(),null,null,
                new Booking(new Ref(shipment.draftId(),shipment.draftVersion()),quote.id(),shipment.id()));
        return management(sender,quote.pickupSelection(),quote.route(),() -> {
            actor.requireCurrent();
            if (!actor.accountId().equals(shipment.accountId())) throw PickupManagement.denied();
        });
    }

    public PickupManagement manage(BusinessPreparations.Access actor, BusinessShipments.Shipment shipment) {
        var quote = shipment.quote();
        var sender = new SenderPickupRequests.Sender(shipment.creatorAccountId(),shipment.organizationId(),
                shipment.facilityId(),new Booking(new Ref(quote.preparationId(),quote.preparationVersion()),
                        quote.id(),shipment.id()));
        return management(sender,quote.pickupSelection(),quote.route(),() -> {
            actor.requireCurrent();
            var scope = actor.scope();
            scope.requireCurrent();
            if (!actor.actorAccountId().equals(sender.actor())
                    || !scope.context().organizationId().equals(sender.organization())
                    || !scope.permits("shipment.draft.read",sender.facility())
                    || !scope.permits("shipment.book",sender.facility())) throw PickupManagement.denied();
            scope.requireActiveFacility(sender.facility());
        });
    }

    private PickupManagement management(SenderPickupRequests.Sender sender, PickupSelection selection,
                                        PilotQuotes.Route route, Runnable admission) {
        admission.run();
        if (selection == null || route.dropOffCode()!=null) throw PickupManagement.denied();
        pickupService(selection.serviceCode());
        if (!policy.version().equals(selection.policyVersion())
                || !policy.environment().equals(selection.environment())) throw unavailable();
        return new PickupManagement(this,source,joined(),amendments,history,coverage,network,requests,
                sender,selection,route,admission);
    }

    public PilotQuotes.Access pricing(ShippingDrafts.Access actor, ShippingDrafts.Draft draft,
                                      PilotQuotes.Route route, PickupSelection.Choice choice) {
        return pricing(actor,draft,route,choice,null);
    }

    public PilotQuotes.Access pricing(ShippingDrafts.Access actor, ShippingDrafts.Draft draft,
                                         PilotQuotes.Route route, PickupSelection.Choice choice, RoadService service) {
        String code = service == null ? policy.service() : pickupService(service.name());
        return pricing(new PickupSender.Personal(source, actor, draft, route, choice, code), new Ref(draft.id(), draft.version()));
    }

    public BusinessQuotes.Access pricing(BusinessPreparations.Access actor, BusinessPreparations.Draft draft,
                                         PilotQuotes.Route route, PickupSelection.Choice choice) {
        return pricing(actor,draft,route,choice,null);
    }

    public BusinessQuotes.Access pricing(BusinessPreparations.Access actor, BusinessPreparations.Draft draft,
                                         PilotQuotes.Route route, PickupSelection.Choice choice, RoadService service) {
        String code = service == null ? policy.service() : pickupService(service.name());
        return pricing(new PickupSender.Business(source, actor, draft, route, choice, false, code), new Ref(draft.id(), draft.version()));
    }

    public PilotShipments.Shipment book(ShippingDrafts.Access actor, ShippingDrafts.Draft draft,
                                       PilotQuotes.Route route, PilotQuotes.Quote selected, UUID key,
                                       PilotQuotes quotes, PilotShipments shipments, PilotObligations finance) {
        if (!draft.id().equals(selected.draftId()) || draft.version() != selected.draftVersion()
                || !draft.accountId().equals(selected.accountId()) || !route.equals(selected.route())
                || selected.pickupSelection() == null) throw unavailable();
        var sender = new PickupSender.Personal(source, actor, draft, route, selected.pickupSelection().choice(), pickupService(selected.pickupSelection().serviceCode()));
        return personal(sender, new Ref(draft.id(), draft.version()), selected.id(), key, quotes, shipments, finance);
    }

    public BusinessShipments.Shipment book(BusinessPreparations.Access actor, BusinessPreparations.Draft draft,
                                          PilotQuotes.Route route, BusinessQuotes.Quote selected, UUID key,
                                          BusinessQuotes quotes, BusinessShipments shipments, BusinessObligations finance) {
        if (!draft.id().equals(selected.preparationId()) || draft.version() != selected.preparationVersion()
                || !draft.organizationId().equals(selected.organizationId()) || !Objects.equals(draft.facilityId(), selected.facilityId())
                || !route.equals(selected.route()) || selected.pickupSelection() == null
                || !actor.actorAccountId().equals(selected.creatorAccountId())) throw unavailable();
        var sender = new PickupSender.Business(source, actor, draft, route, selected.pickupSelection().choice(), true, pickupService(selected.pickupSelection().serviceCode()));
        return business(sender, new Ref(draft.id(), draft.version()), selected.id(), key, quotes, shipments, finance);
    }

    private final class Pricing implements PickupSelection.Access {
        private final Sender sender;
        private final Ref preparation;

        Pricing(Sender sender, Ref preparation) {
            this.sender = sender;
            this.preparation = preparation;
        }

        @Override public PickupSelection.Offer requirePickup(PilotQuotes.Route route, PickupSelection.Choice choice) {
            var resource = joined();
            var service = sender.requireRoute(resource, preparation, route);
            return coverage.withPickupNetwork(sender, service, choice.slotId(), choice.slotVersion(), locked ->
                    PickupSlotSelection.forPricing(resource, locked, service, route, choice, network, sender, requests,
                            coverage.continuousPickup()));
        }
    }

    PilotQuotes.Access pricing(Personal sender, Ref draft) {
        var pricing = new Pricing(sender, draft);
        return new PilotQuotes.Access() {
            public UUID accountId() { return sender.accountId(); }
            public void requireCurrent() { sender.requireCurrent(); }
            public void meaningfulAction() { sender.meaningfulAction(); }
            public PickupSelection.Offer requirePickup(PilotQuotes.Route route, PickupSelection.Choice choice) {
                requireCurrent();
                return pricing.requirePickup(route, choice);
            }
        };
    }

    BusinessQuotes.Access pricing(Business sender, Ref draft) {
        var pricing = new Pricing(sender, draft);
        return new MerchantPricing() {
            public UUID actorAccountId() { return sender.actorAccountId(); }
            public UUID requestId() { return sender.requestId(); }
            public UUID organizationId() { return sender.organizationId(); }
            public void requirePermission(String permission, UUID facility) { sender.requirePermission(permission, facility); }
            public void requireCurrent() {
                sender.requireCurrent();
                var access = sender.preparation();
                access.requireCurrent();
                if (!actorAccountId().equals(access.actorAccountId()) || !requestId().equals(access.requestId())
                        || !organizationId().equals(access.scope().context().organizationId())) throw unavailable();
            }
            public void meaningfulAction() { sender.preparation().meaningfulAction(); }
            public PickupSelection.Offer requirePickup(PilotQuotes.Route route, PickupSelection.Choice choice) {
                requireCurrent();
                return pricing.requirePickup(route, choice);
            }
        };
    }

    PilotShipments.Shipment personal(Personal sender, Ref draft, UUID quote, UUID key,
                                     PilotQuotes quotes, PilotShipments shipments, PilotObligations finance) {
        var actor = pricing(sender, draft);
        actor.requireCurrent();
        var prior = shipments.replay(sender, draft.id(), draft.version(), quote, key);
        if (prior.isPresent()) {
            if (prior.get().quote().pickupSelection() == null) throw unavailable();
            return prior.get();
        }
        shipments.requireBookable(sender, draft.id(), draft.version());
        var priced = quotes.get(actor, quote);
        return confirm(sender, draft, quote, key, priced.route(), priced.pickupSelection(), target -> {
            var consumed = quotes.consume(actor, quote, draft.id(), draft.version(), target);
            var booked = shipments.confirm(sender, draft.id(), draft.version(), quote, key, target, consumed);
            var unpaid = finance.recordUnpaid(sender, target, quote, booked.totalVnd());
            if (!sender.accountId().equals(booked.accountId()) || !booked.accountId().equals(unpaid.accountId())
                    || !target.equals(unpaid.shipmentId()) || !quote.equals(unpaid.quoteId())
                    || !"UNPAID".equals(unpaid.state()) || !"VND".equals(unpaid.currency())
                    || unpaid.amountVnd()!=priced.totalVnd() || booked.totalVnd()!=priced.totalVnd()
                    || !consumed.equals(booked.quote())) throw unavailable();
            return new Confirmed<>(booked, booked.id(), booked.parcels(), consumed.pickupSelection(),
                    consumed.codSelection() == null ? null : receipt -> {
                        if (personalCod == null) throw unavailable();
                        personalCod.record(key,booked,sender,receipt);
                    });
        });
    }

    BusinessShipments.Shipment business(Business sender, Ref draft, UUID quote, UUID key,
                                        BusinessQuotes quotes, BusinessShipments shipments, BusinessObligations finance) {
        var actor = pricing(sender, draft);
        actor.requireCurrent();
        var access = sender.preparation();
        var prior = shipments.replay(access, draft.id(), draft.version(), quote, key);
        if (prior.isPresent()) {
            if (prior.get().quote().pickupSelection() == null) throw unavailable();
            return prior.get();
        }
        var prepared = shipments.requireBookable(access, draft.id(), draft.version());
        var priced = quotes.get(actor, quote);
        return confirm(sender, draft, quote, key, priced.route(), priced.pickupSelection(), target -> {
            var consumed = quotes.consume(actor, quote, draft.id(), draft.version(), target);
            var booked = shipments.confirm(access, prepared, consumed, key, target);
            var unpaid = finance.recordUnpaid(sender, prepared.facilityId(), target, quote, booked.totalVnd());
            if (!sender.organizationId().equals(booked.organizationId()) || !booked.organizationId().equals(unpaid.organizationId())
                    || !Objects.equals(prepared.facilityId(), unpaid.facilityId()) || !Objects.equals(booked.facilityId(), unpaid.facilityId())
                    || !target.equals(unpaid.shipmentId()) || !quote.equals(unpaid.quoteId())
                    || !"UNPAID".equals(unpaid.state()) || !"VND".equals(unpaid.currency())
                    || unpaid.amountVnd()!=priced.totalVnd() || booked.totalVnd()!=priced.totalVnd()
                    || !consumed.equals(booked.quote())) throw unavailable();
            return new Confirmed<>(booked, booked.id(), booked.parcels(), consumed.pickupSelection(),
                    consumed.codSelection() == null ? null : receipt -> {
                        if (merchantCod == null) throw unavailable();
                        merchantCod.initialize(key,consumed,booked,sender,receipt);
                    });
        });
    }

    private record Confirmed<T>(T value, UUID id, List<PilotShipments.Parcel> parcels, PickupSelection selection,
                                java.util.function.Consumer<com.elogistic.backend.orders.api.TerminalDeliveryFacts.BookingView> cod) {}

    private <T> T confirm(Sender sender, Ref draft, UUID quote, UUID key, PilotQuotes.Route route,
                          PickupSelection selection, java.util.function.Function<UUID, Confirmed<T>> write) {
        if (selection == null || route.dropOffCode()!=null) throw unavailable();
        var holder = joined();
        var service = sender.requireRoute(holder, draft, route);
        if (service == null || !selection.serviceCode().equals(service.serviceCode())
                || !selection.areaCode().equals(service.originAreaCode())) throw unavailable();
        var request = new Ref(UUID.randomUUID(), 1);
        var target = UUID.randomUUID();
        try {
            return coverage.withPickupNetwork(sender, service, selection.slotId(), selection.slotVersion(), locked -> {
                var lock = PickupRequestLock.acquire(source, holder, request.id(), PickupRequestLock.Mode.CHANGE);
                var slot = new Slot(new Ref(selection.slotId(), selection.slotVersion()), Instant.parse(selection.startsAt()),
                        Instant.parse(selection.endsAt()), ZoneId.of(selection.zoneId()));
                var decision = PickupSlotSelection.current(holder, locked, service, slot, network, sender,
                        coverage.continuousPickup());
                if (!decision.station().equals(new Ref(selection.stationId(),selection.stationVersion()))
                        || !decision.coverage().equals(new Ref(selection.coverageId(),selection.coverageVersion()))) throw unavailable();
                var result = write.apply(target);
                if (!target.equals(result.id()) || !selection.equals(result.selection())) throw unavailable();
                var load = result.parcels().stream().map(p -> new Binding(p.id(),target)).toList();
                var expected = new Snapshot(request, new Booking(draft,quote,target), decision.coverage(),
                        decision.station(), slot, load);
                var proof = new PickupAssignmentHistory.FreshBooking() {
                    public void requireCurrent(Object resource, Snapshot actual) {
                        if (resource != holder || !expected.equals(actual)) throw unavailable();
                        lock.requireCurrent(holder,request.id(),PickupRequestLock.Mode.CHANGE);
                        sender.requireCurrent(holder);
                        sender.requireSlot(holder,service,slot.ref().id(),slot.ref().version());
                    }
                    public void requireNewBooking(Object resource, Snapshot actual) {
                        requireCurrent(resource,actual);
                        if (!service.equals(sender.requireRoute(holder,draft,route))) throw unavailable();
                    }
                };
                delivery.recordFreshPickup(lock, holder, key, expected, decision, proof, history, requests, result.cod());
                return result.value();
            });
        } catch (RuntimeException failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private ConnectionHolder joined() {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly() || holder.isRollbackOnly())
            throw unavailable();
        return holder;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_BOOKING_UNAVAILABLE");
    }
}
