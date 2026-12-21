package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences;
import java.time.Instant;
import java.util.*;

/** Shared read-only exact-Parcel aggregation. Callers retain resource/disclosure
 * admission; this owns no lifecycle, source fact, persistence or authority. */
final class DeliveryCompletionSummary {
    record Result(List<CompletedDeliveryOccurrences.Event> events,boolean complete){
        Result{events=List.copyOf(events);}
        CompletedDeliveryOccurrences.Event anchor(){return complete?events.getLast():null;}
    }
    static Result read(CompletedDeliveryOccurrences source,UUID shipment,Set<UUID> parcels,Instant accepted,Runnable current){
        if(source==null||shipment==null||parcels==null||parcels.isEmpty()||parcels.size()>200)throw new CompletedDeliveryOccurrences.Unavailable();
        var expected=Set.copyOf(parcels);var all=new ArrayList<CompletedDeliveryOccurrences.Event>();var ids=new HashSet<UUID>();var completed=new HashSet<UUID>();long after=0;
        while(true){
            current.run();var page=source.forShipment(shipment,after,50);current.run();
            if(page==null||page.items().size()>50)throw new CompletedDeliveryOccurrences.Unavailable();
            for(var event:page.items()){
                if(event==null||!shipment.equals(event.binding().shipmentId())||!expected.contains(event.binding().parcelId())
                    ||accepted==null||event.occurredAt().isBefore(accepted)||event.position()<=after||!ids.add(event.id())||!completed.add(event.binding().parcelId()))throw new CompletedDeliveryOccurrences.Unavailable();
                after=event.position();all.add(event);
            }
            if(page.nextPosition()!=after||all.size()>expected.size())throw new CompletedDeliveryOccurrences.Unavailable();
            if(page.items().size()<50)break;
        }
        current.run();return new Result(all,completed.equals(expected));
    }
}
