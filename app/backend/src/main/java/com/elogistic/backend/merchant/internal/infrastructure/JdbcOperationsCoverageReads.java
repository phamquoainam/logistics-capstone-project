package com.elogistic.backend.merchant.internal.infrastructure;

import com.elogistic.backend.merchant.api.CoverageAdministration;
import com.elogistic.backend.merchant.api.NetworkCoverageReads.Availability;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.merchant.api.CoverageAdministration.Code.*;

/** Additive owner adapter; no HTTP registration, transaction creation or new SQL privilege. */
public final class JdbcOperationsCoverageReads implements OperationsCoverageReads {
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Set<String> FIELDS = Set.of("available", "reasonCode", "datasetVersion",
        "serviceCode", "originSiteId", "destinationSiteId", "linkId", "linkVersion");
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final String environment;

    public JdbcOperationsCoverageReads(DataSource source, boolean enabled, String environment) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(3);
        this.environment = environment;
        this.enabled = enabled && environment != null && Set.of("LOCAL", "TEST").contains(environment);
    }

    private Object physical() {
        Object resource = TransactionSynchronizationManager.getResource(source);
        if (!enabled || !TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),
                                   Connection.TRANSACTION_READ_COMMITTED)
                || !(resource instanceof ConnectionHolder holder)) throw fail(SERVICE_UNAVAILABLE);
        try {
            Connection connection = holder.getConnection();
            if (connection.getAutoCommit()
                    || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED)
                throw fail(SERVICE_UNAVAILABLE);
        } catch (SQLException unavailable) { throw fail(SERVICE_UNAVAILABLE); }
        return resource;
    }

    @Override public Availability availability(Access access, String from, String to, String service) {
        if (access == null) throw fail(AUTHORITY_REQUIRED);
        Object resource = physical();
        access.requireCurrent(resource);
        code(from, false); code(to, false); code(service, true);
        String raw;
        try { raw = jdbc.queryForObject("SELECT merchant.public_network_coverage(?,?,?,?)",
                                       String.class, environment, from, to, service); }
        catch (DataAccessException unavailable) { throw JdbcCoverageAdministration.classify(unavailable); }
        Availability result = decode(raw, service);
        if (physical() != resource) throw fail(SERVICE_UNAVAILABLE);
        access.requireCurrent(resource);
        return result;
    }

    @Override public Resolution resolve(Access access, String from, String to, String service) {
        if (access == null) throw fail(AUTHORITY_REQUIRED);
        Object resource = physical();
        access.requireCurrent(resource);
        Availability available = availability(access, from, to, service);
        if (!available.available()) return new Resolution(available, null);
        DatabaseTime start = databaseTime();
        UUID after = null;
        Resolution found = null;
        do {
            if (physical() != resource) throw fail(SERVICE_UNAVAILABLE);
            access.requireCurrent(resource);
            JsonNode page = validityPage(after);
            closed(page, Set.of("items", "nextCursor"));
            JsonNode items = page.get("items");
            if (!items.isArray() || items.size() > 50) throw fail(SERVICE_UNAVAILABLE);
            String previous = after == null ? "" : after.toString();
            UUID last = null;
            for (JsonNode item : items) {
                closed(item, Set.of("id", "version", "state", "configuration", "provenance"));
                UUID identity = id(item.get("id"));
                if (identity == null || identity.toString().compareTo(previous) <= 0)
                    throw fail(SERVICE_UNAVAILABLE);
                previous = identity.toString(); last = identity;
                JsonNode version = item.get("version");
                String state = text(item.get("state"), 16);
                if (!version.isIntegralNumber() || !version.canConvertToLong()
                        || !(version.asLong() == 1 && state.equals("DRAFT")
                             || version.asLong() == 2 && state.equals("PUBLISHED"))
                        || !"LOCAL_TEST".equals(text(item.get("provenance"), 10)))
                    throw fail(SERVICE_UNAVAILABLE);
                JsonNode config = item.get("configuration");
                closed(config, Set.of("datasetVersion", "serviceCode", "fromAreaCode", "toAreaCode",
                    "originSiteId", "destinationSiteId", "linkId", "effectiveFrom", "effectiveTo"));
                Instant begins = instant(config.get("effectiveFrom"), false);
                Instant ends = instant(config.get("effectiveTo"), true);
                if (state.equals("PUBLISHED")
                        && available.datasetVersion().equals(text(config.get("datasetVersion"), 64))
                        && service.equals(text(config.get("serviceCode"), 32))
                        && from.equals(text(config.get("fromAreaCode"), 32))
                        && to.equals(text(config.get("toAreaCode"), 32))
                        && available.originSiteId().equals(id(config.get("originSiteId")))
                        && available.destinationSiteId().equals(id(config.get("destinationSiteId")))
                        && available.linkId().equals(id(config.get("linkId")))) {
                    // V56 binds configuration dates by PostgreSQL TIMESTAMPTZ casts.
                    // Preserve that precision/rounding instead of inventing a Java bound.
                    Window window = databaseWindow(begins, ends);
                    begins = window.begins(); ends = window.ends();
                    if (ends != null && !ends.isAfter(begins)) throw fail(SERVICE_UNAVAILABLE);
                    if (start.snapshot().isBefore(begins) || ends != null && !start.snapshot().isBefore(ends))
                        continue;
                    if (found != null) throw fail(SERVICE_UNAVAILABLE);
                    found = new Resolution(available, new Validity(identity, version.asLong(), begins, ends));
                }
            }
            UUID next = id(page.get("nextCursor"));
            if (next != null && (items.size() != 50 || !next.equals(last)))
                throw fail(SERVICE_UNAVAILABLE);
            after = next;
        } while (after != null);
        DatabaseTime end = databaseTime();
        if (found == null || !start.snapshot().equals(end.snapshot())
                || end.now().isBefore(found.validity().effectiveFrom())
                || found.validity().effectiveTo() != null && !end.now().isBefore(found.validity().effectiveTo())
                || physical() != resource) throw fail(SERVICE_UNAVAILABLE);
        access.requireCurrent(resource);
        return found;
    }

    @Override public PublishedService resolveBookedService(Access access, BookedService booked) {
        if (access == null) throw fail(AUTHORITY_REQUIRED);
        Object resource = physical();
        access.requireCurrent(resource);
        if (booked == null || booked.datasetVersion() == null
                || !booked.datasetVersion().matches("[A-Z0-9][A-Z0-9_-]{0,63}"))
            throw fail(VALIDATION_FAILED);
        // resolve retains the existing bounded owner query, physical connection,
        // publication identity and database-time half-open validity checks.
        Resolution current = resolve(access, booked.originAreaCode(),
            booked.destinationAreaCode(), booked.serviceCode());
        if (!current.availability().available() || current.validity() == null
                || !booked.datasetVersion().equals(current.availability().datasetVersion()))
            throw fail(SERVICE_UNAVAILABLE);
        if (physical() != resource) throw fail(SERVICE_UNAVAILABLE);
        access.requireCurrent(resource);
        return new PublishedService(booked, current.validity());
    }

    private record DatabaseTime(Instant snapshot, Instant now) {}
    private record Window(Instant begins, Instant ends) {}
    private Window databaseWindow(Instant begins, Instant ends) {
        try {
            return jdbc.queryForObject("SELECT CAST(? AS TIMESTAMP WITH TIME ZONE),CAST(? AS TIMESTAMP WITH TIME ZONE)",
                (row, number) -> new Window(row.getTimestamp(1).toInstant(),
                    row.getTimestamp(2) == null ? null : row.getTimestamp(2).toInstant()),
                begins.toString(), ends == null ? null : ends.toString());
        } catch (DataAccessException unavailable) { throw JdbcCoverageAdministration.classify(unavailable); }
        catch (RuntimeException invalid) { throw fail(SERVICE_UNAVAILABLE); }
    }
    private DatabaseTime databaseTime() {
        try {
            return jdbc.queryForObject("SELECT pg_catalog.transaction_timestamp(), pg_catalog.clock_timestamp()",
                (row, number) -> new DatabaseTime(row.getTimestamp(1).toInstant(), row.getTimestamp(2).toInstant()));
        } catch (DataAccessException unavailable) { throw JdbcCoverageAdministration.classify(unavailable); }
        catch (RuntimeException invalid) { throw fail(SERVICE_UNAVAILABLE); }
    }
    private JsonNode validityPage(UUID after) {
        try {
            String raw = jdbc.queryForObject("SELECT merchant.read_network_coverage(?,CAST(? AS UUID),50,NULL)",
                String.class, environment, after);
            if (raw == null || raw.length() > 1048576) throw fail(SERVICE_UNAVAILABLE);
            return JSON.readTree(raw);
        } catch (DataAccessException unavailable) { throw JdbcCoverageAdministration.classify(unavailable); }
        catch (RuntimeException invalid) { throw fail(SERVICE_UNAVAILABLE); }
    }
    private static void closed(JsonNode value, Set<String> fields) {
        if (value == null || !value.isObject() || !value.propertyNames().equals(fields))
            throw fail(SERVICE_UNAVAILABLE);
    }
    private static Instant instant(JsonNode value, boolean nullable) {
        if (nullable && value != null && value.isNull()) return null;
        try { return Instant.parse(text(value, 64)); }
        catch (RuntimeException invalid) { throw fail(SERVICE_UNAVAILABLE); }
    }

    private static Availability decode(String raw, String service) {
        try {
            if (raw == null || raw.length() > 4096) throw fail(SERVICE_UNAVAILABLE);
            JsonNode value = JSON.readTree(raw);
            if (value == null || !value.isObject() || !value.propertyNames().equals(FIELDS)
                    || !value.get("available").isBoolean()) throw fail(SERVICE_UNAVAILABLE);
            boolean available = value.get("available").asBoolean();
            String reason = text(value.get("reasonCode"), 64);
            String dataset = value.get("datasetVersion").isNull() ? null : text(value.get("datasetVersion"), 64);
            UUID origin = id(value.get("originSiteId")), destination = id(value.get("destinationSiteId")),
                 link = id(value.get("linkId"));
            JsonNode version = value.get("linkVersion");
            Long revision = null;
            if (!version.isNull()) {
                if (!version.isIntegralNumber() || !version.canConvertToLong() || version.asLong() < 1)
                    throw fail(SERVICE_UNAVAILABLE);
                revision = version.asLong();
            }
            if (!service.equals(text(value.get("serviceCode"), 32))
                    || !Set.of("NOT_COVERED", "NETWORK_CONFIGURATION_UNAVAILABLE", "NETWORK_AVAILABLE").contains(reason)
                    || available && (!reason.equals("NETWORK_AVAILABLE") || dataset == null
                        || origin == null || destination == null || link == null || revision == null)
                    || !available && (reason.equals("NETWORK_AVAILABLE") || origin != null
                        || destination != null || link != null || revision != null)
                    || reason.equals("NOT_COVERED") && dataset != null
                    || reason.equals("NETWORK_CONFIGURATION_UNAVAILABLE") && dataset == null)
                throw fail(SERVICE_UNAVAILABLE);
            return new Availability(available, reason, dataset, service, origin, destination, link, revision);
        } catch (CoverageAdministration.Failure known) { throw known; }
        catch (RuntimeException invalid) { throw fail(SERVICE_UNAVAILABLE); }
    }

    private static UUID id(JsonNode value) {
        if (value == null) throw fail(SERVICE_UNAVAILABLE);
        if (value.isNull()) return null;
        String raw = text(value, 36);
        try {
            UUID id = UUID.fromString(raw);
            if (!id.toString().equals(raw) || id.equals(new UUID(0, 0))) throw fail(SERVICE_UNAVAILABLE);
            return id;
        } catch (IllegalArgumentException invalid) { throw fail(SERVICE_UNAVAILABLE); }
    }
    private static String text(JsonNode value, int max) {
        if (!value.isString() || value.asString().isEmpty()
                || value.asString().codePointCount(0, value.asString().length()) > max)
            throw fail(SERVICE_UNAVAILABLE);
        return value.asString();
    }
    private static void code(String value, boolean service) {
        if (value == null || !value.matches(service ? "[A-Z0-9][A-Z0-9_-]{0,31}" : "[A-Z0-9][A-Z0-9-]{0,31}"))
            throw fail(VALIDATION_FAILED);
    }
    private static CoverageAdministration.Failure fail(CoverageAdministration.Code code) {
        return new CoverageAdministration.Failure(code);
    }
}
