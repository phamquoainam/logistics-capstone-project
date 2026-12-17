package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Declaration;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Due;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Selection;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Internal V96 lookup only. No bean, HTTP route, authorization issuer or submission fallback. */
final class JdbcRemittanceRequests {
    interface ReceiptAccess {
        /** The issuer retains its private session, grant and Station checks through commit. */
        void requireCurrent(Object resource, UUID courier, UUID station);
    }

    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;

    JdbcRemittanceRequests(DataSource source, String environment) {
        if (!"TEST".equals(environment) && !"LOCAL".equals(environment)) throw unavailable();
        this.source = source;
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(5);
        this.environment = environment;
    }

    /** Deliberately joins the original shift revision, including after the desk closed. */
    private List<Row> original(UUID courier, UUID station, UUID key) {
        return jdbc.query("""
            SELECT r.id,r.item_count,r.shift_id,r.shift_version,s.assignment_id,s.assignment_version,
                   i.collection_id,i.delivery_assignment_version,i.due_vnd,i.declared_vnd
              FROM finance.cod_remittance_request r
              JOIN finance.cod_cashier_shift_revision s
                ON (s.shift_id,s.revision,s.environment)=(r.shift_id,r.shift_version,r.environment)
              JOIN finance.cod_remittance_item i ON i.request_id=r.id
             WHERE r.environment=? AND r.courier_id=? AND r.original_key=? AND s.station_id=?
             ORDER BY i.collection_id
            """, (rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getInt(2), rs.getObject(3, UUID.class),
                rs.getLong(4), rs.getObject(5, UUID.class), rs.getLong(6),
                new Due(rs.getObject(7, UUID.class), rs.getLong(8), rs.getLong(9)), rs.getLong(10)),
                environment, courier, key, station);
    }

    UUID recover(ReceiptAccess access, UUID originalKey, Selection reviewed, List<Declaration> submitted) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            if (originalKey == null || originalKey.equals(new UUID(0, 0)) || reviewed == null || access == null)
                throw unavailable();
            var courier = reviewed.courierId();
            var station = reviewed.stationId();
            if (courier == null || station == null || courier.equals(new UUID(0, 0))
                    || station.equals(new UUID(0, 0))) throw unavailable();
            access.requireCurrent(holder, courier, station);
            tx.requireCurrent();
            var rows = original(courier, station, originalKey);
            if (rows.isEmpty() || rows.getFirst().size() != rows.size()) throw unavailable();
            var header = rows.getFirst();
            var stored = new Selection(courier, station, header.shift(), header.version(), header.assignment(),
                    header.assignmentVersion(), rows.stream().map(Row::due).toList());
            CourierRemittanceReview.requireOriginalLines(reviewed, submitted, stored, rows.stream()
                    .map(r -> new Declaration(r.due().collectionId(), r.declared())).toList());
            access.requireCurrent(tx.requireCurrent(), courier, station);
            tx.requireCurrent();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    tx.requireCurrent();
                    if (!rows.equals(original(courier, station, originalKey))) throw unavailable();
                }
            });
            return header.request();
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private record Row(UUID request, int size, UUID shift, long version, UUID assignment,
                       long assignmentVersion, Due due, long declared) {
        @Override public String toString() { return "RemittanceItem[redacted]"; }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_REMITTANCE_RECEIPT_UNAVAILABLE");
    }
}
