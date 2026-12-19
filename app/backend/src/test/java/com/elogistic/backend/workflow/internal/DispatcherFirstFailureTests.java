package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.*;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Subject;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Expected;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.FirstFailureReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DispatcherFirstFailureTests {
    private final OperationalStaffAdmission identity = mock(OperationalStaffAdmission.class);
    private final FirstFailureReads orders = mock(FirstFailureReads.class);
    private final DispatcherReattemptCommands commands = mock(DispatcherReattemptCommands.class);
    private final Context actor = new Context(randomUUID(), randomUUID(), new Subject(randomUUID(), "Ops", 3));
    private final UUID site = randomUUID(), key = randomUUID(), courier = randomUUID(), operation = randomUUID();
    private final Object holder = new Object();
    private final Binding parcel = new Binding(randomUUID(), randomUUID());
    private final Revision revision = new Revision(randomUUID(), 2);
    private final Release release = new Release(parcel, revision, courier, randomUUID(), 7);
    private final Expected expected = new Expected(release, new Revision(randomUUID(), 1), new Revision(randomUUID(), 2));
    private final DeliveryReattempts.Request input =
            new DeliveryReattempts.Request(release, operation, expected.attempt(), expected.history());
    private final FirstFailureReads.Original original = mock(FirstFailureReads.Original.class);
    private final View load = mock(View.class);
    private final Result saved = mock(Result.class);
    private FirstFailureReads.Access access;
    private Function<FirstFailureReads.Original, Result> callback;
    private DeliveryReattempts.Lookup lookup = DeliveryReattempts.Lookup.CANDIDATE;
    private final DispatcherFirstFailure service = new DispatcherFirstFailure(identity, (ops, station, k, b, ref, work) -> {
        assertEquals(site, station);
        assertEquals(key, k);
        assertEquals(parcel, b);
        assertEquals(revision, ref);
        ops.requireCurrent(holder);
        var result = work.apply(load, lookup);
        assertNotNull(access);
        assertFalse(access instanceof OpsAccess);
        assertThrows(ScopeChanged.class, access::actorId);
        assertThrows(ScopeChanged.class, () -> callback.apply(original));
        return result;
    }, orders, commands);

    @BeforeEach void setup() {
        when(load.assignment()).thenReturn(new Assignment(revision.id(), site, courier, revision.version(),
                State.ASSIGNED, List.of(new Item(parcel, 6)), Instant.EPOCH, Instant.EPOCH));
        when(original.expected()).thenReturn(expected);
        when(original.releaseOperationId()).thenReturn(operation);
    }

    private void resolve(boolean recovery, boolean verify) {
        if (recovery) lookup = DeliveryReattempts.Lookup.RECORDED;
        var answer = (org.mockito.stubbing.Answer<Result>) call -> {
            access = call.getArgument(0);
            callback = call.getArgument(5);
            assertEquals(actor.actor().accountId(), access.actorId());
            if (verify) access.requireOriginal(holder, site, parcel, revision, key, recovery);
            return callback.apply(original);
        };
        if (recovery) when(orders.<Result>withRecorded(any(), eq(site), eq(parcel), eq(revision), eq(key), any())).thenAnswer(answer);
        else when(orders.<Result>withCandidate(any(), eq(site), eq(parcel), eq(revision), eq(key), any())).thenAnswer(answer);
    }

    @Test void firstAttemptUsesOnlyResolvedEvidenceAndClosesTheCallback() {
        resolve(false, true);
        when(commands.submit(actor, site, key, input)).thenReturn(saved);
        assertSame(saved, service.submit(actor, site, parcel, revision, key));
        assertThrows(ScopeChanged.class, () -> callback.apply(original));
        assertThrows(ScopeChanged.class, access::actorId);
        verify(commands).submit(actor, site, key, input);
        verifyNoMoreInteractions(commands);
    }

    @Test void recordedDecisionCannotIssueNewApproval() {
        resolve(true, true);
        when(commands.recover(actor, site, key, input)).thenReturn(saved);
        assertSame(saved, service.recover(actor, site, parcel, revision, key));
        verify(commands).recover(actor, site, key, input);
        verifyNoMoreInteractions(commands);
        verify(orders, never()).withCandidate(any(), any(), any(), any(), any(), any());
    }

    @Test void duplicateSubmissionResolvesOnlyTheRecordedDecision() {
        resolve(true, true);
        when(commands.recover(actor, site, key, input)).thenReturn(saved);
        assertSame(saved, service.submit(actor, site, parcel, revision, key));
        verify(commands).recover(actor, site, key, input);
        verifyNoMoreInteractions(commands);
        verify(orders, never()).withCandidate(any(), any(), any(), any(), any(), any());
    }

    @Test void missingDispatchKeyCannotReadOrdersOrStartAWrite() {
        assertEquals(Code.RESOURCE_NOT_FOUND, assertThrows(Failure.class,
                () -> service.recover(actor, site, parcel, revision, key)).code());
        verifyNoInteractions(orders, commands);
    }

    @Test void recoveryMissNeverFallsBackToSubmit() {
        lookup = DeliveryReattempts.Lookup.RECORDED;
        assertThrows(ScopeChanged.class, () -> service.recover(actor, site, parcel, revision, key));
        verifyNoInteractions(commands);
        verify(orders, never()).withCandidate(any(), any(), any(), any(), any(), any());
    }

    @Test void changedAssignmentDeniedBeforeConsultingOrders() {
        doThrow(new ScopeChanged()).when(load).requireAssigned(parcel);
        assertThrows(ScopeChanged.class, () -> service.submit(actor, site, parcel, revision, key));
        verifyNoInteractions(orders, commands);
    }

    @Test void missingOriginalCheckOrChangedMovementVersionCannotSubmit() {
        resolve(false, false);
        assertThrows(ScopeChanged.class, () -> service.submit(actor, site, parcel, revision, key));
        resolve(true, true);
        when(original.expected()).thenReturn(new Expected(new Release(parcel, revision, courier,
                release.movementId(), 10), expected.attempt(), expected.history()));
        assertThrows(ScopeChanged.class, () -> service.recover(actor, site, parcel, revision, key));
        verifyNoInteractions(commands);
    }

    @Test void transferToAnotherCourierOrShipmentCannotAuthorizeRecovery() {
        resolve(true, true);
        for (var other : List.of(
                new Release(parcel, revision, randomUUID(), release.movementId(), 7),
                new Release(new Binding(parcel.parcelId(), randomUUID()), revision, courier, release.movementId(), 7))) {
            when(original.expected()).thenReturn(new Expected(other, expected.attempt(), expected.history()));
            assertThrows(ScopeChanged.class, () -> service.recover(actor, site, parcel, revision, key));
        }
        verifyNoInteractions(commands);
    }

    @Test void wrongScopeOrModeCannotAuthorizeLookup() {
        lookup = DeliveryReattempts.Lookup.RECORDED;
        when(orders.<Result>withRecorded(any(), eq(site), eq(parcel), eq(revision), eq(key), any())).thenAnswer(call -> {
            access = call.getArgument(0);
            assertThrows(ScopeChanged.class, () -> access.requireOriginal(holder, site, parcel, revision, key, false));
            assertThrows(ScopeChanged.class, () -> access.requireOriginal(holder, randomUUID(), parcel, revision, key, true));
            assertThrows(ScopeChanged.class, () -> access.requireOriginal(holder, site, parcel, revision, randomUUID(), true));
            assertThrows(ScopeChanged.class, () -> access.requireOriginal(new Object(), site, parcel, revision, key, true));
            return saved;
        });
        assertThrows(ScopeChanged.class, () -> service.recover(actor, site, parcel, revision, key));
        verifyNoInteractions(commands);
    }
}
