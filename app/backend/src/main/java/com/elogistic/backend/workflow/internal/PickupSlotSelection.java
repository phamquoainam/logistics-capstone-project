package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.LockedPickupNetwork;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.PickupWindowAccess;
import java.util.ArrayList;
import com.elogistic.backend.dispatch.api.PickupStationHours;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.BookedService;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.PublishedService;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.orders.api.FreshPickupBookings;
import com.elogistic.backend.pricing.api.PickupSelection;
import com.elogistic.backend.pricing.api.PilotQuotes;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Pure selection over owner-issued inputs. Never resolves an address or authorizes a Site read. */
final class PickupSlotSelection {
    private PickupSlotSelection() {}

    /**
     * Current configured Pickup slot and ALL Station candidates authorized for that slot.
     * The owner supplies the independent count before paging. No caller-selected subset.
     */
    record Offer(String datasetVersion, String areaCode, String serviceCode, Slot slot,
                 Instant effectiveFrom, Instant effectiveTo, long candidateCount, List<SiteDetail> stations) {
        Offer { stations = List.copyOf(stations); }
        @Override public String toString() { return "PickupOffer[redacted]"; }
    }

    record Decision(Ref coverage, Ref station, Slot slot) {
        boolean matches(Snapshot current) {
            return current != null && coverage.equals(current.coverage())
                    && station.equals(current.station()) && slot.equals(current.slot());
        }
    }

    /**
     * Use current sources under the owning locks at quote, booking, reschedule and assignment.
     * Never use a scheduling cutoff to block receiving after a genuine collection.
     */
    static Optional<Decision> select(BookedService route, PublishedService published, Slot requested,
                                     Offer current, Instant serverNow) {
        if (requested == null || serverNow == null || !serverNow.isBefore(requested.start())) return Optional.empty();
        return serviceWindow(route, published, requested, current, serverNow);
    }

    static Optional<Decision> serviceWindow(BookedService route, PublishedService published, Slot requested,
                                            Offer current, Instant serverNow) {
        return serviceWindow(route, published, requested, current, serverNow, false);
    }

    private static Optional<Decision> serviceWindow(BookedService route, PublishedService published, Slot requested,
                                                   Offer current, Instant serverNow, boolean continuousPickup) {
        if (route == null || published == null || requested == null || current == null || serverNow == null
                || !route.equals(published.booked()) || !requested.equals(current.slot())
                || !sameCode(route.datasetVersion(), current.datasetVersion())
                || !sameCode(route.originAreaCode(), current.areaCode())
                || !sameCode(route.serviceCode(), current.serviceCode())
                || route.destinationAreaCode() == null || route.destinationAreaCode().isBlank()
                || !serverNow.isBefore(requested.end())
                || !covers(current.effectiveFrom(), current.effectiveTo(), serverNow, requested)
                || current.candidateCount() != current.stations().size()) return Optional.empty();

        var coverage = published.validity();
        if (coverage == null || !valid(coverage.coverageId()) || coverage.publishedVersion() < 1
                || !covers(coverage.effectiveFrom(), coverage.effectiveTo(), serverNow, requested))
            return Optional.empty();

        var seen = new HashSet<UUID>();
        Ref receiver = null;
        for (SiteDetail site : current.stations()) {
            if (!valid(site.id()) || !seen.add(site.id()) || site.version() < 1
                    || !current.areaCode().equals(site.areaCode())) return Optional.empty();
            if (site.effectiveFrom() == null || serverNow.isBefore(site.effectiveFrom())
                    || !PickupStationHours.covers(site, requested.start(), requested.end(), continuousPickup)) continue;
            if (receiver != null || !requested.zone().getId().equals(site.timezone())) return Optional.empty();
            receiver = new Ref(site.id(), site.version());
        }
        if (receiver == null) return Optional.empty();
        return Optional.of(new Decision(new Ref(coverage.coverageId(), coverage.publishedVersion()), receiver, requested));
    }

    private static List<SiteDetail> stations(BookedService booked, CarrierNetworkReads network,
                                              CarrierNetworkReads.Access access) {
        access.requireNetworkFacts();
        var sites = new ArrayList<SiteDetail>();
        int size = 100;
        long total = -1;
        for (int page = 0; ; page++) {
            var query = new CarrierNetworkReads.SiteQuery("ACTIVE","STATION",booked.originAreaCode(),page,size);
            var batch = network.sites(access, query);
            if (batch == null || batch.page() != page || batch.size() != size || batch.total() <= 0
                    || (page > 0 && batch.total() != total)) throw unavailable();
            total = batch.total();
            if (batch.items().size() != Math.min(size, total - sites.size())) throw unavailable();
            sites.addAll(batch.items());
            if (sites.size() == total) break;
        }
        access.requireNetworkFacts();
        return sites;
    }

    static List<Slot> candidates(BookedService route,
            com.elogistic.backend.merchant.api.OperationsCoverageReads.Schedule schedule,
            CarrierNetworkReads network, CarrierNetworkReads.Access actor, UUID station, boolean continuousPickup) {
        if (schedule.slots().isEmpty()) return List.of();
        var sites = stations(route, network, actor);
        var results = new ArrayList<Slot>();
        for (var source : schedule.slots()) {
            if (station != null && !station.equals(source.stationId())) continue;
            if (source.capacity() < 1 || source.revision() > 9007199254740991L) throw unavailable();
            Slot slot;
            try {
                slot = new Slot(new Ref(source.id(), source.revision()), source.startsAt(),
                        source.endsAt(), ZoneId.of(source.zone()));
            } catch (java.time.DateTimeException invalid) {
                throw unavailable();
            }
            var offer = new Offer(route.datasetVersion(), route.originAreaCode(), route.serviceCode(),
                    slot, source.effectiveFrom(), source.effectiveTo(), sites.size(), sites);
            if ((!continuousPickup || actor instanceof PickupWindowAccess access && access.futureOnly())
                    && !schedule.observedAt().isBefore(slot.start())) continue;
            serviceWindow(route, schedule.publication(), slot, offer, schedule.observedAt(), continuousPickup)
                    .filter(d -> d.station().equals(new Ref(source.stationId(), source.stationVersion())))
                    .ifPresent(d -> results.add(slot));
        }
        return List.copyOf(results);
    }

    /** Inside withPickupNetwork, after the request lock. Never accept a prefiltered
     * list from the caller. The owning workflow rechecks before committing a command. */
    static Decision current(Object physical, LockedPickupNetwork locked, BookedService booked, Slot wanted,
                            CarrierNetworkReads network, CarrierNetworkReads.Access access) {
        return current(physical, locked, booked, wanted, network, access, false);
    }

    static Decision current(Object physical, LockedPickupNetwork locked, BookedService booked, Slot wanted,
                            CarrierNetworkReads network, CarrierNetworkReads.Access access, boolean continuousPickup) {
        if (physical == null || locked == null || booked == null || wanted == null
                || network == null || access == null) throw unavailable();
        access.requireNetworkFacts();
        var source = locked.current(physical);
        if (source == null || source.slot() == null || source.publication() == null
                || !booked.equals(source.publication().booked())) throw unavailable();
        var slot = source.slot();
        if (!wanted.ref().id().equals(slot.id()) || wanted.ref().version() != slot.revision()
                || !wanted.start().equals(slot.startsAt()) || !wanted.end().equals(slot.endsAt())
                || !wanted.zone().getId().equals(slot.zone()) || slot.capacity() < 1) throw unavailable();

        var sites = stations(booked, network, access);
        var checked = locked.current(physical);
        if (checked == null || !slot.equals(checked.slot()) || !source.publication().equals(checked.publication()))
            throw unavailable();
        var offer = new Offer(booked.datasetVersion(), booked.originAreaCode(), booked.serviceCode(), wanted,
                slot.effectiveFrom(), slot.effectiveTo(), sites.size(), sites);
        if (!(access instanceof com.elogistic.backend.merchant.api.OperationsCoverageReads.BookedPickupAccess)
                && (!continuousPickup || access instanceof PickupWindowAccess actor && actor.futureOnly())
                && !checked.observedAt().isBefore(wanted.start())) throw unavailable();
        var selected = serviceWindow(booked, checked.publication(), wanted, offer, checked.observedAt(), continuousPickup)
                .orElseThrow(PickupSlotSelection::unavailable);
        if (!selected.station().id().equals(slot.stationId())
                || selected.station().version() != slot.stationVersion()) throw unavailable();
        access.requireNetworkFacts();
        return selected;
    }

    /** Issuance and consumption use the same current sources. Never charge a second slot
     * for an already booked request during assignment, collection or receipt recovery. */
    static PickupSelection.Offer forPricing(Object resource, LockedPickupNetwork locked, BookedService service,
                                            PilotQuotes.Route route, PickupSelection.Choice choice,
                                            CarrierNetworkReads network, CarrierNetworkReads.Access actor,
                                            FreshPickupBookings orders, boolean continuousPickup) {
        if (resource == null || locked == null || service == null || route == null || choice == null
                || actor == null || orders == null || route.dropOffCode() != null
                || !sameCode(service.datasetVersion(), route.datasetVersion())
                || !sameCode(service.originAreaCode(), route.originCode())
                || !sameCode(service.destinationAreaCode(), route.destinationCode())) throw unavailable();
        actor.requireNetworkFacts();
        var source = locked.current(resource);
        if (source == null || source.slot() == null) throw unavailable();
        var slot = source.slot();
        var wanted = new Slot(new Ref(choice.slotId(), choice.slotVersion()), slot.startsAt(), slot.endsAt(),
                ZoneId.of(slot.zone()));
        var selected = current(resource, locked, service, wanted, network, actor, continuousPickup);
        orders.requireVacancy(resource, wanted.ref(), (physical, ref) -> {
            if (physical != resource || !wanted.ref().equals(ref)) throw unavailable();
            actor.requireNetworkFacts();
            var checked = locked.current(physical);
            if (checked == null || !slot.equals(checked.slot())
                    || !source.publication().equals(checked.publication())) throw unavailable();
        });
        actor.requireNetworkFacts();
        return new PickupSelection.Offer(choice, service.serviceCode(), wanted.zone(), wanted.start(), wanted.end(),
                selected.station().id(), selected.station().version(), selected.coverage().id(), selected.coverage().version());
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_OFFER_UNAVAILABLE");
    }

    private static boolean sameCode(String booked, String current) {
        return booked != null && !booked.isBlank() && booked.equals(current);
    }

    private static boolean valid(UUID id) { return id != null && !id.equals(new UUID(0, 0)); }

    private static boolean covers(Instant from, Instant to, Instant now, Slot slot) {
        return from != null && !now.isBefore(from) && !slot.start().isBefore(from)
                && (to == null || !slot.end().isAfter(to));
    }
}
