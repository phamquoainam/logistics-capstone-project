package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads.DropOff;
import com.elogistic.backend.orders.api.ReturnHandoverReads.Pickup;
import com.elogistic.backend.orders.api.ReturnRoutingReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Isolated T14 composition. Orders owns the disposition, Dispatch retains the physical guards. */
public final class JdbcReturnRoutingReads implements ReturnRoutingReads {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;

    public JdbcReturnRoutingReads(DataSource source, String environment, BooleanSupplier enabled) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source = Objects.requireNonNull(source);
        this.enabled = Objects.requireNonNull(enabled);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public <T> T withCurrent(Access access, Selection selected, Function<View,T> work) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            var owner = Thread.currentThread();
            var connection = holder.getConnection();
            Runnable bound = () -> {
                if (Thread.currentThread()!=owner || !enabled.getAsBoolean()
                        || !TransactionSynchronizationManager.isActualTransactionActive()
                        || !TransactionSynchronizationManager.isSynchronizationActive()
                        || TransactionSynchronizationManager.getResource(source)!=holder
                        || holder.isRollbackOnly() || holder.getConnection()!=connection) throw unavailable();
                try {
                    if (connection.getAutoCommit() || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                        throw unavailable();
                } catch (java.sql.SQLException failure) { throw unavailable(); }
            };
            bound.run();
            access.requireCurrent(holder,selected);
            var planner = planner(access,holder,selected);
            bound.run();
            var ref = selected.authorization();
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||?::text,0))",
                    (rs,n) -> 0,ref.id());
            var frozen = parcels(selected);
            // Take locks in PostgreSQL UUID order from persisted facts, before taking a new snapshot.
            for (var parcel : frozen) {
                jdbc.query("SELECT pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||?::text,0))",
                        (rs,n) -> 0,parcel.parcelId());
                jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||?::text,0))",
                        (rs,n) -> 0,parcel.parcelId());
            }
            var original = load(selected,planner);
            if (!original.route().selection().parcels().equals(frozen)) throw unavailable();
            Runnable verify = () -> {
                bound.run();
                if (!original.equals(load(selected,planner))) throw unavailable();
            };
            var result = project(holder,selected,access,planner,original,verify,work);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { verify.run(); }
            });
            return result;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private static UUID planner(Access access,Object resource,Selection selection) {
        var actor = access.plannerId(resource,selection);
        if (actor == null || actor.equals(new UUID(0,0))) throw unavailable();
        return actor;
    }

    record Evidence(Route route, List<Handback> handbacks, UUID decider) {
        Evidence {
            if (decider == null || decider.equals(new UUID(0,0))) throw unavailable();
            handbacks = List.copyOf(handbacks);
            if (!route.selection().parcels().equals(handbacks.stream().map(Handback::parcel).toList()))
                throw unavailable();
        }
        @Override public String toString() { return "ReturnRouteEvidence[redacted]"; }
    }

    static <T> T project(Object resource, Selection selected, Access access, UUID issued, Evidence evidence,
                         Runnable verify, Function<View,T> work) {
        var route=evidence.route();
        if (!selected.equals(route.selection()) || evidence.decider().equals(issued)
                || !planner(access,resource,selected).equals(issued)) throw unavailable();
        var owner = Thread.currentThread();
        final class Locked implements View {
            boolean open = true, used;
            @Override public Route requireCurrent(Object actual, Selection expected) {
                if (!open || Thread.currentThread()!=owner || actual!=resource || !selected.equals(expected))
                    throw unavailable();
                access.requireCurrent(resource,selected);
                if (!planner(access,resource,selected).equals(issued)) throw unavailable();
                verify.run();
                access.requirePlanning(resource,route,evidence.handbacks());
                access.requireCurrent(resource,selected);
                if (!planner(access,resource,selected).equals(issued)) throw unavailable();
                verify.run();
                used = true;
                return route;
            }
        }
        var view = new Locked();
        try {
            var value = work.apply(view);
            if (!view.used) throw unavailable();
            view.requireCurrent(resource,selected);
            return value;
        } finally { view.open=false; }
    }

    private List<Binding> parcels(Selection selected) {
        return jdbc.query("""
                SELECT i.parcel_id,i.shipment_id
                  FROM orders.shipment_action_revision a
                  JOIN orders.shipment_action_item i ON i.revision_id=a.revision_id
                 WHERE a.action_id=? AND a.revision=? AND a.shipment_id=?
                   AND a.kind='RETURN' AND a.decision='APPROVED'
                   AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                 ORDER BY i.parcel_id
                """,(rs,n) -> new Binding(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)),
                selected.authorization().id(),selected.authorization().version(),selected.shipmentId());
    }

    private Evidence load(Selection selected, UUID planner) {
        var reference=selected.authorization();
        // Keep the full request count. An inner join that loses even one parcel must fail.
        return jdbc.query("""
                SELECT a.actor_id,a.source_ref,a.source_version,s.quote_id,a.origin_kind,a.origin_ref,a.origin_version,
                    h.id AS designation_id,h.revision AS designation_version,i.handback_receipt_ref,
                    i.parcel_id,(SELECT count(*) FROM orders.shipment_action_item x WHERE x.revision_id=p.revision_id) requested,
                    (SELECT count(*) FROM orders.shipment_action_item x WHERE x.revision_id=a.revision_id) decided
                FROM orders.shipment_action_revision a
                JOIN orders.shipment_action_revision p ON p.action_id=a.action_id AND p.revision=1
                JOIN orders.shipment_action_item i ON i.revision_id=a.revision_id AND i.shipment_id=a.shipment_id
                JOIN orders.shipment_action_item j ON j.revision_id=p.revision_id AND j.parcel_id=i.parcel_id
                   AND j.restriction_revision=i.restriction_revision AND i.previous_decision_ref=j.revision_id
                JOIN orders.handback_request_item b ON (b.shipment_id,b.parcel_id)=(i.shipment_id,i.parcel_id)
                JOIN orders.handback_request h ON h.id=b.request_id AND h.shipment_id=i.shipment_id
                JOIN orders.failed_delivery_disposition d ON d.request_id=h.id AND d.attempt_id=b.attempt_id
                   AND d.source_id=b.source_id AND d.kind='HANDBACK'
                JOIN orders.failed_delivery_source f ON f.id=b.source_id AND f.environment='TEST'
                JOIN orders.pilot_shipment s ON s.id=a.shipment_id AND s.booking_state='CONFIRMED'
                   AND coalesce(s.draft_id,s.organization_preparation_id)=a.source_ref AND s.draft_version=a.source_version
                JOIN orders.delivery_restriction_revision r ON r.parcel_id=i.parcel_id AND r.shipment_id=i.shipment_id
                   AND r.revision=i.restriction_revision AND r.booking_operation_key=a.current_booking_ref
                JOIN orders.terminal_delivery_revision t ON t.parcel_id=i.parcel_id AND t.shipment_id=i.shipment_id
                   AND t.booking_operation_key=a.current_booking_ref
                JOIN orders.terminal_delivery_source ts ON ts.reference=t.source_reference
                   AND ts.environment='TEST' AND ts.schema_version='TERMINAL_DELIVERY_SOURCE_1'
                   AND ts.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND ts.policy_version='1'
                WHERE a.action_id=? AND a.revision=? AND a.shipment_id=? AND a.revision=2
                  AND a.kind='RETURN' AND a.decision='APPROVED' AND a.actor_id<>a.requester_id AND a.actor_id<>?
                  AND p.decision='REQUESTED' AND p.reason_code='FAILED_DELIVERY' AND p.actor_id=p.requester_id
                  AND (p.shipment_id,p.kind,p.requester_id,p.current_booking_ref,p.source_ref,p.source_version,
                       p.origin_kind,p.origin_ref,p.origin_version) =
                      (a.shipment_id,a.kind,a.requester_id,a.current_booking_ref,a.source_ref,a.source_version,
                       a.origin_kind,a.origin_ref,a.origin_version)
                  AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND i.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND p.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND j.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND b.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND h.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND d.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND f.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND r.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND t.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND ts.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND i.handback_receipt_ref IS NOT NULL
                  AND i.handback_receipt_ref<>'00000000-0000-0000-0000-000000000000'::uuid
                  AND r.policy_reference='M3-OPS09A-LOCAL-20261204' AND r.policy_version='1'
                  AND r.restriction_disposition='CLEAR' AND r.hold_disposition='CLEAR'
                  AND r.cancellation_disposition='CLEAR' AND r.return_disposition='CLEAR'
                  AND t.observation='NONE' AND t.revision=1
                  AND NOT EXISTS (SELECT FROM orders.shipment_action_revision n WHERE n.action_id=a.action_id AND n.revision>a.revision)
                  AND NOT EXISTS (SELECT FROM orders.delivery_restriction_revision n WHERE n.parcel_id=i.parcel_id AND n.revision>r.revision)
                  AND NOT EXISTS (SELECT FROM orders.terminal_delivery_revision n WHERE n.parcel_id=i.parcel_id AND n.revision>t.revision)
                  AND NOT EXISTS (SELECT FROM orders.delivery_attempt d WHERE d.parcel_id=i.parcel_id)
                  AND NOT EXISTS (SELECT FROM orders.delivery_pod_evidence e WHERE e.parcel_id=i.parcel_id)
                ORDER BY i.parcel_id
                """,rs -> {
            if (!rs.next()) throw unavailable();
            var decider=rs.getObject("actor_id",UUID.class);
            var origin=new Revision(rs.getObject("origin_ref",UUID.class),rs.getLong("origin_version"));
            var route=new Route(selected,new Revision(rs.getObject("source_ref",UUID.class),rs.getLong("source_version")),
                    rs.getObject("quote_id",UUID.class),switch (rs.getString("origin_kind")) {
                case "DROP_OFF" -> new DropOff(origin);
                case "PICKUP" -> new Pickup(origin);
                default -> throw unavailable();
            });
            int index=0;
            var items=selected.parcels();
            var handbacks = new ArrayList<Handback>();
            do {
                if (index>=items.size() || rs.getLong("requested")!=items.size() || rs.getLong("decided")!=items.size()
                        || !items.get(index).parcelId().equals(rs.getObject("parcel_id",UUID.class))) throw unavailable();
                handbacks.add(new Handback(items.get(index++),new Revision(rs.getObject("designation_id",UUID.class),
                        rs.getLong("designation_version")),rs.getObject("handback_receipt_ref",UUID.class)));
            } while (rs.next());
            if (index!=items.size()) throw unavailable();
            return new Evidence(route,handbacks,decider);
        },reference.id(),reference.version(),selected.shipmentId(),planner);
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("RETURN_ROUTE_UNAVAILABLE");
    }
}
