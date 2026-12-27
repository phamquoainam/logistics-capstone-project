package com.elogistic.backend.pricing.internal;

import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcPilotQuoteStore;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PublicComparisonTests {
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-27T00:00:00Z"), ZoneOffset.UTC);
    private final MockEnvironment env = new MockEnvironment().withProperty("shipping.pilot.environment", "TEST")
        .withProperty("customer.rollout", "SANDBOX");
    private final JdbcPilotQuoteStore store = mock(JdbcPilotQuoteStore.class);
    private final List<PilotQuotes.Parcel> parcels = List.of(
        new PilotQuotes.Parcel(500, 100, 100, 100), new PilotQuotes.Parcel(501, 100, 100, 100),
        new PilotQuotes.Parcel(1, 200, 200, 200)); // 1,600 g volumetric, four steps

    private PublicPilotEstimates estimates(String version) {
        when(store.rules(clock.instant())).thenReturn(new PilotQuotes.Rules(version, 25000, 3000, 38000, 5000,
            500, 5000, 5, 20000, 1000, 2000, 900, "SIMULATION_NOT_TAX_INVOICE"));
        return new PilotPricingConfiguration().publicPilotEstimates(store, env, clock);
    }

    @Test void appliesEachCardPerParcelWithoutIssuingQuotes() {
        env.setProperty("shipping.pilot.comparison-enabled", "true");
        var service = estimates("ARGO-ROAD-TARIFF-1");
        assertEquals(List.of("ROAD_ECO", "ROAD_EXPRESS"), service.comparisonServices(service.rules()));
        var eco = service.estimate("ROAD_ECO", "INTRA", parcels);
        assertEquals(70000, eco.totalVnd());
        assertEquals("ARGO-ROAD-ECO-1", eco.tariffVersion());
        assertFalse(eco.bookingAllowed());
        assertEquals(clock.instant().plusSeconds(900), eco.expiresAt());
        assertEquals(106000, service.estimate("ROAD_ECO", "INTER", parcels).totalVnd());
        assertEquals(115000, service.estimate("ROAD_EXPRESS", "INTRA", parcels).totalVnd());
        assertEquals(176000, service.estimate("ROAD_EXPRESS", "INTER", parcels).totalVnd());
        assertEquals(87000, service.estimate("ROAD_STANDARD", "INTRA", parcels).totalVnd());
        assertThrows(PilotQuoteFailure.class, () -> service.estimate("UNKNOWN", "INTRA", parcels));
        verify(store, atLeastOnce()).rules(clock.instant());
        verifyNoMoreInteractions(store);
    }

    private static PilotQuotes.Rules local(String version,long first,long step) {
        return new PilotQuotes.Rules(version,25000,3000,38000,5000,500,5000,5,20000,1000,2000,900,
            "SIMULATION_NOT_TAX_INVOICE",new PilotQuotes.LocalRate(first,step));
    }
    @Test void provincialCardsUseEachParcelsOwnStepsInTestOnly() {
        env.setProperty("shipping.pilot.comparison-enabled", "true");
        assertThrows(PilotQuoteFailure.class,()->estimates("ARGO-ROAD-TARIFF-1").estimate("ROAD_ECO","LOCAL",parcels));
        env.setProperty("shipping.pilot.service-booking-enabled","true");
        var prices=estimates("ARGO-ROAD-TARIFF-1");
        assertThrows(PilotQuoteFailure.class,()->prices.estimate("ROAD_ECO","LOCAL",parcels));
        var standard=store.rules(clock.instant());
        when(store.rules(clock.instant())).thenReturn(local(standard.version(),19000,2500));
        when(store.dropOffOffers(clock.instant())).thenReturn(java.util.Map.of(
                com.elogistic.backend.pricing.api.RoadService.ROAD_ECO,local("ARGO-ROAD-ECO-1",15000,2000),
                com.elogistic.backend.pricing.api.RoadService.ROAD_EXPRESS,local("ARGO-ROAD-EXPRESS-1",26000,3500)));
        assertEquals(53000,prices.estimate("ROAD_ECO","LOCAL",parcels).totalVnd());
        assertEquals(67000,prices.estimate("ROAD_STANDARD","LOCAL",parcels).totalVnd());
        assertEquals(92000,prices.estimate("ROAD_EXPRESS","LOCAL",parcels).totalVnd());
        assertFalse(prices.estimate("ROAD_EXPRESS","LOCAL",parcels).bookingAllowed());
        when(store.dropOffOffers(clock.instant())).thenReturn(java.util.Map.of());
        assertThrows(PilotQuoteFailure.class,()->prices.estimate("ROAD_ECO","INTRA",parcels));
    }

    @Test void failsClosedOutsideOptedInPilotOrWhenTariffChanges() {
        var ordinary = estimates("ARGO-ROAD-TARIFF-1");
        assertTrue(ordinary.comparisonServices(ordinary.rules()).isEmpty());
        assertThrows(PilotQuoteFailure.class, () -> ordinary.estimate("ROAD_ECO", "INTRA", parcels));
        env.setProperty("shipping.pilot.comparison-enabled", "true");
        var changed = estimates("another-tariff");
        assertThrows(PilotQuoteFailure.class, () -> changed.estimate("ROAD_EXPRESS", "INTER", parcels));
        env.setActiveProfiles("production");
        var disabled = estimates("ARGO-ROAD-TARIFF-1");
        assertThrows(PilotQuoteFailure.class, () -> disabled.estimate("ROAD_ECO", "INTRA", parcels));
    }
}
