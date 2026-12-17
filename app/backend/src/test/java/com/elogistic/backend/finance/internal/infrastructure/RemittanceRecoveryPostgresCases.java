package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.finance.api.RemittanceAccess.Audience;
import com.elogistic.backend.finance.api.RemittanceAccess.Permission;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Scope;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.NoteCount;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Observed;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Declaration;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Due;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Selection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

public final class RemittanceRecoveryPostgresCases {
    private RemittanceRecoveryPostgresCases() {}

    /** Explicit synthetic opening for the exact test assignment. No runtime source is installed. */
    private static JdbcRemittanceShifts shifts(DataSource source, UUID station, UUID cashier, UUID shift, UUID desk) {
        var audit = randomUUID();
        return new JdbcRemittanceShifts(source, "TEST", (resource, env, locked) -> {
            assertSame(TransactionSynchronizationManager.getResource(source), resource);
            assertEquals("TEST", env);
            return new JdbcRemittanceShifts.Opening(new Reference(shift, 1), new Reference(desk, 1),
                    station, cashier, locked.start(), audit, List.of(desk));
        });
    }

    /** Permission and opening issuers are simulated. The ledger and transaction are PostgreSQL. */
    public static void verifyOpen(DataSource source, UUID request, UUID courier, UUID station,
                                  UUID shift, UUID desk, UUID cashier, UUID id, UUID second) {
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var store = shifts(source, station, cashier, shift, desk);
        var authority = ShiftLifecyclePostgresCases.countProof(source, station, cashier, List.of(desk));
        var selection = new Selection(courier, station, shift, 1, desk, 1, List.of(new Due(id, 4, 100001), new Due(second, 4, 125000)));
        var ref = new Reference(shift, 1);
        var assignment = new Reference(desk, 1);
        var scope = new Scope(new Reference(request, 1), ref, assignment, station, courier);
        var revoked = new AtomicBoolean();
        RemittanceAccess issuer = (resource, audience, actor, site, permission) -> {
            assertSame(resource, TransactionSynchronizationManager.getResource(source));
            if (!station.equals(site) || revoked.get()) throw new SecurityException();
            if (audience == Audience.COURIER && !courier.equals(actor)) throw new SecurityException();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (revoked.get()) throw new SecurityException();
                }
            });
        };
        assertThrows(IllegalStateException.class, () -> store.forSubmission(issuer, courier, selection));
        assertEquals(cashier, tx.execute(s -> store.forSubmission(issuer, courier, selection)).cashierId());
        assertEquals(cashier, tx.execute(s -> store.forCount(issuer, authority, cashier, scope, null)).cashierId());
        assertThrows(SecurityException.class, () -> tx.execute(s -> store.forCount(issuer, authority, randomUUID(), scope, null)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> store.forCount(issuer, authority, cashier,
                new Scope(new Reference(randomUUID(), 1), ref, assignment, station, courier), null)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> store.forCount(issuer, authority, cashier,
                new Scope(scope.request(), ref, new Reference(desk, 2), station, courier), null)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> store.forCount(issuer, authority, cashier,
                new Scope(scope.request(), ref, assignment, station, randomUUID()), null)));
        assertThrows(SecurityException.class, () -> tx.execute(s -> store.forClose(issuer, cashier,
                randomUUID(), ref, assignment, randomUUID())));
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(s -> {
            store.forCount(issuer, authority, cashier, scope, null);
            revoked.set(true);
        }));
        assertTrue(revoked.get());
    }

    public static void verifyClosure(DataSource source, UUID station, String open, String emptyClose) {
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
        var revoked = new AtomicBoolean();
        // Separate empty cash desk. Only the command with this exact key may close it.
        var emptyId = randomUUID();
        var otherCashier = randomUUID();
        var otherDesk = randomUUID();
        var emptyShift = new Reference(emptyId, 1);
        var assigned = new Reference(otherDesk, 1);
        var store = shifts(source, station, otherCashier, emptyId, otherDesk);
        jdbc.update(open, emptyId, station, otherCashier, otherDesk);
        RemittanceAccess issuer = (resource, channel, actor, site, permission) -> {
            assertSame(TransactionSynchronizationManager.getResource(source), resource);
            assertEquals(Audience.FINANCE, channel);
            assertEquals(station, site);
            assertEquals(otherCashier, actor);
            assertTrue(permission == Permission.COD_CASHIER_READ || permission == Permission.COD_CASHIER_CLOSE);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (revoked.get()) throw new SecurityException();
                }
            });
        };
        var closeKey = randomUUID();
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(s -> {
            store.forClose(issuer, otherCashier, station, emptyShift, assigned, closeKey);
            assertEquals(1, jdbc.update(emptyClose, randomUUID(), emptyId));
        }));
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(s -> {
            store.forClose(issuer, otherCashier, station, emptyShift, assigned, closeKey);
            assertEquals(1, jdbc.update(emptyClose, closeKey, emptyId));
            revoked.set(true);
        }));
        revoked.set(false);
        tx.executeWithoutResult(s -> {
            store.forClose(issuer, otherCashier, station, emptyShift, assigned, closeKey);
            assertEquals(1, jdbc.update(emptyClose, closeKey, emptyId));
        });
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                store.forClose(issuer, otherCashier, station, emptyShift, assigned, randomUUID())));
    }

    private static void verifyPermissions() {
        var physical = new Object();
        var actor = randomUUID();
        var site = randomUUID();
        for (var action : Action.values()) {
            var audience = switch (action) {
                case COURIER_HISTORY, SUBMIT -> Audience.COURIER;
                case CASHIER_HISTORY, COUNT, CLOSE -> Audience.FINANCE;
            };
            var needed = switch (action) {
                case COURIER_HISTORY -> Set.of(Permission.SITE_READ, Permission.COD_REMITTANCE_READ);
                case SUBMIT -> Set.of(Permission.SITE_READ, Permission.COD_REMITTANCE_READ, Permission.COD_REMITTANCE_SUBMIT);
                case CASHIER_HISTORY -> Set.of(Permission.COD_CASHIER_READ);
                case COUNT -> Set.of(Permission.COD_CASHIER_READ, Permission.COD_CASHIER_COUNT);
                case CLOSE -> Set.of(Permission.COD_CASHIER_READ, Permission.COD_CASHIER_CLOSE);
            };
            var grants = EnumSet.copyOf(needed);
            RemittanceAccess proof = (resource, channel, id, station, permission) -> {
                if (physical != resource || channel != audience || !actor.equals(id) || !site.equals(station)
                        || !grants.contains(permission)) throw new SecurityException();
            };
            action.requireScope(physical, proof, actor, site);
            assertThrows(SecurityException.class, () -> action.requireScope(new Object(), proof, actor, site));
            assertThrows(SecurityException.class, () -> action.requireScope(physical, proof, actor, randomUUID()));
            assertThrows(SecurityException.class, () -> action.requireScope(physical, proof, randomUUID(), site));
            for (var missing : needed) {
                grants.addAll(EnumSet.allOf(Permission.class));
                grants.remove(missing);
                assertThrows(SecurityException.class, () -> action.requireScope(physical, proof, actor, site));
            }
        }
    }

    /** Test issuer only. A successful historical lookup is not an authorization to post again. */
    public static void verify(DataSource source, UUID request, UUID key, UUID courier, UUID station,
                              UUID shift, UUID desk, UUID a, UUID b,
                              UUID cashier, UUID countKey, UUID receipt) {
        verifyPermissions();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setReadOnly(true);
        var store = new JdbcRemittanceRequests(source, "TEST");
        var lines = List.of(new Due(a, 4, 100001), new Due(b, 4, 125000));
        var preview = new Selection(courier, station, shift, 1, desk, 1, lines);
        var declared = List.of(new Declaration(b, 125000), new Declaration(a, 100001));
        var allowed = new AtomicBoolean(true);
        RemittanceAccess access = (resource, audience, actor, site, permission) -> {
            assertSame(resource, TransactionSynchronizationManager.getResource(source));
            assertEquals(Audience.COURIER, audience);
            assertTrue(permission == Permission.SITE_READ || permission == Permission.COD_REMITTANCE_READ);
            if (!courier.equals(actor) || !station.equals(site) || !allowed.get()) throw new SecurityException();
        };
        assertThrows(IllegalStateException.class, () -> store.recover(access, key, preview, declared));
        assertThrows(IllegalStateException.class, () -> new JdbcRemittanceRequests(source, "PRODUCTION"));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                store.recover(access, randomUUID(), preview, declared)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                new JdbcRemittanceRequests(source, "LOCAL").recover(access, key, preview, declared)));
        for (var foreign : List.of(new Selection(randomUUID(), station, shift, 1, desk, 1, lines),
                                   new Selection(courier, randomUUID(), shift, 1, desk, 1, lines))) {
            assertThrows(SecurityException.class, () -> tx.execute(s -> store.recover(access, key, foreign, declared)));
            // Even if the actor has access to another site, the original lookup remains site and actor bound.
            assertThrows(IllegalStateException.class, () -> tx.execute(s -> store.recover(
                    (resource, audience, actor, site, permission) -> assertSame(resource, TransactionSynchronizationManager.getResource(source)),
                    key, foreign, declared)));
        }
        for (var stale : List.of(new Selection(courier, station, shift, 2, desk, 1, lines),
                                 new Selection(courier, station, shift, 1, desk, 2, lines),
                                 new Selection(courier, station, shift, 1, randomUUID(), 1, lines),
                                 new Selection(courier, station, shift, 1, desk, 1, List.of(lines.getFirst())),
                                 new Selection(courier, station, shift, 1, desk, 1,
                                         List.of(new Due(a, 5, 100001), lines.getLast())))) {
            assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
                    store.recover(access, key, stale, declared)));
        }
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s -> store.recover(access, key, preview,
                List.of(new Declaration(a, 125000), new Declaration(b, 100001)))));
        var checked = new AtomicBoolean();
        assertThrows(SecurityException.class, () -> tx.execute(s -> store.recover((resource, audience, actor, site, permission) -> {
            access.requireGrant(resource, audience, actor, site, permission);
            if (permission == Permission.COD_REMITTANCE_READ && checked.getAndSet(true)) throw new SecurityException("revoked during read");
        }, key, preview, declared)));
        assertTrue(checked.get());
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(status -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (!allowed.get()) throw new SecurityException("revoked");
                }
            });
            assertEquals(request, store.recover(access, key, preview, declared));
            allowed.set(false);
        }));
        assertFalse(allowed.get());
        assertThrows(SecurityException.class, () -> tx.execute(s -> store.recover(access, key, preview, declared)));
        allowed.set(true);
        assertEquals(request, tx.execute(s -> store.recover(access, key, preview, declared.reversed())));
        String policy = "SIMULATED_VND_1";
        RemittanceAccess countAccess = (resource, audience, actor, site, permission) -> {
            assertSame(resource, TransactionSynchronizationManager.getResource(source));
            assertEquals(Audience.FINANCE, audience);
            assertEquals(Permission.COD_CASHIER_READ, permission);
            if (!allowed.get() || !actor.equals(cashier) || !site.equals(station)) throw new SecurityException();
        };
        var first = new Observed(a, 91001, List.of(new NoteCount(1, 1), new NoteCount(1000, 1),
                new NoteCount(20000, 2), new NoteCount(50000, 1)));
        var second = new Observed(b, 134000, List.of(new NoteCount(2000, 2), new NoteCount(10000, 1),
                new NoteCount(20000, 1), new NoteCount(100000, 1)));
        var counts = List.of(first, second);
        assertEquals(receipt, tx.execute(s -> store.recoverCount(countAccess, cashier, countKey,
                request, preview, policy, counts.reversed())));
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> store.recoverCount(countAccess, cashier,
                key, request, preview, policy, counts)));
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s -> store.recoverCount(countAccess, cashier,
                countKey, request, preview, "SIMULATED_VND_2", counts)));
        var replaced = new Selection(courier, station, shift, 1, desk, 2, lines);
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> store.recoverCount(countAccess, cashier,
                countKey, request, replaced, policy, counts)));
        var differentNotes = new Observed(a, 91001, List.of(new NoteCount(1, 1), new NoteCount(1000, 91)));
        for (var mismatch : List.of(List.of(first), List.of(first, first), List.of(differentNotes, second))) {
            assertThrows(IllegalArgumentException.class, () -> tx.execute(s -> store.recoverCount(countAccess, cashier,
                    countKey, request, preview, policy, mismatch)));
        }
        assertThrows(SecurityException.class, () -> tx.execute(s -> store.recoverCount(countAccess, randomUUID(),
                countKey, request, preview, policy, counts)));
        allowed.set(false);
        assertThrows(SecurityException.class, () -> tx.execute(s -> store.recoverCount(countAccess, cashier,
                countKey, request, preview, policy, counts)));
    }
}
