package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** BC-077. Only projections for the authorized receiving clerk. */
public interface StationHandbackInbox {
    Page pending(OpsAccess actor, UUID station, Cursor cursor, int limit);
    Detail detail(OpsAccess actor, UUID station, UUID confirmation);

    UUID scan(OpsAccess actor, UUID station, ScanLookup lookup);
    UUID recoverScan(OpsAccess actor, UUID station, ScanLookup lookup);

    StationReceipt confirm(OpsAccess actor, UUID station, ConfirmationLookup lookup);
    StationReceipt recoverConfirmation(OpsAccess actor, UUID station, ConfirmationLookup lookup);

    record ConfirmationLookup(long stationVersion, UUID confirmation, UUID shipment, UUID key,
                              List<UUID> scanIds, boolean confirmed) {
        public ConfirmationLookup { scanIds = List.copyOf(scanIds); }
        @Override public String toString() { return "HandbackConfirmation[redacted]"; }
    }
    record StationReceipt(UUID receipt, int count) {
        public StationReceipt {
            if (receipt == null || receipt.equals(new UUID(0, 0)) || count < 1)
                throw new IllegalStateException("HANDBACK_EVIDENCE_REQUIRED");
        }
    }

    record ScanLookup(long stationVersion, UUID confirmation, UUID shipment, UUID parcel, UUID key, String label) {
        @Override public String toString() { return "StationScanLookup[redacted]"; }
    }

    record Cursor(UUID after, long stationVersion) {
        public Cursor {
            if (after == null || after.equals(new UUID(0, 0)) || stationVersion < 1) throw new IllegalArgumentException("VALIDATION_FAILED");
        }
    }
    record Summary(UUID confirmation, UUID shipment, int count, Instant confirmedAt) {}
    record Parcel(UUID parcel, UUID scan, Instant scannedAt) {}
    record Detail(long stationVersion, Summary summary, List<Parcel> parcels) {
        public Detail { parcels = List.copyOf(parcels); }
        @Override public String toString() { return "HandbackDetail[redacted]"; }
    }
    record Page(long stationVersion, List<Summary> items, Cursor next) {
        public Page { items = List.copyOf(items); }
        @Override public String toString() { return "HandbackPage[redacted]"; }
    }
}
