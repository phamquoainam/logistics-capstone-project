package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.OperationalStationIntake.SiteAccess;
import com.elogistic.backend.dispatch.api.ShipmentMovementReads;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.orders.api.ShipmentJourneyReads;
import com.elogistic.backend.orders.api.ShipmentJourneyReads.Shipment;
import com.elogistic.backend.pricing.api.RoadService;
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
                         UUID manifestId,Boolean pod,String exception,String status,List<Step> timeline,
                         Long weightGrams,Long lengthMm,Long widthMm,Long heightMm,
                         UUID tripId,UUID assignmentId,UUID pickupRequestId,List<Attempt> attempts,String nextAction) {}
    public record Attempt(int attempt,Instant occurredAt,UUID courierId,String reason,Instant proposedAt) {}
    public record Step(String status,Instant occurredAt) {}
    public record Detail(UUID siteId,UUID shipmentId,String shipmentCode,String status,
                         List<Parcel> parcels,List<Step> timeline,String codStatus,String serviceCode) {}
    private static final Map<String,String> METRICS=Map.of(
            "BOOKED","booked","OUT_FOR_DELIVERY","outForDelivery","DELIVERED","delivered",
            "IN_TRANSIT","inTransit","RETURNING","returning","RETURNED","returned",
            "CANCELLED","cancelled","PARTIAL","partial");
    private record Entry(Row row,Detail detail,Set<String> queues) {}
    private final OperationalStaffAdmission ops;
    private final ShipmentJourneyReads orders;
    private final ShipmentMovementReads dispatch;
    private final ShipmentJourney journey;

    private final LinehaulPlanningWorkflow trips;
    @org.springframework.beans.factory.annotation.Autowired
    public OperationsShipmentRegister(OperationalStaffAdmission ops, ShipmentJourneyReads orders,
                                      ShipmentMovementReads dispatch, ShipmentJourney journey,LinehaulPlanningWorkflow trips) {
        this.ops=ops;this.orders=orders;this.dispatch=dispatch;this.journey=journey;this.trips=trips;
    }

    public OperationsShipmentRegister(OperationalStaffAdmission ops, ShipmentJourneyReads orders,
                                      ShipmentMovementReads dispatch, ShipmentJourney journey) {
        this(ops,orders,dispatch,journey,null);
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
            var history=new ArrayList<Step>();
            history.add(new Step(status,shipment.booked()));
            for (var e:timeline) if (id.equals(e.parcelId())) {
                status=e.status();
                history.add(new Step(status,e.occurredAt()));
            }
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
            var size=shipment.dimensions().get(id);
            parcels.add(new Parcel(id,"AP-P-"+id.toString().replace("-",""),holder,station,courier,manifest,
                    delivery && "DELIVERED".equals(status)?Boolean.TRUE:null,exception,status,List.copyOf(history),
                    size==null?null:size.weightGrams(),size==null?null:size.lengthMm(),
                    size==null?null:size.widthMm(),size==null?null:size.heightMm(),null,null,null,null,null));
        }
        var state=statuses.size()==1?statuses.iterator().next():"PARTIAL";
        statuses.add(state);
        for (String status:statuses) if (METRICS.containsKey(status)) queues.add(METRICS.get(status));
        String service=null;
        if (shipment.tariffVersion()!=null) {
            try { service=RoadService.reported(shipment.tariffVersion()).name(); }
            catch (IllegalStateException unsupported) { /* An unknown edition must not imply STANDARD. */ }
        }
        // Courier collection permissions are not transferable to a general Operations session.
        var detail=new Detail(point,shipment.id(),shipment.code(),state,List.copyOf(parcels),List.copyOf(steps),null,service);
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
                if (!entry.queues().contains(queue) && (!queue.isEmpty()
                        || entry.detail().parcels().stream().noneMatch(p -> p.status().equals(status)))) return;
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
        return found.stream().findFirst().map(row->references(context,site,row));
    }

    private Detail references(Context context,SiteAccess site,Detail row) {
        ShipmentJourneyReads.Access access=resource->ops.requireCurrent(context,resource);
        var rights=site.permissions();
        UUID pickup=rights.contains("PICKUP_ASSIGNMENT_READ")
                ?orders.pickupRequest(access,row.shipmentId(),row.siteId()):null;
        boolean delivery=rights.contains("DELIVERY_ASSIGNMENT_READ") && rights.contains("RECEIVING_READ")
                && site.site().capabilities().contains("LINEHAUL_RECEIVING");
        var assignments=delivery?dispatch.deliveries(access,row.siteId(),row.shipmentId())
                :List.<ShipmentMovementReads.Delivery>of();
        var history=assignments.isEmpty()?List.<ShipmentJourneyReads.Attempt>of():orders.attempts(access,row.shipmentId());
        var tripByManifest=new HashMap<UUID,UUID>();
        if (trips!=null && rights.contains("TRANSFER_READ") && row.parcels().stream().anyMatch(p->p.manifestId()!=null)) {
            UUID after=null;
            do {
                var page=trips.list(context,row.siteId(),null,null,after,20);
                for (var trip:page.items()) tripByManifest.put(trip.manifestId(),trip.id());
                after=page.nextAfter();
            } while (after!=null);
        }
        var parcels=new ArrayList<Parcel>();
        for (var p:row.parcels()) {
            var local=assignments.stream().filter(d->d.parcel().equals(p.parcelId()) && !d.revoked()).toList();
            var assignment=local.isEmpty()?null:local.getFirst();
            var attempts=history.stream().filter(h->h.parcelId().equals(p.parcelId()) && local.stream()
                    .anyMatch(d->d.id().equals(h.assignmentId()) && d.courier().equals(h.courierId()))).toList();
            String action=null;
            if (assignment!=null && assignment.held() && !attempts.isEmpty() && "DELIVERY_FAILED".equals(p.exception())) {
                var last=attempts.getLast();
                if (last.assignmentId().equals(assignment.id()))
                    action=failureAction(last,rights,Instant.now());
            }
            parcels.add(new Parcel(p.parcelId(),p.barcode(),p.custody(),p.stationCode(),p.courierId(),p.manifestId(),
                    p.pod(),p.exception(),p.status(),p.timeline(),p.weightGrams(),p.lengthMm(),p.widthMm(),p.heightMm(),
                    tripByManifest.get(p.manifestId()),assignment==null?null:assignment.id(),pickup,
                    assignment==null?null:attempts.stream().map(h->new Attempt(h.attempt(),h.occurredAt(),
                            h.courierId(),h.reason(),h.proposedAt())).toList(),action));
        }
        ops.requireCurrent(context);
        return new Detail(row.siteId(),row.shipmentId(),row.shipmentCode(),row.status(),List.copyOf(parcels),
                row.timeline(),row.codStatus(),row.serviceCode());
    }

    static String failureAction(ShipmentJourneyReads.Attempt last, Collection<String> rights, Instant now) {
        if (now.isBefore(last.occurredAt())) return "VERIFY";
        if ("HANDBACK".equals(last.decision()) || last.attempt()>=2 || "REFUSED".equals(last.reason())
                || !now.isBefore(last.occurredAt().plusSeconds(86400)))
            return rights.contains("STATION_HANDBACK_READ") ? "HANDBACK" : "VERIFY";
        if (last.nonCod() && last.decision()==null && rights.contains("DELIVERY_ASSIGNMENT_WRITE")
                && Set.of("RECIPIENT_ABSENT","RECIPIENT_RESCHEDULED").contains(last.reason()))
            return "REATTEMPT";
        return "VERIFY";
    }

    public record Task(String kind,UUID id,String status,int parcelCount,Instant occurredAt) {}
    public record Courier(UUID courierId,int assigned,int held,int remaining,int completed,int failed,List<Task> tasks) {}

    public List<Courier> couriers(Context context,SiteAccess site) {
        if (!"STATION".equals(site.site().type()) || !site.site().capabilities().contains("LINEHAUL_RECEIVING")
                || !site.permissions().containsAll(List.of("SITE_READ","STATION_INVENTORY_READ",
                "RECEIVING_READ","DELIVERY_ASSIGNMENT_READ"))) return null;
        ShipmentJourneyReads.Access access=resource->ops.requireCurrent(context,resource);
        if (!dispatch.available(access)) return null;
        var rows=dispatch.deliveries(access,site.site().id(),null);
        var ids=rows.stream().map(ShipmentMovementReads.Delivery::shipment).distinct().toList();
        var events=new HashMap<UUID,List<ShipmentJourney.Fact>>();
        for (int start=0;start<ids.size();start+=100)
            events.putAll(journey.facts(access,ids.subList(start,Math.min(ids.size(),start+100))).byShipment());
        ops.requireCurrent(context);
        return loads(rows,events,site.site().id());
    }

    // The newest assignment owns the workload. A successor does not move the parcel a second time.
    static List<Courier> loads(List<ShipmentMovementReads.Delivery> rows,
                               Map<UUID,List<ShipmentJourney.Fact>> events,UUID site) {
        var byCourier=new LinkedHashMap<UUID,Map<UUID,List<ShipmentMovementReads.Delivery>>>();
        var active=new HashSet<UUID>();
        for (var d:rows) {
            if (!d.revoked() && !active.add(d.parcel())) continue;
            byCourier.computeIfAbsent(d.courier(),k->new LinkedHashMap<>())
                    .computeIfAbsent(d.id(),k->new ArrayList<>()).add(d);
        }
        var result=new ArrayList<Courier>();
        for (var group:byCourier.entrySet()) {
            int assigned=0,held=0,remaining=0,completed=0,failed=0;
            var tasks=new ArrayList<Task>();
            for (var items:group.getValue().values()) {
                var statuses=new HashSet<String>();
                for (var item:items) {
                    if (item.revoked()) { statuses.add("REVOKED"); continue; }
                    assigned++;
                    String status="ASSIGNED";
                    for (var event:events.getOrDefault(item.shipment(),List.of())) {
                        if (!event.parcel().equals(item.parcel()) || event.at().isBefore(item.assignedAt())) continue;
                        if (site.equals(event.site()) && item.courier().equals(event.courier())
                                && Set.of("STATION_DELIVERY_RELEASE","REATTEMPT").contains(event.kind()))
                            status="OUT_FOR_DELIVERY";
                        if ("OUT_FOR_DELIVERY".equals(status) && Set.of("DELIVERED","DELIVERY_FAILED").contains(event.kind()))
                            status=event.kind();
                        if ("STATION_HANDBACK".equals(event.kind()) && site.equals(event.site())) status="HANDBACK";
                    }
                    if ("DELIVERED".equals(status)) completed++;
                    else if ("DELIVERY_FAILED".equals(status) || "HANDBACK".equals(status)) failed++;
                    else remaining++;
                    if (item.held() && Set.of("OUT_FOR_DELIVERY","DELIVERY_FAILED").contains(status)) held++;
                    statuses.add(status);
                }
                var first=items.getFirst();
                tasks.add(new Task("DELIVERY",first.id(),statuses.size()==1?statuses.iterator().next():"PARTIAL",
                        items.size(),first.assignedAt()));
            }
            result.add(new Courier(group.getKey(),assigned,held,remaining,completed,failed,List.copyOf(tasks)));
        }
        return List.copyOf(result);
    }

    public Map<String,Long> exceptionCounts(Context context,SiteAccess site) {
        var counts=new HashMap<String,Long>();
        METRICS.values().forEach(key->counts.put(key,0L));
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
