package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Require the issuer's original live transaction on both sides of each R24 read. */
final class ReconciliationReadTransaction {
    private final DataSource source;

    ReconciliationReadTransaction(DataSource source, String environment) {
        if (!"TEST".equals(environment)) throw new Unavailable();
        this.source = Objects.requireNonNull(source);
    }

    <T> T authorized(CodReconciliationAccess access, UUID organization,
                             java.util.function.Function<CodReconciliationAccess.Assignment,T> read) {
        var holder = current();
        var connection = holder.getConnection();
        var assignment = access.requireCurrent(holder, organization);
        if (assignment == null || assignment.action() != CodReconciliationAccess.Action.READ
                || !organization.equals(assignment.organizationId())) throw new SecurityException();
        requireSame(holder, connection);
        var result = read.apply(assignment);
        requireSame(holder, connection);
        if (!assignment.equals(access.requireCurrent(holder, organization))) throw new SecurityException();
        requireSame(holder, connection);
        return result;
    }

    private void requireSame(ConnectionHolder expected, Connection connection) {
        if (current() != expected || expected.getConnection() != connection) throw new Unavailable();
    }

    private ConnectionHolder current() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || holder.isRollbackOnly()) throw new Unavailable();
        try {
            var connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED)
                throw new Unavailable();
            return holder;
        } catch (SQLException e) {
            throw new Unavailable();
        }
    }
}
