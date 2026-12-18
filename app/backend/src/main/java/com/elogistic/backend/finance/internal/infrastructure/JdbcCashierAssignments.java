package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CashierAssignments;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.internal.domain.CashierShift;
import java.util.UUID;
import javax.sql.DataSource;

/** No default registration. Reuse the V96.1 writer and its distinct, lookup-only recovery path. */
public final class JdbcCashierAssignments implements CashierAssignments {
    private final JdbcCashierShiftCommands commands;

    public JdbcCashierAssignments(DataSource source, String environment) {
        commands = new JdbcCashierShiftCommands(source, environment);
    }

    @Override public Receipt confirm(CashierShiftAccess proof, UUID manager, UUID station, UUID cashier,
                                     UUID key, Command command) {
        return project(switch (command) {
            case Assign a -> commands.assign(proof, manager, station, cashier, key, a.start(), a.end());
            case Replace r -> commands.reassign(proof, manager, station, cashier, key,
                    r.shift(), r.assignment(), r.reason());
        });
    }

    @Override public Receipt receipt(CashierShiftAccess proof, UUID manager, UUID station, UUID cashier,
                                     UUID key, Command command) {
        return project(switch (command) {
            case Assign a -> commands.recoverAssignment(proof, manager, station, cashier, key, a.start(), a.end());
            case Replace r -> commands.recoverReassignment(proof, manager, station, cashier, key,
                    r.shift(), r.assignment(), r.reason());
        });
    }

    private static Receipt project(JdbcCashierShiftCommands.Receipt recorded) {
        var shift = recorded.shift();
        if (shift.state() != CashierShift.State.ASSIGNED)
            throw new IllegalStateException("COD_SHIFT_COMMAND_UNAVAILABLE");
        return new Receipt(shift.shift(), shift.assignment(), recorded.recordedAt());
    }
}
