package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.Change;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.Exclusive;
import com.elogistic.backend.dispatch.api.PickupStationReceiving;
import com.elogistic.backend.dispatch.api.PickupStationReceiving.*;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Subject;
import com.elogistic.backend.orders.api.PickupRequestReads.Purpose;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PickupReceivingWorkflowTests {
    private final OperationalStaffAdmission ops = mock(OperationalStaffAdmission.class);
    private final PickupStationReceiving dispatch = mock(PickupStationReceiving.class);
    private final CarrierNetworkReads network = mock(CarrierNetworkReads.class);
    private final Change change = mock(Change.class);
    private final Exclusive lock = mock(Exclusive.class);
    private final PickupReceivingWorkflow flow = new PickupReceivingWorkflow(ops, dispatch, network, change);
    private final UUID site = randomUUID(), key = randomUUID(), proof = randomUUID();
    private final Context context = new Context(randomUUID(), randomUUID(), new Subject(randomUUID(), "Clerk", 7));
    private final Ref request = new Ref(randomUUID(), 2);
    private final Selection selected = new Selection(new Ref(site, 3), request, new Ref(randomUUID(), 1),
            new Ref(randomUUID(), 1), proof);
    private final List<UUID> scans = List.of(randomUUID());
    private final Object resource = new Object();
    private final Receipt receipt = new Receipt(randomUUID(), proof, randomUUID(), 3, Instant.now(), 1);

    private void bind() {
        when(change.acquire(resource, request.id())).thenReturn(lock);
        when(lock.requireLocked(request.id())).thenReturn(resource);
    }

    @Test void confirmationPinsOpsAndResolvesStationFromTheNetworkOnlyUnderChange() {
        bind();
        var station = mock(CarrierNetworkReads.SiteDetail.class);
        when(station.id()).thenReturn(site);
        when(station.version()).thenReturn(3L);
        when(station.type()).thenReturn("STATION");
        when(station.state()).thenReturn("ACTIVE");
        when(station.code()).thenReturn("VN-A");
        when(network.site(any(), eq(site))).thenAnswer(call -> {
            call.<CarrierNetworkReads.Access>getArgument(0).requireNetworkFacts();
            return station;
        });
        var escaped = new AtomicReference<Confirmation>();
        var handle = new AtomicReference<Exclusive>();
        when(dispatch.confirm(any(), eq(key), eq(selected), eq(scans))).thenAnswer(call -> {
            Confirmation clerk = call.getArgument(0);
            escaped.set(clerk);
            assertThrows(ScopeChanged.class, clerk::stationCode);
            verifyNoInteractions(network);
            assertThrows(ScopeChanged.class, () -> clerk.acquire(resource, randomUUID()));
            handle.set(clerk.acquire(resource, request.id()));
            assertSame(resource, handle.get().requireLocked(request.id()));
            assertThrows(ScopeChanged.class, () -> clerk.acquire(resource, request.id()));
            assertEquals(context.actor().accountId(), clerk.actorId());
            assertEquals(context.sessionId(), clerk.sessionId());
            assertEquals(context.requestId(), clerk.requestId());
            assertEquals(7, clerk.securityVersion());
            clerk.requireCurrent(resource, Purpose.RECEIVING, request, site);
            assertEquals("VN-A", clerk.stationCode());
            assertEquals("VN-A", clerk.stationCode());
            return receipt;
        });
        assertSame(receipt, flow.confirm(context, key, selected, scans));
        verify(network).site(any(), eq(site));
        verify(change).acquire(resource, request.id());
        verify(ops, atLeastOnce()).requireCurrent(context, resource);
        assertThrows(ScopeChanged.class, escaped.get()::requireCurrent);
        assertThrows(ScopeChanged.class, () -> handle.get().requireLocked(request.id()));
    }

    @Test void scanRejectsForeignResourcesWrongPurposeRevisionSiteAndLostLocks() {
        bind();
        var parcel = new Binding(randomUUID(), receipt.shipmentId());
        when(dispatch.scan(any(), eq(key), eq(selected), eq(parcel), eq("ABC"))).thenAnswer(call -> {
            Write clerk = call.getArgument(0);
            assertFalse(clerk instanceof Confirmation);
            clerk.acquire(resource, request.id());
            clerk.requireCurrent(resource, Purpose.RECEIVING, request, site);
            assertThrows(ScopeChanged.class, () -> clerk.requireCurrent(new Object(), Purpose.RECEIVING, request, site));
            assertThrows(ScopeChanged.class, () -> clerk.requireCurrent(resource, Purpose.COLLECTION, request, site));
            assertThrows(ScopeChanged.class, () -> clerk.requireCurrent(resource, Purpose.RECEIVING,
                    new Ref(request.id(), 1), site));
            assertThrows(ScopeChanged.class, () -> clerk.requireCurrent(resource, Purpose.RECEIVING, request, randomUUID()));
            when(lock.requireLocked(request.id())).thenReturn(new Object());
            clerk.requireCurrent(resource, Purpose.RECEIVING, request, site);
            return fail("lost lock");
        });
        assertThrows(ScopeChanged.class, () -> flow.scan(context, key, selected, parcel, "ABC"));
        verifyNoInteractions(network);
    }

    @Test void staleStationOrLateSessionRevocationCannotAuthorizeTracking() {
        bind();
        var station = mock(CarrierNetworkReads.SiteDetail.class);
        when(station.id()).thenReturn(site);
        when(station.version()).thenReturn(4L);
        when(network.site(any(), eq(site))).thenReturn(station);
        var escaped = new AtomicReference<Confirmation>();
        when(dispatch.confirm(any(), eq(key), eq(selected), eq(scans))).thenAnswer(call -> {
            Confirmation clerk = call.getArgument(0);
            escaped.set(clerk);
            clerk.acquire(resource, request.id());
            assertThrows(ScopeChanged.class, clerk::stationCode);
            doThrow(new ScopeChanged()).when(ops).requireCurrent(context, resource);
            clerk.requireCurrent();
            return fail("revoked");
        });
        assertThrows(ScopeChanged.class, () -> flow.confirm(context, key, selected, scans));
        assertThrows(ScopeChanged.class, escaped.get()::accountId);
    }

    @Test void recoveryOnlyUsesTheClerksOriginalKeyWithoutNewWriteAuthority() {
        when(dispatch.recover(any(), eq(key), eq(selected))).thenAnswer(call -> {
            OpsAccess clerk = call.getArgument(0);
            assertFalse(clerk instanceof Write);
            assertEquals(context.actor().accountId(), clerk.accountId());
            clerk.requireCurrent(resource);
            return receipt;
        });
        assertSame(receipt, flow.recover(context, key, selected));
        verify(dispatch).recover(any(), eq(key), eq(selected));
        verifyNoMoreInteractions(dispatch);
        verifyNoInteractions(network, change);
    }

    @Test void readOperationsDoNotIssueConfirmationOrSurviveTheCallback() {
        var page = new Page(List.of(), null);
        var escaped = new AtomicReference<OpsAccess>();
        when(dispatch.pending(any(), eq(site), isNull(), eq(10))).thenAnswer(call -> {
            OpsAccess clerk = call.getArgument(0);
            assertFalse(clerk instanceof Write);
            escaped.set(clerk);
            return page;
        });
        assertSame(page, flow.pending(context, site, null, 10));
        assertThrows(ScopeChanged.class, escaped.get()::sessionId);
        doThrow(new ScopeChanged()).when(ops).requireCurrent(context);
        assertThrows(ScopeChanged.class, () -> flow.detail(context, site, proof));
        assertThrows(ScopeChanged.class, () -> flow.receipt(context, site, proof));
        verify(dispatch).pending(any(), eq(site), isNull(), eq(10));
        verifyNoMoreInteractions(dispatch);
        verifyNoInteractions(network, change);
    }
}
