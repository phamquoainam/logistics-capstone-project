package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.orders.api.BusinessPreparations;
import com.elogistic.backend.orders.api.PilotHandling;
import com.elogistic.backend.orders.api.ShippingDrafts;
import java.time.Instant;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Owning-port composition; never a second source or lifecycle engine. */
public final class CustomerLinehaulTracking {
    public enum Type { HANDOVER_CONFIRMED }
    public record Milestone(UUID id, Type type, Instant occurredAt, String siteCode,
                            List<UUID> parcelIds) {
        public Milestone { parcelIds = List.copyOf(parcelIds); }
        @Override public String toString() { return "CustomerLinehaulMilestone[redacted]"; }
    }
    public record Page(List<Milestone> events, Long nextPosition) {
        public Page { events = List.copyOf(events); }
    }
    public static final class Unavailable extends RuntimeException {
        public Unavailable() { super("TRACKING_SOURCE_UNAVAILABLE"); }
    }
    public static final class InvalidCursor extends RuntimeException {
        public InvalidCursor() { super("TRACKING_CURSOR_INVALID"); }
    }
    private static final long MAX_POSITION = 9_007_199_254_740_991L;
    private final DataSource source;
    private final PilotHandling handling;
    private final LinehaulOccurrences occurrences;
    private final boolean enabled;
    public CustomerLinehaulTracking(DataSource source, PilotHandling handling,
                                   LinehaulOccurrences occurrences, boolean enabled) {
        this.source=Objects.requireNonNull(source);this.handling=Objects.requireNonNull(handling);
        this.occurrences=Objects.requireNonNull(occurrences);this.enabled=enabled;
    }
    public Page personal(ShippingDrafts.Access access, UUID shipmentId, long after, int limit) {
        return read(access::requireCurrent,()->handling.self(access,shipmentId),shipmentId,after,limit);
    }
    public Page business(BusinessPreparations.Access access, UUID shipmentId, long after, int limit) {
        return read(access::requireCurrent,()->handling.businessSelf(access,shipmentId),shipmentId,after,limit);
    }
    /** External pagination uses the last disclosed event ID, never a global
     * source position, a new cursor key, or an authorization credential. */
    public Page personalAfter(ShippingDrafts.Access access, UUID shipmentId, UUID afterEvent, int limit) {
        return personal(access,shipmentId,cursor(access::requireCurrent,()->handling.self(access,shipmentId),shipmentId,afterEvent),limit);
    }
    public Page businessAfter(BusinessPreparations.Access access, UUID shipmentId, UUID afterEvent, int limit) {
        return business(access,shipmentId,cursor(access::requireCurrent,()->handling.businessSelf(access,shipmentId),shipmentId,afterEvent),limit);
    }
    private long cursor(Runnable current,Supplier<PilotHandling.Handling> owned,UUID shipment,UUID eventId){
        current.run();Object resource=physical();
        if(!id(shipment)||eventId!=null&&!id(eventId))throw new InvalidCursor();
        Scope scope=scope(owned.get(),shipment);current.run();
        if(physical()!=resource)throw new Unavailable();
        if(eventId==null)return 0;
        Optional<LinehaulOccurrences.Occurrence> found;
        try{found=occurrences.find(eventId);}catch(LinehaulOccurrences.Unavailable unavailable){throw new Unavailable();}
        current.run();if(physical()!=resource)throw new Unavailable();
        if(found==null)throw new Unavailable();
        if(found.isEmpty()||!eventId.equals(found.get().id())||!shipment.equals(found.get().shipmentId()))throw new InvalidCursor();
        var event=found.get();
        if(event.type()!=LinehaulOccurrences.Type.HANDOVER_CONFIRMED||event.position()<1||event.position()>MAX_POSITION
            ||event.parcelIds().isEmpty()||!scope.parcels().containsAll(event.parcelIds()))throw new Unavailable();
        if(!scope.equals(scope(owned.get(),shipment)))throw new Unavailable();current.run();
        if(physical()!=resource)throw new Unavailable();
        return event.position();
    }
    private static boolean id(UUID id){return id!=null&&!id.equals(new UUID(0,0));}
    private Object physical(){
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!enabled||!TransactionSynchronizationManager.isActualTransactionActive()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED)
            ||!(resource instanceof ConnectionHolder holder))throw new Unavailable();
        try{
            if(holder.getConnection().getAutoCommit()||holder.getConnection().getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw new Unavailable();
        }catch(SQLException unavailable){throw new Unavailable();}
        return resource;
    }
    private record Scope(Set<UUID> parcels,Instant acceptedAt){}
    private Scope scope(PilotHandling.Handling owned,UUID shipment){
        if(owned==null||!shipment.equals(owned.shipmentId())||owned.parcels().isEmpty())throw new Unavailable();
        var ids=new HashSet<UUID>();
        for(var p:owned.parcels())if(p==null||!id(p.parcelId())||!ids.add(p.parcelId()))throw new Unavailable();
        var accepted=owned.events().stream().filter(e->"CARRIER_ACCEPTED_AT_STATION".equals(e.type())).toList();
        if(accepted.size()>1||!accepted.isEmpty()&&accepted.getFirst().occurredAt()==null)throw new Unavailable();
        return new Scope(Set.copyOf(ids),accepted.isEmpty()?null:accepted.getFirst().occurredAt());
    }
    private Page read(Runnable current,Supplier<PilotHandling.Handling> owned,UUID shipment,long after,int limit){
        current.run();Object resource=physical();
        if(!id(shipment)||after<0||after>MAX_POSITION||limit<1||limit>50)throw new IllegalArgumentException("TRACKING_QUERY_INVALID");
        // Existing owning readers enforce Personal ownership or exact current
        // Merchant membership/permission/facility scope, before any source read.
        Scope scope=scope(owned.get(),shipment);current.run();
        if(physical()!=resource)throw new Unavailable();
        LinehaulOccurrences.Page page;
        try{page=occurrences.forShipment(shipment,after,limit);}
        catch(LinehaulOccurrences.Unavailable unavailable){throw new Unavailable();}
        current.run();if(physical()!=resource)throw new Unavailable();
        if(page==null||page.items().size()>limit)throw new Unavailable();
        var ids=new HashSet<UUID>();var movements=new HashSet<UUID>();
        var projected=new ArrayList<Milestone>();long previous=after;
        for(var event:page.items()){
            if(event==null||!id(event.id())||!ids.add(event.id())||!shipment.equals(event.shipmentId())
                ||event.position()<=previous||event.position()>MAX_POSITION
                ||!id(event.tripId())||!id(event.movementId())||!movements.add(event.movementId())
                ||event.type()!=LinehaulOccurrences.Type.HANDOVER_CONFIRMED||event.occurredAt()==null
                ||scope.acceptedAt()==null||event.occurredAt().isBefore(scope.acceptedAt())
                ||event.siteCode()==null||!event.siteCode().matches("[A-Z0-9][A-Z0-9_-]{0,63}")
                ||event.parcelIds().isEmpty()||event.parcelIds().size()>200
                ||new HashSet<>(event.parcelIds()).size()!=event.parcelIds().size()
                ||!scope.parcels().containsAll(event.parcelIds()))throw new Unavailable();
            previous=event.position();
            // Preserve commit/cause order, including legitimate clock skew.
            // A partial Parcel movement is never whole-Shipment transit/delivery.
            projected.add(new Milestone(event.id(),Type.HANDOVER_CONFIRMED,event.occurredAt(),event.siteCode(),event.parcelIds()));
        }
        // The owning source uses lookahead. A full terminal page legitimately
        // has no continuation; never derive has-more from item count alone.
        Long next=page.nextPosition();
        if(next!=null&&(projected.size()!=limit||next!=previous))throw new Unavailable();
        Scope rechecked=scope(owned.get(),shipment);current.run();
        if(physical()!=resource||!scope.equals(rechecked))throw new Unavailable();
        return new Page(projected,next);
    }
}
