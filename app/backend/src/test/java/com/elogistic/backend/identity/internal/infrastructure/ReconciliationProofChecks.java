package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationAccess.Action;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.Duty;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.Permission;
import com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.Session;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** TEST only. A FINANCE login alone and even a full Station grant set must not confer R24. */
public final class ReconciliationProofChecks {
    private ReconciliationProofChecks() {}

    public static void verify(Session session) throws Exception {
        var actor = session.cashier();
        var org = randomUUID();
        var realm = new JdbcTemplate(session.source()).queryForObject(
                "SELECT identity.workforce_realm('TEST')", UUID.class);
        var start = Instant.now().minusSeconds(2);
        var person = randomUUID();
        var alias = randomUUID();
        var participants = List.of(session.courier(), randomUUID(), randomUUID()).stream().sorted().toList();
        var subjects = new HashMap<UUID,UUID>();
        subjects.put(actor, person);
        subjects.put(alias, person);
        participants.forEach(id -> subjects.put(id, randomUUID()));
        var read = Set.of(Permission.COD_RECONCILIATION_READ);
        var both = EnumSet.allOf(Permission.class);
        var id = randomUUID();
        var until = start.plusSeconds(240);
        var active = new Duty(id, 1, realm, org, actor, start, until, both, false);
        Function<CodReconciliationAccess, CodReconciliationAccess.Assignment> lookup =
                proof -> proof.requireCurrent(resource(session), org);
        for (var invalid : List.of(
                new Duty(id, 1, realm, org, actor, start, start.plusMillis(1), both, false),
                new Duty(id, 1, realm, org, actor, start.plusSeconds(180), until, both, false),
                new Duty(id, 1, realm, org, session.courier(), start, until, both, false),
                new Duty(id, 1, realm, org, actor, start, until, Set.of(Permission.COD_RECONCILIATION_CLOSE), false))) {
            var bad = new IsolatedReconciliationIssuer(session.source(), subjects);
            bad.append(invalid);
            assertThrows(SecurityException.class, () -> session.reconcile(bad, Action.READ, org, lookup));
            assertThrows(SecurityException.class, () -> session.reconcile(bad, Action.CLOSE, org, proof -> fail()));
        }
        var reader = new IsolatedReconciliationIssuer(session.source(), subjects);
        assertThrows(SecurityException.class, () -> session.reconcile(reader, Action.READ, org, lookup));
        assertThrows(SecurityException.class, () ->
                reader.append(new Duty(id, 1, randomUUID(), org, actor, start, until, read, false)));
        reader.append(new Duty(id, 1, realm, org, actor, start, until, read, false));
        assertEquals(Action.READ, session.reconcile(reader, Action.READ, org, lookup).action());
        assertThrows(SecurityException.class, () -> session.reconcile(reader, Action.CLOSE, org, proof -> fail()));
        assertThrows(SecurityException.class, () -> session.reconcile(reader, Action.READ, session.station(), lookup));
        assertThrows(SecurityException.class, () -> session.reconcile(reader, Action.READ, org, proof -> {
            proof.requireDistinct(resource(session), org, participants);
            return true;
        }));

        var issuer = new IsolatedReconciliationIssuer(session.source(), subjects);
        issuer.append(active);
        assertThrows(SecurityException.class, () -> session.reconcile(issuer, Action.CLOSE, org, lookup));
        assertThrows(SecurityException.class, () -> session.reconcile(issuer, Action.READ, org, proof -> true));
        assertThrows(SecurityException.class, () -> session.reconcile(issuer, Action.READ, org,
                proof -> proof.requireCurrent(new Object(), org)));
        assertThrows(SecurityException.class, () -> session.reconcile(issuer, Action.READ, org,
                proof -> proof.requireCurrent(resource(session), randomUUID())));
        for (var bad : List.of(List.<UUID>of(), List.of(actor), List.of(randomUUID()),
                List.of(alias, participants.getFirst()), List.of(participants.getFirst(), alias),
                List.of(participants.getFirst(), participants.getFirst()))) {
            assertThrows(SecurityException.class, () -> session.reconcile(issuer, Action.CLOSE, org, proof -> {
                proof.requireDistinct(resource(session), org, bad);
                return true;
            }));
        }
        assertThrows(SecurityException.class, () -> session.reconcile(issuer, Action.CLOSE, org, proof -> {
            proof.requireDistinct(resource(session), org, participants);
            assertThrows(SecurityException.class, () ->
                    proof.requireDistinct(resource(session), org, participants.subList(0, 2)));
            return true;
        }));
        var escaped = session.reconcile(issuer, Action.CLOSE, org, proof -> {
            var resource = resource(session);
            assertEquals(new CodReconciliationAccess.Assignment(actor, id, 1, org, Action.CLOSE), lookup.apply(proof));
            proof.requireDistinct(resource, org, participants);
            CompletableFuture.runAsync(() -> {
                assertThrows(SecurityException.class, () -> proof.requireCurrent(resource, org));
                assertThrows(SecurityException.class, () -> issuer.withdrawPerson(participants.getFirst()));
            }).orTimeout(5, TimeUnit.SECONDS).join();
            proof.requireDistinct(resource, org, participants);
            return proof;
        });
        assertThrows(SecurityException.class, () -> escaped.requireCurrent(null, org));

        for (int failure = 0; failure < 10; failure++) {
            // Exercise mutations before admission rechecks and after them, including
            // synchronizations registered later at the same default priority.
            int order = failure < 5 ? Integer.MIN_VALUE : Integer.MAX_VALUE;
            var changed = new IsolatedReconciliationIssuer(session.source(), subjects);
            changed.append(active);
            var outcome = new AtomicInteger(-1);
            int cause = failure % 5;
            assertThrows(SecurityException.class, () -> session.reconcile(changed, Action.CLOSE, org, proof -> {
                proof.requireDistinct(resource(session), org, participants);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public int getOrder() { return order; }
                    @Override public void beforeCommit(boolean readOnly) {
                        if (cause < 3) changed.withdrawPerson(participants.get(cause));
                        else changed.append(new Duty(id, 2, realm, org, actor, start, until, both, cause == 4));
                    }
                    @Override public void afterCompletion(int status) { outcome.set(status); }
                });
                return true;
            }));
            assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, outcome.get());
            if (order == Integer.MAX_VALUE) {
                // The refused mutation can be retried once the transaction releases the lock.
                assertEquals(actor, session.reconcile(changed, Action.READ, org, lookup).actorId());
                changed.append(new Duty(id, 2, realm, org, actor, start, until, both, true));
            }
            if (cause == 4 || order == Integer.MAX_VALUE) assertThrows(SecurityException.class, () -> session.reconcile(changed, Action.READ, org, lookup));
        }
    }

    private static Object resource(Session session) {
        return TransactionSynchronizationManager.getResource(session.source());
    }
}
