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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated issuer assertions only. No shift or collection is written. */
public final class CashierShiftProofChecks {
    private CashierShiftProofChecks() {}

    public static void verifySamePerson(ShiftSession session, IsolatedCashierShiftPeople people) throws Exception {
        var person = randomUUID();
        var start = Instant.now().minusSeconds(5);
        people.append(person, new Membership(randomUUID(), 1, session.manager(), session.station(),
                Role.R19, start, start.plusSeconds(240), false));
        people.append(person, new Membership(randomUUID(), 1, session.cashier(), session.station(),
                Role.R23, start, start.plusSeconds(240), false));
        assertTrue(session.candidates(session.station()).isEmpty());
        assertThrows(SecurityException.class, () -> session.execute(Action.ASSIGN, (actor, proof) -> fail()));
    }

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
        assertThrows(SecurityException.class, () -> session.candidates(station));
        people.append(managerPerson, managerRole);
        var directory = session.directory(station, access -> {
            access.accept(resource(source), station);
            return access;
        });
        assertThrows(com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged.class,
                () -> directory.accept(new Object(), station));
        assertThrows(SecurityException.class, () -> session.directory(station, access -> true));
        assertThrows(SecurityException.class, () -> session.directory(station, access -> {
            access.accept(resource(source), randomUUID());
            return null;
        }));
        assertThrows(com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged.class,
                () -> session.directory(station, access -> {
                    access.accept(new Object(), station);
                    return true;
                }));
        assertThrows(com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged.class,
                () -> session.candidates(randomUUID()));
        people.append(cashierPerson, new Membership(randomUUID(), 1, cashier, randomUUID(), Role.R23, start, end, false));
        people.append(cashierPerson, new Membership(randomUUID(), 1, cashier, station, Role.R23,
                start.minusSeconds(60), start, false));
        assertThrows(SecurityException.class, () -> session.execute(Action.ASSIGN, (actor, proof) -> fail()));
        assertTrue(session.candidates(station).isEmpty());
        var role = new Membership(randomUUID(), 1, cashier, station, Role.R23, start, end, false);
        people.append(cashierPerson, role);
        var rows = session.candidates(station);
        assertEquals(1, rows.size());
        assertEquals(cashier, rows.getFirst().accountId());
        assertFalse(rows.getFirst().displayName().isBlank());
        assertEquals("CashierCandidate[redacted]", rows.getFirst().toString());
        assertThrows(UnsupportedOperationException.class, rows::clear);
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
        var submitter = randomUUID();
        var alias = randomUUID();
        people.bindSubmitter(randomUUID(), submitter);
        people.bindSubmitter(cashierPerson, alias);
        assertThrows(SecurityException.class, () -> people.bindSubmitter(randomUUID(), alias));
        var other = randomUUID();
        people.bindSubmitter(randomUUID(), other);
        assertThrows(SecurityException.class, () -> session.count((actor, remit, proof) -> {
            proof.requireDistinct(resource(source), Action.COUNT, actor, station, cashier, List.of(manager));
            proof.requireDistinctSubmitter(resource(source), station, cashier, submitter);
            assertThrows(SecurityException.class, () ->
                    proof.requireDistinctSubmitter(resource(source), station, cashier, other));
            return true;
        }));
        for (var invalid : List.of(cashier, alias, randomUUID())) {
            assertThrows(SecurityException.class, () -> session.count((actor, remit, proof) -> {
                proof.requireDistinct(resource(source), Action.COUNT, actor, station, cashier, List.of(manager));
                proof.requireDistinctSubmitter(resource(source), station, cashier, invalid);
                return null;
            }));
        }
        assertThrows(SecurityException.class, () -> session.count((actor, remit, proof) -> {
            proof.requireDistinct(resource(source), Action.COUNT, actor, station, cashier, List.of(manager));
            return null;
        }));
        session.count((actor, remit, proof) -> {
            proof.requireDistinctSubmitter(resource(source), station, cashier, submitter);
            proof.requireDistinctSubmitter(resource(source), station, cashier, submitter);
            assertEquals(cashier, actor);
            var resource = resource(source);
            RemittanceAccess.Action.COUNT.requireScope(resource, remit, actor, station);
            proof.requireDistinct(resource, Action.COUNT, actor, station, cashier, List.of(manager));
            return true;
        });
        assertThrows(SecurityException.class, () -> session.count((actor, remit, proof) -> {
            proof.requireDistinctSubmitter(resource(source), station, cashier, submitter);
            proof.requireDistinct(resource(source), Action.COUNT, actor, station, cashier, List.of(previous, manager));
            return null;
        }));

        // The issued proof owns the lock through transaction completion. A competing fixture
        // withdrawal must fail closed and may only succeed on a new call after completion.
        var committed = new AtomicInteger(-1);
        var contested = new AtomicBoolean();
        session.count((actor, remit, proof) -> {
            proof.requireDistinct(resource(source), Action.COUNT, actor, station, cashier, List.of(manager));
            proof.requireDistinctSubmitter(resource(source), station, cashier, other);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    CompletableFuture.runAsync(() -> {
                        assertThrows(SecurityException.class, () -> people.withdrawSubmitter(other));
                        contested.set(true);
                    }).orTimeout(5, TimeUnit.SECONDS).join();
                }
                @Override public void afterCompletion(int status) { committed.set(status); }
            });
            return true;
        });
        assertTrue(contested.get());
        assertEquals(TransactionSynchronization.STATUS_COMMITTED, committed.get());
        // Retry on a different thread to detect a leaked reentrant lock on the issuing thread.
        CompletableFuture.runAsync(() -> people.withdrawSubmitter(other)).get(5, TimeUnit.SECONDS);
        assertThrows(SecurityException.class, () -> session.count((actor, remit, proof) -> {
            proof.requireDistinct(resource(source), Action.COUNT, actor, station, cashier, List.of(manager));
            proof.requireDistinctSubmitter(resource(source), station, cashier, other);
            return true;
        }));

        var rolledBack = new AtomicInteger(-1);
        var withdrawn = new AtomicBoolean();
        assertThrows(SecurityException.class, () -> session.count((actor, remit, proof) -> {
            proof.requireDistinct(resource(source), Action.COUNT, actor, station, cashier, List.of(manager));
            proof.requireDistinctSubmitter(resource(source), station, cashier, submitter);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public int getOrder() { return Integer.MIN_VALUE; }
                @Override public void beforeCommit(boolean readOnly) {
                    people.withdrawSubmitter(submitter);
                    withdrawn.set(true);
                }
                @Override public void afterCompletion(int status) {
                    rolledBack.set(status);
                }
            });
            return true;
        }));
        assertTrue(withdrawn.get());
        assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, rolledBack.get());
        assertThrows(SecurityException.class, () -> people.bindSubmitter(randomUUID(), submitter));
        assertThrows(SecurityException.class, () -> session.count((actor, remit, proof) -> {
            proof.requireDistinctSubmitter(resource(source), station, cashier, submitter);
            return true;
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
        assertTrue(session.candidates(station).isEmpty());
        assertThrows(SecurityException.class, () -> session.execute(Action.ASSIGN, (actor, proof) -> fail()));
        var lost = new AtomicBoolean();
        assertThrows(SecurityException.class, () -> session.directory(station, access -> {
            access.accept(resource(source), station);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public int getOrder() { return Integer.MIN_VALUE; }
                @Override public void beforeCommit(boolean readOnly) {
                    people.append(managerPerson, new Membership(managerRole.id(), 2, manager, station, Role.R19, start, end, true));
                    lost.set(true);
                }
            });
            return true;
        }));
        assertTrue(lost.get());
        assertThrows(SecurityException.class, () -> session.directory(station, access -> fail()));
        assertThrows(SecurityException.class, () -> session.candidates(station));
        assertThrows(SecurityException.class, () -> session.execute(Action.ASSIGN, (actor, proof) -> fail()));
    }

    private static Object resource(DataSource source) {
        return TransactionSynchronizationManager.getResource(source);
    }
}
