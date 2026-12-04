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
    private final DataSource source;private final LinehaulOccurrences occurrences;
    public PublicLinehaulMilestones(DataSource source,LinehaulOccurrences occurrences){this.source=Objects.requireNonNull(source);this.occurrences=Objects.requireNonNull(occurrences);}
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
        var exact=Set.copyOf(parcelIds);var seen=new HashSet<UUID>();var movements=new HashSet<UUID>();long after=0;Instant last=null;
        // A request-work bound, never a permanent route/event/product limit.
        // If exceeded, report unavailable rather than publish partial progress.
        for(int pageNumber=0;pageNumber<20;pageNumber++){
            LinehaulOccurrences.Page page;
            try{page=occurrences.forShipment(shipment,after,50);}catch(LinehaulOccurrences.Unavailable failed){throw unavailable();}
            if(physical(resource)!=physical||page==null||page.items().size()>50)throw unavailable();
            long previous=after;
            for(var event:page.items()){
                if(event==null||!id(event.id())||!seen.add(event.id())||!shipment.equals(event.shipmentId())||event.position()<=previous||event.position()>9_007_199_254_740_991L
                    ||event.type()!=LinehaulOccurrences.Type.HANDOVER_CONFIRMED||!id(event.tripId())||!id(event.movementId())||!movements.add(event.movementId())||event.occurredAt()==null||event.occurredAt().isBefore(accepted)
                    ||event.siteCode()==null||!event.siteCode().matches("[A-Z0-9][A-Z0-9_-]{0,63}")
                    ||event.parcelIds().isEmpty()||new HashSet<>(event.parcelIds()).size()!=event.parcelIds().size()||!exact.containsAll(event.parcelIds()))throw unavailable();
                previous=event.position();last=event.occurredAt();
            }
            if(page.nextPosition()!=null&&(page.items().size()!=50||page.nextPosition()!=previous))throw unavailable();
            if(page.nextPosition()==null){
                if(physical(resource)!=physical)throw unavailable();
                return last==null?List.of():List.of(new PublicShipmentTracking.Milestone(PublicShipmentTracking.MilestoneType.HANDOVER_RECORDED,last));
            }
            after=previous;
        }
        throw unavailable();
    }
}
