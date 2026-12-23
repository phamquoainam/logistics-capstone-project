package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CashierShiftDirectory;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** The Operations issuer retains its own checks through commit. No callback is retained here. */
public final class JdbcCashierShiftDirectory implements CashierShiftDirectory {
    private final DataSource source;
    private final JdbcCashierShiftCommands shifts;

    public JdbcCashierShiftDirectory(DataSource source, String environment) {
        this.source = source;
        shifts = new JdbcCashierShiftCommands(source, environment);
    }

    public Page list(Access access, UUID station, Optional<UUID> after) {
        return read(access, station, () -> shifts.directory(station, after));
    }

    public List<Row> history(Access access, UUID station, Reference current) {
        return read(access, station, () -> shifts.directoryHistory(station, current));
    }

    private <T> T read(Access access, UUID station, Supplier<T> query) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            access.requireManager(holder, station);
            tx.requireCurrent();
            var result = query.get();
            access.requireManager(tx.requireCurrent(), station);
            tx.requireCurrent();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                public void beforeCommit(boolean readOnly) {
                    tx.requireCurrent();
                    if (!result.equals(query.get())) throw new IllegalStateException("COD_SHIFT_CHANGED");
                }
            });
            return result;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }
}
