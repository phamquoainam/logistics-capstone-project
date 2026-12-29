package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.HandbackStations;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments;
import com.elogistic.backend.dispatch.internal.domain.DeliveryFailureSiteScope;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.orders.api.FailedDeliveryReads.AttemptEvidence;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Decision;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackDesignationEvidence.SuccessorStation;
import com.elogistic.backend.orders.api.HandbackRequestReads;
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
import static com.elogistic.backend.dispatch.api.DeliveryAssignments.Code.*;

/** Append-only assignment versions and source observations on the native transaction. */
public final class JdbcDeliveryAssignments implements DeliveryAssignments {
    private static final JsonMapper JSON = JsonMapper.builder().build();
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
            """ + ("DELIVERY_HANDBACK_CONFIRM".equals(permission)
                    ? " AND s.type='STATION' AND isfinite(a.effective_from) AND isfinite(a.effective_to)" : "")
                + (site == null ? "" : " AND a.site_id=?") + " ORDER BY a.site_id,a.permission,a.id",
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
        return payloadDigest(values);
    }

    private static String payloadDigest(Object values) {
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
                    var result = persist(scope, access, site, key, command, previous, courier, selected, digest, null);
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

    /** Explicit LOCAL/TEST composition only. No grants are created by this adapter. */
    public DeliveryFailureAccess failureAccess(BooleanSupplier available) {
        Objects.requireNonNull(available);
        return (courier, resource, site, release) -> {
            var tx = physical();
            try {
                if (resource != tx.holder()) throw fail(AUTHORITY_REQUIRED);
                requireFailureEnabled(available);
                id(site);
                courier.requireCurrent(resource);
                if (!release.courierId().equals(courier.accountId())) throw fail(AUTHORITY_REQUIRED);
                var access = admitFailure(courier, resource, site, release.assignment(), release.binding());
                if (!access.scope().account.equals(release.courierId())) throw fail(AUTHORITY_REQUIRED);
                retainHolding(access.scope(), available, access.item(), release, access.recheck());
            } catch (RuntimeException | Error failure) {
                tx.holder().setRollbackOnly();
                if (failure instanceof DataAccessException sql) throw translate(sql);
                throw failure;
            }
        };
    }

    private record FailureScope(Scope scope, Assignment assignment, Item item, Runnable recheck) {}

    private FailureScope admitFailure(CourierAccess courier, Object resource, UUID site, Revision reference,
                                      StationParcelReads.Binding parcel) {
        var scope = new Scope(courier, site, READ);
        scope.stabilize();
        var active = new ActiveAssignment(reference.id(), scope.account, site, reference.version());
        var permission = DeliveryFailureSiteScope.require(environment, courier, resource, active,
                failureGrants(scope), databaseTime());
        var assignment = readLocked(scope, reference.id(), true);
        var item = assignment.items().stream().filter(i -> i.binding().equals(parcel))
                .findFirst().orElseThrow(() -> fail(RESOURCE_NOT_FOUND));
        if (assignment.version() != reference.version()) throw fail(PRECONDITION_STALE);
        return new FailureScope(scope, assignment, item, () ->
                permission.requireUnchanged(environment, active, failureGrants(scope), databaseTime()));
    }

    /** Resolve only the physical input. Orders independently establishes the attempt or receipt. */
    public DeliveryFailureAccess.Selections failureSelections(BooleanSupplier available) {
        Objects.requireNonNull(available);
        return new DeliveryFailureAccess.Selections() {
            @Override public <T> T withCurrent(CourierAccess actor, UUID site, StationParcelReads.Binding parcel,
                                               Revision reference, Function<DeliveryFailureAccess.Selection, T> work) {
                var tx = physical();
                try {
                    requireFailureEnabled(available);
                    id(site);
                    if (parcel == null || reference == null || work == null) throw fail(VALIDATION_FAILED);
                    var access = admitFailure(actor, tx.holder(), site, reference, parcel);
                    var selected = failureSelection(access, reference);
                    retainHolding(access.scope(), available, access.item(), selected.effective(), () -> {
                        access.recheck().run();
                        if (!selected.equals(failureSelection(access, reference))) throw fail(PRECONDITION_STALE);
                    });
                    var result = work.apply(selected);
                    access.scope().current();
                    return result;
                } catch (RuntimeException | Error failure) {
                    tx.holder().setRollbackOnly();
                    if (failure instanceof DataAccessException sql) throw translate(sql);
                    throw failure;
                }
            }
        };
    }

    private DeliveryFailureAccess.Selection failureSelection(FailureScope access, Revision reference) {
        var parcel = access.item().binding();
        var courier = access.scope().account;
        var rows = jdbc.query("""
            SELECT c.current_movement_id, c.custody_version, l.assignment_id, l.source_id,
                   l.assignment_version = ? AND l.shipment_id = c.shipment_id
                     AND l.movement_id = c.current_movement_id AND l.custody_version = c.custody_version AS exact_link
              FROM dispatch.pilot_custody c
              LEFT JOIN dispatch.delivery_reattempt_link l ON l.parcel_id = c.parcel_id
             WHERE c.parcel_id = ? AND c.shipment_id = ? AND c.current_holder_kind = 'COURIER'
               AND c.current_site_code IS NULL AND c.current_courier_id = ?
            """, (row, index) -> {
                var movement = row.getObject("current_movement_id", UUID.class);
                long version = row.getLong("custody_version");
                var linked = row.getObject("assignment_id", UUID.class);
                var source = row.getObject("source_id", UUID.class);
                if (movement == null || version < 2) throw fail(PRECONDITION_STALE);
                var release = new Release(parcel, reference, courier, movement, version);
                if (linked == null) {
                    // The original load was assigned at Station before a single Release.
                    if (source != null || access.item().custodyVersion() != version - 1)
                        throw fail(PRECONDITION_STALE);
                    return new DeliveryFailureAccess.Selection(release, Optional.empty());
                }
                // A reattempt has no additional physical movement. V94 uniquely binds its v3 source.
                if (!linked.equals(reference.id()) || !row.getBoolean("exact_link") || source == null
                        || access.item().custodyVersion() != version || access.assignment().items().size() != 1)
                    throw fail(PRECONDITION_STALE);
                return new DeliveryFailureAccess.Selection(release, Optional.of(new Revision(source, 3)));
            }, reference.version(), parcel.parcelId(), parcel.shipmentId(), courier);
        if (rows.size() != 1) throw fail(PRECONDITION_STALE);
        return rows.getFirst();
    }

    private List<WorkforceSiteAssignments.Grant> failureGrants(Scope scope) {
        // Each query also supplies SITE_READ. Include it once, retaining distinct
        // rows so the domain guard rejects ambiguous concurrent grants.
        var read = grants(scope.account, scope.site, READ);
        var failure = grants(scope.account, scope.site, DeliveryFailureSiteScope.PERMISSION);
        return java.util.stream.Stream.concat(read.stream(),
                failure.stream().filter(g -> DeliveryFailureSiteScope.PERMISSION.equals(g.permission())))
                .map(g -> new WorkforceSiteAssignments.Grant(g.id(), scope.account, g.siteId(),
                        g.permission(), "ACTIVE", g.from(), g.until(), g.version())).toList();
    }

    private Instant databaseTime() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class)).toInstant();
    }

    /**
     * BC-077, TEST only. Enter before Orders locks the parcel set. Accept only
     * the server-resolved site. Each assignment is read under the native
     * handback permission, independent of the permission to report a failure.
     * Orders retains the effective release, failure, terminal and POD checks.
     */
    public <T> T withHandbackAssignments(CourierAccess actor, UUID site, BooleanSupplier available,
                                         Function<? super HandbackAssignments, T> work) {
        var tx = physical();
        try {
            if (!"TEST".equals(environment) || actor == null) throw fail(AUTHORITY_REQUIRED);
            id(site);
            requireFailureEnabled(available);
            var scope = new Scope(actor, site, "DELIVERY_HANDBACK_CONFIRM");
            scope.stabilize(); // Identity then Network, before the receiving Station callback.
            if (scope.captured.size() != 2) throw fail(AUTHORITY_REQUIRED);
            var station = new Revision(site, scope.captured.getFirst().siteVersion());
            class AssignmentProof implements HandbackAssignments {
                boolean live = true;
                public void requireCurrent(Object resource) {
                    if (!live || resource != tx.holder()) throw fail(AUTHORITY_REQUIRED);
                    requireFailureEnabled(available);
                    scope.current();
                }

                public Revision requireAssignedStation(Object resource, Release release,
                                                        Revision attempt, Revision history) {
                    requireCurrent(resource);
                    if (release == null || !scope.account.equals(release.courierId()) || attempt == null
                            || attempt.version() != 1 || history == null
                            || history.version() < 2 || history.version() > 5) throw fail(PRECONDITION_STALE);
                    var ref = release.assignment();
                    var active = readLocked(scope, ref.id(), true);
                    var item = active.items().stream().filter(i -> i.binding().equals(release.binding()))
                            .findFirst().orElseThrow(() -> fail(RESOURCE_NOT_FOUND));
                    // V93 history is 2/4 before designation and 3/5 on exact replay.
                    boolean successor = history.version() >= 4;
                    if (active.version() != ref.version() || !active.siteId().equals(site)
                            || successor && (active.version() != 1 || active.items().size() != 1)
                            || release.custodyVersion() != item.custodyVersion() + (successor ? 0 : 1))
                        throw fail(PRECONDITION_STALE);
                    retainHolding(scope, available, item, release, () ->
                            requireHandbackLineage(release, history, attempt, successor));
                    requireCurrent(resource);
                    return station;
                }

                // Orders owns expiry and admission. Resolve the successor only from the
                // immutable V94 link, inside the active BC-077 assignment scope.
                @Override public SuccessorStation requireExpiredStation(Object resource,
                        HandbackRequestReads.Item original, Revision approval, Revision history) {
                    requireCurrent(resource);
                    if (original == null || original.attempt().version() != 1 || original.history().version() != 2
                            || history == null || history.version() != 3 || !original.history().id().equals(history.id())
                            || approval == null || approval.version() != 3
                            || !scope.account.equals(original.release().courierId()))
                        throw fail(PRECONDITION_STALE);
                    var release = original.release();
                    var linked = handbackSuccessor(original, approval);
                    var assignment = readLocked(scope, linked.id(), true);
                    var item = new Item(release.binding(), release.custodyVersion());
                    if (assignment.version() != linked.version() || !assignment.items().equals(List.of(item)))
                        throw fail(PRECONDITION_STALE);
                    var effective = new Release(release.binding(), linked, scope.account, release.movementId(),
                            release.custodyVersion());
                    retainHolding(scope, available, item, effective, () -> {
                        if (!linked.equals(handbackSuccessor(original, approval))) throw fail(PRECONDITION_STALE);
                    });
                    requireCurrent(resource);
                    return new SuccessorStation(station, effective);
                }

                public DeliveryReattemptLink requireExpiredLink(Object resource, Revision designated,
                        HandbackRequestReads.ExpiredSuccessor expired, AttemptEvidence approval) {
                    var item = expired.effective();
                    var current = requireExpiredStation(resource, expired.original(), expired.approval(), item.history());
                    if (!current.station().equals(designated) || !current.effective().equals(item.release())
                            || !approval.failure().release().equals(expired.original().release())
                            || !(approval.failure().disposition() instanceof Decision decision)
                            || !decision.reference().equals(expired.approval())) throw fail(PRECONDITION_STALE);
                    var ref = current.effective().assignment();
                    var active = new ActiveAssignment(ref.id(), scope.account, site, ref.version());
                    var link = handbackLink(active, approval, decision, item.release());
                    requireCurrent(resource);
                    retain(() -> {
                        same(tx);
                        if (!link.equals(handbackLink(active, approval, decision, item.release())))
                            throw fail(PRECONDITION_STALE);
                    });
                    return link;
                }

                public void requireReattempt(Object resource, Revision designated, AttemptEvidence approval,
                                             AttemptEvidence second, DeliveryReattemptLink.OriginalRelease original) {
                    requireCurrent(resource);
                    if (!station.equals(designated) || approval == null || second == null
                            || !(approval.failure().disposition() instanceof Decision decision))
                        throw fail(PRECONDITION_STALE);
                    var failed = second.failure();
                    var release = failed.release();
                    requireAssignedStation(resource, release, failed.attempt(), failed.source().history());
                    var active = new ActiveAssignment(release.assignment().id(), scope.account, site,
                            release.assignment().version());
                    var link = handbackLink(active, approval, decision, release);
                    link.requireHandback(resource, active, second, original);
                    requireCurrent(resource);
                    retain(() -> {
                        same(tx);
                        if (!link.equals(handbackLink(active, approval, decision, release)))
                            throw fail(PRECONDITION_STALE);
                    });
                }
            }
            var proof = new AssignmentProof();
            try {
                var result = work.apply(proof);
                proof.requireCurrent(tx.holder());
                return result;
            } finally { proof.live = false; }
        } catch (RuntimeException | Error failure) {
            tx.holder().setRollbackOnly();
            if (failure instanceof DataAccessException sql) throw translate(sql);
            throw failure;
        }
    }

    public interface HandbackAssignments extends HandbackStations.Assignments {
        DeliveryReattemptLink requireExpiredLink(Object resource, Revision designated,
                HandbackRequestReads.ExpiredSuccessor expired, AttemptEvidence approval);
        /** Confirm the exact V94 successor against both Orders observations and the Station owner. */
        void requireReattempt(Object resource, Revision designated, AttemptEvidence approval,
                              AttemptEvidence second, DeliveryReattemptLink.OriginalRelease original);
    }

    private Revision handbackSuccessor(HandbackRequestReads.Item original, Revision approval) {
        var release = original.release();
        var rows = jdbc.query("""
            SELECT assignment_id, assignment_version FROM dispatch.delivery_reattempt_link
            WHERE original_id=? AND original_version=? AND shipment_id=? AND parcel_id=?
              AND source_id=? AND attempt_id=? AND decision_id=? AND movement_id=? AND custody_version=?
            """, (row, index) -> new Revision(row.getObject(1, UUID.class), row.getLong(2)),
                release.assignment().id(), release.assignment().version(), release.binding().shipmentId(),
                release.binding().parcelId(), original.history().id(), original.attempt().id(), approval.id(),
                release.movementId(), release.custodyVersion());
        if (rows.size() != 1 || rows.getFirst().version() != 1
                || rows.getFirst().id().equals(release.assignment().id())) throw fail(PRECONDITION_STALE);
        return rows.getFirst();
    }

    private DeliveryReattemptLink handbackLink(ActiveAssignment active, AttemptEvidence approval,
                                                Decision decision, Release second) {
        var first = approval.failure();
        var original = first.release().assignment();
        var rows = jdbc.query("""
            SELECT h.created_at, l.release_operation_id
              FROM dispatch.delivery_reattempt_link l
              JOIN dispatch.delivery_assignment h ON h.id=l.assignment_id AND h.version=l.assignment_version
             WHERE l.assignment_id=? AND l.assignment_version=? AND h.site_id=? AND h.courier_id=?
               AND h.environment=? AND h.operation='CREATE' AND h.state='ASSIGNED'
               AND l.original_id=? AND l.original_version=? AND l.source_id=? AND l.attempt_id=?
               AND l.decision_id=? AND l.shipment_id=? AND l.parcel_id=? AND l.movement_id=? AND l.custody_version=?
            """, (row, index) -> new DeliveryReattemptLink(active, row.getTimestamp("created_at").toInstant(),
                        row.getObject("release_operation_id", UUID.class), approval),
                active.id(), active.version(), active.siteId(), active.courierId(), environment,
                original.id(), original.version(), first.source().history().id(), first.attempt().id(),
                decision.reference().id(), second.binding().shipmentId(), second.binding().parcelId(),
                second.movementId(), second.custodyVersion());
        if (rows.size() != 1) throw fail(PRECONDITION_STALE);
        return rows.getFirst();
    }

    private void requireHandbackLineage(Release release, Revision history, Revision attempt, boolean successor) {
        // V94 enforces the original two-sided release, movement, first decision and
        // successor on insert. A stale link on a first attempt also fails closed.
        var links = jdbc.query("""
            SELECT assignment_id=? AND assignment_version=? AND shipment_id=? AND source_id=?
               AND movement_id=? AND custody_version=? AND attempt_id<>? AS matches
            FROM dispatch.delivery_reattempt_link WHERE parcel_id=?
            """, (row, index) -> row.getBoolean("matches"), release.assignment().id(),
                release.assignment().version(), release.binding().shipmentId(), history.id(),
                release.movementId(), release.custodyVersion(), attempt.id(), release.binding().parcelId());
        if (successor ? !links.equals(List.of(true)) : !links.isEmpty()) throw fail(PRECONDITION_STALE);
    }

    /** Explicit composition only. The normal assignment bean exposes no reattempt route. */
    public DeliveryReattempts reattempts(BooleanSupplier available) {
        Objects.requireNonNull(available);
        return new DeliveryReattempts() {
            public Result submit(Approval proof, UUID site, UUID key, Request original) {
                return reattempt(available, proof, site, key, original, proof);
            }
            public Result recover(Access proof, UUID site, UUID key, Request original) {
                return reattempt(available, proof, site, key, original, null);
            }
            public void requireSuccessor(CourierAccess courier, Object resource, UUID site, Request original,
                                         Release effective, Revision decision) {
                checkSuccessor(available, courier, resource, site, original.release(), effective, decision, () -> {
                    if (!decision.id().equals(linkedDecision(effective.assignment().id(), original)))
                        throw fail(PRECONDITION_STALE);
                });
            }

            public void requireRecordedSuccessor(CourierAccess courier, Object resource, UUID site, Release original,
                                                 Release effective, Revision history, Revision decision) {
                checkSuccessor(available, courier, resource, site, original, effective, decision, () -> {
                    if (history == null || history.version() != 3
                            || !recordedLink(original, effective, history, decision)) throw fail(PRECONDITION_STALE);
                });
            }
        };
    }

    private Runnable lockReattempt(Scope scope, UUID site, UUID key, BooleanSupplier available) {
        lock("dispatch.delivery_assignment_command/v1:" + environment + ":" + scope.account + ":" + site + ":" + key, false);
        scope.stabilize();
        var read = grants(scope.account, site, READ);
        if (!permittedSites(read, READ).contains(site)) throw fail(AUTHORITY_REQUIRED);
        Runnable guard = () -> {
            same(scope.physical);
            if (!available.getAsBoolean()) throw fail(ASSIGNMENT_UNAVAILABLE);
            if (!read.equals(grants(scope.account, site, READ))) throw fail(AUTHORITY_REQUIRED);
        };
        retain(guard);
        guard.run();
        return guard;
    }

    /** Acquire the normal command lock before any Orders read. Take the write lock up front
     * to avoid upgrading concurrent shared Station locks on first submissions. */
    public DeliveryReattempts.Originals reattemptOriginals(BooleanSupplier available) {
        Objects.requireNonNull(available);
        return (actor, site, key, binding, assignment, command) -> {
            id(site);
            id(key);
            requireFailureEnabled(available);
            var tx = physical();
            try {
                var scope = new Scope(actor, site, WRITE);
                var guard = lockReattempt(scope, site, key, available);
                siteLock(site, false);
                var result = project(scope, assignment.id(), false, view -> {
                    if (view.assignment().version() != assignment.version()) throw fail(PRECONDITION_STALE);
                    view.requireAssigned(binding);
                    guard.run();
                    // Serialize retries before reading Orders. A known key may only take
                    // the historical path, even if a repeated submission arrived as a write.
                    var records = jdbc.query("""
                        SELECT l.original_id=? AND l.original_version=? AND l.shipment_id=? AND l.parcel_id=?
                          FROM dispatch.delivery_assignment h
                          LEFT JOIN dispatch.delivery_reattempt_link l
                            ON l.assignment_id=h.id AND l.assignment_version=h.version
                         WHERE h.environment=? AND h.actor_id=? AND h.site_id=? AND h.operation_key=?
                        """, (row, index) -> row.getBoolean(1), assignment.id(), assignment.version(),
                            binding.shipmentId(), binding.parcelId(), environment, scope.account, site, key);
                    if (!records.isEmpty() && !records.equals(List.of(true))) throw fail(IDEMPOTENCY_CONFLICT);
                    return command.apply(view, records.isEmpty()
                            ? DeliveryReattempts.Lookup.CANDIDATE : DeliveryReattempts.Lookup.RECORDED);
                });
                guard.run();
                return Objects.requireNonNull(result);
            } catch (RuntimeException | Error failure) {
                tx.holder().setRollbackOnly();
                if (failure instanceof DataAccessException sql) throw translate(sql);
                throw failure;
            }
        };
    }

    private record Successor(DeliveryReattempts.Request request, Revision decision) {}

    private Result reattempt(BooleanSupplier available, DeliveryReattempts.Access access, UUID site, UUID key,
                             DeliveryReattempts.Request request, DeliveryReattempts.Approval approval) {
        id(site);
        id(key);
        Objects.requireNonNull(request);
        requireFailureEnabled(available);
        var physical = physical();
        try {
            Scope scope = new Scope(access, site, WRITE);
            var guard = lockReattempt(scope, site, key, available);
            var release = request.release();
            var item = new Item(release.binding(), release.custodyVersion());
            var courier = release.courierId();
            // Independent namespace from ordinary CREATE even when the actor, key and parcel match.
            var digest = payloadDigest(List.of("CUR07_REATTEMPT_1", environment, scope.account, site,
                    release.assignment(), item, courier, release.movementId(), request.releaseOperationId(),
                    request.attempt(), request.history()));
            var prior = jdbc.query(HEADER + " WHERE h.environment=? AND h.actor_id=? AND h.site_id=? AND h.operation_key=?",
                JdbcDeliveryAssignments::header, environment, scope.account, site, key).stream().findFirst();
            Result result;
            if (prior.isPresent()) {
                var original = prior.get();
                if (!original.digest().equals(digest)) throw fail(IDEMPOTENCY_CONFLICT);
                access.requireReceipt(physical.holder(), site, key, request);
                var assignment = readLocked(scope, original.id(), false);
                if (original.operation() != Operation.CREATE || original.version() != 1
                        || !courier.equals(original.courier()) || !assignment.equals(snapshot(original))
                        || !assignment.items().equals(List.of(item)) || linkedDecision(original.id(), request) == null)
                    throw fail(STATE_CONFLICT);
                result = new Result(assignment, receipt(original, true));
            } else {
                if (approval == null) throw fail(RESOURCE_NOT_FOUND);
                var decision = approval.approve(physical.holder(), site, key, request);
                if (decision == null || decision.version() != 3) throw fail(STATE_CONFLICT);
                guard.run();
                scope.current();
                var create = new Create(courier, List.of(item));
                result = persist(scope, access, site, key, create, null, courier, create.items(), digest,
                        new Successor(request, decision));
            }
            guard.run();
            scope.current();
            return result;
        } catch (RuntimeException | Error failure) {
            // Orders may already have appended an approval. A caller catching
            // the error must never be able to commit that decision alone.
            physical.holder().setRollbackOnly();
            if (failure instanceof DataAccessException sql) throw translate(sql);
            throw failure;
        }
    }

    private void checkSuccessor(BooleanSupplier available, CourierAccess courier, Object resource, UUID site,
                                Release original, Release effective, Revision decision, Runnable verifyLink) {
        var tx = physical();
        try {
            if (resource != tx.holder()) throw fail(AUTHORITY_REQUIRED);
            requireFailureEnabled(available);
            id(site);
            if (original == null || decision == null || decision.version() != 3 || effective == null
                    || effective.assignment().version() != 1
                    || effective.assignment().id().equals(original.assignment().id())
                    || !original.binding().equals(effective.binding())
                    || !original.courierId().equals(effective.courierId())
                    || !original.movementId().equals(effective.movementId())
                    || original.custodyVersion() != effective.custodyVersion()) throw fail(PRECONDITION_STALE);

            var scope = new Scope(courier, site, READ);
            if (!scope.account.equals(effective.courierId())) throw fail(AUTHORITY_REQUIRED);
            scope.stabilize();
            var assignment = readLocked(scope, effective.assignment().id(), true);
            var item = new Item(effective.binding(), effective.custodyVersion());
            if (assignment.version() != effective.assignment().version()
                    || !assignment.items().equals(List.of(item))) throw fail(PRECONDITION_STALE);
            retainHolding(scope, available, item, effective, verifyLink);
        } catch (RuntimeException | Error failure) {
            tx.holder().setRollbackOnly();
            if (failure instanceof DataAccessException sql) throw translate(sql);
            throw failure;
        }
    }

    private void retainHolding(Scope scope, BooleanSupplier available, Item item, Release release, Runnable extra) {
        // Capture only the released parcel. A sibling may have moved independently.
        lock("dispatch.delivery_assignment_revision/v1:" + item.binding().parcelId(), true);
        var captured = observation(item);
        Runnable guard = () -> {
            same(scope.physical);
            requireFailureEnabled(available);
            var latest = observation(item);
            if (!captured.equals(latest) || !"ACTIVE".equals(latest.state())
                    || !scope.sourceCatalog.reference().equals(latest.sourceReference())
                    || !release.assignment().id().equals(latest.assignment())
                    || !Objects.equals(release.assignment().version(), latest.assignmentVersion())
                    || !stillHeld(release)) throw fail(PRECONDITION_STALE);
            extra.run();
        };
        guard.run();
        scope.current();
        retain(guard);
    }

    private boolean stillHeld(Release release) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT FROM dispatch.pilot_custody
            WHERE parcel_id=? AND shipment_id=? AND current_holder_kind='COURIER'
              AND current_site_code IS NULL AND current_courier_id=?
              AND current_movement_id=? AND custody_version=?)
            """, Boolean.class, release.binding().parcelId(), release.binding().shipmentId(),
                release.courierId(), release.movementId(), release.custodyVersion()));
    }

    private void requireFailureEnabled(BooleanSupplier available) {
        if (!("LOCAL".equals(environment) || "TEST".equals(environment)) || !available.getAsBoolean())
            throw fail(ASSIGNMENT_UNAVAILABLE);
    }

    // V94 binds the unique source and approval to the first attempt and Release
    // operation at insert. Never ask the Courier for those private identifiers.
    private boolean recordedLink(Release original, Release effective, Revision history, Revision decision) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT FROM dispatch.delivery_reattempt_link
              WHERE assignment_id=? AND assignment_version=1 AND original_id=? AND original_version=?
              AND shipment_id=? AND parcel_id=? AND source_id=? AND decision_id=?
              AND movement_id=? AND custody_version=?)
            """, Boolean.class, effective.assignment().id(), original.assignment().id(), original.assignment().version(),
                original.binding().shipmentId(), original.binding().parcelId(), history.id(), decision.id(),
                original.movementId(), original.custodyVersion()));
    }

    private UUID linkedDecision(UUID assignment, DeliveryReattempts.Request request) {
        var release = request.release();
        return jdbc.query("""
            SELECT decision_id FROM dispatch.delivery_reattempt_link
            WHERE assignment_id=? AND assignment_version=1 AND original_id=? AND original_version=?
            AND shipment_id=? AND parcel_id=? AND source_id=? AND attempt_id=?
            AND release_operation_id=? AND movement_id=? AND custody_version=?
            """, (row, n) -> row.getObject(1, UUID.class), assignment, release.assignment().id(), release.assignment().version(),
                release.binding().shipmentId(), release.binding().parcelId(), request.history().id(),
                request.attempt().id(), request.releaseOperationId(), release.movementId(), release.custodyVersion())
                .stream().findFirst().orElse(null);
    }

    private void link(UUID assignment, Successor successor) {
        var request = successor.request();
        var release = request.release();
        jdbc.update("""
            INSERT INTO dispatch.delivery_reattempt_link(assignment_id,assignment_version,original_id,original_version,
              shipment_id,parcel_id,source_id,attempt_id,decision_id,release_operation_id,movement_id,custody_version)
            VALUES (?,1,?,?,?,?,?,?,?,?,?,?)
            """, assignment, release.assignment().id(), release.assignment().version(), release.binding().shipmentId(),
                release.binding().parcelId(), request.history().id(), request.attempt().id(), successor.decision().id(),
                request.releaseOperationId(), release.movementId(), release.custodyVersion());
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
                            Header previous, UUID courier, List<Item> selected, String digest, Successor successor) {
        scope.current();
        UUID assignment = previous == null ? UUID.randomUUID() : previous.id();
        siteLock(site, false);
        if (successor != null) {
            var prior = successor.request().release().assignment();
            assignmentLock(prior.id(), true);
            var original = latest(prior.id());
            if (original.version() != prior.version() || original.state() != State.ASSIGNED
                    || !original.site().equals(site) || !original.courier().equals(courier)) throw fail(PRECONDITION_STALE);
        }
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
            if (successor != null) {
                var prior = successor.request().release().assignment();
                if (!"ACTIVE".equals(observation.state()) || !prior.id().equals(observation.assignment())
                        || !Objects.equals(prior.version(), observation.assignmentVersion())) throw fail(PRECONDITION_STALE);
            } else if (previous == null && !"NONE".equals(observation.state())) throw fail(STATE_CONFLICT);
            if (previous != null && (!"ACTIVE".equals(observation.state())
                || !assignment.equals(observation.assignment()) || !Objects.equals(previous.version(), observation.assignmentVersion()))) {
                throw fail(STATE_CONFLICT);
            }
        }
        long version = previous == null ? 1 : previous.version() + 1;
        UUID receipt = UUID.randomUUID();
        Instant stamp = databaseTime();
        State state = command.operation() == Operation.REVOKE ? State.REVOKED : State.ASSIGNED;
        jdbc.update("INSERT INTO dispatch.delivery_assignment(id,version,site_id,courier_id,environment,state,operation,actor_id,session_id,security_version,operation_key,receipt_id,payload_digest,created_at)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)", assignment, version, site, courier, environment, state.name(), command.operation().name(),
            scope.account, access.sessionId(), access.securityVersion(), key, receipt, HexFormat.of().parseHex(digest), Timestamp.from(stamp));
        if (successor != null) link(assignment, successor);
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

    @Override public long assignedParcelCount(OpsAccess access, UUID site) {
        id(site);
        try {
            var scope = new Scope(access, site, READ);
            scope.stabilize();
            if (!permittedSites(scope.captured, READ).contains(site)) throw fail(AUTHORITY_REQUIRED);
            siteLock(site, true);
            long count = jdbc.queryForObject("""
                    SELECT count(DISTINCT i.parcel_id) FROM dispatch.delivery_assignment h
                    JOIN dispatch.delivery_assignment_item i ON i.assignment_id=h.id AND i.assignment_version=h.version
                    WHERE h.environment=? AND h.site_id=? AND h.state='ASSIGNED'
                      AND NOT EXISTS (SELECT FROM dispatch.delivery_assignment v WHERE v.id=h.id AND v.version>h.version)
                    """, Long.class, environment, site);
            scope.current();
            return count;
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
