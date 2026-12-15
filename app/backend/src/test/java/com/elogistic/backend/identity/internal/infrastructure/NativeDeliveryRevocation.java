package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;

/** Isolated negative run only. The device gets one action, never the grant ID or the issuer. */
final class NativeDeliveryRevocation implements ReleasedCompletionCohortConsumer.ReleaseStep {
    private final ReleasedCompletionCohortConsumer.ReleaseStep release;
    private final AdminOnboardingPostgresFixture fixture;
    private final JdbcTemplate jdbc;
    private final List<StationParcelReads.Label> labels;
    private final Runnable revoke;
    private String physical;
    private Map<String, String> before;
    private boolean verified;

    NativeDeliveryRevocation(ReleasedCompletionCohortConsumer.ReleaseStep release,
            AdminOnboardingPostgresFixture fixture, JdbcTemplate jdbc,
            List<StationParcelReads.Label> labels, Runnable revoke) {
        this.release = Objects.requireNonNull(release);
        this.fixture = fixture;
        this.jdbc = jdbc;
        this.labels = List.copyOf(labels);
        this.revoke = Objects.requireNonNull(revoke);
    }

    @Override public void complete(CourierNativeHttpsHost.LoadReceipts receipts) throws Exception {
        assertNull(physical);
        release.complete(receipts);
        physical = StationReleaseNativePostgresCases.mutableDigest(fixture);
    }

    void exercise(CourierNativeHttpsHost host, CourierNativeHttpsHost.RevocationConsumer device) throws Exception {
        assertNotNull(physical);
        assertNull(before);
        var once = new Once(host::requireCurrent, () -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            try {
                assertEquals(physical, StationReleaseNativePostgresCases.mutableDigest(fixture));
                assertUndelivered();
                // Preview may be local or a previously accepted POD. Freeze both reservation
                // and evidence rows at the exact boundary, before changing the grant.
                before = StationReleaseNativePostgresCases.immutable(fixture);
            } catch (Exception failure) {
                throw new IllegalStateException("Could not observe pre-revocation facts", failure);
            }
            host.requireCurrent();
            revoke.run();
        });
        try {
            device.verifyRevocation(host, once);
            host.requireCurrent();
            once.requireCompleted();
            verified = true;
        } finally {
            once.close();
        }
    }

    void verifyAfterClose() throws Exception {
        assertTrue(verified, "Device callback must complete");
        assertNotNull(before);
        assertUndelivered();
        assertEquals(before, StationReleaseNativePostgresCases.immutable(fixture),
            "No new reservation, POD, attempt, terminal revision, or commercial change");
        assertEquals(physical, StationReleaseNativePostgresCases.mutableDigest(fixture),
            "No new movement, custody, scan or release receipt");
    }

    private void assertUndelivered() {
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt", Integer.class));
        for (var label : labels) {
            assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM orders.terminal_delivery_revision
                WHERE shipment_id=? AND parcel_id=? AND observation='NONE' AND revision=1
                """, Integer.class, label.shipmentId(), label.parcelId()));
            assertEquals(0, jdbc.queryForObject("""
                SELECT count(*) FROM orders.terminal_delivery_revision
                WHERE shipment_id=? AND parcel_id=? AND revision<>1
                """, Integer.class, label.shipmentId(), label.parcelId()));
        }
    }

    static final class Once implements Runnable, AutoCloseable {
        private final Thread owner = Thread.currentThread();
        private final Runnable current;
        private Runnable action;
        private boolean completed;

        Once(Runnable current, Runnable action) {
            this.current = current;
            this.action = action;
        }

        @Override public void run() {
            if (Thread.currentThread() != owner || action == null) {
                throw new IllegalStateException("Confirmation revocation outside its one-shot callback");
            }
            Runnable command = action;
            action = null;
            current.run();
            command.run();
            completed = true;
        }

        void requireCompleted() {
            if (!completed) throw new IllegalStateException("Missing successful confirmation revocation");
        }

        @Override public void close() { action = null; }
    }
}
