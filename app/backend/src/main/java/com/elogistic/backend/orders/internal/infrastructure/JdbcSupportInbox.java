package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.SupportTickets.DeskPage;
import com.elogistic.backend.orders.api.SupportTickets.Inbox;
import com.elogistic.backend.orders.internal.domain.SupportCasePolicy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Called after current grant verification and inside the assignment lock. */
final class JdbcSupportInbox {
    private JdbcSupportInbox() {}

    static boolean valid(Inbox filters, boolean business) {
        var categories = business ? SupportCasePolicy.ORGANIZATION_CATEGORIES : SupportCasePolicy.PERSONAL_CATEGORIES;
        return filters != null && (filters.mine() || "UNASSIGNED".equals(filters.box()))
                && (filters.state() == null || SupportCasePolicy.STATES.contains(filters.state())
                    || Set.of("OPEN", "REVIEW").contains(filters.state()))
                && (filters.category() == null || categories.contains(filters.category()))
                && (filters.code() == null || filters.code().matches("(?i)(?:AP-(?:OS)?T-)?[0-9a-f]{4,32}"))
                && (filters.linked() == null || filters.mine() && ("SHIPMENT".equals(filters.linked())
                    || business && "CLAIM".equals(filters.linked())))
                && (filters.deadline() == null || Set.of("PUBLISHED", "OVERDUE").contains(filters.deadline()));
    }

    static <T,S> DeskPage<S> read(JdbcTemplate jdbc, UUID organization, UUID actor, int page, Inbox filters,
                                  boolean slaEnabled, Instant now, RowMapper<T> mapper, Function<T,S> summary) {
        boolean business = organization != null;
        String source = business ? "orders.organization_support_" : "orders.personal_support_";
        String assignment = business ? "orders.organization_support_case_assignment" : "orders.personal_support_assignment";
        var args = new ArrayList<Object>();
        String sql = " FROM " + source + "ticket t LEFT JOIN " + assignment + " a ON a.ticket_id=t.id AND a.state='ACTIVE'"
                + (business ? " AND a.organization_id=t.organization_id WHERE t.organization_id=?" : " AND a.owner_id=t.owner_id WHERE TRUE");
        if (business) args.add(organization);
        if (filters.mine()) {
            sql += business ? " AND a.assignee_account_id=?" : " AND a.assignee_id=?";
            args.add(actor);
        } else sql += " AND t.state='NEW' AND a.id IS NULL";
        if ("REVIEW".equals(filters.state())) sql += " AND t.state='RESOLVED' AND t.review_pending";
        else if ("OPEN".equals(filters.state())) sql += " AND t.state NOT IN ('RESOLVED','CLOSED')";
        else if (filters.state() != null) { sql += " AND t.state=?"; args.add(filters.state()); }
        if (filters.category() != null) { sql += " AND t.category=?"; args.add(filters.category()); }
        if (filters.code() != null) { sql += " AND strpos(lower(t.code),lower(?))>0"; args.add(filters.code()); }
        if (filters.shipmentId() != null) { sql += " AND t.shipment_id=?"; args.add(filters.shipmentId()); }

        if (filters.linked() != null) sql += " AND t.kind='SHIPMENT'";
        if ("CLAIM".equals(filters.linked())) {
            sql += " AND EXISTS (SELECT 1 FROM orders.organization_claim_intake c WHERE c.ticket_id=t.id"
                    + " AND c.organization_id=t.organization_id AND c.shipment_id=t.shipment_id)";
        }
        String order = "t.updated_at DESC,t.id";
        if (filters.deadline() != null) {
            if (!slaEnabled) return new DeskPage<>(java.util.List.of(),page,20,false,0);
            // Only NEW awaits a first response. START is mandatory and public. REOPEN restarts resolution only.
            String messages = source + "message m WHERE m.ticket_id=t.id AND m.ticket_version<=t.version";
            sql += " AND t.state NOT IN ('RESOLVED','CLOSED') AND EXISTS (SELECT 1 FROM " + messages
                    + " AND m.ticket_version=1 AND m.sla_policy_version=?)";
            args.add(JdbcTicketSla.VERSION);
            String due = "CASE WHEN t.state='NEW' THEN t.created_at + " + JdbcTicketSla.POLICY.responseTarget().toSeconds()
                    + " * interval '1 second' ELSE coalesce((SELECT max(m.created_at) FROM " + messages
                    + " AND m.event_type='REOPEN' AND m.author_kind='SUPPORT'),t.created_at) + "
                    + JdbcTicketSla.POLICY.resolutionTarget().toSeconds() + " * interval '1 second' END";
            if ("OVERDUE".equals(filters.deadline())) { sql += " AND (" + due + ")<?"; args.add(Timestamp.from(now)); }
            order = due + ",t.id";
        }
        long total = jdbc.queryForObject("SELECT count(*)" + sql, Long.class, args.toArray());
        args.add(page * 20);
        var rows = jdbc.query("SELECT t.*" + sql + " ORDER BY " + order + " LIMIT 20 OFFSET ?", mapper, args.toArray());
        return new DeskPage<>(rows.stream().map(summary).toList(), page, 20, total > (page+1)*20L, total);
    }
}
