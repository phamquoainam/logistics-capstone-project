package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationReceipts;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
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
                     Function<CodReconciliationAccess.Assignment,T> read) {
        return withAuthority(access, organization, CodReconciliationAccess.Action.READ,
                (holder, assignment) -> read.apply(assignment));
    }

    <T> T preview(CodReconciliationAccess access, UUID organization,
                  BiFunction<ConnectionHolder,CodReconciliationAccess.Assignment,T> inspect) {
        return withAuthority(access, organization, CodReconciliationAccess.Action.READ, inspect);
    }

    /** For review and close in the issuer's original writable transaction. */
    <T> T forClose(CodReconciliationAccess access, UUID organization,
                   BiFunction<ConnectionHolder,CodReconciliationAccess.Assignment,T> inspect) {
        var holder = current();
        try {
            if (TransactionSynchronizationManager.isCurrentTransactionReadOnly() || readOnly(holder)) throw new Unavailable();
            return withAuthority(access, organization, CodReconciliationAccess.Action.CLOSE, inspect);
        } catch (RuntimeException | Error rejected) {
            holder.setRollbackOnly();
            throw rejected;
        }
    }

    private <T> T withAuthority(CodReconciliationAccess access, UUID organization,
                                CodReconciliationAccess.Action action,
                                BiFunction<ConnectionHolder,CodReconciliationAccess.Assignment,T> read) {
        var holder = current();
        var connection = holder.getConnection();
        var assignment = access.requireCurrent(holder, organization);
        if (assignment == null || assignment.action() != action
                || !organization.equals(assignment.organizationId())) throw new SecurityException();
        requireSame(holder, connection);
        T result;
        try {
            result = read.apply(holder, assignment);
        } catch (Unavailable | CodReconciliationReceipts.Conflict outcome) {
            // Even the distinction between a missing receipt and a key conflict is scoped.
            if (action == CodReconciliationAccess.Action.READ)
                recheck(holder, connection, access, organization, assignment);
            throw outcome;
        }
        recheck(holder, connection, access, organization, assignment);
        return result;
    }

    private void recheck(ConnectionHolder holder, Connection connection, CodReconciliationAccess access,
                         UUID organization, CodReconciliationAccess.Assignment assignment) {
        requireSame(holder, connection);
        if (!assignment.equals(access.requireCurrent(holder, organization))) throw new SecurityException();
        requireSame(holder, connection);
    }

    boolean bound(ConnectionHolder expected, Connection connection) {
        return current() == expected && expected.getConnection() == connection && !readOnly(expected);
    }

    private void requireSame(ConnectionHolder expected, Connection connection) {
        if (current() != expected || expected.getConnection() != connection) throw new Unavailable();
    }

    private boolean readOnly(ConnectionHolder holder) {
        try { return holder.getConnection().isReadOnly(); }
        catch (SQLException failure) { throw new Unavailable(); }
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
