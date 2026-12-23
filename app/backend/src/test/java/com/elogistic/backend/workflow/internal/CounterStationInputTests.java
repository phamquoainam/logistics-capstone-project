package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.CounterBookingReads.*;
import com.elogistic.backend.orders.api.CounterStationInputs.*;
import com.elogistic.backend.orders.api.ShippingDrafts.*;
import com.elogistic.backend.orders.internal.application.StationInputFingerprint;
import com.elogistic.backend.pricing.api.PilotQuotes.Route;
import com.elogistic.backend.pricing.internal.application.StationInputProtection;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcPilotQuoteStore;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.*;

class CounterStationInputTests {
    private final Revision tx = new Revision(UUID.randomUUID(), 1);
    private final Revision site = new Revision(UUID.randomUUID(), 7);
    private final Scope scope = new Scope(tx, new Station(site), UUID.randomUUID());
    private final Route route = new Route("dataset", "A", "B", "INTER", "station");
    private final Address address = new Address("VN", "Vùng", "Xã", "Số 1");
    private final Contact sender = new Contact(" Test ", "0901234567", address);
    private final Contact receiver = new Contact("Nhận", "0901234568", address);
    private final List<Parcel> parcels = List.of(new Parcel("A", 1, 501, 50, 60, 70, 0),
            new Parcel("B", 2, 502, 51, 61, 71, 45));
    private final Input input = new Input(null, null, sender, receiver, parcels);
    private final Selection selected = selection(scope, route, input);
    private final byte[] first = randomKey();
    private final byte[] next = randomKey();
    private final StationInputFingerprint signer = signer(Map.of("old", first), "old");

    private static byte[] randomKey() {
        var key = new byte[32];
        new SecureRandom().nextBytes(key);
        return key;
    }

    private static StationInputFingerprint signer(Map<String, byte[]> keys, String active) {
        var store = new JdbcPilotQuoteStore(new DriverManagerDataSource(), keys, active);
        return new StationInputFingerprint(new StationInputProtection(store));
    }

    private static Selection selection(Scope scope, Route route, Input input) {
        return new Selection(scope, route, "ROAD_STANDARD", true, true, input);
    }

    @Test void normalizedContactAndRotatedKeyPreserveTheOriginalProof() {
        var proof = signer.fingerprint(selected);
        var equivalent = new Input(null, null, new Contact("Test", "+84901234567", address), receiver, parcels);
        var rotated = signer(Map.of("old", first, "next", next), "next");
        rotated.verify(selection(scope, route, equivalent), proof);
        assertEquals("next", rotated.fingerprint(selected).keyId());
        assertThrows(IllegalArgumentException.class, () -> signer(Map.of("next", next), "next").verify(selected, proof));
        assertThrows(IllegalStateException.class, () -> signer(Map.of("old", next), "old").verify(selected, proof));
        proof.digest()[0] ^= 1;
        signer.verify(selected, proof);
        assertFalse(selected.toString().contains(sender.phone()));
        assertFalse(proof.toString().contains("old"));
    }

    @Test void bindsRevisionOperatorStationRouteAndService() {
        var proof = signer.fingerprint(selected);
        for (var other : List.of(new Scope(new Revision(tx.id(), 2), scope.counter(), scope.operator()),
                new Scope(new Revision(UUID.randomUUID(), 1), scope.counter(), scope.operator()),
                new Scope(tx, new Station(new Revision(site.id(), 8)), scope.operator()),
                new Scope(tx, new Station(new Revision(UUID.randomUUID(), 7)), scope.operator()),
                new Scope(tx, scope.counter(), UUID.randomUUID())))
            assertThrows(IllegalStateException.class, () -> signer.verify(selection(other, route, input), proof));
        for (var other : List.of(new Route("dataset", "A", "C", "INTER", "station"),
                new Route("changed", "A", "B", "INTER", "station"),
                new Route("dataset", "A", "B", "INTER", "other")))
            assertThrows(IllegalStateException.class, () -> signer.verify(selection(scope, other, input), proof));
        assertThrows(IllegalStateException.class, () -> signer.verify(
                new Selection(scope, route, "other", true, true, input), proof));
    }

    @Test void bindsExplicitNullsContactsAndOrderedParcelDetails() {
        var proof = signer.fingerprint(selected);
        for (var other : List.of(new Input("null", null, sender, receiver, parcels),
                new Input(null, "null", sender, receiver, parcels),
                new Input(null, null, receiver, sender, parcels),
                new Input(null, null, sender, receiver, parcels.reversed()),
                new Input(null, null, sender, receiver, List.of(parcels.getFirst(),
                        new Parcel("B", 2, 502, 51, 61, 71, 46)))))
            assertThrows(IllegalStateException.class, () -> signer.verify(selection(scope, route, other), proof));
    }

    @Test void onlyVerifiedStandardGoodsProjectToAnonymousPricingFacts() {
        var proof = signer.fingerprint(selected);
        var authorized = signer.forPricing(selected, proof);
        assertEquals(site.id(), authorized.station());
        assertEquals(site.version(), authorized.stationVersion());
        assertEquals(tx.id(), authorized.transaction());
        assertEquals(tx.version(), authorized.version());
        assertEquals(scope.operator(), authorized.operator());
        assertEquals(route, authorized.route());
        assertEquals(2, authorized.parcels().size());
        assertEquals(501, authorized.parcels().getFirst().weightGrams());
        assertEquals(502, authorized.parcels().getLast().weightGrams());
        authorized.inputMac()[0] ^= 1;
        assertArrayEquals(proof.digest(), authorized.inputMac());
        assertEquals("CounterQuoteInput[redacted]", authorized.toString());
        var changed = selection(scope, route, new Input(null,null,receiver,sender,parcels));
        assertThrows(IllegalStateException.class, () -> signer.forPricing(changed, proof));
        var unsupported = new Selection(scope,route,"OTHER",true,true,input);
        assertThrows(IllegalArgumentException.class, () -> signer.forPricing(unsupported,signer.fingerprint(unsupported)));
    }

    @Test void noCounterReadsOrQuotesOutsideTheirOriginalTestTransaction() {
        var source = new DriverManagerDataSource();
        var keys = Map.of("quote", first);
        assertThrows(com.elogistic.backend.pricing.api.PilotQuoteFailure.class,
                () -> new com.elogistic.backend.pricing.internal.infrastructure.JdbcCounterQuotes(
                        source, "PRODUCTION", keys, "quote"));
        var quotes = new com.elogistic.backend.pricing.internal.infrastructure.JdbcCounterQuotes(
                source, "TEST", keys, "quote");
        var key = UUID.randomUUID();
        assertThrows(IllegalStateException.class, () -> quotes.issue(r -> fail(),key));
        assertThrows(IllegalStateException.class, () -> quotes.recover(r -> fail(),key));
        assertThrows(IllegalStateException.class, () -> quotes.consume(r -> fail(),key,UUID.randomUUID()));
    }

    @Test void rejectsPartnerCodMissingProofAndInvalidInputs() {
        var partner = new Scope(tx, new Partner(site, UUID.randomUUID(), tx, site), scope.operator());
        for (var invalid : List.of(selection(partner, route, input),
                new Selection(scope, route, "service", true, false, input),
                new Selection(scope, route, "service", false, true, input),
                selection(scope, route, new Input(null, null, sender, receiver, List.of())),
                selection(scope, new Route("dataset", "A", "B", "INTER", " "), input)))
            assertThrows(IllegalArgumentException.class, () -> signer.fingerprint(invalid));
        assertThrows(IllegalStateException.class, () -> signer.verify(selected, null));
        assertThrows(IllegalArgumentException.class, () -> new Fingerprint("old", new byte[31]));
    }
}
