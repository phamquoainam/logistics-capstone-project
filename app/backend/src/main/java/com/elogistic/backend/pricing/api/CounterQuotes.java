package com.elogistic.backend.pricing.api;

import com.elogistic.backend.pricing.api.PilotQuotes.Line;
import com.elogistic.backend.pricing.api.PilotQuotes.Parcel;
import com.elogistic.backend.pricing.api.PilotQuotes.Route;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Station workflow only. Access locks the current revision, checks OPS admission and
 * verifies the Orders snapshot before projecting these non-personal pricing facts.
 * The issuer retains its independent authorization checks through commit. */
public interface CounterQuotes {
    record Input(UUID transaction, long version, UUID station, long stationVersion, UUID operator,
                 Route route, List<Parcel> parcels, byte[] inputMac) {
        public Input {
            for (var id : List.of(transaction, station, operator))
                if (id.equals(new UUID(0,0))) throw new IllegalArgumentException("COUNTER_ID_REQUIRED");
            Objects.requireNonNull(route);
            parcels = List.copyOf(parcels);
            if (version < 1 || stationVersion < 1 || parcels.isEmpty() || inputMac == null || inputMac.length != 32)
                throw new IllegalArgumentException("COUNTER_INPUT_REQUIRED");
            inputMac = inputMac.clone();
        }
        @Override public byte[] inputMac() { return inputMac.clone(); }
        @Override public String toString() { return "CounterQuoteInput[redacted]"; }
    }

    record Receipt(UUID id, String tariffVersion, List<Line> lines, long totalVnd,
                   Instant issuedAt, Instant expiresAt) {
        public Receipt { lines = List.copyOf(lines); }
        @Override public String toString() { return "CounterQuoteReceipt[redacted]"; }
    }

    interface Access {
        Input requireCurrent(Object resource);
    }

    Receipt issue(Access access, UUID operationKey);
    /** Read-only recovery. A missing receipt never authorizes issue or consumption. */
    Receipt recover(Access access, UUID operationKey);
    /** Joins the new Booking transaction. Replays must recover the committed Booking first. */
    Consumption consume(Access access, UUID quoteId, UUID shipmentId);

    record Consumption(Receipt receipt, Instant consumedAt) {}
}
