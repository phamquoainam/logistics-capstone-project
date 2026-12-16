package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Choice;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Operation;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import java.util.*;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** V89 immutable ASSIGN. Address is confined to one live detail response. */
public final class JdbcPickupTask {
    private final DataSource source;
    private final String environment;
    private final JdbcStationReceivingScope stations;
    private final PickupRequestReads orders;
    private final Supplier<Optional<String>> policy;
    private final JdbcTemplate jdbc;

    JdbcPickupTask(DataSource source, String environment, JdbcStationReceivingScope stations,
                   PickupRequestReads orders, Supplier<Optional<String>> policy) {
        this.source = source;
        this.environment = environment;
        this.stations = stations;
        this.orders = orders;
        this.policy = policy;
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    public record Parcel(UUID parcelId, UUID scanId) {}
    public record Detail(Ref assignment, UUID stationId, UUID shipmentId, Slot slot,
                         List<Parcel> parcels, PickupAddress pickupAddress) {
        public Detail {
            parcels = List.copyOf(parcels);
            Objects.requireNonNull(pickupAddress);
        }
        @Override public String toString() { return "PickupDetail[redacted]"; }
    }

    record Locator(UUID courier, UUID dispatcher, Ref assignment, Ref request, Ref station,
                   UUID shipment, String fingerprint) {
        void require(UUID actor, Ref expected, Locator observed) {
            if (!courier.equals(actor) || !assignment.equals(expected) || !equals(observed)) throw new ScopeChanged();
        }
        void requireLoad(String environment, Snapshot locked) {
            if (!request.equals(locked.request()) || !station.equals(locked.station())
                    || !shipment.equals(locked.booking().shipmentId())) throw new ScopeChanged();
            var choice = new Choice(dispatcher, station.id(), courier, locked);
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
        version();
        if (access == null || id == null || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || holder.isRollbackOnly()) throw new ScopeChanged();
        access.requireCurrent(holder);
        var actor = access.accountId();
        var locator = find(actor, id);
        access.requireCurrent(holder);
        locator.require(access.accountId(), locator.assignment(), locator);
        return locator;
    }

    private Locator find(UUID actor, UUID id) {
        var rows = jdbc.query("""
                SELECT dispatcher_id,assignment_version,request_id,request_revision,station_id,station_version,
                       shipment_id,fingerprint
                  FROM dispatch.pickup_assignment
                 WHERE assignment_id=? AND courier_id=? AND kind='ASSIGN' AND xmin<>pg_current_xact_id()::xid
                """, (r,n) -> new Locator(actor, r.getObject(1, UUID.class), new Ref(id, r.getLong(2)),
                        new Ref(r.getObject(3, UUID.class), r.getLong(4)), new Ref(r.getObject(5, UUID.class), r.getLong(6)),
                        r.getObject(7, UUID.class), HexFormat.of().formatHex(r.getBytes(8))), id, actor);
        if (rows.size() != 1) throw new ScopeChanged();
        return rows.getFirst();
    }

    Detail detail(CourierAccess access, UUID id) {
        var locator = locate(access, id);
        var op = Operation.PICKUP_TASK_READ;
        return stations.pickupTask(access, locator.station.id(), op, (resource, actor, scope) -> {
            var gate = new DetailGate(resource, access, actor, scope, locator);
            gate.check(resource);
            locator.require(actor, locator.assignment, find(actor, id));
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
