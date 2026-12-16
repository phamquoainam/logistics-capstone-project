package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.PickupCourierSchedule.Work;
import com.elogistic.backend.dispatch.api.PickupTeamReads;
import com.elogistic.backend.dispatch.internal.domain.PickupTeamRoster;
import com.elogistic.backend.dispatch.internal.domain.PickupTeamRoster.Shift;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** BC-244. Reads only current committed assignments. No Courier impersonation or private Orders fields. */
public final class JdbcPickupTeamReads implements PickupTeamReads {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final Supplier<PickupTeamRoster> roster;
    private final PickupTeamAuthority authority;
    private final PickupRequestReads orders;

    public JdbcPickupTeamReads(DataSource source, String environment, Supplier<PickupTeamRoster> roster,
                               PickupTeamAuthority authority, PickupRequestReads orders) {
        if (!"TEST".equals(environment) && !"LOCAL".equals(environment)) throw unavailable();
        this.source = Objects.requireNonNull(source);
        this.environment = environment;
        this.roster = Objects.requireNonNull(roster);
        this.authority = Objects.requireNonNull(authority);
        this.orders = Objects.requireNonNull(orders);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    public static PickupTeamRoster parse(String input, String environment) {
        try {
            var value = PickupReceivingHistory.JSON.readValue(input, PickupTeamRoster.class);
            if (value == null || !value.environment().equals(environment)) throw unavailable();
            return value;
        } catch (RuntimeException malformed) { throw unavailable(); }
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("PICKUP_TEAM_UNAVAILABLE"); }

    private ConnectionHolder joined() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || holder.isRollbackOnly()) throw new ScopeChanged();
        try {
            var connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.isReadOnly()
                    || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED) throw unavailable();
        } catch (SQLException failure) { throw unavailable(); }
        return holder;
    }

    private Instant now() {
        var stamp = jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class);
        if (stamp == null) throw unavailable();
        return stamp.toInstant();
    }

    @Override public Workload current(CourierAccess leader, UUID stationId) {
        var holder = joined();
        var connection = holder.getConnection();
        leader.requireCurrent(holder);
        var actor = leader.accountId();
        var original = roster.get();
        if (original == null || !environment.equals(original.environment())) throw unavailable();
        var shift = original.select(actor, stationId, now());
        var supplied = authority.requireMembers(leader, holder, shift.station(), shift.members());
        if (supplied == null || supplied.values().stream().anyMatch(Objects::isNull)) throw unavailable();
        var names = Map.copyOf(supplied);
        if (!names.keySet().equals(Set.copyOf(shift.members()))) throw new ScopeChanged();
        leader.requireCurrent(holder);
        Runnable current = () -> {
            if (joined() != holder || holder.getConnection() != connection || !original.equals(roster.get())
                    || !shift.active(now())) throw new ScopeChanged();
        };
        current.run();
        // Same global order as reassignment. Never take Orders request locks while holding capacity.
        for (var member : shift.members()) PickupJdbc.lock(jdbc, JdbcPickupCourierSchedule.courierKey(member));
        var windows = new HashMap<UUID, Map<Work, Slot>>();
        for (var member : shift.members()) {
            var assigned = JdbcPickupCourierSchedule.assigned(jdbc, member, stationId, true);
            windows.put(member, JdbcPickupCourierSchedule.verifiedSlots(orders, holder, member, stationId, assigned, () -> {
                leader.requireCurrent(holder);
                current.run();
                return JdbcPickupCourierSchedule.assigned(jdbc, member, stationId, true);
            }));
        }
        // COLLECT/FAIL can close a task without taking a capacity lock.
        var before = open(shift);
        PickupJdbc.lockParcels(jdbc, before.stream().map(Row::parcel).distinct().toList());
        var locked = open(shift);
        if (!before.equals(locked)) throw new ScopeChanged();
        var result = project(shift, now(), names, windows, locked);
        leader.requireCurrent(holder);
        if (!actor.equals(leader.accountId())) throw new ScopeChanged();
        current.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw new ScopeChanged();
                current.run();
                if (!locked.equals(open(shift))) throw new ScopeChanged();
                for (var member : shift.members()) {
                    var assigned = JdbcPickupCourierSchedule.assigned(jdbc, member, stationId, true);
                    if (!Set.copyOf(assigned).equals(windows.get(member).keySet())) throw new ScopeChanged();
                }
                current.run();
            }
        });
        return result;
    }

    record Row(UUID member, Work work, UUID assignment, UUID parcel, boolean exact) {
        @Override public String toString() { return "PickupTeamRow[redacted]"; }
    }

    private List<Row> open(Shift shift) {
        var ids = shift.members().stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(",", "{", "}"));
        return jdbc.query("""
                SELECT a.courier_id,a.request_id,a.request_revision,a.station_id,a.station_version,
                       a.assignment_id,i.parcel_id,
                       b.entry_id IS NOT NULL AND bi.parcel_id IS NOT NULL
                       AND NOT EXISTS (SELECT FROM dispatch.pickup_attempt p WHERE p.assignment_id=a.assignment_id
                                       AND p.xmin=pg_current_xact_id()::xid)
                       AND a.xmin<>pg_current_xact_id()::xid AND i.xmin<>pg_current_xact_id()::xid
                       AND NOT EXISTS (SELECT FROM dispatch.pickup_assignment_item x WHERE x.entry_id=b.entry_id
                           AND NOT EXISTS (SELECT FROM dispatch.pickup_assignment_item y WHERE y.entry_id=a.entry_id
                               AND y.parcel_id=x.parcel_id AND y.shipment_id=x.shipment_id))
                  FROM dispatch.pickup_assignment a
                  LEFT JOIN dispatch.pickup_assignment_item i ON i.entry_id=a.entry_id AND i.shipment_id=a.shipment_id
                  LEFT JOIN dispatch.pickup_assignment b ON b.kind='BOOK' AND b.request_id=a.request_id
                       AND b.shipment_id=a.shipment_id
                  LEFT JOIN dispatch.pickup_assignment_item bi ON bi.entry_id=b.entry_id AND bi.parcel_id=i.parcel_id
                       AND bi.shipment_id=a.shipment_id
                 WHERE a.kind='ASSIGN' AND a.station_id=? AND a.courier_id=ANY(?::uuid[])
                   AND NOT EXISTS (SELECT FROM dispatch.pickup_assignment newer WHERE newer.request_id=a.request_id
                                   AND newer.kind='ASSIGN' AND newer.assignment_version>a.assignment_version)
                   AND NOT EXISTS (SELECT FROM dispatch.pickup_attempt p WHERE p.assignment_id=a.assignment_id
                                   AND p.kind IN ('COLLECT','FAIL') AND p.xmin<>pg_current_xact_id()::xid)
                   AND NOT EXISTS (SELECT FROM dispatch.pilot_custody c WHERE c.shipment_id=a.shipment_id)
                 ORDER BY a.courier_id,a.assignment_id,i.parcel_id
                """, (r,n) -> {
                    if (!r.getBoolean(8)) throw unavailable();
                    return new Row(r.getObject(1,UUID.class), new Work(new Ref(r.getObject(2,UUID.class),r.getLong(3)),
                            new Ref(r.getObject(4,UUID.class),r.getLong(5))),r.getObject(6,UUID.class),
                            r.getObject(7,UUID.class),true);
                }, shift.station().id(), ids);
    }

    static Workload project(Shift shift, Instant asOf, Map<UUID,String> names,
                            Map<UUID,Map<Work,Slot>> windows, List<Row> rows) {
        var ids = Set.copyOf(shift.members());
        if (!shift.active(asOf) || !names.keySet().equals(ids) || !windows.keySet().equals(ids)) throw new ScopeChanged();
        var active = new LinkedHashMap<UUID,Row>();
        var counts = new HashMap<UUID,Integer>();
        var seen = new HashSet<UUID>();
        var byRequest = new HashMap<UUID,UUID>();
        var tasks = new HashMap<UUID,List<Task>>();
        for (var row : rows) {
            if (!row.exact() || !ids.contains(row.member()) || row.assignment() == null || row.parcel() == null
                    || !seen.add(row.parcel())) throw unavailable();
            var first = active.computeIfAbsent(row.assignment(), id -> row);
            var owner = byRequest.computeIfAbsent(row.work().request().id(), id -> row.assignment());
            if (!first.member().equals(row.member()) || !first.work().equals(row.work())
                    || !owner.equals(row.assignment())) throw unavailable();
            counts.merge(row.assignment(), 1, Math::addExact);
        }
        for (var row : active.values()) {
            var slot = windows.get(row.member()).get(row.work());
            if (slot == null || !row.work().station().id().equals(shift.station().id())) throw unavailable();
            if (!shift.covers(slot)) continue;
            if (!row.work().station().equals(shift.station())) throw new ScopeChanged();
            tasks.computeIfAbsent(row.member(), id -> new ArrayList<>()).add(new Task(row.assignment(),
                    slot.start(), slot.end(), slot.zone().getId(), counts.get(row.assignment())));
        }
        var members = shift.members().stream().map(id -> new Member(names.get(id), tasks.getOrDefault(id,List.of())
                .stream().sorted(Comparator.comparing(Task::end).thenComparing(Task::assignmentId)).toList())).toList();
        return new Workload(shift.teamCode(), asOf, members);
    }
}
