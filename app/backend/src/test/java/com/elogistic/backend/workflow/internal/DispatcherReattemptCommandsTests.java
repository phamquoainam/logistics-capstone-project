package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.*;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.dispatch.api.DeliveryReattempts.Request;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Subject;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Dispatcher;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Expected;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DispatcherReattemptCommandsTests {
    private final OperationalStaffAdmission identity = mock(OperationalStaffAdmission.class);
    private final DeliveryReattempts dispatch = mock(DeliveryReattempts.class);
    private final FailedDeliveryCommands orders = mock(FailedDeliveryCommands.class);
    private final DispatcherReattemptCommands commands = new DispatcherReattemptCommands("TEST", identity, dispatch, orders);
    private final Context actor = new Context(randomUUID(), randomUUID(), new Subject(randomUUID(), "Ops", 4));
    private final Object tx = new Object();
    private final UUID key = randomUUID(), site = randomUUID(), courier = randomUUID();
    private final Release load = new Release(new Binding(randomUUID(), randomUUID()), ref(1), courier, randomUUID(), 6);
    private final Request input = new Request(load, randomUUID(), ref(1), ref(2));
    private final Expected expected = new Expected(load, input.attempt(), input.history());
    private final Revision decision = ref(3);
    private final Assignment next = new Assignment(randomUUID(), site, courier, 1, State.ASSIGNED,
            List.of(new Item(load.binding(), load.custodyVersion())), Instant.EPOCH, Instant.EPOCH);
    private final AtomicReference<DeliveryReattempts.Access> access = new AtomicReference<>();
    private final AtomicReference<Dispatcher> proof = new AtomicReference<>();

    private static Revision ref(long version) { return new Revision(randomUUID(), version); }

    private Result result(boolean replay) {
        return new Result(next, new Receipt(randomUUID(), next.id(), key, Operation.CREATE, 1, Instant.EPOCH, replay));
    }

    private Result submit() { return commands.submit(actor, site, key, input); }

    @Test void authorizesOnlyOneExactDecisionAndExpiresBothProofs() {
        var saved = result(false);
        when(orders.approveReattempt(any(), eq(key), eq(expected))).thenAnswer(call -> {
            Dispatcher issued = call.getArgument(0);
            proof.set(issued);
            assertEquals(actor.actor().accountId(), issued.actorId());
            assertThrows(ScopeChanged.class, () -> issued.requireApproval(new Object(), load, input.attempt()));
            assertThrows(ScopeChanged.class, () -> issued.requireApproval(tx, load, ref(1)));
            assertThrows(ScopeChanged.class, () -> issued.requireReceipt(tx, load, key));
            assertThrows(ScopeChanged.class, () -> issued.requireLineage(tx, load, load, decision));
            issued.requireApproval(tx, load, input.attempt());
            return decision;
        });
        when(dispatch.submit(any(), eq(site), eq(key), eq(input))).thenAnswer(call -> {
            DeliveryReattempts.Approval issued = call.getArgument(0);
            access.set(issued);
            issued.requireCurrent(tx);
            assertEquals(actor.sessionId(), issued.sessionId());
            assertEquals(actor.requestId(), issued.requestId());
            assertEquals(4, issued.securityVersion());
            assertEquals(decision, issued.approve(tx, site, key, input));
            assertThrows(ScopeChanged.class, () -> proof.get().actorId());
            assertThrows(ScopeChanged.class, () -> issued.approve(tx, site, key, input));
            assertThrows(ScopeChanged.class, () -> issued.requireReceipt(tx, site, key, input));
            return saved;
        });
        assertSame(saved, submit());
        assertThrows(ScopeChanged.class, () -> access.get().accountId());
        verify(orders).approveReattempt(any(), eq(key), eq(expected));
        verify(identity, atLeastOnce()).requireCurrent(actor, tx);
    }

    @Test void recoveryAndKnownKeyNeverIssueAnOrdersDecision() {
        var replay = result(true);
        when(dispatch.recover(any(), eq(site), eq(key), eq(input))).thenAnswer(call -> {
            DeliveryReattempts.Access issued = call.getArgument(0);
            assertFalse(issued instanceof DeliveryReattempts.Approval);
            issued.requireReceipt(tx, site, key, input);
            return replay;
        });
        when(dispatch.submit(any(), eq(site), eq(key), eq(input))).thenAnswer(call -> {
            DeliveryReattempts.Approval issued = call.getArgument(0);
            issued.requireReceipt(tx, site, key, input);
            assertThrows(ScopeChanged.class, () -> issued.approve(tx, site, key, input));
            return replay;
        });
        assertSame(replay, commands.recover(actor, site, key, input));
        assertSame(replay, submit());
        verifyNoInteractions(orders);
    }

    @Test void rejectsChangedStationKeyReleaseOperationResourceOrThread() {
        when(dispatch.submit(any(), eq(site), eq(key), eq(input))).thenAnswer(call -> {
            DeliveryReattempts.Approval issued = call.getArgument(0);
            issued.requireCurrent(tx);
            var other = new Request(load, randomUUID(), input.attempt(), input.history());
            assertThrows(ScopeChanged.class, () -> issued.approve(tx, randomUUID(), key, input));
            assertThrows(ScopeChanged.class, () -> issued.approve(tx, site, randomUUID(), input));
            assertThrows(ScopeChanged.class, () -> issued.approve(tx, site, key, other));
            assertThrows(ScopeChanged.class, () -> issued.requireReceipt(new Object(), site, key, input));
            try (var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
                pool.submit(() -> assertThrows(ScopeChanged.class, () -> issued.approve(tx, site, key, input))).get();
            }
            return result(false);
        });
        assertThrows(ScopeChanged.class, this::submit);
        verifyNoInteractions(orders);
    }

    @Test void missingOrdersVerificationExpiresProofsAndAborts() {
        when(dispatch.submit(any(), eq(site), eq(key), eq(input))).thenAnswer(call -> {
            DeliveryReattempts.Approval issued = call.getArgument(0);
            access.set(issued);
            issued.approve(tx, site, key, input);
            fail("unverified decision");
            return null;
        });
        when(orders.approveReattempt(any(), eq(key), eq(expected))).thenAnswer(call -> {
            proof.set(call.getArgument(0));
            return decision;
        });
        assertThrows(ScopeChanged.class, this::submit);
        assertThrows(ScopeChanged.class, () -> proof.get().requireApproval(tx, load, input.attempt()));
        assertThrows(ScopeChanged.class, () -> access.get().requireCurrent(tx));
    }

    @Test void revokedIdentityAfterVerificationCannotPublishReceipt() {
        when(dispatch.recover(any(), eq(site), eq(key), eq(input))).thenAnswer(call -> {
            DeliveryReattempts.Access issued = call.getArgument(0);
            issued.requireReceipt(tx, site, key, input);
            doThrow(new ScopeChanged()).when(identity).requireCurrent(actor, tx);
            return result(true);
        });
        assertThrows(ScopeChanged.class, () -> commands.recover(actor, site, key, input));
        verifyNoInteractions(orders);
    }

    @Test void missingReceiptCheckWrongKeyAndFreshWriteOnRecoveryAreDenied() {
        var wrong = new Receipt(randomUUID(), next.id(), randomUUID(), Operation.CREATE, 1, Instant.EPOCH, true);
        when(dispatch.recover(any(), eq(site), eq(key), eq(input))).thenReturn(result(true))
                .thenAnswer(call -> {
                    call.<DeliveryReattempts.Access>getArgument(0).requireReceipt(tx, site, key, input);
                    return new Result(next, wrong);
                }).thenAnswer(call -> {
                    call.<DeliveryReattempts.Access>getArgument(0).requireReceipt(tx, site, key, input);
                    return result(false);
                });
        for (int i = 0; i < 3; i++)
            assertThrows(ScopeChanged.class, () -> commands.recover(actor, site, key, input));
        verifyNoInteractions(orders);
    }

    @Test void unissuedContextAndProductionCannotStartWork() {
        assertThrows(ScopeChanged.class, () -> new DispatcherReattemptCommands("PRODUCTION", identity, dispatch, orders));
        doThrow(new ScopeChanged()).when(identity).requireCurrent(actor);
        assertThrows(ScopeChanged.class, this::submit);
        assertThrows(ScopeChanged.class, () -> commands.recover(actor, site, key, input));
        verifyNoInteractions(dispatch, orders);
    }
}
