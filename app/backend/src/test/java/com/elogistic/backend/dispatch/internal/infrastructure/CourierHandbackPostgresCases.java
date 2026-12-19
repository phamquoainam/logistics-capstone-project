package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.orders.api.FailedDeliveryReads.AttemptEvidence;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.KeyState;
import com.elogistic.backend.dispatch.internal.domain.StationHandback;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;

/** Joined TEST location only. Each call needs a fresh native transaction with the same real Courier. */
public final class CourierHandbackPostgresCases {
    private CourierHandbackPostgresCases() {}

    @FunctionalInterface
    public interface Transactions {
        UUID execute(Function<CourierAccess, UUID> work);
    }

    /** A fresh session has no command key. Missing evidence must not look like an empty queue. */
    public static void verifyPending(DataSource source, Transactions calls, Designation original) {
        var enabled = new AtomicBoolean(true);
        var evidence = new JdbcCourierHandbackEvidence(source, enabled::get);
        var station = original.station().id();
        var request = original.request();
        calls.execute(actor -> {
            assertTrue(evidence.pending(actor, station, request));
            return request.id();
        });
        assertThrows(DataAccessException.class, () -> calls.execute(actor -> {
            evidence.pending(actor, UUID.randomUUID(), request);
            return request.id();
        }));
        assertThrows(DataAccessException.class, () -> calls.execute(actor -> {
            evidence.pending(actor, station, new Revision(UUID.randomUUID(), 1));
            return request.id();
        }));
        assertThrows(IllegalStateException.class, () -> calls.execute(actor -> {
            evidence.pending(actor, station, new Revision(request.id(), request.version() + 1));
            return request.id();
        }));
        assertThrows(IllegalStateException.class, () -> calls.execute(actor -> {
            assertTrue(evidence.pending(actor, station, request));
            enabled.set(false);
            return request.id();
        }));
        assertFalse(enabled.get());
    }

    /** Run after the committed Courier confirmation and again after the Station receipt. */
    public static void verifyNotPending(DataSource source, Transactions calls, Designation original) {
        var evidence = new JdbcCourierHandbackEvidence(source, () -> true);
        calls.execute(actor -> {
            assertFalse(evidence.pending(actor, original.station().id(), original.request()));
            return original.request().id();
        });
    }

    public record Receipt(UUID key, UUID id) {
        @Override public String toString() { return "HandbackReceipt[redacted]"; }
    }

    /** Supply both real attempts from the same Orders fixture and the actual V94 successor. */
    public static Receipt verifyReattempt(DataSource source, Transactions calls, Designation original,
            StationHandback.Request checked, DeliveryReattemptLink link, AttemptEvidence second) throws Exception {
        var evidence = new JdbcCourierHandbackEvidence(source, () -> true);
        var key = UUID.randomUUID();
        var altered = new DeliveryReattemptLink(link.next(), link.assignedAt(), UUID.randomUUID(), link.approvalEvidence());
        assertThrows(DataAccessException.class, () -> calls.execute(actor -> evidence.withKey(actor, key, original, true, locked -> {
            locked.requireOriginalRelease(TransactionSynchronizationManager.getResource(source), altered, second);
            return key;
        })));
        assertThrows(IllegalStateException.class, () -> calls.execute(actor -> evidence.withKey(actor, key, original, true, locked -> {
            locked.requireOriginalRelease(new Object(), link, second);
            return key;
        })));
        assertThrows(IllegalStateException.class, () -> calls.execute(actor -> evidence.withKey(actor, key, original, true, locked -> {
            locked.requireOriginalRelease(TransactionSynchronizationManager.getResource(source), link, link.approvalEvidence());
            return key;
        })));
        return verify(source, calls, original, checked, locked ->
                locked.requireOriginalRelease(TransactionSynchronizationManager.getResource(source), link, second));
    }

    /** Run once on a fresh V93 designation. The fixture neither provisions nor retains authority. */
    public static Receipt verify(DataSource source, Transactions calls, Designation original,
                                 StationHandback.Request checked) throws Exception {
        return verify(source, calls, original, checked, locked -> {});
    }

    private static Receipt verify(DataSource source, Transactions calls, Designation original,
            StationHandback.Request checked, java.util.function.Consumer<JdbcCourierHandbackEvidence.Locked> verifyRelease)
            throws Exception {
        var gate = new AtomicBoolean(true);
        var evidence = new JdbcCourierHandbackEvidence(source, gate::get);
        var escaped = new AtomicReference<JdbcCourierHandbackEvidence.Locked>();
        var first = UUID.randomUUID();
        class Writer {
            UUID confirm(UUID key, boolean rollback) {
                return calls.execute(actor -> evidence.withKey(actor, key, original, true, locked -> {
                    escaped.set(locked);
                    if (locked.state() == KeyState.RECORDED) return locked.original().confirmed().id();
                    assertEquals(KeyState.VERIFIED_UNUSED, locked.state());
                    verifyRelease.accept(locked);
                    var observed = locked.observedAt();
                    var id = locked.record(checked, observed);
                    var recovered = locked.original();
                    assertEquals(original, recovered.original());
                    assertEquals(checked, recovered.confirmed().request());
                    assertEquals(id, recovered.confirmed().id());
                    assertEquals(observed, recovered.confirmed().confirmedAt());
                    if (rollback) throw new IllegalArgumentException("ROLLBACK_COURIER_TEST");
                    return id;
                }));
            }
        }
        var writer = new Writer();
        var failure = assertThrows(IllegalArgumentException.class, () -> writer.confirm(first, true));
        assertEquals("ROLLBACK_COURIER_TEST", failure.getMessage());
        assertThrows(IllegalStateException.class, () -> escaped.get().state());
        calls.execute(actor -> evidence.withKey(actor, first, original, true, locked -> {
            assertEquals(KeyState.VERIFIED_UNUSED, locked.state());
            return first;
        }));
        // The callback returns with the feature still enabled. Withdraw it only at commit.
        var aborted = assertThrows(IllegalStateException.class, () -> calls.execute(actor -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public int getOrder() { return HIGHEST_PRECEDENCE; }
                @Override public void beforeCommit(boolean readOnly) { gate.set(false); }
            });
            return evidence.withKey(actor, first, original, true, locked -> locked.record(checked, locked.observedAt()));
        }));
        assertEquals("COURIER_HANDBACK_UNAVAILABLE", aborted.getMessage());
        assertFalse(gate.get());
        gate.set(true);
        calls.execute(actor -> evidence.withKey(actor, first, original, true, locked -> {
            assertEquals(KeyState.VERIFIED_UNUSED, locked.state());
            return first;
        }));
        var winners = new ConcurrentHashMap<UUID, UUID>();
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var writers = List.of(first, UUID.randomUUID()).stream().map(key -> pool.submit(() -> {
                barrier.await(15, TimeUnit.SECONDS);
                try {
                    winners.put(key, writer.confirm(key, false));
                } catch (DataAccessException conflict) {
                    assertTrue(conflict.getMostSpecificCause().getMessage().contains("IDEMPOTENCY_CONFLICT"));
                }
                return key;
            })).toList();
            for (var attempt : writers) attempt.get(45, TimeUnit.SECONDS);
        }
        assertEquals(1, winners.size());
        var key = winners.keySet().iterator().next();
        assertEquals(winners.get(key), writer.confirm(key, false));
        assertThrows(IllegalStateException.class, () -> escaped.get().state());
        var other = new Revision(original.station().id(), original.station().version() + 1);
        var wrong = new Designation(original.request(), other, original.shipmentId(), original.courierId(), original.items());
        assertThrows(DataAccessException.class, () -> calls.execute(actor ->
                evidence.withKey(actor, key, wrong, true, locked -> fail("wrong Station revision admitted"))));
        gate.set(false);
        assertThrows(IllegalStateException.class, () -> writer.confirm(key, false));
        return new Receipt(key, winners.get(key));
    }
}
