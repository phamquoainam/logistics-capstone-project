package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.orders.api.PickupRequestReads;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * One request key across Booking, sender changes, assignment and physical commands.
 * The caller admits the actor and locks Network first, then reads Orders in a NEW
 * statement after acquire returns. This scope provides serialization, never authority.
 */
final class PickupRequestLock {
    enum Mode { READ, CHANGE }

    private static final String KEY =
            "pg_catalog.hashtextextended('orders.pickup_request_revision/v1:' || ?::uuid::text, 0)";
    private static final String HELD = """
            SELECT l.mode FROM pg_catalog.pg_locks l
             WHERE l.pid = pg_catalog.pg_backend_pid() AND l.locktype = 'advisory'
               AND l.granted AND l.objsubid = 1
               AND l.classid::bigint = ((%s >> 32) & 4294967295)
               AND l.objid::bigint = (%s & 4294967295)
            """.formatted(KEY, KEY);

    private final DataSource source;
    private final ConnectionHolder holder;
    private final Connection connection;
    private final Thread thread = Thread.currentThread();
    private final UUID request;
    private final Mode mode;
    private final JdbcTemplate jdbc;
    private boolean closed;

    private PickupRequestLock(DataSource source, ConnectionHolder holder, UUID request, Mode mode) {
        this.source = source;
        this.holder = holder;
        this.connection = holder.getConnection();
        this.request = request;
        this.mode = mode;
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    static PickupAssignmentHistory.Change change(DataSource source) {
        return (resource, id) -> acquire(source, resource, id, Mode.CHANGE).exclusive();
    }

    static PickupRequestLock acquire(DataSource source, Object admittedResource, UUID request, Mode mode) {
        if (source == null || request == null || request.equals(new UUID(0, 0)) || mode == null
                || !(admittedResource instanceof ConnectionHolder holder)
                || TransactionSynchronizationManager.getResource(source) != holder) throw unavailable();
        var scope = new PickupRequestLock(source, holder, request, mode);
        scope.checkTransaction();
        if (mode == Mode.CHANGE && scope.held("ShareLock"))
            throw new IllegalStateException("PICKUP_LOCK_UPGRADE_DENIED");
        String function = mode == Mode.CHANGE ? "pg_advisory_xact_lock" : "pg_advisory_xact_lock_shared";
        scope.jdbc.query("SELECT pg_catalog." + function + "(" + KEY + ")", row -> {}, request);
        scope.requireCurrent(holder, request, mode);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly && mode == Mode.CHANGE) throw unavailable();
                scope.requireCurrent(holder, request, mode);
            }
            @Override public void afterCompletion(int status) { scope.closed = true; }
        });
        return scope;
    }

    void requireCurrent(Object resource, UUID expected, Mode needed) {
        if (closed || thread != Thread.currentThread() || holder != resource || !request.equals(expected)
                || needed == null || (needed == Mode.CHANGE && mode != Mode.CHANGE)) throw unavailable();
        checkTransaction();
        if (!held(mode == Mode.CHANGE ? "ExclusiveLock" : "ShareLock")) throw unavailable();
    }

    PickupAssignmentHistory history(PickupAssignmentHistory.Factory factory, PickupRequestReads.Current original) {
        requireCurrent(holder, original.snapshot().request().id(), Mode.CHANGE);
        return factory.bind(original, exclusive());
    }

    PickupAssignmentHistory.Exclusive exclusive() {
        requireCurrent(holder, request, Mode.CHANGE);
        return id -> {
            requireCurrent(holder, id, Mode.CHANGE);
            return holder;
        };
    }

    private boolean held(String expected) {
        return jdbc.queryForList(HELD, String.class, request, request).contains(expected);
    }

    private void checkTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.getResource(source) != holder
                || holder.getConnection() != connection || holder.isRollbackOnly()) throw unavailable();
        try {
            if (connection.getAutoCommit() || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED
                    || (mode == Mode.CHANGE && (connection.isReadOnly()
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()))) throw unavailable();
        } catch (SQLException failure) {
            throw unavailable();
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_REQUEST_LOCK_UNAVAILABLE");
    }
}
