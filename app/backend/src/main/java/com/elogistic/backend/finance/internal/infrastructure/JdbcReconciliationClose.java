package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationAccess.Assignment;
import com.elogistic.backend.finance.api.CodReconciliationClose;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.*;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Count;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Submission;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.*;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** TEST V97 only. No default producer, fallback approval, independent transaction or payout. */
final class JdbcReconciliationClose implements CodReconciliationClose {
    private final ReconciliationReadTransaction transactions;
    private final JdbcReconciliationJournal journal;
    private final JdbcReconciliationJournal.Sources sources;
    private final JdbcTemplate jdbc;
    private final ZoneId zone;

    JdbcReconciliationClose(DataSource source, String environment, ZoneId zone,
                            JdbcReconciliationJournal.Sources sources) {
        this(source,environment,zone,sources,new JdbcReconciliationJournal(source,environment));
    }

    JdbcReconciliationClose(DataSource source, String environment, ZoneId zone,
                            JdbcReconciliationJournal.Sources sources, JdbcReconciliationJournal journal) {
        transactions = new ReconciliationReadTransaction(source,environment);
        this.journal = Objects.requireNonNull(journal);
        this.zone = Objects.requireNonNull(zone);
        this.sources = Objects.requireNonNull(sources);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Receipt close(CodReconciliationAccess access, Original command) {
        return transactions.forClose(access,command.organization(),(holder,assignment) -> {
            // Serialize caller-key reuse even across organizations. A stale or foreign key never starts another close.
            lock("finance.reconciliation/v1/key/" + assignment.actorId() + "/" + command.key());
            lock("finance.reconciliation/v1/org/" + command.organization());
            if (!assignment.equals(access.requireCurrent(holder,command.organization()))) throw new SecurityException();
            var previous = jdbc.query("""
                SELECT organization_id FROM finance.cod_reconciliation_period
                 WHERE actor_id=? AND original_key=?
                """, (rs,n) -> rs.getObject(1,UUID.class),assignment.actorId(),command.key());
            if (!previous.isEmpty()) {
                if (!previous.equals(List.of(command.organization()))) throw new Conflict();
                return replay(holder,access,assignment,command);
            }

            var day = journal.window(assignment,new CodReconciliationDay(command.day(),zone),command);
            if (!day.early() && FinanceBusinessTime.now(jdbc,command.organization()).toInstant().isBefore(day.cutoff()))
                throw new Conflict();
            if (!jdbc.query("""
                    SELECT id FROM finance.cod_reconciliation_period
                    WHERE organization_id=? AND business_date>=? LIMIT 1
                    """, (rs,n) -> rs.getObject(1,UUID.class), command.organization(),command.day()).isEmpty())
                throw new Conflict();

            var period = UUID.randomUUID();
            var snapshot = journal.reviewForClose(access,command.organization(),day,sources,period,this::lockInputs);
            var digest = HexFormat.of().parseHex(snapshot.digest());
            if (!MessageDigest.isEqual(digest,HexFormat.of().parseHex(command.digest()))) throw new Conflict();
            if (!assignment.equals(access.requireCurrent(holder,command.organization()))) throw new SecurityException();
            insertPeriod(period,day,assignment,digest,snapshot,command);
            for (var entry : snapshot.entries()) {
                append(period,entry,snapshot.evidence().get(entry.obligation().id()),assignment.actorId());
            }
            var closed = jdbc.queryForObject("""
                    SELECT closed_at FROM finance.cod_reconciliation_period WHERE id=? AND closed_at>=ends_at
                    """, Timestamp.class,period);
            if (closed == null) throw new Unavailable();
            return new Receipt(period,day.date(),closed.toInstant(),snapshot.entries().size(),snapshot.matchedVnd());
        });
    }

    private Receipt replay(Object holder, CodReconciliationAccess access, Assignment assignment, Original command) {
        var original = JdbcReconciliationReceipts.committed(jdbc,assignment,command);
        // The TEST issuer requires a complete, independently derived participant set even on CLOSE replay.
        // Include unallocated and late receipts for these obligations, just as in initial admission.
        var actors = new java.util.TreeSet<UUID>();
        jdbc.query("""
            SELECT c.courier_id,r.courier_id,t.cashier_id,r.id,t.id
              FROM finance.cod_reconciliation_line l
              JOIN finance.cod_collection c ON c.obligation_id=l.obligation_id
              LEFT JOIN finance.cod_remittance_item i ON i.collection_id=c.id
              LEFT JOIN finance.cod_remittance_request r ON r.id=i.request_id
              LEFT JOIN finance.cod_count_receipt t ON t.request_id=r.id
             WHERE l.period_id=?
            """, rs -> {
            UUID courier = rs.getObject(1,UUID.class);
            UUID cashier = rs.getObject(3,UUID.class);
            if (courier == null || (rs.getObject(4)!=null && !courier.equals(rs.getObject(2,UUID.class)))
                    || (rs.getObject(5)!=null && (cashier==null || courier.equals(cashier)))) throw new Unavailable();
            actors.add(courier);
            if (cashier!=null) actors.add(cashier);
        },original.period());
        if (actors.isEmpty()) throw new SecurityException();
        var obligations = java.util.Set.copyOf(jdbc.queryForList(
                "SELECT obligation_id FROM finance.cod_reconciliation_line WHERE period_id=?",
                UUID.class, original.period()));
        if (obligations.size()!=original.lines()) throw new Unavailable();
        actors.addAll(JdbcReconciliationSources.reviewersAtClose(jdbc,command.organization(),obligations,original.closedAt()));
        // Include the correction desk even for a held line. A later correction cannot change the replay roster.
        var corrections = java.util.Set.copyOf(jdbc.queryForList("""
                SELECT obligation_id FROM finance.cod_reconciliation_line
                 WHERE period_id=? AND discrepancy_id IS NOT NULL
                """,UUID.class,original.period()));
        var window=jdbc.queryForObject("""
                SELECT starts_at,ends_at FROM finance.cod_reconciliation_period WHERE id=? AND organization_id=?
                """,(rs,n)->new CodReconciliationDay(command.day(),zone,
                        rs.getTimestamp(1).toInstant(),rs.getTimestamp(2).toInstant()),original.period(),command.organization());
        var resolutions = JdbcReconciliationSources.resolutions(jdbc,command.organization(),window,corrections);
        resolutions.values().forEach(r -> actors.add(r.correctionCashier()));
        if (actors.contains(assignment.actorId())) throw new SecurityException();
        access.requireDistinct(holder,command.organization(),List.copyOf(actors));
        return original;
    }

    private void lock(String name) {
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?,0))",
                (rs,n) -> 0,name);
    }

    private void lockInputs(List<UUID> obligations, List<UUID> collections) {
        for (var id : obligations) lock("finance.reconciliation/v1/obligation/" + id);
        // Match V96's shift-before-collection order. A transfer or new request invalidates the initial probe.
        var shifts = new java.util.TreeSet<String>();
        for (var id : collections) {
            shifts.addAll(jdbc.query("""
                SELECT DISTINCT r.shift_id
                  FROM finance.cod_remittance_item i JOIN finance.cod_remittance_request r ON r.id=i.request_id
                 WHERE i.collection_id=?
                """, (rs,n) -> rs.getObject(1,UUID.class).toString(),id));
        }
        for (var shift : shifts) lock("finance.remittance/v1/shift/" + shift);
        for (var id : collections) lock("finance.remittance/v1/collection/" + id);
    }

    private void insertPeriod(UUID id, CodReconciliationDay day, Assignment assignment, byte[] digest,
                              Snapshot snapshot, Original command) {
        if (day.early()) {
            // V125 compares this transaction-local binding after granting no additional SQL privileges.
            var marker=assignment.organizationId()+"/"+assignment.actorId()+"/"+snapshot.digest()+"/"
                    +Math.addExact(Math.multiplyExact(day.cutoff().getEpochSecond(),1_000_000),day.cutoff().getNano()/1000);
            if (!marker.equals(jdbc.queryForObject("SELECT set_config('finance.demo_preview',?,true)",String.class,marker)))
                throw new Unavailable();
        }
        if (jdbc.update("""
            INSERT INTO finance.cod_reconciliation_period
              (id,organization_id,business_date,zone_id,starts_at,ends_at,policy_version,
               assignment_id,assignment_version,revision,snapshot_digest,line_count,matched_vnd,actor_id,
               original_key,audit_id)
            VALUES (?,?,?,?,?,?,'DEC-19',?,?,1,?,?,?,?,?,?)
            """,id,assignment.organizationId(),day.date(),day.zone().getId(),Timestamp.from(day.start()),
                Timestamp.from(day.cutoff()),assignment.assignmentId(),assignment.version(),digest,
                snapshot.entries().size(),snapshot.matchedVnd(),assignment.actorId(),command.key(),UUID.randomUUID())!=1)
            throw new Unavailable();
    }

    private void append(UUID period, Entry entry, String evidence, UUID actor) {
        var due = entry.obligation();
        var line = entry.cash();
        var receipt = line.flatMap(l -> l.count());
        boolean matched = entry.result()==Result.MATCHED;
        boolean corrected = matched && entry.resolution().isPresent();
        var discrepancy = corrected ? entry.resolution().orElseThrow().id() : receipt.flatMap(Count::discrepancy)
                .map(ref -> openCase(due.id(),ref,actor)).orElse(null);
        Long accepted = corrected ? Long.valueOf(due.expectedVnd()) : receipt.map(Count::acceptedVnd).orElse(null);
        if (jdbc.update("""
            INSERT INTO finance.cod_reconciliation_line
               (period_id,obligation_id,shipment_id,collection_id,request_id,count_receipt_id,
                discrepancy_id,evidence_digest,expected_vnd,collected_vnd,accepted_vnd,outcome,exclusion_reason)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,period,due.id(),due.shipment(),line.map(l -> l.collection().collection()).orElse(null),
                line.flatMap(l -> l.submission()).map(Submission::request).orElse(null),
                receipt.map(Count::receipt).orElse(null),discrepancy,HexFormat.of().parseHex(evidence),
                due.expectedVnd(),line.map(l -> l.collection().receivedVnd()).orElse(null),
                accepted,matched ? "MATCHED" : "EXCLUDED",
                matched ? null : entry.result().name())!=1) throw new Unavailable();
    }

    /** Source version one is the immutable V96 count item. Never resolve or duplicate an earlier case. */
    private UUID openCase(UUID obligation, UUID reference, UUID actor) {
        var rows = jdbc.query("""
            SELECT id FROM finance.cod_discrepancy_revision
             WHERE obligation_id=? AND source_ref=? AND source_version=1 AND revision=1 AND decision='OPEN'
            """, (rs,n) -> rs.getObject(1,UUID.class),obligation,reference);
        if (rows.size()==1) return rows.getFirst();
        if (!rows.isEmpty()) throw new Unavailable();
        var id = UUID.randomUUID();
        if (jdbc.update("""
            INSERT INTO finance.cod_discrepancy_revision
               (id,case_id,revision,obligation_id,source_ref,source_version,reason_code,decision,
                actor_id,original_key,audit_id)
            VALUES (?,?,1,?,?,1,'DISCREPANCY','OPEN',?,?,?)
            """,id,UUID.randomUUID(),obligation,reference,actor,UUID.randomUUID(),UUID.randomUUID())!=1)
            throw new Unavailable();
        return id;
    }
}
