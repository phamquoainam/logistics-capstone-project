package com.elogistic.backend.pricing.api;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;

/** LOCAL/TEST domestic Drop-off policy. The clock starts at complete physical acceptance. */
public enum RoadService {
    ROAD_ECO(3,"ARGO-ROAD-ECO-1"), ROAD_STANDARD(2,"ARGO-ROAD-TARIFF-1"), ROAD_EXPRESS(1,"ARGO-ROAD-EXPRESS-1");

    private final int days;
    private final String pilotVersion;
    RoadService(int days,String version) { this.days = days; this.pilotVersion=version; }
    /** Fixed historical pilot editions for the scoped reporting filters, never used to issue a price. */
    public String pilotVersion() { return pilotVersion; }
    /** V120 constrains published IDs to the same service-specific form. */
    public String publicationPrefix() { return "ARGO-" + name().replace('_','-') + "-"; }
    private String publishedPattern() { return publicationPrefix()+"[0-9A-F]{8}(-[0-9A-F]{4}){3}-[0-9A-F]{12}"; }
    public boolean publishedVersion(String version) {
        return version != null && version.matches(publishedPattern());
    }
    public String historyPattern() { return "^("+pilotVersion+"|"+publishedPattern()+")$"; }
    public static RoadService reported(String version) {
        for (var service:values()) if (service.pilotVersion.equals(version) || service.publishedVersion(version)) return service;
        throw new IllegalStateException("ANALYTICS_SERVICE_SOURCE_REQUIRED");
    }
    public int deliveryDays() { return days; }

    /** Reverse coverage is for returns only. No fallback to the base rate. */
    public void requireOutbound(PilotQuotes.Route route) {
        requireOutbound(route,false);
    }
    public void requireOutbound(PilotQuotes.Route route, boolean pickup) {
        if (pickup && "LOCAL".equals(route.classification()))
            throw new PilotQuoteFailure(PilotQuoteFailure.Code.UNSUPPORTED_ROUTE);
        if ("LOCAL".equals(route.classification())) {
            if (!new PilotQuotes.Route("ARGO-SIM-COVERAGE-1","SIM-A1","SIM-A3","LOCAL","SIM-DROP-A1").equals(route))
                throw new PilotQuoteFailure(PilotQuoteFailure.Code.UNSUPPORTED_ROUTE);
            return;
        }
        if (this!=ROAD_STANDARD && !new PilotQuotes.Route("ARGO-SIM-COVERAGE-1","SIM-A1","SIM-A2","INTRA",pickup ? null : "SIM-DROP-A1").equals(route))
            throw new PilotQuoteFailure(PilotQuoteFailure.Code.UNSUPPORTED_ROUTE);
    }

    /** Only for the approved daily 08–18 calendar, after current site checks. */
    public static boolean acceptsAt(Instant time, ZoneId zone) {
        var local = time.atZone(zone).toLocalTime();
        return !local.isBefore(LocalTime.of(8, 0)) && local.isBefore(LocalTime.of(18, 0));
    }

    public Instant firstAttemptDue(Instant acceptedAt, ZoneId stationZone) {
        if (!acceptsAt(acceptedAt, stationZone)) throw new IllegalArgumentException("STATION_CLOSED");
        return firstAttemptDueForReceipt(acceptedAt, stationZone);
    }

    /** A committed intake already passed its operating calendar. Keep the original SLA cutoff. */
    public Instant firstAttemptDueForReceipt(Instant acceptedAt, ZoneId stationZone) {
        var local = acceptedAt.atZone(stationZone);
        var time = local.toLocalTime();
        var date = local.toLocalDate().plusDays(time.isBefore(LocalTime.of(16, 0)) ? 0 : 1);
        return date.plusDays(days).atTime(18, 0).atZone(stationZone).toInstant();
    }
}
