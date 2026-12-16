package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import com.elogistic.backend.dispatch.api.PickupStationHours;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.BookedService;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.PublishedService;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import java.time.Instant;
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
                    || !PickupStationHours.covers(site, requested.start(), requested.end())) continue;
            if (receiver != null) return Optional.empty();
            receiver = new Ref(site.id(), site.version());
        }
        if (receiver == null) return Optional.empty();
        return Optional.of(new Decision(new Ref(coverage.coverageId(), coverage.publishedVersion()), receiver, requested));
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
