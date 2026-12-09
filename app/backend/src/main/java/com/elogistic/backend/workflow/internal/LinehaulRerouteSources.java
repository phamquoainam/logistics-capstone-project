package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulReroutes;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.orders.api.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Read-only preparation on a genuine native Trip proof; the returned values cannot authorize approval. */
@Component @Profile("customer & identity")
public final class LinehaulRerouteSources {
    public record ParcelFacts(StationParcelRoutingReads.BookedRouting booked,DeliveryRestrictionReads.Snapshot restrictions) {}
    public record Snapshot(LinehaulReroutes.Context context,List<ParcelFacts> parcels){public Snapshot{parcels=List.copyOf(parcels);}}
    private final OperationalStaffAdmission ops;
    private final LinehaulReroutes trips;
    private final StationParcelRoutingReads routing;
    private final DeliveryRestrictionReads restrictions;
    public LinehaulRerouteSources(OperationalStaffAdmission ops,LinehaulReroutes trips,
                                 StationParcelRoutingReads routing,DeliveryRestrictionReads restrictions){
        this.ops=Objects.requireNonNull(ops);this.trips=Objects.requireNonNull(trips);
        this.routing=Objects.requireNonNull(routing);this.restrictions=Objects.requireNonNull(restrictions);
    }
    public Snapshot read(OperationalStaffAdmission.Context c,UUID site,UUID trip,UUID report){
        var access=new LinehaulReroutes.OpsAccess(){
            public UUID accountId(){ops.requireCurrent(c);return c.actor().accountId();}
            public UUID sessionId(){ops.requireCurrent(c);return c.sessionId();}
            public long securityVersion(){ops.requireCurrent(c);return c.actor().securityVersion();}
            public UUID requestId(){ops.requireCurrent(c);return c.requestId();}
            public void requireCurrent(Object resource){ops.requireCurrent(c,resource);}
        };
        return trips.context(access,site,trip,report,this::resolve);
    }
    /** For the future approval's pre-write source phase only, inside its actual native callback. */
    Snapshot resolve(LinehaulReroutes.TripView view){
        var context=view.context();
        // PostgreSQL UUID order, including the unsigned high bit. Restriction locks
        // are acquired for the entire Seal set in one deterministic global order.
        var bindings=context.cargo().stream().map(c->new StationParcelReads.Binding(c.parcelId(),c.shipmentId()))
            .sorted((a,b)->compare(a.parcelId(),b.parcelId())).toList();
        var proof=new StationParcelRoutingReads.TripAccess(){
            public void requireCurrent(Object resource){view.requireCurrent(resource);}
            public void requireTripBinding(StationParcelReads.Binding b){view.requireParcel(b.parcelId(),b.shipmentId());}
        };
        var booked=new ArrayList<StationParcelRoutingReads.BookedRouting>();
        for(int start=0;start<bindings.size();start+=100){
            var batch=bindings.subList(start,Math.min(start+100,bindings.size()));
            var rows=routing.bookedForTrip(proof,batch);
            if(rows==null||rows.size()!=batch.size())throw unavailable();
            for(int i=0;i<rows.size();i++){
                var row=rows.get(i);var binding=batch.get(i);
                if(row==null||!binding.parcelId().equals(row.parcelId())||!binding.shipmentId().equals(row.shipmentId()))throw unavailable();
                proof.requireTripBinding(binding);booked.add(row);
            }
        }
        var facts=new ArrayList<ParcelFacts>();
        for(int i=0;i<bindings.size();i++){
            var binding=bindings.get(i);var row=booked.get(i);
            var fact=restrictions.readForTrip(proof,binding,v->{
                var result=v.result();
                if(!(result instanceof DeliveryRestrictionReads.Available available)||!binding.equals(available.snapshot().binding()))throw unavailable();
                var snapshot=available.snapshot();
                if(List.of(snapshot.restriction(),snapshot.hold(),snapshot.cancellation(),snapshot.returnDisposition()).stream()
                    .anyMatch(check->check.disposition()==DeliveryRestrictionReads.Disposition.BLOCKING))
                    throw new LinehaulReroutes.Failure(LinehaulReroutes.Code.STATE_CONFLICT);
                return new ParcelFacts(row,snapshot);
            });
            if(fact==null)throw unavailable();facts.add(fact);
        }
        // Actual provider views have already checked their current source and
        // retained private guards. Revalidate the whole physical proof as well.
        view.context();
        return new Snapshot(context,facts);
    }
    private static int compare(UUID a,UUID b){int high=Long.compareUnsigned(a.getMostSignificantBits(),b.getMostSignificantBits());return high==0?Long.compareUnsigned(a.getLeastSignificantBits(),b.getLeastSignificantBits()):high;}
    private static LinehaulReroutes.Failure unavailable(){return new LinehaulReroutes.Failure(LinehaulReroutes.Code.TRANSFER_UNAVAILABLE);}
}
