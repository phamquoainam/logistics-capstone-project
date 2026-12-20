package com.elogistic.backend.identity.internal.infrastructure;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OnwardPoolVerificationTests {
    @Test void committedDeliveryAllowsOnePoolReadAndPreservesTheOriginalFailure() {
        var failure = new AssertionError("Customer notice");
        var flow = new AtomicInteger();
        var reads = new AtomicInteger();
        var actual = assertThrows(AssertionError.class, () ->
            DeliveryAssignmentNativePostgresCases.verifyCompletionAndPool(
                () -> { flow.incrementAndGet(); throw failure; }, () -> true, reads::incrementAndGet));
        assertSame(failure, actual);
        assertEquals(1, flow.get());
        assertEquals(1, reads.get());
        assertEquals(0, actual.getSuppressed().length);
    }

    @Test void missingProofOrFailedCheckDoesNotStartAnIndependentPoolRead() {
        var failure = new IllegalStateException("upstream");
        var unavailable = new IllegalStateException("cannot check delivery");
        var reads = new AtomicInteger();
        assertSame(failure, assertThrows(IllegalStateException.class, () ->
            DeliveryAssignmentNativePostgresCases.verifyCompletionAndPool(
                () -> { throw failure; }, () -> false, reads::incrementAndGet)));
        assertEquals(0, failure.getSuppressed().length);
        assertSame(failure, assertThrows(IllegalStateException.class, () ->
            DeliveryAssignmentNativePostgresCases.verifyCompletionAndPool(
                () -> { throw failure; }, () -> { throw unavailable; }, reads::incrementAndGet)));
        assertArrayEquals(new Throwable[]{unavailable}, failure.getSuppressed());
        assertEquals(0, reads.get());
    }

    @Test void poolErrorsStillFailTheRunAndNeverReplaceAnotherError() throws Exception {
        var failure = new AssertionError("Customer notice");
        var pool = new AssertionError("Pool");
        var reads = new AtomicInteger();
        DeliveryAssignmentNativePostgresCases.verifyCompletionAndPool(
            () -> {}, () -> fail("recovery only"), reads::incrementAndGet);
        assertEquals(1, reads.get());
        assertSame(pool, assertThrows(AssertionError.class, () ->
            DeliveryAssignmentNativePostgresCases.verifyCompletionAndPool(
                () -> {}, () -> fail("recovery only"), () -> { throw pool; })));
        assertSame(failure, assertThrows(AssertionError.class, () ->
            DeliveryAssignmentNativePostgresCases.verifyCompletionAndPool(
                () -> { throw failure; }, () -> true, () -> { throw pool; })));
        assertArrayEquals(new Throwable[]{pool}, failure.getSuppressed());
    }
}
