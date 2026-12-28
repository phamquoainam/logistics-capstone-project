package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.StationInventory;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Compose public owning ports inside the issued Operations transaction. */
@Component @Profile("customer")
public final class StationInventoryQueries {
    public record Holder(UUID siteId,String stationCode) {}
    /** Legacy wire name lastCustody: these are immutable INITIAL intake anchors,
     * never destination receiving time or a claim about the most recent movement. */
    public sealed interface InitialCustody permits Custody, PickupCustody {}
    public record Custody(UUID acceptanceId,UUID scanId,Instant occurredAt,String provenance) implements InitialCustody {}
    public record PickupCustody(String source,Instant occurredAt,String provenance) implements InitialCustody {}
    public record Item(UUID parcelId,UUID shipmentId,String barcode,Holder holder,InitialCustody lastCustody) {}
    public record Page(UUID siteId,List<Item> items,long total,UUID nextAfter) {
        public Page {items=List.copyOf(items);}
    }
    private final OperationalStaffAdmission admission;
    private final StationInventory inventory;
    private final StationParcelReads parcels;
    public StationInventoryQueries(OperationalStaffAdmission admission,StationInventory inventory,StationParcelReads parcels){
        this.admission=admission;this.inventory=inventory;this.parcels=parcels;
    }
    private <T>T read(OperationalStaffAdmission.Context context,UUID site,Function<StationInventory.View,T> work){
        return inventory.read(new StationInventory.Access(){
            public UUID accountId(){admission.requireCurrent(context);return context.actor().accountId();}
            public void requireCurrent(Object resource){admission.requireCurrent(context,resource);}
        },site,work);
    }
    private static StationParcelReads.Access projection(StationInventory.View view){
        return new StationParcelReads.Access(){
            public void requireCurrent(Object resource){view.requireCurrent(resource);}
            public void requireHeld(StationParcelReads.Binding binding){view.requireHeld(binding.parcelId(),binding.shipmentId());}
        };
    }
    private List<Item> items(StationInventory.View view,List<StationInventory.Held> held){
        var refs=held.stream().map(h->new StationParcelReads.Binding(h.parcelId(),h.shipmentId())).toList();
        // Current physical holdings are proved by Dispatch's issued view. Orders
        // contributes immutable labels and the original V90 event for Pickup.
        var source=parcels.labels(projection(view),refs);if(source==null||source.size()!=held.size())throw unavailable();
        var result=new ArrayList<Item>();
        for(int i=0;i<held.size();i++){
            var h=held.get(i);var p=source.get(i);
            if(p==null||!h.parcelId().equals(p.parcelId())||!h.shipmentId().equals(p.shipmentId())
                ||!("AP-P-"+h.parcelId().toString().replace("-","")).equals(p.barcode()))throw unavailable();
            InitialCustody initial;
            if(h.pickupOrigin()!=null){
                var origin=parcels.pickupOrigin(projection(view),refs.get(i));
                if(h.acceptanceId()!=null || h.scanId()!=null || origin==null || !h.pickupOrigin().equals(origin.stationCode())
                        || h.occurredAt().isAfter(origin.receivedAt()) || !"SIMULATION".equals(origin.provenance()))throw unavailable();
                initial=new PickupCustody("PICKUP",h.occurredAt(),origin.provenance());
            } else {
                if(h.acceptanceId()==null||h.scanId()==null)throw unavailable();
                initial=new Custody(h.acceptanceId(),h.scanId(),h.occurredAt(),h.provenance());
            }
            result.add(new Item(p.parcelId(),p.shipmentId(),p.barcode(),new Holder(h.siteId(),h.stationCode()),initial));
        }
        return List.copyOf(result);
    }
    public Page list(OperationalStaffAdmission.Context context,UUID site,String barcode,UUID after,int limit){
        return read(context,site,view->{
            UUID exact=null;
            if(barcode!=null){
                Optional<StationParcelReads.Binding> found;
                try {found=parcels.resolve(projection(view),barcode);}
                catch(StationInventory.Failure denied){
                    if(denied.code()!=StationInventory.Code.RESOURCE_NOT_FOUND)throw denied;
                    // A foreign canonical barcode is indistinguishable from an unknown one.
                    return new Page(site,List.of(),0,null);
                }
                if(found.isEmpty())return new Page(site,List.of(),0,null);exact=found.get().parcelId();
            }
            var page=view.list(exact,after,limit);return new Page(site,items(view,page.items()),page.total(),page.nextAfter());
        });
    }
    public Item detail(OperationalStaffAdmission.Context context,UUID site,UUID parcel){
        return read(context,site,view->items(view,List.of(view.find(parcel).orElseThrow(()->new StationInventory.Failure(StationInventory.Code.RESOURCE_NOT_FOUND)))).getFirst());
    }
    private static StationInventory.Failure unavailable(){return new StationInventory.Failure(StationInventory.Code.INVENTORY_UNAVAILABLE);}
}
