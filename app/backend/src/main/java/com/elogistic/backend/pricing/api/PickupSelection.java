package com.elogistic.backend.pricing.api;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Private V88 snapshot. Only Choice is part of the sender's request. */
public record PickupSelection(UUID slotId, long slotVersion, String environment, String areaCode,
                              String serviceCode, String zoneId, String startsAt, String endsAt,
                              UUID stationId, long stationVersion, UUID coverageId, long coverageVersion,
                              String policyVersion, Long surchargeVnd) {
    private static final DateTimeFormatter MICRO = new DateTimeFormatterBuilder()
            .appendInstant(6).toFormatter(Locale.ROOT);

    public record Choice(UUID slotId, long slotVersion) {
        public Choice { requireVersion(slotId, slotVersion); }
    }

    /** Supplied by the authorized workflow, inside the current Network and V88 slot locks.
     * Verify exact coverage, schedule, unique receiving Station and available capacity for
     * this sender and route. Retain issuer checks until commit. Never deserialize from HTTP. */
    public interface Access {
        default Offer requirePickup(PilotQuotes.Route route, Choice requested) {
            throw new PilotQuoteFailure(PilotQuoteFailure.Code.PILOT_DISABLED);
        }
    }

    public record Offer(Choice choice, String serviceCode, ZoneId zone, Instant start, Instant end,
                        UUID stationId, long stationVersion, UUID coverageId, long coverageVersion) {
        public Offer {
            Objects.requireNonNull(choice);
            Objects.requireNonNull(zone);
            requireVersion(stationId, stationVersion);
            requireVersion(coverageId, coverageVersion);
            if (serviceCode == null || serviceCode.isBlank() || start == null || end == null
                    || !start.isBefore(end) || start.getNano()%1000 != 0 || end.getNano()%1000 != 0)
                throw invalid();
        }
        @Override public String toString() { return "PickupOffer[redacted]"; }
    }

    public PickupSelection {
        requireVersion(slotId, slotVersion);
        requireVersion(stationId, stationVersion);
        requireVersion(coverageId, coverageVersion);
        if (environment == null || environment.isBlank() || areaCode == null || areaCode.isBlank()
                || serviceCode == null || serviceCode.isBlank() || zoneId == null || zoneId.isBlank()
                || policyVersion == null || policyVersion.isBlank() || policyVersion.length() > 64
                || surchargeVnd == null || surchargeVnd < 0 || startsAt == null || endsAt == null)
            throw invalid();
        try {
            ZoneId.of(zoneId);
            var start = Instant.parse(startsAt);
            var end = Instant.parse(endsAt);
            if (!start.isBefore(end) || !MICRO.format(start).equals(startsAt)
                    || !MICRO.format(end).equals(endsAt)) throw invalid();
        } catch (java.time.DateTimeException ex) { throw invalid(); }
    }

    public static PickupSelection issue(Offer offer, String environment, String origin, String policy, long fee) {
        return new PickupSelection(offer.choice.slotId, offer.choice.slotVersion, environment, origin,
                offer.serviceCode, offer.zone.getId(), MICRO.format(offer.start), MICRO.format(offer.end),
                offer.stationId, offer.stationVersion, offer.coverageId, offer.coverageVersion, policy, fee);
    }

    public Choice choice() { return new Choice(slotId, slotVersion); }

    private static void requireVersion(UUID id, long version) {
        if (id == null || id.equals(new UUID(0, 0)) || version < 1) throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("PICKUP_SELECTION_INVALID");
    }
    @Override public String toString() { return "PickupSelection[redacted]"; }
}
