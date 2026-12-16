package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences;
import com.elogistic.backend.orders.api.PublicShipmentTracking;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Coarse public projection of actual retained facts. No internal identity,
 * Parcel/site/POD/operation metadata or private authority leaves this callback. */
public final class PublicDeliveryMilestones implements PublicShipmentTracking.RetainedMilestones {
    private final DataSource source;private final PublicShipmentTracking.RetainedMilestones transport;
    private final Supplier<CompletedDeliveryOccurrences> deliveries;private final BooleanSupplier enabled;
    public PublicDeliveryMilestones(DataSource source,PublicShipmentTracking.RetainedMilestones transport,Supplier<CompletedDeliveryOccurrences> deliveries,BooleanSupplier enabled){
        this.source=Objects.requireNonNull(source);this.transport=Objects.requireNonNull(transport);this.deliveries=Objects.requireNonNull(deliveries);this.enabled=Objects.requireNonNull(enabled);
    }
    private static PublicShipmentTracking.Failure unavailable(){return new PublicShipmentTracking.Failure(PublicShipmentTracking.Code.PUBLIC_TRACKING_UNAVAILABLE);}
    private Connection physical(Object resource){
        if(!enabled.getAsBoolean()||!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED)
            ||TransactionSynchronizationManager.getResource(source)!=resource||!(resource instanceof ConnectionHolder holder))throw unavailable();
        try{var c=holder.getConnection();if(c.getAutoCommit()||c.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw unavailable();return c;}catch(SQLException failure){throw unavailable();}
    }
    @Override public List<PublicShipmentTracking.Milestone> read(Object resource,UUID shipment,Set<UUID> parcels,Instant accepted){
        var connection=physical(resource);var thread=Thread.currentThread();
        if(shipment==null||shipment.equals(new UUID(0,0))||parcels==null||parcels.isEmpty()||parcels.size()>200||parcels.stream().anyMatch(p->p==null||p.equals(new UUID(0,0)))||accepted==null)throw unavailable();
        Runnable current=()->{if(Thread.currentThread()!=thread||physical(resource)!=connection)throw unavailable();};
        var prior=transport.read(resource,shipment,Set.copyOf(parcels),accepted);current.run();
        var allowed=Set.of(PublicShipmentTracking.MilestoneType.HANDOVER_RECORDED,PublicShipmentTracking.MilestoneType.DEPARTURE_RECORDED,PublicShipmentTracking.MilestoneType.ARRIVAL_RECORDED,PublicShipmentTracking.MilestoneType.RECEIVING_RECORDED);
        if(prior==null||prior.size()>4||prior.stream().anyMatch(m->m==null||!allowed.contains(m.type())||m.occurredAt()==null||m.occurredAt().isBefore(accepted))||prior.stream().map(PublicShipmentTracking.Milestone::type).distinct().count()!=prior.size())throw unavailable();
        try{
            var summary=DeliveryCompletionSummary.read(deliveries.get(),shipment,parcels,accepted,current);
            var result=new ArrayList<>(prior);
            if(summary.complete())result.add(new PublicShipmentTracking.Milestone(PublicShipmentTracking.MilestoneType.DELIVERY_CONFIRMED,summary.anchor().occurredAt()));
            current.run();return List.copyOf(result);
        }catch(CompletedDeliveryOccurrences.Unavailable failure){throw unavailable();}
    }
}
