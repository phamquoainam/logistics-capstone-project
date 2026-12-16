package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** BC-244. Read-only view for the current leader. Never an assignment or collection capability. */
public interface PickupTeamReads {
    record Task(UUID assignmentId, Instant start, Instant end, String zone, int parcelCount) {
        public Task {
            if (assignmentId == null || assignmentId.equals(new UUID(0, 0)) || start == null || end == null
                    || !start.isBefore(end) || zone == null || zone.isBlank() || parcelCount < 1) throw unavailable();
            java.time.ZoneId.of(zone);
        }
        @Override public String toString() { return "TeamTask[redacted]"; }
    }
    record Member(String displayName, List<Task> tasks) {
        public Member {
            if (displayName == null || displayName.isBlank() || !displayName.equals(displayName.strip())
                    || displayName.codePoints().anyMatch(Character::isISOControl)) throw unavailable();
            tasks = List.copyOf(tasks);
        }
        @Override public String toString() { return "TeamMember[redacted]"; }
    }
    record Workload(String teamCode, Instant asOf, List<Member> members) {
        public Workload {
            if (teamCode == null || !teamCode.matches("[A-Z0-9][A-Z0-9_-]{0,31}") || asOf == null
                    || members == null || members.isEmpty()) throw unavailable();
            members = List.copyOf(members);
            var seen = new java.util.HashSet<UUID>();
            for (var member : members)
                for (var task : member.tasks()) if (!seen.add(task.assignmentId())) throw unavailable();
        }
        @Override public String toString() { return "PickupWorkload[redacted]"; }
    }
    private static IllegalStateException unavailable() { return new IllegalStateException("PICKUP_TEAM_UNAVAILABLE"); }

    Workload current(CourierAccess leader, UUID stationId);
}
