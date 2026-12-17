package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.DeliveryAssignments.Code;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Failure;
import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.sql.Connection;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryReattemptsTests {
    private final DataSource source = mock(DataSource.class);
    private final DeliveryReattempts.Approval proof = mock(DeliveryReattempts.Approval.class);
    private final UUID site = randomUUID(), key = randomUUID();
    private final Release release = new Release(new Binding(randomUUID(), randomUUID()),
        new Revision(randomUUID(), 1), randomUUID(), randomUUID(), 2);
    private final Revision first = new Revision(randomUUID(), 1), history = new Revision(randomUUID(), 2);
    private final DeliveryReattempts.Request input = new DeliveryReattempts.Request(release, randomUUID(), first, history);

    private DeliveryReattempts port(String environment, boolean enabled, boolean reattempt) {
        return new JdbcDeliveryAssignments(source, environment, () -> enabled).reattempts(() -> reattempt);
    }

    private static void rejects(Code code, Executable action) {
        assertEquals(code, assertThrows(Failure.class, action).code());
    }

    private void unavailable(DeliveryReattempts port) {
        rejects(Code.ASSIGNMENT_UNAVAILABLE, () -> port.submit(proof, site, key, input));
        rejects(Code.ASSIGNMENT_UNAVAILABLE, () -> port.recover(proof, site, key, input));
    }

    @Test void onlyFirstFailureAndExactHistoryAreAccepted() {
        rejects(Code.VALIDATION_FAILED, () -> new DeliveryReattempts.Request(release, new UUID(0, 0), first, history));
        rejects(Code.VALIDATION_FAILED, () -> new DeliveryReattempts.Request(release, randomUUID(), history, history));
        rejects(Code.VALIDATION_FAILED, () -> new DeliveryReattempts.Request(release, randomUUID(), first, first));
        assertEquals("ReattemptRequest[redacted]", input.toString());
    }

    @Test void requiresLocalTestBothGatesAndAnExistingTransaction() {
        unavailable(port("PRODUCTION", true, true));
        unavailable(port("TEST", true, false));
        unavailable(port("LOCAL", false, true));
        unavailable(port("TEST", true, true));
        verifyNoInteractions(source, proof);
    }

    @Test void invalidKeyOrSiteCannotReachApprovalOrReceipt() {
        var port = port("TEST", true, true);
        rejects(Code.VALIDATION_FAILED, () -> port.submit(proof, site, new UUID(0, 0), input));
        rejects(Code.VALIDATION_FAILED, () -> port.recover(proof, null, key, input));
        verifyNoInteractions(source, proof);
    }

    @Test void rejectsChangedReleaseFactsBeforeConsultingTheCourierOrReadingTheDatabase() throws Exception {
        var actor = mock(CourierAccess.class);
        var next = new Revision(randomUUID(), 1);
        var decision = new Revision(randomUUID(), 3);
        var binding = release.binding();
        var driver = release.courierId();
        var movement = release.movementId();
        var exact = new Release(binding, next, driver, movement, 2);
        var port = port("TEST", true, true);
        rejects(Code.ASSIGNMENT_UNAVAILABLE, () -> port.requireSuccessor(actor, new Object(), site, input, exact, decision));
        var approved = new Revision(history.id(), 3);
        rejects(Code.ASSIGNMENT_UNAVAILABLE, () ->
            port.requireRecordedSuccessor(actor, new Object(), site, release, exact, approved, decision));
        var connection = mock(Connection.class);
        when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        var holder = new ConnectionHolder(connection);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.bindResource(source, holder);
        try {
            rejects(Code.AUTHORITY_REQUIRED, () -> port.requireSuccessor(actor, new Object(), site, input, exact, decision));
            rejects(Code.AUTHORITY_REQUIRED, () ->
                port.requireRecordedSuccessor(actor, new Object(), site, release, exact, approved, decision));
            rejects(Code.ASSIGNMENT_UNAVAILABLE, () ->
                port("TEST", true, false).requireRecordedSuccessor(actor, holder, site, release, exact, approved, decision));
            rejects(Code.ASSIGNMENT_UNAVAILABLE, () ->
                port("PRODUCTION", true, true).requireRecordedSuccessor(actor, holder, site, release, exact, approved, decision));
            rejects(Code.ASSIGNMENT_UNAVAILABLE, () ->
                    port("PRODUCTION", true, true).requireSuccessor(actor, holder, site, input, exact, decision));
            rejects(Code.ASSIGNMENT_UNAVAILABLE, () ->
                    port("TEST", true, false).requireSuccessor(actor, holder, site, input, exact, decision));
            rejects(Code.PRECONDITION_STALE, () -> port.requireSuccessor(actor, holder, site, input, exact, null));
            for (var changed : java.util.List.of(release,
                    new Release(new Binding(randomUUID(), binding.shipmentId()), next, driver, movement, 2),
                    new Release(new Binding(binding.parcelId(), randomUUID()), next, driver, movement, 2),
                    new Release(binding, new Revision(next.id(), 2), driver, movement, 2),
                    new Release(binding, next, randomUUID(), movement, 2),
                    new Release(binding, next, driver, randomUUID(), 2),
                    new Release(binding, next, driver, movement, 3))) {
                rejects(Code.PRECONDITION_STALE, () -> port.requireSuccessor(actor, holder, site, input, changed, decision));
            }
            assertTrue(holder.isRollbackOnly());
            verifyNoInteractions(actor, source);
        } finally {
            TransactionSynchronizationManager.unbindResource(source);
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test void onlyVerifiedApprovalRevisionCanSelectTheSecondFailure() {
        assertEquals("FailureSelection[redacted]", new DeliveryFailureAccess.Selection(
                release, java.util.Optional.empty()).toString());
        var approved = new Revision(history.id(), 3);
        assertEquals(approved, new DeliveryFailureAccess.Selection(
                release, java.util.Optional.of(approved)).approval().orElseThrow());
        for (long version : new long[]{1, 2, 4, 5})
            assertThrows(IllegalArgumentException.class, () -> new DeliveryFailureAccess.Selection(
                    release, java.util.Optional.of(new Revision(history.id(), version))));
    }

    @Test void selectionRequiresNativeCallerAndActiveLocalTestFlags() throws Exception {
        var courier = mock(CourierAccess.class);
        var current = new JdbcDeliveryAssignments(source, "TEST", () -> true);
        rejects(Code.ASSIGNMENT_UNAVAILABLE, () -> current.failureSelections(() -> true)
                .withCurrent(courier, site, release.binding(), release.assignment(), ignored -> fail()));
        var connection = mock(Connection.class);
        var holder = new ConnectionHolder(connection);
        when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.bindResource(source, holder);
        try {
            for (var selection : java.util.List.of(
                    new JdbcDeliveryAssignments(source, "PRODUCTION", () -> true).failureSelections(() -> true),
                    new JdbcDeliveryAssignments(source, "TEST", () -> false).failureSelections(() -> true),
                    current.failureSelections(() -> false))) {
                rejects(Code.ASSIGNMENT_UNAVAILABLE, () -> selection.withCurrent(
                        courier, site, release.binding(), release.assignment(), ignored -> fail()));
            }
            var selection = current.failureSelections(() -> true);
            rejects(Code.VALIDATION_FAILED, () -> selection.withCurrent(
                    courier, site, null, release.assignment(), ignored -> fail()));
            verifyNoInteractions(source, courier);
            doThrow(new Failure(Code.AUTHORITY_REQUIRED)).when(courier).requireCurrent(holder);
            rejects(Code.AUTHORITY_REQUIRED, () -> selection.withCurrent(
                    courier, site, release.binding(), release.assignment(), ignored -> fail()));
            assertTrue(holder.isRollbackOnly());
            verify(courier).requireCurrent(holder);
            verifyNoMoreInteractions(courier);
            verifyNoInteractions(source);
        } finally {
            TransactionSynchronizationManager.unbindResource(source);
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test void failurePermissionRejectsNonNativeTransactionsEvenWithTheGateEnabled() {
        var courier = mock(CourierAccess.class);
        var gate = new JdbcDeliveryAssignments(source, "TEST", () -> true).failureAccess(() -> true);
        rejects(Code.ASSIGNMENT_UNAVAILABLE, () -> gate.require(courier, new Object(), site, release));
        verifyNoInteractions(source, courier);
    }

    @Test void deniedNativeContextMarksThePhysicalTransactionRollbackOnly() throws Exception {
        var connection = mock(Connection.class);
        var holder = new ConnectionHolder(connection);
        when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        doThrow(new Failure(Code.AUTHORITY_REQUIRED)).when(proof).requireCurrent(holder);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.bindResource(source, holder);
        try {
            unavailable(port("PRODUCTION", true, true));
            unavailable(port("TEST", true, false));
            unavailable(port("TEST", false, true));
            verifyNoInteractions(proof, source, connection);
            var port = port("LOCAL", true, true);
            when(connection.isReadOnly()).thenReturn(true);
            unavailable(port);
            when(connection.isReadOnly()).thenReturn(false);
            verifyNoInteractions(proof);
            rejects(Code.AUTHORITY_REQUIRED, () -> port.submit(proof, site, key, input));
            assertTrue(holder.isRollbackOnly());
            verify(proof).requireCurrent(holder);
            verifyNoMoreInteractions(proof);
            verifyNoInteractions(source);
        } finally {
            TransactionSynchronizationManager.unbindResource(source);
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
