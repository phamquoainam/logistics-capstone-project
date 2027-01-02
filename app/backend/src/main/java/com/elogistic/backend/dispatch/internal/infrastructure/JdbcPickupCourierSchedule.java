package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupCourierSchedule;
import com.elogistic.backend.dispatch.api.PickupCourierSchedule.*;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Choice;
import com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy.Availability;
import com.elogistic.backend.dispatch.internal.domain.PickupCourierCapacity;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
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
            var json = PickupReceivingHistory.JSON;
            var document = json.readTree(settings.getRequiredProperty(prefix + "json"));
            // Earlier rosters list exactly one service per shift. Keep strict parsing of all other fields.
            for (var shift : document.path("shifts"))
                if (shift instanceof tools.jackson.databind.node.ObjectNode row && !row.has("sharedSlots"))
                    row.putArray("sharedSlots");
            var roster = json.treeToValue(document, Roster.class);
            if (roster == null || !roster.environment().equals(settings.getProperty("shipping.pilot.environment")))
                throw unavailable();
            return Optional.of(roster);
        } catch (RuntimeException invalid) {
            // Never include the operator document or underlying parser message in diagnostics.
            throw unavailable();
        }
    }

    private static String courierKey(UUID courier) { return "dispatch.pickup_courier/v1:" + courier; }

    static void lockCourier(JdbcTemplate jdbc, UUID courier) { PickupJdbc.lock(jdbc, courierKey(courier)); }

    static void lockTransfer(JdbcTemplate jdbc, UUID previous, UUID next) {
        // Same order as the candidate directory. Retain both capacity locks through commit.
        List.of(previous, next).stream().map(JdbcPickupCourierSchedule::courierKey).sorted()
                .forEach(key -> PickupJdbc.lock(jdbc, key));
    }

    private void requireLock(String key) {
        requireLock(key, "ExclusiveLock");
    }

    private void requireLock(String key, String mode) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                WITH k AS (SELECT pg_catalog.hashtextextended(?::text,0) AS id)
                SELECT EXISTS (SELECT FROM pg_catalog.pg_locks l CROSS JOIN k
                    WHERE l.pid=pg_catalog.pg_backend_pid() AND l.locktype='advisory'
                      AND l.granted AND l.objsubid=1 AND l.mode=?
                      AND l.classid::bigint=((k.id >> 32) & 4294967295)
                      AND l.objid::bigint=(k.id & 4294967295))
                """, Boolean.class, key, mode))) throw unavailable();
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

    private List<Work> assigned(UUID courier, UUID station, boolean committed) {
        var rows = jdbc.query("""
                SELECT request_id,request_revision,station_id,station_version,xmin=pg_current_xact_id()::xid
                  FROM dispatch.pickup_assignment a WHERE courier_id=? AND station_id=? AND kind='ASSIGN'
                   AND NOT EXISTS (SELECT FROM dispatch.pickup_assignment newer WHERE newer.request_id=a.request_id
                                   AND newer.request_revision=a.request_revision
                                   AND (newer.kind='CLOSE' OR newer.kind IN ('ASSIGN','REVOKE')
                                     AND newer.recorded_at>=a.recorded_at AND newer.assignment_version>a.assignment_version))
                 ORDER BY request_id
                """, (r,n) -> {
                    if (committed && r.getBoolean(5)) throw unavailable();
                    return new Work(new Ref(r.getObject(1, UUID.class), r.getLong(2)),
                            new Ref(r.getObject(3, UUID.class), r.getLong(4)));
                }, courier, station);
        if (Set.copyOf(rows).size() != rows.size()) throw unavailable();
        return List.copyOf(rows);
    }

    public Availability current(Object resource, Choice choice, PickupRequestReads orders, Runnable authorized) {
        return check(resource, choice, orders, authorized, null);
    }

    /** Shared Orders request lock. Never project a pending assignment into the observed workload. */
    int remaining(Object resource, Choice choice, PickupRequestReads orders, Runnable authorized, Roster listing) {
        try {
            return check(resource, choice, orders, authorized, Objects.requireNonNull(listing)).remaining();
        } catch (IllegalStateException failure) {
            if ("PICKUP_COURIER_UNAVAILABLE".equals(failure.getMessage())) return 0;
            throw failure;
        }
    }

    private Availability check(Object resource, Choice choice, PickupRequestReads orders, Runnable authorized, Roster listing) {
        var connection = connection(resource);
        var snapshot = choice.selected();
        var target = new Work(snapshot.request(), snapshot.station());
        var slot = snapshot.slot();
        var requestKey = "orders.pickup_request_revision/v1:" + target.request().id();
        var slotKey = "merchant.pickup_slot_revision/v1:" + slot.ref().id();
        var key = courierKey(choice.courier());
        var requestMode = listing == null ? "ExclusiveLock" : "ShareLock";
        requireLock(requestKey, requestMode);
        requireLock(slotKey);
        // Serialize across all Stations and slot revisions for this Courier.
        PickupJdbc.lock(jdbc, key);
        requireLock(key);
        var roster = schedule.currentRoster().orElseThrow(JdbcPickupCourierSchedule::unavailable);
        if (!environment.equals(roster.environment()) || listing != null && !listing.equals(roster)) throw unavailable();
        authorized.run();
        // A fresh statement after waiting sees a concurrent writer's committed assignment.
        var prior = assigned(choice.courier(), choice.station(), true);
        var slots = verifiedSlots(orders, resource, choice.courier(), choice.station(), prior, () -> {
            authorized.run();
            if (connection(resource) != connection) throw unavailable();
            requireLock(requestKey, requestMode);
            requireLock(slotKey);
            requireLock(key);
            return assigned(choice.courier(), choice.station(), true);
        });
        var result = PickupCourierCapacity.available(environment, roster, choice.courier(), target, slot, Set.copyOf(prior), slots);
        if (connection(resource) != connection) throw unavailable();
        var expected = new HashSet<>(prior);
        if (listing == null) expected.add(target);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly || connection(resource) != connection) throw unavailable();
                requireLock(requestKey, requestMode);
                requireLock(slotKey);
                requireLock(key);
                if (schedule.currentRoster().filter(roster::equals).isEmpty()
                        || !expected.equals(Set.copyOf(assigned(choice.courier(), choice.station(), false)))
                        || !jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant().isBefore(slot.end()))
                    throw unavailable();
            }
        });
        return result;
    }

    static Map<Work,Slot> verifiedSlots(PickupRequestReads orders, Object resource, UUID courier, UUID station,
                                        List<Work> prior, java.util.function.Supplier<List<Work>> current) {
        var requests = prior.stream().map(Work::request).toList();
        if (requests.stream().map(Ref::id).distinct().count() != prior.size()
                || prior.stream().anyMatch(w -> !station.equals(w.station().id()))) throw unavailable();
        final class Gate implements PickupRequestReads.AssignedLoadAccess {
            final Thread thread = Thread.currentThread();
            boolean open = true;
            int checks;
            public void requireComplete(Object physical, UUID actor, UUID site, List<Ref> refs) {
                if (!open || Thread.currentThread() != thread || resource != physical || !courier.equals(actor)
                        || !station.equals(site) || !requests.equals(refs) || !prior.equals(current.get()))
                    throw unavailable();
                checks++;
            }
        }
        var gate = new Gate();
        try {
            var rows = orders.assignedSlots(gate, courier, station, requests);
            if (gate.checks < 2 || rows == null || rows.size() != prior.size()) throw unavailable();
            gate.requireComplete(resource, courier, station, requests);
            var result = new HashMap<Work,Slot>();
            for (int i = 0; i < rows.size(); i++) {
                var row = rows.get(i);
                if (row == null || !requests.get(i).equals(row.request())) throw unavailable();
                result.put(prior.get(i), row.slot());
            }
            return Map.copyOf(result);
        } finally { gate.open = false; }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_SCHEDULE_UNAVAILABLE");
    }
}
