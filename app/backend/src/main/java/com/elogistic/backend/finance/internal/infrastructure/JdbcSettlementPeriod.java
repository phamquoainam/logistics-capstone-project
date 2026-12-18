package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementPreview;
import com.elogistic.backend.finance.api.CodSettlementAccess.Action;
import com.elogistic.backend.finance.api.CodSettlementAccess.Operation;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.*;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** DEC-19 source checks inside the original Finance transaction. No writes or default bean. */
final class JdbcSettlementPeriod implements CodSettlementPreview {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final ZoneId zone;
    private final Balances balances;

    /** Allocation history and approved deductions must both be complete under the same resource.
     * Their owners keep private locks and recheck their evidence through transaction completion. */
    interface Balances {
        Ledger locked(Object resource, Period period);
    }

    record Ledger(Map<UUID,Allocation> allocations, Deductions deductions) {
        Ledger {
            allocations = Map.copyOf(allocations);
            Objects.requireNonNull(deductions);
        }
        @Override public String toString() { return "SettlementLedger[redacted]"; }
    }

    JdbcSettlementPeriod(DataSource source, String environment, ZoneId zone, Balances balances) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source = Objects.requireNonNull(source);
        this.zone = Objects.requireNonNull(zone);
        this.balances = Objects.requireNonNull(balances);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Summary summarize(CodSettlementAccess access, UUID organization, LocalDate date) {
        var value = preview(access, organization, date);
        var period = value.period();
        return new Summary(period.organization(), period.id(), period.businessDate(), value.items().size(),
                value.deductions().size(), value.grossVnd(), value.deductionsVnd(), value.sourceDigest());
    }

    Preview preview(CodSettlementAccess access, UUID organization, LocalDate date) {
        return locked(access, new Operation(organization,Action.READ,null),date);
    }

    /** Request references only. Never accept line items, approver IDs or monetary values from a form. */
    record Reviewed(UUID organization, UUID period, LocalDate day, String digest, UUID key) {
        Reviewed {
            if (period == null || period.equals(new UUID(0,0)) || day == null
                    || digest == null || !digest.matches("[0-9a-f]{64}")) throw unavailable();
            new Operation(organization,Action.PREPARE,key);
        }
        @Override public String toString() { return "ReviewedSettlement[redacted]"; }
    }

    /** For a new preparation only, after the owner has checked for a receipt under the original key.
     * The caller must persist on this same resource. A returned calculation is not a payment approval. */
    Preview requirePreparation(CodSettlementAccess access, Reviewed reviewed) {
        if (reviewed == null || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw unavailable();
        var operation = new Operation(reviewed.organization(),Action.PREPARE,reviewed.key());
        var current = locked(access, operation, reviewed.day());
        if (!reviewed.period().equals(current.period().id()) || !reviewed.digest().equals(current.sourceDigest()))
            throw new IllegalStateException("SETTLEMENT_REVIEW_STALE");
        if (current.netVnd() < 0) throw new IllegalStateException("SETTLEMENT_REVIEW_REQUIRED");
        return current;
    }

    private Preview locked(CodSettlementAccess access, Operation operation, LocalDate date) {
        UUID organization = operation.organization();
        if (date == null || date.getYear() < 1 || date.getYear() > 9999) throw unavailable();
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        var connection = holder.getConnection();
        var owner = Thread.currentThread();
        requireBound(holder,connection,owner);
        var issued = access.requireCurrent(holder,operation);
        if (issued == null || !operation.equals(issued.operation())) throw new SecurityException();
        requireBound(holder,connection,owner);
        // V97, V97.1 and V97.2 writers acquire this organization lock first.
        var lock = switch (operation.action()) {
            case READ -> "SELECT pg_catalog.pg_advisory_xact_lock_shared(pg_catalog.hashtextextended(?,0))";
            case PREPARE -> "SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?,0))";
            default -> throw new SecurityException();
        };
        jdbc.query(lock,(rs,n) -> 0,"finance.reconciliation/v1/org/" + organization);
        if (!issued.equals(access.requireCurrent(holder,operation))) throw new SecurityException();
        requireBound(holder,connection,owner);
        var period = closed(organization,date);
        var controls = controls(organization,period.id(),period.lines().size());
        var merchant = controls.get(Optional.empty());
        if (merchant.state() != Control.CLEAR) throw unavailable();
        var input = new Period(organization,period.id(),date,period.digest(),period.lines(),period.total(),merchant.state());
        var ledger = balances.locked(holder,input);
        requireBound(holder,connection,owner);
        if (ledger == null || ledger.allocations().size()!=period.lines().size()) throw unavailable();
        var items = new ArrayList<Matched>();
        for (var line : period.lines()) {
            var decision = controls.get(Optional.of(line.obligation()));
            var allocation = ledger.allocations().get(line.obligation());
            if (decision==null || allocation==null) throw unavailable();
            items.add(new Matched(organization,period.id(),line.shipment(),line.obligation(),
                    line.vnd(),decision.state(),allocation));
        }
        var preview = SettlementCalculation.calculate(input,items,ledger.deductions());
        if (!issued.equals(access.requireCurrent(holder,operation))) throw new SecurityException();
        requireBound(holder,connection,owner);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                requireBound(holder,connection,owner);
                // The public Identity callback has ended. A locked decision can still expire.
                if (!controls.equals(controls(organization,period.id(),period.lines().size()))) throw unavailable();
            }
        });
        return preview;
    }

    private record Closed(UUID id, String digest, Set<ClosedLine> lines, long total) {
        @Override public String toString() { return "ClosedPeriod[redacted]"; }
    }

    private Closed closed(UUID organization, LocalDate date) {
        return jdbc.query("""
            SELECT p.id,p.snapshot_digest,p.line_count,p.matched_vnd,p.starts_at,p.ends_at,
                   l.obligation_id,l.shipment_id,l.expected_vnd,l.outcome,l.exclusion_reason,
                   l.collected_vnd,l.accepted_vnd,l.collection_id,l.request_id,l.count_receipt_id
              FROM finance.cod_reconciliation_period p
              JOIN finance.cod_reconciliation_line l ON l.period_id=p.id
              JOIN finance.cod_obligation o ON o.id=l.obligation_id AND o.shipment_id=l.shipment_id
                   AND o.organization_id=p.organization_id AND o.amount_vnd=l.expected_vnd
             WHERE p.organization_id=? AND p.business_date=? AND p.zone_id=? AND p.revision=1
               AND p.policy_version='DEC-19' AND p.closed_at>=p.ends_at AND p.closed_at<=clock_timestamp()
               AND o.currency='VND' AND o.environment='TEST' AND o.policy_version='BUSINESS_COD_CASH_V1'
               AND p.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
               AND l.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
             ORDER BY l.obligation_id
            """, rs -> {
            if (!rs.next()) throw unavailable();
            var id = rs.getObject("id",UUID.class);
            var digest = rs.getBytes("snapshot_digest");
            int expected = rs.getInt("line_count");
            long total = rs.getLong("matched_vnd");
            if (id==null || digest==null || digest.length!=32 || total<=0 || expected<=0
                    || !date.atStartOfDay(zone).toInstant().equals(rs.getTimestamp("starts_at").toInstant())
                    || !date.plusDays(1).atStartOfDay(zone).toInstant().equals(rs.getTimestamp("ends_at").toInstant()))
                throw unavailable();
            Set<UUID> obligations = new HashSet<>(), shipments = new HashSet<>();
            var lines = new LinkedHashSet<ClosedLine>();
            long sum = 0;
            do {
                var due = rs.getObject("obligation_id",UUID.class);
                var shipment = rs.getObject("shipment_id",UUID.class);
                if (!id.equals(rs.getObject("id",UUID.class)) || !obligations.add(due)
                        || !shipments.add(shipment)) throw unavailable();
                var outcome = rs.getString("outcome");
                if ("EXCLUDED".equals(outcome) && rs.getString("exclusion_reason")!=null) continue;
                long amount = rs.getLong("expected_vnd");
                if (!"MATCHED".equals(outcome) || rs.getString("exclusion_reason")!=null
                        || rs.getObject("collection_id")==null || rs.getObject("request_id")==null
                        || rs.getObject("count_receipt_id")==null || amount<=0
                        || rs.getLong("collected_vnd")!=amount || rs.getLong("accepted_vnd")!=amount)
                    throw unavailable();
                lines.add(new ClosedLine(shipment,due,amount));
                sum = Math.addExact(sum,amount);
            } while (rs.next());
            if (expected!=obligations.size() || sum!=total) throw unavailable();
            return new Closed(id,HexFormat.of().formatHex(digest),Collections.unmodifiableSet(lines),sum);
        },organization,date,zone.getId());
    }

    private record Decision(UUID id, long revision, Control state) {
        @Override public String toString() { return "SettlementDecision[redacted]"; }
    }

    private Map<Optional<UUID>,Decision> controls(UUID organization, UUID period, int count) {
        return jdbc.query("""
            SELECT * FROM (
                SELECT c.id,c.obligation_id,c.revision,c.environment,c.policy_version,c.disputed,c.held,c.restricted,
                       c.valid_until,c.recorded_at,c.xmin AS source_xid,
                       dense_rank() OVER (PARTITION BY c.obligation_id ORDER BY c.revision DESC) AS pos
                  FROM finance.cod_control_revision c
                 WHERE c.organization_id=? AND (c.obligation_id IS NULL OR EXISTS (
                    SELECT 1 FROM finance.cod_reconciliation_line l
                     WHERE l.period_id=? AND l.obligation_id=c.obligation_id AND l.outcome='MATCHED'))
            ) ranked
            WHERE pos=1 AND environment='TEST' AND policy_version='DEC-19' AND revision>0
              AND recorded_at<=clock_timestamp() AND valid_until>clock_timestamp()
              AND source_xid IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
            """, rs -> {
            var result = new HashMap<Optional<UUID>,Decision>();
            while (rs.next()) {
                var scope = Optional.ofNullable(rs.getObject("obligation_id",UUID.class));
                var id = rs.getObject("id",UUID.class);
                boolean clear = Boolean.FALSE.equals(rs.getObject("disputed",Boolean.class))
                        && Boolean.FALSE.equals(rs.getObject("held",Boolean.class))
                        && Boolean.FALSE.equals(rs.getObject("restricted",Boolean.class));
                var value = new Decision(id,rs.getLong("revision"),clear ? Control.CLEAR : Control.BLOCKED);
                if (id==null || result.putIfAbsent(scope,value)!=null) throw unavailable();
            }
            if (result.size()!=count+1 || !result.containsKey(Optional.empty())) throw unavailable();
            return Map.copyOf(result);
        },organization,period);
    }

    private void requireBound(ConnectionHolder holder, Connection connection, Thread owner) {
        if (Thread.currentThread()!=owner || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.getResource(source)!=holder
                || holder.isRollbackOnly() || holder.getConnection()!=connection) throw unavailable();
        try {
            if (connection.getAutoCommit() || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (java.sql.SQLException error) { throw unavailable(); }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("SETTLEMENT_SOURCE_UNAVAILABLE");
    }
}
