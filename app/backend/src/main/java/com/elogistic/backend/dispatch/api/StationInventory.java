package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** Current authorized Station/receiving-Hub custody, without accepting-actor filtering or business mutations. */
public interface StationInventory {
    interface Access {
        UUID accountId();
        void requireCurrent(Object physicalTransactionResource);
    }
    /** Site/code are current holder; acceptance/scan/time/provenance remain initial intake history. */
    record Held(UUID parcelId, UUID shipmentId, UUID siteId, String stationCode,
                UUID acceptanceId, UUID scanId, Instant occurredAt, String provenance, boolean pickup) {
        public Held(UUID parcelId, UUID shipmentId, UUID siteId, String stationCode,
                    UUID acceptanceId, UUID scanId, Instant occurredAt, String provenance) {
            this(parcelId, shipmentId, siteId, stationCode, acceptanceId, scanId, occurredAt, provenance, false);
        }
    }
    /** Inventory display only. Intake, sorting and manifest readers keep their original source set. */
    default <T> T readForDisplay(Access access, UUID siteId, Function<View,T> work) {
        return read(access, siteId, work);
    }
    record Page(List<Held> items, long total, UUID nextAfter) {
        public Page { items=List.copyOf(items); }
    }
    /** Issued only for the synchronous read callback; cannot be retained as authority. */
    interface View {
        void requireCurrent(Object physicalTransactionResource);
        void requireHeld(UUID parcelId, UUID shipmentId);
        Page list(UUID exactParcelId, UUID after, int limit);
        Optional<Held> find(UUID parcelId);
    }
    <T> T read(Access access, UUID siteId, Function<View,T> work);
    enum Code { VALIDATION_FAILED, AUTHORITY_REQUIRED, RESOURCE_NOT_FOUND, INVENTORY_UNAVAILABLE }
    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) { super(code.name());this.code=code; }
        public Code code() { return code; }
    }
}
