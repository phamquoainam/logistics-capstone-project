package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Archived;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Target;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Receipt;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Received;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Scan;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** BC-077 TEST only. Called inside the original clerk's current Station confirmation scope.
 * The caller supplies independently verified history, never a client reconstruction.
 * Recovery has no command path, even if the operation key is available. */
public final class JdbcStationHandbackRecovery {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;

    public JdbcStationHandbackRecovery(DataSource source, BooleanSupplier enabled) {
        this.source = Objects.requireNonNull(source);
        this.enabled = Objects.requireNonNull(enabled);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    public Receipt recover(Object resource, OpsAccess actor, StationReceivingScope scope, Target target,
                           UUID key, List<UUID> scanIds, Designation designated, Committed courier,
                           List<Scan> persistedScans) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            if (holder != resource || actor == null || target == null || designated == null || courier == null
                    || !courier.verifiedNonCod() || !designated.equals(courier.original())
                    || courier.confirmed() == null || !courier.confirmed().id().equals(target.confirmationId())
                    || !designated.request().equals(target.request())
                    || !designated.station().id().equals(target.station())
                    || designated.station().version() != target.stationVersion()) throw unavailable();
            var tx = new Physical(holder, holder.getConnection(), Thread.currentThread());
            verify(tx);
            actor.requireCurrent(holder);
            var clerk = actor.accountId();
            var session = actor.sessionId();
            var version = actor.securityVersion();
            var request = actor.requestId();
            if (!clerk.equals(target.clerk()) || session == null || request == null || version < 1)
                throw unavailable();
            var scans = List.copyOf(persistedScans);
            var selected = List.copyOf(scanIds);
            var command = Map.of("confirmation", target.confirmationId(), "request", target.request().id(),
                    "requestVersion", target.request().version(), "stationVersion", target.stationVersion(),
                    "shipment", designated.shipmentId(), "confirmed", true,
                    "scanIds", selected.stream().map(UUID::toString).sorted().toList());
            var input = JSON.writeValueAsString(Map.of("key", key, "command", command));
            class History implements StationHandbackReview.History {
                @Override public void requireCurrent(Object current, Target expected, UUID operation) {
                    verify(tx);
                    actor.requireCurrent(holder);
                    if (current != holder || !target.equals(expected) || !key.equals(operation)
                            || !clerk.equals(actor.accountId()) || !session.equals(actor.sessionId())
                            || version != actor.securityVersion() || !request.equals(actor.requestId()))
                        throw unavailable();
                }
                @Override public Archived original(UUID operation) {
                    requireCurrent(holder, target, operation);
                    var snapshot = read(tx, clerk, session, version, target.station(), input);
                    var receipt = decode(snapshot, key, clerk, courier);
                    // The issuer callback expires before commit. Recheck the immutable selection
                    // and live grants using SQL on the original connection, without retaining it.
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override public void beforeCommit(boolean readOnly) {
                            if (readOnly || !snapshot.equals(read(tx, clerk, session, version, target.station(), input)))
                                throw unavailable();
                        }
                    });
                    return new Archived(designated, courier, scans, receipt);
                }
            }
            return StationHandbackReview.recover(scope, target, key, selected, new History(), holder);
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private record Physical(ConnectionHolder holder, Connection connection, Thread thread) {}

    private void verify(Physical tx) {
        try {
            if (!enabled.getAsBoolean() || tx.thread() != Thread.currentThread() || tx.holder().isRollbackOnly()
                    || TransactionSynchronizationManager.getResource(source) != tx.holder()
                    || !TransactionSynchronizationManager.isSynchronizationActive()
                    || !TransactionSynchronizationManager.isActualTransactionActive()
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || tx.connection() != tx.holder().getConnection() || tx.connection().getAutoCommit()
                    || tx.connection().isReadOnly()
                    || tx.connection().getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (SQLException failure) { throw unavailable(); }
    }

    private JsonNode read(Physical tx, UUID actor, UUID session, long version, UUID site, String input) {
        verify(tx);
        var raw = jdbc.queryForObject("""
                SELECT dispatch.station_handback_read(?,?,?,'TEST',?,'STATION_RECEIPT',?::jsonb)::text
                """, String.class, actor, session, version, site, input);
        verify(tx);
        if (raw == null) throw unavailable();
        return JSON.readTree(raw);
    }

    private static Receipt decode(JsonNode reply, UUID key, UUID clerk, Committed courier) {
        exact(reply, "state", "result");
        if (!"RECORDED".equals(reply.get("state").asString())) throw unavailable();
        var row = reply.get("result");
        exact(row, "id", "movement", "confirmedAt", "items");
        var designation = courier.original();
        var items = row.get("items");
        if (!items.isArray() || items.size() != designation.items().size()) throw unavailable();
        var received = new ArrayList<Received>();
        for (var item : items) {
            exact(item, "scan", "parcel", "before", "after");
            var binding = new Binding(uuid(item, "parcel"), designation.shipmentId());
            received.add(new Received(uuid(item, "scan"), binding, version(item.get("before")), version(item.get("after"))));
        }
        var at = Instant.parse(row.get("confirmedAt").asString());
        if (at.getNano() % 1000 != 0) throw unavailable();
        return new Receipt(uuid(row, "id"), key, uuid(row, "movement"), clerk, courier.confirmed(), at, received);
    }

    private static long version(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < 1) throw unavailable();
        return value.asLong();
    }

    private static UUID uuid(JsonNode row, String field) {
        var raw = row.get(field).asString();
        var id = UUID.fromString(raw);
        if (!id.toString().equals(raw)) throw unavailable();
        return id;
    }

    private static void exact(JsonNode row, String... fields) {
        if (row == null || !row.isObject() || !row.propertyNames().equals(Set.of(fields))) throw unavailable();
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("HANDBACK_RECEIPT_UNAVAILABLE");
    }
}
