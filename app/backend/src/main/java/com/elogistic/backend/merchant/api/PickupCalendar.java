package com.elogistic.backend.merchant.api;

import com.elogistic.backend.identity.api.admin.AdminCommandContext;
import com.elogistic.backend.identity.api.admin.AdminReadContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Station-local service calendar. Existing reservations retain their original slot revision. */
public interface PickupCalendar {
    record Slot(UUID id, long version, String datasetVersion, String areaCode, String serviceCode,
                Instant startsAt, Instant endsAt, int capacity, int booked) {}
    record Day(UUID stationId, long stationVersion, LocalDate date, String zoneId,
               long closureVersion, boolean closed, List<Slot> slots) {
        public Day { slots = List.copyOf(slots); }
    }
    sealed interface Change permits Closure, Window {
        long stationVersion();
        LocalDate date();
        long expectedVersion();
        String reason();
    }
    record Closure(long stationVersion, LocalDate date, long expectedVersion, String reason, boolean closed)
        implements Change {}
    record Window(long stationVersion, LocalDate date, long expectedVersion, String reason, UUID slotId,
                  String datasetVersion, String areaCode, String serviceCode, Instant startsAt, Instant endsAt,
                  int capacity) implements Change {}
    record Receipt(UUID operationId, UUID targetId, long committedVersion, boolean replayed) {}

    Day read(AdminReadContext actor, UUID stationId, LocalDate date);
    Receipt write(AdminCommandContext actor, UUID stationId, UUID key, Change change);
}
