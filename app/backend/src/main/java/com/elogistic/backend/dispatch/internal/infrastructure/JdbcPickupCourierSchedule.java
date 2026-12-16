package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupCourierSchedule;
import com.elogistic.backend.dispatch.api.PickupCourierSchedule.*;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Choice;
import com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy.Availability;
import com.elogistic.backend.dispatch.internal.domain.PickupCourierCapacity;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Assignment only. After request and merchant slot locks, before any parcel lock. */
public final class JdbcPickupCourierSchedule {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final PickupCourierSchedule schedule;

    public JdbcPickupCourierSchedule(DataSource source, String environment, PickupCourierSchedule schedule) {
        if (!"LOCAL".equals(environment) && !"TEST".equals(environment)) throw unavailable();
        this.source = Objects.requireNonNull(source);
        this.environment = environment;
        this.schedule = Objects.requireNonNull(schedule);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    /** Called by the runtime issuer for each currentRoster() check. No business data defaults. */
    public static Optional<Roster> operatorRoster(Environment settings) {
        var prefix = "shipping.pilot.pickup-courier-roster-";
        if (!"true".equals(settings.getProperty(prefix + "enabled"))) return Optional.empty();
        var profiles = Set.of(settings.getActiveProfiles());
        if (!profiles.containsAll(Set.of("identity", "customer", "postgres"))
                || profiles.stream().anyMatch(p -> Set.of("prod", "production", "demo", "migration")
                        .contains(p.toLowerCase(Locale.ROOT)))
                || !"SANDBOX".equals(settings.getProperty("customer.rollout"))) throw unavailable();
        try {
            var roster = PickupReceivingHistory.JSON.readValue(settings.getRequiredProperty(prefix + "json"), Roster.class);
            if (roster == null || !roster.environment().equals(settings.getProperty("shipping.pilot.environment")))
                throw unavailable();
            return Optional.of(roster);
        } catch (RuntimeException invalid) {
            // Never include the operator document or underlying parser message in diagnostics.
            throw unavailable();
        }
    }

    private static String courierKey(UUID courier) { return "dispatch.pickup_courier/v1:" + courier; }

    private void requireLock(String key) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                WITH k AS (SELECT pg_catalog.hashtextextended(?::text,0) AS id)
                SELECT EXISTS (SELECT FROM pg_catalog.pg_locks l CROSS JOIN k
                    WHERE l.pid=pg_catalog.pg_backend_pid() AND l.locktype='advisory'
                      AND l.granted AND l.objsubid=1 AND l.mode='ExclusiveLock'
                      AND l.classid::bigint=((k.id >> 32) & 4294967295)
                      AND l.objid::bigint=(k.id & 4294967295))
                """, Boolean.class, key))) throw unavailable();
    }

    private Connection connection(Object resource) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || resource != holder || holder.isRollbackOnly()) throw unavailable();
        var connection = holder.getConnection();
        try {
            if (connection.getAutoCommit() || connection.isReadOnly()
                    || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED) throw unavailable();
        } catch (SQLException failure) { throw unavailable(); }
        return connection;
    }

    private Set<Work> assigned(UUID courier, UUID station) {
        var rows = jdbc.query("""
                SELECT request_id,request_revision,station_id,station_version
                  FROM dispatch.pickup_assignment WHERE courier_id=? AND station_id=? AND kind='ASSIGN'
                 ORDER BY request_id
                """, (r,n) -> new Work(new Ref(r.getObject(1, UUID.class), r.getLong(2)),
                        new Ref(r.getObject(3, UUID.class), r.getLong(4))), courier, station);
        var set = Set.copyOf(rows);
        if (set.size() != rows.size()) throw unavailable();
        return set;
    }

    public Availability current(Object resource, Choice choice) {
        var connection = connection(resource);
        var snapshot = choice.selected();
        var target = new Work(snapshot.request(), snapshot.station());
        var slot = snapshot.slot();
        var requestKey = "orders.pickup_request_revision/v1:" + target.request().id();
        var slotKey = "merchant.pickup_slot_revision/v1:" + slot.ref().id();
        var key = courierKey(choice.courier());
        requireLock(requestKey);
        requireLock(slotKey);
        // Serialize across all Stations and slot revisions for this Courier.
        PickupJdbc.lock(jdbc, key);
        requireLock(key);
        var roster = schedule.currentRoster().orElseThrow(JdbcPickupCourierSchedule::unavailable);
        if (!environment.equals(roster.environment())) throw unavailable();
        schedule.requireEligible(resource, choice.dispatcher(), choice.courier(), target.station(), slot);
        // A fresh statement after waiting sees a concurrent writer's committed assignment.
        var prior = assigned(choice.courier(), choice.station());
        var slots = schedule.assignedSlots(resource, choice.courier(), choice.station(), prior);
        var result = PickupCourierCapacity.available(environment, roster, choice.courier(), target, slot, prior, slots);
        if (connection(resource) != connection) throw unavailable();
        var expected = new HashSet<>(prior);
        expected.add(target);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly || connection(resource) != connection) throw unavailable();
                requireLock(requestKey);
                requireLock(slotKey);
                requireLock(key);
                if (schedule.currentRoster().filter(roster::equals).isEmpty()
                        || !expected.equals(assigned(choice.courier(), choice.station()))
                        || !jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant().isBefore(slot.end()))
                    throw unavailable();
            }
        });
        return result;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_SCHEDULE_UNAVAILABLE");
    }
}
