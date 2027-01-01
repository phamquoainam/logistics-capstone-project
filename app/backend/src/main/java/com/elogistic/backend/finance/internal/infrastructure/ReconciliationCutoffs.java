package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationAccess.Assignment;
import com.elogistic.backend.finance.api.CodReconciliationPreview.Summary;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Conflict;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Original;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Only the unified TEST composition uses this calendar. No client can supply an instant. */
final class ReconciliationCutoffs {
    private record Scope(UUID actor, UUID organization) {}
    private final ConcurrentHashMap<Scope,Summary> previews=new ConcurrentHashMap<>();
    private final boolean demo;

    ReconciliationCutoffs(boolean demo) { this.demo=demo; }

    private static Instant now(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant();
    }

    // An early close leaves the rest of that day to the next period. Unmatched debts carry
    // forward independently: the journal must never filter them by the new lower bound.
    static Instant start(JdbcTemplate jdbc,UUID organization,LocalDate date,ZoneId zone) {
        var midnight=date.atStartOfDay(zone).toInstant();
        var previous=jdbc.query("""
                SELECT business_date,ends_at FROM finance.cod_reconciliation_period
                 WHERE organization_id=? AND business_date<? ORDER BY business_date DESC LIMIT 1
                """,(rs,n)->{
            var end=rs.getTimestamp(2).toInstant();
            var prior=rs.getObject(1,LocalDate.class);
            return end.isBefore(prior.plusDays(1).atStartOfDay(zone).toInstant()) ? end : midnight;
        },organization,date);
        return previous.isEmpty()?midnight:previous.getFirst();
    }

    CodReconciliationDay window(JdbcTemplate jdbc,Assignment assignment,CodReconciliationDay daily,Original close) {
        var end=daily.cutoff();
        var start=start(jdbc,assignment.organizationId(),daily.date(),daily.zone());
        if (demo) {
            var now=now(jdbc);
            if (daily.date().equals(now.atZone(daily.zone()).toLocalDate())) {
                if (close==null) end=now;
                else {
                    var summary=previews.get(new Scope(assignment.actorId(),assignment.organizationId()));
                    if (summary==null || !summary.day().equals(daily.date()) || !summary.digest().equals(close.digest())
                            || summary.demoCutoff().isAfter(now)) throw new Conflict();
                    end=summary.demoCutoff();
                }
            }
        }
        return new CodReconciliationDay(daily.date(),daily.zone(),start,end);
    }

    void remember(Assignment assignment,Summary summary) {
        if (summary.demoCutoff()==null) return;
        var scope=new Scope(assignment.actorId(),assignment.organizationId());
        // A rolled-back read cannot issue a preview. Restart requires a fresh preview, never a fresh close.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                previews.merge(scope,summary,(a,b)->a.demoCutoff().isAfter(b.demoCutoff())?a:b);
            }
        });
    }
}
