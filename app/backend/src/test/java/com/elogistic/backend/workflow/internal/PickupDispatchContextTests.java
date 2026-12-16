package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SitePage;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.*;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PickupDispatchContextTests {
    private final Object tx = new Object();
    private final Instant start = Instant.parse("2026-12-14T01:00:00Z");
    private final Slot slot = new Slot(ref(), start, start.plusSeconds(3600), ZoneId.of("Asia/Ho_Chi_Minh"));
    private final Ref site = ref(), decision = ref();
    private final UUID shipment = randomUUID();
    private final Snapshot selected = new Snapshot(ref(), new Booking(ref(),randomUUID(),shipment), decision, site, slot,
            List.of(new Binding(randomUUID(), shipment)));
    private final BookedService route = new BookedService("R1", "ROAD", "A", "B");

    private static Ref ref() { return new Ref(randomUUID(), 2); }

    @Test void targetIdentityUsesOnlyTheOriginalOpsContextAndResource() {
        var ops = mock(OperationalStaffAdmission.class);
        var issued = new OperationalStaffAdmission.Context(randomUUID(), randomUUID(),
                new OperationalStaffAdmission.Subject(randomUUID(), "Test", 4));
        var access = PickupDispatchContext.dispatcher(ops, issued);
        var courier = randomUUID();
        assertEquals(issued.requestId(), access.requestId());
        assertEquals(issued.actor().accountId(), access.accountId());
        assertEquals(4, access.securityVersion());
        assertEquals(issued.sessionId(), access.sessionId());
        access.requirePickupCourier(tx, courier);
        verify(ops).requirePickupCourier(same(issued), same(tx), eq(courier));
        verify(ops, times(2)).requireCurrent(same(issued), same(tx));
        doThrow(new IllegalStateException()).when(ops).requireCurrent(issued, tx);
        assertThrows(IllegalStateException.class, () -> access.requirePickupCourier(tx, randomUUID()));
        verify(ops, times(1)).requirePickupCourier(any(), any(), any());
    }

    private PickupDispatchContext context(PickupDispatchContext.Booking source, Ref coverage) {
        var merchant = new OperationsCoverageReads() {
            public com.elogistic.backend.merchant.api.NetworkCoverageReads.Availability availability(
                    Access a, String from, String to, String service) { return fail("summary"); }
            public <T> T withPickupNetwork(PickupAccess access, BookedService booked, UUID id, long version,
                                           Function<LockedPickupNetwork,T> action) {
                assertSame(source, access);
                assertEquals(route, booked);
                assertEquals(slot.ref().id(), id);
                assertEquals(slot.ref().version(), version);
                return action.apply(resource -> {
                    assertSame(tx, resource);
                    return new PickupOffer(new PublishedService(route,
                            new Validity(coverage.id(), coverage.version(), start, slot.end())),
                            new PickupSlot(id, version, site.id(), site.version(), slot.zone().getId(), start,
                                    slot.end(), start, slot.end(), 1), start);
                });
            }
        };
        var network = mock(CarrierNetworkReads.class);
        var station = new SiteDetail(site.id(), "ST", "Test", "STATION", "ACTIVE", site.version(), null, "A",
                null, null, slot.zone().getId(), Map.of("MON", List.of("08:00-09:00")), List.of("SITE_READ"),
                start, slot.end(), "SIMULATION", List.of());
        when(network.sites(same(source), any())).thenReturn(new SitePage(List.of(station),1,0,100));
        return new PickupDispatchContext(source, merchant, network, Optional::empty);
    }

    @Test void coverageRequiresCurrentBookingAndTheExactOwnerDecision() {
        var source = mock(PickupDispatchContext.Booking.class);
        var context = context(source, decision);
        assertFalse(context.verifiedNonCodPickup(tx, selected));
        assertThrows(IllegalStateException.class, () -> context.currentCoverage(tx, selected));
        when(source.requireBookedService(tx, selected)).thenReturn(route);
        var result = context.currentCoverage(tx, selected);
        assertEquals(selected.request(), result.request());
        assertEquals(List.of(site), result.activeStations());
        assertEquals(slot, result.slot());
        assertEquals(decision, result.decision());
        assertThrows(IllegalStateException.class, () -> context(source, ref()).currentCoverage(tx, selected));
        assertTrue(context.currentRoster().isEmpty());
    }

    @Test void changedRouteDuringProjectionCannotAuthorizeNewWork() {
        var source = mock(PickupDispatchContext.Booking.class);
        when(source.requireBookedService(tx, selected)).thenReturn(route, new BookedService("R2","ROAD","A","B"));
        assertThrows(IllegalStateException.class, () -> context(source, decision).currentCoverage(tx, selected));
    }
}
