package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.api.MerchantStatementReads;
import com.elogistic.backend.finance.internal.domain.SettlementStatement;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Read immutable allocations under the same admission and beneficiary lock as the settlement journal. */
public final class JdbcMerchantStatementReads implements MerchantStatementReads {
    private final DataSource source;
    private final ZoneId zone;
    private final JdbcTemplate jdbc;
    private final SettlementStatement.Results results;

    private final boolean unified;

    public JdbcMerchantStatementReads(DataSource source,String environment,ZoneId zone,SettlementStatement.Results results) {
        this(source,environment,zone,results,false);
    }

    JdbcMerchantStatementReads(DataSource source, String environment, ZoneId zone,
                               SettlementStatement.Results results, boolean unified) {
        this.unified = unified;
        if (!"TEST".equals(environment)) throw unavailable();
        this.source=Objects.requireNonNull(source);
        this.zone=Objects.requireNonNull(zone);
        this.results=Objects.requireNonNull(results);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Optional<MerchantCodStatement> onDate(Access access, LocalDate date) {
        if (date==null || date.getYear()<1 || date.getYear()>9999) throw unavailable();
        return read(access,date,null);
    }

    @Override public Optional<MerchantCodStatement> detail(Access access,UUID settlement) {
        if (settlement==null || settlement.equals(new UUID(0,0))) throw unavailable();
        return read(access,null,settlement);
    }

    @Override public Optional<Progress> shipment(Access access, UUID shipment) {
        if (shipment == null || shipment.equals(new UUID(0,0))) throw unavailable();
        return authorized(access, Optional.empty(), owner -> {
            var rows = transactions(owner, shipment, new HashMap<>());
            if (rows.size() > 1) throw unavailable();
            return rows.stream().findFirst().map(row -> new Progress(
                    access instanceof Personal ? null : owner, row.shipment(), Long.toString(row.amount()),
                    row.collectedAt() != null, row.remitted(), row.status(),
                    row.statement() == null ? null : row.statement().settlement(),
                    row.statement() == null ? null : row.statement().businessDate(),
                    row.statement() == null ? null : row.statement().payment(),
                    access instanceof Personal personal ? personal.requireAccount() : null));
        });
    }

    @Override public History history(Access access, int page) {
        if (!unified || page < 0 || page > 999999) throw unavailable();
        var account = access instanceof Personal personal ? personal.requireAccount() : null;
        var organization = access instanceof Personal ? null : access.requireOrganization();
        return authorized(access, CodHistory.page(organization, account, page, List.of(), List.of()), owner -> {
            var documents = new HashMap<UUID, Optional<CodHistory.Document>>();
            var rows = transactions(owner, null, documents);
            return CodHistory.page(organization, account, page, rows, documents.values().stream().flatMap(Optional::stream).toList());
        });
    }

    private List<CodHistory.Collection> transactions(UUID owner, UUID shipment,
            Map<UUID, Optional<CodHistory.Document>> documents) {
        String cancellation = unified
                ? "EXISTS (SELECT FROM finance.cod_cancellation a WHERE a.obligation_id=o.id AND a.shipment_id=o.shipment_id)"
                : "false";
        return jdbc.query("""
                    SELECT o.shipment_id, o.amount_vnd, c.collected_at, %s AS cancelled,
                           EXISTS (SELECT 1 FROM finance.cod_remittance_item i
                              JOIN finance.cod_remittance_request r ON r.id=i.request_id
                              JOIN finance.cod_count_receipt t ON t.request_id=i.request_id
                              JOIN finance.cod_count_item k ON k.request_id=i.request_id AND k.collection_id=i.collection_id
                             WHERE i.collection_id=c.id AND r.courier_id=c.courier_id
                               AND t.environment=o.environment AND r.environment=o.environment
                               AND i.due_vnd=o.amount_vnd AND i.declared_vnd=i.due_vnd
                               AND ((k.discrepancy_id IS NULL AND k.counted_vnd=i.due_vnd AND k.accepted_vnd=i.due_vnd)
                                 OR EXISTS (
                                    SELECT FROM finance.cod_discrepancy_revision d
                                    JOIN finance.cod_discrepancy_correction b ON b.id=d.correcting_receipt_id
                                     WHERE d.obligation_id=o.id AND d.source_ref=k.discrepancy_id AND d.decision='RESOLVED'
                                       AND b.case_id=d.case_id AND b.organization_id=o.organization_id
                                       AND b.request_id=i.request_id AND b.collection_id=c.id
                                       AND ((b.action='ACCEPT_SHORTAGE' AND b.amount_vnd=k.outstanding_vnd
                                             AND k.accepted_vnd+b.amount_vnd=i.due_vnd)
                                         OR (b.action='ACK_EXCESS' AND b.amount_vnd=k.excess_vnd AND k.accepted_vnd=i.due_vnd))
                                 ))) remitted,
                           last_line.outcome, last_line.exclusion_reason, s.settlement_id,
                           EXISTS (SELECT FROM finance.cod_settlement_item x
                              JOIN finance.cod_control_revision v ON v.id=x.control_id
                                AND v.obligation_id=x.obligation_id AND v.organization_id=o.organization_id
                             WHERE x.obligation_id=o.id AND x.shipment_id=o.shipment_id AND NOT x.included
                               AND x.period_id=last_line.period_id AND v.held AND NOT v.disputed
                               AND v.environment=o.environment AND v.policy_version='DEC-19') held_at_allocation
                      FROM finance.cod_obligation o
                      LEFT JOIN finance.cod_collection c ON c.obligation_id=o.id
                        AND c.environment=o.environment AND c.cash_confirmed AND c.received_vnd=o.amount_vnd
                      LEFT JOIN LATERAL (
                          SELECT l.period_id,l.outcome,l.exclusion_reason
                            FROM finance.cod_reconciliation_line l
                            JOIN finance.cod_reconciliation_period p ON p.id=l.period_id
                           WHERE l.obligation_id=o.id AND l.shipment_id=o.shipment_id
                             AND p.organization_id=o.organization_id
                           ORDER BY p.business_date DESC LIMIT 1
                      ) last_line ON true
                      LEFT JOIN finance.cod_settlement_item s ON s.obligation_id=o.id
                        AND s.shipment_id=o.shipment_id AND s.included
                     WHERE o.organization_id=? AND o.environment='TEST' AND %s
                    """.formatted(cancellation, shipment == null ? "c.id IS NOT NULL" : "o.shipment_id=?"), (rs,n) -> {
            var status = "MATCHED".equals(rs.getString("outcome")) ? Reconciliation.MATCHED
                    : "FINANCIAL_HOLD".equals(rs.getString("exclusion_reason")) ? Reconciliation.HOLD : null;
            var id = rs.getObject("settlement_id", UUID.class);
            var collected = rs.getTimestamp("collected_at");
            boolean remitted = rs.getBoolean("remitted");
            if ((!remitted && status == Reconciliation.MATCHED) || (id != null && status != Reconciliation.MATCHED))
                throw unavailable();
            // A control receipt may block one already matched shipment at allocation.
            if (id == null && status == Reconciliation.MATCHED && rs.getBoolean("held_at_allocation"))
                status = Reconciliation.HOLD;
            if (rs.getBoolean("cancelled")) {
                if (collected != null || status == Reconciliation.MATCHED) throw unavailable();
                status = Reconciliation.CANCELLED;
            }
            // PREPARED is not an approved statement and does not disclose a settlement reference.
            var document = id == null ? null : documents.computeIfAbsent(id, key -> statement(owner, null, key)).orElse(null);
            var reference = rs.getObject("shipment_id", UUID.class);
            long amount = rs.getLong("amount_vnd");
            if (document != null && (!id.equals(document.statement().settlement())
                    || !document.includes(reference, amount))) throw unavailable();
            return new CodHistory.Collection(reference, amount, collected == null ? null : collected.toInstant(),
                    remitted, status, document == null ? null : document.statement());
        }, shipment == null ? new Object[]{owner} : new Object[]{owner, shipment});
    }

    private Optional<CodHistory.Document> statement(UUID owner, LocalDate day, UUID settlement) {
        return JdbcSettlementJournal.find(jdbc,zone,owner,day,settlement).flatMap(batch ->
                SettlementStatement.fromJournal(batch.id(),batch.allocations(),batch.entries(),results).map(statement -> {
                    if (!owner.equals(statement.organization())) throw unavailable();
                    return new CodHistory.Document(statement, batch.recordedAt().getLast());
                }));
    }

    private Optional<MerchantCodStatement> read(Access access, LocalDate day, UUID settlement) {
        return authorized(access, Optional.empty(), owner -> statement(owner,day,settlement)
                .map(CodHistory.Document::statement)
                .map(row -> access instanceof Personal personal ? row.forAccount(personal.requireAccount()) : row));
    }

    private UUID principal(Access access) {
        UUID subject = access instanceof Personal personal ? personal.requireAccount() : access.requireOrganization();
        if (subject == null || subject.equals(new UUID(0,0))) throw new SecurityException();
        return subject;
    }

    private UUID beneficiary(Access access, UUID subject) {
        if (!unified) {
            if (access instanceof Personal) throw new SecurityException();
            return subject;
        }
        // Only this Finance key is stored in legacy organization_id columns. It is never an IAM grant.
        var rows = jdbc.query(access instanceof Personal
                ? "SELECT id FROM finance.cod_beneficiary WHERE kind='PERSONAL' AND account_id=? AND organization_id IS NULL"
                : "SELECT id FROM finance.cod_beneficiary WHERE kind='MERCHANT' AND organization_id=? AND id=organization_id AND account_id IS NULL",
                (rs,n) -> rs.getObject("id", UUID.class), subject);
        if (rows.size() > 1) throw unavailable();
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private <T> T authorized(Access access, T absent, Function<UUID,T> work) {
        if (access==null || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        var connection=holder.getConnection();
        var thread=Thread.currentThread();
        JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
        var subject = principal(access);
        JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
        var owner = beneficiary(access, subject);
        if (owner != null) JdbcSettlementPeriod.lockOrganization(jdbc,owner,false);
        if (!subject.equals(principal(access))) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
        var value = owner == null ? absent : work.apply(owner);
        if (!subject.equals(principal(access))) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
        return value;
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("STATEMENT_UNAVAILABLE"); }
}
