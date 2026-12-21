package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.*;
import com.elogistic.backend.dispatch.api.LinehaulHandover;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Operation;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Item;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.*;
import com.elogistic.backend.dispatch.internal.domain.StationHandback;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.*;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.domain.StationHandback.Result.*;
import static com.elogistic.backend.orders.api.FailedDeliveryReads.ContactOutcome.*;
import static com.elogistic.backend.orders.api.FailedDeliveryReads.SiteVerification.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class StationHandbackReviewTests {
    private final Object tx = new Object();
    private final Instant first = Instant.parse("2026-12-16T00:00:00Z");
    private final UUID station = randomUUID(), driver = randomUUID(), clerk = randomUUID(), shipment = randomUUID();
    private final UUID movement = randomUUID(), confirmationId = randomUUID(), key = randomUUID();
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final ActiveAssignment original = new ActiveAssignment(randomUUID(), driver, station, 3);
    private final ActiveAssignment next = new ActiveAssignment(randomUUID(), driver, station, 1);
    private final Item held = new Item(b, 5);
    private final Revision initialAttempt = new Revision(randomUUID(), 1), secondAttempt = new Revision(randomUUID(), 1);
    private final FailedDeliveryReads.Source history = new FailedDeliveryReads.Source(
            new Revision(randomUUID(), 2), DeliveryReattemptLink.POLICY, 2);
    private Instant scannedAt = first.plusSeconds(700);
    private Instant observedAt = first.plusSeconds(800);
    private final Orders orders = new Orders();
    private boolean revoked;
    private int physicalReads, locks;
    private Operation operation = Operation.HANDBACK_CONFIRM;
    private long stationVersion = 3;
    private boolean superseded;
    private Function<Committed, Committed> live = Function.identity();
    private Function<HandbackRequestReads.Current, HandbackRequestReads.Result> designation = row -> row;
    private boolean lostView, denyDesignation, expiredAccess;
    private int designationReads, labelChecks, recordedChecks;
    private static final String LABEL = "ORIGINAL-TEST-LABEL";
    private static final String DIGEST = "db1fcef6c52b4be08eb41f1608c3d8b62860142b836dd4012f17413a53a83349";
    private Runnable afterLabel = () -> {};
    private boolean stationDenied;
    private String persistedDigest = DIGEST;

    private final class Requests implements HandbackRequestReads, HandbackRequestReads.Access {
        final Current saved;
        boolean inside;

        Requests(Current saved) { this.saved = saved; }
        public void requireCurrent(Object resource, Revision selected) {
            assertSame(tx, resource);
            assertEquals(saved.designation().request(), selected);
            if (expiredAccess && !inside && designationReads > 0) throw new ScopeChanged();
        }
        public void requireDesignation(Object resource, HandbackRequestReads.Designation selected) {
            assertSame(tx, resource);
            assertTrue(inside);
            if (denyDesignation) throw new ScopeChanged();
        }
        @Override public void requireStationScan(Object resource, Designation designated) {
            requireDesignation(resource, designated);
            assertEquals(saved.designation(), designated);
            if (stationDenied) throw new ScopeChanged();
        }
        public <T> T read(Access access, Revision request, Function<View, T> projection) {
            access.requireCurrent(tx, request);
            designationReads++;
            inside = true;
            try {
                return projection.apply(new View() {
                    public Result result() { return designation.apply(saved); }
                    public void requireStationScan(Object resource, Binding expected, String barcode) {
                        requireCurrent(resource);
                        assertEquals(b, expected);
                        labelChecks++;
                        if (!LABEL.equals(barcode)) throw new IllegalArgumentException("HANDBACK_SCAN_MISMATCH");
                        afterLabel.run();
                    }
                    public void requireRecordedStationScan(Object resource, Binding expected, String digest) {
                        requireCurrent(resource);
                        assertEquals(b, expected);
                        recordedChecks++;
                        if (!DIGEST.equals(digest)) throw new IllegalArgumentException("HANDBACK_SCAN_MISMATCH");
                        afterLabel.run();
                    }
                    public void requireCurrent(Object resource) {
                        assertSame(tx, resource);
                        assertTrue(inside);
                        if (lostView && physicalReads > 0) throw new ScopeChanged();
                    }
                });
            } finally { inside = false; }
        }
    }

    private Grant grant(String permission) {
        return new Grant(randomUUID(), clerk, station, permission, "ACTIVE", first, first.plusSeconds(3600), 1);
    }
    private StationReceivingScope scope() {
        var stationNow = new StationReceivingScope.Station("TEST", station, 3, first.plusSeconds(800),
                List.of(grant("SITE_READ"), grant("STATION_HANDBACK_READ"), grant("STATION_HANDBACK_CONFIRM")));
        var ops = new LinehaulHandover.OpsAccess() {
            final UUID session = randomUUID(), command = randomUUID();
            public UUID sessionId() { return session; }
            public UUID requestId() { return command; }
            public long securityVersion() { return 1; }
            public UUID accountId() { return clerk; }
            public void requireCurrent(Object resource) { assertSame(tx, resource); }
        };
        return StationReceivingScope.ops(operation, "TEST", ops, tx, station, stationNow);
    }

    private Release release(ActiveAssignment assignment) {
        return new Release(b, new Revision(assignment.id(), assignment.version()), driver, movement, 5);
    }

    private AttemptEvidence refusal(ActiveAssignment assignment, int count, Revision attempt, Instant at) {
        return new AttemptEvidence(new Failed(release(assignment), history, count, attempt, new NoDecision()),
                Reason.REFUSED, VerifiedContact.verify(RECIPIENT_REFUSED, NOT_VERIFIED), true, at);
    }

    private final class Orders implements FailedDeliveryReads {
        private AttemptEvidence current;
        private FailedDeliveryReads.Result resultOverride;
        private boolean missing, stale;
        private int checks;
        @Override public <T> T read(Access access, Release release, Function<View, T> projection) {
            access.requireCurrent(tx, release);
            return projection.apply(new View() {
                public FailedDeliveryReads.Result result() { return resultOverride == null ? current.failure() : resultOverride; }
                public Optional<AttemptEvidence> evidence() { return missing ? Optional.empty() : Optional.of(current); }
                public void requireCurrent(Object resource) {
                    assertSame(tx, resource);
                    if (++checks > 1 && stale) throw new IllegalStateException("STALE");
                }
            });
        }
    }

    private Reattempt retry(UUID receiptKey, UUID releaseMovement, Instant assignedAt) {
        var decision = new Decision(new Revision(randomUUID(), 1), initialAttempt, Kind.REATTEMPT_APPROVED);
        var approval = new AttemptEvidence(new Failed(release(original), history, 1, initialAttempt, decision),
                Reason.RECIPIENT_RESCHEDULED, VerifiedContact.verify(RECIPIENT_REQUESTED_RESCHEDULE, NOT_VERIFIED),
                true, first);
        var link = new DeliveryReattemptLink(next, assignedAt, key, approval);
        var load = new StationDeliveryRelease.Load(new StationDeliveryRelease.Reference(original.id(), 3),
                station, driver, List.of(new Item(a, 7), new Item(b, 4)));
        var workspace = new StationDeliveryRelease.Workspace(load, StationDeliveryRelease.Side.OPS,
                new StationDeliveryRelease.Progress(List.of(a.parcelId(), b.parcelId())), true, true,
                new StationDeliveryRelease.Completed(releaseMovement, first.minusSeconds(25)), false);
        var receipt = new StationDeliveryRelease.Receipt(receiptKey, original.id(),
                StationDeliveryRelease.Operation.CONFIRM, original.version(), true);
        return new Reattempt(link, load, new StationDeliveryRelease.Result(workspace, receipt));
    }

    private HandbackRequestReads.ExpiredSuccessor expired;

    private StationHandback.Result check(
            ActiveAssignment assignment, AttemptEvidence designated, Map<Binding, Reattempt> links,
            boolean nonCod, boolean revokeInCallback) {
        var fail = designated.failure().attempt();
        var expected = new Expected(held, movement, fail.id(), fail.version(), assignment);
        var request = new Request(randomUUID(), 1, station, shipment, driver, List.of(expected));
        var confirmation = new Confirmation(confirmationId, request, driver, first.plusSeconds(600));
        var facts = new ParcelFact(b, new Present<>(assignment), new None<>());
        var target = new Target(station, stationVersion, clerk, new Revision(request.id(), request.version()), confirmationId);
        var item = expired != null ? expired.effective()
                : new HandbackRequestReads.Item(designated.failure().release(), fail, history.history());
        var selected = new HandbackRequestReads.Designation(target.request(), new Revision(station, 3),
                shipment, driver, List.of(item));
        var requests = new Requests(new HandbackRequestReads.Current(selected, Map.of(b, designated), Optional.ofNullable(expired)));
        var source = new CourierSource() {
            public void requireCurrent(Object resource, Target selected) {
                assertSame(tx, resource);
                assertEquals(target, selected);
                if (superseded && physicalReads > 0) throw new ScopeChanged();
            }
            public Committed lockCurrent(Revision selected, UUID confirmed) {
                assertTrue(requests.inside);
                locks++;
                assertEquals(target.request(), selected);
                assertEquals(confirmation.id(), confirmed);
                return live.apply(new Committed(requests.saved.designation(), nonCod, confirmation));
            }
        };
        return StationHandbackReview.check(scope(), target, source, requests, requests, orders, (resource, release) -> {
                    if (revoked) throw new IllegalStateException("REVOKED");
                    assertSame(tx, resource);
                    assertEquals(designated.failure().release(), release);
                }, tx, () -> {
                    physicalReads++;
                    revoked = revokeInCallback;
                    var scan = new Scan(randomUUID(), confirmationId, station, clerk, b, scannedAt, persistedDigest);
                    return new Physical(List.of(new Current(facts, driver, movement, held)), List.of(scan), links, observedAt);
                });
    }

    private StationHandback.Result review() {
        orders.current = refusal(original, 1, initialAttempt, first);
        return check(original, orders.current, Map.of(), true, false);
    }

    private final class Journal implements ConfirmationStore, StationHandbackScans.Store {
        final UUID scanKey = randomUUID();
        KeyState scanState = KeyState.VERIFIED_UNUSED;
        StationHandbackScans.Recorded saved;
        int appended;
        boolean corruptRead, revokeScan;

        @Override public KeyState lockScanKey(Target destination, UUID command) {
            assertEquals(target, destination);
            return scanState;
        }
        @Override public Physical lockForScan(Target destination) {
            var current = lockPhysical(destination, List.of());
            return new Physical(current.held(), saved == null ? List.of() : List.of(saved.scan()),
                    current.retries(), current.observedAt());
        }
        @Override public void append(StationHandbackScans.Recorded row) {
            assertFalse(requests.inside);
            assertEquals(KeyState.VERIFIED_UNUSED, scanState);
            assertEquals(target, row.target());
            appended++;
            saved = row;
            scanState = KeyState.RECORDED;
        }
        @Override public StationHandbackScans.Recorded originalScan(UUID command) {
            if (revokeScan) revokeAfterRead = true;
            reads++;
            return corruptRead ? new StationHandbackScans.Recorded(target, command, scan) : saved;
        }
        UUID register(UUID command, Binding parcel, String label) {
            return StationHandbackScans.register(scope(), target, command, parcel, label, this, requests, requests,
                    orders, (resource, item) -> assertEquals(release(original), item), tx);
        }
        UUID register() { return register(scanKey, b, LABEL); }

        final Revision revision = new Revision(randomUUID(), 1);
        final Target target = new Target(station, 3, clerk, revision, confirmationId);
        final Expected expected = new Expected(held, movement, initialAttempt.id(), initialAttempt.version(), original);
        final Request request = new Request(revision.id(), revision.version(), station, shipment, driver, List.of(expected));
        final Confirmation confirmation = new Confirmation(confirmationId, request, driver, first.plusSeconds(600));
        final Scan scan = new Scan(randomUUID(), confirmationId, station, clerk, b, scannedAt, persistedDigest);
        final Receipt receipt = new Receipt(randomUUID(), key, randomUUID(), clerk, confirmation, observedAt,
                List.of(new Received(scan.id(), b, 5, 6)));
        final HandbackRequestReads.Designation selected = designation(initialAttempt, history.history());
        final Committed courier = new Committed(selected, true, confirmation);
        Archived row = new Archived(selected, courier, List.of(scan), receipt);
        int reads;
        boolean revokeAfterRead;

        HandbackRequestReads.Designation designation(Revision attempt, Revision historyId) {
            return new HandbackRequestReads.Designation(revision, new Revision(station, 3), shipment, driver,
                    List.of(new HandbackRequestReads.Item(release(original), attempt, historyId)));
        }
        public void requireCurrent(Object resource, Target selected, UUID command) {
            if (resource != tx || (revokeAfterRead && reads > 0)) throw new ScopeChanged();
        }
        public Archived original(UUID command) { reads++; return row; }
        Receipt recover(Target selected, UUID command, UUID... ids) {
            return StationHandbackReview.recover(scope(), selected, command, List.of(ids), this, tx);
        }
        Receipt retry() { return recover(target, key, scan.id()); }
        KeyState state = KeyState.RECORDED;
        int writes;
        boolean moved, denied, missingConfirmation, cod;
        private final Requests requests = new Requests(new HandbackRequestReads.Current(selected, Map.of(b,
                refusal(original, 1, initialAttempt, first))));

        @Override public KeyState lockKey(Target destination, UUID command) {
            assertEquals(target, destination);
            assertEquals(key, command);
            return state;
        }
        @Override public void requireCurrent(Object resource, Target destination) {
            assertSame(tx, resource);
            assertEquals(target, destination);
            if (denied && physicalReads > 0) throw new ScopeChanged();
        }
        @Override public Committed lockCurrent(Revision selectedId, UUID confirmed) {
            assertTrue(requests.inside);
            assertEquals(revision, selectedId);
            assertEquals(confirmation.id(), confirmed);
            locks++;
            if (missingConfirmation) return null;
            return cod ? new Committed(selected, false, confirmation) : courier;
        }
        List<UUID> lockedIds;
        @Override public Physical lockPhysical(Target destination, List<UUID> ids) {
            lockedIds = ids;
            assertTrue(requests.inside);
            assertEquals(target, destination);
            physicalReads++;
            var fact = new ParcelFact(b, new Present<>(original), new None<>());
            var holder = new Current(fact, driver, moved ? randomUUID() : movement, held);
            return new Physical(List.of(holder), List.of(scan), Map.of(), observedAt);
        }
        @Override public void record(Target destination, UUID command, Committed confirmed, Physical physical) {
            assertFalse(requests.inside);
            assertEquals(KeyState.VERIFIED_UNUSED, state);
            assertEquals(target, destination);
            assertEquals(key, command);
            assertSame(courier, confirmed);
            assertEquals(List.of(scan), physical.scans());
            writes++;
            state = KeyState.RECORDED;
        }
        Receipt confirm(List<UUID> selectedIds) {
            return StationHandbackReview.confirm(scope(), target, key, selectedIds, this, requests, requests,
                    orders, (resource, item) -> {
                        assertSame(tx, resource);
                        assertEquals(release(original), item);
                    }, tx);
        }
        StationHandback.Result inspect(Binding expected, String label) {
            return StationHandbackReview.inspectScan(scope(), target, this, requests, requests, orders,
                    (resource, item) -> assertEquals(release(original), item), tx, () -> {
                        var current = lockPhysical(target, List.of());
                        return new Physical(current.held(), List.of(), current.retries(), current.observedAt());
                    }, expected, label);
        }
        Receipt submit() { return confirm(List.of(scan.id())); }
    }

    private Journal fresh() {
        orders.current = refusal(original, 1, initialAttempt, first);
        var journal = new Journal();
        journal.state = KeyState.VERIFIED_UNUSED;
        return journal;
    }

    @Test void registeredScanUsesLockedTimeAndReplaysWithoutASecondHolderRead() {
        var journal = fresh();
        var id = journal.register();
        var row = journal.saved;
        assertEquals(new Scan(id, confirmationId, station, clerk, b, observedAt, DIGEST), row.scan());
        assertFalse(row.toString().contains(DIGEST));
        assertFalse(row.toString().contains(LABEL));
        journal.moved = true;
        orders.missing = true;
        assertEquals(id, journal.register());
        assertEquals(1, labelChecks);
        assertEquals(1, physicalReads);
        assertEquals(1, journal.appended);
        assertEquals(0, journal.writes);
    }

    @Test void scanReplayRejectsChangedPayloadTargetOrKeyAndRequiresCurrentRights() {
        var journal = fresh();
        journal.register();
        assertThrows(IllegalStateException.class, () -> journal.register(key, b, LABEL));
        assertThrows(IllegalStateException.class, () -> journal.register(journal.scanKey, a, LABEL));
        assertThrows(IllegalStateException.class, () -> journal.register(journal.scanKey, b, LABEL + " "));
        var row = journal.saved;
        var other = new Target(station, 4, clerk, journal.revision, confirmationId);
        journal.saved = new StationHandbackScans.Recorded(other, row.key(), row.scan());
        assertThrows(IllegalStateException.class, journal::register);
        journal.saved = row;
        journal.revokeScan = true;
        assertThrows(ScopeChanged.class, journal::register);
        assertEquals(1, journal.appended);
        assertEquals(1, physicalReads);
    }

    @Test void unavailableScanKeyAndMissingHistoryNeverStartAnotherSubmission() {
        var journal = fresh();
        journal.scanState = KeyState.UNAVAILABLE;
        assertThrows(IllegalStateException.class, journal::register);
        journal.scanState = KeyState.RECORDED;
        assertThrows(IllegalStateException.class, journal::register);
        journal.scanState = KeyState.VERIFIED_UNUSED;
        assertThrows(IllegalStateException.class, () -> journal.register(new UUID(0, 0), b, LABEL));
        operation = Operation.HANDBACK_READ;
        assertThrows(ScopeChanged.class, journal::register);
        assertEquals(0, journal.appended + designationReads + physicalReads);
    }

    @Test void secondKeyForTheSameParcelCannotBypassPreviouslyLockedScans() {
        var journal = fresh();
        journal.register();
        journal.scanState = KeyState.VERIFIED_UNUSED;
        assertThrows(IllegalStateException.class, () -> journal.register(randomUUID(), b, LABEL));
        assertEquals(1, journal.appended);
        assertEquals(1, labelChecks);
        assertEquals(2, physicalReads);
        assertEquals(0, journal.writes);
    }

    @Test void registrationRejectsChangedCustodyLabelAndLateDenialBeforeAppend() {
        var journal = fresh();
        journal.moved = true;
        assertThrows(IllegalStateException.class, journal::register);
        journal.moved = false;
        assertThrows(IllegalArgumentException.class, () -> journal.register(journal.scanKey, b, LABEL + " "));
        afterLabel = () -> journal.denied = true;
        assertThrows(ScopeChanged.class, journal::register);
        assertEquals(0, journal.appended);
        assertEquals(KeyState.VERIFIED_UNUSED, journal.scanState);
    }

    @Test void changedScanReadBackAndLateRevocationAbortTheRegistration() {
        var journal = fresh();
        journal.corruptRead = true;
        assertThrows(IllegalStateException.class, journal::register);
        var revoked = fresh();
        revoked.revokeScan = true;
        assertThrows(ScopeChanged.class, revoked::register);
        assertEquals(0, journal.writes + revoked.writes);
    }

    @Test void scanPreflightChecksOnlyTheDesignatedMemberInsideTheLiveOrdersView() {
        var journal = fresh();
        assertEquals(UNAVAILABLE, journal.inspect(b, null));
        assertEquals(SCAN_MISMATCH, journal.inspect(a, LABEL));
        assertEquals(0, labelChecks);
        assertThrows(IllegalArgumentException.class, () -> journal.inspect(b, LABEL + " "));
        assertEquals(SCAN_CANDIDATE, journal.inspect(b, LABEL));
        assertEquals(2, labelChecks);
        assertEquals(0, journal.writes);
        assertEquals(KeyState.VERIFIED_UNUSED, journal.state);
    }

    @Test void scanPreflightDeniesChangedCustodyAndRechecksAccessAfterLabelComparison() {
        var journal = fresh();
        journal.moved = true;
        assertEquals(CUSTODY_CHANGED, journal.inspect(b, LABEL));
        journal.moved = false;
        orders.missing = true;
        assertEquals(UNAVAILABLE, journal.inspect(b, LABEL));
        orders.missing = false;
        assertEquals(0, labelChecks);
        afterLabel = () -> journal.denied = true;
        assertThrows(ScopeChanged.class, () -> journal.inspect(b, LABEL));
        journal.denied = false;
        afterLabel = () -> lostView = true;
        assertThrows(ScopeChanged.class, () -> journal.inspect(b, LABEL));
        assertEquals(0, journal.writes);
    }

    @Test void stationScanAuthorityIsRequiredEvenWithAnIssuedDesignation() {
        var journal = fresh();
        stationDenied = true;
        assertThrows(ScopeChanged.class, () -> journal.inspect(b, LABEL));
        assertThrows(ScopeChanged.class, journal::submit);
        assertEquals(0, recordedChecks + labelChecks + journal.writes);
    }

    @Test void invalidOrReplacedDigestFailsBeforeAnyReceiptAndNeverLeaksFromScan() {
        persistedDigest = DIGEST.toUpperCase(java.util.Locale.ROOT);
        var malformed = fresh();
        assertThrows(IllegalStateException.class, malformed::submit);
        assertEquals(0, recordedChecks + malformed.writes);
        persistedDigest = "a".repeat(64);
        var changed = fresh();
        assertThrows(IllegalArgumentException.class, changed::submit);
        assertFalse(changed.scan.toString().contains(persistedDigest));
        assertEquals(1, recordedChecks);
        assertEquals(0, changed.writes);
    }

    @Test void stationRecordsOnlyTheDesignatedSubsetAndReplaysWithoutReadingNewHolders() {
        var journal = fresh();
        assertEquals(journal.receipt, journal.submit());
        journal.moved = true;
        journal.missingConfirmation = true;
        orders.missing = true;
        assertEquals(journal.receipt, journal.submit());
        assertEquals(1, recordedChecks);
        assertEquals(1, journal.writes);
        assertEquals(1, physicalReads);
        assertEquals(1, designationReads);
        assertEquals(1, locks);
        assertEquals(2, journal.reads);
    }

    @Test void unknownKeyAndMissingArchivedReceiptNeverBecomeNewConfirmations() {
        var journal = fresh();
        journal.state = KeyState.UNAVAILABLE;
        assertThrows(IllegalStateException.class, journal::submit);
        journal.state = null;
        assertThrows(IllegalStateException.class, journal::submit);
        journal.state = KeyState.RECORDED;
        journal.row = null;
        assertThrows(IllegalStateException.class, journal::submit);
        assertEquals(0, journal.writes);
        assertEquals(0, designationReads);
        assertEquals(0, physicalReads);
    }

    @Test void anExactLoadCannotSubstituteForTheClerksOriginalScanSelection() {
        var journal = fresh();
        for (var ids : List.of(List.of(randomUUID()), List.of(journal.scan.id(), randomUUID()),
                List.of(journal.scan.id(), journal.scan.id()), List.of(new UUID(0, 0)))) {
            assertThrows(IllegalStateException.class, () -> journal.confirm(ids));
        }
        assertEquals(0, journal.writes);
        assertEquals(0, journal.reads);
    }

    @Test void changedHolderOrMissingCourierOrNonCodProofStopsBeforeStationWrite() {
        var journal = fresh();
        journal.missingConfirmation = true;
        assertThrows(IllegalStateException.class, journal::submit);
        journal.missingConfirmation = false;
        journal.cod = true;
        assertThrows(IllegalStateException.class, journal::submit);
        assertEquals(0, physicalReads);
        journal.cod = false;
        journal.moved = true;
        assertThrows(IllegalStateException.class, journal::submit);
        assertEquals(1, physicalReads);
        assertEquals(0, journal.writes);
    }

    @Test void lostRightsAndExpiredViewsCannotSubmitEvenWithMatchingScans() {
        var journal = fresh();
        operation = Operation.HANDBACK_READ;
        assertThrows(ScopeChanged.class, journal::submit);
        operation = Operation.HANDBACK_CONFIRM;
        journal.denied = true;
        assertThrows(ScopeChanged.class, journal::submit);
        journal.denied = false;
        lostView = true;
        assertThrows(ScopeChanged.class, journal::submit);
        assertEquals(0, journal.writes);
    }

    @Test void scanIdsUsePostgresUuidOrderingBeforeLockingAndComparing() {
        var journal = fresh();
        var low = UUID.fromString("00000000-0000-4000-8000-000000000001");
        var high = UUID.fromString("80000000-0000-4000-8000-000000000002");
        // This single-parcel journal must reject the extra scan, even in canonical order.
        assertThrows(IllegalStateException.class, () -> journal.confirm(List.of(high, low)));
        assertEquals(List.of(low, high), journal.lockedIds);
        assertEquals(0, journal.writes);
    }

    @Test void recordedTwoParcelSelectionRecoversInEitherOrderWithoutCurrentCustody() {
        var journal = new Journal();
        var other = new Revision(randomUUID(), 1);
        var release = new Release(a, new Revision(original.id(), original.version()), driver, movement, 5);
        var selection = new HandbackRequestReads.Designation(journal.revision, journal.selected.station(),
                shipment, driver, List.of(journal.selected.items().getFirst(),
                        new HandbackRequestReads.Item(release, other, new Revision(randomUUID(), 3))));
        var request = new Request(journal.request.id(), 1, station, shipment, driver, List.of(journal.expected,
                new Expected(new Item(a, 5), movement, other.id(), other.version(), original)));
        var confirmed = new Confirmation(confirmationId, request, driver, journal.confirmation.confirmedAt());
        var low = UUID.fromString("00000000-0000-4000-8000-000000000001");
        var high = UUID.fromString("80000000-0000-4000-8000-000000000002");
        var one = new Scan(low, confirmationId, station, clerk, a, scannedAt, "a".repeat(64));
        var two = new Scan(high, confirmationId, station, clerk, b, scannedAt, persistedDigest);
        var receipt = new Receipt(randomUUID(), key, randomUUID(), clerk, confirmed, observedAt,
                List.of(new Received(low, a, 5, 6), new Received(high, b, 5, 6)));
        journal.row = new Archived(selection, new Committed(selection, true, confirmed), List.of(two, one), receipt);
        assertEquals(receipt, journal.confirm(List.of(high, low)));
        assertEquals(receipt, journal.recover(journal.target, key, low, high));
        assertEquals(0, physicalReads + journal.writes);
    }

    @Test void newReceiptCannotClaimATimeLaterThanItsPostgresTransaction() {
        var journal = fresh();
        observedAt = observedAt.minusNanos(1000);
        assertThrows(IllegalStateException.class, journal::submit);
        assertEquals(1, journal.writes);
    }

    @Test void receiptReadBackMustPreserveLockedScanTimeAndFollowObservation() {
        var journal = fresh();
        var replaced = new Scan(journal.scan.id(), confirmationId, station, clerk, b, scannedAt.plusSeconds(1), persistedDigest);
        journal.row = new Archived(journal.selected, journal.courier, List.of(replaced), journal.receipt);
        assertThrows(IllegalStateException.class, journal::submit);
        assertEquals(1, journal.writes);
        var early = fresh();
        observedAt = observedAt.plusSeconds(1);
        assertThrows(IllegalStateException.class, early::submit);
        assertEquals(1, early.writes);
    }

    @Test void recoversOnlyTheOriginalHandbackWithoutRequiringLiveCourierPossession() {
        var journal = new Journal();
        assertEquals(journal.receipt, journal.retry());
        assertEquals(journal.receipt, journal.retry());
        assertEquals(2, journal.reads);
        assertEquals(0, designationReads);
        assertEquals(0, physicalReads);
        assertEquals(0, locks);
        assertFalse(journal.row.toString().contains(driver.toString()));
    }

    @Test void historicalConfirmationStillRequiresCurrentRightsAndTheExactStation() {
        var journal = new Journal();
        operation = Operation.HANDBACK_READ;
        assertThrows(ScopeChanged.class, journal::retry);
        operation = Operation.HANDBACK_CONFIRM;
        for (var other : List.of(new Target(randomUUID(), 3, clerk, journal.revision, confirmationId),
                new Target(station, 4, clerk, journal.revision, confirmationId),
                new Target(station, 3, randomUUID(), journal.revision, confirmationId)))
            assertThrows(ScopeChanged.class, () -> journal.recover(other, key, journal.scan.id()));
        assertEquals(0, journal.reads);
        journal.revokeAfterRead = true;
        assertThrows(ScopeChanged.class, journal::retry);
        assertEquals(1, journal.reads);
    }

    @Test void changedCommandOrScanSelectionNeverRecoversAnotherReceipt() {
        var j = new Journal();
        assertThrows(IllegalStateException.class, () -> j.recover(j.target, key, j.scan.id(), j.scan.id()));
        assertThrows(IllegalStateException.class, () -> j.recover(j.target, key));
        assertEquals(0, j.reads);
        assertThrows(IllegalStateException.class, () -> j.recover(j.target, randomUUID(), j.scan.id()));
        assertThrows(IllegalStateException.class, () -> j.recover(j.target, key, randomUUID()));
        var replacement = new Revision(j.revision.id(), 2);
        for (var other : List.of(new Target(station, 3, clerk, replacement, confirmationId),
                new Target(station, 3, clerk, j.revision, randomUUID())))
            assertThrows(IllegalStateException.class, () -> j.recover(other, key, j.scan.id()));
        j.row = null;
        assertThrows(IllegalStateException.class, j::retry);
        assertEquals(0, physicalReads);
    }

    @Test void archivedStationAndCourierMustAgreeOnHistoryAttemptAndNonCod() {
        var j = new Journal();
        var scans = List.of(j.scan);
        var replacedHistory = j.designation(initialAttempt, new Revision(history.history().id(), 3));
        var other = j.designation(secondAttempt, history.history());
        var mismatch = new Committed(other, true, j.confirmation);
        for (var invalid : List.of(new Archived(replacedHistory, j.courier, scans, j.receipt),
                new Archived(other, mismatch, scans, j.receipt),
                new Archived(j.selected, new Committed(j.selected, false, j.confirmation), scans, j.receipt),
                new Archived(j.selected, j.courier, scans, null))) {
            j.row = invalid;
            assertThrows(IllegalStateException.class, j::retry);
        }
    }

    @Test void missingOrDeniedDesignationNeverReadsCourierOrPhysicalFacts() {
        for (var reason : DeliveryRestrictionReads.UnavailableReason.values()) {
            designation = row -> new HandbackRequestReads.Unavailable(reason);
            assertEquals(UNAVAILABLE, review());
        }
        designation = row -> row;
        denyDesignation = true;
        assertThrows(ScopeChanged.class, this::review);
        assertEquals(0, locks);
        assertEquals(0, physicalReads);
    }

    @Test void currentStationAndRequestRevisionsMustMatchBeforeLockingCourier() {
        for (var site : List.of(new Revision(randomUUID(), 3), new Revision(station, 4))) {
            designation = row -> {
                var old = row.designation();
                return new HandbackRequestReads.Current(new HandbackRequestReads.Designation(
                        old.request(), site, shipment, driver, old.items()), row.evidence());
            };
            assertEquals(station.equals(site.id()) ? STALE_CONFIRMATION : WRONG_STATION, review());
        }
        designation = row -> {
            var old = row.designation();
            return new HandbackRequestReads.Current(new HandbackRequestReads.Designation(
                    new Revision(old.request().id(), 2), old.station(), shipment, driver, old.items()), row.evidence());
        };
        assertEquals(STALE_CONFIRMATION, review());
        assertEquals(0, locks);
        assertEquals(0, physicalReads);
    }

    @Test void matchingAttemptCannotReplaceTheHistoryConfirmedByTheCourier() {
        live = row -> {
            var old = row.original();
            var item = old.items().getFirst();
            var changed = new HandbackRequestReads.Item(item.release(), item.attempt(),
                    new Revision(item.history().id(), item.history().version() + 1));
            return new Committed(new HandbackRequestReads.Designation(old.request(), old.station(),
                    shipment, driver, List.of(changed)), true, row.confirmed());
        };
        assertEquals(STALE_CONFIRMATION, review());
        assertEquals(0, orders.checks);
        assertEquals(0, physicalReads);
    }

    @Test void lossOfOrdersViewOrAdmissionAfterPhysicalReadInvalidatesTheComparison() {
        lostView = true;
        assertThrows(ScopeChanged.class, this::review);
        lostView = false;
        designationReads = 0;
        expiredAccess = true;
        assertThrows(ScopeChanged.class, this::review);
        assertEquals(2, physicalReads);
    }

    @Test void scansMustFallBetweenCourierConfirmationAndLockedObservation() {
        var confirmedAt = first.plusSeconds(600);
        scannedAt = confirmedAt.minusNanos(1);
        assertEquals(SCAN_MISMATCH, review());
        scannedAt = observedAt.plusNanos(1);
        assertEquals(SCAN_MISMATCH, review());
        scannedAt = null;
        assertEquals(SCAN_MISMATCH, review());
        scannedAt = confirmedAt;
        assertEquals(EXACT_SET, review());
        scannedAt = observedAt;
        assertEquals(EXACT_SET, review());
        observedAt = confirmedAt.minusNanos(1);
        assertEquals(UNAVAILABLE, review());
        observedAt = null;
        assertEquals(UNAVAILABLE, review());
    }

    @Test void readOnlyAndStaleStationCannotEvenLockTheReturnRequest() {
        operation = Operation.HANDBACK_READ;
        assertThrows(ScopeChanged.class, this::review);
        operation = Operation.HANDBACK_CONFIRM;
        stationVersion++;
        assertThrows(ScopeChanged.class, this::review);
        assertEquals(0, locks);
        assertEquals(0, orders.checks);
    }

    @Test void matchingFailureAndAssignmentNeverReplaceTheDesignationOrCourierConfirmation() {
        live = row -> null;
        assertEquals(UNAVAILABLE, review());
        live = row -> new Committed(row.original(), true, null);
        assertEquals(UNAVAILABLE, review());
        live = row -> new Committed(row.original(), true,
                new Confirmation(randomUUID(), row.confirmed().request(), driver, first.plusSeconds(600)));
        assertEquals(STALE_CONFIRMATION, review());
        assertEquals(0, orders.checks);
        assertEquals(0, physicalReads);
    }

    @Test void evenAConsistentReplacementPairCannotAdoptTheOriginalSelection() {
        live = row -> {
            var old = row.confirmed().request();
            var newer = new Request(old.id(), old.version() + 1, station, shipment, driver, old.items());
            return new Committed(row.original(), true,
                    new Confirmation(confirmationId, newer, driver, first.plusSeconds(600)));
        };
        assertEquals(STALE_CONFIRMATION, review());
        assertEquals(0, orders.checks);
        assertEquals(0, physicalReads);
    }

    @Test void losingTheDesignationDuringHolderReadInvalidatesAnOtherwiseExactSet() {
        superseded = true;
        assertThrows(ScopeChanged.class, this::review);
        assertEquals(1, locks);
        assertEquals(1, physicalReads);
    }

    @Test void onlyConfirmedNonCodFailureForTheDesignatedParcelCanReachTheStation() {
        var failure = refusal(original, 1, initialAttempt, first);
        orders.current = failure;
        assertEquals(UNAVAILABLE, check(original, failure, Map.of(), false, false));
        assertEquals(0, physicalReads);
        assertEquals(EXACT_SET, check(original, failure, Map.of(), true, false));
        assertEquals(1, physicalReads);
        assertEquals(2, orders.checks);
    }

    @Test void missingReplacedAndMismatchedEvidenceStopsBeforePhysicalRead() {
        var failure = refusal(original, 1, initialAttempt, first);
        orders.current = failure;
        orders.missing = true;
        assertEquals(UNAVAILABLE, check(original, failure, Map.of(), true, false));
        orders.missing = false;
        orders.current = refusal(original, 1, new Revision(initialAttempt.id(), 2), first);
        assertEquals(UNAVAILABLE, check(original, failure, Map.of(), true, false));
        orders.current = refusal(original, 1, initialAttempt, first.plusSeconds(1));
        assertEquals(UNAVAILABLE, check(original, failure, Map.of(), true, false));
        assertEquals(UNAVAILABLE, check(next, failure, Map.of(), true, false));
        assertEquals(0, physicalReads);
    }

    @Test void unavailableOrExplicitNoFailureNeverAllowsReceivingEvenWithAnOldProof() {
        var failure = refusal(original, 1, initialAttempt, first);
        orders.current = failure;
        orders.resultOverride = new NoFailure(release(original), history, 0);
        assertEquals(UNAVAILABLE, check(original, failure, Map.of(), true, false));
        for (var reason : DeliveryRestrictionReads.UnavailableReason.values()) {
            orders.resultOverride = new FailedDeliveryReads.Unavailable(reason);
            assertEquals(UNAVAILABLE, check(original, failure, Map.of(), true, false));
        }
        assertEquals(0, physicalReads);
    }

    @Test void aPriorApprovalOrFailureAfterTheCourierConfirmationCannotStartAHandback() {
        var approved = retry(key, movement, first.plusSeconds(100)).link().approvalEvidence();
        orders.current = approved;
        // Orders cannot issue Current with a consumed approval. A previously valid
        // designation must also fail if the failure read now returns that approval.
        var invalid = assertThrows(IllegalArgumentException.class,
                () -> check(original, approved, Map.of(), true, false));
        assertEquals("MISMATCHED_HANDBACK_EVIDENCE", invalid.getMessage());
        assertEquals(UNAVAILABLE, check(original, refusal(original, 1, initialAttempt, first), Map.of(), true, false));
        orders.current = refusal(original, 1, initialAttempt, first.plusSeconds(601));
        assertEquals(UNAVAILABLE, check(original, orders.current, Map.of(), true, false));
        assertEquals(0, physicalReads);
    }

    private AttemptEvidence expiredApproval() {
        var approval = new Revision(randomUUID(), 3);
        var decided = new FailedDeliveryReads.Source(new Revision(history.history().id(), 3),
                DeliveryReattemptLink.POLICY, 2);
        expired = new HandbackRequestReads.ExpiredSuccessor(
                new HandbackRequestReads.Item(release(original), initialAttempt, history.history()), approval,
                new HandbackRequestReads.Item(release(next), initialAttempt, decided.history()));
        var decision = new Decision(approval, initialAttempt, Kind.REATTEMPT_APPROVED);
        return new AttemptEvidence(new Failed(release(original), decided, 1, initialAttempt, decision),
                Reason.RECIPIENT_RESCHEDULED, VerifiedContact.verify(RECIPIENT_REQUESTED_RESCHEDULE, NOT_VERIFIED),
                true, first.minusSeconds(86400));
    }

    @Test void expiredApprovalReadsOriginalFailureAndKeepsSuccessorInCustody() {
        orders.current = expiredApproval();
        assertEquals(EXACT_SET, check(next, orders.current, Map.of(), true, false));
        assertEquals(1, physicalReads);
        assertEquals(1, recordedChecks);
    }

    @Test void expiredSuccessorRejectsCourierConfirmationBeforeExpiryEvenWhenReadLater() {
        orders.current = expiredApproval();
        live = row -> new Committed(row.original(), true, new Confirmation(confirmationId,
                row.confirmed().request(), driver, first.minusNanos(1_000)));
        assertEquals(UNAVAILABLE, check(next, orders.current, Map.of(), true, false));
        assertEquals(0, physicalReads);
    }

    @Test void expiredSuccessorPermitsCourierConfirmationAtExpiry() {
        orders.current = expiredApproval();
        live = row -> new Committed(row.original(), true, new Confirmation(confirmationId,
                row.confirmed().request(), driver, first));
        assertEquals(EXACT_SET, check(next, orders.current, Map.of(), true, false));
        assertEquals(1, physicalReads);
    }


    @Test void expiredApprovalNeverSubstitutesTheOriginalAssignmentOrASecondFailure() {
        orders.current = expiredApproval();
        assertEquals(UNAVAILABLE, check(original, orders.current, Map.of(), true, false));
        assertEquals(0, physicalReads);
        assertEquals(DELIVERY_CONFLICT, check(next, orders.current,
                Map.of(b, retry(key, movement, first.plusSeconds(100))), true, false));
    }

    @Test void expiredApprovalNeedsTheSameFailureAndApprovalThroughTheHolderRead() {
        var proof = expiredApproval();
        orders.current = refusal(next, 2, secondAttempt, first);
        assertEquals(UNAVAILABLE, check(next, proof, Map.of(), true, false));
        orders.current = proof;
        orders.missing = true;
        assertEquals(UNAVAILABLE, check(next, proof, Map.of(), true, false));
        assertEquals(0, physicalReads);
        orders.missing = false;
        assertThrows(IllegalStateException.class, () -> check(next, proof, Map.of(), true, true));
    }

    @Test void secondFailureRequiresTheRealLinkAndOriginalTwoSidedRelease() {
        var failure = refusal(next, 2, secondAttempt, first.plusSeconds(300));
        orders.current = failure;
        var assigned = first.plusSeconds(100);
        assertEquals(EXACT_SET, check(next, failure, Map.of(b, retry(key, movement, assigned)), true, false));
        assertEquals(DELIVERY_CONFLICT, check(next, failure, Map.of(), true, false));
        for (var invalid : List.of(retry(randomUUID(), movement, assigned), retry(key, randomUUID(), assigned),
                retry(key, movement, first.plusSeconds(301)))) {
            assertEquals(DELIVERY_CONFLICT, check(next, failure, Map.of(b, invalid), true, false));
        }
        orders.current = refusal(next, 2, initialAttempt, first.plusSeconds(300));
        assertEquals(DELIVERY_CONFLICT, check(next, orders.current, Map.of(b, retry(key, movement, assigned)), true, false));
    }

    @Test void detectsViewLossAndRevocationAcrossThePhysicalCallback() {
        orders.current = refusal(original, 1, initialAttempt, first);
        orders.stale = true;
        assertThrows(IllegalStateException.class, () -> check(original, orders.current, Map.of(), true, false));
        assertEquals(0, physicalReads);
        orders.stale = false;
        assertThrows(IllegalStateException.class, () -> check(original, orders.current, Map.of(), true, true));
        assertEquals(1, physicalReads);
    }
}
