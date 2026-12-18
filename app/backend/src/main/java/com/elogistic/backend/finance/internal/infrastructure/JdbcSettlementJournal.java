package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.internal.domain.SettlementCalculation;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.*;
import com.elogistic.backend.finance.internal.domain.SettlementStatement;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Immutable V97.3 inputs under the caller's organization lock. Does not establish current eligibility. */
final class JdbcSettlementJournal {
    record Batch(UUID id, Preview allocations, List<SettlementStatement.Entry> entries) {
        Batch { entries=List.copyOf(entries); }
        @Override public String toString() { return "SettlementBatch[redacted]"; }
    }

    private JdbcSettlementJournal() {}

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
        var journal=jdbc.query("""
                SELECT id,revision,kind,previous_id,actor_id,original_key,content_digest,result_receipt_id,
                       xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid) AS committed
                  FROM finance.cod_settlement_event WHERE settlement_id=? ORDER BY revision
                """,(rs,n)-> {
                    if (!rs.getBoolean("committed")) throw unavailable();
                    return new SettlementStatement.Entry(rs.getObject(1,UUID.class),rs.getLong(2),rs.getString(3),
                            rs.getObject(4,UUID.class),rs.getObject(5,UUID.class),rs.getObject(6,UUID.class),
                            rs.getBytes(7),rs.getObject(8,UUID.class));
                },batch.id());
        return new Batch(batch.id(),value,journal);
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("STATEMENT_UNAVAILABLE"); }
}
