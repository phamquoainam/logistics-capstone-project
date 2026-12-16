package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts.State;
import com.elogistic.backend.workflow.internal.CourierCodDelivery.Parcel;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CourierCodDeliveryTests {
    private final Object tx = new Object();
    private final UUID shipment = randomUUID(), courier = randomUUID(), site = randomUUID(), movement = randomUUID();
    private final Reference assignment = new Reference(randomUUID(), 3), attempt = new Reference(randomUUID(), 1);
    private final CourierDeliveryCompletions.Reference ref =
            new CourierDeliveryCompletions.Reference(assignment.id(), assignment.version());
    private final Money amount = new Money(85000, "VND");
    private final Item first = new Item(2), second = new Item(4);
    private final Evidence evidence = new Evidence(attempt, List.of(second.pod(attempt), first.pod(attempt)));
    private final Confirmation command = new Confirmation(randomUUID(),
            new Terms(new Reference(randomUUID(), 1), shipment, amount, "test", List.of(first.id, second.id)),
            new Delivery(shipment, assignment, site, courier, List.of(first.item, second.item)),
            new CashAcknowledgement(amount, true), evidence);
    private final Map<Binding, Parcel> scope = Map.of(first.binding, first.live(), second.binding, second.live());

    private final class Item implements CourierDeliveryCompletions.View, CourierDeliveryCompletions.ReleasedProof {
        final UUID id = randomUUID(), accepted = randomUUID();
        final Binding binding = new Binding(id, shipment);
        final ReleasedParcel item;
        UUID holder = courier, station = site, release = movement, podId = accepted;
        long version, completion = 1;
        State state = State.NONE;
        Binding detailBinding = binding;
        CourierDeliveryCompletions.Reference reference = ref;
        boolean active = true;
        Runnable onRead = () -> {};

        Item(long version) {
            item = new ReleasedParcel(id, movement, version);
            this.version = version;
        }
        Parcel live() { return new Parcel(this, this); }
        ParcelPod pod(Reference group) { return new ParcelPod(id, accepted, group, assignment, courier); }
        public void requireCurrent(Object resource) {
            if (!active || resource != tx) throw new IllegalStateException("EXPIRED");
        }
        public void requireExact(CourierDeliveryCompletions.Reference requested, Binding selected) {
            if (!ref.equals(requested) || !binding.equals(selected)) throw new IllegalStateException("WRONG_RELEASE");
        }
        public UUID courierId() { return holder; }
        public UUID siteId() { return station; }
        public UUID releaseMovementId() { return release; }
        public long currentCustodyVersion() { return version; }
        public CourierDeliveryCompletions.Detail detail() {
            onRead.run();
            return new CourierDeliveryCompletions.Detail(reference, detailBinding, completion, state, podId,
                    state == State.DELIVERED ? Instant.EPOCH : null);
        }
    }

    private void verify() { CourierCodDelivery.requireConsistent(tx, command, evidence, scope); }

    @Test void originalCodMapsSeparateAttemptsAndRefusesForeignResources() {
        var attempts = new java.util.HashMap<UUID, UUID>();
        var items = evidence.pods().stream().map(p -> {
            UUID id = randomUUID();
            attempts.put(p.parcelId(), id);
            var event = new com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Event(randomUUID(),
                    attempts.size(), id, new Binding(p.parcelId(), shipment), ref, movement, courier, Instant.now());
            return new com.elogistic.backend.orders.api.OriginalCodDeliveryReads.Item(event, p.podId(), 4);
        }).toList();
        com.elogistic.backend.orders.api.OriginalCodDeliveryReads reads = (access,c,s,g,o) -> {
            access.requireOriginal(tx,"TEST",c,s,g,o);
            return items;
        };
        UUID obligation = randomUUID();
        var load = CourierCodDelivery.originalLoad(tx,reads,(r,e,c,s,g,o) -> assertSame(tx,r),
                courier,site,attempt.id(),obligation);
        assertEquals(attempts,load.attempts());
        assertEquals(evidence,load.evidence());
        assertThrows(IllegalStateException.class, () -> CourierCodDelivery.originalLoad(new Object(),reads,
                (r,e,c,s,g,o) -> fail(),courier,site,attempt.id(),obligation));
    }

    @Test void oneReleaseWithDistinctCustodyVersionsAndReorderedPodsMatches() {
        var current = new Evidence(attempt, List.of(first.pod(attempt), second.pod(attempt)));
        CourierCodDelivery.requireConsistent(tx, command, current, scope);
        assertEquals("CodParcel[redacted]", first.live().toString());
    }

    @Test void sameCourierAndPodIdsCannotSubstituteForVerifiedAttempt() {
        var newer = new Reference(attempt.id(), 2);
        var other = new Evidence(newer, List.of(first.pod(newer), second.pod(newer)));
        assertThrows(IllegalStateException.class, () -> CourierCodDelivery.requireConsistent(tx, command, other, scope));
        assertThrows(IllegalStateException.class, () -> CourierCodDelivery.requireConsistent(tx, command, null, scope));
    }

    @Test void missingExtraOrForeignBindingCannotProveTheBookedSet() {
        var foreign = new Binding(second.id, randomUUID());
        for (var invalid : List.of(Map.of(first.binding, first.live()),
                Map.of(first.binding, first.live(), foreign, second.live()),
                Map.of(first.binding, first.live(), second.binding, second.live(), foreign, second.live())))
            assertThrows(IllegalStateException.class, () ->
                    CourierCodDelivery.requireConsistent(tx, command, evidence, invalid));
    }

    @Test void releaseProofIsRequiredForEachExactParcel() {
        var swapped = Map.of(first.binding, first.live(), second.binding, new Parcel(second, first));
        assertThrows(IllegalStateException.class, () -> CourierCodDelivery.requireConsistent(tx, command, evidence, swapped));
        second.holder = randomUUID();
        assertThrows(IllegalStateException.class, this::verify);
        second.holder = courier;
        second.station = randomUUID();
        assertThrows(IllegalStateException.class, this::verify);
        second.station = site;
        second.release = randomUUID();
        assertThrows(IllegalStateException.class, this::verify);
        second.release = movement;
        second.version++;
        assertThrows(IllegalStateException.class, this::verify);
    }

    @Test void acceptedPodMustMatchExactParcelShipmentAndAssignmentVersion() {
        second.podId = null;
        assertThrows(IllegalStateException.class, this::verify);
        second.podId = first.accepted;
        assertThrows(IllegalStateException.class, this::verify);
        second.podId = second.accepted;
        second.detailBinding = new Binding(second.id, randomUUID());
        assertThrows(IllegalStateException.class, this::verify);
        second.detailBinding = second.binding;
        second.reference = new CourierDeliveryCompletions.Reference(assignment.id(), assignment.version() + 1);
        assertThrows(IllegalStateException.class, this::verify);
    }

    @Test void staleOrDeliveredParcelCannotAuthorizeNewCollection() {
        first.completion = 2;
        assertThrows(IllegalStateException.class, this::verify);
        first.state = State.DELIVERED;
        assertThrows(IllegalStateException.class, this::verify);
    }

    @Test void rejectsForeignTransactionAndRevocationDuringLastPodRead() {
        assertThrows(IllegalStateException.class, () ->
                CourierCodDelivery.requireConsistent(new Object(), command, evidence, scope));
        Item earlier = first.id.compareTo(second.id) < 0 ? first : second;
        Item later = earlier == first ? second : first;
        later.onRead = () -> earlier.active = false;
        assertThrows(IllegalStateException.class, this::verify);
        assertFalse(earlier.active);
    }
}
