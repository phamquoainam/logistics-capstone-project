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
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronization;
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
    private final boolean calendar;
    private final boolean continuousPickup;

    public JdbcOperationsCoverageReads(DataSource source, boolean enabled, String environment) {
        this(source, enabled, environment, false);
    }

    public JdbcOperationsCoverageReads(DataSource source, boolean enabled, String environment, boolean calendar) {
        this(source, enabled, environment, calendar, false);
    }

    public JdbcOperationsCoverageReads(DataSource source, boolean enabled, String environment, boolean calendar,
                                       boolean continuousPickup) {
        this.continuousPickup = continuousPickup && enabled && "TEST".equals(environment);
        this.calendar = calendar && "TEST".equals(environment);
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(3);
        this.environment = environment;
        this.enabled = enabled && environment != null && Set.of("LOCAL", "TEST").contains(environment);
    }

    @Override public boolean continuousPickup() { return continuousPickup; }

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

    @Override public <T> T withPickupNetwork(PickupAccess access, BookedService route, UUID slotId, long revision,
                                             Function<LockedPickupNetwork,T> action) {
        if (access == null || action == null || route == null || slotId == null
                || slotId.equals(new UUID(0,0)) || revision < 1) throw fail(AUTHORITY_REQUIRED);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) throw fail(SERVICE_UNAVAILABLE);
        var holder = (ConnectionHolder) physical();
        var connection = holder.getConnection();
        var issuer = Thread.currentThread();
        Runnable transaction = () -> {
            if (issuer != Thread.currentThread() || physical() != holder || holder.isRollbackOnly()
                    || holder.getConnection() != connection) throw fail(SERVICE_UNAVAILABLE);
        };
        Runnable authorized = () -> {
            transaction.run();
            access.requireCurrent(holder);
            access.requireSlot(holder, route, slotId, revision);
            transaction.run();
        };
        authorized.run();
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(730021,1)", row -> {});
        authorized.run();
        class Window implements LockedPickupNetwork {
            boolean open = true;
            PickupSlot selected;
            PublishedService publication;

            void verifySource() {
                transaction.run();
                if (selected == null) throw fail(SERVICE_UNAVAILABLE);
                // The participant retains the slot lock through commit. Recheck even for a same-slot revision.
                if (!(access instanceof BookedPickupAccess) && (!continuousPickup || access.futureOnly())
                        && !databaseTime().now().isBefore(selected.startsAt()))
                    throw fail(SERVICE_UNAVAILABLE);
                var refreshed = resolveBookedService(resource -> {
                    transaction.run();
                    if (resource != holder) throw fail(SERVICE_UNAVAILABLE);
                }, route);
                if (!publication.equals(refreshed) || !selected.equals(latestPickupSlot(route, slotId, revision, access instanceof BookedPickupAccess)))
                    throw fail(SERVICE_UNAVAILABLE);
            }

            @Override public PickupOffer current(Object resource) {
                if (!open || resource != holder || issuer != Thread.currentThread()) throw fail(AUTHORITY_REQUIRED);
                authorized.run();
                if (selected == null) {
                    // This same exclusive key is used by V88 admission. No shared-to-write upgrade.
                    jdbc.query("""
                            SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(
                                'merchant.pickup_slot_revision/v1:' || ?::uuid::text,0))
                            """, row -> {}, slotId);
                    authorized.run();
                    var candidate = latestPickupSlot(route, slotId, revision, access instanceof BookedPickupAccess);
                    publication = resolveBookedService(access, route);
                    selected = candidate;
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override public void beforeCommit(boolean readOnly) {
                            if (readOnly) throw fail(SERVICE_UNAVAILABLE);
                            verifySource();
                        }
                    });
                } else verifySource();
                authorized.run();
                return new PickupOffer(publication, selected, databaseTime().now());
            }
        }
        var window = new Window();
        try {
            T result = action.apply(window);
            window.verifySource();
            authorized.run();
            return result;
        } catch (RuntimeException failure) {
            holder.setRollbackOnly();
            throw failure;
        } finally {
            window.open = false;
        }
    }

    private static PickupSlot slot(java.sql.ResultSet row, int index) throws SQLException {
        var until = row.getTimestamp("effective_to");
        return new PickupSlot(row.getObject("slot_id", UUID.class), row.getLong("revision"),
                row.getObject("station_id", UUID.class), row.getLong("station_version"), row.getString("zone_id"),
                row.getTimestamp("starts_at").toInstant(), row.getTimestamp("ends_at").toInstant(),
                row.getTimestamp("effective_from").toInstant(), until == null ? null : until.toInstant(),
                row.getInt("capacity"));
    }

    @Override public void lockPickupNetwork(ScheduleAccess access, BookedService route, String mode) {
        if (access == null || route == null || !enabled || !environment.equals(mode)) throw fail(AUTHORITY_REQUIRED);
        var holder = physical();
        access.requireService(holder, route);
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(730021,1)", row -> {});
        access.requireService(holder, route);
        if (holder != physical()) throw fail(SERVICE_UNAVAILABLE);
    }

    @Override public Schedule schedule(ScheduleAccess access, BookedService route, String mode, int page) {
        if (page < 0 || page > 9999) throw fail(VALIDATION_FAILED);
        lockPickupNetwork(access,route,mode);
        var holder = physical();
        var publication = resolveBookedService(access, route);
        int size = 25;
        // Supersession is global for a slot, even if a later revision changed area or service.
        var slots = jdbc.query("""
                SELECT slot_id,revision,station_id,station_version,zone_id,starts_at,ends_at,effective_from,effective_to,capacity
                  FROM merchant.pickup_slot_revision s
                 WHERE environment=? AND dataset_version=? AND area_code=? AND service_code=?
                   AND effective_from<=statement_timestamp() AND statement_timestamp()<%s
                   AND NOT EXISTS (SELECT FROM merchant.pickup_slot_revision newer
                                    WHERE newer.slot_id=s.slot_id AND newer.revision>s.revision)
                   %s
                 ORDER BY starts_at,slot_id LIMIT ? OFFSET ?
                """.formatted(continuousPickup && !access.futureOnly() ? "ends_at" : "starts_at",
                        calendar ? "AND merchant.pickup_day_open(s.slot_id,s.revision)" : ""),
                JdbcOperationsCoverageReads::slot, environment, route.datasetVersion(), route.originAreaCode(),
                route.serviceCode(), size+1, page*size);
        access.requireService(holder, route);
        if (physical() != holder) throw fail(SERVICE_UNAVAILABLE);
        return new Schedule(publication, slots.subList(0, Math.min(size, slots.size())), databaseTime().now(),
                slots.size() > size);
    }

    private PickupSlot latestPickupSlot(BookedService route, UUID id, long revision, boolean booked) {
        var rows = jdbc.query("""
                SELECT slot_id,revision,station_id,station_version,zone_id,starts_at,ends_at,effective_from,effective_to,capacity
                  FROM (SELECT * FROM merchant.pickup_slot_revision
                         WHERE slot_id=? ORDER BY revision DESC LIMIT 1) latest
                 WHERE revision=? AND environment=? AND dataset_version=? AND area_code=? AND service_code=?
                   AND effective_from<=clock_timestamp() AND clock_timestamp()<ends_at
                   %s
                """.formatted(calendar && !booked ? "AND merchant.pickup_day_open(latest.slot_id,latest.revision)" : ""),
                JdbcOperationsCoverageReads::slot, id,revision,environment,route.datasetVersion(),route.originAreaCode(),
                route.serviceCode());
        if (rows.size() != 1) throw fail(SERVICE_UNAVAILABLE);
        return rows.getFirst();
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
