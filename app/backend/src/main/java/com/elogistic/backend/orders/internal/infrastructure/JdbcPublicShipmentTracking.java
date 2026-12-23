package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.api.PublicShipmentTracking.*;
import java.time.Instant;
import java.util.*;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Reuses genuine Orders Booking/Station facts; no inferred Network/Delivery event. */
public final class JdbcPublicShipmentTracking implements PublicShipmentTracking {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final PilotHandling handling;
    private final boolean enabled;
    public JdbcPublicShipmentTracking(DataSource source,PilotHandling handling,boolean enabled){
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);
        this.handling=Objects.requireNonNull(handling);this.enabled=enabled;
    }
    private void joined(){
        if(!enabled || !TransactionSynchronizationManager.isActualTransactionActive()
            || !TransactionSynchronizationManager.hasResource(source))throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);
    }
    // V62 generates an opaque reference for every shipment. Only approved customer types may publish it.
    private static final String PUBLIC_OWNER_FILTER = " AND owner_type IN ('PERSONAL','BUSINESS')";

    private Reference reference(UUID id, String ownerType){
        var rows=jdbc.query("SELECT public_tracking_reference FROM orders.pilot_shipment WHERE id=? AND owner_type=?",
            (r,n)->r.getString(1),id,ownerType);
        if(rows.size()!=1 || !valid(rows.getFirst()))throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);
        return new Reference(rows.getFirst());
    }
    @Override public Reference personalReference(ShippingDrafts.Access access,UUID id){
        access.requireCurrent();joined();handling.self(access,id);var result=reference(id,"PERSONAL");access.requireCurrent();return result;
    }
    @Override public Reference businessReference(BusinessPreparations.Access access,UUID id){
        access.requireCurrent();joined();handling.businessSelf(access,id);var result=reference(id,"BUSINESS");access.requireCurrent();return result;
    }
    private static boolean valid(String reference){return reference!=null && reference.matches("APT-[0-9a-f]{64}");}
    private record Shipment(UUID id,Instant bookedAt){}
    private record SourceEvent(UUID id,String type,Instant occurredAt){}
    @Override public View lookup(String reference){
        joined();
        if(!TransactionSynchronizationManager.isCurrentTransactionReadOnly())throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);
        if(!valid(reference))throw new Failure(Code.LOOKUP_NOT_FOUND);
        var rows=jdbc.query("SELECT id,created_at FROM orders.pilot_shipment WHERE public_tracking_reference=?" + PUBLIC_OWNER_FILTER,
            (r,n)->new Shipment(r.getObject(1,UUID.class),r.getTimestamp(2).toInstant()),reference);
        if(rows.isEmpty())throw new Failure(Code.LOOKUP_NOT_FOUND);
        if(rows.size()!=1)throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);
        var shipment=rows.getFirst();
        var expected=new HashSet<>(jdbc.query("SELECT id FROM orders.pilot_parcel WHERE shipment_id=?",
            (r,n)->r.getObject(1,UUID.class),shipment.id()));
        var events=jdbc.query("SELECT id,event_type,occurred_at FROM orders.pilot_tracking_event WHERE shipment_id=? ORDER BY occurred_at,id",
            (r,n)->new SourceEvent(r.getObject(1,UUID.class),r.getString(2),r.getTimestamp(3).toInstant()),shipment.id());
        if(expected.isEmpty() || events.size()>1)throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);
        List<Milestone> milestones=new ArrayList<>();
        milestones.add(new Milestone(MilestoneType.BOOKING_CONFIRMED,shipment.bookedAt()));
        var accepted=jdbc.query("SELECT event_id,parcel_id FROM orders.pilot_parcel_event WHERE shipment_id=?",
            (r,n)->Map.entry(r.getObject(1,UUID.class),r.getObject(2,UUID.class)),shipment.id());
        if(events.isEmpty()){
            if(!accepted.isEmpty())throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);
            return new View("PUBLIC_TRACKING_1",Progress.BOOKED,milestones,true);
        }
        var event=events.getFirst();
        if(!"CARRIER_ACCEPTED_AT_STATION".equals(event.type()) || event.occurredAt().isBefore(shipment.bookedAt())
            || accepted.size()!=expected.size() || accepted.stream().anyMatch(p->!event.id().equals(p.getKey()))
            || !expected.equals(new HashSet<>(accepted.stream().map(Map.Entry::getValue).toList())))
            throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);
        milestones.add(new Milestone(MilestoneType.STATION_ACCEPTED,event.occurredAt()));
        return new View("PUBLIC_TRACKING_1",Progress.AT_STATION,milestones,true);
    }
    private record Binding(UUID shipmentId,Set<UUID> parcelIds){}
    private Binding binding(String reference){
        var rows=jdbc.query("SELECT id FROM orders.pilot_shipment WHERE public_tracking_reference=? AND booking_state='CONFIRMED'" + PUBLIC_OWNER_FILTER,(r,n)->r.getObject(1,UUID.class),reference);
        if(rows.size()!=1)throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);
        var parcels=jdbc.query("SELECT id FROM orders.pilot_parcel WHERE shipment_id=?",(r,n)->r.getObject(1,UUID.class),rows.getFirst());
        if(parcels.isEmpty()||parcels.size()>200||new HashSet<>(parcels).size()!=parcels.size())throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);
        return new Binding(rows.getFirst(),Set.copyOf(parcels));
    }
    private ConnectionHolder retainedPhysical(){
        joined();Object resource=TransactionSynchronizationManager.getResource(source);
        if(!TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED)
            ||!(resource instanceof ConnectionHolder holder))throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);
        try{if(holder.getConnection().getAutoCommit()||holder.getConnection().getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);}
        catch(SQLException failed){throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);}
        return holder;
    }
    @Override public View lookup(String reference,RetainedMilestones retained){
        return retained(reference,retained,2);
    }
    @Override public View lookupLifecycle(String reference,RetainedMilestones retained){
        return retained(reference,retained,3);
    }
    @Override public View lookupDelivery(String reference,RetainedMilestones retained){return retained(reference,retained,4);}
    private View retained(String reference,RetainedMilestones retained,int version){
        boolean lifecycle=version>=3,delivery=version==4;
        // Existing V1 validation/unknown-reference behavior precedes any source
        // lookup. Its repeatable-read foundation behavior remains unchanged.
        View before=lookup(reference);var physical=retainedPhysical();var connection=physical.getConnection();
        if(before.progress()==Progress.BOOKED)return before;
        Objects.requireNonNull(retained);var scope=binding(reference);
        var added=retained.read(physical,scope.shipmentId(),scope.parcelIds(),before.milestones().getLast().occurredAt());
        var allowed=delivery?Set.of(MilestoneType.HANDOVER_RECORDED,MilestoneType.DEPARTURE_RECORDED,MilestoneType.ARRIVAL_RECORDED,MilestoneType.RECEIVING_RECORDED,MilestoneType.DELIVERY_CONFIRMED):lifecycle?Set.of(MilestoneType.HANDOVER_RECORDED,MilestoneType.DEPARTURE_RECORDED,MilestoneType.ARRIVAL_RECORDED,MilestoneType.RECEIVING_RECORDED):Set.of(MilestoneType.HANDOVER_RECORDED);
        if(added==null||added.size()>(delivery?5:lifecycle?4:1)||added.stream().anyMatch(m->m==null||!allowed.contains(m.type())||m.occurredAt()==null||m.occurredAt().isBefore(before.milestones().getLast().occurredAt()))
            ||added.stream().map(Milestone::type).distinct().count()!=added.size()
            ||delivery&&added.stream().anyMatch(m->m.type()==MilestoneType.DELIVERY_CONFIRMED)&&added.getLast().type()!=MilestoneType.DELIVERY_CONFIRMED
            ||retainedPhysical()!=physical||physical.getConnection()!=connection||!scope.equals(binding(reference))||!before.equals(lookup(reference)))throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);
        if(added.isEmpty())return before;
        var milestones=new ArrayList<>(before.milestones());milestones.addAll(added);
        return new View("PUBLIC_TRACKING_"+version,delivery&&added.getLast().type()==MilestoneType.DELIVERY_CONFIRMED?Progress.DELIVERED:lifecycle?Progress.MOVEMENT_RECORDED:Progress.HANDOVER_RECORDED,milestones,before.simulation());
    }
}
