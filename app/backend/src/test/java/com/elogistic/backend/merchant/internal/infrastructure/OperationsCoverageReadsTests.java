package com.elogistic.backend.merchant.internal.infrastructure;

import com.elogistic.backend.merchant.api.CoverageAdministration;
import com.elogistic.backend.merchant.api.NetworkCoverageReads;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.Access;
import com.elogistic.backend.merchant.internal.OperationsCoverageConfiguration;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Scoped adapter tests; the H2 projection is not genuine IAM/PG/runtime evidence. */
public class OperationsCoverageReadsTests {
    private JdbcDataSource source;
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private JdbcOperationsCoverageReads reads;
    private final UUID origin = UUID.randomUUID(), destination = UUID.randomUUID(), link = UUID.randomUUID();

    @BeforeEach void setup() {
        source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA merchant");
        jdbc.execute("CREATE TABLE merchant.coverage_fixture(payload VARCHAR NOT NULL)");
        jdbc.execute("CREATE ALIAS merchant.public_network_coverage FOR '" + getClass().getName() + ".projection'");
        jdbc.update("INSERT INTO merchant.coverage_fixture VALUES(?)", available());
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        reads = new JdbcOperationsCoverageReads(source, true, "LOCAL");
    }
    public static String projection(Connection connection, String environment, String from,
                                    String to, String service) throws SQLException {
        if (!"LOCAL".equals(environment) || !"SIM-A1".equals(from)
                || !"SIM-A2".equals(to) || !"ROAD_STANDARD".equals(service))
            throw new SQLException("UNEXPECTED_OWNER_FUNCTION_ARGUMENTS");
        try (var statement = connection.prepareStatement("SELECT payload FROM merchant.coverage_fixture");
             var result = statement.executeQuery()) {
            if (!result.next()) throw new SQLException("NO_PROJECTION");
            return result.getString(1);
        }
    }
    private String available() {
        return "{\"available\":true,\"reasonCode\":\"NETWORK_AVAILABLE\",\"datasetVersion\":\"SIM-V1\","
            + "\"serviceCode\":\"ROAD_STANDARD\",\"originSiteId\":\"" + origin
            + "\",\"destinationSiteId\":\"" + destination + "\",\"linkId\":\"" + link + "\",\"linkVersion\":3}";
    }
    private String unavailable(String reason, String dataset) {
        return "{\"available\":false,\"reasonCode\":\"" + reason + "\",\"datasetVersion\":" + dataset
            + ",\"serviceCode\":\"ROAD_STANDARD\",\"originSiteId\":null,\"destinationSiteId\":null,\"linkId\":null,\"linkVersion\":null}";
    }
    private void payload(String value) { jdbc.update("UPDATE merchant.coverage_fixture SET payload=?", value); }
    private Access current(AtomicInteger calls) {
        return resource -> {
            assertInstanceOf(ConnectionHolder.class, resource);
            assertSame(TransactionSynchronizationManager.getResource(source), resource);
            calls.incrementAndGet();
        };
    }
    private NetworkCoverageReads.Availability read(Access access) {
        return reads.availability(access, "SIM-A1", "SIM-A2", "ROAD_STANDARD");
    }
    private void unavailableFailure(Runnable action) {
        assertEquals(CoverageAdministration.Code.SERVICE_UNAVAILABLE,
            assertThrows(CoverageAdministration.Failure.class, action::run).code());
    }

    @Test void currentPhysicalReadCommittedReturnsEightMinimalFieldsWithoutWrites() {
        var calls = new AtomicInteger();
        var result = tx.execute(status -> read(current(calls)));
        assertEquals(new NetworkCoverageReads.Availability(true, "NETWORK_AVAILABLE", "SIM-V1",
            "ROAD_STANDARD", origin, destination, link, 3L), result);
        assertEquals(8, result.getClass().getRecordComponents().length);
        assertEquals(2, calls.get());
        assertEquals(available(), jdbc.queryForObject("SELECT payload FROM merchant.coverage_fixture", String.class));
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }
    @Test void notCoveredAndUnavailableConfigurationRemainDifferentCurrentOutcomes() {
        payload(unavailable("NOT_COVERED", "null"));
        var absent = tx.execute(status -> read(current(new AtomicInteger())));
        assertFalse(absent.available()); assertNull(absent.datasetVersion());
        payload(unavailable("NETWORK_CONFIGURATION_UNAVAILABLE", "\"SIM-V1\""));
        var invalid = tx.execute(status -> read(current(new AtomicInteger())));
        assertFalse(invalid.available()); assertEquals("SIM-V1", invalid.datasetVersion());
        assertNotEquals(absent.reasonCode(), invalid.reasonCode());
    }
    @Test void noTransactionDisabledAndProductionCannotRead() {
        unavailableFailure(() -> read(current(new AtomicInteger())));
        for (var adapter : List.of(new JdbcOperationsCoverageReads(source, false, "LOCAL"),
                                  new JdbcOperationsCoverageReads(source, true, "PRODUCTION")))
            unavailableFailure(() -> tx.execute(status -> adapter.availability(current(new AtomicInteger()),
                "SIM-A1", "SIM-A2", "ROAD_STANDARD")));
        var configuration = new OperationsCoverageConfiguration();
        var env = new MockEnvironment();
        unavailableFailure(() -> tx.execute(status -> configuration.operationsCoverageReads(source, env)
            .availability(current(new AtomicInteger()), "SIM-A1", "SIM-A2", "ROAD_STANDARD")));
        env.withProperty("shipping.pilot.environment", "LOCAL")
            .withProperty("identity.admin-dashboard.environment", "LOCAL")
            .withProperty("customer.rollout", "SANDBOX")
            .withProperty("identity.operations.enabled", "true")
            .withProperty("shipping.pilot.station-inventory-enabled", "true")
            .withProperty("merchant.network-coverage-write.enabled", "true");
        assertTrue(tx.execute(status -> configuration.operationsCoverageReads(source, env)
            .availability(current(new AtomicInteger()), "SIM-A1", "SIM-A2", "ROAD_STANDARD")).available());
        for (String profile : List.of("production", "prod")) {
            env.setActiveProfiles(profile);
            unavailableFailure(() -> tx.execute(status -> configuration.operationsCoverageReads(source, env)
                .availability(current(new AtomicInteger()), "SIM-A1", "SIM-A2", "ROAD_STANDARD")));
        }
    }
    @Test void readOnlyRepeatableReadAndForgedIsolationMetadataAreRejected() {
        tx.setReadOnly(true);
        unavailableFailure(() -> tx.execute(status -> read(current(new AtomicInteger()))));
        tx.setReadOnly(false); tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        unavailableFailure(() -> tx.execute(status -> read(current(new AtomicInteger()))));
        unavailableFailure(() -> tx.execute(status -> {
            TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
            try { return read(current(new AtomicInteger())); }
            finally { TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ); }
        }));
    }
    @Test void authorityFailureBeforeOrAfterOwnerQueryNeverReturnsProjection() {
        assertThrows(SecurityException.class, () -> tx.execute(status -> read(resource -> {
            throw new SecurityException("NOT_A_CURRENT_ISSUED_VIEW");
        })));
        var calls = new AtomicInteger();
        assertThrows(SecurityException.class, () -> tx.execute(status -> read(resource -> {
            if (calls.incrementAndGet() == 2) throw new SecurityException("VIEW_NO_LONGER_CURRENT");
        })));
        assertEquals(2, calls.get());
    }
    @Test void malformedPrivateContradictoryAndDuplicateSourceFailsClosed() {
        for (String value : List.of(available().replace("\"linkVersion\":3", "\"linkVersion\":0"),
                available().replace("\"linkVersion\":3", "\"linkVersion\":null"),
                available().replace("\"serviceCode\":\"ROAD_STANDARD\"", "\"serviceCode\":\"OTHER\""),
                available().replace("\"available\":true", "\"available\":false"),
                available().replace("\"available\":true", "\"available\":true,\"available\":true"),
                available().replace("\"linkVersion\":3", "\"linkVersion\":3,\"privateContact\":\"DO_NOT_DISCLOSE\""),
                available() + " {}", "{}", unavailable("NETWORK_AVAILABLE", "null"),
                unavailable("NOT_COVERED", "\"SIM-V1\""), unavailable("NETWORK_CONFIGURATION_UNAVAILABLE", "null"))) {
            payload(value);
            unavailableFailure(() -> tx.execute(status -> read(current(new AtomicInteger()))));
        }
    }
    @Test void invalidInputAndMissingOwnerFunctionFailWithoutInventingAvailability() {
        tx.executeWithoutResult(status -> {
            assertEquals(CoverageAdministration.Code.VALIDATION_FAILED,
                assertThrows(CoverageAdministration.Failure.class, () -> reads.availability(
                    current(new AtomicInteger()), "SIM-A1'", "SIM-A2", "ROAD_STANDARD")).code());
            assertEquals(CoverageAdministration.Code.AUTHORITY_REQUIRED,
                assertThrows(CoverageAdministration.Failure.class, () -> read(null)).code());
        });
        jdbc.execute("DROP ALIAS merchant.public_network_coverage");
        assertThrows(CoverageAdministration.Failure.class,
            () -> tx.execute(status -> read(current(new AtomicInteger()))));
    }
    @Test void existingPublicReaderStillRequiresReadOnlyRepeatableRead() {
        var original = new JdbcNetworkCoverageReads(source, null, true, "LOCAL");
        unavailableFailure(() -> tx.execute(status -> original.availability("SIM-A1", "SIM-A2", "ROAD_STANDARD")));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); tx.setReadOnly(true);
        var result = tx.execute(status -> original.availability("SIM-A1", "SIM-A2", "ROAD_STANDARD"));
        assertTrue(result.available()); assertEquals(link, result.linkId());
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }
}
