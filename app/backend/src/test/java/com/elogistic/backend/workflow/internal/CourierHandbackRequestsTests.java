package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.HandbackStations;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Expected;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackDesignationEvidence;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.HandbackRequestReads.Item;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierHandbackRequestsTests {
    private final Object tx = new Object();
    private final UUID courier = randomUUID(), shipment = randomUUID(), key = randomUUID();
    private final Revision station = revision(7), request = revision(1);
    private final CourierAccess actor = mock(CourierAccess.class);
    private final FailedDeliveryCommands orders = mock(FailedDeliveryCommands.class);
    private final HandbackStations.Assignments dispatch = mock(HandbackStations.Assignments.class);
    private final Expected first = failure(shipment, 2), second = failure(shipment, 4);
    private final List<Expected> lines = List.of(first, second);
    private final Designation saved = new Designation(request, station, shipment, courier, List.of(after(first), after(second)));
    private HandbackStations.Assignments escaped;
    private int checked;
    private boolean inside;
    private final HandbackStations network = new HandbackStations() {
        public <T> T with(Assignments assignments, Function<HandbackDesignationEvidence,T> work) {
            inside = true;
            escaped = assignments;
            try {
                return work.apply(new HandbackDesignationEvidence() {
                    public void requireCurrent(Object resource) { assignments.requireCurrent(resource); }
                    public Revision requireAssignedStation(Object resource, Release release, Revision attempt, Revision history) {
                        return assignments.requireAssignedStation(resource, release, attempt, history);
                    }
                    public SuccessorStation requireExpiredStation(Object resource, Item original, Revision approval, Revision history) {
                        return assignments.requireExpiredStation(resource, original, approval, history);
                    }
                    public void requireReceivingStation(Object resource, Revision selected) {
                        requireCurrent(resource);
                        assertEquals(station, selected);
                    }
                });
            } finally { inside = false; }
        }
    };

    private static Revision revision(long version) { return new Revision(randomUUID(), version); }

    private Expected failure(UUID owner, long version) {
        return new Expected(new Release(new Binding(randomUUID(), owner), revision(1), courier, randomUUID(), 5),
                revision(1), revision(version));
    }

    private static Item after(Expected line) {
        return new Item(line.release(), line.attempt(), new Revision(line.history().id(), line.history().version() + 1));
    }

    private static Item before(Expected line) { return new Item(line.release(), line.attempt(), line.history()); }

    private CourierHandbackRequests workflow() {
        when(actor.accountId()).thenReturn(courier);
        when(dispatch.requireAssignedStation(same(tx), any(), any(), any())).thenReturn(station);
        return new CourierHandbackRequests("TEST", network, orders, (access, anchor, reject, verify) -> {
            assertTrue(inside);
            assertTrue(lines.stream().anyMatch(line -> line.release().binding().equals(anchor)));
            access.requireCurrent(tx);
            assertEquals(courier, access.accountId());
            verify.run();
            checked++;
            return true;
        });
    }

    private void respond(List<Item> observations, Designation reply) {
        doAnswer(call -> {
            assertTrue(inside);
            HandbackDesignationEvidence proof = call.getArgument(0);
            proof.requireCurrent(tx);
            for (var item : observations)
                proof.requireAssignedStation(tx, item.release(), item.attempt(), item.history());
            proof.requireReceivingStation(tx, station);
            return reply;
        }).when(orders).request(any(), eq(key), anyList());
    }

    @Test void expiredApprovalUsesOnlyOriginalFailureAndTheLockedSuccessor() {
        var service = workflow();
        var initial = before(first);
        var history = after(first).history();
        var approved = new Expected(first.release(), first.attempt(), history);
        var decision = revision(3);
        var next = new Release(first.release().binding(), revision(1), courier, first.release().movementId(), 5);
        var stationProof = new HandbackDesignationEvidence.SuccessorStation(station, next);
        var designated = new Designation(request, station, shipment, courier,
                List.of(new Item(next, first.attempt(), history)));
        when(dispatch.requireExpiredStation(tx, initial, decision, history)).thenReturn(stationProof);
        doAnswer(call -> {
            HandbackDesignationEvidence proof = call.getArgument(0);
            assertEquals(stationProof, proof.requireExpiredStation(tx, initial, decision, history));
            proof.requireReceivingStation(tx, station);
            return designated;
        }).when(orders).requestExpired(any(), eq(key), eq(approved));
        assertEquals(designated, service.requestExpired(actor, tx, dispatch, key, approved));
        assertThrows(ScopeChanged.class, () -> escaped.requireExpiredStation(tx, initial, decision, history));
        assertEquals(1, checked);
        verify(orders).requestExpired(any(), eq(key), same(approved));
        verify(orders, never()).request(any(), any(), any());
        verify(dispatch, never()).requireAssignedStation(any(), any(), any(), any());
    }

    @Test void expiredApprovalRejectsSubstitutionsAndMissingOrRepeatedChecks() {
        var service = workflow();
        var history = after(first).history();
        var approved = new Expected(first.release(), first.attempt(), history);
        var initial = before(first);
        var decision = revision(3);
        var next = new Release(first.release().binding(), revision(1), courier, first.release().movementId(), 5);
        var stationProof = new HandbackDesignationEvidence.SuccessorStation(station, next);
        when(dispatch.requireExpiredStation(tx, initial, decision, history)).thenReturn(stationProof);
        for (var wrong : List.of(first, second, failure(shipment, 5)))
            assertThrows(ScopeChanged.class, () -> service.requestExpired(actor, tx, dispatch, key, wrong));
        verifyNoInteractions(orders);
        for (String defect : List.of("wrong-transaction", "wrong-item", "wrong-approval", "wrong-history",
                "wrong-path", "missing", "repeat", "old-release", "revoked")) {
            when(actor.accountId()).thenReturn(courier);
            doAnswer(call -> {
                HandbackDesignationEvidence proof = call.getArgument(0);
                if (defect.equals("wrong-path")) proof.requireAssignedStation(tx, next, first.attempt(), history);
                if (!defect.equals("missing")) {
                    proof.requireExpiredStation(defect.equals("wrong-transaction") ? new Object() : tx,
                            defect.equals("wrong-item") ? after(first) : initial,
                            defect.equals("wrong-approval") ? revision(2) : decision,
                            defect.equals("wrong-history") ? revision(3) : history);
                    if (defect.equals("repeat")) proof.requireExpiredStation(tx, initial, decision, history);
                }
                if (defect.equals("revoked")) when(actor.accountId()).thenReturn(randomUUID());
                return new Designation(request, station, shipment, courier,
                        List.of(new Item(defect.equals("old-release") ? first.release() : next, first.attempt(), history)));
            }).when(orders).requestExpired(any(), eq(key), eq(approved));
            assertThrows(ScopeChanged.class, () -> service.requestExpired(actor, tx, dispatch, key, approved), defect);
        }
    }

    @Test void eachMemberRequiresLiveBookingAndTheSameStationOnFirstWriteAndReplay() {
        var service = workflow();
        respond(List.of(before(second), before(first)), saved);
        assertEquals(saved, service.request(actor, tx, dispatch, key, lines));
        assertThrows(ScopeChanged.class, () -> escaped.requireCurrent(tx));
        respond(saved.items(), saved);
        assertEquals(saved, service.request(actor, tx, dispatch, key, lines.reversed()));
        assertEquals(4, checked);
        verify(orders).request(any(), eq(key), eq(lines.reversed()));
        assertThrows(ScopeChanged.class, () -> escaped.requireCurrent(tx));
    }

    @Test void mixedDecisionVersionsDuplicateOrSkippedMembersAndSubstitutedReceiptsFailClosed() {
        var service = workflow();
        for (var bad : List.of(List.of(before(first)), List.of(before(first), before(first)),
                List.of(after(second), before(first)), List.of(before(second), new Item(first.release(), revision(1), first.history())))) {
            respond(bad, saved);
            assertThrows(ScopeChanged.class, () -> service.request(actor, tx, dispatch, key, lines));
        }
        for (var bad : List.of(new Designation(request, revision(7), shipment, courier, saved.items()),
                new Designation(request, station, shipment, courier, List.of(after(first))),
                new Designation(request, station, shipment, courier, List.of(before(first), after(second))))) {
            respond(List.of(before(first), before(second)), bad);
            assertThrows(ScopeChanged.class, () -> service.request(actor, tx, dispatch, key, lines));
        }
    }

    @Test void otherActorInvalidPredecessorAndMixedShipmentCannotOpenOrders() {
        var service = workflow();
        for (var invalid : List.of(List.of(first, first), List.of(first, failure(randomUUID(), 4)),
                List.of(failure(shipment, 3)), List.of(failure(shipment, 5))))
            assertThrows(ScopeChanged.class, () -> service.request(actor, tx, dispatch, key, invalid));
        assertThrows(ScopeChanged.class, () -> service.request(actor, tx, dispatch, new UUID(0, 0), lines));
        when(actor.accountId()).thenReturn(randomUUID());
        assertThrows(ScopeChanged.class, () -> service.request(actor, tx, dispatch, key, lines));
        assertThrows(ScopeChanged.class, () -> new CourierHandbackRequests("LOCAL", null, null, null));
        verifyNoInteractions(orders);
    }

    @Test void stationChangeOrLostAuthorityOnSecondParcelAbortsTheEntireRequest() {
        var service = workflow();
        respond(List.of(before(first), before(second)), saved);
        doReturn(revision(8)).when(dispatch).requireAssignedStation(same(tx), eq(second.release()), any(), any());
        assertThrows(ScopeChanged.class, () -> service.request(actor, tx, dispatch, key, lines));
        doThrow(new ScopeChanged()).when(dispatch).requireAssignedStation(same(tx), eq(second.release()), any(), any());
        assertThrows(ScopeChanged.class, () -> service.request(actor, tx, dispatch, key, lines));
    }

    @Test void codOrAnUnverifiedReleaseCannotBecomeARequest() {
        when(actor.accountId()).thenReturn(courier);
        respond(List.of(before(first), before(second)), saved);
        for (var missing : List.<CourierFailureAdmission.BookingCheck>of(
                (access, anchor, reject, verify) -> true,
                (access, anchor, reject, verify) -> { reject.run(); return true; },
                (access, anchor, reject, verify) -> false)) {
            var service = new CourierHandbackRequests("TEST", network, orders, missing);
            assertThrows(ScopeChanged.class, () -> service.request(actor, tx, dispatch, key, lines));
        }
        verify(dispatch, never()).requireAssignedStation(any(), any(), any(), any());
    }
}
