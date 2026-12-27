package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.SupportTickets;
import com.elogistic.backend.orders.internal.domain.SupportCasePolicy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Reconstruct clocks from immutable public events up to the authorized ticket revision. */
record JdbcTicketSla(Instant responseDueAt, SupportTickets.Sla details) {
    private static final SupportCasePolicy.SlaPolicy POLICY = new SupportCasePolicy.SlaPolicy(
            "SUPPORT-SLA-LOCAL-V1", "1.0.0", Duration.ofHours(24), Duration.ofHours(72));
    static final String VERSION = POLICY.reference() + "@" + POLICY.version();
    static final JdbcTicketSla UNPUBLISHED = new JdbcTicketSla(null, null);

    static JdbcTicketSla read(JdbcTemplate jdbc, boolean business, UUID ticket, UUID scope,
                              Instant createdAt, long version, Instant now) {
        String source = business ? "orders.organization_support_message WHERE organization_id=?"
                : "orders.personal_support_message WHERE owner_id=?";
        String sql = "SELECT sla_policy_version,ticket_version,event_type,author_kind,created_at FROM " + source
                + " AND ticket_id=? AND ticket_version<=? ORDER BY ticket_version";
        return jdbc.query(sql, rows -> {
            if (!rows.next() || rows.getLong(2) != 1 || !createdAt.equals(rows.getTimestamp(5).toInstant()))
                throw new IllegalStateException("SUPPORT_SLA_SOURCE_UNAVAILABLE");
            if (rows.getString(1) == null) return UNPUBLISHED;
            if (!VERSION.equals(rows.getString(1))) throw new IllegalStateException("SUPPORT_SLA_POLICY_UNAVAILABLE");
            var targets = SupportCasePolicy.startSla(POLICY, createdAt);
            Instant responded = null, resolved = null, previous = createdAt;
            long revision = 1;
            while (rows.next()) {
                String event = rows.getString(3);
                Instant at = rows.getTimestamp(5).toInstant();
                if (rows.getLong(2) != ++revision || at.isBefore(previous))
                    throw new IllegalStateException("SUPPORT_SLA_SOURCE_INVALID");
                previous = at;
                if (!"SUPPORT".equals(rows.getString(4))) continue;
                if (responded == null && SupportCasePolicy.firstResponseEvent(event, true, true)) responded = at;
                if ("RESOLVE".equals(event)) resolved = at;
                if ("REOPEN".equals(event)) {
                    targets = SupportCasePolicy.reopenSla(targets, at);
                    resolved = null;
                }
            }
            if (revision != version) throw new IllegalStateException("SUPPORT_SLA_SOURCE_UNAVAILABLE");
            return new JdbcTicketSla(targets.responseDueAt(), new SupportTickets.Sla(
                    VERSION, targets.resolutionCycleStartedAt(), targets.resolutionDueAt(), responded, resolved,
                    SupportCasePolicy.responseSla(targets, responded, now).name(),
                    SupportCasePolicy.resolutionSla(targets, resolved, now).name()));
        }, scope, ticket, version);
    }
}
