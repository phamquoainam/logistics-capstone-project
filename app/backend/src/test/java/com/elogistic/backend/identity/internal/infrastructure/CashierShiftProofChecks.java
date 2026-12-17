package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.CashierShiftAccess.Action;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedCashierShiftPeople.Membership;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedCashierShiftPeople.Role;
import com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.ShiftSession;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated issuer assertions only. No shift or collection is written. */
public final class CashierShiftProofChecks {
    private CashierShiftProofChecks() {}

    public static void verify(DataSource source, ShiftSession session, IsolatedCashierShiftPeople people)
            throws Exception {
        var station = session.station();
        var cashier = session.cashier();
        var manager = session.manager();
        var start = Instant.now().minusSeconds(5);
        var end = start.plusSeconds(240);
        var managerPerson = randomUUID();
        var cashierPerson = randomUUID();
        var managerRole = new Membership(randomUUID(), 1, manager, station, Role.R19, start, end, false);
        people.append(managerPerson, managerRole);
        people.append(cashierPerson, new Membership(randomUUID(), 1, cashier, randomUUID(), Role.R23, start, end, false));
        people.append(cashierPerson, new Membership(randomUUID(), 1, cashier, station, Role.R23,
                start.minusSeconds(60), start, false));
        assertThrows(SecurityException.class, () -> session.execute(Action.ASSIGN, (actor, proof) -> fail()));
        var role = new Membership(randomUUID(), 1, cashier, station, Role.R23, start, end, false);
        people.append(cashierPerson, role);
        assertThrows(SecurityException.class, () -> people.append(managerPerson,
                new Membership(role.id(), 2, cashier, station, Role.R23, start, end, false)));

        var previous = randomUUID();
        var id = randomUUID();
        people.append(cashierPerson, new Membership(id, 1, previous, station, Role.R19, start, end, false));
        people.append(cashierPerson, new Membership(id, 2, previous, station, Role.R19, start, end, true));

        CashierShiftAccess escaped = session.execute(Action.ASSIGN, (actor, proof) -> {
            assertEquals(manager, actor);
            proof.requireDistinct(resource(source), Action.ASSIGN, actor, station, cashier, List.of());
            return proof;
        });
        assertThrows(SecurityException.class, () ->
                escaped.requireCurrent(new Object(), Action.ASSIGN, manager, station, cashier));
        assertThrows(SecurityException.class, () -> session.execute(Action.ASSIGN, (actor, proof) -> {
            proof.requireCurrent(new Object(), Action.ASSIGN, actor, station, cashier);
            return null;
        }));
        for (var action : List.of(Action.REASSIGN, Action.OPEN)) {
            session.execute(action, (actor, proof) -> {
                assertEquals(action == Action.OPEN ? cashier : manager, actor);
                proof.requireDistinct(resource(source), action, actor, station, cashier, List.of(manager, manager));
                return true;
            });
            for (var missingOrConflict : List.of(List.<UUID>of(), List.of(randomUUID()), List.of(previous, manager))) {
                assertThrows(SecurityException.class, () -> session.execute(action, (actor, proof) -> {
                    proof.requireDistinct(resource(source), action, actor, station, cashier, missingOrConflict);
                    return null;
                }));
            }
        }
        session.count((actor, remit, proof) -> {
            assertEquals(cashier, actor);
            var resource = resource(source);
            RemittanceAccess.Action.COUNT.requireScope(resource, remit, actor, station);
            proof.requireDistinct(resource, Action.COUNT, actor, station, cashier, List.of(manager));
            return true;
        });
        assertThrows(SecurityException.class, () -> session.count((actor, remit, proof) -> {
            proof.requireDistinct(resource(source), Action.COUNT, actor, station, cashier, List.of(previous, manager));
            return null;
        }));

        var reached = new AtomicBoolean();
        assertThrows(SecurityException.class, () -> session.execute(Action.OPEN, (actor, proof) -> {
            proof.requireDistinct(resource(source), Action.OPEN, actor, station, cashier, List.of(manager));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public int getOrder() { return Integer.MIN_VALUE; }
                @Override public void beforeCommit(boolean readOnly) {
                    people.append(cashierPerson, new Membership(role.id(), 2, cashier, station, Role.R23, start, end, true));
                    reached.set(true);
                }
            });
            return true;
        }));
        assertTrue(reached.get());
        assertThrows(SecurityException.class, () -> session.execute(Action.ASSIGN, (actor, proof) -> fail()));
    }

    private static Object resource(DataSource source) {
        return TransactionSynchronizationManager.getResource(source);
    }
}
