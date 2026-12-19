package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads.DropOff;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

public final class ReturnDropOffPostgresCases {
    private ReturnDropOffPostgresCases() {}

    /** Existing two-Booking workflow, exactly one real Station intake. */
    public static void verify(DataSource source, UUID station, long version) {
        var jdbc = new JdbcTemplate(source);
        var received = jdbc.queryForObject("SELECT shipment_id FROM dispatch.pilot_intake_acceptance", UUID.class);
        var other = jdbc.queryForObject("SELECT id FROM orders.pilot_shipment WHERE id<>?", UUID.class, received);
        var enabled = new AtomicBoolean(true);
        var proof = new JdbcReturnDropOffEvidence(source, "TEST", enabled::get);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        String code = "SIM-DROP-A1";
        assertThrows(IllegalStateException.class, () -> proof.requireOriginal(null, received, code));
        tx.executeWithoutResult(status -> assertEquals(new DropOff(new Revision(station, version)),
                proof.requireOriginal(resource(source), received, code)));
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status ->
                proof.requireOriginal(resource(source), other, code)));
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status ->
                proof.requireOriginal(resource(source), received, "SIM-DROP-A2")));
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status ->
                new JdbcReturnDropOffEvidence(source, "LOCAL", enabled::get)
                        .requireOriginal(resource(source), received, code)));
        assertThrows(UnexpectedRollbackException.class, () -> tx.executeWithoutResult(status ->
                assertThrows(IllegalStateException.class, () -> proof.requireOriginal(new Object(), received, code))));
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            proof.requireOriginal(resource(source), received, code);
            enabled.set(false);
        }));
        assertFalse(enabled.get());
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status ->
                proof.requireOriginal(resource(source), received, code)));
        enabled.set(true);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status ->
                proof.requireOriginal(resource(source), received, code)));
    }

    private static Object resource(DataSource source) {
        return TransactionSynchronizationManager.getResource(source);
    }
}
