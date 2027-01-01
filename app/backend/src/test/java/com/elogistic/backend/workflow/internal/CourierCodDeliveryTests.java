package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.LinehaulPlanning;
import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences;
import com.elogistic.backend.pricing.api.BusinessQuotes.CodSelection;
import com.elogistic.backend.orders.api.CodDeliveryAttempts;
import com.elogistic.backend.orders.api.PendingCodBookings;
import com.elogistic.backend.orders.api.OriginalCodDeliveryReads;
import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts.State;
import com.elogistic.backend.workflow.internal.CourierCodDelivery.Parcel;
import java.time.Instant;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
            new Terms(new Reference(randomUUID(), 1), shipment, amount, "BUSINESS_COD_CASH_V1", List.of(first.id, second.id)),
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

    private final class Load implements DeliveryAssignments.View {
        final Binding unrelated = new Binding(randomUUID(), randomUUID());
        final Instant time = Instant.now();
        DeliveryAssignments.State state = DeliveryAssignments.State.ASSIGNED;
        boolean active = true;
        public DeliveryAssignments.Assignment assignment() {
            return new DeliveryAssignments.Assignment(assignment.id(), site, courier, assignment.version(), state,
                    List.of(new DeliveryAssignments.Item(second.binding, 3),
                            new DeliveryAssignments.Item(unrelated, 18),
                            new DeliveryAssignments.Item(first.binding, 1)), time, time);
        }
        public void requireAssigned(Binding binding) {
            if (!scope.containsKey(binding)) fail("unrelated shipment");
        }
        public void requireCurrent(Object resource) {
            if (!active || resource != tx) throw new IllegalStateException("EXPIRED");
        }
    }

    private final class PendingReader implements PendingReads {
        PendingAccess access;
        Result result = new Pending(command.terms(), command.delivery(), Method.SIMULATED_CASH);
        boolean revoked;
        public <T> T readPending(PendingAccess scope, Delivery delivery, java.util.function.Function<View, T> work) {
            access = scope;
            Operation.READ.requireScope(tx, access, delivery);
            assertThrows(SecurityException.class, () -> Operation.CONFIRM.requireScope(tx, access, delivery));
            assertThrows(SecurityException.class, () -> access.requireEvidence(command));
            assertThrows(SecurityException.class, () -> access.requireReceipt(null));
            assertThrows(SecurityException.class, () -> access.requireBooking(new Object(), delivery));
            assertEquals(amount, access.requireBooking(tx, delivery).quoted());
            var projected = work.apply(new View() {
                public Result result() { return result; }
                public void requireCurrent(Object resource) { access.requireCurrent(resource); }
            });
            if (revoked) first.active = false;
            return projected;
        }
    }

    private final class ReleasedRead {
        final Admission admission = new Admission();
        final Load load = new Load();
        final PendingReader finance = new PendingReader();
        final CodSelection selection = new CodSelection(
                amount.minorUnits(), "VND", "BUSINESS_COD_CASH_V1", "TEST", Instant.EPOCH, Instant.EPOCH.plusSeconds(60));
        List<UUID> booked = List.of(first.id, second.id);
        boolean partial;
        int previews;
        Runnable duringPreview = () -> {};
        Map<UUID, UUID> approved = Map.of(first.id, first.accepted, second.id, second.accepted);
        CodDeliveryAttempts.Access escaped;
        final CodDeliveryAttempts attempts = new CodDeliveryAttempts() {
            public Attempt preview(Access access, CodDeliveryAttempts.Load current) {
                previews++;
                escaped = access;
                assertThrows(SecurityException.class, () -> access.requireCurrent(new Object(), "TEST", current));
                assertThrows(SecurityException.class, () -> access.requireCurrent(tx, "LOCAL", current));
                access.requireCurrent(tx, "TEST", current);
                duringPreview.run();
                return new Attempt(attempt.id(), current, approved);
            }
            public void complete(CodDeliveryAttempts.Confirmation access, Attempt group, UUID obligation) {
                fail("READ must not complete a delivery");
            }
        };
        final CourierCodPending pending = new CourierCodPending(admission, (access, env, id, ids) -> {
            assertEquals("TEST", env);
            assertEquals(shipment, id);
            assertEquals(command.terms().bookedParcelIds(), ids);
            assertThrows(SecurityException.class, () -> access.requireReleased(tx, env, randomUUID(), ids));
            assertThrows(SecurityException.class, () -> access.requireReleased(tx, "LOCAL", id, ids));
            assertThrows(SecurityException.class, () -> access.requireReleased(tx, env, id, List.of(first.id)));
            access.requireReleased(tx, env, id, ids);
            if (partial) return java.util.Optional.empty();
            return java.util.Optional.of(new PendingCodBookings.Booking(id, randomUUID(), randomUUID(), randomUUID(),
                    selection, booked));
        }, finance, attempts);

        ReleasedRead() { admission.expected = CourierSites.CodOperation.READ; }
        CourierCodPending.Detail detail() { return pending.read(tx, admission, shipment, load, scope); }
        Result read() { return detail().result(); }
    }

    @Test void amountPrecedesLastPodAndOnlyTheVerifiedSetProvidesAnAttempt() {
        var read = new ReleasedRead();
        second.podId = null;
        var partial = read.detail();
        assertSame(read.finance.result, partial.result());
        assertTrue(partial.attempt().isEmpty());
        assertEquals(0, read.previews);
        second.podId = second.accepted;
        var ready = read.detail();
        assertEquals(attempt, ready.attempt().orElseThrow());
        assertEquals("CodDetail[redacted]", ready.toString());
        assertEquals(1, read.previews);
        assertThrows(SecurityException.class, () -> read.escaped.requireCurrent(tx, "TEST",
                CourierCodConfirmation.load(command.delivery())));
        read.finance.result = Unavailable.SOURCE_UNAVAILABLE;
        assertTrue(read.detail().attempt().isEmpty());
        assertEquals(1, read.previews);
    }

    @Test void previewRejectsSwappedPodsChangedProofAndLateRevocation() {
        var read = new ReleasedRead();
        read.approved = Map.of(first.id, second.accepted, second.id, first.accepted);
        assertThrows(SecurityException.class, read::detail);
        read.approved = Map.of(first.id, first.accepted, second.id, second.accepted);
        read.duringPreview = () -> second.podId = randomUUID();
        assertThrows(SecurityException.class, read::detail);
        second.podId = second.accepted;
        read.duringPreview = () -> read.admission.active = false;
        assertThrows(SecurityException.class, read::detail);
    }

    @Test void pendingBeforePodUsesOnlyTheSelectedShipmentAndExactReleasedVersions() {
        var load = new Load();
        first.podId = second.podId = null;
        assertEquals(command.delivery(), CourierCodDelivery.released(tx, shipment, load, scope));
        var read = new ReleasedRead();
        assertSame(read.finance.result, read.read());
        assertThrows(SecurityException.class, () -> read.finance.access.requireCurrent(tx));
        read.finance.result = new Recorded(randomUUID(), command, Instant.now());
        assertThrows(SecurityException.class, read::read);
        read.admission.active = false;
        assertThrows(SecurityException.class, read::read);
        for (long invalid : List.of(2L, 3L, 5L)) {
            second.version = invalid;
            assertThrows(IllegalStateException.class, () -> CourierCodDelivery.released(tx, shipment, load, scope));
        }
    }

    @Test void pendingRequiresAllIssuedBindingsAndOneRelease() {
        var load = new Load();
        assertThrows(IllegalStateException.class, () -> CourierCodDelivery.released(tx, shipment, load,
                Map.of(first.binding, first.live())));
        assertThrows(IllegalStateException.class, () -> CourierCodDelivery.released(tx, shipment, load,
                Map.of(first.binding, first.live(), second.binding, second.live(), load.unrelated, first.live())));
        var read = new ReleasedRead();
        read.partial = true;
        assertSame(Unavailable.INCOMPLETE, read.read());
        assertNull(read.finance.access);
        read.partial = false;
        read.booked = List.of(first.id, randomUUID());
        assertThrows(SecurityException.class, read::read);
        assertNull(read.finance.access);
        second.release = randomUUID();
        assertThrows(IllegalArgumentException.class, () -> CourierCodDelivery.released(tx, shipment, load, scope));
        second.release = movement;
        first.state = State.DELIVERED;
        assertThrows(IllegalStateException.class, () -> CourierCodDelivery.released(tx, shipment, load, scope));
    }

    @Test void revokedOrChangedAssignmentCannotRevealPendingCollection() {
        var load = new Load();
        var read = new ReleasedRead();
        read.finance.revoked = true;
        assertThrows(IllegalStateException.class, read::read);
        assertThrows(SecurityException.class, () -> read.finance.access.requireCurrent(tx));
        first.active = true;
        load.state = DeliveryAssignments.State.REVOKED;
        assertThrows(IllegalStateException.class, () -> CourierCodDelivery.released(tx, shipment, load, scope));
        load.state = DeliveryAssignments.State.ASSIGNED;
        first.onRead = () -> load.active = false;
        assertThrows(IllegalStateException.class, () -> CourierCodDelivery.released(tx, shipment, load, scope));
    }

    private class Admission implements CourierSites.CodStations, CourierDeliveryCompletionCommands.Access {
        String env = "TEST";
        boolean active = true;
        CourierSites.CodOperation expected = CourierSites.CodOperation.CONFIRM;
        @Override public <T> T withStation(LinehaulPlanning.CourierAccess access, UUID station,
                CourierSites.CodOperation op, java.util.function.Function<CourierSites.CodStation, T> work) {
            assertSame(this, access);
            assertEquals(expected, op);
            return work.apply((bound, environment, actor, requested, operation) -> {
                if (!active || bound != tx || !site.equals(station) || !site.equals(requested)
                        || !courier.equals(actor) || !env.equals(environment) || op != operation)
                    throw new SecurityException();
            });
        }
        public UUID accountId() { return courier; }
        public UUID sessionId() { return assignment.id(); }
        public long securityVersion() { return 1; }
        public UUID requestId() { return command.key(); }
        public String environment() { return env; }
        public void requireCurrent(Object resource) { if (resource != tx) throw new SecurityException(); }
    }

    private final class Recovery extends Admission {
        OriginalAccess escaped;
        final Recorded receipt = new Recorded(randomUUID(), command, Instant.now());
        final List<OriginalCodDeliveryReads.Item> items = List.of(completed(first), completed(second));

        private OriginalCodDeliveryReads.Item completed(Item item) {
            var event = new CompletedDeliveryOccurrences.Event(randomUUID(), item.version, randomUUID(),
                    item.binding, ref, movement, courier, Instant.now());
            return new OriginalCodDeliveryReads.Item(event, item.podId, item.version);
        }

        Result recover(OriginalReceipts source, UUID key) {
            return new CourierCodRecovery(this, source, (access,c,s,g,o) -> {
                access.requireOriginal(tx, "TEST", c,s,g,o);
                return items;
            }).recover(this, site, key);
        }
        Recorded recorded(OriginalAccess access, UUID key) {
            escaped = access;
            Operation.CONFIRM.requireScope(tx, access, command.delivery());
            access.requireOriginalAttempt(tx, attempt.id(), command.terms().obligation().id());
            return receipt;
        }
    }

    @Test void originalReceiptRequiresConfirmAndExactCompletedLoadWithoutCurrentCustody() {
        var r = new Recovery();
        first.active = second.active = false;
        assertEquals(r.receipt, r.recover(r::recorded, command.key()));
        assertThrows(SecurityException.class, () -> r.escaped.requireCurrent(tx));
        assertThrows(SecurityException.class, () -> r.recover(r::recorded, randomUUID()));
        assertThrows(SecurityException.class, () -> r.recover((access,key) -> {
            access.requireCurrent(tx);
            return r.receipt;
        }, command.key()));
    }

    @Test void originalReceiptDeniesRevocationAndForeignEnvironmentBeforeReturn() {
        var r = new Recovery();
        r.env = "PRODUCTION";
        assertThrows(SecurityException.class, () -> r.recover(r::recorded, command.key()));
        r.env = "LOCAL";
        assertThrows(SecurityException.class, () -> r.recover(r::recorded, command.key()));
        r.env = "TEST";
        assertThrows(SecurityException.class, () -> r.recover((a,k) -> {
            var result = r.recorded(a,k);
            r.active = false;
            return result;
        }, command.key()));
        assertThrows(SecurityException.class, () -> r.escaped.requireCurrent(tx));
    }

    @Test void receiptProofRejectsForeignScopeWriteAndEscapedThread() {
        var r = new Recovery();
        assertEquals(Unavailable.SOURCE_UNAVAILABLE, r.recover((a,k) -> {
            a.requireCurrent(tx);
            assertThrows(SecurityException.class, () -> a.requireCurrent(new Object()));
            assertThrows(SecurityException.class, () -> a.requireSitePermission(tx, courier, randomUUID(), SitePermission.SITE_READ));
            assertThrows(SecurityException.class, () -> a.requireSitePermission(tx, randomUUID(), site, SitePermission.COD_COLLECTION_CONFIRM));
            assertThrows(SecurityException.class, () -> a.requireDelivery(command.delivery()));
            assertThrows(SecurityException.class, () -> a.requireEvidence(command));
            java.util.concurrent.CompletableFuture.runAsync(() ->
                    assertThrows(SecurityException.class, () -> a.requireCurrent(tx))).join();
            return Unavailable.SOURCE_UNAVAILABLE;
        }, command.key()));
    }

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

    @Test void remittanceChecksTheEntireShipmentAtItsOriginalDeliverySite() {
        var items = new Recovery().items;
        var debt = randomUUID();
        var proof = CourierCodDelivery.remittance((access, c, s, group, obligation) -> {
            access.requireCurrent(tx, "TEST", c, s, group, obligation);
            return new OriginalCodDeliveryReads.Remittance.Group(site, items);
        });
        com.elogistic.backend.finance.api.RemittanceDeliveryEvidence.Access authority =
                (resource, env, c, s, group, obligation) -> {
                    assertSame(tx, resource);
                    assertEquals("TEST", env);
                    assertEquals(courier, c);
                    assertEquals(shipment, s);
                    assertEquals(attempt.id(), group);
                    assertEquals(debt, obligation);
                };
        var actual = proof.requireCompleted(authority, courier, shipment, attempt.id(), debt);
        assertEquals(site, actual.delivery().siteId());
        assertEquals(evidence, actual.evidence());
        assertThrows(IllegalStateException.class, () -> proof.requireCompleted(
                (resource, env, c, s, group, id) -> assertSame(tx, resource),
                courier, randomUUID(), attempt.id(), debt));
        assertThrows(SecurityException.class, () -> proof.requireCompleted(
                (resource, env, c, s, group, id) -> { throw new SecurityException(); },
                courier, shipment, attempt.id(), debt));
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

    @Test void groupedLoadOpensOnlyExactReleasedBookingAndRechecksAdmissionBeforeReturn() {
        var admission=new Admission();
        var active=new Load();
        var members=new java.util.ArrayList<>(List.of(first.binding,second.binding));
        var load=mixedLoad(admission,active,members);
        var escaped=new java.util.concurrent.atomic.AtomicReference<Parcel>();
        assertEquals(command.delivery(),load.withCurrent(admission,ref,shipment,(resource,view,items)->{
            assertEquals(scope.keySet(),items.keySet());
            escaped.set(items.get(first.binding));
            return CourierCodDelivery.released(resource,shipment,view,items);
        }));
        assertThrows(CourierDeliveryCompletions.Failure.class,()->escaped.get().requireCurrent(tx));
        members.removeLast();
        assertThrows(SecurityException.class,()->load.withCurrent(admission,ref,shipment,(r,v,i)->fail()));
        members.add(first.binding);
        assertThrows(SecurityException.class,()->load.withCurrent(admission,ref,shipment,(r,v,i)->fail()));
        members.set(1,second.binding);
        assertThrows(IllegalStateException.class,()->load.withCurrent(admission,ref,shipment,(r,v,i)->{
            active.active=false;
            return command.delivery();
        }));
    }

    @Test void completedLoadCanOnlyRecoverOriginalAndRechecksPolicyBeforeCommit() {
        var admission = new Admission();
        var submission = org.mockito.Mockito.mock(Submission.class);
        org.mockito.Mockito.when(submission.key()).thenReturn(command.key());
        var recorded = new Recorded(randomUUID(), command, Instant.now());
        var receipts = org.mockito.Mockito.mock(CourierCodReceiptLookup.class);
        org.mockito.Mockito.when(receipts.find(admission, assignment.id(), shipment, command.key())).thenReturn(recorded);
        var loads = new com.elogistic.backend.orders.api.ReleasedCodLoads() {
            public <T> T withLoad(CourierDeliveryCompletions.Access access, CourierDeliveryCompletions.Reference selected,
                                   UUID id, java.util.function.BiFunction<Object,List<Binding>,T> work,
                                   java.util.function.Supplier<T> recovery) {
                assertSame(admission, access);
                assertEquals(shipment, id);
                assertEquals(ref, selected);
                return recovery.get();
            }
        };
        var completions = org.mockito.Mockito.mock(CourierDeliveryCompletionCommands.class);
        var assignments = org.mockito.Mockito.mock(DeliveryAssignments.class);
        var pending = org.mockito.Mockito.mock(CourierCodPending.class);
        var confirm = org.mockito.Mockito.mock(CourierCodConfirmation.class);
        boolean[] active = {true};
        var ops = new CourierCodOperations(new CourierCodLoad(loads, completions, assignments), pending, confirm,
                receipts, () -> { if (!active[0]) throw new IllegalStateException(); },
                org.mockito.Mockito.mock(PendingCodBookings.Modes.class));
        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertSame(recorded, ops.confirm(admission, ref, shipment, submission));
            var guards = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, guards.size());
            active[0] = false;
            assertThrows(IllegalStateException.class, () -> guards.getFirst().beforeCommit(false));
            org.mockito.Mockito.verify(receipts).find(admission, assignment.id(), shipment, command.key());
            org.mockito.Mockito.verifyNoInteractions(assignments, completions, pending, confirm);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    private CourierCodLoad mixedLoad(Admission admission, Load active, List<Binding> members) {
        var orders=org.mockito.Mockito.mock(CourierDeliveryCompletions.class);
        var held=org.mockito.Mockito.mock(com.elogistic.backend.dispatch.api.ReleasedDeliveryAssignments.class);
        var assignments=org.mockito.Mockito.mock(DeliveryAssignments.class);
        var loads=new com.elogistic.backend.orders.api.ReleasedCodLoads() {
            public <T> T withLoad(CourierDeliveryCompletions.Access access,CourierDeliveryCompletions.Reference requested,
                                  UUID shipmentId,java.util.function.BiFunction<Object,List<Binding>,T> work,
                                  java.util.function.Supplier<T> recoverOriginal) {
                assertSame(admission,access);
                assertEquals(shipment,shipmentId);
                return work.apply(tx,List.copyOf(members));
            }
        };
        org.mockito.Mockito.doAnswer(call->{
            CourierDeliveryCompletions.Access access=call.getArgument(0);
            access.requireCurrent(tx);
            Binding selected=call.getArgument(2);
            var pending=org.mockito.Mockito.mock(CourierDeliveryCompletions.Pending.class);
            org.mockito.Mockito.when(pending.detail()).thenReturn(active.unrelated.equals(selected)
                    ? new CourierDeliveryCompletions.Detail(ref, selected, 1, State.NONE, null, null)
                    : scope.get(selected).orders().detail());
            java.util.function.Function<CourierDeliveryCompletions.Pending,Object> work=call.getArgument(4);
            return work.apply(pending);
        }).when(orders).withPending(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq(1L),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call->{
            Binding selected=call.getArgument(2);
            var view=org.mockito.Mockito.mock(com.elogistic.backend.dispatch.api.ReleasedDeliveryAssignments.View.class);
            var snapshot=new com.elogistic.backend.dispatch.api.ReleasedDeliveryAssignments.Snapshot(
                    call.getArgument(1),site,courier,movement,Instant.now(),
                    List.of(new DeliveryAssignments.Item(first.binding,2),new DeliveryAssignments.Item(second.binding,4),
                            new DeliveryAssignments.Item(active.unrelated,19)));
            org.mockito.Mockito.when(view.snapshot()).thenReturn(snapshot);
            org.mockito.Mockito.when(view.binding()).thenReturn(selected);
            java.util.function.Function<com.elogistic.backend.dispatch.api.ReleasedDeliveryAssignments.View,Object> work=call.getArgument(3);
            return work.apply(view);
        }).when(held).withCurrent(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call->{
            java.util.function.Function<DeliveryAssignments.View,Object> work=call.getArgument(2);
            return work.apply(active);
        }).when(assignments).courierDetail(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
        return new CourierCodLoad(loads,new CourierDeliveryCompletionCommands(orders,held),assignments);
    }

    @Test void mixedAssignmentChecksEachShipmentAndNeverDowngradesDeniedCod() {
        var read = new ReleasedRead();
        var unrelated = read.load.unrelated;
        var load = mixedLoad(read.admission, read.load, List.of(first.binding, second.binding));
        PendingCodBookings.Modes source = (actor, anchor, cod, ordinary) -> {
            assertSame(read.admission, actor);
            if (anchor.equals(unrelated)) {
                ordinary.run();
                return PendingCodBookings.Mode.NON_COD;
            }
            cod.run();
            return PendingCodBookings.Mode.COD;
        };
        var ops = new CourierCodOperations(load, read.pending, org.mockito.Mockito.mock(CourierCodConfirmation.class),
                org.mockito.Mockito.mock(CourierCodReceiptLookup.class), () -> {}, source);
        first.podId = second.podId = null;
        assertThrows(IllegalStateException.class, () -> ops.mode(read.admission, ref, first.binding));
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertEquals(PendingCodBookings.Mode.NON_COD, ops.mode(read.admission, ref, unrelated));
            assertEquals(PendingCodBookings.Mode.COD, ops.mode(read.admission, ref, first.binding));
            assertEquals(PendingCodBookings.Mode.COD, ops.mode(read.admission, ref, second.binding));
            assertThrows(SecurityException.class, () -> ops.mode(read.admission, ref, new Binding(randomUUID(), shipment)));
            read.finance.result = Unavailable.SOURCE_UNAVAILABLE;
            assertThrows(IllegalStateException.class, () -> ops.mode(read.admission, ref, first.binding));
            read.admission.active = false;
            assertThrows(SecurityException.class, () -> ops.mode(read.admission, ref, first.binding));
            assertEquals(PendingCodBookings.Mode.NON_COD, ops.mode(read.admission, ref, unrelated));
            assertThrows(SecurityException.class, () -> ops.mode(read.admission,
                    new CourierDeliveryCompletions.Reference(ref.assignmentId(), 2), unrelated));
            assertEquals(0, read.previews);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
