package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.Session;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;

/** Explicit PG fixture only. Exercises the two orderings without posting any cash. */
final class RemittanceRevocationChecks {
    private RemittanceRevocationChecks() {}

    @FunctionalInterface
    interface Revoke {
        void execute(Runnable afterRevokeBeforeCommit);
    }

    static void countFirst(Session session, Revoke revoke) throws Exception {
        var jdbc = new JdbcTemplate(session.source());
        var completed = new AtomicInteger(-1);
        var revoked = new AtomicBoolean();
        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<?> writer = session.execute(Action.COUNT, (actor, proof) -> {
                Object holder = TransactionSynchronizationManager.getResource(session.source());
                assertEquals(session.cashier(), actor);
                Action.COUNT.requireScope(holder, proof, actor, session.station());
                var waiting = pool.submit(() -> revoke.execute(() -> revoked.set(true)));
                awaitBlockedPeer(jdbc);
                assertFalse(waiting.isDone());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) { assertFalse(revoked.get()); }
                    @Override public void afterCompletion(int status) { completed.set(status); }
                });
                Action.COUNT.requireScope(holder, proof, actor, session.station());
                return waiting;
            });
            writer.get(15, TimeUnit.SECONDS);
        }
        assertTrue(revoked.get());
        assertEquals(TransactionSynchronization.STATUS_COMMITTED, completed.get());
        assertStale(session, Action.COUNT);
    }

    static void revokeFirst(Session session, Revoke revoke) throws Exception {
        session.execute(Action.CLOSE, (actor, proof) -> Boolean.TRUE);
        var jdbc = new JdbcTemplate(session.source());
        var staged = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var writer = pool.submit(() -> revoke.execute(() -> {
                staged.countDown();
                awaitBlockedPeer(jdbc);
            }));
            assertTrue(staged.await(15, TimeUnit.SECONDS));
            assertStale(session, Action.CLOSE);
            writer.get(15, TimeUnit.SECONDS);
        }
        assertStale(session, Action.CLOSE);
    }

    // The fixture owns an isolated database and one competing writer. Observe the actual
    // lock tag and blocker PID, even when the first read preceded the peer connection.
    private static void awaitBlockedPeer(JdbcTemplate jdbc) {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        do {
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT FROM pg_locks held JOIN pg_locks waiting
                            USING (locktype, database, classid, objid, objsubid)
                        WHERE held.locktype='advisory' AND held.pid=pg_backend_pid() AND held.granted
                          AND NOT waiting.granted AND held.pid=ANY(pg_blocking_pids(waiting.pid)))
                    """, Boolean.class))) return;
            try {
                Thread.sleep(10);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        } while (System.nanoTime() < deadline);
        fail("Expected the competing transaction to wait on this admission");
    }

    private static void assertStale(Session session, Action action) {
        var denied = assertThrows(FinanceChargesAdmission.Failure.class, () ->
                session.execute(action, (actor, proof) -> fail("Revoked session entered Finance")));
        assertEquals(FinanceChargesAdmission.Code.SESSION_INVALID, denied.code());
    }

    static void assertFresh(Session session, Action... withdrawn) throws Exception {
        session.execute(Action.CASHIER_HISTORY, (actor, proof) -> Boolean.TRUE);
        for (var action : withdrawn) {
            assertThrows(CourierSites.ScopeChanged.class, () ->
                    session.execute(action, (actor, proof) -> fail("Withdrawn permission entered Finance")));
        }
    }
}
