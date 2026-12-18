package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedCashierShiftPeople.Membership;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedCashierShiftPeople.Role;
import com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.Session;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Requires the isolated six-grant RemittanceWorkforceFixture and signed transport. */
public final class HolderProofChecks {
    private HolderProofChecks() {}

    public static void verify(Session session) throws Exception {
        var site = session.station();
        var courier = session.courier();
        var cashier = session.cashier();
        for (var action : List.of(Action.SUBMIT, Action.CLOSE)) {
            for (boolean alias : List.of(true, false)) {
                var people = new IsolatedCashierShiftPeople(session.source());
                var start = Instant.now().minusSeconds(5);
                var person = randomUUID();
                var member = new Membership(randomUUID(), 1, cashier, site, Role.R23,
                        start, start.plusSeconds(240), false);
                people.append(person, member);
                assertThrows(SecurityException.class, () -> session.execute(action, (actor, access) ->
                        people.withHolder(action, actor, site, access, pair -> {
                            pair.requireDistinct(resource(session), site, courier, cashier);
                            return true;
                        })));
                people.bindSubmitter(alias ? person : randomUUID(), courier);
                if (alias) {
                    assertThrows(SecurityException.class, () -> session.execute(action, (actor, access) ->
                            people.withHolder(action, actor, site, access, pair -> {
                                pair.requireDistinct(resource(session), site, courier, cashier);
                                return true;
                            })));
                    continue;
                }
                var escaped = session.execute(action, (actor, access) ->
                        people.withHolder(action, actor, site, access, pair -> {
                            pair.requireDistinct(resource(session), site, courier, cashier);
                            pair.requireDistinct(resource(session), site, courier, cashier);
                            return pair;
                        }));
                assertThrows(SecurityException.class, () -> escaped.requireDistinct(null, site, courier, cashier));
                assertThrows(SecurityException.class, () -> session.execute(action, (actor, access) ->
                        people.withHolder(action, actor, site, access, pair -> true)));
                for (int n : List.of(0, 1, 2, 3)) {
                    assertThrows(SecurityException.class, () -> session.execute(action, (actor, access) ->
                            people.withHolder(action, actor, site, access, pair -> {
                                pair.requireDistinct(resource(session), site, courier, cashier);
                                pair.requireDistinct(n == 0 ? new Object() : resource(session),
                                        n == 1 ? randomUUID() : site, n == 2 ? randomUUID() : courier,
                                        n == 3 ? randomUUID() : cashier);
                                return true;
                            })));
                }
                var outcome = new AtomicInteger(-1);
                assertThrows(SecurityException.class, () -> session.execute(action, (actor, access) ->
                        people.withHolder(action, actor, site, access, pair -> {
                            pair.requireDistinct(resource(session), site, courier, cashier);
                            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                                @Override public int getOrder() { return Integer.MIN_VALUE; }
                                @Override public void beforeCommit(boolean readOnly) {
                                    if (action == Action.CLOSE) people.withdrawSubmitter(courier);
                                    else people.append(person, new Membership(member.id(), 2, cashier, site, Role.R23,
                                            member.from(), member.until(), true));
                                }
                                @Override public void afterCompletion(int status) { outcome.set(status); }
                            });
                            return true;
                        })));
                assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, outcome.get());
            }
        }
        var people = new IsolatedCashierShiftPeople(session.source());
        for (var action : List.of(Action.COUNT, Action.COURIER_HISTORY, Action.CASHIER_HISTORY)) {
            assertThrows(SecurityException.class, () -> session.execute(action, (actor, access) ->
                    people.withHolder(action, actor, site, access, pair -> fail())));
        }
    }

    private static Object resource(Session session) {
        return TransactionSynchronizationManager.getResource(session.source());
    }
}
