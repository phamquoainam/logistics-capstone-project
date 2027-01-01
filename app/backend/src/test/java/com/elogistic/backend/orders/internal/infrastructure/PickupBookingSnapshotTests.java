package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.pricing.api.BusinessQuotes;
import com.elogistic.backend.pricing.api.PickupSelection;
import com.elogistic.backend.pricing.api.PilotQuotes.*;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupBookingSnapshotTests {
    private final JsonMapper json = JsonMapper.builder().build();
    private final Instant time = Instant.parse("2026-12-16T01:30:00Z");
    private final Route pickup = new Route("V1","FROM","TO","INTRA",null);
    private final Route drop = new Route("V1","FROM","TO","INTRA","DROP");
    private final PickupSelection.Choice choice = new PickupSelection.Choice(randomUUID(), 3);
    private final PickupSelection selected = PickupSelection.issue(new PickupSelection.Offer(choice,
            "ROAD_STANDARD", ZoneId.of("Asia/Ho_Chi_Minh"), time, time.plusSeconds(60).plusNanos(123000),
            randomUUID(), 7, randomUUID(), 9), "TEST", "FROM", "V1", 0L);
    private final List<Parcel> parcels = List.of(new Parcel(10,20,30,40));
    private final List<Line> lines = List.of(new Line(1,10,10,1000));

    private Quote personal(Route route, PickupSelection selection) {
        return new Quote(randomUUID(),randomUUID(),randomUUID(),1,"T",route,parcels,lines,
                1000,"tax",time,time.plusSeconds(900),randomUUID(),selection);
    }

    private BusinessQuotes.Quote business(Route route, PickupSelection selection) {
        return new BusinessQuotes.Quote(randomUUID(),randomUUID(),null,randomUUID(),randomUUID(),1,
                randomUUID(),2,"T",route,parcels,lines,1000,"tax",time,time.plusSeconds(900),randomUUID(),selection);
    }

    @Test void privatePersonalAndBusinessSnapshotsRoundTripWithoutPublicDisclosure() {
        var p = personal(pickup,selected);
        var b = business(pickup,selected);
        assertEquals(p,json.readValue(BookingQuoteSnapshot.encode(p), Quote.class));
        assertEquals(b,json.readValue(BookingQuoteSnapshot.encode(b), BusinessQuotes.Quote.class));
        for (var quote : List.of(p,b)) {
            var exposed = json.writeValueAsString(quote);
            assertFalse(exposed.contains("pickupSelection"));
            assertFalse(exposed.contains(selected.stationId().toString()));
        }
        var saved = json.readTree(BookingQuoteSnapshot.encode(b)).path("pickupSelection");
        assertEquals(14,saved.size());
        assertEquals("2026-12-16T01:30:00.000000Z",saved.path("startsAt").asString());
        assertEquals("2026-12-16T01:31:00.000123Z",saved.path("endsAt").asString());
        assertTrue(saved.path("surchargeVnd").isIntegralNumber());
        assertEquals(0,saved.path("surchargeVnd").asLong());
    }

    @Test void combinedCodAndPickupKeepPrivateProofsAndNeverQualifyAsOrdinaryDelivery() {
        var personal = new BusinessQuotes.CodSelection(5_000_000,"VND","PERSONAL_COD_CASH_V1","TEST",time,time.plusSeconds(900));
        var merchant = new BusinessQuotes.CodSelection(10_000_000,"VND","BUSINESS_COD_CASH_V1","TEST",time,time.plusSeconds(900));
        var p = new Quote(randomUUID(),randomUUID(),randomUUID(),1,"T",pickup,parcels,lines,
                1000,"tax",time,time.plusSeconds(900),randomUUID(),selected,personal);
        var b = new BusinessQuotes.Quote(randomUUID(),randomUUID(),null,randomUUID(),randomUUID(),1,
                randomUUID(),2,"T",pickup,parcels,lines,1000,"tax",time,time.plusSeconds(900),randomUUID(),merchant,selected);
        var raw = BookingQuoteSnapshot.encode(p);
        assertEquals(p,json.readValue(raw,Quote.class));
        assertEquals(b,json.readValue(BookingQuoteSnapshot.encode(b),BusinessQuotes.Quote.class));
        assertFalse(json.writeValueAsString(p).contains("codSelection"));
        assertFalse(json.writeValueAsString(b).contains("pickupSelection"));
        assertFalse(JdbcDeliveryRestrictionReads.knownNonCodFormat("PERSONAL",raw,p.consumedBy(),p.id().toString(),1));
        assertTrue(JdbcDeliveryRestrictionReads.knownDeliveryFormat("PERSONAL",raw,p.consumedBy(),p.id().toString(),1));
        assertTrue(JdbcDeliveryRestrictionReads.knownDeliveryFormat("BUSINESS",BookingQuoteSnapshot.encode(b),b.consumedBy(),b.id().toString(),1));
        assertThrows(IllegalStateException.class, () -> JdbcDeliveryRestrictionReads.knownDeliveryFormat("PERSONAL",
                raw.replace("PERSONAL_COD_CASH_V1","BUSINESS_COD_CASH_V1"),p.consumedBy(),p.id().toString(),1));
    }

    @Test void dropOffJsonStaysClosedAndOnlyExplicitPickupChangesFingerprintInput() {
        var p = personal(drop,null);
        var b = business(drop,null);
        assertTrue(JdbcDeliveryRestrictionReads.knownBookingFormat("PERSONAL",BookingQuoteSnapshot.encode(p),
                p.consumedBy(),p.id().toString(),1));
        assertTrue(JdbcDeliveryRestrictionReads.knownBookingFormat("BUSINESS",BookingQuoteSnapshot.encode(b),
                b.consumedBy(),b.id().toString(),1));
        var legacy = new Request(p.draftId(),1,drop,parcels,true);
        var merchant = new BusinessQuotes.Request(b.preparationId(),1,null,drop,parcels,true);
        assertFalse(json.writeValueAsString(legacy).contains("pickup"));
        assertFalse(json.writeValueAsString(merchant).contains("pickup"));
        var selectedRequest = new Request(p.draftId(),1,pickup,parcels,true,choice);
        var changed = new Request(p.draftId(),1,pickup,parcels,true,new PickupSelection.Choice(choice.slotId(),4));
        assertNotEquals(json.writeValueAsString(selectedRequest),json.writeValueAsString(changed));
    }

    @Test void ambiguousMethodSubstitutedOriginAndMissingFeeAreDenied() {
        assertThrows(IllegalStateException.class, () -> BookingQuoteSnapshot.encode(personal(drop,selected)));
        assertThrows(IllegalStateException.class, () -> BookingQuoteSnapshot.encode(business(pickup,null)));
        assertThrows(IllegalStateException.class, () -> BookingQuoteSnapshot.encode(
                personal(new Route("V1","OTHER","TO","INTRA",null),selected)));
        var raw = json.writeValueAsString(selected);
        assertThrows(RuntimeException.class, () ->
                json.readValue(raw.replace("\"surchargeVnd\":0","\"surchargeVnd\":null"), PickupSelection.class));
    }
}
