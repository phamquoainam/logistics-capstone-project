package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.OperationalStationIntake.SiteAccess;
import com.elogistic.backend.dispatch.api.ShipmentMovementReads;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.orders.api.ShipmentJourneyReads;
import com.elogistic.backend.orders.api.ShipmentJourneyReads.Shipment;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

@org.springframework.stereotype.Component
@org.springframework.context.annotation.Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="shipping.pilot.environment",havingValue="TEST")
public final class OperationsShipmentRegister {
    public record Row(UUID shipmentId,String shipmentCode,String status,int parcelCount) {}
    public record Page(UUID siteId,List<Row> items,long total,UUID nextAfter) {}
    public record Parcel(UUID parcelId,String barcode,String custody,String stationCode,UUID courierId,
                         UUID manifestId,Boolean pod,String exception) {}
    public record Step(String status,Instant occurredAt) {}
    public record Detail(UUID siteId,UUID shipmentId,String shipmentCode,String status,
                         List<Parcel> parcels,List<Step> timeline,String codStatus) {}
    private record Entry(Row row,Detail detail,Set<String> queues) {}
    private final OperationalStaffAdmission ops;
    private final ShipmentJourneyReads orders;
    private final ShipmentMovementReads dispatch;
    private final ShipmentJourney journey;

    public OperationsShipmentRegister(OperationalStaffAdmission ops, ShipmentJourneyReads orders,
                                      ShipmentMovementReads dispatch, ShipmentJourney journey) {
        this.ops=ops;this.orders=orders;this.dispatch=dispatch;this.journey=journey;
    }

    private void scan(Context context,SiteAccess site, UUID exact, UUID parcel, Consumer<Entry> use) {
        var rights=site.permissions();
        var point=site.site();
        boolean origin="STATION".equals(point.type()) && point.capabilities().contains("STATION_INTAKE")
                && rights.contains("STATION_INTAKE");
        boolean receiving=point.capabilities().contains("LINEHAUL_RECEIVING") && rights.contains("RECEIVING_READ");
        if (!rights.containsAll(List.of("SITE_READ","STATION_INVENTORY_READ")) || !(origin||receiving))
            throw new SecurityException();
        ShipmentJourneyReads.Access access=resource -> ops.requireCurrent(context,resource);
        if (!dispatch.available(access)) throw new IllegalStateException("SHIPMENT_REGISTER_UNAVAILABLE");
        var received=receiving ? dispatch.received(access,point.id(),point.code()) : List.<UUID>of();
        UUID cursor=null;
        while (true) {
            var batch=orders.page(access,origin?point.code():null,origin?point.id():null,received,exact,parcel,cursor);
            if (batch.isEmpty()) break;
            var facts=journey.facts(access,batch.stream().map(Shipment::id).toList());
            for (var shipment:batch) use.accept(project(site,shipment,facts));
            if (batch.size()<100 || exact!=null || parcel!=null) break;
            cursor=batch.getLast().id();
        }
        ops.requireCurrent(context);
    }

    static Entry project(SiteAccess site, Shipment shipment, ShipmentJourney.Facts facts) {
        var events=facts.byShipment().getOrDefault(shipment.id(),List.of());
        var timeline=ShipmentJourney.timeline(events,shipment.parcels());
        var steps=new LinkedHashSet<Step>();
        steps.add(new Step("BOOKED",shipment.booked()));
        for (var event:timeline) steps.add(new Step(event.status(),event.occurredAt()));
        var parcels=new ArrayList<Parcel>();
        var statuses=new HashSet<String>();
        var queues=new HashSet<String>();
        var rights=site.permissions();
        UUID point=site.site().id();
        for (UUID id:shipment.parcels()) {
            String status="BOOKED";
            for (var e:timeline) if (id.equals(e.parcelId())) status=e.status();
            statuses.add(status);
            String holder=null,station=null,exception=null;
            UUID courier=null,manifest=null;
            boolean local=false,release=false,approved=false;
            for (var e:events) {
                if (!id.equals(e.parcel())) continue;
                if ("RETURN_APPROVED".equals(e.kind())) approved=true;
                if ("ACCEPTED".equals(e.kind())) {
                    holder="SITE"; local=site.site().code().equals(shipment.originCode());
                    station=local?site.site().code():null;
                }
                if (e.site()==null) continue;
                local=point.equals(e.site());
                if (local && e.manifest()!=null && rights.contains("STATION_MANIFEST_READ")) manifest=e.manifest();
                switch(e.kind()) {
                    case "DESTINATION_RECEIVING","PICKUP_STATION_RECEIVING","STATION_HANDBACK" -> {
                        holder="SITE"; station=local?e.code():null; courier=null;
                    }
                    case "OUTBOUND_HANDOVER","DEPARTED","STATION_DELIVERY_RELEASE","REATTEMPT" -> {
                        holder="COURIER"; station=null;
                        release="STATION_DELIVERY_RELEASE".equals(e.kind()) || "REATTEMPT".equals(e.kind());
                        courier=local && rights.contains(release?"DELIVERY_ASSIGNMENT_READ":"TRANSFER_READ")?e.courier():null;
                    }
                    case "RETURN_TO_SENDER" -> { holder="SENDER";station=null;courier=null; }
                    default -> throw new IllegalStateException("INVALID_MOVEMENT");
                }
            }
            boolean delivery=local && release && rights.contains("DELIVERY_ASSIGNMENT_READ");
            if ("DELIVERED".equals(status)) { holder="RECIPIENT";station=null;courier=null; }
            if (delivery && "DELIVERY_FAILED".equals(status)) {exception=status; queues.add("failed");}
            if (delivery && "REATTEMPT".equals(status)) queues.add("reattempt");
            if (local && "HANDBACK".equals(status) && rights.contains("STATION_HANDBACK_READ")) {
                exception=status;
                if (approved) queues.add("returns");
            }
            if (local && facts.held().contains(id) && rights.contains("DELIVERY_ELIGIBILITY_READ")) {
                exception="HOLD"; queues.add("hold");
            }
            parcels.add(new Parcel(id,"AP-P-"+id.toString().replace("-",""),holder,station,courier,manifest,
                    delivery && "DELIVERED".equals(status)?Boolean.TRUE:null,exception));
        }
        var state=statuses.size()==1?statuses.iterator().next():"PARTIAL";
        // Courier collection permissions are not transferable to a general Operations session.
        var detail=new Detail(point,shipment.id(),shipment.code(),state,List.copyOf(parcels),List.copyOf(steps),null);
        return new Entry(new Row(shipment.id(),shipment.code(),state,parcels.size()),detail,queues);
    }

    public Page page(Context context,SiteAccess site,UUID exact,UUID parcel,String status,UUID after,int limit) {
        if(limit<1 || limit>50) throw new IllegalArgumentException();
        var items=new ArrayList<Row>();
        long[] total={0};
        scan(context,site,exact,parcel,entry -> {
            var row=entry.row();
            if (status!=null && !status.equals(row.status())) {
                String queue=switch (status) {
                    case "HOLD" -> "hold";
                    case "DELIVERY_FAILED" -> "failed";
                    case "REATTEMPT" -> "reattempt";
                    default -> "";
                };
                if (!entry.queues().contains(queue)) return;
            }
            total[0]++;
            if ((after==null || row.shipmentId().toString().compareTo(after.toString())>0) && items.size()<=limit)
                items.add(row);
        });
        boolean more=items.size()>limit;
        if (more) items.removeLast();
        return new Page(site.site().id(),List.copyOf(items),total[0],more?items.getLast().shipmentId():null);
    }

    public Optional<Detail> detail(Context context,SiteAccess site,UUID shipment) {
        var found=new ArrayList<Detail>();
        scan(context,site,Objects.requireNonNull(shipment),null,e->found.add(e.detail()));
        return found.stream().findFirst();
    }

    public Map<String,Long> exceptionCounts(Context context,SiteAccess site) {
        var counts=new HashMap<String,Long>();
        if(site.permissions().contains("DELIVERY_ASSIGNMENT_READ")) {
            counts.put("failed",0L);counts.put("reattempt",0L);
        }
        if(site.permissions().contains("STATION_HANDBACK_READ")) counts.put("returns",0L);
        if(site.permissions().contains("DELIVERY_ELIGIBILITY_READ")) counts.put("hold",0L);
        if (!counts.isEmpty()) {
            if (!dispatch.available(resource->ops.requireCurrent(context,resource))) counts.replaceAll((k,v)->null);
            else scan(context,site,null,null,e->e.queues().forEach(key->counts.merge(key,1L,Long::sum)));
        }
        return counts;
    }
}
