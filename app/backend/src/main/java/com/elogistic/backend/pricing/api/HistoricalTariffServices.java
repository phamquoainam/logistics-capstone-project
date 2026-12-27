package com.elogistic.backend.pricing.api;

/** Minimal service metadata from an already-published immutable tariff; not repricing. */
public interface HistoricalTariffServices {
    interface Access { void requireCurrent(Object physicalTransactionResource); }
    record Service(String tariffVersion,String serviceCode) {}
    /** Workflow derives version from an admitted stored Booking, never a client authority claim. */
    static RoadService booked(HistoricalTariffServices tariffs,Runnable current,String version) {
        if ("ARGO-ROAD-TARIFF-1".equals(version)) return RoadService.ROAD_STANDARD;
        if (tariffs==null) throw new IllegalStateException("HISTORICAL_TARIFF_SERVICE_UNAVAILABLE");
        var binding=tariffs.get(resource->current.run(),version);
        if (!version.equals(binding.tariffVersion())) throw new IllegalStateException("TARIFF_VERSION_MISMATCH");
        return RoadService.valueOf(binding.serviceCode());
    }

    Service get(Access access,String tariffVersion);
}
