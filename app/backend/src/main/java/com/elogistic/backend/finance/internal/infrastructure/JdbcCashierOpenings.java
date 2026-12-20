package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CashierOpenings;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import java.util.UUID;
import javax.sql.DataSource;

public final class JdbcCashierOpenings implements CashierOpenings {
    private final JdbcCashierShiftCommands commands;

    public JdbcCashierOpenings(DataSource source, String environment) {
        commands = new JdbcCashierShiftCommands(source, environment);
    }

    public Desk current(CashierShiftAccess proof, UUID cashier, UUID station) {
        var desk = commands.openingDesk(proof, cashier, station);
        return new Desk(desk.shift(), desk.assignment(), desk.start(), desk.end(), desk.open());
    }

    public Receipt confirm(CashierShiftAccess proof, UUID cashier, UUID station, UUID key,
                           Reference shift, Reference assignment) {
        return project(commands.open(proof, cashier, station, key, shift, assignment));
    }

    public Receipt receipt(CashierShiftAccess proof, UUID cashier, UUID station, UUID key,
                           Reference shift, Reference assignment) {
        return project(commands.recoverOpening(proof, cashier, station, key, shift, assignment));
    }

    private static Receipt project(JdbcCashierShiftCommands.Receipt result) {
        var desk = result.shift();
        if (!desk.open()) throw new IllegalStateException("COD_SHIFT_COMMAND_UNAVAILABLE");
        return new Receipt(desk.shift(), desk.assignment(), result.recordedAt());
    }
}
