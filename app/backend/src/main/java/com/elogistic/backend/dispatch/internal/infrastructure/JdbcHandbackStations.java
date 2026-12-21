package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.HandbackStations;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackDesignationEvidence;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Network side of BC-077. No registration, permission grant, fallback Station or custody mutation. */
public final class JdbcHandbackStations implements HandbackStations {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final BooleanSupplier enabled;

    public JdbcHandbackStations(DataSource source, String environment, BooleanSupplier enabled) {
        this.source = Objects.requireNonNull(source);
        this.environment = environment;
        this.enabled = Objects.requireNonNull(enabled);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(3);
    }

    @Override public <T> T with(Assignments assignments, Function<HandbackDesignationEvidence, T> designation) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            var tx = new Physical(holder, holder.getConnection(), Thread.currentThread());
            var proof = new Proof(tx, assignments);
            try {
                proof.requireCurrent(holder);
                // Same shared transaction lock and Identity -> Network order as Station Receiving.
                jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(730021,1)", (row, index) -> 0);
                proof.requireCurrent(holder);
                T result = designation.apply(proof);
                proof.requireCurrent(holder);
                if (!proof.checked) throw unavailable();
                Revision station = proof.expected;
                verify(tx, station);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) {
                        if (readOnly) throw unavailable();
                        verify(tx, station);
                    }
                });
                return result;
            } finally {
                proof.open = false;
            }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private record Physical(ConnectionHolder holder, Connection connection, Thread thread) {}

    private void requireBound(Physical tx) {
        if (!("LOCAL".equals(environment) || "TEST".equals(environment)) || !enabled.getAsBoolean()
                || tx.thread() != Thread.currentThread() || tx.holder() != TransactionSynchronizationManager.getResource(source)
                || tx.holder().isRollbackOnly() || tx.holder().getConnection() != tx.connection()
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw unavailable();
        try {
            if (tx.connection().getAutoCommit() || tx.connection().isReadOnly()
                    || tx.connection().getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (SQLException failure) {
            throw unavailable();
        }
    }

    private void verify(Physical tx, Revision station) {
        requireBound(tx);
        // Select the effective revision before filtering by state. Never fall back to an older active row.
        Boolean accepted = jdbc.queryForObject("""
                WITH t AS MATERIALIZED (SELECT clock_timestamp() AS observed)
                SELECT EXISTS (
                    SELECT 1 FROM t CROSS JOIN dispatch.carrier_site s
                    JOIN dispatch.carrier_site_version v ON v.site_id=s.id
                    WHERE s.id=? AND s.type='STATION' AND v.environment=? AND v.version=?
                      AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                                     WHERE x.site_id=s.id AND x.effective_from<=t.observed)
                      AND v.state='ACTIVE' AND (v.effective_to IS NULL OR v.effective_to>t.observed)
                      AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities))
                """, Boolean.class, station.id(), environment, station.version());
        requireBound(tx);
        if (!Boolean.TRUE.equals(accepted)) throw unavailable();
    }

    private final class Proof implements HandbackDesignationEvidence {
        private final Physical tx;
        private final Assignments assignments;
        private boolean open = true, checked, expired;
        private Revision expected;

        Proof(Physical tx, Assignments assignments) {
            this.tx = tx;
            this.assignments = Objects.requireNonNull(assignments);
        }

        @Override public void requireCurrent(Object resource) {
            if (!open || resource != tx.holder()) throw unavailable();
            requireBound(tx);
            assignments.requireCurrent(resource);
            requireBound(tx);
        }

        @Override public Revision requireAssignedStation(Object resource, Release release, Revision attempt, Revision history) {
            requireCurrent(resource);
            if (checked || expired || release == null || attempt == null || history == null) throw unavailable();
            var station = assignments.requireAssignedStation(resource, release, attempt, history);
            requireCurrent(resource);
            if (station == null || expected != null && !expected.equals(station)) throw unavailable();
            expected = station;
            return station;
        }

        @Override public SuccessorStation requireExpiredStation(Object resource, HandbackRequestReads.Item original,
                                                               Revision approval, Revision history) {
            requireCurrent(resource);
            if (checked || expected != null || expired || original == null || approval == null || history == null)
                throw unavailable();
            expired = true;
            var result = assignments.requireExpiredStation(resource, original, approval, history);
            requireCurrent(resource);
            if (result == null || result.station() == null || result.effective() == null) throw unavailable();
            expected = result.station();
            return result;
        }

        @Override public void requireReceivingStation(Object resource, Revision station) {
            requireCurrent(resource);
            if (checked || station == null || !station.equals(expected)) throw unavailable();
            verify(tx, station);
            requireCurrent(resource);
            checked = true;
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("HANDBACK_STATION_UNAVAILABLE");
    }
}
