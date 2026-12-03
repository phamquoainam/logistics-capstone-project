package com.elogistic.backend.merchant.internal.infrastructure;

import com.elogistic.backend.merchant.api.CoverageAdministration;
import com.elogistic.backend.merchant.api.NetworkCoverageReads.Availability;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import java.sql.Connection;
import java.sql.SQLException;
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
        if (value.isNull()) return null;
        String raw = text(value, 36);
        UUID id = UUID.fromString(raw);
        if (!id.toString().equals(raw) || id.equals(new UUID(0, 0))) throw fail(SERVICE_UNAVAILABLE);
        return id;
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
