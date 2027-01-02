package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.CourierPickupReads;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands.Replacement;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Choice;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Operation;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import java.util.*;
import java.util.function.Supplier;
import java.util.function.BooleanSupplier;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** V89 immutable ASSIGN. Address is confined to one live detail response. */
public final class JdbcPickupTask implements CourierPickupReads {
    private final DataSource source;
    private final String environment;
    private final JdbcStationReceivingScope stations;
    private final PickupRequestReads orders;
    private final Supplier<Optional<String>> policy;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier handoverEnabled;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .disable(tools.jackson.databind.MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    public JdbcPickupTask(DataSource source, String environment, PickupRequestReads orders,
                          Supplier<Optional<String>> policy) {
        this(source, environment, orders, policy, () -> false);
    }

    public JdbcPickupTask(DataSource source, String environment, PickupRequestReads orders,
                          Supplier<Optional<String>> policy, BooleanSupplier handoverEnabled) {
        this(source, environment, new JdbcStationReceivingScope(source, environment, () -> false,
                () -> policy.get().filter(s -> !s.isBlank()).isPresent()), orders, policy, handoverEnabled);
    }

    JdbcPickupTask(DataSource source, String environment, JdbcStationReceivingScope stations,
                   PickupRequestReads orders, Supplier<Optional<String>> policy) {
        this(source, environment, stations, orders, policy, () -> false);
    }

    private JdbcPickupTask(DataSource source, String environment, JdbcStationReceivingScope stations,
                           PickupRequestReads orders, Supplier<Optional<String>> policy, BooleanSupplier handoverEnabled) {
        this.handoverEnabled = Objects.requireNonNull(handoverEnabled);
        this.source = source;
        this.environment = environment;
        this.stations = stations;
        this.orders = orders;
        this.policy = policy;
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    record Locator(UUID courier, UUID dispatcher, Ref assignment, Ref request, Ref station,
                   UUID shipment, String fingerprint, Replacement replacement) {
        Locator(UUID courier, UUID dispatcher, Ref assignment, Ref request, Ref station, UUID shipment, String fingerprint) {
            this(courier, dispatcher, assignment, request, station, shipment, fingerprint, null);
        }
        void require(UUID actor, Ref expected, Locator observed) {
            if (!courier.equals(actor) || !assignment.equals(expected) || !equals(observed)) throw new ScopeChanged();
        }
        void requireLoad(String environment, Snapshot locked) {
            if (!request.equals(locked.request()) || !station.equals(locked.station())
                    || !shipment.equals(locked.booking().shipmentId())) throw new ScopeChanged();
            var choice = new Choice(dispatcher, station.id(), courier, locked, replacement);
            if (assignment.version() != choice.version()) throw new ScopeChanged();
            if (!HexFormat.of().formatHex(JdbcPickupAssignments.fingerprint(environment, choice)).equals(fingerprint))
                throw new ScopeChanged();
        }
        @Override public String toString() { return "PickupLocator[redacted]"; }
    }

    private String version() {
        return policy.get().filter(value -> !value.isBlank()).orElseThrow(ScopeChanged::new);
    }

    /** Resolve only a routing locator owned by the current identity. No Orders read or disclosure here. */
    Locator locate(CourierAccess access, UUID id) {
        return locate(access, id, false);
    }

    /** Only command recovery can resolve an actor's historical locator. It never projects a task. */
    Locator locate(CourierAccess access, UUID id, boolean recovery) {
        if (id == null) throw new ScopeChanged();
        var holder = bound(access);
        var actor = access.accountId();
        var locator = find(actor, id, recovery);
        access.requireCurrent(holder);
        locator.require(access.accountId(), locator.assignment(), locator);
        return locator;
    }

    private ConnectionHolder bound(CourierAccess access) {
        version();
        if (access == null || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || holder.isRollbackOnly()) throw new ScopeChanged();
        access.requireCurrent(holder);
        return holder;
    }

    @Override public Page list(CourierAccess access, UUID after, int limit) {
        if (limit < 1 || limit > 50 || new UUID(0, 0).equals(after)) throw new IllegalArgumentException();
        var expected = version();
        var holder = bound(access);
        var actor = access.accountId();
        var sites = taskSites(actor);
        if (sites.isEmpty()) throw new ScopeChanged();
        // Locate sites only. The Station issuer owns admission, the Network locks and
        // the private grant check at commit, including when the page has no rows.
        for (var site : sites) {
            stations.pickupTask(access, site.id(), Operation.PICKUP_TASK_READ, (resource, account, scope) -> {
                if (resource != holder || !actor.equals(account)) throw new ScopeChanged();
                scope.require(Operation.PICKUP_TASK_READ, actor, site.id(), site.version());
                return null;
            });
        }
        if (!sites.equals(taskSites(actor))) throw new ScopeChanged();
        var window = candidates(actor, sites, after, limit);
        var page = project(window, after, limit, row -> summary(access, row));
        access.requireCurrent(holder);
        if (!actor.equals(access.accountId())) throw new ScopeChanged();
        Runnable verify = () -> {
            if (TransactionSynchronizationManager.getResource(source) != holder || holder.isRollbackOnly()
                    || !expected.equals(version()) || !sites.equals(taskSites(actor))
                    || !window.equals(candidates(actor, sites, after, limit))) throw new ScopeChanged();
        };
        verify.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw new ScopeChanged();
                verify.run();
            }
        });
        return page;
    }

    private record Cursor(UUID after, int limit) {}

    @Override public Handovers handovers(CourierAccess access, UUID site, HandoverState state, UUID after, int limit) {
        if (!handoverEnabled.getAsBoolean()) throw new IllegalStateException("PICKUP_HANDOVER_UNAVAILABLE");
        if (site == null || state == null || limit < 1 || limit > 50 || new UUID(0, 0).equals(after))
            throw new IllegalArgumentException();
        var holder = bound(access);
        var expected = version();
        // Same Identity then Network lock order as the V90 reader.
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(5279420865908921433)", (row, index) -> 0);
        access.requireCurrent(holder);
        return stations.pickupTask(access, site, Operation.PICKUP_TASK_READ, (resource, actor, scope) -> {
            if (resource != holder || !actor.equals(access.accountId())) throw new ScopeChanged();
            var station = taskSites(actor).stream().filter(s -> site.equals(s.id())).findFirst().orElseThrow(ScopeChanged::new);
            scope.require(Operation.PICKUP_TASK_READ, actor, site, station.version());
            var session = access.sessionId();
            long security = access.securityVersion();
            var input = JSON.writeValueAsString(new Cursor(after, limit));
            // Only immutable admission facts survive the callback. V90 rechecks the
            // native session and both Station permissions on every invocation.
            Supplier<Handovers> read = () -> {
                if (TransactionSynchronizationManager.getResource(source) != holder || holder.isRollbackOnly()
                        || !handoverEnabled.getAsBoolean() || !expected.equals(version())) throw new ScopeChanged();
                try {
                    var raw = jdbc.queryForObject("SELECT dispatch.pickup_receiving_read(?,?,?,?,?,?,?::jsonb)::text",
                            String.class, actor, session, security, environment, site, "COURIER_" + state.name(), input);
                    var page = JSON.readValue(raw, Handovers.class);
                    page.verify(site, state, after, limit);
                    return page;
                } catch (RuntimeException failure) {
                    if (failure instanceof org.springframework.dao.DataAccessException db
                            && db.getMostSpecificCause() instanceof java.sql.SQLException sql
                            && "42501".equals(sql.getSQLState())) throw new ScopeChanged();
                    throw new IllegalStateException("PICKUP_HANDOVER_UNAVAILABLE");
                }
            };
            var page = read.get();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly || !page.equals(read.get())) throw new ScopeChanged();
                }
            });
            return page;
        });
    }

    private List<Ref> taskSites(UUID actor) {
        return jdbc.query("""
                WITH t AS MATERIALIZED (SELECT clock_timestamp() AS at_time)
                SELECT s.id, v.version FROM t CROSS JOIN dispatch.carrier_site s
                  JOIN dispatch.carrier_site_version v ON v.site_id=s.id
                  JOIN dispatch.operational_site_assignment g ON g.site_id=s.id
                 WHERE s.type='STATION' AND v.environment=? AND v.state='ACTIVE'
                   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                                   WHERE x.site_id=s.id AND x.effective_from<=t.at_time)
                   AND (v.effective_to IS NULL OR t.at_time<v.effective_to)
                   AND 'SITE_READ'=ANY(v.capabilities)
                   AND g.account_id=? AND g.state='ACTIVE' AND g.effective_from<=t.at_time AND t.at_time<g.effective_to
                   AND g.permission IN ('SITE_READ','PICKUP_TASK_READ')
                 GROUP BY s.id,v.version HAVING count(DISTINCT g.permission)=2 ORDER BY s.id
                """, (r,n) -> new Ref(r.getObject(1, UUID.class), r.getLong(2)), environment, actor);
    }

    record Candidate(Ref assignment, Ref station) {}

    private List<Candidate> candidates(UUID actor, List<Ref> sites, UUID after, int limit) {
        var allowed = sites.stream().map(s -> s.id().toString()).collect(java.util.stream.Collectors.joining(",", "{", "}"));
        return jdbc.query("""
                SELECT a.assignment_id,a.assignment_version,a.station_id,a.station_version
                  FROM dispatch.pickup_assignment a
                 WHERE a.kind='ASSIGN' AND a.courier_id=? AND a.station_id=ANY(?::uuid[])
                   AND NOT EXISTS (SELECT FROM dispatch.pickup_assignment newer WHERE newer.request_id=a.request_id
                                   AND newer.request_revision=a.request_revision
                                   AND (newer.kind='CLOSE' OR newer.kind IN ('ASSIGN','REVOKE')
                                     AND newer.recorded_at>=a.recorded_at AND newer.assignment_version>a.assignment_version))
                   AND a.xmin<>pg_current_xact_id()::xid AND (?::uuid IS NULL OR a.assignment_id>?::uuid)
                   AND NOT EXISTS (SELECT FROM dispatch.pickup_attempt p WHERE p.assignment_id=a.assignment_id
                                    AND p.kind IN ('COLLECT','FAIL'))
                   AND NOT EXISTS (SELECT FROM dispatch.pilot_custody c WHERE c.shipment_id=a.shipment_id)
                 ORDER BY a.assignment_id LIMIT ?
                """, (r,n) -> new Candidate(new Ref(r.getObject(1, UUID.class), r.getLong(2)),
                        new Ref(r.getObject(3, UUID.class), r.getLong(4))), actor, allowed, after, after, limit + 1);
    }

    static Page project(List<Candidate> window, UUID after, int limit, java.util.function.Function<Candidate,Summary> resolve) {
        if (limit < 1 || limit > 50 || window.size() > limit + 1) throw new IllegalStateException("PICKUP_PAGE_INVALID");
        var rows = new ArrayList<Summary>();
        for (var row : window) {
            var item = resolve.apply(row);
            if (item == null || !row.assignment.equals(item.assignment()) || !row.station.id().equals(item.stationId()))
                throw new ScopeChanged();
            rows.add(item);
        }
        if (rows.size() > limit && rows.get(limit).assignment().id().toString()
                .compareTo(rows.get(limit - 1).assignment().id().toString()) <= 0)
            throw new IllegalStateException("PICKUP_PAGE_INVALID");
        var page = new Page(rows.subList(0, Math.min(limit, rows.size())),
                rows.size() > limit ? rows.get(limit - 1).assignment().id() : null);
        page.verify(after, limit);
        return page;
    }

    private Summary summary(CourierAccess access, Candidate row) {
        var locator = locate(access, row.assignment.id());
        if (!locator.station.equals(row.station) || !locator.assignment.equals(row.assignment)) throw new ScopeChanged();
        return stations.pickupTask(access, row.station.id(), Operation.PICKUP_TASK_READ, (resource, actor, scope) -> {
            var gate = new DetailGate(resource, access, actor, scope, locator);
            gate.check(resource);
            locator.require(actor, row.assignment, find(actor, row.assignment.id()));
            var result = orders.currentForCourierSummary(gate, locator.request, locator.assignment, locked -> {
                gate.check(resource);
                if (gate.projected || !locked.equals(gate.snapshot)) throw new ScopeChanged();
                gate.projected = true;
                return new Summary(row.assignment, row.station.id(), locked.slot(), locked.parcels().size());
            });
            gate.check(resource);
            if (result == null || !gate.projected) throw new ScopeChanged();
            return result;
        });
    }

    private Locator find(UUID actor, UUID id) {
        return find(actor, id, false);
    }

    private Locator find(UUID actor, UUID id, boolean recovery) {
        var rows = jdbc.query("""
                SELECT dispatcher_id,assignment_version,request_id,request_revision,station_id,station_version,
                       shipment_id,fingerprint
                  FROM dispatch.pickup_assignment a
                 WHERE assignment_id=? AND courier_id=? AND kind='ASSIGN' AND xmin<>pg_current_xact_id()::xid
                   AND (? OR NOT EXISTS (SELECT FROM dispatch.pickup_assignment newer WHERE newer.request_id=a.request_id
                                   AND newer.request_revision=a.request_revision
                                   AND (newer.kind='CLOSE' OR newer.kind IN ('ASSIGN','REVOKE')
                                     AND newer.recorded_at>=a.recorded_at AND newer.assignment_version>a.assignment_version)))
                """, (r,n) -> new Locator(actor, r.getObject(1, UUID.class), new Ref(id, r.getLong(2)),
                        new Ref(r.getObject(3, UUID.class), r.getLong(4)), new Ref(r.getObject(5, UUID.class), r.getLong(6)),
                        r.getObject(7, UUID.class), HexFormat.of().formatHex(r.getBytes(8))), id, actor, recovery);
        if (rows.isEmpty()) throw new NotFound();
        if (rows.size() != 1) throw new ScopeChanged();
        var row = rows.getFirst();
        if (row.assignment.version() == 1) return row;
        return new Locator(actor, row.dispatcher, row.assignment, row.request, row.station, row.shipment, row.fingerprint,
                JdbcPickupAssignments.replacement(jdbc, row.assignment));
    }

    @Override public Detail detail(CourierAccess access, UUID id) {
        var locator = locate(access, id);
        var op = Operation.PICKUP_TASK_READ;
        return stations.pickupTask(access, locator.station.id(), op, (resource, actor, scope) -> {
            var gate = new DetailGate(resource, access, actor, scope, locator);
            gate.check(resource);
            locator.require(actor, locator.assignment, find(actor, id));
            // Closed work is outside the OPEN detail resource. Check this only after
            // Station admission and never on the original-command recovery path.
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT FROM dispatch.pickup_attempt
                     WHERE assignment_id=? AND assignment_version=? AND shipment_id=? AND courier_id=?
                       AND kind IN ('COLLECT','FAIL') AND xmin<>pg_current_xact_id()::xid)
                    """, Boolean.class, id, locator.assignment.version(), locator.shipment, actor))) throw new NotFound();
            var response = orders.currentForCourierDetail(gate, locator.request, locator.assignment, gate::project);
            gate.check(resource);
            if (response == null || !gate.projected) throw new ScopeChanged();
            return response;
        });
    }

    private final class DetailGate implements CourierDetailAccess {
        final Object resource;
        final CourierAccess access;
        final UUID actor;
        final StationReceivingScope scope;
        final Locator locator;
        final String policyVersion = version();
        Snapshot snapshot;
        List<Parcel> parcels;
        boolean projected;

        DetailGate(Object resource, CourierAccess access, UUID actor, StationReceivingScope scope, Locator locator) {
            this.resource = resource;
            this.access = access;
            this.actor = actor;
            this.scope = scope;
            this.locator = locator;
        }

        void check(Object physical) {
            if (physical != resource || !policyVersion.equals(version())) throw new ScopeChanged();
            access.requireCurrent(resource);
            if (!actor.equals(access.accountId())) throw new ScopeChanged();
            scope.require(Operation.PICKUP_TASK_READ, actor, locator.station.id(), locator.station.version());
        }

        public void requireCurrent(Object physical, Purpose purpose, Ref request, UUID station) {
            if (purpose != Purpose.COURIER_DETAIL || !locator.request.equals(request)
                    || !locator.station.id().equals(station)) throw new ScopeChanged();
            check(physical);
        }

        public void requireOpenAssignment(Object physical, Ref assignment, Snapshot locked) {
            check(physical);
            locator.require(actor, assignment, locator);
            var current = open(locator, locked);
            if (snapshot == null) {
                snapshot = locked;
                parcels = current;
                retain(resource, policyVersion, locator, locked, current);
            } else if (!snapshot.equals(locked) || !parcels.equals(current)) throw new ScopeChanged();
            check(physical);
        }

        Detail project(Snapshot locked, PickupAddress address) {
            check(resource);
            if (projected || snapshot == null || !snapshot.equals(locked)) throw new ScopeChanged();
            projected = true;
            return new Detail(locator.assignment, locator.station.id(), locator.shipment, locked.slot(), parcels, address);
        }
    }

    private void retain(Object resource, String expected, Locator locator, Snapshot locked, List<Parcel> parcels) {
        // No public Access, detail response or address is retained by this private commit check.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly || TransactionSynchronizationManager.getResource(source) != resource
                        || !expected.equals(version()) || !locator.equals(find(locator.courier, locator.assignment.id()))
                        || !parcels.equals(open(locator, locked))) throw new ScopeChanged();
            }
        });
    }

    private List<Parcel> open(Locator locator, Snapshot locked) {
        locator.requireLoad(environment, locked);
        var rows = jdbc.query("""
                SELECT i.parcel_id,s.scan_id
                  FROM dispatch.pickup_assignment_item i
                  LEFT JOIN dispatch.pickup_attempt_item s ON s.assignment_id=i.entry_id
                   AND s.parcel_id=i.parcel_id AND s.shipment_id=i.shipment_id AND s.proof_id IS NULL
                 WHERE i.entry_id=? AND i.shipment_id=?
                   AND NOT EXISTS (SELECT FROM dispatch.pickup_attempt a WHERE a.assignment_id=i.entry_id
                                    AND (a.kind<>'SCAN' OR a.xmin=pg_current_xact_id()::xid))
                   AND NOT EXISTS (SELECT FROM dispatch.pilot_custody c WHERE c.shipment_id=i.shipment_id)
                """, (r,n) -> new Parcel(r.getObject(1, UUID.class), r.getObject(2, UUID.class)),
                locator.assignment.id(), locator.shipment);
        return exact(locked, rows);
    }

    static List<Parcel> exact(Snapshot locked, List<Parcel> rows) {
        if (rows.size() != locked.parcels().size()) throw new ScopeChanged();
        var sorted = rows.stream().sorted(Comparator.comparing(Parcel::parcelId)).toList();
        var scans = new HashSet<UUID>();
        for (int i = 0; i < sorted.size(); i++) {
            var item = sorted.get(i);
            if (!locked.parcels().get(i).parcelId().equals(item.parcelId())
                    || item.scanId() != null && !scans.add(item.scanId())) throw new ScopeChanged();
        }
        return sorted;
    }
}
