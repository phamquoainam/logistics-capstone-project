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

    private final BookedRoute booked = new BookedRoute(selected.booking(), "R1", "ROAD", "A", "B");
    private final View source = mock(View.class);
    private PickupAccess escaped;

    private void open() {
        when(source.result()).thenReturn(new Current(selected, selected.booking(), selected.parcels()));
        when(source.bookedRoute(tx)).thenReturn(booked);
    }

    private PickupDispatchContext context(Ref coverage) {
        return context(coverage, false, "08:00-09:00");
    }

    private PickupDispatchContext context(Ref coverage, boolean continuous, String hours) {
        var merchant = new OperationsCoverageReads() {
            public boolean continuousPickup() { return continuous; }
            public com.elogistic.backend.merchant.api.NetworkCoverageReads.Availability availability(
                    Access a, String from, String to, String service) { return fail("summary"); }
            public <T> T withPickupNetwork(PickupAccess access, BookedService booked, UUID id, long version,
                                           Function<LockedPickupNetwork,T> action) {
                escaped = access;
                access.requireSlot(tx, booked, id, version);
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
                null, null, slot.zone().getId(), Map.of("MON", List.of(hours)), List.of("SITE_READ"),
                start, slot.end(), "SIMULATION", List.of());
        when(network.sites(any(), any())).thenReturn(new SitePage(List.of(station),1,0,100));
        return new PickupDispatchContext(merchant, network, Optional::empty);
    }

    @Test void coverageRequiresCurrentBookingAndTheExactOwnerDecision() {
        var context = context(decision);
        assertThrows(IllegalStateException.class, () -> context.currentCoverage(tx, source, selected));
        verify(source, never()).bookedRoute(any());
        open();
        var result = context.currentCoverage(tx, source, selected);
        assertEquals(selected.request(), result.request());
        assertEquals(List.of(site), result.activeStations());
        assertEquals(slot, result.slot());
        assertEquals(decision, result.decision());
        assertThrows(IllegalStateException.class, () -> escaped.requireCurrent(tx));
        assertThrows(IllegalStateException.class, () -> context(ref()).currentCoverage(tx, source, selected));
        assertTrue(context.currentRoster().isEmpty());
    }

    @Test void afterHoursDispatchRetainsTheExactCoverageDecision() {
        open();
        var outside = "10:00-18:00";
        assertThrows(IllegalStateException.class, () -> context(decision,false,outside).currentCoverage(tx,source,selected));
        var context = context(decision,true,outside);
        assertTrue(context.continuousPickup());
        assertTrue(context.currentCoverage(tx,source,selected).continuousPickup());
        assertThrows(IllegalStateException.class, () -> context(ref(),true,outside).currentCoverage(tx,source,selected));
    }

    @Test void changedRouteDuringProjectionCannotAuthorizeNewWork() {
        open();
        when(source.bookedRoute(tx)).thenReturn(booked, new BookedRoute(selected.booking(), "R2","ROAD","A","B"));
        assertThrows(IllegalStateException.class, () -> context(decision).currentCoverage(tx, source, selected));
        assertThrows(IllegalStateException.class, () -> escaped.requireCurrent(tx));
    }

    @Test void missingRouteChangedQuoteAndWrongRequestNeverEnterMerchantScope() {
        open();
        var context = context(decision);
        var changed = new Snapshot(ref(), selected.booking(), decision, site, slot, selected.parcels());
        assertThrows(IllegalStateException.class, () -> context.currentCoverage(tx, source, changed));
        verify(source, never()).bookedRoute(any());
        var other = new Booking(selected.booking().preparation(), randomUUID(), shipment);
        when(source.bookedRoute(tx)).thenReturn(null, new BookedRoute(other,"R1","ROAD","A","B"));
        for (int i = 0; i < 2; i++)
            assertThrows(IllegalStateException.class, () -> context.currentCoverage(tx, source, selected));
        assertNull(escaped);
    }

    @Test void merchantCannotSwitchResourceSlotRevisionOrServiceOrOutliveRevocation() {
        open();
        var merchant = mock(OperationsCoverageReads.class);
        var context = new PickupDispatchContext(merchant, mock(CarrierNetworkReads.class), Optional::empty);
        doAnswer(call -> {
            PickupAccess access = call.getArgument(0);
            var id = slot.ref().id();
            var version = slot.ref().version();
            access.requireSlot(tx, route, id, version);
            assertThrows(IllegalStateException.class, () -> access.requireSlot(new Object(), route, id, version));
            assertThrows(IllegalStateException.class, () -> access.requireSlot(tx, route, randomUUID(), version));
            assertThrows(IllegalStateException.class, () -> access.requireSlot(tx, route, id, version + 1));
            assertThrows(IllegalStateException.class, () -> access.requireSlot(tx, null, id, version));
            doThrow(new IllegalStateException("revoked")).when(source).requireCurrent(tx);
            access.requireSlot(tx, route, id, version);
            return fail("revoked");
        }).when(merchant).withPickupNetwork(any(), any(), any(), anyLong(), any());
        assertEquals("revoked", assertThrows(IllegalStateException.class,
                () -> context.currentCoverage(tx, source, selected)).getMessage());
    }
}
