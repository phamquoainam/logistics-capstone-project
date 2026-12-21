package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulReroutes;
import com.elogistic.backend.dispatch.api.LinehaulEffectiveRoute;
import com.elogistic.backend.dispatch.api.StationNetworkRoutes;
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
    /** Caller selects exact registered links; these values issue no authority. */
    public record Selection(UUID shipmentId,List<StationNetworkRoutes.LinkReference> links){public Selection{links=List.copyOf(links);}}
    public record ShipmentPlan(UUID shipmentId,List<UUID> parcelIds,LinehaulReroutes.OriginalFinal originalFinal,
                               StationNetworkRoutes.ReroutePath alternate){public ShipmentPlan{parcelIds=List.copyOf(parcelIds);}}
    /** Read-only source preparation, never a committed approval or physical route. */
    public record Plan(Snapshot source,StationNetworkRoutes.Route effectiveLeg,List<ShipmentPlan> shipments){public Plan{shipments=List.copyOf(shipments);}}
    private final StationNetworkRoutes network;
    private final OperationalStaffAdmission ops;
    private final LinehaulReroutes trips;
    private final StationParcelRoutingReads routing;
    private final DeliveryRestrictionReads restrictions;
    public LinehaulRerouteSources(OperationalStaffAdmission ops,LinehaulReroutes trips,
                                 StationParcelRoutingReads routing,DeliveryRestrictionReads restrictions,StationNetworkRoutes network){
        this.ops=Objects.requireNonNull(ops);this.trips=Objects.requireNonNull(trips);
        this.routing=Objects.requireNonNull(routing);this.restrictions=Objects.requireNonNull(restrictions);this.network=Objects.requireNonNull(network);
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
    public Plan plan(OperationalStaffAdmission.Context c,UUID site,UUID trip,UUID report,List<Selection> selections){
        var access=new LinehaulReroutes.OpsAccess(){
            public UUID accountId(){ops.requireCurrent(c);return c.actor().accountId();}
            public UUID sessionId(){ops.requireCurrent(c);return c.sessionId();}
            public long securityVersion(){ops.requireCurrent(c);return c.actor().securityVersion();}
            public UUID requestId(){ops.requireCurrent(c);return c.requestId();}
            public void requireCurrent(Object resource){ops.requireCurrent(c,resource);}
        };
        return trips.context(access,site,trip,report,v->prepare(v,selections));
    }
    public LinehaulReroutes.Result approve(OperationalStaffAdmission.Context c,UUID site,UUID key,LinehaulReroutes.Command command){
        var access=new LinehaulReroutes.OpsAccess(){
            public UUID accountId(){ops.requireCurrent(c);return c.actor().accountId();}
            public UUID sessionId(){ops.requireCurrent(c);return c.sessionId();}
            public long securityVersion(){ops.requireCurrent(c);return c.actor().securityVersion();}
            public UUID requestId(){ops.requireCurrent(c);return c.requestId();}
            public void requireCurrent(Object resource){ops.requireCurrent(c,resource);}
        };
        return trips.approve(access,site,key,command,view->{
            Plan p=prepare(view,command.selections().stream().map(s->new Selection(s.shipmentId(),s.links())).toList());
            var parcels=p.source().parcels().stream().map(f->{var b=f.booked();var x=f.restrictions();
                return new LinehaulReroutes.ParcelSource(b.parcelId(),b.shipmentId(),b.serviceCode(),b.datasetVersion(),b.originCode(),b.destinationCode(),b.classification(),b.dropOffCode(),
                    x.sourceReference(),x.revision(),x.policy().reference(),x.policy().version(),x.restriction().disposition().name(),x.hold().disposition().name(),x.cancellation().disposition().name(),x.returnDisposition().disposition().name());}).toList();
            return new LinehaulReroutes.Preparation(p.source().context().policy().version(),p.source().context().cargoRevision(),p.effectiveLeg(),
                p.shipments().stream().map(s->new LinehaulReroutes.ShipmentSource(s.shipmentId(),s.parcelIds(),s.originalFinal(),s.alternate())).toList(),parcels);
        },LinehaulReroutes.RecordedView::result);
    }
    /** For the approval's pre-write source phase only, inside its actual native callback. */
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
    Plan prepare(LinehaulReroutes.TripView view,List<Selection> selections){
        if(view==null||selections==null||selections.isEmpty())throw invalid();
        Snapshot source=resolve(view);var context=source.context();
        var cargo=new TreeMap<UUID,List<ParcelFacts>>(LinehaulRerouteSources::compare);
        for(var fact:source.parcels())cargo.computeIfAbsent(fact.booked().shipmentId(),id->new ArrayList<>()).add(fact);
        var selected=new HashMap<UUID,List<StationNetworkRoutes.LinkReference>>();
        for(var selection:selections){
            if(selection==null||!id(selection.shipmentId())||selection.links().isEmpty()
                ||selection.links().size()>context.policy().maxContinuationLinks()+1
                ||selected.putIfAbsent(selection.shipmentId(),selection.links())!=null)throw invalid();
        }
        if(cargo.isEmpty()||!cargo.keySet().equals(selected.keySet()))throw invalid();
        var frozen=new HashMap<UUID,LinehaulReroutes.OriginalFinal>();
        for(var original:context.originalFinals()){
            if(original==null||frozen.putIfAbsent(original.shipmentId(),original)!=null)throw unavailable();
        }
        boolean first=context.effectiveRoute().routeKind()==LinehaulEffectiveRoute.RouteKind.ORIGINAL;
        if(first&&!frozen.isEmpty()||!first&&!cargo.keySet().equals(frozen.keySet()))throw unavailable();
        // Verify complete grouping BEFORE accepting a representative or querying Network.
        for(var facts:cargo.values())for(var fact:facts)if(!sameBooked(facts.getFirst().booked(),fact.booked()))throw unavailable();
        var access=new StationNetworkRoutes.RerouteAccess(){
            public void requireCurrent(Object resource){view.requireCurrent(resource);}
            public void requireParcel(UUID parcel,UUID shipment){view.requireParcel(parcel,shipment);}
            public void requireSite(UUID site){view.requireSite(site);}
        };
        UUID origin=context.trip().route().originSiteId(),originalReceiver=context.trip().route().destinationSiteId();
        Set<UUID> visited=Set.copyOf(context.visitedSiteIds());var plans=new ArrayList<ShipmentPlan>();
        StationNetworkRoutes.Route direct=null;
        for(var group:cargo.entrySet()){
            LinehaulReroutes.OriginalFinal original=frozen.get(group.getKey());StationNetworkRoutes.ReroutePath alternate=null;
            for(var fact:group.getValue()){
                var b=fact.booked();view.requireParcel(b.parcelId(),b.shipmentId());
                var parcel=new StationNetworkRoutes.RerouteParcel(b.parcelId(),b.shipmentId(),b.datasetVersion(),b.serviceCode(),b.originCode(),b.destinationCode(),b.dropOffCode());
                try{
                    if(first){
                        var witness=network.originalContinuation(access,parcel,origin,originalReceiver,visited,context.policy().maxContinuationLinks());
                        path(witness,originalReceiver,null,b,visited,context.policy().maxContinuationLinks(),null);
                        var captured=new LinehaulReroutes.OriginalFinal(b.shipmentId(),witness.finalSiteId(),witness.finalSiteVersion(),witness.hops());
                        if(original!=null&&!original.equals(captured))throw unavailable();original=captured;
                    }
                    if(original==null||!id(original.finalSiteId())||!version(original.finalSiteVersion()))throw unavailable();
                    var current=network.alternateContinuation(access,parcel,origin,original.finalSiteId(),selected.get(group.getKey()),visited,context.policy().maxContinuationLinks());
                    path(current,origin,original.finalSiteId(),b,visited,context.policy().maxContinuationLinks()+1,selected.get(group.getKey()));
                    if(current.hops().isEmpty())throw unavailable();
                    if(alternate!=null&&!alternate.equals(current))throw unavailable();alternate=current;
                    if(direct!=null&&!direct.equals(current.hops().getFirst()))throw invalid();direct=current.hops().getFirst();
                    if(direct.destinationSiteId().equals(context.effectiveRoute().effectiveLeg().destinationSiteId()))throw invalid();
                    view.requireSite(origin);view.requireSite(originalReceiver);view.requireSite(original.finalSiteId());
                    for(var hop:current.hops()){view.requireSite(hop.originSiteId());view.requireSite(hop.destinationSiteId());}
                    // A retained original witness is immutable history, never reinterpreted as a current route.
                    for(var hop:original.originalContinuation()){view.requireSite(hop.originSiteId());view.requireSite(hop.destinationSiteId());}
                }catch(StationNetworkRoutes.Failure failure){
                    throw new LinehaulReroutes.Failure(switch(failure.code()){
                        case VALIDATION_FAILED->LinehaulReroutes.Code.VALIDATION_FAILED;
                        case ROUTE_STALE->LinehaulReroutes.Code.ROUTE_STALE;
                        case ROUTE_UNAVAILABLE->LinehaulReroutes.Code.TRANSFER_UNAVAILABLE;});
                }
                view.requireParcel(b.parcelId(),b.shipmentId());
                if(!context.equals(view.context()))throw new LinehaulReroutes.Failure(LinehaulReroutes.Code.PRECONDITION_STALE);
            }
            plans.add(new ShipmentPlan(group.getKey(),group.getValue().stream().map(f->f.booked().parcelId()).toList(),original,alternate));
        }
        if(direct==null||!context.equals(view.context()))throw unavailable();
        return new Plan(source,direct,plans);
    }
    private static boolean sameBooked(StationParcelRoutingReads.BookedRouting a,StationParcelRoutingReads.BookedRouting b){
        return Objects.equals(a.serviceCode(),b.serviceCode())&&Objects.equals(a.datasetVersion(),b.datasetVersion())
            &&Objects.equals(a.originCode(),b.originCode())&&Objects.equals(a.destinationCode(),b.destinationCode())
            &&Objects.equals(a.classification(),b.classification())&&Objects.equals(a.dropOffCode(),b.dropOffCode());
    }
    private static boolean id(UUID id){return id!=null&&!id.equals(new UUID(0,0));}
    private static boolean version(long value){return value>0&&value<=9007199254740991L;}
    private static LinehaulReroutes.Failure invalid(){return new LinehaulReroutes.Failure(LinehaulReroutes.Code.VALIDATION_FAILED);}
    private static void path(StationNetworkRoutes.ReroutePath path,UUID start,UUID expectedFinal,StationParcelRoutingReads.BookedRouting booked,
                             Set<UUID> visited,int max,List<StationNetworkRoutes.LinkReference> selected){
        if(path==null||!id(path.finalSiteId())||!version(path.finalSiteVersion())||path.hops().size()>max
            ||expectedFinal!=null&&!expectedFinal.equals(path.finalSiteId())||selected!=null&&selected.size()!=path.hops().size())throw unavailable();
        UUID current=start;long precedingVersion=0;var sites=new HashSet<>(visited);var links=new HashSet<UUID>();sites.add(start);
        for(int i=0;i<path.hops().size();i++){
            var hop=path.hops().get(i);
            if(hop==null||!id(hop.linkId())||!version(hop.linkVersion())||!version(hop.originSiteVersion())||!version(hop.destinationSiteVersion())
                ||!current.equals(hop.originSiteId())||!id(hop.destinationSiteId())||!sites.add(hop.destinationSiteId())||!links.add(hop.linkId())
                ||precedingVersion!=0&&precedingVersion!=hop.originSiteVersion()||!booked.datasetVersion().equals(hop.datasetVersion())
                ||!booked.serviceCode().equals(hop.serviceCode()))throw unavailable();
            if(selected!=null&&!selected.get(i).equals(new StationNetworkRoutes.LinkReference(hop.linkId(),hop.linkVersion(),hop.originSiteId(),hop.originSiteVersion(),hop.destinationSiteId(),hop.destinationSiteVersion())))throw unavailable();
            current=hop.destinationSiteId();precedingVersion=hop.destinationSiteVersion();
        }
        if(!current.equals(path.finalSiteId())||precedingVersion!=0&&precedingVersion!=path.finalSiteVersion())throw unavailable();
    }
    private static int compare(UUID a,UUID b){int high=Long.compareUnsigned(a.getMostSignificantBits(),b.getMostSignificantBits());return high==0?Long.compareUnsigned(a.getLeastSignificantBits(),b.getLeastSignificantBits()):high;}
    private static LinehaulReroutes.Failure unavailable(){return new LinehaulReroutes.Failure(LinehaulReroutes.Code.TRANSFER_UNAVAILABLE);}
}
