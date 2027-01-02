package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.DeliveryFailureAccess.Selection;
import com.elogistic.backend.dispatch.api.DeliveryFailureAccess.Selections;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.FailureInput;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Receipt;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Access;
import com.elogistic.backend.orders.api.FailedDeliveryReads.ContactOutcome;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Reason;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.FailedDeliveryReads.SiteVerification;
import com.elogistic.backend.orders.api.FailureAttemptReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.workflow.internal.CourierFailureReporting.Observation;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierFailureReportingTests {
    private final UUID site = randomUUID(), key = randomUUID(), courier = randomUUID();
    private final CourierAccess actor = mock(CourierAccess.class);
    private final Object holder = new Object();
    private final Revision assignment = new Revision(randomUUID(), 1);
    private final Revision initial = new Revision(randomUUID(), 1);
    private final Revision approval = new Revision(initial.id(), 3);
    private final Binding parcel = new Binding(randomUUID(), randomUUID());
    private final Release released = new Release(parcel, assignment, courier, randomUUID(), 2);
    private Selection resolved = new Selection(released, Optional.empty());
    private final Observation observation = new Observation(key, parcel, assignment, 1, Reason.REFUSED,
            ContactOutcome.RECIPIENT_REFUSED, SiteVerification.NOT_VERIFIED, true);
    private final FailureAttemptReads source = mock(FailureAttemptReads.class);
    private final CourierFailureAdmission admission = mock(CourierFailureAdmission.class);
    private final Receipt receipt = mock(Receipt.class);
    private final CourierFailureReporting service = new CourierFailureReporting(new Selections() {
        public <T> T withCurrent(CourierAccess owner, UUID station, Binding item, Revision load, Function<Selection,T> work) {
            assertSame(actor, owner);
            assertEquals(site, station);
            assertEquals(parcel, item);
            assertEquals(assignment, load);
            return work.apply(resolved);
        }
    }, source, admission);

    CourierFailureReportingTests() {
        when(actor.accountId()).thenReturn(courier);
    }

    private FailureInput input(Revision expected) {
        return new FailureInput(key, released, expected, 1, observation.reason(), observation.contact(),
                observation.site(), true);
    }

    @Test void wholeCodLoadRequiresOneReleaseAndRecoversBothOriginalAttempts() {
        var second=new Binding(randomUUID(),parcel.shipmentId());
        var members=java.util.List.of(parcel,second);
        var other=new Release(second,assignment,courier,released.movementId(),3);
        var companion=new AtomicReference<>(other);
        var multi=new CourierFailureReporting(new Selections() {
            public <T> T withCurrent(CourierAccess owner,UUID station,Binding item,Revision load,Function<Selection,T> work) {
                return work.apply(item.equals(parcel)?resolved:new Selection(companion.get(),Optional.empty()));
            }
        },source,admission);
        when(source.initial(any(),any())).thenAnswer(call->{
            Release r=call.getArgument(1);
            call.<Access>getArgument(0).requireCurrent(holder,r);
            return initial;
        });
        when(admission.verifyInitialScope(eq(actor),eq(site),eq(holder),any())).thenReturn(Optional.of(members));
        when(admission.confirm(any(),any(),any(),any())).thenReturn(receipt);
        when(admission.recover(any(),any(),any())).thenReturn(receipt);
        companion.set(new Release(second,assignment,courier,randomUUID(),3));
        assertThrows(ScopeChanged.class,()->multi.confirm(actor,site,observation));
        verify(admission,never()).confirm(any(),any(),any(),any());
        companion.set(other);
        assertSame(receipt,multi.confirm(actor,site,observation));
        var captured=org.mockito.ArgumentCaptor.forClass(FailureInput.class);
        verify(admission,times(2)).confirm(eq(actor),eq(site),captured.capture(),eq(Optional.empty()));
        var pair=captured.getAllValues();
        assertEquals(key,pair.getFirst().originalKey());
        assertNotEquals(key,pair.getLast().originalKey());
        assertEquals(other,pair.getLast().release());
        assertSame(receipt,multi.recover(actor,site,observation));
        for (var input:pair) verify(admission).recover(actor,site,input);
    }

    @Test void otherRequiresNoteAndOnlyRescheduleAcceptsProposedTime() {
        assertThrows(IllegalArgumentException.class,()->new FailureInput(key,released,initial,1,
                Reason.OTHER,ContactOutcome.REACHED_WITHOUT_CONFIRMATION,SiteVerification.OTHER,true));
        assertThrows(IllegalArgumentException.class,()->new FailureInput(key,released,initial,1,
                Reason.REFUSED,ContactOutcome.RECIPIENT_REFUSED,SiteVerification.NOT_VERIFIED,true,null,java.time.Instant.EPOCH));
        assertThrows(IllegalArgumentException.class,()->new FailureInput(key,released,initial,1,
                Reason.OTHER,ContactOutcome.REACHED_WITHOUT_CONFIRMATION,SiteVerification.OTHER,true,"line1\nline2",null));
        assertDoesNotThrow(()->new FailureInput(key,released,initial,1,
                Reason.OTHER,ContactOutcome.REACHED_WITHOUT_CONFIRMATION,SiteVerification.OTHER,true,"Checked on site",null));
    }

    @Test void missingConfirmationOrInvalidVersionNeverReachesTheProvider() {
        assertThrows(IllegalArgumentException.class, () -> new Observation(key, parcel, assignment, 1,
                observation.reason(), observation.contact(), observation.site(), false));
        assertThrows(IllegalArgumentException.class, () -> new Observation(key, parcel, assignment, 2,
                observation.reason(), observation.contact(), observation.site(), true));
        assertThrows(IllegalArgumentException.class, () -> new Observation(new UUID(0, 0), parcel, assignment, 1,
                observation.reason(), observation.contact(), observation.site(), true));
        verifyNoInteractions(admission, source);
    }

    @Test void revocationAfterTheOrdersReadBlocksSubmissionAndExpiresItsProof() {
        var saved = new AtomicReference<Access>();
        when(source.initial(any(), eq(released))).thenAnswer(call -> {
            Access proof = call.getArgument(0);
            saved.set(proof);
            proof.requireCurrent(holder, released);
            doThrow(new ScopeChanged()).when(admission).verifyInitialScope(actor, site, holder, released);
            return initial;
        });
        assertThrows(ScopeChanged.class, () -> service.confirm(actor, site, observation));
        verify(admission, times(2)).verifyInitialScope(actor, site, holder, released);
        verifyNoMoreInteractions(admission);
        reset(admission);
        assertThrows(ScopeChanged.class, () -> saved.get().requireCurrent(holder, released));
        verifyNoInteractions(admission);
    }

    @Test void aDifferentMovementOrCustodyVersionCannotAuthorizeEvenRecovery() {
        for (Release other : java.util.List.of(
                new Release(parcel, assignment, courier, randomUUID(), 2),
                new Release(parcel, assignment, courier, released.movementId(), 3))) {
            when(source.initial(any(), eq(released))).thenAnswer(call -> {
                call.<Access>getArgument(0).requireCurrent(holder, other);
                return initial;
            });
            assertThrows(ScopeChanged.class, () -> service.recover(actor, site, observation));
            reset(source);
        }
        verifyNoInteractions(admission);
    }

    @Test void firstFailureUsesTheExactReleaseAndExpiresItsSourceProof() {
        var saved = new AtomicReference<Access>();
        when(source.initial(any(), eq(released))).thenAnswer(call -> {
            Access proof = call.getArgument(0);
            saved.set(proof);
            proof.requireCurrent(holder, released);
            return initial;
        });
        when(admission.confirm(actor, site, input(initial), Optional.empty())).thenReturn(receipt);
        assertSame(receipt, service.confirm(actor, site, observation));
        verify(admission, times(2)).verifyInitialScope(actor, site, holder, released);
        assertThrows(ScopeChanged.class, () -> saved.get().requireCurrent(holder, released));
        assertEquals("FailureObservation[redacted]", observation.toString());
    }

    @Test void recoveryNeverConfirmsEvenWhenTheReceiptIsUnknown() {
        when(source.initial(any(), eq(released))).thenAnswer(call -> {
            call.<Access>getArgument(0).requireCurrent(holder, released);
            return initial;
        });
        when(admission.recover(actor, site, input(initial))).thenThrow(new ScopeChanged());
        assertThrows(ScopeChanged.class, () -> service.recover(actor, site, observation));
        verify(admission).recover(actor, site, input(initial));
        verify(admission, never()).confirm(any(), any(), any(), any());
        verify(admission, never()).confirmReattempt(any(), any(), any());
    }

    @Test void secondFailureUsesTheRecordedApprovalForBothOperations() {
        resolved = new Selection(released, Optional.of(approval));
        when(admission.confirmReattempt(actor, site, input(approval))).thenReturn(receipt);
        when(admission.recover(actor, site, input(approval))).thenReturn(receipt);
        assertSame(receipt, service.confirm(actor, site, observation));
        assertSame(receipt, service.recover(actor, site, observation));
        verifyNoInteractions(source);
        verify(admission, never()).confirm(any(), any(), any(), any());
    }

    @Test void substitutedCourierAssignmentOrShipmentCannotReachOrders() {
        for (Release wrong : java.util.List.of(
                new Release(parcel, assignment, randomUUID(), released.movementId(), 2),
                new Release(parcel, new Revision(assignment.id(), 2), courier, released.movementId(), 2),
                new Release(new Binding(parcel.parcelId(), randomUUID()), assignment, courier, released.movementId(), 2))) {
            resolved = new Selection(wrong, Optional.empty());
            assertThrows(ScopeChanged.class, () -> service.confirm(actor, site, observation));
        }
        verifyNoInteractions(source, admission);
    }

    @Test void missingProofChangedTransactionOrWrongRevisionNeverAdmitsAnAttempt() {
        when(source.initial(any(), eq(released))).thenReturn(initial).thenAnswer(call -> {
            Access proof = call.getArgument(0);
            proof.requireCurrent(holder, released);
            proof.requireCurrent(new Object(), released);
            return initial;
        }).thenAnswer(call -> {
            call.<Access>getArgument(0).requireCurrent(holder, released);
            return approval;
        });
        for (int attempt = 0; attempt < 3; attempt++)
            assertThrows(ScopeChanged.class, () -> service.confirm(actor, site, observation));
        verify(admission, never()).confirm(any(), any(), any(), any());
        verify(admission, never()).confirmReattempt(any(), any(), any());
    }
}
