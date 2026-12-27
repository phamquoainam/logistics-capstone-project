package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.orders.api.StationParcelReads.Label;
import com.elogistic.backend.workflow.internal.StationInventoryQueries;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class NativeCodCohortProofTests {
    private final UUID shipment=UUID.randomUUID(), one=UUID.randomUUID(), two=UUID.randomUUID();
    private final Label first=new Label(one,shipment,"A");
    private final List<Label> labels=List.of(first,new Label(two,shipment,"B"));
    @Test void noLoadOrSyntheticPath() {
        NativeCodCohortProof.Device legacy = h -> fail();
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.requireDevice(legacy,null,true,"3310"));
        NativeCodCohortProof.CollectionDevice device = (h,p,r) -> fail();
        NativeCodCohortProof.requireDevice(device,null,true,"3310");
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.requireDevice(null,null,true,"3310"));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.requireDevice(device,new Object(),true,"3310"));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.requireDevice(device,null,false,"3310"));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.requireDevice(device,null,true,""));
    }
    @Test void sourcePolicyOnly() {
        var p=new HashMap<String,Object>();
        var from=Instant.parse("2026-12-17T12:00:00.000001Z");
        var until=from.plusSeconds(600);
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.configurePolicy(p,from,until,from));
        p.put("shipping.pilot.environment","TEST");
        p.put("customer.rollout","SANDBOX");
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.configurePolicy(p,from,until,until));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.configurePolicy(p,from,until,from.minusNanos(1)));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.configurePolicy(p,from,until.plusNanos(1),from));
        assertEquals(2,p.size());
        NativeCodCohortProof.configurePolicy(p,from,until,from);
        assertEquals(from.toString(),p.get("shipping.pilot.cod-policy-from"));
        assertEquals(until.toString(),p.get("shipping.pilot.cod-policy-until"));
        assertEquals(true,p.get("shipping.pilot.cod-recovery-enabled"));
        assertFalse(p.containsKey("shipping.pilot.cod-booking-enabled"));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.configurePolicy(p,from,until,from));
    }
    @Test void exactLabelsAndItems() {
        NativeCodCohortProof.requirePair(labels,List.of(two,one));
        UUID station=UUID.randomUUID();
        var held=labels.stream().map(label->new StationInventoryQueries.Item(label.parcelId(),
                label.shipmentId(),label.barcode(),new StationInventoryQueries.Holder(station,"A"),null)).toList();
        var page=new StationInventoryQueries.Page(station,held,2,null);
        CurrentLegCommandPostgresCases.BatchLeg.check(page,station,labels.reversed());
        assertThrows(AssertionError.class,()->CurrentLegCommandPostgresCases.BatchLeg.check(page,UUID.randomUUID(),labels));
        assertThrows(AssertionError.class,()->CurrentLegCommandPostgresCases.BatchLeg.check(page,station,
                List.of(first,new Label(two,UUID.randomUUID(),"B"))));
        assertThrows(AssertionError.class,()->CurrentLegCommandPostgresCases.BatchLeg.check(
                new StationInventoryQueries.Page(station,held,3,one),station,labels));
        var expired=new CurrentLegCommandPostgresCases.BatchLeg(true,Instant.EPOCH,List.of(),labels);
        assertThrows(IllegalStateException.class,expired::requireLive);
        for (var other:List.of(first,new Label(two,shipment,"A"),new Label(two,UUID.randomUUID(),"B")))
            assertThrows(IllegalStateException.class,()->NativeCodCohortProof.shipment(List.of(first,other)));
        for (var items:List.of(List.of(one),List.of(one,one),List.of(one,UUID.randomUUID()),List.of(two,one,one)))
            assertThrows(IllegalStateException.class,()->NativeCodCohortProof.requirePair(labels,items));
    }
    @Test void baselineProtectsCodAndUnrelatedAttempts() {
        var keys = new HashSet<>(List.of("commercial:orders.delivery_attempt",
                "commercial:orders.delivery_pod_reservation", "commercial:orders.delivery_pod_evidence",
                "orders.terminal_delivery_revision","commercial:orders.terminal_delivery_revision",
                "commercial:orders.cod_delivery_attempt","commercial:orders.failed_delivery_attempt",
                "commercial:finance.cod_collection","commercial:finance.cod_collection_item"));
        keys.removeIf(CourierCompletionWriterPostgresCases::completionWrite);
        assertEquals(Set.of("commercial:orders.cod_delivery_attempt","commercial:orders.failed_delivery_attempt",
                "commercial:finance.cod_collection","commercial:finance.cod_collection_item"), keys);
    }
    @Test void exactCommercialDelta() {
        var before=Map.of("commercial:finance.cod_collection","EMPTY","commercial:finance.cod_collection_item","EMPTY",
                "commercial:orders.cod_delivery_attempt","EMPTY","actual-custody","unchanged",
                "commercial:finance.cod_obligation","unchanged");
        var after=new HashMap<>(before);
        before.forEach((k,v)->{if (v.equals("EMPTY")) after.put(k,"a".repeat(32));});
        NativeCodCohortProof.compare(before,after);
        NativeCodCohortProof.Batch.requireDelta(before,after,0);
        var second=new HashMap<>(after);
        var third=new HashMap<>(after);
        before.forEach((k,v)->{
            if(v.equals("EMPTY")) {
                second.put(k,"b".repeat(32));
                third.put(k,"c".repeat(32));
            }
        });
        NativeCodCohortProof.Batch.requireDelta(after,second,1);
        NativeCodCohortProof.Batch.requireDelta(second,third,2);
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.compare(after,second));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.Batch.requireDelta(after,second,0));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.Batch.requireDelta(before,after,1));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.Batch.requireDelta(second,third,3));
        for(var key:before.keySet()) {
            var wrong=new HashMap<>(second);
            wrong.put(key,before.get(key).equals("EMPTY")?after.get(key):"changed");
            assertThrows(IllegalStateException.class,()->NativeCodCohortProof.Batch.requireDelta(after,wrong,1));
        }
        var three=Map.of(shipment,UUID.randomUUID(),one,UUID.randomUUID(),two,UUID.randomUUID());
        NativeCodCohortProof.Batch.requireOriginals(three);
        for(var wrong:List.of(Map.of(one,shipment,two,shipment),Map.of(one,shipment,two,shipment,UUID.randomUUID(),UUID.randomUUID()),
                Map.of(one,shipment,two,UUID.randomUUID(),UUID.randomUUID(),new UUID(0,0))))
            assertThrows(IllegalStateException.class,()->NativeCodCohortProof.Batch.requireOriginals(wrong));
        for (var key:before.keySet()) {
            var changed=new HashMap<>(after);changed.put(key,before.get(key).equals("EMPTY")?"EMPTY":"another");
            assertThrows(IllegalStateException.class,()->NativeCodCohortProof.compare(before,changed));
        }
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.compare(after,after));
        after.put("extra","unexpected");
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.compare(before,after));
    }
    @Test void exactlyOneReceiptForBothCommittedItems() {
        var time=Instant.parse("2026-12-19T17:15:59.987654Z");
        var r=new NativeCodCohortProof.Receipt(UUID.randomUUID(),time);
        var left=new NativeCodCohortProof.Item(one,r);
        var right=new NativeCodCohortProof.Item(two,r);
        assertEquals(r,NativeCodCohortProof.receipt(labels,List.of(right,left)));
        for(var wrong:List.of(new NativeCodCohortProof.Receipt(UUID.randomUUID(),time),
                              new NativeCodCohortProof.Receipt(r.collectionId(),time.plusNanos(1000))))
            assertThrows(IllegalStateException.class,()->NativeCodCohortProof.receipt(labels,
                    List.of(left,new NativeCodCohortProof.Item(two,wrong))));
        for(var bad:List.of(List.of(left),List.of(right,right),List.of(left,right,right)))
            assertThrows(IllegalStateException.class,()->NativeCodCohortProof.receipt(labels,bad));
        assertEquals("Receipt[redacted]",r.toString());
        assertEquals("Item[redacted]",left.toString());
    }
}
