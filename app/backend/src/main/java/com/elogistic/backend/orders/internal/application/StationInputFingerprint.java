package com.elogistic.backend.orders.internal.application;

import com.elogistic.backend.orders.api.CounterBookingReads.Station;
import com.elogistic.backend.orders.api.CounterStationInputs;
import com.elogistic.backend.orders.api.ShippingDrafts.Contact;
import com.elogistic.backend.orders.internal.domain.ShippingPreparation;
import com.elogistic.backend.pricing.api.CounterInputProtection;
import com.elogistic.backend.pricing.api.CounterQuotes;
import com.elogistic.backend.pricing.api.PilotQuotes;
import java.security.MessageDigest;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.json.JsonMapper;

/** One positional encoding for verification, Quote and Booking. Never accept client JSON as a MAC input. */
public final class StationInputFingerprint implements CounterStationInputs {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final CounterInputProtection protection;

    public StationInputFingerprint(CounterInputProtection protection) {
        this.protection = Objects.requireNonNull(protection);
    }

    @Override public Fingerprint fingerprint(Selection selected) {
        return sign(selected, protection.activeKey());
    }

    @Override public void verify(Selection selected, Fingerprint locked) {
        if (locked == null || !MessageDigest.isEqual(locked.digest(), sign(selected, locked.keyId()).digest()))
            throw new IllegalStateException("COUNTER_INPUT_MISMATCH");
    }

    @Override public CounterQuotes.Input forPricing(Selection selected, Fingerprint locked) {
        verify(selected, locked);
        if (!"ROAD_STANDARD".equals(selected.service())) throw new IllegalArgumentException("COUNTER_SERVICE_INVALID");
        var scope = selected.scope();
        var revision = scope.transaction();
        var station = scope.counter().station();
        var facts = ShippingPreparation.normalize(selected.snapshot()).parcels().stream().map(p ->
                new PilotQuotes.Parcel(p.weightGrams(), p.lengthMm(), p.widthMm(), p.heightMm())).toList();
        return new CounterQuotes.Input(revision.id(), revision.version(), station.id(), station.version(),
                scope.operator(), selected.route(), facts, locked.digest());
    }

    private Fingerprint sign(Selection selected, String keyId) {
        if (selected == null || selected.scope() == null || !(selected.scope().counter() instanceof Station station)
                || !selected.ordinaryGoods() || !selected.nonCod() || selected.route() == null)
            throw new IllegalArgumentException("COUNTER_STATION_REQUIRED");
        var scope = selected.scope();
        var tx = scope.transaction();
        var site = station.station();
        var route = selected.route();
        var input = ShippingPreparation.normalize(selected.snapshot());
        var parcels = input.parcels().stream().map(p -> List.of(p.description(), p.quantity(),
                p.weightGrams(), p.lengthMm(), p.widthMm(), p.heightMm(), p.declaredValueVnd())).toList();
        var encoded = JSON.writeValueAsString(new Object[] {
                tx.id(), tx.version(), site.id(), site.version(), scope.operator(),
                code(route.datasetVersion()), code(route.originCode()), code(route.dropOffCode()),
                code(route.destinationCode()), code(route.classification()), code(selected.service()),
                selected.ordinaryGoods(), selected.nonCod(), input.reference(), input.instructions(),
                contact(input.sender()), contact(input.recipient()), parcels
        });
        // Do not let replacement bytes collapse two malformed Unicode inputs to the same MAC.
        if (encoded.codePoints().anyMatch(cp -> cp >= 0xd800 && cp <= 0xdfff))
            throw new IllegalArgumentException("COUNTER_INPUT_INVALID");
        return new Fingerprint(keyId, protection.authenticate(keyId, tx.id(), encoded));
    }

    private static String code(String value) {
        if (value == null || value.isBlank() || !value.equals(value.strip()))
            throw new IllegalArgumentException("COUNTER_ROUTE_REQUIRED");
        return value;
    }

    private static List<String> contact(Contact contact) {
        var address = contact.address();
        return List.of(contact.name(), contact.phone(), address.country(), address.administrativeArea(),
                address.locality(), address.addressLine());
    }
}
