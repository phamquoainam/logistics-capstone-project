package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Code;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Failure;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Item;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.dispatch.api.StationNetworkRoutes;
import com.elogistic.backend.orders.api.StationParcelReads.Access;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Port tests. Actual Booking, Finance and native admission require integration separately. */
class DeliveryAssignmentGroupsTests implements Access {
    private final UUID shipment = randomUUID(), site = randomUUID();
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final Binding other = new Binding(randomUUID(), randomUUID());
    private final List<Item> two = List.of(new Item(a, 3), new Item(b, 3));
    private final Object resource = new Object();
    private final List<List<Binding>> completed = new ArrayList<>();
    private final List<Binding> lookedUp = new ArrayList<>();
    private Optional<List<Binding>> expected = Optional.of(List.of(b, a));
    private boolean active = true;
    private Access escaped;

    public void requireCurrent(Object actual) {
        if (!active || actual != resource) throw new SecurityException();
    }
    public void requireHeld(Binding binding) {
        requireCurrent(resource);
        assertTrue(List.of(a, b, other).contains(binding));
    }
    private Optional<List<Binding>> lookup(Access access, Binding anchor) {
        access.requireCurrent(resource);
        access.requireHeld(anchor);
        lookedUp.add(anchor);
        return anchor.equals(other) ? Optional.of(List.of(other)) : expected;
    }
    private void complete(Access access, List<Binding> group) {
        escaped = access;
        access.requireCurrent(resource);
        group.forEach(access::requireHeld);
        completed.add(group);
    }
    private final DeliveryAssignmentGroups checks = new DeliveryAssignmentGroups(this::lookup, this::complete);

    @Test void keepsOrdinaryParcelsInWriterOrderAndChecksEachCodShipmentOnce() {
        var mixed = List.of(two.getFirst(), new Item(other, 3), two.getLast());
        assertEquals(List.of(), checks.check(this, mixed));
        assertEquals(List.of(a, other), lookedUp);
        assertEquals(List.of(List.of(a, b), List.of(other)), completed);
        completed.clear();
        expected = Optional.empty();
        assertEquals(two, checks.check(this, mixed));
        assertEquals(List.of(List.of(other)), completed);
    }

    @Test void blocksSplitExpandedDuplicateAndForeignGroups() {
        assertEquals(Code.STATE_CONFLICT, assertThrows(Failure.class,
                () -> checks.check(this, two.subList(0, 1))).code());
        expected = Optional.of(List.of(a));
        assertEquals(Code.STATE_CONFLICT, assertThrows(Failure.class, () -> checks.check(this, two)).code());
        for (var bad : List.of(List.of(a, a), List.of(a, other), List.of(b))) {
            expected = Optional.of(bad);
            assertEquals(Code.ASSIGNMENT_UNAVAILABLE, assertThrows(Failure.class, () -> checks.check(this, two)).code());
        }
        assertThrows(Failure.class, () -> checks.check(this, List.of(two.getFirst(), two.getFirst())));
        assertTrue(completed.isEmpty());
    }

    @Test void requiresFreshEvidenceForLookupAndEverySelectedParcel() {
        var missing = new DeliveryAssignmentGroups((access, key) -> Optional.empty(), this::complete);
        assertThrows(Failure.class, () -> missing.check(this, two));
        var error = new DeliveryAssignmentGroups((access, key) -> { throw new IllegalStateException(); }, this::complete);
        assertEquals(Code.ASSIGNMENT_UNAVAILABLE, assertThrows(Failure.class, () -> error.check(this, two)).code());
        var incomplete = new DeliveryAssignmentGroups(this::lookup, (access, group) -> {
            access.requireCurrent(resource);
            access.requireHeld(a);
        });
        assertThrows(Failure.class, () -> incomplete.check(this, two));
        assertTrue(completed.isEmpty());
    }

    @Test void rejectsLostAuthorityAndExpiredOrForeignResource() {
        checks.check(this, two);
        assertThrows(Failure.class, () -> escaped.requireCurrent(resource));
        assertThrows(Failure.class, () -> escaped.requireHeld(a));
        var swapped = new DeliveryAssignmentGroups(this::lookup, (access, group) -> access.requireCurrent(new Object()));
        assertThrows(SecurityException.class, () -> swapped.check(this, two));
        var revoked = new DeliveryAssignmentGroups(this::lookup, (access, group) -> {
            complete(access, group);
            active = false;
        });
        assertThrows(SecurityException.class, () -> revoked.check(this, two));
    }

    private final DeliveryAssignments assignments = mock(DeliveryAssignments.class);
    private final DeliveryAssignments.Pending pending = mock(DeliveryAssignments.Pending.class);
    private final DeliveryAssignments.OpsAccess ops = mock(DeliveryAssignments.OpsAccess.class);
    private final DeliveryAssignments.Result result = mock(DeliveryAssignments.Result.class);
    private final TerminalDeliveryFacts terminal = mock(TerminalDeliveryFacts.class);
    private UUID lastSite = site;
    private boolean delivered;

    private DestinationDeliveryFacts.Page page(Binding binding) {
        var current = binding.equals(a) ? site : lastSite;
        var movement = randomUUID();
        var route = new StationNetworkRoutes.Route(randomUUID(), 1, current, "S", 1, randomUUID(), 1,
                "V", "ROAD", "A", "B", Instant.EPOCH, null);
        var receipt = new DestinationDeliveryFacts.Receiving(randomUUID(), movement, randomUUID(), 1,
                randomUUID(), Instant.EPOCH, route);
        var row = new DestinationDeliveryFacts.Held(binding.parcelId(), shipment, 3, movement, receipt,
                1, "a".repeat(64), List.of());
        return new DestinationDeliveryFacts.Page(DestinationDeliveryFacts.SCHEMA,
                new DestinationDeliveryFacts.Site(current, "S", "STATION", "B", 1), List.of(row), 1, null);
    }

    private DeliveryAssignmentCommands commands(Optional<DeliveryAssignmentGroups> provider) {
        when(pending.items()).thenReturn(two);
        when(pending.siteId()).thenReturn(site);
        when(assignments.command(eq(ops), eq(site), any(), any(), any())).thenAnswer(call ->
                call.<Function<DeliveryAssignments.Pending, DeliveryAssignments.Result>>getArgument(4).apply(pending));
        doAnswer(call -> {
            DeliveryAssignments.Eligibility proof = call.getArgument(0);
            proof.requireCurrent(resource);
            two.forEach(proof::requireItem);
            return result;
        }).when(pending).commit(any());
        var physical = mock(DestinationDeliveryFacts.class);
        when(physical.detail(eq(ops), eq(site), any(), any())).thenAnswer(call -> {
            var view = mock(DestinationDeliveryFacts.View.class);
            var snapshot = page(new Binding(call.getArgument(2), shipment));
            when(view.page()).thenReturn(snapshot);
            return call.<Function<DestinationDeliveryFacts.View, DeliveryAssignments.Result>>getArgument(3).apply(view);
        });
        StationParcelRoutingReads routing = (access, binding) -> {
            access.requireCurrent(resource);
            access.requireHeld(binding);
            return new StationParcelRoutingReads.Routing(binding.parcelId(), shipment,
                    "ROAD", "V", "A", "B", "INTER", "DROP-OFF", 1);
        };
        when(terminal.read(any(), eq(List.of(a, b)), any())).thenAnswer(call -> {
            Access proof = call.getArgument(0);
            proof.requireCurrent(resource);
            var view = mock(TerminalDeliveryFacts.View.class);
            var facts = List.of(a, b).stream().map(binding -> delivered && binding.equals(b)
                    ? new TerminalDeliveryFacts.Fact(binding, TerminalDeliveryFacts.State.DELIVERED,
                            randomUUID(), randomUUID(), Instant.EPOCH)
                    : new TerminalDeliveryFacts.Fact(binding, TerminalDeliveryFacts.State.NONE, null, null, null)).toList();
            when(view.result()).thenReturn(new TerminalDeliveryFacts.Available(new TerminalDeliveryFacts.Snapshot(
                    new TerminalDeliveryFacts.Source(randomUUID(), 1), facts)));
            return call.<Function<TerminalDeliveryFacts.View, DeliveryAssignments.Result>>getArgument(2).apply(view);
        });
        return new DeliveryAssignmentCommands(assignments, physical, routing, null, null, terminal, provider);
    }

    private DeliveryAssignments.Result execute(DeliveryAssignmentCommands commands) {
        return commands.execute(ops, site, randomUUID(), new DeliveryAssignments.Create(randomUUID(), two));
    }

    @Test void commitsOnlyAfterRoutingFullSelectionAndV71() {
        assertSame(result, execute(commands(Optional.of(checks))));
        assertEquals(List.of(List.of(a, b)), completed);
        var order = inOrder(pending, terminal);
        order.verify(pending).stabilize();
        order.verify(terminal).read(any(), eq(List.of(a, b)), any());
        order.verify(pending).commit(any());
    }

    @Test void stationMismatchOrTerminalDeliveryPreventsCommand() {
        var commands = commands(Optional.of(checks));
        lastSite = randomUUID();
        assertThrows(Failure.class, () -> execute(commands));
        assertTrue(lookedUp.isEmpty());
        lastSite = site;
        delivered = true;
        assertEquals(Code.STATE_CONFLICT, assertThrows(Failure.class, () -> execute(commands)).code());
        assertEquals(List.of(List.of(a, b)), completed);
        verify(pending, never()).commit(any());
    }

    @Test void disabledChecksKeepRestrictionsAndReplayDoesNotRepeatEffects() {
        var disabled = commands(Optional.empty());
        assertEquals(Code.ASSIGNMENT_UNAVAILABLE, assertThrows(Failure.class, () -> execute(disabled)).code());
        var enabled = commands(Optional.of(checks));
        when(pending.replay()).thenReturn(Optional.of(result));
        assertSame(result, execute(enabled));
        assertTrue(lookedUp.isEmpty());
        verifyNoInteractions(terminal);
        verify(pending, never()).commit(any());
    }
}
