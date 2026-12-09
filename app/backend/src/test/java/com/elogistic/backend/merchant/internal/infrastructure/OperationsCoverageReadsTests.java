package com.elogistic.backend.merchant.internal.infrastructure;

import com.elogistic.backend.merchant.api.CoverageAdministration;
import com.elogistic.backend.merchant.api.NetworkCoverageReads;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.Access;
import com.elogistic.backend.merchant.internal.OperationsCoverageConfiguration;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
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
    private OperationsCoverageReads.BookedService booked() {
        return new OperationsCoverageReads.BookedService("SIM-V1", "ROAD_STANDARD", "SIM-A1", "SIM-A2");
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

    private static final Instant SNAPSHOT = Instant.parse("2026-12-03T00:00:00Z");
    private static final Instant BEGINS = Instant.parse("2026-12-02T00:00:00Z");
    private static final Instant ENDS = Instant.parse("2026-12-04T00:00:00Z");
    private void validityFixture() {
        jdbc.execute("CREATE TABLE merchant.validity_pages(cursor_key VARCHAR PRIMARY KEY,payload VARCHAR NOT NULL)");
        jdbc.execute("CREATE TABLE merchant.validity_time(snapshot_at TIMESTAMP NOT NULL,now_at TIMESTAMP NOT NULL)");
        jdbc.update("INSERT INTO merchant.validity_time VALUES(?,?)", Timestamp.from(SNAPSHOT), Timestamp.from(SNAPSHOT));
        jdbc.execute("CREATE ALIAS merchant.read_network_coverage FOR '" + getClass().getName() + ".revisions'");
        jdbc.execute("CREATE ALIAS pg_catalog.transaction_timestamp FOR '" + getClass().getName() + ".transactionTime'");
        jdbc.execute("CREATE ALIAS pg_catalog.clock_timestamp FOR '" + getClass().getName() + ".physicalTime'");
        jdbc.update("INSERT INTO merchant.validity_pages VALUES('START',?)", page(List.of(revision(1, true)), null));
    }
    public static Timestamp transactionTime(Connection connection) throws SQLException { return time(connection, "snapshot_at"); }
    public static Timestamp physicalTime(Connection connection) throws SQLException { return time(connection, "now_at"); }
    private static Timestamp time(Connection connection, String column) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT " + column + " FROM merchant.validity_time");
             var result = statement.executeQuery()) { result.next(); return result.getTimestamp(1); }
    }
    public static String revisions(Connection connection, String environment, UUID after,
                                   Integer limit, UUID identity) throws SQLException {
        if (!"LOCAL".equals(environment) || limit != 50 || identity != null) throw new SQLException("INVALID_METADATA_ARGUMENTS");
        try (var statement = connection.prepareStatement("SELECT payload FROM merchant.validity_pages WHERE cursor_key=?")) {
            statement.setString(1, after == null ? "START" : after.toString());
            try (var result = statement.executeQuery()) {
                if (!result.next()) throw new SQLException("MISSING_FIXTURE_PAGE");
                return result.getString(1);
            }
        }
    }
    private String revision(int number, boolean published) {
        String identity = new UUID(0, number).toString();
        return "{\"id\":\"" + identity + "\",\"version\":" + (published ? 2 : 1)
            + ",\"state\":\"" + (published ? "PUBLISHED" : "DRAFT") + "\",\"provenance\":\"LOCAL_TEST\",\"configuration\":{"
            + "\"datasetVersion\":\"SIM-V1\",\"serviceCode\":\"ROAD_STANDARD\",\"fromAreaCode\":\"SIM-A1\",\"toAreaCode\":\"SIM-A2\","
            + "\"originSiteId\":\"" + origin + "\",\"destinationSiteId\":\"" + destination + "\",\"linkId\":\"" + link
            + "\",\"effectiveFrom\":\"" + BEGINS + "\",\"effectiveTo\":\"" + ENDS + "\"}}";
    }
    private String page(List<String> rows, UUID next) {
        return "{\"items\":[" + String.join(",", rows) + "],\"nextCursor\":" + (next == null ? "null" : "\"" + next + "\"") + "}";
    }
    private void validityPayload(String value) { jdbc.update("UPDATE merchant.validity_pages SET payload=? WHERE cursor_key='START'", value); }

    @Test void currentResolutionCarriesOnlyCanonicalWindowOnTheOriginalResource() {
        validityFixture();
        String original = jdbc.queryForObject("SELECT payload FROM merchant.validity_pages WHERE cursor_key='START'", String.class);
        var calls = new AtomicInteger();
        var value = tx.execute(status -> reads.resolve(current(calls), "SIM-A1", "SIM-A2", "ROAD_STANDARD"));
        assertEquals(new UUID(0, 1), value.validity().coverageId()); assertEquals(2L, value.validity().publishedVersion());
        assertEquals(BEGINS, value.validity().effectiveFrom()); assertEquals(ENDS, value.validity().effectiveTo());
        assertEquals(link, value.availability().linkId());
        assertEquals(2, value.getClass().getRecordComponents().length);
        assertEquals(4, value.validity().getClass().getRecordComponents().length);
        assertEquals(8, value.availability().getClass().getRecordComponents().length);
        assertTrue(calls.get() >= 5);
        assertEquals(original, jdbc.queryForObject("SELECT payload FROM merchant.validity_pages WHERE cursor_key='START'", String.class));
        var serviceCalls = new AtomicInteger();
        var service = tx.execute(status -> reads.resolveBookedService(current(serviceCalls), booked()));
        assertEquals(booked(), service.booked());
        assertEquals(value.validity(), service.validity());
        assertEquals(2, service.getClass().getRecordComponents().length);
        assertEquals(4, service.booked().getClass().getRecordComponents().length);
        assertTrue(serviceCalls.get() >= 7);
        // The physical Hub/Station/link tuple has no field in this projection.
        // It cannot be confused with the first-leg IDs exposed by availability.
        assertEquals(original, jdbc.queryForObject("SELECT payload FROM merchant.validity_pages WHERE cursor_key='START'", String.class));
        validityPayload(page(List.of(revision(1, true).replace("\"" + ENDS + "\"", "null")), null));
        assertNull(tx.execute(status -> reads.resolve(current(new AtomicInteger()), "SIM-A1", "SIM-A2", "ROAD_STANDARD")).validity().effectiveTo());
    }
    @Test void missingExpiredOrContradictoryOwnerValidityFailsClosed() {
        validityFixture();
        String valid = revision(1, true);
        for (String invalid : List.of(page(List.of(), null), page(List.of(revision(1, false)), null),
                page(List.of(valid.replace("SIM-V1", "FOREIGN-DATASET")), null),
                page(List.of(valid.replace("\"" + ENDS + "\"", "\"" + SNAPSHOT + "\"")), null),
                page(List.of(valid, revision(2, true)), null),
                page(List.of(valid.replace("\"effectiveTo\":", "\"privateDetail\":\"REJECT\",\"effectiveTo\":")), null),
                page(List.of(valid), null) + " {}")) {
            validityPayload(invalid);
            unavailableFailure(() -> tx.execute(status -> reads.resolve(current(new AtomicInteger()), "SIM-A1", "SIM-A2", "ROAD_STANDARD")));
            unavailableFailure(() -> tx.execute(status -> reads.resolveBookedService(current(new AtomicInteger()), booked())));
        }
        validityPayload(page(List.of(valid), null));
        jdbc.update("UPDATE merchant.validity_time SET now_at=?", Timestamp.from(ENDS));
        unavailableFailure(() -> tx.execute(status -> reads.resolve(current(new AtomicInteger()), "SIM-A1", "SIM-A2", "ROAD_STANDARD")));
        unavailableFailure(() -> tx.execute(status -> reads.resolveBookedService(current(new AtomicInteger()), booked())));
    }
    @Test void currentResolutionRetainsAuthorityChecksAndLegacyProvidersCannotInventBounds() {
        validityFixture();
        unavailableFailure(() -> reads.resolve(current(new AtomicInteger()), "SIM-A1", "SIM-A2", "ROAD_STANDARD"));
        var calls = new AtomicInteger();
        assertThrows(SecurityException.class, () -> tx.execute(status -> reads.resolve(resource -> {
            current(new AtomicInteger()).requireCurrent(resource);
            if (calls.incrementAndGet() == 5) throw new SecurityException("CURRENT_VIEW_REVOKED");
        }, "SIM-A1", "SIM-A2", "ROAD_STANDARD")));
        OperationsCoverageReads legacy = (access, from, to, service) -> reads.availability(access, from, to, service);
        unavailableFailure(() -> tx.execute(status -> legacy.resolve(current(new AtomicInteger()), "SIM-A1", "SIM-A2", "ROAD_STANDARD")));
        unavailableFailure(() -> tx.execute(status -> legacy.resolveBookedService(current(new AtomicInteger()), booked())));
        unavailableFailure(() -> reads.resolveBookedService(current(new AtomicInteger()), booked()));
        unavailableFailure(() -> tx.execute(status -> reads.resolveBookedService(current(new AtomicInteger()),
            new OperationsCoverageReads.BookedService("OTHER-DATASET", "ROAD_STANDARD", "SIM-A1", "SIM-A2"))));
        assertEquals(CoverageAdministration.Code.VALIDATION_FAILED,
            assertThrows(CoverageAdministration.Failure.class, () -> tx.execute(status ->
                reads.resolveBookedService(current(new AtomicInteger()), null))).code());
        var revoked = new AtomicInteger();
        assertThrows(SecurityException.class, () -> tx.execute(status -> reads.resolveBookedService(resource -> {
            current(new AtomicInteger()).requireCurrent(resource);
            if (revoked.incrementAndGet() == 7) throw new SecurityException("CURRENT_VIEW_REVOKED");
        }, booked())));
        tx.setReadOnly(true);
        unavailableFailure(() -> tx.execute(status -> reads.resolve(current(new AtomicInteger()), "SIM-A1", "SIM-A2", "ROAD_STANDARD")));
    }
    @Test void validityPaginationIsClosedAndUnavailableCoverageHasNoInventedWindow() {
        validityFixture();
        var first = new ArrayList<String>();
        for (int number = 1; number <= 50; number++) first.add(revision(number, false));
        UUID cursor = new UUID(0, 50);
        validityPayload(page(first, cursor));
        jdbc.update("INSERT INTO merchant.validity_pages VALUES(?,?)", cursor.toString(), page(List.of(revision(51, true)), null));
        assertEquals(ENDS, tx.execute(status -> reads.resolve(current(new AtomicInteger()), "SIM-A1", "SIM-A2", "ROAD_STANDARD")).validity().effectiveTo());
        validityPayload(page(first, new UUID(0, 49)));
        unavailableFailure(() -> tx.execute(status -> reads.resolve(current(new AtomicInteger()), "SIM-A1", "SIM-A2", "ROAD_STANDARD")));
        payload(unavailable("NOT_COVERED", "null")); jdbc.execute("DROP ALIAS merchant.read_network_coverage");
        var absent = tx.execute(status -> reads.resolve(current(new AtomicInteger()), "SIM-A1", "SIM-A2", "ROAD_STANDARD"));
        assertFalse(absent.availability().available()); assertNull(absent.validity());
    }
}
