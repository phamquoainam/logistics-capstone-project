package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.dispatch.internal.application.CourierHandback;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.KeyState;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierHandbackConfirmation;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierHandbackEvidence;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierHandbackLookup;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierHandbackRecovery;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDeliveryAssignments;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.workflow.internal.DispatcherFirstFailure;
import com.elogistic.backend.orders.api.FirstFailureReads;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.workflow.internal.CourierFailureCommands;
import com.elogistic.backend.workflow.internal.DispatcherReattemptCommands;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * V94 component probe for an isolated, two-item V93 cohort. Call after the first failure
 * commits. The caller supplies the owning Orders command and its verification callback.
 * Direct inserts exercise the storage boundary, not an application command or an HTTP route.
 */
final class DeliveryReattemptPostgresCases {
    @FunctionalInterface
    interface Approval {
        Revision approve(OperationalStaffAdmission.Context actor, UUID key);
    }

    private enum Case { OTHER, FAKE, MOVEMENT, KEY, MISSING, ROLLBACK, VALID, NO_FINANCE }

    /** Exercises the Dispatch writer with native authorization and Orders approval. */
    static void verifyCommand(DataSource data, OperationalStaffAdmission ops, UUID site,
                              DeliveryReattempts.Request request, FailedDeliveryCommands orders) {
        var jdbc = new JdbcTemplate(data);
        var enabled = new AtomicBoolean(true);
        var assignments = new JdbcDeliveryAssignments(data, "TEST", () -> true);
        var port = new DispatcherReattemptCommands("TEST", ops, assignments.reattempts(enabled::get), orders);
        var key = randomUUID();
        var original = request.release();
        var binding = original.binding();
        var before = jdbc.queryForList("""
            SELECT parcel_id,current_courier_id,current_movement_id,custody_version FROM dispatch.pilot_custody
            WHERE shipment_id=? ORDER BY parcel_id
            """, binding.shipmentId());
        assertEquals(2, before.size());
        class Native implements DeliveryAssignments.OpsAccess {
            final OperationalStaffAdmission.Context actor;
            Native(OperationalStaffAdmission.Context actor) { this.actor = actor; }
            public UUID accountId() { ops.requireCurrent(actor); return actor.actor().accountId(); }
            public UUID sessionId() { ops.requireCurrent(actor); return actor.sessionId(); }
            public long securityVersion() { ops.requireCurrent(actor); return actor.actor().securityVersion(); }
            public UUID requestId() { ops.requireCurrent(actor); return actor.requestId(); }
            public void requireCurrent(Object resource) { ops.requireCurrent(actor, resource); }
        }
        String token = "scoped-issued-ops";
        var originals = assignments.reattemptOriginals(enabled::get);
        var reference = original.assignment();
        var sibling = before.stream().map(row -> (UUID) row.get("parcel_id"))
                .filter(parcel -> !parcel.equals(binding.parcelId())).findFirst().orElseThrow();
        var peer = new Binding(sibling, binding.shipmentId());
        var calls = new AtomicInteger();
        var escaped = new AtomicReference<DeliveryAssignments.View>();
        BiFunction<DeliveryAssignments.View, DeliveryReattempts.Lookup, DeliveryAssignments.Result> forbidden =
                (view, mode) -> { calls.incrementAndGet(); throw new AssertionError("unexpected Orders lookup"); };
        assertEquals(DeliveryAssignments.Code.PRECONDITION_STALE, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> originals.withOriginal(new Native(c), site, key,
                        binding, new Revision(reference.id(), reference.version() + 1), forbidden))).code());
        assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> originals.withOriginal(new Native(c), site, key,
                        new Binding(binding.parcelId(), randomUUID()), reference, forbidden))).code());
        assertEquals(DeliveryAssignments.Code.AUTHORITY_REQUIRED, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> originals.withOriginal(new Native(c), randomUUID(), key,
                        binding, reference, forbidden))).code());
        assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> port.recover(c, site, key, request))).code());
        assertEquals(DeliveryAssignments.Code.AUTHORITY_REQUIRED, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> port.submit(c, randomUUID(), key, request))).code());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_disposition", Integer.class));
        assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> {
                    var result = originals.withOriginal(new Native(c), site, key, binding, reference, (view, mode) -> {
                        assertEquals(DeliveryReattempts.Lookup.CANDIDATE, mode);
                        return port.submit(c, site, key, request);
                    });
                    assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_disposition", Integer.class));
                    assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_reattempt_link", Integer.class));
                    enabled.set(false);
                    return result;
                })).code());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_disposition", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_reattempt_link", Integer.class));
        enabled.set(true);
        var result = ops.execute(token, randomUUID(), c -> originals.withOriginal(new Native(c), site, key,
                binding, reference, (view, mode) -> {
                    assertEquals(DeliveryReattempts.Lookup.CANDIDATE, mode);
                    return port.submit(c, site, key, request);
                }));
        assertFalse(result.receipt().replayed());
        assertEquals(key, result.receipt().operationKey());
        var next = result.assignment();
        assertNotEquals(original.assignment().id(), next.id());
        assertEquals(site, next.siteId());
        assertEquals(original.courierId(), next.courierId());
        assertEquals(1L, next.version());
        assertEquals(List.of(new DeliveryAssignments.Item(binding, original.custodyVersion())), next.items());
        var recovered = ops.execute(token, randomUUID(), c -> port.recover(c, site, key, request));
        assertTrue(recovered.receipt().replayed());
        assertEquals(result.receipt().id(), recovered.receipt().id());
        assertEquals(next, recovered.assignment());
        assertEquals(recovered, ops.execute(token, randomUUID(), c -> port.submit(c, site, key, request)));
        assertEquals(DeliveryAssignments.Code.IDEMPOTENCY_CONFLICT, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> originals.withOriginal(new Native(c), site, key,
                        peer, reference, forbidden))).code());
        assertEquals(0, calls.get());
        assertEquals(recovered, ops.execute(token, randomUUID(), c -> originals.withOriginal(new Native(c), site, key,
                binding, reference, (view, mode) -> {
                    assertEquals(DeliveryReattempts.Lookup.RECORDED, mode);
                    assertEquals(reference.id(), view.assignment().id());
                    escaped.set(view);
                    return port.recover(c, site, key, request);
                })));
        assertEquals(DeliveryAssignments.Code.AUTHORITY_REQUIRED, assertThrows(DeliveryAssignments.Failure.class,
                () -> escaped.get().assignment()).code());
        System.out.println("CUR07 original assignment stale/mixed/foreign/sibling denied before lookup; recorded scope expired");
        var changed = new DeliveryReattempts.Request(original, randomUUID(), request.attempt(), request.history());
        assertEquals(DeliveryAssignments.Code.IDEMPOTENCY_CONFLICT, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> port.recover(c, site, key, changed))).code());
        assertEquals(DeliveryAssignments.Code.IDEMPOTENCY_CONFLICT, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> assignments.command(new Native(c), site, key,
                        new DeliveryAssignments.Create(next.courierId(), next.items()), DeliveryAssignments.Pending::replay))).code());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_disposition", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_reattempt_link", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt", Integer.class));
        assertEquals(before, jdbc.queryForList("""
            SELECT parcel_id,current_courier_id,current_movement_id,custody_version FROM dispatch.pilot_custody
            WHERE shipment_id=? ORDER BY parcel_id
            """, binding.shipmentId()));
        assertEquals(next.id(), jdbc.queryForObject("""
            SELECT assignment_id FROM dispatch.delivery_assignment_revision
            WHERE parcel_id=? ORDER BY revision DESC LIMIT 1
            """, UUID.class, binding.parcelId()));
        assertEquals(original.assignment().id(), jdbc.queryForObject("""
            SELECT assignment_id FROM dispatch.delivery_assignment_revision
            WHERE shipment_id=? AND parcel_id<>? ORDER BY revision DESC LIMIT 1
            """, UUID.class, binding.shipmentId(), binding.parcelId()));
        System.out.println("CUR07 native Dispatcher command rollback=true replay=true cross_command_denied=true custody_same=true");
    }


    static DeliveryAssignments.Result verifyCommand(DataSource data, OperationalStaffAdmission ops, UUID site,
            Binding binding, Revision reference, FirstFailureReads reads, FailedDeliveryCommands orders) {
        var jdbc = new JdbcTemplate(data);
        var enabled = new AtomicBoolean(true);
        var assignments = new JdbcDeliveryAssignments(data, "TEST", () -> true);
        var commands = new DispatcherReattemptCommands("TEST", ops, assignments.reattempts(enabled::get), orders);
        var key = randomUUID();
        var port = new DispatcherFirstFailure(ops, assignments.reattemptOriginals(enabled::get), reads, commands);
        var before = jdbc.queryForList("""
            SELECT parcel_id,current_courier_id,current_movement_id,custody_version FROM dispatch.pilot_custody
            WHERE shipment_id=? ORDER BY parcel_id
            """, binding.shipmentId());
        assertEquals(2, before.size());
        class Native implements DeliveryAssignments.OpsAccess {
            final OperationalStaffAdmission.Context actor;
            Native(OperationalStaffAdmission.Context actor) { this.actor = actor; }
            public UUID accountId() { ops.requireCurrent(actor); return actor.actor().accountId(); }
            public UUID sessionId() { ops.requireCurrent(actor); return actor.sessionId(); }
            public long securityVersion() { ops.requireCurrent(actor); return actor.actor().securityVersion(); }
            public UUID requestId() { ops.requireCurrent(actor); return actor.requestId(); }
            public void requireCurrent(Object resource) { ops.requireCurrent(actor, resource); }
        }
        String token = "scoped-issued-ops";
        assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> port.recover(c, site, binding, reference, key))).code());
        assertEquals(DeliveryAssignments.Code.AUTHORITY_REQUIRED, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> port.submit(c, randomUUID(), binding, reference, key))).code());
        assertEquals(DeliveryAssignments.Code.PRECONDITION_STALE, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> port.submit(c, site, binding,
                        new Revision(reference.id(), reference.version() + 1), key))).code());
        assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> port.submit(c, site,
                        new Binding(randomUUID(), binding.shipmentId()), reference, key))).code());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_disposition", Integer.class));
        assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> {
                    var result = port.submit(c, site, binding, reference, key);
                    assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_disposition", Integer.class));
                    assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_reattempt_link", Integer.class));
                    enabled.set(false);
                    return result;
                })).code());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_disposition", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_reattempt_link", Integer.class));
        enabled.set(true);
        var result = ops.execute(token, randomUUID(), c -> port.submit(c, site, binding, reference, key));
        assertFalse(result.receipt().replayed());
        assertEquals(key, result.receipt().operationKey());
        var next = result.assignment();
        assertNotEquals(reference.id(), next.id());
        assertEquals(site, next.siteId());
        var current = before.stream().filter(row -> binding.parcelId().equals(row.get("parcel_id")))
                .findFirst().orElseThrow();
        assertEquals(current.get("current_courier_id"), next.courierId());
        assertEquals(1L, next.version());
        assertEquals(List.of(new DeliveryAssignments.Item(binding, (Long) current.get("custody_version"))), next.items());
        var recovered = ops.execute(token, randomUUID(), c -> port.recover(c, site, binding, reference, key));
        assertTrue(recovered.receipt().replayed());
        assertEquals(result.receipt().id(), recovered.receipt().id());
        assertEquals(next, recovered.assignment());
        assertEquals(recovered, ops.execute(token, randomUUID(), c -> port.submit(c, site, binding, reference, key)));
        var sibling = before.stream().map(row -> (UUID) row.get("parcel_id"))
                .filter(parcel -> !parcel.equals(binding.parcelId())).findFirst().orElseThrow();
        var changed = new Binding(sibling, binding.shipmentId());
        assertEquals(DeliveryAssignments.Code.IDEMPOTENCY_CONFLICT, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> port.recover(c, site, changed, reference, key))).code());
        assertEquals(DeliveryAssignments.Code.IDEMPOTENCY_CONFLICT, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> assignments.command(new Native(c), site, key,
                        new DeliveryAssignments.Create(next.courierId(), next.items()), DeliveryAssignments.Pending::replay))).code());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_disposition", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_reattempt_link", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt", Integer.class));
        assertEquals(before, jdbc.queryForList("""
            SELECT parcel_id,current_courier_id,current_movement_id,custody_version FROM dispatch.pilot_custody
            WHERE shipment_id=? ORDER BY parcel_id
            """, binding.shipmentId()));
        assertEquals(next.id(), jdbc.queryForObject("""
            SELECT assignment_id FROM dispatch.delivery_assignment_revision
            WHERE parcel_id=? ORDER BY revision DESC LIMIT 1
            """, UUID.class, binding.parcelId()));
        assertEquals(reference.id(), jdbc.queryForObject("""
            SELECT assignment_id FROM dispatch.delivery_assignment_revision
            WHERE shipment_id=? AND parcel_id<>? ORDER BY revision DESC LIMIT 1
            """, UUID.class, binding.shipmentId(), binding.parcelId()));
        System.out.println("CUR07 native Dispatcher command rollback=true replay=true cross_command_denied=true custody_same=true");
        return recovered;
    }

    /** Build a fresh issuer after the next failure and handback decision. No saved Orders proof. */
    static void verifyRecorded(DataSource data, OperationalStaffAdmission ops, UUID site, Binding binding,
            Revision reference, FirstFailureReads reads, FailedDeliveryCommands orders, DeliveryAssignments.Result prior) {
        var assignments = new JdbcDeliveryAssignments(data, "TEST", () -> true);
        var commands = new DispatcherReattemptCommands("TEST", ops, assignments.reattempts(() -> true), orders);
        var port = new DispatcherFirstFailure(ops, assignments.reattemptOriginals(() -> true), reads, commands);
        var key = prior.receipt().operationKey();
        var token = "scoped-issued-ops";
        assertEquals(prior, ops.execute(token, randomUUID(), c -> port.recover(c, site, binding, reference, key)));
        assertEquals(prior, ops.execute(token, randomUUID(), c -> port.submit(c, site, binding, reference, key)));
        assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND, assertThrows(DeliveryAssignments.Failure.class,
                () -> ops.execute(token, randomUUID(), c -> port.recover(c, site, binding, reference, randomUUID()))).code());
        assertEquals(1, new JdbcTemplate(data).queryForObject(
                "SELECT count(*) FROM dispatch.delivery_reattempt_link", Integer.class));
        System.out.println("CUR07 Dispatcher fresh recovery v5 matched, duplicate read only, unknown key denied");
    }


    @FunctionalInterface
    interface CourierCall {
        UUID run(java.util.function.Function<DeliveryAssignments.CourierAccess, UUID> work);
    }

    /** Probe before the successful confirmation. Each write must roll back, leaving its key unused. */
    static void verifyPendingLookup(DataSource data, CourierCall owner, JdbcCourierHandbackConfirmation writer,
                                    CourierHandback.Command command, HandbackRequestReads.History history) {
        var lookup = new JdbcCourierHandbackLookup(data, "TEST", () -> true, new HandbackRequestReads.CourierRecovery() {
            public <T> T withOriginal(HandbackRequestReads.CourierLookupAccess proof, Revision request, UUID station,
                                      UUID courier, UUID key, java.util.function.BiFunction<HandbackRequestReads.Designation,
                                      HandbackRequestReads.History, T> projection) {
                return fail("pending receipt reached Orders");
            }
        });
        var recovery = new JdbcCourierHandbackRecovery(data, "TEST", () -> true, history);
        var reference = command.original();
        for (boolean fresh : List.of(true, false)) {
            var issued = new AtomicBoolean();
            var failure = assertThrows(IllegalStateException.class, () -> owner.run(actor -> {
                var pending = writer.confirm(actor, command);
                assertEquals(reference, pending.original());
                assertNotNull(pending.confirmed().id());
                issued.set(true);
                var result = fresh ? lookup.recover(actor, reference.station().id(), reference.request(), command.key())
                                   : recovery.recover(actor, command);
                return result.confirmed().id();
            }));
            assertTrue(issued.get());
            assertEquals("COURIER_HANDBACK_UNAVAILABLE", failure.getMessage());
            var evidence = new JdbcCourierHandbackEvidence(data, () -> true);
            assertEquals(command.key(), owner.run(actor -> evidence.withKey(actor, command.key(), reference, true,
                    locked -> {
                        assertEquals(KeyState.VERIFIED_UNUSED, locked.state());
                        return command.key();
                    })));
        }
    }

    /** Only for the current released Courier, before reporting the selected failure. */
    static void verifySelection(DataSource data, UUID site, CourierCall owner, CourierCall foreign,
                                Release expected, java.util.Optional<Revision> approval) {
        var enabled = new AtomicBoolean(true);
        var source = new JdbcDeliveryAssignments(data, "TEST", () -> true).failureSelections(enabled::get);
        var ref = expected.assignment();
        var parcel = expected.binding();
        var result = owner.run(actor -> source.withCurrent(actor, site, parcel, ref, physical -> {
            assertEquals(expected, physical.effective());
            assertEquals(approval, physical.approval());
            return physical.effective().movementId();
        }));
        assertEquals(expected.movementId(), result);
        var reached = new AtomicBoolean();
        class Probe {
            void denied(CourierCall caller, UUID station, Binding item, Revision assignment) {
                assertThrows(DeliveryAssignments.Failure.class, () -> caller.run(actor ->
                        source.withCurrent(actor, station, item, assignment, ignored -> {
                            reached.set(true);
                            return randomUUID();
                        })));
                assertFalse(reached.get());
            }
        }
        var probe = new Probe();
        // This second Courier has assignment read but no failure grant at the Station.
        assertThrows(CourierSites.ScopeChanged.class, () -> foreign.run(actor ->
                source.withCurrent(actor, site, parcel, ref, ignored -> fail("unauthorized Courier"))));
        probe.denied(owner, randomUUID(), parcel, ref);
        probe.denied(owner, site, new Binding(parcel.parcelId(), randomUUID()), ref);
        probe.denied(owner, site, new Binding(randomUUID(), parcel.shipmentId()), ref);
        probe.denied(owner, site, parcel, new Revision(ref.id(), ref.version() + 1));
        var gateLost = assertThrows(DeliveryAssignments.Failure.class, () -> owner.run(actor ->
                source.withCurrent(actor, site, parcel, ref, selected -> {
                    enabled.set(false);
                    return selected.effective().movementId();
                })));
        assertFalse(enabled.get());
        assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE, gateLost.code());
    }

    /** Both Stations must admit the same native Courier. Only the Assignment may
     * designate the return Station, including on replay of the original Orders key.
     * Run before and after the successful request on the assigned Station. */
    static void verifyOtherHandbackStation(DataSource data, CourierCall owner,
            JdbcDeliveryAssignments issuer, UUID assigned, UUID other,
            com.elogistic.backend.workflow.internal.CourierHandbackRequests requests,
            UUID key, List<FailedDeliveryCommands.Expected> lines) {
        assertNotEquals(assigned, other);
        for (var site : List.of(assigned, other)) {
            assertEquals(site, owner.run(actor -> issuer.withHandbackAssignments(actor, site, () -> true, proof -> {
                proof.requireCurrent(TransactionSynchronizationManager.getResource(data));
                return site;
            })));
        }
        var jdbc = new JdbcTemplate(data);
        String count = "SELECT count(*) FROM orders.handback_request";
        var before = jdbc.queryForObject(count, Long.class);
        var denied = assertThrows(DeliveryAssignments.Failure.class, () -> owner.run(actor ->
                issuer.withHandbackAssignments(actor, other, () -> true, proof ->
                        requests.request(actor, TransactionSynchronizationManager.getResource(data),
                                proof, key, lines).request().id())));
        assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND, denied.code());
        assertEquals(before, jdbc.queryForObject(count, Long.class));
    }

    @FunctionalInterface
    interface SecondFailure {
        UUID run(DeliveryAssignments.CourierAccess actor, DeliveryReattempts port,
                 DeliveryReattempts.Request original, Release effective, boolean recover);
    }

    /** Call only after verifyCommand on a fresh cohort. No SQL mutations or synthetic approvals here. */
    static void verifySuccessor(DataSource data, UUID site, DeliveryReattempts.Request request,
                                CourierCall owner, CourierCall other, SecondFailure orders) {
        var jdbc = new JdbcTemplate(data);
        var enabled = new AtomicBoolean(true);
        var port = new JdbcDeliveryAssignments(data, "TEST", () -> true).reattempts(enabled::get);
        var original = request.release();
        var binding = original.binding();
        var link = jdbc.queryForMap("""
            SELECT assignment_id,decision_id FROM dispatch.delivery_reattempt_link
            WHERE parcel_id=? AND shipment_id=? AND attempt_id=?
            """, binding.parcelId(), binding.shipmentId(), request.attempt().id());
        var effective = new Release(binding, new Revision((UUID) link.get("assignment_id"), 1),
            original.courierId(), original.movementId(), original.custodyVersion());
        var decision = new Revision((UUID) link.get("decision_id"), 3);
        var wrongRelease = new DeliveryReattempts.Request(original, randomUUID(), request.attempt(), request.history());
        class Probe {
            void denied(CourierCall caller, UUID station, DeliveryReattempts.Request input,
                        Release proposed, Revision previous, DeliveryAssignments.Code code) {
                assertEquals(code, assertThrows(DeliveryAssignments.Failure.class, () ->
                    caller.run(actor -> {
                        port.requireSuccessor(actor, TransactionSynchronizationManager.getResource(data),
                            station, input, proposed, previous);
                        return null;
                    })).code());
            }
        }
        var probe = new Probe();
        probe.denied(other, site, request, effective, decision, DeliveryAssignments.Code.AUTHORITY_REQUIRED);
        probe.denied(owner, randomUUID(), request, effective, decision, DeliveryAssignments.Code.AUTHORITY_REQUIRED);
        probe.denied(owner, site, wrongRelease, effective, decision, DeliveryAssignments.Code.PRECONDITION_STALE);
        probe.denied(owner, site, request, original, decision, DeliveryAssignments.Code.PRECONDITION_STALE);
        probe.denied(owner, site, request, effective, new Revision(randomUUID(), 3), DeliveryAssignments.Code.PRECONDITION_STALE);
        probe.denied(owner, site, request, effective, new Revision(decision.id(), 2), DeliveryAssignments.Code.PRECONDITION_STALE);
        var history = new Revision(request.history().id(), 3);
        class Recorded {
            void verify(CourierCall caller, Revision expected, Revision approval) {
                caller.run(actor -> {
                    port.requireRecordedSuccessor(actor, TransactionSynchronizationManager.getResource(data),
                        site, original, effective, expected, approval);
                    return effective.assignment().id();
                });
            }
        }
        verifySelection(data, site, owner, other, effective, java.util.Optional.of(history));
        var selection = new JdbcDeliveryAssignments(data, "TEST", () -> true).failureSelections(() -> true);
        assertEquals(DeliveryAssignments.Code.PRECONDITION_STALE, assertThrows(DeliveryAssignments.Failure.class,
                () -> owner.run(actor -> selection.withCurrent(actor, site, binding, original.assignment(),
                        ignored -> fail("superseded assignment")))).code());
        var recorded = new Recorded();
        recorded.verify(owner, history, decision);
        assertEquals(DeliveryAssignments.Code.AUTHORITY_REQUIRED, assertThrows(DeliveryAssignments.Failure.class,
            () -> recorded.verify(other, history, decision)).code());
        assertEquals(DeliveryAssignments.Code.PRECONDITION_STALE, assertThrows(DeliveryAssignments.Failure.class,
            () -> recorded.verify(owner, new Revision(randomUUID(), 3), decision)).code());
        assertEquals(DeliveryAssignments.Code.PRECONDITION_STALE, assertThrows(DeliveryAssignments.Failure.class,
            () -> recorded.verify(owner, request.history(), decision)).code());
        assertEquals(DeliveryAssignments.Code.PRECONDITION_STALE, assertThrows(DeliveryAssignments.Failure.class,
            () -> recorded.verify(owner, history, new Revision(randomUUID(), 3))).code());
        var held = jdbc.queryForList("""
            SELECT parcel_id,current_courier_id,current_movement_id,custody_version FROM dispatch.pilot_custody
            WHERE shipment_id=? ORDER BY parcel_id
            """, binding.shipmentId());
        assertEquals(2, held.size());
        assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE, assertThrows(DeliveryAssignments.Failure.class, () ->
            owner.run(actor -> {
                var receipt = orders.run(actor, port, request, effective, false);
                enabled.set(false);
                return receipt;
            })).code());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt", Integer.class));
        enabled.set(true);
        var receipt = owner.run(actor -> orders.run(actor, port, request, effective, false));
        assertNotNull(receipt);
        assertEquals(receipt, owner.run(actor -> orders.run(actor, port, request, effective, true)));
        assertEquals(receipt, owner.run(actor -> orders.run(actor, port, request, effective, false)));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt", Integer.class));
        assertEquals(1, jdbc.queryForObject("""
            SELECT count(*) FROM orders.failed_delivery_attempt
            WHERE parcel_id=? AND shipment_id=? AND assignment_id=? AND assignment_version=1
              AND attempt_number=2 AND history_version=4 AND receipt_id=?
            """, Integer.class, binding.parcelId(), binding.shipmentId(), effective.assignment().id(), receipt));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt", Integer.class));
        assertEquals(held, jdbc.queryForList("""
            SELECT parcel_id,current_courier_id,current_movement_id,custody_version FROM dispatch.pilot_custody
            WHERE shipment_id=? ORDER BY parcel_id
            """, binding.shipmentId()));
        System.out.println("CUR07 successor denied=6 rollback=true second=1 replay=true custody_same=true");
    }

    /** This negative fixture has all M4 grants including DELIVERY_CONFIRM, but no BC-074 grant. */
    static void verifyMissingFailurePermission(DataSource data, UUID site, Release effective, CourierCall owner) {
        var jdbc = new JdbcTemplate(data);
        var permissions = jdbc.queryForList("""
            SELECT permission FROM dispatch.operational_site_assignment
            WHERE account_id=? AND site_id=? AND state='ACTIVE'
              AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp()
            """, String.class, effective.courierId(), site);
        assertTrue(permissions.containsAll(List.of("SITE_READ", "DELIVERY_ASSIGNMENT_READ", "DELIVERY_CONFIRM")));
        assertFalse(permissions.contains("DELIVERY_FAILURE_CONFIRM"));
        var gate = new JdbcDeliveryAssignments(data, "TEST", () -> true).failureAccess(() -> true);
        var before = jdbc.queryForList("SELECT id FROM orders.failed_delivery_attempt ORDER BY id");
        assertThrows(CourierSites.ScopeChanged.class, () -> owner.run(actor -> {
            gate.require(actor, TransactionSynchronizationManager.getResource(data), site, effective);
            throw new AssertionError("DELIVERY_CONFIRM admitted a failed delivery");
        }));
        assertEquals(before, jdbc.queryForList("SELECT id FROM orders.failed_delivery_attempt ORDER BY id"));
        System.out.println("CUR07 missing_failure_permission denied=true attempts_same=true");
    }

    /**
     * BC-074, after a committed refusal. The fixture supplies separate old and fresh
     * admissions, and revokes only the failure grant via Workforce. A successful
     * assignment read after re-login distinguishes missing action from missing Site.
     */
    static void verifyFailureRevocation(DataSource data, UUID site, DeliveryReattempts.Request prior,
            FailedDeliveryCommands orders, FailedDeliveryCommands.FailureInput input, CourierCall owner,
            Runnable revoke, CourierCall fresh) {
        var jdbc = new JdbcTemplate(data);
        var assignments = new JdbcDeliveryAssignments(data, "TEST", () -> true);
        var port = assignments.reattempts(() -> true);
        var effective = input.release();
        var binding = effective.binding();
        var decision = new Revision(jdbc.queryForObject("""
                SELECT decision_id FROM dispatch.delivery_reattempt_link
                WHERE parcel_id=? AND shipment_id=? AND assignment_id=? AND attempt_id=?
                """, UUID.class, binding.parcelId(), binding.shipmentId(), effective.assignment().id(),
                prior.attempt().id()), 3);
        java.util.function.Function<DeliveryAssignments.CourierAccess, UUID> read = actor -> {
            port.requireSuccessor(actor, TransactionSynchronizationManager.getResource(data),
                    site, prior, effective, decision);
            return effective.assignment().id();
        };
        assertEquals(effective.assignment().id(), owner.run(read));
        var courier = effective.courierId();
        String active = """
                SELECT count(*) FROM dispatch.operational_site_assignment
                WHERE account_id=? AND site_id=? AND permission='DELIVERY_FAILURE_CONFIRM' AND state='ACTIVE'
                """;
        assertEquals(1, jdbc.queryForObject(active, Integer.class, courier, site));
        var workflow = new CourierFailureCommands(orders, assignments.failureAccess(() -> true), port);
        var denied = new FailedDeliveryCommands.Authority() {
            public void requireCurrent(Object resource, Release r) { throw new AssertionError("unadmitted current"); }
            public void requireReceipt(Object resource, Release r, UUID key) { throw new AssertionError("unadmitted receipt"); }
            public void requireLineage(Object resource, Release original, Release r, Revision d) {
                throw new AssertionError("unadmitted lineage");
            }
        };
        java.util.function.Function<DeliveryAssignments.CourierAccess, UUID> lookup =
                actor -> workflow.recover(actor, site, denied, input).id();
        String held = """
                SELECT parcel_id, current_courier_id, current_movement_id, custody_version
                FROM dispatch.pilot_custody WHERE shipment_id=? ORDER BY parcel_id
                """;
        var before = jdbc.queryForList(held, binding.shipmentId());
        assertEquals(2, before.size());
        revoke.run();
        assertEquals(0, jdbc.queryForObject(active, Integer.class, courier, site));
        assertThrows(IdentityCommandFailure.class, () -> owner.run(lookup));
        assertThrows(IdentityCommandFailure.class, () -> owner.run(read));
        assertEquals(effective.assignment().id(), fresh.run(read));
        verifyMissingFailurePermission(data, site, effective, fresh);
        assertThrows(CourierSites.ScopeChanged.class, () -> fresh.run(lookup));
        var other = new FailedDeliveryCommands.FailureInput(randomUUID(), effective, input.expectedHistory(),
                input.completionVersion(), input.reason(), input.contact(), input.site(), input.courierConfirmed());
        for (var command : List.of(input, other)) {
            assertThrows(CourierSites.ScopeChanged.class, () -> fresh.run(actor ->
                    workflow.confirm(actor, site, denied, command, java.util.Optional.of(prior)).id()));
        }
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt", Integer.class));
        assertEquals(before, jdbc.queryForList(held, binding.shipmentId()));
        System.out.println("CUR07 revoked_failure_confirm prior_session_denied=true fresh_receipt_denied=true "
                + "assignment_read_preserved=true active_grants=0 custody_same=true");
    }

    /**
     * Run in place of the revoke callback in verifyFailureRevocation. The sibling
     * still has its original Release and no attempt. Both commands use the same
     * exact input and native session. Only the failure source is switched off,
     * and only after the first insert and an observed blocked Workforce writer.
     */
    static void raceFailureRevocation(DataSource data, Binding sibling, CourierCall owner,
            Consumer<Runnable> revoke,
            BiFunction<DeliveryAssignments.CourierAccess,
                    BooleanSupplier, UUID> append) {
        var jdbc = new JdbcTemplate(data);
        var enabled = new AtomicBoolean(true);
        String written = """
                SELECT count(*) FROM orders.failed_delivery_attempt
                WHERE shipment_id=? AND parcel_id=?
                """;
        assertEquals(0, jdbc.queryForObject(written, Integer.class, sibling.shipmentId(), sibling.parcelId()));
        try (var workers = Executors.newFixedThreadPool(2)) {
            var revoking = new AtomicReference<Future<?>>();
            var retrying = new AtomicReference<Future<?>>();
            assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE, assertThrows(DeliveryAssignments.Failure.class,
                    () -> owner.run(actor -> {
                        UUID receipt = append.apply(actor, enabled::get);
                        assertNotNull(receipt);
                        assertEquals(1, jdbc.queryForObject(written, Integer.class,
                                sibling.shipmentId(), sibling.parcelId()));
                        revoking.set(workers.submit(() -> revoke.accept(() -> {
                            // Called on the Workforce connection after revoke, before commit.
                            assertEquals(0, jdbc.queryForObject(written, Integer.class,
                                    sibling.shipmentId(), sibling.parcelId()));
                            retrying.set(workers.submit(() -> {
                                var denied = assertThrows(IdentityCommandFailure.class, () ->
                                        owner.run(current -> append.apply(current, () -> true)));
                                assertEquals(IdentityCommandFailure.Code.SESSION_INVALID, denied.code());
                            }));
                            awaitBlockedByCurrent(jdbc, retrying.get());
                        })));
                        awaitBlockedByCurrent(jdbc, revoking.get());
                        enabled.set(false);
                        return receipt;
                    })).code());
            revoking.get().get(10, TimeUnit.SECONDS);
            assertNotNull(retrying.get());
            retrying.get().get(10, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        } catch (ExecutionException | TimeoutException failure) {
            throw new AssertionError(failure);
        }
        assertEquals(0, jdbc.queryForObject(written, Integer.class, sibling.shipmentId(), sibling.parcelId()));
        System.out.println("CUR07 workforce_blocked=true source_loss_rollback=true courier_blocked=true "
                + "revoked_session_denied=true sibling_attempts=0");
    }

    private static void awaitBlockedByCurrent(JdbcTemplate jdbc, Future<?> other) {
        // Isolated cohort, one competing transaction at a time. Require an actual
        // PostgreSQL wait edge in this database, not just a slow second thread.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime() < deadline && !other.isDone()) {
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT FROM pg_catalog.pg_locks w
                    WHERE NOT w.granted AND w.database=(SELECT oid FROM pg_catalog.pg_database
                    WHERE datname=current_database()) AND pg_backend_pid()=ANY(pg_catalog.pg_blocking_pids(w.pid)))
                    """, Boolean.class))) {
                assertFalse(other.isDone());
                return;
            }
            LockSupport.parkNanos(5_000_000);
        }
        throw new AssertionError("Expected the other transaction to wait on this transaction");
    }

    private static byte[] digest(UUID key) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(key.toString().getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static void verify(DataSource data, OperationalStaffAdmission ops, UUID site, Binding b, UUID courier,
                       UUID other, Revision attempt, Approval approval) {
        exercise(data, ops, site, b, courier, other, attempt, approval,
                Case.OTHER, Case.FAKE, Case.MOVEMENT, Case.KEY, Case.MISSING, Case.ROLLBACK, Case.VALID);
    }

    /** Run only on the isolated Business cohort before Finance V91 is installed. */
    static void verifyMissingFinance(DataSource data, OperationalStaffAdmission ops, UUID site, Binding b,
                                     UUID courier, UUID other, Revision attempt, Approval approval) {
        var jdbc = new JdbcTemplate(data);
        assertEquals("BUSINESS", jdbc.queryForObject(
                "SELECT owner_type FROM orders.pilot_shipment WHERE id=?", String.class, b.shipmentId()));
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                "SELECT to_regclass('finance.cod_obligation') IS NULL", Boolean.class));
        String revisions = """
                SELECT parcel_id, assignment_id, assignment_version, revision
                FROM dispatch.delivery_assignment_revision WHERE shipment_id=? ORDER BY parcel_id, revision
                """;
        var original = jdbc.queryForList(revisions, b.shipmentId());
        exercise(data, ops, site, b, courier, other, attempt, approval, Case.NO_FINANCE);
        assertEquals(original, jdbc.queryForList(revisions, b.shipmentId()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt", Integer.class));
        System.out.println("CUR07 business missing_finance blocked=true history_same=true terminal_writes=0");
    }

    private static void exercise(DataSource data, OperationalStaffAdmission ops, UUID site, Binding b,
                                 UUID courier, UUID other, Revision attempt, Approval approval, Case... cases) {
        var jdbc = new JdbcTemplate(data);
        String custody = """
                SELECT parcel_id, current_courier_id, current_movement_id, custody_version
                FROM dispatch.pilot_custody WHERE shipment_id=? ORDER BY parcel_id
                """;
        var before = jdbc.queryForList(custody, b.shipmentId());
        assertEquals(2, before.size());
        for (var held : before) assertEquals(courier, held.get("current_courier_id"));
        var row = jdbc.queryForMap("""
                SELECT id, assignment_id, assignment_version, release_operation_id, movement_id, custody_version
                FROM orders.failed_delivery_source WHERE parcel_id=? AND shipment_id=? AND courier_id=?
                """, b.parcelId(), b.shipmentId(), courier);
        var key = randomUUID();
        var next = randomUUID();
        for (Case variant : cases) {
            try {
                ops.execute("scoped-issued-ops", randomUUID(), c -> {
                    var decision = approval.approve(c, key);
                    assertEquals(3, decision.version());
                    jdbc.update("""
                        INSERT INTO dispatch.delivery_assignment(id,version,site_id,courier_id,environment,state,operation,
                        actor_id,session_id,security_version,operation_key,receipt_id,payload_digest,created_at)
                        VALUES (?,1,?,?,'TEST','ASSIGNED','CREATE',?,?,?,?,?,?,clock_timestamp())
                        """,next,site,(variant == Case.OTHER)?other:courier,c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),
                        (variant == Case.KEY)?randomUUID():key,randomUUID(),digest(key));
                    jdbc.update("""
                        INSERT INTO dispatch.delivery_reattempt_link(assignment_id,assignment_version,original_id,original_version,
                        shipment_id,parcel_id,source_id,attempt_id,decision_id,release_operation_id,movement_id,custody_version)
                        VALUES (?,1,?,?,?,?,?,?,?,?,?,?)
                        """,next,row.get("assignment_id"),row.get("assignment_version"),b.shipmentId(),b.parcelId(),row.get("id"),
                        attempt.id(),(variant == Case.FAKE)?randomUUID():decision.id(),row.get("release_operation_id"),
                        (variant == Case.MOVEMENT)?randomUUID():row.get("movement_id"),row.get("custody_version"));
                    if (variant == Case.MISSING) return 0;
                    jdbc.update("""
                        INSERT INTO dispatch.delivery_assignment_item(assignment_id,assignment_version,parcel_id,shipment_id,custody_version)
                        VALUES (?,1,?,?,?)
                        """,next,b.parcelId(),b.shipmentId(),row.get("custody_version"));
                    assertEquals(1,jdbc.update("""
                        INSERT INTO dispatch.delivery_assignment_revision(parcel_id,shipment_id,revision,source_reference,booking_operation_key,
                             observation,created_at,assignment_id,assignment_version)
                        SELECT r.parcel_id,r.shipment_id,r.revision+1,r.source_reference,r.booking_operation_key,'ACTIVE',h.created_at,h.id,1
                        FROM dispatch.delivery_assignment h CROSS JOIN dispatch.delivery_assignment_revision r WHERE h.id=? AND r.parcel_id=?
                        ORDER BY r.revision DESC LIMIT 1
                        """,next,b.parcelId()));
                    if (variant == Case.ROLLBACK) throw new IllegalArgumentException("ROLLBACK");
                    return 1;
                });
                assertEquals(Case.VALID, variant);
            } catch (RuntimeException ex) {
                String expected = switch (variant) {
                    case VALID -> throw ex;
                    case NO_FINANCE -> "REATTEMPT_COD_SOURCE_REQUIRED";
                    case ROLLBACK -> "ROLLBACK";
                    case MISSING -> "DELIVERY_ASSIGNMENT_SET_INCOMPLETE";
                    default -> "REATTEMPT_DECISION_REQUIRED";
                };
                Throwable cause = ex;
                while (cause.getCause() != null) cause = cause.getCause();
                if (variant == Case.NO_FINANCE
                        && (!(cause instanceof java.sql.SQLException sql) || !"23514".equals(sql.getSQLState()))) throw ex;
                if (cause.getMessage() == null || !cause.getMessage().contains(expected)) throw ex;
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_disposition", Integer.class));
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_reattempt_link", Integer.class));
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment WHERE id=?", Integer.class, next));
            }
            assertEquals(before, jdbc.queryForList(custody, b.shipmentId()));
            System.out.println("CUR07 " + variant + " custody_same=true");
        }
        if (cases.length == 1 && cases[0] == Case.NO_FINANCE) return;
        // Simulate losing the response after commit. Recover by the original key before any retry.
        var recovered = ops.execute("scoped-issued-ops", randomUUID(), c -> {
            var decision = approval.approve(c, key);
            return jdbc.queryForObject("""
                    SELECT l.assignment_id
                    FROM dispatch.delivery_reattempt_link l
                    JOIN dispatch.delivery_assignment a ON a.id=l.assignment_id AND a.version=l.assignment_version
                    WHERE a.actor_id=? AND a.operation_key=? AND a.site_id=? AND a.courier_id=?
                      AND l.decision_id=? AND l.attempt_id=? AND l.parcel_id=? AND l.shipment_id=?
                    """, UUID.class, c.actor().accountId(), key, site, courier, decision.id(), attempt.id(),
                    b.parcelId(), b.shipmentId());
        });
        assertEquals(next, recovered);
        assertEquals(before, jdbc.queryForList(custody, b.shipmentId()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_disposition", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_reattempt_link", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment_item WHERE assignment_id=?", Integer.class, next));
        var current = jdbc.queryForMap("""
                SELECT DISTINCT ON (parcel_id) assignment_id, assignment_version, observation
                FROM dispatch.delivery_assignment_revision WHERE parcel_id=? ORDER BY parcel_id, revision DESC
                """, b.parcelId());
        assertEquals(next, current.get("assignment_id"));
        assertEquals(1L, current.get("assignment_version"));
        assertEquals("ACTIVE", current.get("observation"));
        assertEquals(row.get("assignment_id"), jdbc.queryForObject("""
                SELECT assignment_id FROM dispatch.delivery_assignment_revision
                WHERE shipment_id=? AND parcel_id<>? ORDER BY revision DESC LIMIT 1
                """, UUID.class, b.shipmentId(), b.parcelId()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt", Integer.class));
        System.out.println("CUR07 exact parcel active=true sibling_same=true original_decision=true terminal_writes=0");
    }
}
