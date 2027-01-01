package com.elogistic.backend.pricing.internal.application;

import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.api.PilotQuotes.*;
import com.elogistic.backend.pricing.internal.application.port.PilotQuoteStore;
import com.elogistic.backend.pricing.internal.domain.QuoteSnapshotPolicy;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PilotQuoteSnapshotTests {
    private static final Instant START = Instant.parse("2026-12-01T10:00:00Z");
    private static final Rules ORIGINAL = rules("original", 25000);
    private static Rules rules(String id, long first) {
        return new Rules(id, first, 3000, 38000, 5000, 500, 5000,
            5, 20000, 1000, 2000, 900, "SIMULATION_NOT_TAX_INVOICE");
    }
    private static final class Time extends Clock {
        Instant now = START;
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }
    private static final class Actor implements Access {
        final UUID id = UUID.randomUUID();
        boolean revoked;
        public UUID accountId() { return id; }
        public void requireCurrent() { if (revoked) throw new SecurityException("REVOKED"); }
        public void meaningfulAction() { requireCurrent(); }
    }
    /** Storage test double only; HTTP/PG acceptance uses the real adapter separately. */
    private static final class Store implements PilotQuoteStore {
        Rules current = ORIGINAL;
        final Map<String, Rules> history = new HashMap<>(Map.of(ORIGINAL.version(), ORIGINAL));
        final Map<UUID, Quote> quotes = new HashMap<>();
        int consumes;
        public void lockOwner(UUID owner) {}
        public Rules rules(Instant now) { return current; }
        public Optional<Rules> issuedRules(String version, Instant issued) { return Optional.ofNullable(history.get(version)); }
        public Optional<Stored> byKey(UUID owner, UUID key) { return Optional.empty(); }
        public Optional<Quote> find(UUID owner, UUID id, boolean lock) {
            return Optional.ofNullable(quotes.get(id)).filter(q -> q.accountId().equals(owner));
        }
        public void insert(Quote quote, UUID key, String kid, byte[] hash) { quotes.put(quote.id(), quote); }
        public void consume(UUID owner, UUID id, UUID shipment, Instant now) { consumes++; }
        public String canonical(Request input) { return "test-input"; }
        public String activeKey() { return "test"; }
        public byte[] fingerprint(String kid, UUID owner, String input) { return new byte[32]; }
    }
    private static Request request() {
        return new Request(UUID.randomUUID(), 1,
            new Route("ARGO-SIM-COVERAGE-1", "SIM-A1", "SIM-A2", "INTRA", "SIM-DROP-A1"),
            List.of(new Parcel(501, 100, 100, 100)), true);
    }
    @Test void personalCodKeepsFreightAndRequiresSameActivePolicyAtBooking() {
        var store = new Store(); var clock = new Time(); var actor = new Actor();
        var legacy = request();
        var request = new Request(legacy.draftId(),1,legacy.route(),legacy.parcels(),true,null,null,5_000_000L);
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
        assertFalse(mapper.writeValueAsString(legacy).contains("codAmountVnd"));
        assertNotEquals(mapper.writeValueAsString(legacy),mapper.writeValueAsString(request));
        assertThrows(PilotQuoteFailure.class, () -> new PilotQuoteApplication(store,clock,true)
                .create(actor,request,UUID.randomUUID()));
        var end = new java.util.concurrent.atomic.AtomicReference<>(START.plusSeconds(1800));
        var policy = new CodPolicy() {
            public long maximumVnd() { return 5_000_000; }
            public BusinessQuotes.CodSelection issue(long amount, Instant now) {
                return new BusinessQuotes.CodSelection(amount,"VND","PERSONAL_COD_CASH_V1","TEST",START,end.get());
            }
        };
        var app = new PilotQuoteApplication(store,clock,true,
                com.elogistic.backend.pricing.internal.domain.PickupPricing.disabled(),policy);
        var issued = app.create(actor,request,UUID.randomUUID());
        assertEquals(28_000,issued.totalVnd());
        assertThrows(PilotQuoteFailure.class, () -> app.get(new Actor(),issued.id()));
        end.set(START.plusSeconds(2000));
        assertThrows(PilotQuoteFailure.class, () -> app.consume(actor,issued.id(),issued.draftId(),1,UUID.randomUUID()));
        assertEquals(0,store.consumes);
        end.set(START.plusSeconds(1800));
        var booked = app.consume(actor,issued.id(),issued.draftId(),1,UUID.randomUUID());
        assertEquals(issued.codSelection(),booked.codSelection());
        assertEquals(1,store.consumes);
    }

    @Test void laterTariffAffectsNewQuotesWhileIssuedQuoteKeepsPriceUntilTtl() {
        var store = new Store(); var clock = new Time(); var actor = new Actor();
        var app = new PilotQuoteApplication(store, clock, true);
        var old = app.create(actor, request(), UUID.randomUUID());
        assertEquals(28000, old.totalVnd());
        clock.now = START.plusSeconds(1);
        store.current = rules("next", 31000); store.history.put("next", store.current);
        var fresh = app.create(actor, request(), UUID.randomUUID());
        assertEquals(34000, fresh.totalVnd());
        assertEquals("next", fresh.tariffVersion());
        assertTrue(app.usable(actor, old));
        var booked = app.consume(actor, old.id(), old.draftId(), old.draftVersion(), UUID.randomUUID());
        assertEquals(28000, booked.totalVnd());
        assertEquals("original", booked.tariffVersion());
        assertEquals(1, store.consumes);
    }
    @Test void ttlRemainsExclusiveAndClockBeforeIssuanceIsDenied() {
        var store = new Store(); var clock = new Time(); var actor = new Actor();
        var app = new PilotQuoteApplication(store, clock, true);
        var q = app.create(actor, request(), UUID.randomUUID());
        clock.now = q.expiresAt().minusNanos(1000); assertTrue(app.usable(actor, q));
        clock.now = q.expiresAt(); assertFalse(app.usable(actor, q));
        assertEquals(PilotQuoteFailure.Code.QUOTE_EXPIRED,
            assertThrows(PilotQuoteFailure.class, () -> app.consume(actor, q.id(), q.draftId(), 1, UUID.randomUUID())).code());
        clock.now = START.minusSeconds(1); assertFalse(app.usable(actor, q));
        assertEquals(0, store.consumes);
    }
    @Test void historicalSnapshotDoesNotBypassOwnerRevocationOrDraftVersion() {
        var store = new Store(); var clock = new Time(); var actor = new Actor();
        var app = new PilotQuoteApplication(store, clock, true);
        var q = app.create(actor, request(), UUID.randomUUID());
        assertEquals(PilotQuoteFailure.Code.RESOURCE_NOT_FOUND,
            assertThrows(PilotQuoteFailure.class, () -> app.usable(new Actor(), q)).code());
        assertEquals(PilotQuoteFailure.Code.PRECONDITION_STALE,
            assertThrows(PilotQuoteFailure.class, () -> app.consume(actor, q.id(), q.draftId(), 2, UUID.randomUUID())).code());
        actor.revoked = true;
        assertThrows(SecurityException.class, () -> app.consume(actor, q.id(), q.draftId(), 1, UUID.randomUUID()));
        assertEquals(0, store.consumes);
    }
    @Test void missingHistoricalVersionCannotBeSubstitutedWithCurrentVersion() {
        var store = new Store(); var clock = new Time(); var actor = new Actor();
        var app = new PilotQuoteApplication(store, clock, true);
        var q = app.create(actor, request(), UUID.randomUUID());
        store.history.clear();
        assertFalse(app.usable(actor, q));
        assertEquals(PilotQuoteFailure.Code.QUOTE_EXPIRED,
            assertThrows(PilotQuoteFailure.class, () -> app.consume(actor, q.id(), q.draftId(), 1, UUID.randomUUID())).code());
        assertEquals(0, store.consumes);
    }
    @Test void tamperedMoneyLinesTaxTtlAndRouteClassificationFailHistoricalValidation() {
        var parcels = List.of(new Parcel(501, 100, 100, 100));
        var lines = List.of(new Line(1, 501, 1000, 28000));
        assertTrue(QuoteSnapshotPolicy.valid(ORIGINAL, "INTRA", START, START.plusSeconds(900), parcels, lines, 28000, ORIGINAL.taxTreatment()));
        assertFalse(QuoteSnapshotPolicy.valid(ORIGINAL, "INTRA", START, START.plusSeconds(900), parcels, lines, 1, ORIGINAL.taxTreatment()));
        assertFalse(QuoteSnapshotPolicy.valid(ORIGINAL, "INTER", START, START.plusSeconds(900), parcels, lines, 28000, ORIGINAL.taxTreatment()));
        assertFalse(QuoteSnapshotPolicy.valid(ORIGINAL, "INTRA", START, START.plusSeconds(901), parcels, lines, 28000, ORIGINAL.taxTreatment()));
        assertFalse(QuoteSnapshotPolicy.valid(ORIGINAL, "INTRA", START, START.plusSeconds(900), parcels, lines, 28000, "TAX_INVOICE"));
        assertFalse(QuoteSnapshotPolicy.valid(ORIGINAL, "INTRA", START, START.plusSeconds(900), parcels, List.of(new Line(1,501,500,28000)), 28000, ORIGINAL.taxTreatment()));
    }
}
