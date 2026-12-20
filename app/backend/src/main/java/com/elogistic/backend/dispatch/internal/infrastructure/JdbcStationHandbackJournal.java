package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.StationHandbackReads;
import com.elogistic.backend.orders.api.ReturnHandoverReads.DropOff;
import com.elogistic.backend.orders.api.ReturnRoutingReads;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Archived;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.History;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.KeyState;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Target;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Receipt;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Received;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Scan;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads.StationHistory;
import com.elogistic.backend.orders.api.HandbackRequestReads.StationReceiptAccess;
import com.elogistic.backend.orders.api.HandbackRequestReads.StationRecord;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** One Station operation per issued callback, on the existing V95 read and command functions. */
final class JdbcStationHandbackJournal {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;

    JdbcStationHandbackJournal(DataSource source, BooleanSupplier enabled) {
        this.source = Objects.requireNonNull(source);
        this.enabled = Objects.requireNonNull(enabled);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    record Evidence(Designation designation, Committed courier, List<Scan> scans) {
        Evidence { scans = List.copyOf(scans); }
        @Override public String toString() { return "StationHandbackEvidence[redacted]"; }
    }

    <T> T with(Object resource, OpsAccess actor, StationReceivingScope scope, Target target, UUID key,
               Evidence facts, List<UUID> ids, Binding parcel, String digest, Function<Locked,T> work) {
        return run(resource, actor, scope, target, key, facts, null, ids, parcel, digest, work);
    }

    JdbcStationHandbackRecovery.Acknowledged lookup(Object resource, OpsAccess actor, StationReceivingScope scope,
            Target target, UUID key, UUID shipment, List<UUID> ids, StationHistory orders) {
        return run(resource, actor, scope, target, key, null, Objects.requireNonNull(shipment), ids, null, null,
                locked -> locked.acknowledge(resource, shipment, orders));
    }

    // V95.5 locks the operation key before the handback request. STATION_DETAIL takes
    // the request lock, so take the same key lock first even for a lost response.
    void lockCommandKey(Object resource, OpsAccess actor, StationReceivingScope scope,
                     UUID station, long stationVersion, UUID key) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || resource != holder) throw unavailable();
        var tx = new Physical(holder, holder.getConnection(), Thread.currentThread());
        verify(tx);
        actor.requireCurrent(resource);
        var clerk = actor.accountId();
        scope.require(StationReceivingScope.Operation.HANDBACK_CONFIRM, clerk, station, stationVersion);
        jdbc.query("""
                SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(
                    'dispatch.station_command_receipt/v1:'||?::text||':'||?::text||':'||?::text,0))
                """, (row, index) -> 0, clerk, station, key);
        verify(tx);
        actor.requireCurrent(resource);
        if (!clerk.equals(actor.accountId())) throw unavailable();
    }

    Scan lookupScan(Object resource, OpsAccess actor, StationReceivingScope scope, Target target,
                    UUID key, Binding binding, String digest) {
        return run(resource, actor, scope, target, key, null, binding.shipmentId(), null, binding, digest, locked -> {
            locked.requireCommitted();
            return locked.scan(key);
        });
    }

    enum QueueRead { PAGE, DETAIL, FOR_CONFIRM, LOCATOR }

    /** Confirmation consumes the pending row. The command journal retains its recorded receipt instead. */
    <T> T queue(Object resource, OpsAccess actor, StationReceivingScope scope, UUID station, QueueRead mode,
                Map<String, Object> input, java.util.function.BiFunction<JsonNode, Runnable, T> projection) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            if (holder != resource || actor == null || scope == null || station == null) throw unavailable();
            var tx = new Physical(holder, holder.getConnection(), Thread.currentThread());
            verify(tx);
            actor.requireCurrent(holder);
            var request = new Request(tx, actor.accountId(), actor.sessionId(), actor.securityVersion(),
                    actor.requestId(), station, switch (mode) {
                        case PAGE -> "STATION_PENDING";
                        case DETAIL, FOR_CONFIRM -> "STATION_DETAIL";
                        case LOCATOR -> "STATION_LOCATOR";
                    },
                    JSON.writeValueAsString(input));
            var snapshot = read(request);
            if (mode == QueueRead.LOCATOR) exact(snapshot, "stationVersion", "request", "requestVersion");
            else exact(snapshot, "stationVersion", "items", "next");
            var stationVersion = version(snapshot.get("stationVersion"));
            Runnable current = () -> {
                verify(tx);
                actor.requireCurrent(holder);
                if (!request.clerk().equals(actor.accountId()) || !request.session().equals(actor.sessionId())
                        || request.version() != actor.securityVersion() || !request.correlation().equals(actor.requestId()))
                    throw unavailable();
                scope.require(StationReceivingScope.Operation.HANDBACK_CONFIRM, request.clerk(), station, stationVersion);
            };
            current.run();
            var result = projection.apply(snapshot, current);
            current.run();
            if (mode == QueueRead.FOR_CONFIRM) {
                if (!(result instanceof Receipt receipt) || !request.clerk().equals(receipt.clerkId())
                        || !receipt.confirmation().id().equals(input.get("confirmation")))
                    throw unavailable();
                // run() has already registered the immutable receipt read with this session,
                // Station and command key. The OPS callback itself expires before beforeCommit.
                verify(tx);
            } else retain(request, snapshot);
            return result;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private <T> T run(Object resource, OpsAccess actor, StationReceivingScope scope, Target target, UUID key,
                      Evidence facts, UUID lookupShipment, List<UUID> ids, Binding parcel, String digest,
                      Function<Locked,T> work) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            if (holder != resource || actor == null || scope == null || target == null || key == null
                    || (facts == null) == (lookupShipment == null)) throw unavailable();
            if (facts != null && (facts.courier() == null || facts.designation() == null
                    || !facts.courier().verifiedNonCod() || !facts.designation().equals(facts.courier().original())
                    || !facts.courier().confirmed().id().equals(target.confirmationId())
                    || !facts.designation().request().equals(target.request())
                    || !facts.designation().station().id().equals(target.station())
                    || facts.designation().station().version() != target.stationVersion())) throw unavailable();
            var tx = new Physical(holder, holder.getConnection(), Thread.currentThread());
            verify(tx);
            actor.requireCurrent(holder);
            scope.require(StationReceivingScope.Operation.HANDBACK_CONFIRM, target.clerk(), target.station(),
                    target.stationVersion());
            var command = new HashMap<String,Object>();
            command.put("request", target.request().id());
            command.put("requestVersion", target.request().version());
            command.put("stationVersion", target.stationVersion());
            command.put("confirmation", target.confirmationId());
            command.put("shipment", facts == null ? lookupShipment : facts.designation().shipmentId());
            if (parcel == null) {
                if (digest != null || ids == null || ids.isEmpty() || ids.stream().distinct().count() != ids.size()
                        || ids.contains(new UUID(0, 0))) throw unavailable();
                command.put("confirmed", true);
                command.put("scanIds", ids.stream().map(UUID::toString).sorted().toList());
            } else {
                if (ids != null || digest == null || !command.get("shipment").equals(parcel.shipmentId()))
                    throw unavailable();
                command.put("parcel", parcel.parcelId());
                command.put("labelSha256", digest);
            }
            var locked = new Locked(tx, actor, target, key, facts, Map.copyOf(command), parcel);
            try {
                locked.requireCurrent(resource, target, key);
                locked.snapshot = read(locked.request);
                T result = work.apply(locked);
                locked.requireCurrent(resource, target, key);
                if (locked.state() != KeyState.RECORDED) throw unavailable();
                retain(locked.request, locked.snapshot);
                return result;
            } finally { locked.live = false; }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    /** Scope the reader to the live OPS invocation. Its proof cannot outlive the callback. */
    StationHandbackReads currentReturns(OpsAccess actor, UUID station) {
        Objects.requireNonNull(actor);
        Objects.requireNonNull(station);
        return new StationHandbackReads() {
            @Override public <T> T withCurrent(Access access, Selection selected, Function<Proof,T> work) {
                if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
                    throw unavailable();
                try {
                    var tx = new Physical(holder, holder.getConnection(), Thread.currentThread());
                    verify(tx);
                    actor.requireCurrent(holder);
                    access.requireCurrent(holder, selected);
                    var request = new Request(tx, actor.accountId(), actor.sessionId(), actor.securityVersion(),
                            actor.requestId(), station, "T14_CURRENT", returnInput(selected));
                    var snapshot = read(request);
                    var rows = returnReceipts(snapshot, selected, station);
                    final class Current implements Proof {
                        boolean live = true;
                        boolean checked;
                        @Override public List<StationHandbackReads.Received> requireCurrent(Object resource, Selection input) {
                            if (!live || tx.thread() != Thread.currentThread()) throw unavailable();
                            try {
                                verify(tx);
                                if (resource != holder || !selected.equals(input)) throw unavailable();
                                actor.requireCurrent(holder);
                                access.requireCurrent(holder, selected);
                                if (!request.clerk().equals(actor.accountId()) || !request.session().equals(actor.sessionId())
                                        || request.version() != actor.securityVersion() || !request.correlation().equals(actor.requestId())
                                        || !snapshot.equals(read(request))) throw unavailable();
                                checked = true;
                                return rows;
                            } catch (RuntimeException | Error failure) {
                                holder.setRollbackOnly();
                                throw failure;
                            }
                        }
                    }
                    var proof = new Current();
                    try {
                        var result = work.apply(proof);
                        if (!proof.checked) throw unavailable();
                        proof.requireCurrent(holder, selected);
                        retain(request, snapshot);
                        return result;
                    } finally { proof.live = false; }
                } catch (RuntimeException | Error failure) {
                    holder.setRollbackOnly();
                    throw failure;
                }
            }
        };
    }

    /** TEST composition only. The handbacks must come from the committed decision, never an HTTP body. */
    void checkPlanning(OpsAccess actor, UUID station, ReturnRoutingReads orders,
                       ReturnRoutingReads.Selection selected, List<ReturnRoutingReads.Handback> issued,
                       java.util.function.BiConsumer<Object, ReturnRoutingReads.Route> requireNetwork) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            var tx = new Physical(holder, holder.getConnection(), Thread.currentThread());
            verify(tx);
            actor.requireCurrent(holder);
            var expected = orderedHandbacks(selected, issued);
            var request = new Request(tx, actor.accountId(), actor.sessionId(), actor.securityVersion(),
                    actor.requestId(), Objects.requireNonNull(station), "T14_PLAN", planningInput(selected, expected));
            var admission = new ReturnRoutingReads.Access() {
                private ReturnRoutingReads.Route checked;
                @Override public void requireCurrent(Object resource, ReturnRoutingReads.Selection selection) {
                    verify(tx);
                    actor.requireCurrent(holder);
                    if (resource != holder || !selected.equals(selection) || !request.clerk().equals(actor.accountId())
                            || !request.session().equals(actor.sessionId()) || request.version() != actor.securityVersion()
                            || !request.correlation().equals(actor.requestId())) throw unavailable();
                }
                @Override public UUID plannerId(Object resource, ReturnRoutingReads.Selection selection) {
                    requireCurrent(resource, selection);
                    return request.clerk();
                }
                @Override public void requirePlanning(Object resource, ReturnRoutingReads.Route route,
                                                      List<ReturnRoutingReads.Handback> rows) {
                    requireCurrent(resource, route.selection());
                    if (!expected.equals(orderedHandbacks(selected, rows))) throw unavailable();
                    if (checked != null && !checked.equals(route)) throw unavailable();
                    requireDropOffPoint(tx, route);
                    requireCurrent(resource, selected);
                    checked = route;
                }
                private ReturnRoutingReads.Route routed;
                private ReturnRoutingReads.Route checkNetwork(ReturnRoutingReads.View view) {
                    // Orders can call requirePlanning before resolving the original service.
                    // Resolve the physical route only inside the service-bearing callback.
                    var current = view.requireCurrent(holder, selected);
                    if (current == null || !current.equals(checked) || !selected.equals(current.selection()))
                        throw unavailable();
                    requireCurrent(holder, selected);
                    requireNetwork.accept(holder, current);
                    requireCurrent(holder, selected);
                    routed = current;
                    return current;
                }
            };
            // SQL checks the finite duty before looking up Orders. It locks Orders before physical custody.
            var verified = read(request);
            if (!verified.isBoolean() || !verified.asBoolean()) throw unavailable();
            var route = orders.withCurrent(admission, selected, admission::checkNetwork);
            if (route == null || !route.equals(admission.routed) || !selected.equals(route.selection())) throw unavailable();
            admission.requireCurrent(holder, selected);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    verify(tx);
                    if (readOnly) throw unavailable();
                    requireDropOffPoint(tx, route);
                    requireNetwork.accept(holder, route);
                    if (!verified.equals(read(request))) throw unavailable();
                }
            });
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    // T14_PLAN holds the Network lock but validates the holding Station, not the original drop-off.
    // Match the frozen Intake revision before trusting a separate route or link check.
    private void requireDropOffPoint(Physical tx, ReturnRoutingReads.Route route) {
        if (!(route.origin() instanceof DropOff origin))
            return; // Pickup has a request revision and still requires its own Network proof.
        verify(tx);
        var station = origin.originalStation();
        Boolean valid = jdbc.queryForObject("""
                WITH t AS (SELECT clock_timestamp() AS observed)
                SELECT EXISTS (
                    SELECT 1 FROM t CROSS JOIN dispatch.pilot_intake_acceptance i
                    JOIN dispatch.carrier_site s ON s.id=i.site_id AND s.code=i.station_code AND s.type='STATION'
                    JOIN dispatch.carrier_site_version v ON v.id=i.site_version_id AND v.site_id=s.id
                    WHERE i.shipment_id=? AND i.inspection='MATCHED' AND i.environment='TEST'
                      AND s.id=? AND v.version=? AND v.environment='TEST'
                      AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
                      AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                                     WHERE x.site_id=s.id AND x.effective_from<=t.observed)
                      AND v.state='ACTIVE' AND (v.effective_to IS NULL OR v.effective_to>t.observed))
                """, Boolean.class, route.selection().shipmentId(), station.id(), station.version());
        verify(tx);
        if (!Boolean.TRUE.equals(valid)) throw unavailable();
    }

    private static List<ReturnRoutingReads.Handback> orderedHandbacks(ReturnRoutingReads.Selection selected,
                                                                     List<ReturnRoutingReads.Handback> rows) {
        var ordered = rows.stream().sorted(java.util.Comparator.comparing(row -> row.parcel().parcelId().toString())).toList();
        if (selected.authorization().version() != 2
                || !selected.parcels().equals(ordered.stream().map(ReturnRoutingReads.Handback::parcel).toList()))
            throw unavailable();
        return ordered;
    }

    static String planningInput(ReturnRoutingReads.Selection selected, List<ReturnRoutingReads.Handback> rows) {
        var parcels = orderedHandbacks(selected, rows).stream()
                .map(row -> Map.of("parcelId",row.parcel().parcelId(),"designationId",row.designation().id(),
                        "designationVersion",row.designation().version(),"receiptId",row.receiptId())).toList();
        return JSON.writeValueAsString(Map.of("actionId",selected.authorization().id(),"revision",2,
                "shipmentId",selected.shipmentId(),"expected",parcels));
    }


    // UUID.compareTo uses signed longs. PostgreSQL locks UUIDs in unsigned byte order.
    static String returnInput(StationHandbackReads.Selection selected) {
        var parcels = selected.parcels().stream()
                .sorted(java.util.Comparator.comparing(item -> item.parcelId().toString()))
                .map(item -> Map.of("parcelId",item.parcelId(),"designationId",item.designation().id(),
                        "designationVersion",item.designation().version())).toList();
        return JSON.writeValueAsString(Map.of("actionId",selected.action().id(),"revision",selected.action().version(),
                "shipmentId",selected.shipmentId(),"expected",parcels));
    }

    private static List<StationHandbackReads.Received> returnReceipts(JsonNode snapshot,
            StationHandbackReads.Selection selected, UUID station) {
        if (!snapshot.isArray() || snapshot.size() != selected.parcels().size()) throw unavailable();
        var byId = new HashMap<UUID,StationHandbackReads.Received>();
        for (var row : snapshot) {
            exact(row, "shipmentId","parcelId","designationId","designationVersion","receiptId",
                    "stationId","stationVersion","movementId","custodyVersion","confirmedAt");
            var parcel = uuid(row,"parcelId");
            var receipt = new StationHandbackReads.Received(new Binding(parcel,uuid(row,"shipmentId")),
                    new Revision(uuid(row,"designationId"),version(row.get("designationVersion"))),
                    uuid(row,"receiptId"),new Revision(uuid(row,"stationId"),version(row.get("stationVersion"))),
                    uuid(row,"movementId"),version(row.get("custodyVersion")),Instant.parse(row.get("confirmedAt").asString()));
            if (!station.equals(receipt.station().id()) || !selected.shipmentId().equals(receipt.parcel().shipmentId())
                    || byId.putIfAbsent(parcel,receipt) != null) throw unavailable();
        }
        return selected.parcels().stream().map(expected -> {
            var row = byId.get(expected.parcelId());
            if (row == null || !expected.designation().equals(row.designation())) throw unavailable();
            return row;
        }).toList();
    }

    private record Request(Physical tx, UUID clerk, UUID session, long version, UUID correlation, UUID site,
                           String mode, String input) {
        @Override public String toString() { return "HandbackOperation[redacted]"; }
    }

    private void retain(Request request, JsonNode expected) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly || !expected.equals(read(request))) throw unavailable();
            }
        });
    }

    private JsonNode read(Request request) {
        verify(request.tx());
        var raw = jdbc.queryForObject("""
                SELECT dispatch.station_handback_read(?,?,?,'TEST',?,?,?::jsonb)::text
                """, String.class, request.clerk(), request.session(), request.version(), request.site(),
                request.mode(), request.input());
        verify(request.tx());
        if (raw == null) throw unavailable();
        return JSON.readTree(raw);
    }

    final class Locked implements History {
        private final Request request;
        private final OpsAccess actor;
        private final Target target;
        private final UUID key;
        private final Evidence facts;
        private final Map<String,Object> command;
        private final Binding parcel;
        private JsonNode snapshot;
        private boolean live = true;

        Locked(Physical tx, OpsAccess actor, Target target, UUID key, Evidence facts,
               Map<String,Object> command, Binding parcel) {
            this.actor = actor;
            this.target = target;
            this.key = key;
            this.facts = facts;
            this.command = command;
            this.parcel = parcel;
            request = new Request(tx, target.clerk(), actor.sessionId(), actor.securityVersion(),
                    actor.requestId(), target.station(), parcel == null ? "STATION_RECEIPT" : "SCAN_RECEIPT",
                    JSON.writeValueAsString(facts == null && parcel == null
                            ? Map.of("key", key, "command", command, "stored", true)
                            : Map.of("key", key, "command", command)));
        }

        @Override public void requireCurrent(Object resource, Target expected, UUID operation) {
            if (!live || resource != request.tx().holder() || !target.equals(expected) || !key.equals(operation))
                throw unavailable();
            verify(request.tx());
            actor.requireCurrent(resource);
            if (!target.clerk().equals(actor.accountId()) || !request.session().equals(actor.sessionId())
                    || request.version() < 1 || request.version() != actor.securityVersion()
                    || !request.correlation().equals(actor.requestId())) throw unavailable();
        }

        KeyState state() {
            requireCurrent(request.tx().holder(), target, key);
            if (snapshot == null || !snapshot.isObject()) throw unavailable();
            if (snapshot.propertyNames().equals(Set.of("state", "observedAt"))
                    && "VERIFIED_UNUSED".equals(snapshot.get("state").asString())) return KeyState.VERIFIED_UNUSED;
            exact(snapshot, "state", "result");
            if (!"RECORDED".equals(snapshot.get("state").asString())) throw unavailable();
            return KeyState.RECORDED;
        }

        // The normal command path also sees its own uncommitted result. These
        // legacy recovery calls must only consume a prior transaction's evidence.
        void requireCommitted() {
            if (state() != KeyState.RECORDED) throw unavailable();
            var field = parcel == null ? "confirmedAt" : "scannedAt";
            var stamp = snapshot.get("result").get(field).asString();
            if (!Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT ?::timestamptz < transaction_timestamp()", Boolean.class, stamp))) throw unavailable();
            requireCurrent(request.tx().holder(), target, key);
        }

        Instant observedAt() {
            if (state() != KeyState.VERIFIED_UNUSED) throw unavailable();
            return Instant.parse(snapshot.get("observedAt").asString());
        }

        @Override public Archived original(UUID operation) {
            if (facts == null || !key.equals(operation) || parcel != null || state() != KeyState.RECORDED)
                throw unavailable();
            return new Archived(facts.designation(), facts.courier(), facts.scans(),
                    decode(snapshot, key, target.clerk(), facts.courier()));
        }

        Scan scan(UUID operation) {
            if (!key.equals(operation) || parcel == null || state() != KeyState.RECORDED) throw unavailable();
            var row = snapshot.get("result");
            exact(row, "id", "scannedAt");
            return new Scan(uuid(row,"id"), target.confirmationId(), target.station(), target.clerk(), parcel,
                    Instant.parse(row.get("scannedAt").asString()), (String) command.get("labelSha256"));
        }

        // V95.6 validates the immutable Courier confirmation, clerk scans, audit and movement.
        // A historical lookup never reconstructs submission evidence or observes today's holder.
        private JdbcStationHandbackRecovery.Acknowledged acknowledge(Object resource, UUID shipment, StationHistory orders) {
            if (facts != null || parcel != null || orders == null || state() != KeyState.RECORDED) throw unavailable();
            var saved = movement(snapshot, shipment);
            if (saved.id().equals(saved.movementId())
                    || !saved.items().stream().map(i -> i.scanId().toString()).sorted().toList().equals(command.get("scanIds")))
                throw unavailable();
            var parcels = new HashMap<Binding,Received>();
            for (var item : saved.items()) {
                if (parcels.put(item.parcel(), item) != null || item.before() == Long.MAX_VALUE
                        || item.after() != item.before() + 1) throw unavailable();
            }
            var receipt = new StationRecord(target.request(), new Revision(target.station(), target.stationVersion()),
                    shipment, parcels.keySet().stream().map(Binding::parcelId).sorted().toList());
            class Proof implements StationReceiptAccess {
                boolean active = true;
                boolean checked;
                @Override public void requireRecorded(Object actual, UUID operation, StationRecord selected) {
                    if (!active) throw unavailable();
                    requireCurrent(actual, target, operation);
                    if (!receipt.equals(selected) || state() != KeyState.RECORDED) throw unavailable();
                    checked = true;
                }
            }
            var proof = new Proof();
            Designation original;
            try {
                original = orders.originalStation(proof, key, receipt);
            } finally {
                proof.active = false;
            }
            requireCurrent(resource, target, key);
            if (!proof.checked || original == null || !receipt.request().equals(original.request())
                    || !receipt.station().equals(original.station()) || !shipment.equals(original.shipmentId())
                    || target.clerk().equals(original.courierId()) || !snapshot.equals(read(request)))
                throw unavailable();
            for (var item : original.items()) {
                var release = item.release();
                var received = parcels.remove(release.binding());
                if (received == null || release.custodyVersion() != received.before()
                        || release.movementId().equals(saved.movementId())) throw unavailable();
            }
            if (!parcels.isEmpty()) throw unavailable();
            return new JdbcStationHandbackRecovery.Acknowledged(saved.id(), saved.movementId(), saved.at(), saved.items().size());
        }

        void record(UUID scanId) {
            if (facts == null || (parcel == null) != (scanId == null) || state() != KeyState.VERIFIED_UNUSED)
                throw unavailable();
            var payload = new HashMap<>(command);
            if (scanId != null) payload.put("scan", scanId);
            var raw = jdbc.queryForObject("""
                    SELECT dispatch.station_handback_command(?,?,?,?,'TEST',?,?,?,?::jsonb)::text
                    """, String.class, request.clerk(), request.session(), request.version(), request.correlation(),
                    target.station(), key, parcel == null ? "HANDBACK_CONFIRM" : "HANDBACK_SCAN",
                    JSON.writeValueAsString(payload));
            requireCurrent(request.tx().holder(), target, key);
            if (raw == null) throw unavailable();
            var response = JSON.readTree(raw);
            exact(response, "entry", "replayed");
            if (!response.get("replayed").isBoolean() || response.get("replayed").asBoolean()) throw unavailable();
            snapshot = read(request);
            if (state() != KeyState.RECORDED || !response.get("entry").equals(snapshot.get("result")))
                throw unavailable();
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

    private static Receipt decode(JsonNode reply, UUID key, UUID clerk, Committed courier) {
        var saved = movement(reply, courier.original().shipmentId());
        if (saved.items().size() != courier.original().items().size()) throw unavailable();
        return new Receipt(saved.id(), key, saved.movementId(), clerk, courier.confirmed(), saved.at(), saved.items());
    }

    private record Movement(UUID id, UUID movementId, Instant at, List<Received> items) {
        @Override public String toString() { return "HandbackMovement[redacted]"; }
    }

    private static Movement movement(JsonNode reply, UUID shipment) {
        exact(reply, "state", "result");
        if (!"RECORDED".equals(reply.get("state").asString())) throw unavailable();
        var row = reply.get("result");
        exact(row, "id", "movement", "confirmedAt", "items");
        var items = row.get("items");
        if (!items.isArray() || items.isEmpty()) throw unavailable();
        var received = new ArrayList<Received>();
        for (var item : items) {
            exact(item, "scan", "parcel", "before", "after");
            var binding = new Binding(uuid(item, "parcel"), shipment);
            received.add(new Received(uuid(item, "scan"), binding, version(item.get("before")), version(item.get("after"))));
        }
        var at = Instant.parse(row.get("confirmedAt").asString());
        if (at.getNano() % 1000 != 0) throw unavailable();
        return new Movement(uuid(row, "id"), uuid(row, "movement"), at, List.copyOf(received));
    }

    static long version(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < 1) throw unavailable();
        return value.asLong();
    }

    static UUID uuid(JsonNode row, String field) {
        var raw = row.get(field).asString();
        var id = UUID.fromString(raw);
        if (id.equals(new UUID(0, 0)) || !id.toString().equals(raw)) throw unavailable();
        return id;
    }

    static void exact(JsonNode row, String... fields) {
        if (row == null || !row.isObject() || !row.propertyNames().equals(Set.of(fields))) throw unavailable();
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("HANDBACK_RECEIPT_UNAVAILABLE");
    }
}
