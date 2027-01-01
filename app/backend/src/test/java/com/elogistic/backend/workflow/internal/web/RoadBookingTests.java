package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.StationIntake;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.pricing.api.RoadService;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class RoadBookingTests {
    private final JsonMapper json=JsonMapper.builder().build();
    private final UUID shipment=UUID.randomUUID(),parcel=UUID.randomUUID(),scan=UUID.randomUUID();
    private final StationIntake.Scan observed=new StationIntake.Scan(scan,shipment,parcel,"barcode","SIM-DROP-A1",Instant.now());
    private final PilotShipments.Parcel box=new PilotShipments.Parcel(parcel,1,
            new ShippingDrafts.Parcel("Ordinary",1,500,100,100,100,0));
    private final PilotHandling.CarrierCargo cargo=new PilotHandling.CarrierCargo(shipment,"test","PERSONAL",
            UUID.randomUUID(),null,null,UUID.randomUUID(),20000,Instant.now(),null,null,List.of(box),null);

    @Test void measurementsRequireExactScanAndPreserveTheWeightBracket() {
        var input=new HashMap<String,Object>(Map.of("scanId",scan.toString(),"weightGrams",499,
                "lengthMm",100,"widthMm",100,"heightMm",100));
        var scans=List.of(observed);
        var valid=OperationalStationHttp.measurements(json.valueToTree(List.of(input)),cargo,scans);
        assertEquals(499,valid.get(scan).weightGrams());
        for(var change:Map.<String,Object>of("scanId",UUID.randomUUID().toString(),"weightGrams",501,
                "lengthMm",251,"widthMm",-1,"heightMm",1001,"feeVnd",1).entrySet()) {
            var invalid=new HashMap<>(input);
            invalid.put(change.getKey(),change.getValue());
            assertThrows(CustomerProfileHttp.HttpProblem.class,()->
                    OperationalStationHttp.measurements(json.valueToTree(List.of(invalid)),cargo,scans));
        }
        assertThrows(CustomerProfileHttp.HttpProblem.class,()->
                OperationalStationHttp.measurements(json.valueToTree(List.of(input,input)),cargo,scans));
    }

    @Test void cutoffUsesTheLocalAcceptanceTimeAndNeverBookingTime() {
        var zone=ZoneId.of("Asia/Ho_Chi_Minh");
        var cutoff=Instant.parse("2026-12-31T09:00:00Z");
        assertFalse(RoadService.acceptsAt(Instant.parse("2026-12-31T00:59:59Z"),zone));
        assertTrue(RoadService.acceptsAt(Instant.parse("2026-12-31T01:00:00Z"),zone));
        assertTrue(RoadService.acceptsAt(Instant.parse("2026-12-31T10:59:59Z"),zone));
        assertFalse(RoadService.acceptsAt(Instant.parse("2026-12-31T11:00:00Z"),zone));
        for(var service:RoadService.values()){
            var end=Instant.parse("2026-12-31T11:00:00Z").plus(Duration.ofDays(switch(service){
                case ROAD_ECO -> 3; case ROAD_STANDARD -> 2; case ROAD_EXPRESS -> 1;
            }));
            assertEquals(end,service.firstAttemptDue(cutoff.minusNanos(1000),zone));
            assertEquals(end.plus(Duration.ofDays(1)),service.firstAttemptDue(cutoff,zone));
            assertThrows(IllegalArgumentException.class,()->service.firstAttemptDue(cutoff.plusSeconds(7200),zone));
            var midnight=Instant.parse("2026-12-31T17:00:00Z");
            assertEquals(end.plus(Duration.ofDays(1)),service.firstAttemptDueForReceipt(midnight.minusNanos(1),zone));
            assertEquals(end.plus(Duration.ofDays(1)),service.firstAttemptDueForReceipt(midnight,zone));
        }
    }
}
