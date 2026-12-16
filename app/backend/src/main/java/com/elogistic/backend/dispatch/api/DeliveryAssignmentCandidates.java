package com.elogistic.backend.dispatch.api;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Same-Site discovery only. A displayed candidate never authorizes an assignment. */
public interface DeliveryAssignmentCandidates {
    record Candidate(UUID accountId, String displayName) {
        public Candidate {
            if (accountId == null || accountId.equals(new UUID(0, 0)) || displayName == null
                || displayName.isBlank() || displayName.length() > 160
                || displayName.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("CANDIDATE_INVALID");
        }
    }
    record Page(List<Candidate> items, UUID nextAfter) {
        public Page {
            items = List.copyOf(items);
            var ids = new HashSet<UUID>();
            UUID previous = null;
            for (var item : items) {
                Objects.requireNonNull(item);
                if (!ids.add(item.accountId()) || previous != null
                    && previous.toString().compareTo(item.accountId().toString()) >= 0) throw new IllegalArgumentException("CANDIDATE_ORDER_INVALID");
                previous = item.accountId();
            }
            if (items.size() > 50 || nextAfter != null && (previous == null || !previous.equals(nextAfter))) {
                throw new IllegalArgumentException("CANDIDATE_CURSOR_INVALID");
            }
        }
    }
    Page list(DeliveryAssignments.OpsAccess access, UUID siteId, UUID after, int limit);
}
