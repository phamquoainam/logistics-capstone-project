package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.orders.api.PublicShipmentTracking;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Public projection only: no internal identity/site/Parcel/operation metadata
 * leaves this callback. It never becomes a private Shipment-read authority. */
public final class PublicLinehaulMilestones implements PublicShipmentTracking.RetainedMilestones {
    private final DataSource source;private final LinehaulOccurrences occurrences;private final boolean lifecycle;
    public PublicLinehaulMilestones(DataSource source,LinehaulOccurrences occurrences){this(source,occurrences,false);}
    public PublicLinehaulMilestones(DataSource source,LinehaulOccurrences occurrences,boolean lifecycle){this.source=Objects.requireNonNull(source);this.occurrences=Objects.requireNonNull(occurrences);this.lifecycle=lifecycle;}
    private record Event(UUID id,long position,UUID shipmentId,List<UUID> parcelIds,LinehaulOccurrences.LifecycleType type,Instant occurredAt,String siteCode,UUID tripId,UUID movementId,LinehaulOccurrences.CauseKind causeKind,UUID causeId){}
    private record Cause(LinehaulOccurrences.CauseKind kind,UUID id){}
    private record Page(List<Event> items,Long nextPosition){}
    private Page page(UUID shipment,long after){
        if(lifecycle){var page=occurrences.forShipmentLifecycle(shipment,after,50);return page==null?null:new Page(page.items().stream().map(e->e==null?null:new Event(e.id(),e.position(),e.shipmentId(),e.parcelIds(),e.type(),e.occurredAt(),e.siteCode(),e.tripId(),e.movementId(),e.causeKind(),e.causeId())).toList(),page.nextPosition());}
        var page=occurrences.forShipment(shipment,after,50);return page==null?null:new Page(page.items().stream().map(e->e==null?null:new Event(e.id(),e.position(),e.shipmentId(),e.parcelIds(),e.type()==LinehaulOccurrences.Type.HANDOVER_CONFIRMED?LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED:null,e.occurredAt(),e.siteCode(),e.tripId(),e.movementId(),LinehaulOccurrences.CauseKind.OUTBOUND_HANDOVER,e.movementId())).toList(),page.nextPosition());
    }
    private static PublicShipmentTracking.MilestoneType type(LinehaulOccurrences.LifecycleType type){return switch(type){
        case HANDOVER_CONFIRMED->PublicShipmentTracking.MilestoneType.HANDOVER_RECORDED;
        case DEPARTED->PublicShipmentTracking.MilestoneType.DEPARTURE_RECORDED;
        case ARRIVED->PublicShipmentTracking.MilestoneType.ARRIVAL_RECORDED;
        case RECEIVING_CONFIRMED->PublicShipmentTracking.MilestoneType.RECEIVING_RECORDED;
    };}
    private static PublicShipmentTracking.Failure unavailable(){return new PublicShipmentTracking.Failure(PublicShipmentTracking.Code.PUBLIC_TRACKING_UNAVAILABLE);}
    private static boolean id(UUID id){return id!=null&&!id.equals(new UUID(0,0));}
    private Connection physical(Object supplied){
        if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED)
            ||TransactionSynchronizationManager.getResource(source)!=supplied||!(supplied instanceof ConnectionHolder holder))throw unavailable();
        try{Connection connection=holder.getConnection();if(connection.getAutoCommit()||connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw unavailable();return connection;}
        catch(SQLException failed){throw unavailable();}
    }
    @Override public List<PublicShipmentTracking.Milestone> read(Object resource,UUID shipment,Set<UUID> parcelIds,Instant accepted){
        Connection physical=physical(resource);
        if(!id(shipment)||parcelIds==null||parcelIds.isEmpty()||parcelIds.size()>200||parcelIds.stream().anyMatch(p->!id(p))||accepted==null)throw unavailable();
        var exact=Set.copyOf(parcelIds);var seen=new HashSet<UUID>();var causes=new HashSet<Cause>();var latest=new EnumMap<LinehaulOccurrences.LifecycleType,Event>(LinehaulOccurrences.LifecycleType.class);long after=0;
        // A request-work bound, never a permanent route/event/product limit.
        // If exceeded, report unavailable rather than publish partial progress.
        for(int pageNumber=0;pageNumber<20;pageNumber++){
            Page page;
            try{page=page(shipment,after);}catch(LinehaulOccurrences.Unavailable failed){throw unavailable();}
            if(physical(resource)!=physical||page==null||page.items().size()>50)throw unavailable();
            long previous=after;
            for(var event:page.items()){
                if(event==null||!id(event.id())||!seen.add(event.id())||!shipment.equals(event.shipmentId())||event.position()<=previous||event.position()>9_007_199_254_740_991L
                    ||event.type()==null||!id(event.tripId())||!id(event.movementId())||!id(event.causeId())||!causes.add(new Cause(event.causeKind(),event.causeId()))||event.occurredAt()==null||event.occurredAt().isBefore(accepted)
                    ||event.siteCode()==null||!event.siteCode().matches("[A-Z0-9][A-Z0-9_-]{0,63}")
                    ||event.parcelIds().isEmpty()||new HashSet<>(event.parcelIds()).size()!=event.parcelIds().size()||!exact.containsAll(event.parcelIds()))throw unavailable();
                if(event.causeKind()!=switch(event.type()){
                    case HANDOVER_CONFIRMED->LinehaulOccurrences.CauseKind.OUTBOUND_HANDOVER;
                    case DEPARTED,ARRIVED->LinehaulOccurrences.CauseKind.TRANSPORT_EVENT;
                    case RECEIVING_CONFIRMED->LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT;
                })throw unavailable();
                previous=event.position();latest.put(event.type(),event);
            }
            if(page.nextPosition()!=null&&(page.items().size()!=50||page.nextPosition()!=previous))throw unavailable();
            if(page.nextPosition()==null){
                if(physical(resource)!=physical)throw unavailable();
                // Latest genuine fact per public activity type, in persisted causal
                // order. A subset receipt is activity, never whole-Shipment received.
                return latest.values().stream().sorted(Comparator.comparingLong(Event::position))
                    .map(e->new PublicShipmentTracking.Milestone(type(e.type()),e.occurredAt())).toList();
            }
            after=previous;
        }
        throw unavailable();
    }
}
