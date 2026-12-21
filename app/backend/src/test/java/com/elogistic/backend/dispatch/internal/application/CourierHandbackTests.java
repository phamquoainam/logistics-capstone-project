package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.*;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.dispatch.api.LinehaulHandover;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant;
import com.elogistic.backend.dispatch.internal.application.CourierHandback.*;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.*;
import com.elogistic.backend.dispatch.internal.domain.StationHandback;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierHandbackEvidence;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierHandbackRecovery;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.Detail;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts.State;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.AttemptEvidence;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.HandbackRequestReads.Item;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.orders.api.FailedDeliveryReads.ContactOutcome.*;
import static com.elogistic.backend.orders.api.FailedDeliveryReads.SiteVerification.NOT_VERIFIED;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** In-process owner ports. No DB, session, custody change or genuine confirmation. */
class CourierHandbackTests {
    private final Object tx = new Object();
    private final Instant now = Instant.parse("2026-12-16T08:10:00Z");
    private final UUID driver = randomUUID(), clerk = randomUUID(), site = randomUUID(), shipment = randomUUID();
    private final UUID movement = randomUUID(), key = randomUUID(), confirmation = randomUUID();
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final Revision request = revision(), station = new Revision(site, 3), history = revision();
    private final ActiveAssignment initial = new ActiveAssignment(randomUUID(), driver, site, 1);
    private final ActiveAssignment next = new ActiveAssignment(randomUUID(), driver, site, 1);
    private final Revision attempt = revision();
    private AttemptEvidence evidence = failed(initial, 1);
    private AttemptEvidence otherEvidence;
    private Designation selected = designation(evidence, history);
    private final Identity identity = new Identity();
    private final StationReceivingScope courier = StationReceivingScope.courier("TEST", identity, tx, initial,
            grant(driver, "SITE_READ", "DELIVERY_HANDBACK_CONFIRM"));
    private final StationReceivingScope ops = StationReceivingScope.ops(StationReceivingScope.Operation.HANDBACK_CONFIRM,
            "TEST", new Identity() { public UUID accountId() { return clerk; } }, tx, site,
            grant(clerk, "SITE_READ", "STATION_HANDBACK_READ", "STATION_HANDBACK_CONFIRM"));
    private final Requests requests = new Requests();
    private final Orders orders = new Orders();
    private final Memory store = new Memory();
    private boolean revoked;
    private int reads;
    private Locked locked = new Locked(now, true, Map.of(b, held(initial)), Map.of());

    private static Revision revision() { return new Revision(randomUUID(), 1); }
    private class Identity implements DeliveryAssignments.CourierAccess, LinehaulHandover.OpsAccess {
        final UUID session = randomUUID(), requestId = randomUUID();
        public UUID sessionId() { return session; }
        public UUID requestId() { return requestId; }
        public long securityVersion() { return 1; }
        public UUID accountId() { return driver; }
        public void requireCurrent(Object resource) {
            assertSame(tx, resource);
            if (revoked) throw new ScopeChanged();
        }
    }

    private StationReceivingScope.Station grant(UUID actor, String... permissions) {
        return grantAt(actor, station, permissions);
    }

    private StationReceivingScope.Station grantAt(UUID actor, Revision at, String... permissions) {
        var grants = List.of(permissions).stream().map(name -> new Grant(randomUUID(), actor, at.id(), name, "ACTIVE",
                now.minusSeconds(120), now.plusSeconds(120), 1)).toList();
        return new StationReceivingScope.Station("TEST", at.id(), at.version(), now, grants);
    }

    private Release release(ActiveAssignment assignment) {
        return new Release(b, new Revision(assignment.id(), assignment.version()), driver, movement, 5);
    }
    private FailedDeliveryReads.Source source() {
        return new FailedDeliveryReads.Source(history, DeliveryReattemptLink.POLICY, 2);
    }
    private AttemptEvidence failed(ActiveAssignment assignment, int count) {
        var failure = new FailedDeliveryReads.Failed(release(assignment), source(), count, attempt,
                new FailedDeliveryReads.NoDecision());
        return new AttemptEvidence(failure, FailedDeliveryReads.Reason.REFUSED,
                FailedDeliveryReads.VerifiedContact.verify(RECIPIENT_REFUSED, NOT_VERIFIED), true, now.minusSeconds(5));
    }
    private Designation designation(AttemptEvidence proof, Revision revision) {
        return new Designation(request, station, shipment, driver,
                List.of(new Item(proof.failure().release(), attempt, revision)));
    }
    private StationHandback.Current held(ActiveAssignment active) {
        return new StationHandback.Current(new ParcelFact(b, new Present<>(active), new None<>()),
                driver, movement, new DeliveryAssignments.Item(b, 5));
    }
    private Command command() { return new Command(key, selected, true); }

    private Map<Binding, AttemptEvidence> retained() {
        return otherEvidence == null ? Map.of(b, evidence) : Map.of(a, otherEvidence, b, evidence);
    }

    private void designateBoth() {
        var ref = new Revision(initial.id(), initial.version());
        var releaseA = new Release(a, ref, driver, movement, 8);
        var sourceA = new FailedDeliveryReads.Source(revision(), DeliveryReattemptLink.POLICY, 2);
        var failureA = new FailedDeliveryReads.Failed(releaseA, sourceA, 1, revision(), new FailedDeliveryReads.NoDecision());
        otherEvidence = new AttemptEvidence(failureA, FailedDeliveryReads.Reason.REFUSED,
                FailedDeliveryReads.VerifiedContact.verify(RECIPIENT_REFUSED, NOT_VERIFIED), true, now.minusSeconds(3));
        selected = new Designation(request, station, shipment, driver,
                List.of(selected.items().getFirst(), new Item(releaseA, failureA.attempt(), sourceA.history())));
        var heldA = new StationHandback.Current(new ParcelFact(a, new Present<>(initial), new None<>()),
                driver, movement, new DeliveryAssignments.Item(a, 8));
        locked = new Locked(now, true, Map.of(a, heldA, b, held(initial)), Map.of());
        var active = new Reference(initial.id(), initial.version());
        store.override = Map.of(a, new Detail(active, a, 1, State.NONE, null, null),
                b, new Detail(active, b, 1, State.NONE, null, null));
    }

    private final class Requests implements HandbackRequestReads, HandbackRequestReads.Access {
        boolean inside;
        int stationChecks;
        HandbackRequestReads.Undelivered undelivered;
        HandbackRequestReads.ExpiredSuccessor expired;
        public void requireCurrent(Object resource, Revision ref) {
            identity.requireCurrent(resource);
            assertEquals(request, ref);
        }
        public void requireDesignation(Object resource, Designation d) {
            requireCurrent(resource, d.request());
            assertTrue(inside);
            assertEquals(selected, d);
        }
        public void requireStationScan(Object resource, Designation d) {
            requireDesignation(resource, d);
            stationChecks++;
        }
        public <T> T read(Access access, Revision ref, Function<View,T> projection) {
            access.requireCurrent(tx, ref);
            reads++;
            inside = true;
            try {
                access.requireDesignation(tx, selected);
                return projection.apply(new View() {
                    public Result result() { return new Current(selected, retained(), Optional.ofNullable(expired)); }
                    public Undelivered requireUndelivered(Object actual, Item item) {
                        requireCurrent(actual);
                        assertTrue(selected.items().contains(item));
                        if (undelivered == null) throw new IllegalStateException("HANDBACK_PROOF_UNAVAILABLE");
                        return undelivered;
                    }
                    public void requireCurrent(Object resource) { access.requireDesignation(resource, selected); }
                    public void requireRecordedStationScan(Object resource, Binding expected, String digest) {
                        access.requireStationScan(resource, selected);
                        assertTrue(retained().containsKey(expected));
                        assertEquals((expected.equals(a) ? "a" : "b").repeat(64), digest);
                    }
                });
            } finally { inside = false; }
        }
    }
    private final class Orders implements FailedDeliveryReads, FailedDeliveryReads.Access {
        boolean missing, skipProjection;
        Binding denied;
        public void requireCurrent(Object resource, Release item) {
            assertTrue(requests.inside);
            identity.requireCurrent(resource);
            if (item.binding().equals(denied)) throw new ScopeChanged();
            assertTrue(selected.items().stream().anyMatch(expected -> expected.release().equals(item)));
        }
        public <T> T read(Access access, Release item, Function<View,T> projection) {
            assertEquals(retained().get(item.binding()).failure().release(), item);
            access.requireCurrent(tx, item);
            if (skipProjection) return null;
            return projection.apply(new View() {
                public Result result() { return retained().get(item.binding()).failure(); }
                public Optional<AttemptEvidence> evidence() {
                    return missing ? Optional.empty() : Optional.of(retained().get(item.binding()));
                }
                public void requireCurrent(Object resource) { access.requireCurrent(resource, item); }
            });
        }
    }

    private final class Memory implements Store, CourierHandback.Issued, CourierSource {
        int heldChecks;
        public void requireExpiredHeld(Object actual, HandbackRequestReads.ExpiredSuccessor expired,
                                       AttemptEvidence approval) {
            assertSame(tx, actual);
            assertTrue(requests.inside);
            assertEquals(requests.expired, expired);
            assertEquals(evidence, approval);
            assertEquals(selected.items(), List.of(expired.effective()));
            heldChecks++;
            afterLock.run();
        }
        public Instant observedAt() { return now; }
        public void requireHeld(Object actual, Item item, AttemptEvidence current, Optional<AttemptEvidence> approval) {
            assertSame(tx, actual);
            assertTrue(requests.inside);
            assertEquals(selected.items().getFirst(), item);
            assertEquals(requests.undelivered.current(), current);
            assertEquals(requests.undelivered.approval(), approval);
            heldChecks++;
            afterLock.run();
        }
        KeyState state = KeyState.VERIFIED_UNUSED;
        int writes;
        Saved saved;
        Runnable afterLock = () -> {};
        Runnable afterWrite = () -> {};
        Map<Binding, Detail> override;
        public Map<Binding, Detail> lockCompletions(Command target) {
            var ref = evidence.failure().release().assignment();
            return override != null ? override
                    : Map.of(b, new Detail(new Reference(ref.id(), ref.version()), b, 1, State.NONE, null, null));
        }
        public void requireCurrent(Object resource, Command target) { identity.requireCurrent(resource); }
        public void requireCurrent(Object resource, Target target) { identity.requireCurrent(resource); }
        public KeyState lock(Command target) { return state; }
        public Saved original(Command target) { return saved; }
        public Locked lockPhysical(Command target) { afterLock.run(); return locked; }
        public UUID record(Command target, StationHandback.Request request, Instant at) {
            assertTrue(requests.inside);
            assertEquals(now, at);
            assertEquals(1, ++writes);
            saved = stored(station, request.items().size()).bind(target, selected, true);
            assertEquals(request, saved.courier().confirmed().request());
            state = KeyState.RECORDED;
            afterWrite.run();
            return confirmation;
        }
        public Committed lockCurrent(Revision ref, UUID id) {
            assertEquals(request, ref);
            assertEquals(confirmation, id);
            return saved.courier();
        }
    }

    private Committed issued() {
        return CourierHandback.confirmIssued(courier, command(), store, requests, requests, orders, orders, tx);
    }

    private void expiredApproval() {
        var v3 = new Revision(history.id(), 3);
        var decision = new FailedDeliveryReads.Decision(new Revision(randomUUID(), 3), attempt,
                FailedDeliveryReads.Kind.REATTEMPT_APPROVED);
        var source = new FailedDeliveryReads.Source(v3, DeliveryReattemptLink.POLICY, 2);
        var first = new FailedDeliveryReads.Failed(release(initial), source, 1, attempt, decision);
        evidence = new AttemptEvidence(first, FailedDeliveryReads.Reason.RECIPIENT_RESCHEDULED,
                FailedDeliveryReads.VerifiedContact.verify(RECIPIENT_REQUESTED_RESCHEDULE, NOT_VERIFIED), true,
                now.minusSeconds(86400));
        var effective = new Item(release(next), attempt, v3);
        requests.expired = new HandbackRequestReads.ExpiredSuccessor(
                new Item(release(initial), attempt, new Revision(history.id(), 2)), decision.reference(), effective);
        selected = new Designation(request, station, shipment, driver, List.of(effective));
    }

    @Test void expiredSuccessorReadsOriginalFailureAndConfirmsEffectiveAssignmentOnlyOnce() {
        expiredApproval();
        var saved = issued();
        assertEquals(1, store.heldChecks);
        assertEquals(next, saved.confirmed().request().items().getFirst().assignment());
        requests.expired = null;
        orders.missing = true;
        store.afterLock = () -> fail("History cannot require current possession");
        assertEquals(saved, issued());
        assertEquals(1, store.writes);
        assertEquals(1, store.heldChecks);
    }

    @Test void expiredSuccessorRejectsUnverifiedFailureLostAccessAndNonIssuerBeforeWrite() {
        expiredApproval();
        orders.missing = true;
        assertThrows(IllegalStateException.class, this::issued);
        orders.missing = false;
        orders.skipProjection = true;
        assertThrows(IllegalStateException.class, this::issued);
        orders.skipProjection = false;
        assertThrows(IllegalStateException.class, this::confirm);
        assertEquals(0, store.heldChecks);
        store.afterLock = () -> orders.denied = b;
        assertThrows(ScopeChanged.class, this::issued);
        assertEquals(1, store.heldChecks);
        assertEquals(0, store.writes);
    }

    @Test void missingOrMismatchedUndeliveredProofStopsBeforePossessionAndAppend() {
        assertThrows(IllegalStateException.class, this::issued);
        requests.undelivered = new HandbackRequestReads.Undelivered(failed(next, 1), Optional.empty());
        assertThrows(IllegalStateException.class, this::issued);
        assertEquals(0, store.heldChecks);
        assertEquals(0, store.writes);
    }

    @Test void secondFailureUsesTheCurrentViewAndApprovalButRecoveryNeverRechecksPossession() {
        var firstAttempt = revision();
        var source = new FailedDeliveryReads.Source(new Revision(history.id(), 3), DeliveryReattemptLink.POLICY, 2);
        var decision = new FailedDeliveryReads.Decision(new Revision(randomUUID(), 3), firstAttempt,
                FailedDeliveryReads.Kind.REATTEMPT_APPROVED);
        var first = new FailedDeliveryReads.Failed(release(initial), source, 1, firstAttempt, decision);
        var approval = new AttemptEvidence(first, FailedDeliveryReads.Reason.RECIPIENT_RESCHEDULED,
                FailedDeliveryReads.VerifiedContact.verify(RECIPIENT_REQUESTED_RESCHEDULE, NOT_VERIFIED), true,
                now.minusSeconds(180));
        var latest = new Revision(history.id(), 5);
        var second = new FailedDeliveryReads.Failed(release(next),
                new FailedDeliveryReads.Source(latest, DeliveryReattemptLink.POLICY, 2), 2, attempt,
                new FailedDeliveryReads.NoDecision());
        evidence = new AttemptEvidence(second, FailedDeliveryReads.Reason.REFUSED,
                FailedDeliveryReads.VerifiedContact.verify(RECIPIENT_REFUSED, NOT_VERIFIED), true, now.minusSeconds(5));
        selected = designation(evidence, latest);
        requests.undelivered = new HandbackRequestReads.Undelivered(evidence, Optional.of(approval));
        store.afterLock = () -> { throw new ScopeChanged(); };
        assertThrows(ScopeChanged.class, this::issued);
        assertEquals(0, store.writes);
        store.afterLock = () -> {};
        var saved = issued();
        assertEquals(confirmation, saved.confirmed().id());
        assertEquals(next, saved.confirmed().request().items().getFirst().assignment());
        assertEquals(2, store.heldChecks);
        requests.undelivered = null;
        store.afterLock = () -> fail("Cannot require current possession on receipt recovery");
        assertEquals(saved, issued());
        assertEquals(1, store.writes);
        assertEquals(2, store.heldChecks);
    }

    private Committed confirm() {
        return CourierHandback.confirm(courier, command(), store, requests, requests, orders, orders, tx);
    }

    private StationHandback.Result stationReview(List<StationHandback.Scan> scans) {
        return StationHandbackReview.check(ops, new Target(site, 3, clerk, request, confirmation),
                store, requests, requests, orders, orders, tx,
                () -> new Physical(List.copyOf(locked.held().values()), scans, locked.retries(), now.plusSeconds(5)));
    }

    @Test void onlyDesignatedFailureReachesStationAndStillRequiresStationScans() {
        var committed = confirm();
        assertEquals(confirmation, committed.confirmed().id());
        assertEquals(selected, committed.original());
        assertEquals(List.of(b), committed.confirmed().request().items().stream()
                .map(item -> item.released().binding()).toList());
        assertEquals(0, requests.stationChecks);
        assertEquals(StationHandback.Result.SCAN_MISMATCH, stationReview(List.of()));
        var scan = new StationHandback.Scan(randomUUID(), confirmation, site, clerk, b, now.plusSeconds(1), "b".repeat(64));
        assertEquals(StationHandback.Result.EXACT_SET, stationReview(List.of(scan)));
        assertTrue(requests.stationChecks > 0);
        assertEquals(1, store.writes);
    }

    @Test void originalKeyReadsAfterCustodyChangeButNeverWithChangedHistoryActorOrKey() {
        var saved = confirm();
        locked = null;
        assertEquals(saved, confirm());
        assertEquals(saved, CourierHandback.recover(courier, command(), store, tx));
        assertThrows(IllegalStateException.class, () -> CourierHandback.recover(courier,
                new Command(randomUUID(), selected, true), store, tx));
        assertThrows(IllegalStateException.class, () -> CourierHandback.recover(courier,
                new Command(key, designation(evidence, revision()), true), store, tx));
        assertThrows(ScopeChanged.class, () -> CourierHandback.recover(ops, command(), store, tx));
        revoked = true;
        assertThrows(ScopeChanged.class, this::confirm);
        assertEquals(1, reads);
        assertEquals(1, store.writes);
    }

    private StoredConfirmation stored(Revision receivingStation, int count) {
        return new StoredConfirmation(confirmation, request, shipment, driver, receivingStation, count, "TEST", key, now);
    }

    private final class RecordedLock implements JdbcCourierHandbackEvidence.Locked {
        KeyState state = KeyState.RECORDED;
        boolean stale;
        public KeyState state() { return state; }
        public Instant observedAt() { return fail("no write clock"); }
        public void requireOriginalRelease(Object resource, DeliveryReattemptLink link, AttemptEvidence second) {
            fail("receipt recovery must not depend on a new release check");
        }
        public UUID record(StationHandback.Request checked, Instant at) { return fail("receipt only"); }
        public JdbcCourierHandbackEvidence.Stored stored() {
            return new JdbcCourierHandbackEvidence.Stored(confirmation, request, shipment, driver, station,
                    selected.items().size(), "TEST", key, now);
        }
        public void requireRecorded(Object resource, UUID operation, Designation expected) {
            assertSame(tx, resource);
            if (!key.equals(operation) || !selected.equals(expected)) throw new ScopeChanged();
        }
        public Committed original() {
            var receipt = store.saved.courier();
            if (!stale) return receipt;
            return new Committed(selected, true, new StationHandback.Confirmation(confirmation,
                    receipt.confirmed().request(), driver, now.plusNanos(1_000)));
        }
    }

    @Test void lockedHistoryRequiresRecordedStateAndNeverCreatesAConfirmation() {
        var row = new RecordedLock();
        row.state = KeyState.VERIFIED_UNUSED;
        var missing = assertThrows(DeliveryAssignments.Failure.class,
                () -> JdbcCourierHandbackRecovery.recoverLocked(
                        courier, tx, command(), row, (access, op, d) -> fail("absent V95")));
        assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND, missing.code());
        row.state = KeyState.UNAVAILABLE;
        assertThrows(IllegalStateException.class, () -> JdbcCourierHandbackRecovery.recoverLocked(
                courier, tx, command(), row, (access, op, d) -> fail("unavailable V95")));
        assertThrows(ScopeChanged.class, () -> new JdbcCourierHandbackRecovery(null, "LOCAL", () -> true, null));
        assertEquals(0, store.writes);
    }

    @Test void lockedHistoryReconcilesTheExactDatabaseInstantAndAllItemsAfterMovement() {
        designateBoth();
        var saved = confirm();
        locked = null;
        var row = new RecordedLock();
        HandbackRequestReads.History history = (access, op, d) -> {
            access.requireRecorded(tx, op, d);
            return selected;
        };
        assertEquals(saved, JdbcCourierHandbackRecovery.recoverLocked(courier, tx, command(), row, history));
        assertThrows(ScopeChanged.class, () -> JdbcCourierHandbackRecovery.recoverLocked(courier, tx,
                new Command(randomUUID(), selected, true), row, history));
        row.stale = true;
        assertThrows(ScopeChanged.class, () ->
                JdbcCourierHandbackRecovery.recoverLocked(courier, tx, command(), row, history));
        assertEquals(1, store.writes);
        assertEquals(1, reads);
    }

    private final class Recorded implements ConfirmationSource {
        StoredConfirmation row = stored(station, selected.items().size());
        boolean nonCod = true;
        public ConfirmationEvidence requireRecorded(Object resource, Command target) {
            identity.requireCurrent(resource);
            assertEquals(command(), target);
            return new ConfirmationEvidence(row, nonCod);
        }
    }

    private Committed readRecorded(Recorded issuer, HandbackRequestReads.History original) {
        var history = CourierHandback.recordedHistory(courier, tx, command(), issuer, original);
        return CourierHandback.recover(courier, command(), history, tx);
    }

    @Test void originalLookupAfterStationReceiptUsesCourierKeyAndExpires() {
        designateBoth();
        locked = new Locked(now, false, Map.of(), Map.of());
        var escaped = new java.util.concurrent.atomic.AtomicReference<HandbackRequestReads.ReceiptAccess>();
        var receipt = readRecorded(new Recorded(), (access, operation, original) -> {
            escaped.set(access);
            assertEquals(key, operation);
            assertEquals(selected, original);
            access.requireRecorded(tx, operation, original);
            return original;
        });
        assertEquals(confirmation, receipt.confirmed().id());
        assertEquals(2, receipt.confirmed().request().items().size());
        assertThrows(IllegalStateException.class, () -> escaped.get().requireRecorded(tx, key, selected));
        assertEquals(0, requests.stationChecks);
        assertEquals(0, reads);
        assertEquals(0, store.writes);
    }

    @Test void originalLookupCannotSkipProofOrChangeTransactionOperationOrDesignation() {
        var source = new Recorded();
        var changed = designation(evidence, revision());
        for (HandbackRequestReads.History bad : List.<HandbackRequestReads.History>of(
                (access, op, d) -> d,
                (access, op, d) -> { access.requireRecorded(new Object(), op, d); return d; },
                (access, op, d) -> { access.requireRecorded(tx, request.id(), d); return d; },
                (access, op, d) -> { access.requireRecorded(tx, op, changed); return d; },
                (access, op, d) -> { access.requireRecorded(tx, op, d); return changed; }))
            assertThrows(IllegalStateException.class, () -> readRecorded(source, bad));
        assertEquals(0, store.writes);
    }

    @Test void missingConfirmationWrongStationAndUnverifiedModeStopBeforeOrders() {
        var source = new Recorded();
        HandbackRequestReads.History forbidden = (access, op, d) -> fail("V93 must not be queried");
        source.row = null;
        assertThrows(IllegalStateException.class, () -> readRecorded(source, forbidden));
        source.row = stored(revision(), 1);
        assertThrows(IllegalStateException.class, () -> readRecorded(source, forbidden));
        source.row = stored(station, 1);
        source.nonCod = false;
        assertThrows(IllegalStateException.class, () -> readRecorded(source, forbidden));
    }

    @Test void originalLookupRechecksConfirmationModeAndGrantsAfterOrders() {
        var source = new Recorded();
        assertThrows(IllegalStateException.class, () -> readRecorded(source, (access, op, d) -> {
            access.requireRecorded(tx, op, d);
            source.row = new StoredConfirmation(randomUUID(), request, shipment, driver, station, 1, "TEST", key, now);
            return d;
        }));
        assertThrows(IllegalStateException.class, () -> readRecorded(source, (access, op, d) -> {
            access.requireRecorded(tx, op, d);
            source.nonCod = false;
            return d;
        }));
        source.nonCod = true;
        assertThrows(ScopeChanged.class, () -> readRecorded(source, (access, op, d) -> {
            access.requireRecorded(tx, op, d);
            revoked = true;
            return d;
        }));
    }

    @Test void otherAuthorizedStationOrRevisionCannotSubstituteForTheDesignatedStation() {
        var committed = confirm();
        locked = null; // Receipt lookup after the movement must not depend on possession.
        for (var other : List.of(new Revision(randomUUID(), 3), new Revision(site, 4))) {
            var grants = grantAt(driver, other, "SITE_READ", "DELIVERY_HANDBACK_CONFIRM");
            var alternate = new ActiveAssignment(initial.id(), driver, other.id(), initial.version());
            var scope = StationReceivingScope.courier("TEST", identity, tx, alternate, grants);
            var wrong = new Command(key, new Designation(request, other, shipment, driver, selected.items()), true);
            assertThrows(ScopeChanged.class, () -> CourierHandback.recover(scope, command(), store, tx));
            assertThrows(IllegalStateException.class, () -> CourierHandback.recover(scope, wrong, store, tx));
            assertThrows(IllegalStateException.class, () -> stored(other, 1).bind(command(), selected, true));
            assertThrows(IllegalStateException.class, () -> stored(other, 1).bind(wrong, selected, true));
        }
        assertEquals(committed, CourierHandback.recover(courier, command(), store, tx));
        assertEquals(1, store.writes);
        assertEquals(1, reads);
    }

    @Test void confirmationHeaderAndImmutableHistoryMustBothMatchBeforeReadback() {
        designateBoth();
        var target = command();
        var row = stored(station, 2);
        assertEquals("StoredConfirmation[redacted]", row.toString());
        assertThrows(IllegalStateException.class, () -> row.bind(target, selected, false));
        assertThrows(IllegalStateException.class, () -> row.bind(new Command(randomUUID(), selected, true), selected, true));
        assertThrows(IllegalStateException.class, () -> row.bind(target, null, true));
        for (int count : List.of(0, 1, 3))
            assertThrows(IllegalStateException.class, () -> stored(station, count).bind(target, selected, true));
        var first = selected.items().getFirst();
        var differentHistory = new Designation(request, station, shipment, driver, List.of(
                new Item(first.release(), first.attempt(), revision()), selected.items().getLast()));
        assertThrows(IllegalStateException.class, () -> row.bind(target, differentHistory, true));
        var bound = row.bind(target, selected, true);
        assertEquals(2, bound.courier().confirmed().request().items().size());
        assertEquals(selected, bound.courier().original());
        assertEquals(0, store.writes);
    }

    @Test void readbackRequiresTheOriginalServerMicrosecondAndIdentity() {
        for (var row : List.of(
                new StoredConfirmation(null, request, shipment, driver, station, 1, "TEST", key, now),
                new StoredConfirmation(confirmation, revision(), shipment, driver, station, 1, "TEST", key, now),
                new StoredConfirmation(confirmation, request, randomUUID(), driver, station, 1, "TEST", key, now),
                new StoredConfirmation(confirmation, request, shipment, randomUUID(), station, 1, "TEST", key, now),
                new StoredConfirmation(confirmation, request, shipment, driver, station, 1, "LOCAL", key, now),
                new StoredConfirmation(confirmation, request, shipment, driver, station, 1, "TEST", key, null),
                new StoredConfirmation(confirmation, request, shipment, driver, station, 1, "TEST", key, now.plusNanos(1))))
            assertThrows(IllegalStateException.class, () -> row.bind(command(), selected, true));
        store.afterWrite = () -> store.saved = new StoredConfirmation(confirmation, request, shipment, driver,
                station, 1, "TEST", key, now.plusNanos(1_000)).bind(command(), selected, true);
        assertThrows(IllegalStateException.class, this::confirm);
        assertEquals(1, store.writes);
    }

    @Test void unconfirmedUnknownKeyOrMissingReceiptCannotBeginANewConfirmation() {
        assertThrows(IllegalArgumentException.class, () -> new Command(key, selected, false));
        assertThrows(IllegalArgumentException.class, () -> new Command(new UUID(0, 0), selected, true));
        store.state = KeyState.UNAVAILABLE;
        assertThrows(IllegalStateException.class, this::confirm);
        store.state = KeyState.RECORDED;
        assertThrows(IllegalStateException.class, this::confirm);
        assertEquals(0, reads);
        assertEquals(0, store.writes);
    }

    @Test void changedDesignationOrMissingIndependentContactEvidenceBlocksConfirmation() {
        var original = new Command(key, designation(evidence, revision()), true);
        assertThrows(IllegalStateException.class, () -> CourierHandback.confirm(courier, original, store, requests,
                requests, orders, orders, tx));
        orders.missing = true;
        assertThrows(IllegalStateException.class, this::confirm);
        assertEquals(0, store.writes);
    }

    @Test void neverConfirmCodDeliveredForeignOrIncompletePossession() {
        var current = held(initial);
        var terminal = new ParcelFact(b, new Present<>(initial), new Present<>(new Delivered(randomUUID(), randomUUID(), now)));
        for (var invalid : List.of(new Locked(now, false, Map.of(b, current), Map.of()),
                new Locked(now, true, Map.of(), Map.of()),
                new Locked(now, true, Map.of(a, current, b, current), Map.of()),
                new Locked(now.minusSeconds(60), true, Map.of(b, current), Map.of()))) {
            locked = invalid;
            assertThrows(IllegalStateException.class, this::confirm);
        }
        for (var invalid : List.of(held(next), new StationHandback.Current(terminal, driver, movement, current.held()),
                new StationHandback.Current(current.delivery(), randomUUID(), movement, current.held()),
                new StationHandback.Current(current.delivery(), driver, randomUUID(), current.held()),
                new StationHandback.Current(current.delivery(), driver, movement, new DeliveryAssignments.Item(b, 6)))) {
            locked = new Locked(now, true, Map.of(b, invalid), Map.of());
            assertThrows(IllegalStateException.class, this::confirm);
        }
        assertEquals(0, store.writes);
    }

    @Test void acceptedPodOrWrongCompletionCannotHideBehindTerminalNone() {
        var ref = new Reference(initial.id(), initial.version());
        store.override = Map.of();
        assertThrows(IllegalStateException.class, this::confirm);
        for (var invalid : List.of(new Detail(ref, b, 1, State.NONE, randomUUID(), null),
                new Detail(ref, a, 1, State.NONE, null, null),
                new Detail(new Reference(next.id(), 1), b, 1, State.NONE, null, null),
                new Detail(ref, b, 1, State.DELIVERED, randomUUID(), now))) {
            store.override = Map.of(b, invalid);
            assertThrows(IllegalStateException.class, this::confirm);
        }
        assertEquals(0, store.writes);
    }

    @Test void revokedScopeBetweenPhysicalReadAndAppendStopsTheCommand() {
        store.afterLock = () -> revoked = true;
        assertThrows(ScopeChanged.class, this::confirm);
        assertEquals(0, store.writes);
    }

    @Test void changedAuthorityAfterAppendMustAbortTheTransaction() {
        store.afterWrite = () -> revoked = true;
        assertThrows(ScopeChanged.class, this::confirm);
        assertEquals(1, store.writes);
    }

    @Test void corruptConfirmationIdOnReadbackCannotReachStation() {
        store.afterWrite = () -> {
            var original = store.saved.courier().confirmed();
            var replaced = new StationHandback.Confirmation(randomUUID(), original.request(), driver, now);
            store.saved = new Saved(key, new Committed(selected, true, replaced));
        };
        assertThrows(IllegalStateException.class, this::confirm);
        assertEquals(1, store.writes);
    }

    @Test void bothFailuresNeedIndependentEvidenceAndTwoStationScansForOneConfirmation() {
        designateBoth();
        var committed = confirm();
        assertEquals(2, committed.confirmed().request().items().size());
        assertEquals(committed, confirm());
        assertEquals(1, store.writes);
        var scanA = new StationHandback.Scan(randomUUID(), confirmation, site, clerk, a, now.plusSeconds(1), "a".repeat(64));
        var scanB = new StationHandback.Scan(randomUUID(), confirmation, site, clerk, b, now.plusSeconds(2), "b".repeat(64));
        assertEquals(StationHandback.Result.SCAN_MISMATCH, stationReview(List.of(scanB)));
        assertEquals(StationHandback.Result.SCAN_MISMATCH, stationReview(List.of(scanB, scanB)));
        assertEquals(StationHandback.Result.EXACT_SET, stationReview(List.of(scanB, scanA)));
    }

    @Test void losingOneFailureAtPhysicalLockBlocksTheWholeSetBeforeAppend() {
        designateBoth();
        store.afterLock = () -> orders.denied = b;
        assertThrows(ScopeChanged.class, this::confirm);
        assertEquals(0, store.writes);
        assertNull(store.saved);
    }

    @Test void revokingOnlyOneFailureAfterAppendMustPreventReturningAConfirmation() {
        designateBoth();
        store.afterWrite = () -> orders.denied = a;
        assertThrows(ScopeChanged.class, this::confirm);
        assertEquals(1, store.writes);
    }

    @Test void secondAttemptRequiresOriginalReleaseButNotPossessionOfDeliveredSibling() {
        evidence = failed(next, 2);
        selected = designation(evidence, history);
        locked = new Locked(now, true, Map.of(b, held(next)), Map.of());
        assertThrows(IllegalStateException.class, this::confirm);
        var firstAttempt = revision();
        var decision = new FailedDeliveryReads.Decision(revision(), firstAttempt, FailedDeliveryReads.Kind.REATTEMPT_APPROVED);
        var first = new FailedDeliveryReads.Failed(release(initial), source(), 1, firstAttempt, decision);
        var proof = new AttemptEvidence(first, FailedDeliveryReads.Reason.RECIPIENT_RESCHEDULED,
                FailedDeliveryReads.VerifiedContact.verify(RECIPIENT_REQUESTED_RESCHEDULE, NOT_VERIFIED),
                true, now.minusSeconds(80));
        var opsKey = randomUUID();
        var link = new DeliveryReattemptLink(next, now.minusSeconds(65), opsKey, proof);
        var load = new StationDeliveryRelease.Load(new StationDeliveryRelease.Reference(initial.id(), 1),
                site, driver, List.of(new DeliveryAssignments.Item(a, 7), new DeliveryAssignments.Item(b, 4)));
        var original = new StationDeliveryRelease.Workspace(load, StationDeliveryRelease.Side.OPS,
                new StationDeliveryRelease.Progress(List.of(a.parcelId(), b.parcelId())), true, true,
                new StationDeliveryRelease.Completed(movement, now.minusSeconds(90)), false);
        var receipt = new StationDeliveryRelease.Receipt(opsKey, initial.id(), StationDeliveryRelease.Operation.CONFIRM, 1, true);
        var result = new StationDeliveryRelease.Result(original, receipt);
        var mismatched = new DeliveryReattemptLink(next, now.minusSeconds(65), randomUUID(), proof);
        locked = new Locked(now, true, Map.of(b, held(next)), Map.of(b, new Reattempt(mismatched, load, result)));
        assertThrows(IllegalStateException.class, this::confirm);
        locked = new Locked(now, true, Map.of(b, held(next)), Map.of(b, new Reattempt(link, load, result)));
        var saved = confirm();
        var item = saved.confirmed().request().items().getFirst();
        assertEquals(next, item.assignment());
        assertEquals(movement, item.releaseMovementId());
        assertEquals(5, item.released().custodyVersion());
        var scan = new StationHandback.Scan(randomUUID(), confirmation, site, clerk, b, now.plusSeconds(1), "b".repeat(64));
        assertEquals(StationHandback.Result.EXACT_SET, stationReview(List.of(scan)));
    }
}
