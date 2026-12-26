package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.RequestedReturns;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Objects;
import java.util.UUID;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit TEST composition. The independent DB-wide check runs inside T14_CURRENT in Dispatch.
 * Never accept a Shipment, Station, list of parcels or designation references from an HTTP client. */
public final class JdbcRequestedReturns implements RequestedReturns {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;

    public JdbcRequestedReturns(DataSource source, String environment, BooleanSupplier enabled) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source = Objects.requireNonNull(source);
        this.enabled = Objects.requireNonNull(enabled);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public <T> T withRequest(Access access, Revision action, Function<View,T> work) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            var thread = Thread.currentThread();
            var connection = holder.getConnection();
            verify(thread,holder,connection);
            var actor = access.requireDecider(holder,action);
            verify(thread,holder,connection);
            if (actor == null || actor.equals(new UUID(0,0))) throw unavailable();
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||?::text,0))",
                    (rs,n) -> 0, action.id());
            var original = load(action,actor);
            Runnable check = () -> {
                verify(thread,holder,connection);
                if (!original.equals(load(action,actor))) throw unavailable();
            };
            final class Locked implements View {
                boolean active = true;
                boolean used;
                @Override public Selection requireCurrent(Object physical) {
                    if (!active || Thread.currentThread()!=thread) throw unavailable();
                    try {
                        verify(thread,holder,connection);
                        if (physical!=holder || !actor.equals(access.requireDecider(holder,action))) throw unavailable();
                        check.run();
                        used = true;
                        return original;
                    } catch (RuntimeException | Error failure) {
                        holder.setRollbackOnly();
                        throw failure;
                    }
                }
            }
            var view = new Locked();
            try {
                var result = work.apply(view);
                if (!view.used) throw unavailable();
                view.requireCurrent(holder);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) { check.run(); }
                });
                return result;
            } finally { view.active = false; }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    @Override public UUID receiptStation(Access access,Revision action) {
        if(!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || action==null || action.version()!=1)throw unavailable();
        try {
            var thread=Thread.currentThread();var connection=holder.getConnection();
            verify(thread,holder,connection);
            var actor=Objects.requireNonNull(access.requireDecider(holder,action));
            var station=receiptStation(action,actor);
            Runnable current=()->{
                verify(thread,holder,connection);
                if(!actor.equals(access.requireDecider(holder,action)) || !station.equals(receiptStation(action,actor)))throw unavailable();
            };
            current.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly){
                    // The issuer retains session/duty privately; its public admission has expired here.
                    verify(thread,holder,connection);
                    if(readOnly || !station.equals(receiptStation(action,actor)))throw unavailable();
                }
            });
            return station;
        }catch(RuntimeException|Error failure){holder.setRollbackOnly();throw failure;}
    }
    private UUID receiptStation(Revision action,UUID actor) {
        return jdbc.query("""
                SELECT i.parcel_id,h.station_id FROM orders.shipment_action_revision a
                JOIN orders.shipment_action_item i ON i.revision_id=a.revision_id AND i.shipment_id=a.shipment_id
                LEFT JOIN orders.handback_request_item b ON b.parcel_id=i.parcel_id AND b.shipment_id=i.shipment_id
                LEFT JOIN orders.handback_request h ON h.id=b.request_id AND h.shipment_id=b.shipment_id
                WHERE a.action_id=? AND a.revision=1 AND a.kind='RETURN' AND a.decision='REQUESTED'
                  AND a.requester_id<>? AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                ORDER BY i.parcel_id
                """,rs->{
            UUID station=null;var seen=new HashSet<UUID>();
            while(rs.next()) {
                var site=rs.getObject(2,UUID.class);
                if(site==null || !seen.add(rs.getObject(1,UUID.class)) || station!=null && !station.equals(site))throw unavailable();
                station=site;
            }
            if(station==null)throw unavailable();return station;
        },action.id(),actor);
    }

    @Override public Optional<com.elogistic.backend.orders.api.ReturnApprovals.Receipt> currentApproval(Access access,Revision action) {
        receiptStation(access,action);
        var holder=(ConnectionHolder)TransactionSynchronizationManager.getResource(source);
        try {
            var thread=Thread.currentThread();var connection=holder.getConnection();
            var actor=Objects.requireNonNull(access.requireDecider(holder,action));
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||?::text,0))",
                    (rs,n)->0,action.id());
            var original=currentApproval(action,actor);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    verify(thread,holder,connection);
                    if(readOnly || !original.equals(currentApproval(action,actor)))throw unavailable();
                }
            });
            access.requireDecider(holder,action);verify(thread,holder,connection);
            return original;
        }catch(RuntimeException|Error failure){holder.setRollbackOnly();throw failure;}
    }
    private Optional<com.elogistic.backend.orders.api.ReturnApprovals.Receipt> currentApproval(Revision action,UUID actor) {
        return jdbc.query("""
                SELECT revision,revision_id,recorded_at,decision,actor_id,requester_id,
                       xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid AS committed
                  FROM orders.shipment_action_revision WHERE action_id=? AND kind='RETURN'
                 ORDER BY revision DESC LIMIT 1
                """,rs->{
            if(!rs.next() || !rs.getBoolean("committed") || actor.equals(rs.getObject("requester_id",UUID.class)))throw unavailable();
            long revision=rs.getLong("revision");
            if(revision==1 && "REQUESTED".equals(rs.getString("decision")))return Optional.empty();
            if(revision!=2 || !"APPROVED".equals(rs.getString("decision")) || !actor.equals(rs.getObject("actor_id",UUID.class)))throw unavailable();
            return Optional.of(new com.elogistic.backend.orders.api.ReturnApprovals.Receipt(new Revision(action.id(),2),
                    rs.getObject("revision_id",UUID.class),rs.getTimestamp("recorded_at").toInstant()));
        },action.id());
    }

    private Selection load(Revision action, UUID actor) {
        // Use outer joins so a missing designation cannot silently shrink the authenticated set.
        return jdbc.query("""
                SELECT a.shipment_id, i.parcel_id, h.id AS designation, h.revision, h.station_id
                FROM orders.shipment_action_revision a
                JOIN orders.shipment_action_item i ON i.revision_id=a.revision_id AND i.shipment_id=a.shipment_id
                LEFT JOIN orders.handback_request_item b ON b.shipment_id=i.shipment_id AND b.parcel_id=i.parcel_id
                    AND b.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                LEFT JOIN orders.handback_request h ON h.id=b.request_id AND h.shipment_id=b.shipment_id
                    AND h.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                WHERE a.action_id=? AND a.revision=? AND a.kind='RETURN' AND a.decision='REQUESTED'
                    AND a.requester_id<>? AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                    AND NOT EXISTS (SELECT FROM orders.shipment_action_revision next
                                    WHERE next.action_id=a.action_id AND next.revision>a.revision
                                      AND NOT (next.xmin IS NOT DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                                          AND next.actor_id=? AND next.shipment_id=a.shipment_id
                                          AND next.requester_id=a.requester_id AND next.revision=2
                                          AND next.kind='RETURN' AND next.decision='APPROVED'))
                ORDER BY i.parcel_id
                """, rs -> {
            if (!rs.next()) throw unavailable();
            UUID shipment = rs.getObject("shipment_id",UUID.class);
            UUID station = rs.getObject("station_id",UUID.class);
            var items = new ArrayList<Item>();
            var seen = new HashSet<UUID>();
            do {
                var parcel = rs.getObject("parcel_id",UUID.class);
                var designation = rs.getObject("designation",UUID.class);
                if (station == null || designation == null || !seen.add(parcel)
                        || !shipment.equals(rs.getObject("shipment_id",UUID.class))
                        || !station.equals(rs.getObject("station_id",UUID.class))) throw unavailable();
                items.add(new Item(parcel, new Revision(designation,rs.getLong("revision"))));
            } while (rs.next());
            return new Selection(action,shipment,station,items);
        }, action.id(), action.version(), actor, actor);
    }

    private void verify(Thread thread, ConnectionHolder holder, Connection connection) {
        if (Thread.currentThread()!=thread || !enabled.getAsBoolean()
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.getResource(source)!=holder || holder.isRollbackOnly()
                || holder.getConnection()!=connection) throw unavailable();
        try {
            if (connection.getAutoCommit() || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (java.sql.SQLException failure) { throw unavailable(); }
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("RETURN_REQUEST_UNAVAILABLE"); }
}
