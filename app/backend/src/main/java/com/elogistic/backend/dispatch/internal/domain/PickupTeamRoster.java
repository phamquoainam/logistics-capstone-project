package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.time.Instant;
import java.util.*;

/** Versioned operator input. Neither a capacity calendar nor a grant source. */
public record PickupTeamRoster(String environment, long version, List<Shift> shifts) {
    public record Shift(String teamCode, Ref station, UUID leader, List<UUID> members, Instant start, Instant end) {
        public Shift {
            if (teamCode == null || !teamCode.matches("[A-Z0-9][A-Z0-9_-]{0,31}") || station == null
                    || leader == null || leader.equals(new UUID(0, 0)) || members == null || members.isEmpty()
                    || start == null || end == null || !start.isBefore(end)) throw invalid();
            members = members.stream().sorted(Comparator.comparing(UUID::toString)).toList();
            if (members.contains(leader) || members.contains(new UUID(0, 0))
                    || new HashSet<>(members).size() != members.size()) throw invalid();
        }
        public boolean active(Instant now) { return !now.isBefore(start) && now.isBefore(end); }
        public boolean covers(Slot slot) { return !slot.start().isBefore(start) && !slot.end().isAfter(end); }
        @Override public String toString() { return "PickupTeamShift[redacted]"; }
    }

    public PickupTeamRoster {
        if (!("TEST".equals(environment) || "LOCAL".equals(environment)) || version < 1
                || shifts == null || shifts.isEmpty()) throw invalid();
        shifts = shifts.stream().sorted(Comparator.comparing(Shift::start)).toList();
        var teams = new HashMap<String, Instant>();
        var people = new HashMap<UUID, Instant>();
        for (var shift : shifts) {
            exclusive(teams, shift.teamCode(), shift);
            exclusive(people, shift.leader(), shift);
            for (var member : shift.members()) exclusive(people, member, shift);
        }
    }

    private static <T> void exclusive(Map<T, Instant> until, T key, Shift shift) {
        var previous = until.put(key, shift.end());
        if (previous != null && shift.start().isBefore(previous)) throw invalid();
    }

    public Shift select(UUID leader, UUID station, Instant now) {
        return shifts.stream().filter(shift -> shift.leader().equals(leader)
                && shift.station().id().equals(station) && shift.active(now)).findFirst().orElseThrow(ScopeChanged::new);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("PICKUP_TEAM_ROSTER_INVALID"); }
    @Override public String toString() { return "PickupTeamRoster[redacted]"; }
}
