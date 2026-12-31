package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Network input to slot selection. The caller still needs one authorized current Station
 * and the versioned area/service decision. Pickup time does not constrain a later return.
 */
public final class PickupStationHours {
    private static final Pattern INTERVAL = Pattern.compile("[0-9]{2}:[0-9]{2}-[0-9]{2}:[0-9]{2}");

    private PickupStationHours() {}

    /** Check the full half-open slot against the Station version and the local intervals from V45. */
    public static boolean covers(SiteDetail site, Instant start, Instant end) {
        return covers(site, start, end, false);
    }

    public static boolean covers(SiteDetail site, Instant start, Instant end, boolean continuousPickup) {
        if (site == null || site.id() == null || site.id().equals(new UUID(0, 0))
                || !"STATION".equals(site.type()) || !"ACTIVE".equals(site.state())
                || site.version() < 1 || site.timezone() == null || site.effectiveFrom() == null
                || start == null || end == null || !start.isBefore(end)
                || start.isBefore(site.effectiveFrom())
                || (site.effectiveTo() != null && end.isAfter(site.effectiveTo()))) return false;
        try {
            var zone = ZoneId.of(site.timezone());
            var from = start.atZone(zone);
            var until = end.atZone(zone);
            // Wall clock containment alone is ambiguous across an offset change.
            var change = zone.getRules().nextTransition(start);
            if (change != null && !change.getInstant().isAfter(end)) return false;
            // The last half-open slot belongs entirely to the start day, even when it ends at midnight.
            if (continuousPickup) return from.toLocalDate().equals(until.minusNanos(1).toLocalDate());
            if (!from.toLocalDate().equals(until.toLocalDate())) return false;

            var intervals = site.operatingHours().get(from.getDayOfWeek().name().substring(0, 3));
            if (intervals == null || intervals.size() > 2) return false;
            var coveredUntil = from.toLocalTime();
            LocalTime previousEnd = null;
            for (var interval : intervals) {
                if (interval == null || !INTERVAL.matcher(interval).matches()) return false;
                var open = LocalTime.parse(interval.substring(0, 5));
                var close = LocalTime.parse(interval.substring(6));
                if (!open.isBefore(close) || (previousEnd != null && open.isBefore(previousEnd))) return false;
                previousEnd = close;
                if (!open.isAfter(coveredUntil) && close.isAfter(coveredUntil)) coveredUntil = close;
            }
            return !coveredUntil.isBefore(until.toLocalTime());
        } catch (DateTimeException invalidNetworkHours) {
            return false;
        }
    }
}
