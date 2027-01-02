package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.ShipmentMovementReads;
import com.elogistic.backend.dispatch.api.ShipmentMovementReads.Movement;
import com.elogistic.backend.orders.api.ShipmentJourneyReads;
import com.elogistic.backend.orders.api.ShipmentJourneyReads.Event;
import com.elogistic.backend.orders.api.ShipmentJourneyReads.History;
import com.elogistic.backend.workflow.internal.ShipmentJourney;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerJourneyFilterTests {
    private final ShipmentJourneyReads orders=mock(ShipmentJourneyReads.class);
    private final ShipmentMovementReads dispatch=mock(ShipmentMovementReads.class);
    private final ShipmentJourney source=new ShipmentJourney(orders,dispatch);
    private final UUID shipment=UUID.randomUUID(), first=UUID.randomUUID(), second=UUID.randomUUID();
    private final Map<UUID,List<UUID>> candidates=Map.of(shipment,List.of(first,second));
    private final Instant now=Instant.parse("2026-11-13T05:00:00Z");

    private Set<UUID> match(String category) {
        var parameters=new HashMap<>(Map.of("journey",category,"page","1"));
        var filter=CustomerJourneyFilter.extract(parameters,source,()->{});
        assertEquals(Map.of("page","1"),parameters);
        return filter.matching(candidates);
    }

    private void history(Event... events) {
        when(dispatch.available(any())).thenReturn(true);
        when(orders.history(any(),eq(List.of(shipment)))).thenReturn(new History(List.of(events),List.of()));
    }

    private Movement movement(String status,UUID parcel,long seconds) {
        return new Movement(shipment,parcel,status,now.plusSeconds(seconds),null,null,null,null);
    }

    @Test void partialDeliveryNeedsEveryParcelAndOnlyCurrentMovementsCount() {
        var delivered=new Event(shipment,first,"DELIVERED",now);
        history(delivered);
        assertTrue(match("COMPLETED").isEmpty());
        when(dispatch.movements(any(),eq(List.of(shipment)))).thenReturn(List.of(
                movement("OUTBOUND_HANDOVER",second,1)));
        assertTrue(match("TRANSIT").isEmpty());
        when(dispatch.movements(any(),eq(List.of(shipment)))).thenReturn(List.of(
                movement("DEPARTED",second,2)));
        assertEquals(Set.of(shipment),match("TRANSIT"));
        assertTrue(match("COMPLETED").isEmpty());
        history(delivered,new Event(shipment,second,"DELIVERED",now.plusSeconds(3)));
        assertTrue(match("TRANSIT").isEmpty());
        assertEquals(Set.of(shipment),match("COMPLETED"));
    }

    @Test void approvedReturnIsNeitherTransitNorReceiptBySender() {
        history(new Event(shipment,first,"RETURN_APPROVED",now),new Event(shipment,second,"RETURN_APPROVED",now));
        when(dispatch.movements(any(),eq(List.of(shipment)))).thenReturn(List.of(
                movement("DEPARTED",second,1),movement("RETURN_TO_SENDER",first,2)));
        assertTrue(match("TRANSIT").isEmpty());
        assertTrue(match("RETURNED").isEmpty());
        when(dispatch.movements(any(),eq(List.of(shipment)))).thenReturn(List.of(
                movement("RETURN_TO_SENDER",first,2),movement("RETURN_TO_SENDER",second,3)));
        assertEquals(Set.of(shipment),match("RETURNED"));
    }

    @Test void cancellationRequiresTheWholeShipment() {
        history(new Event(shipment,first,"CANCELLED",now));
        assertTrue(match("CANCELLED").isEmpty());
        history(new Event(shipment,first,"CANCELLED",now),new Event(shipment,second,"CANCELLED",now));
        assertEquals(Set.of(shipment),match("CANCELLED"));
    }

    @Test void invalidQueryOrUnavailableSourcesNeverFallBackToUnfilteredResults() {
        for (var query:List.of(Map.of("journey","TRANSIT","status","AT_STATION"),Map.of("journey","UNKNOWN")))
            assertEquals(400,assertThrows(CustomerProfileHttp.HttpProblem.class,()->
                    CustomerJourneyFilter.extract(new HashMap<>(query),source,()->{})).status);
        assertEquals(503,assertThrows(CustomerProfileHttp.HttpProblem.class,()->match("TRANSIT")).status);
        assertEquals(503,assertThrows(CustomerProfileHttp.HttpProblem.class,()->
                CustomerJourneyFilter.extract(new HashMap<>(Map.of("journey","TRANSIT")),null,()->{})).status);
        verifyNoInteractions(orders);
    }
}
