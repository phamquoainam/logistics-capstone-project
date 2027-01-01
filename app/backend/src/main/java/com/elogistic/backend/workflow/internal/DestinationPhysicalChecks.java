package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Final-destination predicate only. A verified physical path is neither a
 * complete eligibility decision nor assignment, release or Delivery authority. */
public final class DestinationPhysicalChecks {
    public enum Blocker { NOT_RECEIVED, INTERMEDIATE_SITE, WRONG_DESTINATION, ROUTE_MISMATCH, OPEN_DISCREPANCY, RESTRICTION_OUTSIDE_POLICY_SCOPE }
    public enum Reason { PHYSICAL_SOURCE_INCOMPLETE, BOOKED_ROUTE_UNAVAILABLE, BOOKED_ROUTE_INCOMPLETE }
    public sealed interface Result permits Verified, Unavailable {}
    public record Verified(StationParcelRoutingReads.Routing original,List<Blocker> blockers) implements Result {
        public Verified { Objects.requireNonNull(original);blockers=List.copyOf(blockers); }
    }
    public record Unavailable(Reason reason) implements Result {
        public Unavailable { Objects.requireNonNull(reason); }
    }
    private final StationParcelRoutingReads originals;
    public DestinationPhysicalChecks(StationParcelRoutingReads originals){this.originals=originals;}
    private static boolean id(UUID id){return id!=null&&!id.equals(new UUID(0,0));}
    private static boolean text(String value){return value!=null&&!value.isBlank()&&value.length()<=160&&value.chars().noneMatch(Character::isISOControl);}
    private static IllegalStateException denied(){return new IllegalStateException("DESTINATION_PHYSICAL_BINDING_INVALID");}

    /** The enclosing Dispatch reader owns native currentness and the completed
     * custody-chain proof. Only its live issued View may bridge original Orders
     * facts; no ConnectionHolder/private SQL, route inference or copied capability. */
    public <T>T read(DestinationDeliveryFacts.View physical,StationParcelReads.Binding binding,Function<Result,T> projection){
        Objects.requireNonNull(physical);Objects.requireNonNull(binding);Objects.requireNonNull(projection);
        var thread=Thread.currentThread();boolean[] live={true};Object[] resource={null};
        var access=new StationParcelReads.Access(){
            private void current(){if(!live[0]||Thread.currentThread()!=thread)throw denied();}
            public void requireCurrent(Object actual){
                current();if(actual==null||resource[0]!=null&&actual!=resource[0])throw denied();
                physical.requireCurrent(actual);resource[0]=actual;
            }
            public void requireHeld(StationParcelReads.Binding supplied){
                current();if(!binding.equals(supplied))throw denied();physical.requireHeld(supplied.parcelId(),supplied.shipmentId());
            }
        };
        try{
            access.requireHeld(binding);var page=physical.page();
            var held=page.items().stream().filter(i->binding.parcelId().equals(i.parcelId())&&binding.shipmentId().equals(i.shipmentId())).toList();
            Result result;
            if(held.size()!=1||!complete(page,held.getFirst()))result=new Unavailable(Reason.PHYSICAL_SOURCE_INCOMPLETE);
            else if(originals==null)result=new Unavailable(Reason.BOOKED_ROUTE_UNAVAILABLE);
            else{
                StationParcelRoutingReads.Routing original;
                try{original=originals.get(access,binding);}
                catch(IllegalStateException error){
                    if(!"STATION_PARCEL_ROUTING_UNAVAILABLE".equals(error.getMessage()))throw error;
                    original=null;
                }
                if(original==null)result=new Unavailable(Reason.BOOKED_ROUTE_UNAVAILABLE);
                else{
                    if(resource[0]==null||!binding.parcelId().equals(original.parcelId())||!binding.shipmentId().equals(original.shipmentId()))throw denied();
                    if(!text(original.serviceCode())||!text(original.datasetVersion())||!text(original.originCode())
                        ||!text(original.destinationCode())||!text(original.dropOffCode())||original.handlingVersion()<1
                        ||!Set.of("INTRA","INTER","LOCAL").contains(Objects.toString(original.classification(),"")))result=new Unavailable(Reason.BOOKED_ROUTE_INCOMPLETE);
                    else result=assess(page.site(),held.getFirst(),original);
                }
            }
            if(resource[0]!=null)access.requireCurrent(resource[0]);access.requireHeld(binding);
            T value=projection.apply(result);
            if(resource[0]!=null)access.requireCurrent(resource[0]);access.requireHeld(binding);
            if(!page.equals(physical.page()))throw new IllegalStateException("DESTINATION_PHYSICAL_SOURCE_CHANGED");
            return value;
        }finally{live[0]=false;}
    }
    /** Inspect a pending writer's locked BEFORE snapshot only. This method
     * returns before mutation; no current-held read View is retained by a writer. */
    public Result readForRelease(com.elogistic.backend.dispatch.api.StationDeliveryRelease.Pending pending,
                                 StationParcelReads.Binding binding) {
        Objects.requireNonNull(pending);Objects.requireNonNull(binding);
        var load=pending.load();
        var expected=load.items().stream().filter(item->binding.equals(item.binding())).findFirst()
            .orElseThrow(()->new com.elogistic.backend.dispatch.api.StationDeliveryRelease.Failure(
                com.elogistic.backend.dispatch.api.StationDeliveryRelease.Code.AUTHORITY_REQUIRED));
        var page=pending.physicalPage(binding);
        if(page==null||page.site()==null)return new Unavailable(Reason.PHYSICAL_SOURCE_INCOMPLETE);
        if(!load.siteId().equals(page.site().id()))throw new com.elogistic.backend.dispatch.api.StationDeliveryRelease.Failure(
            com.elogistic.backend.dispatch.api.StationDeliveryRelease.Code.AUTHORITY_REQUIRED);
        var rows=page.items().stream().filter(item->binding.parcelId().equals(item.parcelId())&&binding.shipmentId().equals(item.shipmentId())).toList();
        if(rows.size()!=1||page.items().size()!=1)return new Unavailable(Reason.PHYSICAL_SOURCE_INCOMPLETE);
        if(rows.getFirst().custodyVersion()!=expected.custodyVersion())throw new com.elogistic.backend.dispatch.api.StationDeliveryRelease.Failure(
            com.elogistic.backend.dispatch.api.StationDeliveryRelease.Code.PRECONDITION_STALE);
        var view=new DestinationDeliveryFacts.View() {
            public DestinationDeliveryFacts.Page page(){pending.requireHeld(binding);return page;}
            public void requireCurrent(Object resource){pending.requireCurrent(resource);pending.requireHeld(binding);}
            public void requireHeld(UUID parcel,UUID shipment){
                if(!binding.equals(new StationParcelReads.Binding(parcel,shipment)))throw denied();
                pending.requireHeld(binding);
            }
        };
        return read(view,binding,result->result);
    }
    private static boolean complete(DestinationDeliveryFacts.Page page,DestinationDeliveryFacts.Held held){
        var site=page.site();
        if(!DestinationDeliveryFacts.SCHEMA.equals(page.schemaVersion())||site==null||!id(site.id())||site.version()<1
            ||!text(site.code())||!text(site.areaCode())||!Set.of("STATION","HUB").contains(Objects.toString(site.type(),""))
            ||held.custodyVersion()<1
            ||held.physicalRevision()==null||!held.physicalRevision().matches("[0-9a-f]{64}"))return false;
        if(held.nonDeliveryReceipt())return "STATION".equals(site.type());
        if(held.pickupArrival())return true; // V112 validated the full path but withheld the release proof.
        if(!held.receivedPickup() && (held.custodyVersion()%2!=1||held.completedLegs()!=(held.custodyVersion()-1)/2))return false;
        var receiving=held.receiving();
        if(held.completedLegs()==0)return receiving==null&&held.currentMovementId()==null;
        return receiving!=null&&id(receiving.receiptId())&&id(receiving.tripId())&&receiving.tripVersion()>0
            &&id(receiving.arrivalId())&&receiving.confirmedAt()!=null&&id(held.currentMovementId())
            &&held.currentMovementId().equals(receiving.movementId())&&receiving.route()!=null
            &&site.id().equals(receiving.route().destinationSiteId())&&site.code().equals(receiving.route().destinationCode());
    }
    private static Verified assess(DestinationDeliveryFacts.Site site,DestinationDeliveryFacts.Held held,StationParcelRoutingReads.Routing original){
        var blockers=new ArrayList<Blocker>();
        if(held.pickupArrival())blockers.add(Blocker.RESTRICTION_OUTSIDE_POLICY_SCOPE);
        else if(held.receiving()==null)blockers.add(Blocker.NOT_RECEIVED);
        if(!"STATION".equals(site.type()))blockers.add(Blocker.INTERMEDIATE_SITE);
        if(!original.destinationCode().equals(site.areaCode()))blockers.add(Blocker.WRONG_DESTINATION);
        if(held.receiving()!=null){
            var route=held.receiving().route();
            // The current Hub's origin area may differ from the Customer origin.
            // Match the immutable booked service/dataset/final area, never relabel
            // the physical leg as the original Customer route or invent a window.
            if(!original.datasetVersion().equals(route.datasetVersion())||!original.serviceCode().equals(route.serviceCode())
                ||!original.destinationCode().equals(route.destinationAreaCode()))blockers.add(Blocker.ROUTE_MISMATCH);
        }
        if(!held.discrepancies().isEmpty())blockers.add(Blocker.OPEN_DISCREPANCY);
        return new Verified(original,blockers);
    }
}
