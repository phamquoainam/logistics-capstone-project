package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Authority;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.FailureInput;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Receipt;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierFailureCommandsTests {
    private final FailedDeliveryCommands orders = mock(FailedDeliveryCommands.class);
    private final DeliveryFailureAccess access = mock(DeliveryFailureAccess.class);
    private final DeliveryReattempts retries = mock(DeliveryReattempts.class);
    private final CourierAccess actor = mock(CourierAccess.class);
    private final Authority proof = mock(Authority.class);
    private final CourierFailureCommands service = new CourierFailureCommands(orders, access, retries);
    private final UUID site = randomUUID(), key = randomUUID(), driver = randomUUID(), source = randomUUID();
    private final Object holder = new Object();
    private final Release original = new Release(new Binding(randomUUID(), randomUUID()), ref(1), driver, randomUUID(), 6);
    private final Release next = new Release(original.binding(), ref(1), driver, original.movementId(), 6);
    private final Revision decision = ref(3);
    private final DeliveryReattempts.Request request =
            new DeliveryReattempts.Request(original, randomUUID(), ref(1), new Revision(source, 2));
    private final Receipt receipt = new Receipt(randomUUID(), ref(1), new Revision(source, 4), Instant.EPOCH);

    private static Revision ref(long version) { return new Revision(randomUUID(), version); }

    private FailureInput input(Release release, long version) {
        return new FailureInput(key, release, new Revision(source, version), 1, Reason.REFUSED,
                ContactOutcome.RECIPIENT_REFUSED, SiteVerification.NOT_VERIFIED, true);
    }

    private CourierFailureAdmission admission(CourierFailureAdmission.BookingCheck check) {
        when(actor.accountId()).thenReturn(driver);
        return new CourierFailureAdmission("TEST", check, orders, access, retries);
    }

    private FailureInput secondAttempt() {
        var in = input(next, 3);
        when(orders.confirm(any(), eq(in))).thenAnswer(call -> {
            Authority bound = call.getArgument(0);
            bound.requireReceipt(holder, next, key);
            for (int side = 0; side < 2; side++) {
                bound.requireCurrent(holder, next);
                bound.requireLineage(holder, original, next, decision);
            }
            return receipt;
        });
        return in;
    }

    @Test void bookingRequiresExplicitNonCodAndAnAuthorizedRelease() {
        var in = secondAttempt();
        var noMode = admission((scope, anchor, reject, verify) -> {
            verify.run();
            return false;
        });
        var noRelease = admission((scope, anchor, reject, verify) -> true);
        var cod = admission((scope, anchor, reject, verify) -> {
            verify.run();
            assertThrows(ScopeChanged.class, reject::run);
            return true;
        });
        for (var flow : java.util.List.of(noMode, noRelease, cod))
            assertThrows(ScopeChanged.class, () -> flow.confirm(actor, site, in, Optional.of(request)));
        verifyNoInteractions(retries);
    }

    @Test void bookingScopeExpiresAndCannotSwitchParcelThreadOrTransaction() {
        var in = secondAttempt();
        var escaped = new AtomicReference<Runnable>();
        var session = randomUUID();
        var correlation = randomUUID();
        when(actor.sessionId()).thenReturn(session);
        when(actor.requestId()).thenReturn(correlation);
        when(actor.securityVersion()).thenReturn(9L);
        var flow = admission((scope, anchor, reject, verify) -> {
            assertEquals(next.binding(), anchor);
            assertEquals(driver, scope.accountId());
            assertEquals(session, scope.sessionId());
            assertEquals(correlation, scope.requestId());
            assertEquals(9L, scope.securityVersion());
            assertEquals("TEST", scope.environment());
            assertThrows(ScopeChanged.class, () -> scope.requireCurrent(new Object()));
            java.util.concurrent.CompletableFuture.runAsync(() ->
                    assertThrows(ScopeChanged.class, verify::run)).join();
            if (escaped.get() != null) assertThrows(ScopeChanged.class, escaped.get()::run);
            escaped.set(verify);
            verify.run();
            return true;
        });
        assertSame(receipt, flow.confirm(actor, site, in, Optional.of(request)));
        assertThrows(ScopeChanged.class, escaped.get()::run);
        verify(access, times(7)).require(actor, holder, site, next);
        verify(retries, times(2)).requireSuccessor(actor, holder, site, request, next, decision);
    }

    @Test void bookingClassificationMustStillHoldAfterTheAppend() {
        var in = secondAttempt();
        var first = new java.util.concurrent.atomic.AtomicBoolean(true);
        var flow = admission((scope, anchor, reject, verify) -> {
            verify.run();
            return first.getAndSet(false);
        });
        assertThrows(ScopeChanged.class, () -> flow.confirm(actor, site, in, Optional.of(request)));
        verify(retries).requireSuccessor(actor, holder, site, request, next, decision);
    }

    @Test void receiptOnlyAdmissionNeverStartsBookingOrAllowsOtherEnvironments() {
        var in = input(next, 3);
        CourierFailureAdmission.BookingCheck check = mock(CourierFailureAdmission.BookingCheck.class);
        for (String environment : new String[]{null, "", "PRODUCTION", "local"})
            assertThrows(ScopeChanged.class, () ->
                    new CourierFailureAdmission(environment, check, orders, access, retries));
        var flow = admission(check);
        when(orders.recover(any(), eq(in))).thenAnswer(call -> {
            Authority bound = call.getArgument(0);
            bound.requireReceipt(holder, next, key);
            return receipt;
        });
        assertSame(receipt, flow.recover(actor, site, in));
        doThrow(new ScopeChanged()).when(access).require(actor, holder, site, next);
        assertThrows(ScopeChanged.class, () -> flow.recover(actor, site, in));
        verifyNoInteractions(check, retries);
        verify(orders, never()).confirm(any(), any());
    }

    @Test void receiptRequiresFreshAccessEveryTimeEvenWhenOrdersReturnsEarly() {
        when(actor.accountId()).thenReturn(driver);
        var in = input(next, 3);
        var escaped = new AtomicReference<Authority>();
        when(orders.recover(any(), eq(in))).thenAnswer(call -> {
            Authority bound = call.getArgument(0);
            escaped.set(bound);
            for (int i = 0; i < 3; i++) bound.requireReceipt(holder, next, key);
            return receipt;
        });
        assertSame(receipt, service.recover(actor, site, proof, in));
        verify(access, times(3)).require(actor, holder, site, next);
        verify(proof, times(3)).requireReceipt(holder, next, key);
        verify(orders, never()).confirm(any(), any());
        assertThrows(ScopeChanged.class, () -> escaped.get().requireReceipt(holder, next, key));
        verifyNoMoreInteractions(access, proof);
        verifyNoInteractions(retries);

        doReturn(receipt).when(orders).recover(any(), eq(in));
        doReturn(receipt).when(orders).confirm(any(), eq(in));
        assertThrows(ScopeChanged.class, () -> service.recover(actor, site, proof, in));
        assertThrows(ScopeChanged.class, () -> service.confirm(actor, site, proof, in, Optional.of(request)));
        for (var wrong : new Revision[]{ref(4), new Revision(source, 2)}) {
            doAnswer(call -> {
                Authority bound = call.getArgument(0);
                bound.requireReceipt(holder, next, key);
                return new Receipt(receipt.id(), receipt.attempt(), wrong, receipt.recordedAt());
            }).when(orders).recover(any(), eq(in));
            assertThrows(ScopeChanged.class, () -> service.recover(actor, site, proof, in));
        }
    }

    @Test void revocationBetweenLookupAndReceiptSuppressesBothRecoveryAndReplay() {
        when(actor.accountId()).thenReturn(driver);
        var in = input(next, 3);
        doNothing().doThrow(new ScopeChanged()).when(access).require(actor, holder, site, next);
        org.mockito.stubbing.Answer<Receipt> lookup = call -> {
            Authority bound = call.getArgument(0);
            bound.requireReceipt(holder, next, key);
            bound.requireReceipt(holder, next, key);
            return receipt;
        };
        when(orders.recover(any(), eq(in))).thenAnswer(lookup);
        when(orders.confirm(any(), eq(in))).thenAnswer(lookup);
        assertThrows(ScopeChanged.class, () -> service.recover(actor, site, proof, in));
        assertThrows(ScopeChanged.class, () -> service.confirm(actor, site, proof, in, Optional.of(request)));
        verify(proof).requireReceipt(holder, next, key);
        verifyNoInteractions(retries);
    }

    @Test void courierReportingUsesOnlyRecordedLineageAndCannotSupplyADispatcherCommand() {
        when(actor.accountId()).thenReturn(driver);
        var in = secondAttempt();
        var recorded = mock(DeliveryFailureAccess.Recorded.class);
        var port = new DeliveryFailureAccess.Reporting(mock(DeliveryFailureAccess.Selections.class), access, recorded);
        var flow = new CourierFailureAdmission("TEST", (scope, anchor, reject, verify) -> {
            verify.run();
            return true;
        }, orders, port);
        assertSame(receipt, flow.confirmReattempt(actor, site, in));
        verify(recorded, times(2)).requireRecordedSuccessor(actor, holder, site, original, next,
                in.expectedHistory(), decision);
        assertThrows(ScopeChanged.class, () -> flow.confirm(actor, site, in, Optional.of(request)));
        verifyNoMoreInteractions(recorded);
        verifyNoInteractions(retries);
    }

    @Test void recordedLinkIsCheckedBeforeAndAfterAppendWithoutTheDispatcherCommand() {
        var in = secondAttempt();
        var flow = admission((scope, anchor, reject, verify) -> {
            verify.run();
            return true;
        });
        assertSame(receipt, flow.confirmReattempt(actor, site, in));
        verify(retries, times(2)).requireRecordedSuccessor(actor, holder, site, original, next,
                in.expectedHistory(), decision);
        verifyNoMoreInteractions(retries);
    }

    @Test void recordedPathCannotAdmitFirstFailureMissingApprovalOrStaleDecision() {
        when(actor.accountId()).thenReturn(driver);
        for (int version : new int[]{1, 2, 4}) {
            var bad = input(original, version);
            assertThrows(ScopeChanged.class, () -> service.confirmReattempt(actor, site, proof, bad));
        }
        verifyNoInteractions(orders);
        var in = input(next, 3);
        for (Revision invalid : new Revision[]{null, ref(2)}) {
            when(orders.confirm(any(), eq(in))).thenAnswer(call -> {
                Authority bound = call.getArgument(0);
                bound.requireReceipt(holder, next, key);
                bound.requireLineage(holder, original, next, invalid);
                return receipt;
            });
            assertThrows(ScopeChanged.class, () -> service.confirmReattempt(actor, site, proof, in));
            reset(orders);
        }
        verifyNoInteractions(retries);
    }

    @Test void recordedReplayNeedsReceiptAuthorityButNeverResolvesAnotherLink() {
        when(actor.accountId()).thenReturn(driver);
        var in = input(next, 3);
        when(orders.confirm(any(), eq(in))).thenAnswer(call -> {
            Authority bound = call.getArgument(0);
            bound.requireReceipt(holder, next, key);
            return receipt;
        });
        assertSame(receipt, service.confirmReattempt(actor, site, proof, in));
        verify(proof).requireReceipt(holder, next, key);
        verifyNoInteractions(retries);
    }

    @Test void exactSecondAttemptIsCheckedOnBothSidesOfTheAppend() {
        when(actor.accountId()).thenReturn(driver);
        var in = input(next, 3);
        when(orders.confirm(any(), eq(in))).thenAnswer(call -> {
            Authority bound = call.getArgument(0);
            bound.requireReceipt(holder, next, key);
            for (int i = 0; i < 2; i++) {
                bound.requireCurrent(holder, next);
                bound.requireLineage(holder, original, next, decision);
            }
            return receipt;
        });
        assertSame(receipt, service.confirm(actor, site, proof, in, Optional.of(request)));
        verify(access, times(5)).require(actor, holder, site, next);
        verify(retries, times(2)).requireSuccessor(actor, holder, site, request, next, decision);
        verify(proof, times(2)).requireLineage(holder, original, next, decision);
    }

    @Test void firstAttemptCannotClaimAnEarlierApproval() {
        when(actor.accountId()).thenReturn(driver);
        var first = input(original, 1);
        var firstReceipt = new Receipt(randomUUID(), request.attempt(), request.history(), Instant.EPOCH);
        when(orders.confirm(any(), eq(first))).thenAnswer(call -> {
            Authority bound = call.getArgument(0);
            bound.requireReceipt(holder, original, key);
            bound.requireCurrent(holder, original);
            bound.requireLineage(holder, original, original, null);
            return firstReceipt;
        });
        assertSame(firstReceipt, service.confirm(actor, site, proof, first, Optional.empty()));
        assertThrows(ScopeChanged.class, () -> service.confirm(actor, site, proof, first, Optional.of(request)));
        verify(proof).requireLineage(holder, original, original, null);
        verifyNoInteractions(retries);
    }

    @Test void missingOrSubstitutedHistoryFailsBeforeIssuingALink() {
        when(actor.accountId()).thenReturn(driver);
        var in = input(next, 3);
        var other = new DeliveryReattempts.Request(original, request.releaseOperationId(), request.attempt(), ref(2));
        when(orders.confirm(any(), eq(in))).thenAnswer(call -> {
            Authority bound = call.getArgument(0);
            bound.requireLineage(holder, original, next, decision);
            return receipt;
        });
        assertThrows(ScopeChanged.class, () -> service.confirm(actor, site, proof, in, Optional.empty()));
        assertThrows(ScopeChanged.class, () -> service.confirm(actor, site, proof, in, Optional.of(other)));
        verifyNoInteractions(retries, proof);
    }

    @Test void wrongResourceKeyActorOrReleaseAndWriteDuringRecoveryAreDenied() {
        when(actor.accountId()).thenReturn(driver);
        var in = input(next, 3);
        when(orders.recover(any(), eq(in))).thenAnswer(call -> {
            Authority bound = call.getArgument(0);
            bound.requireReceipt(holder, next, key);
            assertThrows(ScopeChanged.class, () -> bound.requireReceipt(new Object(), next, key));
            assertThrows(ScopeChanged.class, () -> bound.requireReceipt(holder, next, randomUUID()));
            assertThrows(ScopeChanged.class, () -> bound.requireReceipt(holder, original, key));
            assertThrows(ScopeChanged.class, () -> bound.requireCurrent(holder, next));
            assertThrows(ScopeChanged.class, () -> bound.requireLineage(holder, original, next, decision));
            return receipt;
        });
        assertSame(receipt, service.recover(actor, site, proof, in));
        when(actor.accountId()).thenReturn(randomUUID());
        assertThrows(ScopeChanged.class, () -> service.recover(actor, site, proof, in));
        verify(access).require(actor, holder, site, next);
        verify(proof).requireReceipt(holder, next, key);
        verifyNoMoreInteractions(access, proof);
    }
}
