package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.ShipmentNoticeBindings;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Owning metadata reader; no private cross-module SQL or recipient authority. */
public final class JdbcShipmentNoticeBindings implements ShipmentNoticeBindings {
    private final DataSource source;private final JdbcTemplate jdbc;private final boolean enabled;
    public JdbcShipmentNoticeBindings(DataSource source,boolean enabled){this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);this.enabled=enabled;}
    private Object physical(Access access){
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!enabled||access==null||!TransactionSynchronizationManager.isActualTransactionActive()
            ||!(resource instanceof ConnectionHolder holder))throw new Unavailable();
        try{if(holder.getConnection().getAutoCommit()||holder.getConnection().getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw new Unavailable();}
        catch(SQLException unavailable){throw new Unavailable();}
        return resource;
    }
    @Override public Shipment whole(Access access, UUID shipmentId, Set<UUID> sourceParcels) {
        Scope before = read(access, shipmentId, sourceParcels);
        Object resource = physical(access);
        var holder = (ConnectionHolder) resource;
        var connection = holder.getConnection();
        var thread = Thread.currentThread();
        try {
            // Only expand after verifying the source subset. Read the timestamp and
            // all immutable parcel IDs in the same READ COMMITTED statement snapshot.
            Shipment whole = jdbc.query("""
                    SELECT s.created_at, p.id
                    FROM orders.pilot_shipment s JOIN orders.pilot_parcel p ON p.shipment_id = s.id
                    WHERE s.id = ? AND s.booking_state = 'CONFIRMED'
                    ORDER BY p.id LIMIT 201
                    """, rows -> {
                if (!rows.next()) throw new Unavailable();
                var created = rows.getTimestamp(1);
                if (created == null) throw new Unavailable();
                var parcels = new HashSet<UUID>();
                do {
                    UUID parcel = rows.getObject(2, UUID.class);
                    if (!id(parcel) || !parcels.add(parcel) || parcels.size() > 200) throw new Unavailable();
                } while (rows.next());
                if (!parcels.containsAll(sourceParcels)) throw new Unavailable();
                return new Shipment(before, parcels, created.toInstant());
            }, shipmentId);
            Scope after = read(access, shipmentId, sourceParcels);
            if (!before.equals(after) || Thread.currentThread() != thread || physical(access) != resource
                    || holder.getConnection() != connection || whole == null) throw new Unavailable();
            return whole;
        } catch (DataAccessException failure) {
            throw new Unavailable();
        }
    }
    private static boolean id(UUID value){return value!=null&&!value.equals(new UUID(0,0));}
    @Override public Scope read(Access access,UUID shipmentId,Set<UUID> parcelIds){
        Object resource=physical(access);
        if(!id(shipmentId)||parcelIds==null||parcelIds.isEmpty()||parcelIds.size()>200||parcelIds.stream().anyMatch(p->!id(p)))
            throw new IllegalArgumentException("NOTICE_SHIPMENT_BINDING_INVALID");
        var exact=Set.copyOf(parcelIds);access.requireCurrent(resource,shipmentId,exact);
        try{
            var args = new ArrayList<Object>();
            args.add(shipmentId);
            args.addAll(exact);
            String placeholders = String.join(",", Collections.nCopies(exact.size(), "?"));
            Scope scope = jdbc.query("""
                    SELECT s.owner_type, s.owner_id, s.organization_id, s.facility_id, p.id
                    FROM orders.pilot_shipment s JOIN orders.pilot_parcel p ON p.shipment_id = s.id
                    WHERE s.id = ? AND s.booking_state = 'CONFIRMED' AND p.id IN (""" + placeholders + ")",
                    rows -> {
                if (!rows.next()) throw new Unavailable();
                String kind = rows.getString(1);
                UUID owner = rows.getObject(2, UUID.class);
                UUID org = rows.getObject(3, UUID.class);
                UUID facility = rows.getObject(4, UUID.class);
                var found = new HashSet<UUID>();
                do {
                    if (!found.add(rows.getObject(5, UUID.class))) throw new Unavailable();
                } while (rows.next());
                if (!found.equals(exact)) throw new Unavailable();
                if ("PERSONAL".equals(kind) && id(owner) && org == null && facility == null)
                    return new Scope(shipmentId, OwnerKind.PERSONAL, owner, null, null);
                if ("BUSINESS".equals(kind) && owner == null && id(org) && (facility == null || id(facility)))
                    return new Scope(shipmentId, OwnerKind.BUSINESS, null, org, facility);
                throw new Unavailable();
            }, args.toArray());
            if (scope == null || physical(access) != resource) throw new Unavailable();
            access.requireCurrent(resource, shipmentId, exact);
            return scope;
        } catch (DataAccessException failure) {
            throw new Unavailable();
        }
    }
}
