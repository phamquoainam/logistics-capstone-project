package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierPickupCommands.*;
import com.elogistic.backend.dispatch.internal.application.PickupCollection.*;
import com.elogistic.backend.dispatch.internal.application.PickupCommandHistory.*;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupCollection.digest;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class JdbcPickupCollectionTests {
    private final UUID key = randomUUID(), shipment = randomUUID();
    private final byte[] assignment = PickupJdbc.digest(List.of(randomUUID()));
    private final Target target = new Target(randomUUID(), ref(), ref(), ref(), ref());
    private final Recorded a = scan("a"), b = scan("b");
    private final List<Recorded> scans = List.of(a, b);
    private final Collected proof = new Collected(randomUUID(), List.of(a.id(), b.id()));

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private static Ref next(Ref ref) { return new Ref(ref.id(), ref.version() + 1); }
    private Recorded scan(String digit) {
        return new Recorded(randomUUID(), target, new Binding(randomUUID(), shipment), Instant.EPOCH, digit.repeat(64));
    }

    @Test void publicReceiptOmitsAttemptProofLabelsAndPrivateScanSet() {
        var ref = target.assignment();
        assertEquals(new CommandReceipt(key, ref.id(), ref.version(), Kind.COLLECT, Instant.EPOCH, null, null, null),
                JdbcPickupStationCommands.project(new Receipt(key, target, Instant.EPOCH, proof)));
        assertEquals(new CommandReceipt(key, ref.id(), ref.version(), Kind.SCAN, Instant.EPOCH,
                        a.id(), a.parcel().parcelId(), null),
                JdbcPickupStationCommands.project(new Receipt(key, target, Instant.EPOCH, new Scanned(a.id(), a.parcel()))));
        assertEquals(new CommandReceipt(key, ref.id(), ref.version(), Kind.FAIL, Instant.EPOCH,
                        null, null, Reason.INACCESSIBLE),
                JdbcPickupStationCommands.project(new Receipt(key, target, Instant.EPOCH, new Failed(Reason.INACCESSIBLE))));
    }

    @Test void onlySubmissionMayIssueTheFirstAttemptAndRecoveryReusesItsExactVersion() {
        assertTrue(JdbcPickupCollection.selectAttempt(List.of(), false).isEmpty());
        var first = JdbcPickupCollection.selectAttempt(List.of(), true).orElseThrow();
        assertEquals(1, first.version());
        assertNotEquals(new UUID(0, 0), first.id());
        var stored = new Ref(first.id(), 3);
        var rows = List.of(new JdbcPickupCollection.Attempt(stored, 1, true));
        for (boolean submit : List.of(true, false))
            assertEquals(stored, JdbcPickupCollection.selectAttempt(rows, submit).orElseThrow());
    }

    @Test void inconsistentOrUncommittedAttemptHistoryCannotBecomeANewAttempt() {
        var valid = new JdbcPickupCollection.Attempt(ref(), 1, true);
        for (var rows : List.of(List.of(valid, new JdbcPickupCollection.Attempt(ref(), 1, true)),
                List.of(new JdbcPickupCollection.Attempt(ref(), 0, true)),
                List.of(new JdbcPickupCollection.Attempt(ref(), 2, true)),
                List.of(new JdbcPickupCollection.Attempt(null, 1, true)),
                List.of(new JdbcPickupCollection.Attempt(ref(), 1, false)))) {
            for (boolean submit : List.of(true, false))
                assertThrows(IllegalStateException.class, () -> JdbcPickupCollection.selectAttempt(rows, submit));
        }
    }

    @Test void proofBindsEachLabelToItsOwnParcelAndIgnoresOnlyOrdering() {
        byte[] saved = digest(assignment, target, key, proof, scans);
        assertEquals(32, saved.length);
        assertArrayEquals(saved, digest(assignment, target, key,
                new Collected(proof.proofId(), proof.scanIds().reversed()), scans.reversed()));
        for (var changed : List.of(List.of(a), List.of(a, a),
                List.of(a, new Recorded(b.id(), target, a.parcel(), b.observedAt(), b.labelSha256())),
                List.of(a, new Recorded(b.id(), target, b.parcel(), b.observedAt(), a.labelSha256()))))
            assertFalse(Arrays.equals(saved, digest(assignment, target, key, proof, changed)));
        for (var outcome : List.of(new Collected(randomUUID(), proof.scanIds()),
                new Collected(proof.proofId(), List.of(a.id())), new Scanned(a.id(), a.parcel()),
                new Failed(Reason.HANDOVER_REFUSED)))
            assertFalse(Arrays.equals(saved, digest(assignment, target, key, outcome, scans)));
    }

    @Test void failureBindsOriginalReasonCourierAttemptAndAssignmentWithoutSuccessEvidence() {
        var failure = new Failed(Reason.INACCESSIBLE);
        byte[] saved = digest(assignment, target, key, failure, List.of());
        assertFalse(Arrays.equals(saved, digest(new byte[32], target, key, failure, List.of())));
        assertFalse(Arrays.equals(saved, digest(assignment, target, randomUUID(), failure, List.of())));
        for (var reason : Reason.values())
            assertEquals(reason == failure.reason(), Arrays.equals(saved,
                    digest(assignment, target, key, new Failed(reason), List.of())));
        for (var changed : List.of(
                new Target(randomUUID(), target.station(), target.request(), target.assignment(), target.attempt()),
                new Target(target.courier(), target.station(), target.request(), next(target.assignment()), target.attempt()),
                new Target(target.courier(), target.station(), target.request(), target.assignment(), next(target.attempt()))))
            assertFalse(Arrays.equals(saved, digest(assignment, changed, key, failure, List.of())));
    }
}
