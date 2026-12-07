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

/** Unwired owning metadata reader; no private cross-module SQL or recipient authority. */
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
    @Override public Shipment whole(Access access,UUID shipmentId,Set<UUID> sourceParcels){
        var before=read(access,shipmentId,sourceParcels);Object resource=physical(access);
        var holder=(ConnectionHolder)resource;var connection=holder.getConnection();var thread=Thread.currentThread();
        try{
            var parcels=jdbc.query("SELECT id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id LIMIT 201",(r,n)->r.getObject(1,UUID.class),shipmentId);
            var created=jdbc.query("SELECT created_at FROM orders.pilot_shipment WHERE id=?",(r,n)->r.getTimestamp(1)==null?null:r.getTimestamp(1).toInstant(),shipmentId);
            if(parcels.isEmpty()||parcels.size()>200||parcels.stream().anyMatch(p->!id(p))||new HashSet<>(parcels).size()!=parcels.size()
                ||!parcels.containsAll(sourceParcels)||created.size()!=1||created.getFirst()==null)throw new Unavailable();
            var after=read(access,shipmentId,sourceParcels);
            if(!before.equals(after)||Thread.currentThread()!=thread||physical(access)!=resource||holder.getConnection()!=connection)throw new Unavailable();
            return new Shipment(before,Set.copyOf(parcels),created.getFirst());
        }catch(DataAccessException unavailable){throw new Unavailable();}
    }
    private static boolean id(UUID value){return value!=null&&!value.equals(new UUID(0,0));}
    @Override public Scope read(Access access,UUID shipmentId,Set<UUID> parcelIds){
        Object resource=physical(access);
        if(!id(shipmentId)||parcelIds==null||parcelIds.isEmpty()||parcelIds.size()>200||parcelIds.stream().anyMatch(p->!id(p)))
            throw new IllegalArgumentException("NOTICE_SHIPMENT_BINDING_INVALID");
        var exact=Set.copyOf(parcelIds);access.requireCurrent(resource,shipmentId,exact);
        try{
        var scopes=jdbc.query("SELECT owner_type,owner_id,organization_id,facility_id FROM orders.pilot_shipment WHERE id=? AND booking_state='CONFIRMED'",(r,n)->{
            String kind=r.getString(1);UUID owner=r.getObject(2,UUID.class),org=r.getObject(3,UUID.class),facility=r.getObject(4,UUID.class);
            if("PERSONAL".equals(kind)&&id(owner)&&org==null&&facility==null)return new Scope(shipmentId,OwnerKind.PERSONAL,owner,null,null);
            if("BUSINESS".equals(kind)&&owner==null&&id(org)&&(facility==null||id(facility)))return new Scope(shipmentId,OwnerKind.BUSINESS,null,org,facility);
            throw new Unavailable();
        },shipmentId);
        if(scopes.size()!=1)throw new Unavailable();
        var args=new ArrayList<Object>();args.add(shipmentId);args.addAll(exact);
        var found=jdbc.query("SELECT id FROM orders.pilot_parcel WHERE shipment_id=? AND id IN ("+String.join(",",Collections.nCopies(exact.size(),"?"))+")",(r,n)->r.getObject(1,UUID.class),args.toArray());
        if(found.size()!=exact.size()||!new HashSet<>(found).equals(exact))throw new Unavailable();
        if(physical(access)!=resource)throw new Unavailable();access.requireCurrent(resource,shipmentId,exact);
        return scopes.getFirst();
        }catch(DataAccessException unavailable){throw new Unavailable();}
    }
}
