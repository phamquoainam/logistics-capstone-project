package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.DeserializationFeature;
import static com.elogistic.backend.dispatch.api.DeliveryAssignments.Code.*;

/** Append-only assignment versions and source observations on the native transaction. */
public final class JdbcDeliveryAssignments implements DeliveryAssignments {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonMapper CANDIDATE_JSON = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
            DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
            DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).build();
    private static final String READ = "DELIVERY_ASSIGNMENT_READ";
    private static final String WRITE = "DELIVERY_ASSIGNMENT_WRITE";
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final BooleanSupplier enabled;

    private record Physical(ConnectionHolder holder, Connection connection, Thread thread) {}
    private record Catalog(UUID reference, long revision) {}
    private record Grant(UUID id, UUID siteId, String permission, long version,
                         Instant from, Instant until, long siteVersion) {}
    private record Header(UUID id, long version, UUID site, UUID courier, State state,
                          Operation operation, UUID actor, UUID key, UUID receipt,
                          String digest, Instant recordedAt, Instant firstCreatedAt) {}
    private record Observation(long revision, UUID sourceReference, UUID bookingKey,
                               String state, UUID assignment, Long assignmentVersion) {}

    public JdbcDeliveryAssignments(DataSource source, String environment, BooleanSupplier enabled) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(5);
        this.environment = environment;
        this.enabled = Objects.requireNonNull(enabled);
    }

    private static Failure fail(Code code) { return new Failure(code); }
    private static void id(UUID value) {
        if (value == null || value.equals(new UUID(0, 0))) throw fail(VALIDATION_FAILED);
    }

    private Physical physical() {
        if (!enabled.getAsBoolean()) throw fail(ASSIGNMENT_UNAVAILABLE);
        if (!TransactionSynchronizationManager.isActualTransactionActive()
            || !TransactionSynchronizationManager.isSynchronizationActive()
            || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)) {
            throw fail(ASSIGNMENT_UNAVAILABLE);
        }
        try {
            var connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.isReadOnly()
                || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED) {
                throw fail(ASSIGNMENT_UNAVAILABLE);
            }
            return new Physical(holder, connection, Thread.currentThread());
        } catch (SQLException failure) { throw fail(ASSIGNMENT_UNAVAILABLE); }
    }

    private void same(Physical captured) {
        var current = physical();
        if (current.holder() != captured.holder() || current.connection() != captured.connection()
            || current.thread() != captured.thread()) throw fail(AUTHORITY_REQUIRED);
    }

    private void lock(String key, boolean shared) {
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock" + (shared ? "_shared" : "")
            + "(pg_catalog.hashtextextended(?,0))", (row, index) -> 0, key);
    }

    private void siteLock(UUID site, boolean shared) {
        lock("dispatch.delivery_assignment_site/v1:" + environment + ":" + site, shared);
    }

    private void assignmentLock(UUID assignment, boolean shared) {
        lock("dispatch.delivery_assignment/v1:" + assignment, shared);
    }

    private List<Grant> grants(UUID account, UUID site, String permission) {
        return jdbc.query("""
            SELECT a.id,a.site_id,a.permission,a.version,a.effective_from,a.effective_to,v.version AS site_version
            FROM dispatch.operational_site_assignment a
            JOIN dispatch.carrier_site s ON s.id=a.site_id
            JOIN dispatch.carrier_site_version v ON v.site_id=s.id
            WHERE a.account_id=? AND a.permission IN ('SITE_READ',?) AND a.state='ACTIVE'
              AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()
              AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                  WHERE x.site_id=s.id AND x.effective_from<=clock_timestamp())
              AND v.state='ACTIVE' AND v.environment=? AND 'SITE_READ'=ANY(v.capabilities)
              AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
              AND (v.effective_to IS NULL OR v.effective_to>clock_timestamp())
            """ + (site == null ? "" : " AND a.site_id=?") + " ORDER BY a.site_id,a.permission,a.id",
            (row, index) -> new Grant(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
                row.getString(3), row.getLong(4), row.getTimestamp(5).toInstant(),
                row.getTimestamp(6).toInstant(), row.getLong(7)),
            site == null ? new Object[]{account, permission, environment} : new Object[]{account, permission, environment, site});
    }

    private Catalog catalog() {
        var rows = jdbc.query("SELECT reference,revision FROM dispatch.delivery_assignment_source WHERE environment=?"
            + " AND schema_version='DELIVERY_ASSIGNMENT_SOURCE_1' AND policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND policy_version='1'",
            (row,index) -> new Catalog(row.getObject(1,UUID.class),row.getLong(2)),environment);
        if (rows.size()!=1 || rows.getFirst().reference()==null || rows.getFirst().revision()!=1) throw fail(ASSIGNMENT_UNAVAILABLE);
        jdbc.query("SELECT id,version,site_id,courier_id,environment,state,courier_truth FROM dispatch.delivery_assignment WHERE FALSE",(row,index)->0);
        jdbc.query("SELECT assignment_id,assignment_version,parcel_id,shipment_id,custody_version,physical_source FROM dispatch.delivery_assignment_item WHERE FALSE",(row,index)->0);
        jdbc.query("SELECT parcel_id,shipment_id,revision,source_reference,assignment_id,assignment_version,observation FROM dispatch.delivery_assignment_revision WHERE FALSE",(row,index)->0);
        return rows.getFirst();
    }

    private static List<UUID> permittedSites(List<Grant> grants, String permission) {
        var sites = new TreeSet<UUID>(Comparator.comparing(UUID::toString));
        for (var grant : grants) {
            if (grant.permission().equals(permission) && grants.stream().anyMatch(other ->
                other.siteId().equals(grant.siteId()) && other.permission().equals("SITE_READ"))) {
                sites.add(grant.siteId());
            }
        }
        return List.copyOf(sites);
    }

    private final class Scope {
        final CourierSites.Access access;
        final Physical physical;
        final UUID account;
        final UUID site;
        final String permission;
        final List<Grant> captured;
        final Catalog sourceCatalog;
        boolean stable;

        Scope(CourierSites.Access access, UUID site, String permission) {
            this.access = Objects.requireNonNull(access);
            this.physical = physical();
            access.requireCurrent(physical.holder());
            this.account = access.accountId();
            id(account);
            this.site = site;
            this.permission = permission;
            this.sourceCatalog = catalog();
            this.captured = grants(account, site, permission);
            if (permittedSites(captured, permission).isEmpty()) throw fail(AUTHORITY_REQUIRED);
        }

        void current() {
            privateCurrent();
            access.requireCurrent(physical.holder());
        }

        void privateCurrent() {
            same(physical);
            if (!sourceCatalog.equals(catalog())) throw fail(ASSIGNMENT_UNAVAILABLE);
            if (!captured.equals(grants(account, site, permission))) throw fail(AUTHORITY_REQUIRED);
        }

        void stabilize() {
            if (!stable) {
                // Retain the native Identity population prefix before the registry.
                jdbc.query("SELECT pg_advisory_xact_lock(5279420865908921433)", row -> {});
                jdbc.query("SELECT pg_advisory_xact_lock_shared(730021,1)", row -> {});
                current();
                stable = true;
                retain(this::privateCurrent);
            }
        }
    }

    private void retain(Runnable check) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw fail(AUTHORITY_REQUIRED);
                check.run();
            }
        });
    }

    private static Header header(ResultSet row, int index) throws SQLException {
        return new Header(row.getObject("id", UUID.class), row.getLong("version"),
            row.getObject("site_id", UUID.class), row.getObject("courier_id", UUID.class),
            State.valueOf(row.getString("state")), Operation.valueOf(row.getString("operation")),
            row.getObject("actor_id", UUID.class), row.getObject("operation_key", UUID.class),
            row.getObject("receipt_id", UUID.class), row.getString("digest"),
            row.getTimestamp("created_at").toInstant(), row.getTimestamp("first_created_at").toInstant());
    }

    private static final String HEADER = "SELECT h.*,encode(h.payload_digest,'hex') AS digest,"
        + "(SELECT min(original.created_at) FROM dispatch.delivery_assignment original WHERE original.id=h.id) AS first_created_at"
        + " FROM dispatch.delivery_assignment h";

    private Header latest(UUID assignment) {
        return jdbc.query(HEADER + " WHERE h.id=? AND h.environment=? ORDER BY h.version DESC LIMIT 1",
            JdbcDeliveryAssignments::header, assignment, environment).stream().findFirst()
            .orElseThrow(() -> fail(RESOURCE_NOT_FOUND));
    }

    private List<Item> items(UUID assignment, long version) {
        return jdbc.query("SELECT parcel_id,shipment_id,custody_version FROM dispatch.delivery_assignment_item"
            + " WHERE assignment_id=? AND assignment_version=? ORDER BY parcel_id",
            (row, index) -> new Item(new StationParcelReads.Binding(row.getObject(1, UUID.class),
                row.getObject(2, UUID.class)), row.getLong(3)), assignment, version);
    }

    private Assignment snapshot(Header header) {
        return new Assignment(header.id(), header.site(), header.courier(), header.version(), header.state(),
            items(header.id(), header.version()), header.firstCreatedAt(), header.recordedAt());
    }

    private static Receipt receipt(Header header, boolean replayed) {
        return new Receipt(header.receipt(), header.id(), header.key(), header.operation(),
            header.version(), header.recordedAt(), replayed);
    }

    private static List<Item> canonical(List<Item> supplied) {
        return supplied.stream().sorted(Comparator.comparing(item -> item.binding().parcelId().toString())).toList();
    }

    private String digest(UUID actor, UUID site, Command command) {
        var values = new LinkedHashMap<String, Object>();
        values.put("environment", environment);
        values.put("actor", actor);
        values.put("site", site);
        values.put("operation", command.operation());
        switch (command) {
            case Create create -> {
                values.put("courier", create.courierId());
                values.put("items", canonical(create.items()));
            }
            case Reassign change -> {
                values.put("assignment", change.assignmentId());
                values.put("expectedVersion", change.expectedVersion());
                values.put("courier", change.courierId());
            }
            case Revoke revoke -> {
                values.put("assignment", revoke.assignmentId());
                values.put("expectedVersion", revoke.expectedVersion());
            }
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(JSON.writeValueAsString(values).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    @Override
    public <T> T command(OpsAccess access, UUID site, UUID key, Command command, Function<Pending, T> work) {
        id(site);
        id(key);
        Objects.requireNonNull(command);
        Objects.requireNonNull(work);
        try {
            var scope = new Scope(access, site, WRITE);
            lock("dispatch.delivery_assignment_command/v1:" + environment + ":" + scope.account + ":" + site + ":" + key, false);
            String digest = digest(scope.account, site, command);
            var previousReceipt = jdbc.query(HEADER + " WHERE h.environment=? AND h.actor_id=? AND h.site_id=? AND h.operation_key=?",
                JdbcDeliveryAssignments::header, environment, scope.account, site, key).stream().findFirst();
            if (previousReceipt.isPresent() && !previousReceipt.get().digest().equals(digest)) throw fail(IDEMPOTENCY_CONFLICT);
            Header previous = switch (command) {
                case Create ignored -> null;
                case Reassign change -> latest(change.assignmentId());
                case Revoke revoke -> latest(revoke.assignmentId());
            };
            if (previous != null && !site.equals(previous.site())) throw fail(RESOURCE_NOT_FOUND);
            var selected = command instanceof Create create ? canonical(create.items()) : items(previous.id(), previous.version());
            UUID courier = switch (command) {
                case Create create -> create.courierId();
                case Reassign change -> change.courierId();
                case Revoke ignored -> previous.courier();
            };
            boolean[] live = {true};
            boolean[] completed = {false};
            var pending = new Pending() {
                public void requireCurrent(Object resource) {
                    if (!live[0] || resource != scope.physical.holder()) throw fail(AUTHORITY_REQUIRED);
                    scope.current();
                }
                public UUID siteId() { requireCurrent(scope.physical.holder()); return site; }
                public UUID courierId() { requireCurrent(scope.physical.holder()); return courier; }
                public List<Item> items() { requireCurrent(scope.physical.holder()); return selected; }
                public void stabilize() { requireCurrent(scope.physical.holder()); scope.stabilize(); }
                public Optional<Result> replay() {
                    requireCurrent(scope.physical.holder());
                    if (previousReceipt.isEmpty()) return Optional.empty();
                    stabilize();
                    Header original = previousReceipt.get();
                    Assignment current = readLocked(scope, original.id(), false);
                    completed[0] = true;
                    return Optional.of(new Result(current, receipt(original, true)));
                }
                public Result commit(Eligibility eligibility) {
                    requireCurrent(scope.physical.holder());
                    if (!scope.stable || completed[0] || previousReceipt.isPresent()) throw fail(STATE_CONFLICT);
                    Objects.requireNonNull(eligibility).requireCurrent(scope.physical.holder());
                    selected.forEach(eligibility::requireItem);
                    var result = persist(scope, access, site, key, command, previous, courier, selected, digest);
                    eligibility.requireCurrent(scope.physical.holder());
                    completed[0] = true;
                    return result;
                }
            };
            try {
                T result = work.apply(pending);
                pending.requireCurrent(scope.physical.holder());
                if (!completed[0]) throw fail(STATE_CONFLICT);
                return result;
            } finally { live[0] = false; }
        } catch (DataAccessException failure) { throw translate(failure); }
    }

    private Observation observation(Item item) {
        return jdbc.query("SELECT revision,source_reference,booking_operation_key,observation,assignment_id,assignment_version"
            + " FROM dispatch.delivery_assignment_revision WHERE parcel_id=? AND shipment_id=? ORDER BY revision DESC LIMIT 1",
            (row, index) -> new Observation(row.getLong(1), row.getObject(2, UUID.class), row.getObject(3, UUID.class),
                row.getString(4), row.getObject(5, UUID.class), row.getObject(6, Long.class)),
            item.binding().parcelId(), item.binding().shipmentId()).stream().findFirst()
            .orElseThrow(() -> fail(ASSIGNMENT_UNAVAILABLE));
    }

    private Result persist(Scope scope, OpsAccess access, UUID site, UUID key, Command command,
                            Header previous, UUID courier, List<Item> selected, String digest) {
        scope.current();
        UUID assignment = previous == null ? UUID.randomUUID() : previous.id();
        siteLock(site, false);
        assignmentLock(assignment, false);
        for (var item : selected) {
            lock("dispatch.delivery_assignment_revision/v1:" + item.binding().parcelId(), false);
        }
        scope.current();
        if (previous != null) {
            Header current = latest(assignment);
            long expected = command instanceof Reassign change ? change.expectedVersion() : ((Revoke) command).expectedVersion();
            if (current.version() != expected || !current.equals(previous)) throw fail(PRECONDITION_STALE);
            if (current.state() != State.ASSIGNED || command instanceof Reassign && current.courier().equals(courier)) throw fail(STATE_CONFLICT);
        }
        var courierGrants = command.operation() == Operation.REVOKE ? List.<Grant>of() : grants(courier, site, READ);
        if (command.operation() != Operation.REVOKE && !permittedSites(courierGrants, READ).contains(site)) {
            throw fail(AUTHORITY_REQUIRED);
        }
        UUID catalog = jdbc.query("SELECT reference FROM dispatch.delivery_assignment_source WHERE environment=?"
            + " AND schema_version='DELIVERY_ASSIGNMENT_SOURCE_1' AND policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND policy_version='1'",
            (row, index) -> row.getObject(1, UUID.class), environment).stream().findFirst()
            .orElseThrow(() -> fail(ASSIGNMENT_UNAVAILABLE));
        var observations = selected.stream().map(this::observation).toList();
        for (var observation : observations) {
            if (!catalog.equals(observation.sourceReference())) throw fail(ASSIGNMENT_UNAVAILABLE);
            if (previous == null && !"NONE".equals(observation.state())) throw fail(STATE_CONFLICT);
            if (previous != null && (!"ACTIVE".equals(observation.state())
                || !assignment.equals(observation.assignment()) || !Objects.equals(previous.version(), observation.assignmentVersion()))) {
                throw fail(STATE_CONFLICT);
            }
        }
        long version = previous == null ? 1 : previous.version() + 1;
        UUID receipt = UUID.randomUUID();
        Instant stamp = Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class)).toInstant();
        State state = command.operation() == Operation.REVOKE ? State.REVOKED : State.ASSIGNED;
        jdbc.update("INSERT INTO dispatch.delivery_assignment(id,version,site_id,courier_id,environment,state,operation,actor_id,session_id,security_version,operation_key,receipt_id,payload_digest,created_at)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)", assignment, version, site, courier, environment, state.name(), command.operation().name(),
            scope.account, access.sessionId(), access.securityVersion(), key, receipt, HexFormat.of().parseHex(digest), Timestamp.from(stamp));
        for (int index = 0; index < selected.size(); index++) {
            var item = selected.get(index);
            var observation = observations.get(index);
            jdbc.update("INSERT INTO dispatch.delivery_assignment_item(assignment_id,assignment_version,parcel_id,shipment_id,custody_version) VALUES (?,?,?,?,?)",
                assignment, version, item.binding().parcelId(), item.binding().shipmentId(), item.custodyVersion());
            jdbc.update("INSERT INTO dispatch.delivery_assignment_revision(parcel_id,shipment_id,revision,source_reference,booking_operation_key,observation,created_at,assignment_id,assignment_version)"
                + " VALUES (?,?,?,?,?,?,?,?,?)", item.binding().parcelId(), item.binding().shipmentId(), observation.revision() + 1,
                observation.sourceReference(), observation.bookingKey(), state == State.ASSIGNED ? "ACTIVE" : "NONE", Timestamp.from(stamp), assignment, version);
        }
        Header written = latest(assignment);
        Assignment result = snapshot(written);
        retain(() -> {
            scope.privateCurrent();
            if (command.operation() != Operation.REVOKE && !courierGrants.equals(grants(courier, site, READ))) {
                throw fail(AUTHORITY_REQUIRED);
            }
            if (!written.equals(latest(assignment)) || !result.equals(snapshot(written))) throw fail(STATE_CONFLICT);
        });
        return new Result(result, receipt(written, false));
    }

    private Assignment readLocked(Scope scope, UUID assignment, boolean ownCourier) {
        Header located = latest(assignment);
        if (scope.site != null && !scope.site.equals(located.site())) throw fail(RESOURCE_NOT_FOUND);
        if (ownCourier && (!scope.account.equals(located.courier()) || located.state() != State.ASSIGNED)) throw fail(RESOURCE_NOT_FOUND);
        siteLock(located.site(), true);
        assignmentLock(assignment, true);
        Header captured = latest(assignment);
        if (!located.equals(captured)) throw fail(PRECONDITION_STALE);
        Assignment result = snapshot(captured);
        retain(() -> {
            scope.privateCurrent();
            if (!captured.equals(latest(assignment)) || !result.equals(snapshot(captured))) throw fail(PRECONDITION_STALE);
        });
        return result;
    }

    private <T> T project(Scope scope, UUID assignment, boolean ownCourier, Function<View, T> work) {
        scope.stabilize();
        Assignment captured = readLocked(scope, assignment, ownCourier);
        var members = Set.copyOf(captured.items().stream().map(Item::binding).toList());
        boolean[] live = {true};
        var view = new View() {
            public void requireCurrent(Object resource) {
                if (!live[0] || resource != scope.physical.holder()) throw fail(AUTHORITY_REQUIRED);
                scope.current();
                if (!captured.equals(snapshot(latest(assignment)))) throw fail(PRECONDITION_STALE);
            }
            public Assignment assignment() { requireCurrent(scope.physical.holder()); return captured; }
            public void requireAssigned(StationParcelReads.Binding binding) {
                if (!live[0]) throw fail(AUTHORITY_REQUIRED);
                same(scope.physical);
                scope.access.requireCurrent(scope.physical.holder());
                // Full source checks surround every projection/batch and remain
                // private through commit under held assignment locks. Avoid
                // re-reading the entire canonical set once for every label.
                if (captured.state() != State.ASSIGNED || !members.contains(binding)) {
                    throw fail(RESOURCE_NOT_FOUND);
                }
            }
        };
        try {
            T result = work.apply(view);
            view.requireCurrent(scope.physical.holder());
            return result;
        } finally { live[0] = false; }
    }

    @Override public <T> T detail(OpsAccess access, UUID site, UUID assignment, Function<View, T> work) {
        id(site); id(assignment);
        try { return project(new Scope(access, site, READ), assignment, false, work); }
        catch (DataAccessException failure) { throw translate(failure); }
    }

    @Override public <T> T courierDetail(CourierAccess access, UUID assignment, Function<View, T> work) {
        id(assignment);
        try {
            Physical physical = physical();
            access.requireCurrent(physical.holder());
            id(access.accountId());
            Header located = latest(assignment);
            if (!access.accountId().equals(located.courier()) || located.state() != State.ASSIGNED) throw fail(RESOURCE_NOT_FOUND);
            return project(new Scope(access, located.site(), READ), assignment, true, work);
        } catch (DataAccessException failure) { throw translate(failure); }
    }

    private Page page(Scope scope, UUID after, int limit, boolean ownCourier) {
        if (after != null) id(after);
        if (limit < 1 || limit > 50) throw fail(VALIDATION_FAILED);
        scope.stabilize();
        var sites = permittedSites(scope.captured, READ);
        sites.forEach(site -> siteLock(site, true));
        var arguments = new ArrayList<Object>();
        arguments.add(environment);
        String sql = "SELECT a.id,a.site_id,a.courier_id,a.version,a.state,a.created_at,"
            + "(SELECT count(*) FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version) AS parcel_count"
            + " FROM (SELECT DISTINCT ON(id) * FROM dispatch.delivery_assignment WHERE environment=? ORDER BY id,version DESC) a WHERE ";
        if (ownCourier) {
            sql += "a.courier_id=? AND a.state='ASSIGNED' AND ";
            arguments.add(scope.account);
        }
        sql += "a.site_id IN (" + String.join(",", Collections.nCopies(sites.size(), "?")) + ")";
        arguments.addAll(sites);
        if (after != null) { sql += " AND a.id>?"; arguments.add(after); }
        sql += " ORDER BY a.id LIMIT ?";
        arguments.add(limit + 1);
        var rows = jdbc.query(sql, (row, index) -> new Summary(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
            row.getObject(3, UUID.class), row.getLong(4), State.valueOf(row.getString(5)), row.getLong(7), row.getTimestamp(6).toInstant()), arguments.toArray());
        scope.current();
        boolean more = rows.size() > limit;
        var selected = List.copyOf(rows.subList(0, Math.min(limit, rows.size())));
        return new Page(selected, more ? selected.getLast().id() : null);
    }

    @Override public Page list(OpsAccess access, UUID site, UUID after, int limit) {
        id(site);
        try { return page(new Scope(access, site, READ), after, limit, false); }
        catch (DataAccessException failure) { throw translate(failure); }
    }

    private CandidatesPage candidatePage(UUID account, UUID session, long securityVersion,
                                         UUID site, UUID after, int limit) {
        String raw = jdbc.queryForObject("SELECT dispatch.delivery_assignment_candidates(?,?,?,?,?,?,?)::text",
            String.class, account, session, securityVersion, environment, site, after, limit);
        return decodeCandidatesPage(raw, after, limit);
    }

    static CandidatesPage decodeCandidatesPage(String raw, UUID after, int limit) {
        try {
            var page = Objects.requireNonNull(CANDIDATE_JSON.readValue(Objects.requireNonNull(raw), CandidatesPage.class));
            if (page.items().size() > limit) throw fail(ASSIGNMENT_UNAVAILABLE);
            UUID previous = after;
            for (var candidate : page.items()) {
                if (previous != null && candidate.id().toString().compareTo(previous.toString()) <= 0) throw fail(ASSIGNMENT_UNAVAILABLE);
                previous = candidate.id();
            }
            if (page.nextAfter() != null && (page.items().size() != limit || !page.nextAfter().equals(previous))) throw fail(ASSIGNMENT_UNAVAILABLE);
            return page;
        } catch (RuntimeException failure) { throw fail(ASSIGNMENT_UNAVAILABLE); }
    }

    @Override public <T> T candidates(OpsAccess access, UUID site, UUID after, int limit,
                                       Function<CandidatesView, T> work) {
        id(site); if (after != null) id(after);
        if (limit < 1 || limit > 50) throw fail(VALIDATION_FAILED);
        try {
            var scope = new Scope(access, site, READ);
            UUID session = access.sessionId(); long securityVersion = access.securityVersion();
            scope.stabilize();
            var captured = candidatePage(scope.account, session, securityVersion, site, after, limit);
            // Private recheck never calls an expired public native Context. Both
            // canonical population locks remain held, including across callbacks.
            Runnable current = () -> {
                scope.privateCurrent();
                if (!captured.equals(candidatePage(scope.account, session, securityVersion, site, after, limit))) throw fail(PRECONDITION_STALE);
            };
            retain(current);
            boolean[] live = {true};
            var view = new CandidatesView() {
                public void requireCurrent(Object resource) {
                    if (!live[0] || resource != scope.physical.holder()) throw fail(AUTHORITY_REQUIRED);
                    scope.current(); current.run();
                }
                public CandidatesPage page() { requireCurrent(scope.physical.holder()); return captured; }
            };
            try { T result = work.apply(view); view.requireCurrent(scope.physical.holder()); return result; }
            finally { live[0] = false; }
        } catch (DataAccessException failure) { throw translate(failure); }
    }

    @Override public Page courierList(CourierAccess access, UUID after, int limit) {
        try { return page(new Scope(access, null, READ), after, limit, true); }
        catch (DataAccessException failure) { throw translate(failure); }
    }

    private static Failure translate(DataAccessException failure) {
        String message = Objects.toString(failure.getMostSpecificCause().getMessage(), "");
        if (message.contains("AUTHORITY_REQUIRED") || message.contains("DELIVERY_COURIER_SCOPE_REQUIRED")) return fail(AUTHORITY_REQUIRED);
        if (message.contains("DELIVERY_ASSIGNMENT_SOURCE_CONFLICT") || message.contains("DELIVERY_ASSIGNMENT_TRANSITION_INVALID")
            || message.contains("duplicate key")) return fail(STATE_CONFLICT);
        return fail(ASSIGNMENT_UNAVAILABLE);
    }
}
