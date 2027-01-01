package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.internal.domain.SettlementCalculation;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.*;
import com.elogistic.backend.finance.internal.domain.SettlementStatement;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Immutable V97.3 inputs under the caller's organization lock. Does not establish current eligibility. */
final class JdbcSettlementJournal {
    record Batch(UUID id, String storedDigest, Preview allocations, List<SettlementStatement.Entry> entries,
                 List<java.time.Instant> recordedAt) {
        Batch {
            entries=List.copyOf(entries);
            recordedAt=List.copyOf(recordedAt);
            if (recordedAt.size()!=entries.size()) throw unavailable();
        }
        @Override public String toString() { return "SettlementBatch[redacted]"; }
    }

    private JdbcSettlementJournal() {}

    /**
     * Under the existing organization lock, corroborate each proposed deduction against
     * the committed V98.4 approval and its original charge. Only a subsequent check of
     * the same preparation may see a reservation. The owning balance source still has to
     * attest completeness, payment history and current controls, including for an empty set.
     */
    static void requireFreight(JdbcTemplate jdbc, Preview preview, UUID reservedBy) {
        var entries=preview.deductions();
        if (entries.isEmpty()) return;
        var period=preview.period();
        // An approval can predate a hold. Only shipments still included in this
        // period may contribute their own outstanding freight, at most once.
        var included=new java.util.HashSet<UUID>();
        preview.items().forEach(item -> included.add(item.shipment()));
        var expected=new HashMap<UUID,Deduction>();
        for (var line:entries) {
            if (!period.organization().equals(line.organization())
                    || line.approvedVnd()!=line.chargeVnd()-line.paidVnd()-line.deductedVnd()
                    || expected.put(line.evidence(),line)!=null) throw unavailable();
        }
        // Keep the parameter list bounded even for a large daily settlement.
        for (int start=0;start<entries.size();start+=128) {
            var window=entries.subList(start,Math.min(start+128,entries.size()));
            var keys=new java.util.ArrayList<UUID>();
            keys.add(period.organization());
            window.forEach(line -> keys.add(line.evidence()));
            String params=String.join(",",java.util.Collections.nCopies(window.size(),"?"));
            jdbc.query("""
                    SELECT a.receipt_id,a.organization_id,a.shipment_id,a.obligation_id,a.revision,a.amount_vnd,
                           a.charge_vnd,a.paid_vnd,a.deducted_vnd,d.settlement_id,o.owner_type
                      FROM finance.freight_transaction a
                      JOIN finance.pilot_shipping_obligation o ON o.id=a.obligation_id
                       AND o.shipment_id=a.shipment_id
                       AND o.amount_vnd=a.charge_vnd
                      LEFT JOIN finance.cod_settlement_deduction d ON d.evidence_id=a.receipt_id
                     WHERE a.organization_id=? AND a.receipt_id IN (%s) AND a.policy='DEC-19'
                       AND (d.evidence_id IS NULL OR (d.charge_id=a.obligation_id AND d.evidence_version=a.revision
                            AND d.approved_vnd=a.amount_vnd AND d.charge_vnd=a.charge_vnd
                            AND d.paid_vnd=a.paid_vnd AND d.deducted_vnd=a.deducted_vnd))
                       AND a.source_receipt_ref IS NOT NULL AND a.recorded_at<=clock_timestamp()
                       AND o.created_at<=a.recorded_at AND o.currency='VND'
                       AND ((o.owner_type='BUSINESS' AND o.organization_id=a.organization_id
                               AND o.policy_version='BR13-BUSINESS-LOCAL-01')
                            OR (o.owner_type='PERSONAL' AND o.organization_id IS NULL
                               AND o.policy_version='BR13-LOCAL-PILOT-01'))
                       AND o.payer='SENDER' AND o.method='CASH_ON_HANDOVER' AND o.state='UNPAID'
                       AND a.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
                       AND o.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
                       AND NOT EXISTS (SELECT FROM finance.freight_transaction newer
                                        WHERE newer.obligation_id=a.obligation_id AND newer.revision>a.revision)
                    """.formatted(params),rs -> {
                if ("PERSONAL".equals(rs.getString("owner_type")))
                    JdbcFreightDeductionReview.requirePersonalOwner(jdbc,period.organization(),rs.getObject("obligation_id",UUID.class));
                var line=expected.remove(rs.getObject("receipt_id",UUID.class));
                if (line==null || !line.organization().equals(rs.getObject("organization_id",UUID.class))
                        || !included.remove(rs.getObject("shipment_id",UUID.class))
                        || !line.charge().equals(rs.getObject("obligation_id",UUID.class))
                        || !Long.valueOf(line.version()).equals(rs.getObject("revision",Long.class))
                        || !Long.valueOf(line.approvedVnd()).equals(rs.getObject("amount_vnd",Long.class))
                        || !Long.valueOf(line.chargeVnd()).equals(rs.getObject("charge_vnd",Long.class))
                        || !Long.valueOf(line.paidVnd()).equals(rs.getObject("paid_vnd",Long.class))
                        || !Long.valueOf(line.deductedVnd()).equals(rs.getObject("deducted_vnd",Long.class))
                        || !java.util.Objects.equals(reservedBy,rs.getObject("settlement_id",UUID.class)))
                    throw unavailable();
            },keys.toArray());
        }
        if (!expected.isEmpty()) throw unavailable();
    }

    /**
     * Under the caller's organization lock, start from every verified MATCHED line, not from
     * the subset already paid. An included reservation consumes both identifiers even if its
     * payout is still pending or failed. Excluded lines never reserve either identifier.
     */
    static Map<UUID,Allocation> allocations(JdbcTemplate jdbc,Period period) {
        return jdbc.query("""
                SELECT l.shipment_id,l.obligation_id,l.accepted_vnd,
                       EXISTS (SELECT 1 FROM finance.cod_settlement_item i
                               WHERE i.included AND i.obligation_id=l.obligation_id) AS obligation_used,
                       EXISTS (SELECT 1 FROM finance.cod_settlement_item i
                               WHERE i.included AND i.shipment_id=l.shipment_id) AS shipment_used
                  FROM finance.cod_reconciliation_line l
                  JOIN finance.cod_reconciliation_period p ON p.id=l.period_id
                 WHERE p.id=? AND p.organization_id=? AND p.business_date=? AND p.snapshot_digest=?
                   AND p.policy_version='DEC-19' AND p.revision=1 AND l.outcome='MATCHED'
                   AND p.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
                   AND l.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
                 ORDER BY l.obligation_id
                """,rs -> {
            Map<UUID,Allocation> used=new HashMap<>();
            while (rs.next()) {
                var line=new ClosedLine(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getLong(3));
                if (!period.matched().contains(line) || used.containsKey(line.obligation())) throw unavailable();
                used.put(line.obligation(),rs.getBoolean(4) || rs.getBoolean(5)
                        ? Allocation.ALLOCATED : Allocation.UNALLOCATED);
            }
            if (used.size()!=period.matched().size()) throw unavailable();
            return Map.copyOf(used);
        },period.id(),period.organization(),period.businessDate(),HexFormat.of().parseHex(period.snapshotDigest()));
    }

    static Optional<Batch> find(JdbcTemplate jdbc,ZoneId zone,UUID org,LocalDate day,UUID settlement) {
        if (org==null || (day==null)==(settlement==null)) throw unavailable();
        var rows=jdbc.query("""
                SELECT s.settlement_id,s.period_id,p.business_date,s.source_digest,s.item_count,s.deduction_count,
                       s.gross_vnd,s.deductions_vnd,c.id AS control_id,c.revision,
                       c.disputed,c.held,c.restricted,
                       s.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid) AS committed
                  FROM finance.cod_settlement s
                  JOIN finance.cod_reconciliation_period p ON p.id=s.period_id AND p.organization_id=s.organization_id
                  LEFT JOIN finance.cod_control_revision c ON c.id=s.merchant_control_id
                      AND c.organization_id=s.organization_id AND c.obligation_id IS NULL
                      AND c.environment='TEST' AND c.policy_version='DEC-19'
                 WHERE s.organization_id=? AND s.policy_version='DEC-19' AND s.currency='VND' AND s.environment='TEST'
                   AND %s LIMIT 2
                """.formatted(day==null ? "s.settlement_id=?" : "p.business_date=?"),
                (rs,n)-> {
                    if (!rs.getBoolean("committed") || !clear(rs)) throw unavailable();
                    return new Header(rs.getObject("settlement_id",UUID.class),rs.getObject("period_id",UUID.class),
                            rs.getObject("business_date",LocalDate.class),HexFormat.of().formatHex(rs.getBytes("source_digest")),
                            rs.getInt("item_count"),rs.getInt("deduction_count"),rs.getLong("gross_vnd"),
                            rs.getLong("deductions_vnd"),new Decision(rs.getObject("control_id",UUID.class),
                            rs.getLong("revision"),Control.CLEAR));
                },org,day==null ? settlement : day);
        if (rows.size()>1) throw unavailable();
        return rows.isEmpty() ? Optional.empty() : Optional.of(load(jdbc,zone,org,rows.getFirst()));
    }

    private record Header(UUID id,UUID period,LocalDate day,String digest,int items,int deductions,
                          long gross,long withheld,Decision merchant) {
        @Override public String toString() { return "StatementHeader[redacted]"; }
    }

    private static boolean clear(java.sql.ResultSet rs) throws java.sql.SQLException {
        if (rs.getObject("control_id")==null) throw unavailable();
        return Boolean.FALSE.equals(rs.getObject("disputed",Boolean.class))
                && Boolean.FALSE.equals(rs.getObject("held",Boolean.class))
                && Boolean.FALSE.equals(rs.getObject("restricted",Boolean.class));
    }

    private static Batch load(JdbcTemplate jdbc,ZoneId zone,UUID org,Header batch) {
        var closed=JdbcSettlementPeriod.closed(jdbc,zone,org,batch.day());
        if (!batch.period().equals(closed.id())) throw unavailable();
        var period=new Period(org,closed.id(),batch.day(),closed.digest(),closed.lines(),closed.total(),batch.merchant());
        var items=jdbc.query("""
                SELECT i.shipment_id,i.obligation_id,i.amount_vnd,i.included,c.id AS control_id,c.revision,
                       c.disputed,c.held,c.restricted
                  FROM finance.cod_settlement_item i
                  LEFT JOIN finance.cod_control_revision c ON c.id=i.control_id AND c.organization_id=?
                       AND c.obligation_id=i.obligation_id AND c.environment='TEST' AND c.policy_version='DEC-19'
                 WHERE i.settlement_id=? AND i.period_id=? ORDER BY i.obligation_id
                """,(rs,n)-> {
                    boolean eligible=clear(rs);
                    if (rs.getBoolean("included")!=eligible) throw unavailable();
                    var decision=new Decision(rs.getObject("control_id",UUID.class),rs.getLong("revision"),
                            eligible ? Control.CLEAR : Control.BLOCKED);
                    return new Matched(org,period.id(),rs.getObject("shipment_id",UUID.class),
                            rs.getObject("obligation_id",UUID.class),rs.getLong("amount_vnd"),decision,Allocation.UNALLOCATED);
                },org,batch.id(),batch.period());
        var deductions=jdbc.query("""
                SELECT charge_id,evidence_id,evidence_version,approved_vnd,charge_vnd,paid_vnd,deducted_vnd
                  FROM finance.cod_settlement_deduction WHERE settlement_id=? ORDER BY charge_id
                """,(rs,n)->new Deduction(org,rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
                rs.getLong(3),rs.getLong(4),rs.getLong(5),rs.getLong(6),rs.getLong(7),Control.CLEAR,
                Allocation.UNALLOCATED),batch.id());
        // Reconstruct the inputs as they were at preparation. This calculation cannot authorize a new allocation.
        var value=SettlementCalculation.calculate(period,items,new Deductions(org,period.id(),deductions));
        if (!batch.digest().equals(value.sourceDigest()) || batch.gross()!=value.grossVnd()
                || batch.withheld()!=value.deductionsVnd() || batch.items()!=value.items().size()
                || batch.deductions()!=deductions.size()) throw unavailable();
        var times=new java.util.ArrayList<java.time.Instant>(4);
        var journal=jdbc.query("""
                SELECT id,revision,kind,previous_id,actor_id,original_key,content_digest,result_receipt_id,recorded_at,
                       xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid) AS committed
                  FROM finance.cod_settlement_event WHERE settlement_id=? ORDER BY revision
                """,(rs,n)-> {
                    if (!rs.getBoolean("committed")) throw unavailable();
                    times.add(rs.getTimestamp("recorded_at").toInstant());
                    return new SettlementStatement.Entry(rs.getObject(1,UUID.class),rs.getLong(2),rs.getString(3),
                            rs.getObject(4,UUID.class),rs.getObject(5,UUID.class),rs.getObject(6,UUID.class),
                            rs.getBytes(7),rs.getObject(8,UUID.class));
                },batch.id());
        return new Batch(batch.id(),batch.digest(),value,journal,times);
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("STATEMENT_UNAVAILABLE"); }
}
