package com.elogistic.backend.pricing.api;

/** Minimal service metadata from an already-published immutable tariff; not repricing. */
public interface HistoricalTariffServices {
    interface Access { void requireCurrent(Object physicalTransactionResource); }
    record Service(String tariffVersion,String serviceCode) {}
    /** Workflow derives version from an admitted stored Booking, never a client authority claim. */
    Service get(Access access,String tariffVersion);
}
