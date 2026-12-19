package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CarrierNetworkCommands.SiteConfiguration;
import com.elogistic.backend.dispatch.api.CarrierNetworkCommands.SiteInput;
import com.elogistic.backend.dispatch.api.HandbackStations;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCarrierNetworkCommands;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcHandbackStations;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackDesignationEvidence;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Real Network configuration and Runtime role. Assignment and attempt observations are fixtures. */
final class HandbackStationsPostgresCases implements HandbackStations.Assignments {
    private final DataSource source;
    private final TransactionTemplate tx;
    private boolean enabled = true, current = true;
    private final JdbcHandbackStations stations;
    private final Revision attempt = new Revision(randomUUID(), 1), history = new Revision(randomUUID(), 2);
    private final Release release = new Release(new Binding(randomUUID(), randomUUID()),
            new Revision(randomUUID(), 2), randomUUID(), randomUUID(), 3);
    private Revision assigned;
    private HandbackDesignationEvidence expired;

    HandbackStationsPostgresCases(DataSource source) {
        this.source = source;
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        stations = new JdbcHandbackStations(source, "TEST", () -> enabled);
    }

    private Object resource() { return TransactionSynchronizationManager.getResource(source); }

    @Override public void requireCurrent(Object resource) {
        assertNotNull(resource);
        assertSame(resource(), resource);
        if (!current) throw new SecurityException();
    }

    @Override public Revision requireAssignedStation(Object resource, Release item, Revision failure, Revision revision) {
        requireCurrent(resource);
        assertEquals(release, item);
        assertEquals(attempt, failure);
        assertEquals(history, revision);
        return assigned;
    }

    private Revision designate(HandbackStations network) {
        return network.with(this, proof -> {
            expired = proof;
            var target = proof.requireAssignedStation(resource(), release, attempt, history);
            proof.requireReceivingStation(resource(), target);
            return target;
        });
    }

    private static SiteInput site(String code, String type, Instant from, List<String> capabilities) {
        return new SiteInput(code, type, new SiteConfiguration("Handback Site", "Owned synthetic location",
                "SIM-A2", null, null, "Asia/Ho_Chi_Minh", Map.of(), capabilities, "ACTIVE", from, null));
    }

    void exercise(JdbcAdminCommandAdmission authority, UUID request, JdbcCarrierNetworkCommands registry)
            throws InterruptedException {
        var start = Instant.now().plusSeconds(3).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var receiving = List.of("SITE_READ", "LINEHAUL_RECEIVING");
        var valid = authority.executeNetwork(request, c -> registry.createSite(c, randomUUID(),
                site("BACK-STATION", "STATION", start, receiving), "Handback receiving Station"));
        var hub = authority.executeNetwork(request, c -> registry.createSite(c, randomUUID(),
                site("BACK-HUB", "HUB", start, receiving), "Handback rejects a receiving Hub"));
        var intake = authority.executeNetwork(request, c -> registry.createSite(c, randomUUID(),
                site("BACK-INTAKE", "STATION", start, List.of("SITE_READ", "STATION_INTAKE")),
                "Handback rejects intake without receiving"));
        long deadline = System.nanoTime() + 15_000_000_000L;
        while (Instant.now().isBefore(start.plusMillis(50))) {
            assertTrue(System.nanoTime() < deadline);
            Thread.sleep(30);
        }

        var exact = new Revision(valid.targetId(), 1);
        assigned = exact;
        assertThrows(IllegalStateException.class, () -> designate(stations));
        assertEquals(exact, tx.execute(status -> designate(stations)));
        tx.executeWithoutResult(status -> assertThrows(IllegalStateException.class, () -> expired.requireCurrent(resource())));
        for (var invalid : List.of(new Revision(hub.targetId(), 1), new Revision(intake.targetId(), 1),
                new Revision(valid.targetId(), 2), new Revision(randomUUID(), 1))) {
            assigned = invalid;
            assertThrows(IllegalStateException.class, () -> tx.execute(status -> designate(stations)));
        }
        assigned = exact;
        for (var mode : List.of("LOCAL", "PRODUCTION")) {
            var wrong = new JdbcHandbackStations(source, mode, () -> true);
            assertThrows(IllegalStateException.class, () -> tx.execute(status -> designate(wrong)));
        }
        assertThrows(IllegalStateException.class, () -> tx.execute(status -> stations.with(this, proof -> {
            proof.requireReceivingStation(resource(), exact);
            return exact;
        })));
        assertThrows(IllegalStateException.class, () -> tx.execute(status -> stations.with(this, proof -> {
            proof.requireAssignedStation(resource(), release, attempt, history);
            proof.requireReceivingStation(resource(), new Revision(intake.targetId(), 1));
            return exact;
        })));
        assertThrows(IllegalStateException.class, () -> tx.execute(status -> stations.with(this, proof ->
                proof.requireAssignedStation(resource(), release, attempt, history))));
        assertThrows(IllegalStateException.class, () -> tx.execute(status -> stations.with(this, proof -> {
            proof.requireAssignedStation(resource(), release, attempt, history);
            assigned = new Revision(hub.targetId(), 1);
            return proof.requireAssignedStation(resource(), release, attempt, history);
        })));
        assigned = exact;
        current = false;
        assertThrows(SecurityException.class, () -> tx.execute(status -> designate(stations)));
        current = true;
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            assertEquals(exact, designate(stations));
            enabled = false;
        }));
        assertThrows(IllegalStateException.class, () -> tx.execute(status -> designate(stations)));
        enabled = true;
        assertEquals(exact, tx.execute(status -> designate(stations)));

        // A scheduled revision can become effective while the transaction holds the Network lock.
        var cutoff = Instant.now().plusSeconds(3).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var next = site("BACK-STATION", "STATION", cutoff, List.of("SITE_READ")).configuration();
        assertEquals(2, authority.executeNetwork(request, c -> registry.reviseSite(c, randomUUID(),
                valid.targetId(), 1, next, "Stop receiving before handback commit")).committedVersion());
        var reviewed = new java.util.concurrent.atomic.AtomicBoolean();
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            assertEquals(exact, designate(stations));
            long limit = System.nanoTime() + 15_000_000_000L;
            while (jdbc.queryForObject("SELECT clock_timestamp()", java.time.OffsetDateTime.class)
                    .toInstant().isBefore(cutoff)) {
                assertTrue(System.nanoTime() < limit);
                try {
                    Thread.sleep(30);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    fail(interrupted);
                }
            }
            reviewed.set(true);
        }));
        assertTrue(reviewed.get(), "The proof must succeed before the scheduled change");
        assertThrows(IllegalStateException.class, () -> tx.execute(status -> designate(stations)));
        assigned = new Revision(valid.targetId(), 2);
        assertThrows(IllegalStateException.class, () -> tx.execute(status -> designate(stations)));
    }
}
