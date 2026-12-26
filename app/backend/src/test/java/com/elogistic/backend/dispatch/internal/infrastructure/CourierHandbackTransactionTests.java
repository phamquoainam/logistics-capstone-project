package com.elogistic.backend.dispatch.internal.infrastructure;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;

class CourierHandbackTransactionTests {
    @Test void recoveryCannotReadTheIssuingTransactionsProvisionalConfirmation() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            JdbcCourierHandbackEvidence.requireSeparateTransaction();
            JdbcCourierHandbackEvidence.beginWrite();
            var failure = assertThrows(IllegalStateException.class,
                    JdbcCourierHandbackEvidence::requireSeparateTransaction);
            assertEquals("COURIER_HANDBACK_UNAVAILABLE", failure.getMessage());
            assertThrows(IllegalStateException.class, JdbcCourierHandbackEvidence::beginWrite);
            assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test void aNewTransactionOnTheSameThreadDoesNotInheritAWrite() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            JdbcCourierHandbackEvidence.beginWrite();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        assertThrows(IllegalStateException.class, JdbcCourierHandbackEvidence::requireSeparateTransaction);
        TransactionSynchronizationManager.initSynchronization();
        try {
            JdbcCourierHandbackEvidence.requireSeparateTransaction();
            assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
