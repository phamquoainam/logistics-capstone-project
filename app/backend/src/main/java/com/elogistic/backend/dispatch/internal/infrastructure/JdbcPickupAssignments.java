package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupEligibility.Coverage;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands.Replacement;
import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.Exclusive;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.*;
import com.elogistic.backend.dispatch.internal.application.LockedPickupHistory.Evidence;
import com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy;
import com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy.*;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Full immutable assignments. Joins the admitted transaction and never changes Orders or custody. */
public final class JdbcPickupAssignments {
    private final JdbcTemplate jdbc;
    private final String environment;
    private final JdbcPickupAssignmentHistory history;

    /** Issued after authenticating the Dispatcher and locking Network, before taking CHANGE.
     * Keep private IAM, policy, availability and Network checks alive through commit.
     * Receipt access is scoped separately from the availability required for a new assignment. */
    public interface Admission extends PickupRequestReads.Access {
        void requireDispatcher(Object resource, String environment, Choice choice);
        /** Verified, current non-COD Pickup and policy. Missing or out-of-scope sources must deny. */
        boolean verifiedNonCodPickup(Object resource, Choice choice);
        Coverage currentCoverage(Object resource, Choice choice);
        Availability currentCourier(Object resource, Choice choice);
        SiteDetail currentStation(Object resource, Choice choice);
    }

    public JdbcPickupAssignments(DataSource source, String environment, Supplier<Optional<String>> policy) {
        this.history = new JdbcPickupAssignmentHistory(source, environment, policy);
        this.environment = environment;
        this.jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    public Receipt submit(PickupRequestReads orders, PickupRequestReads.Current original, Exclusive lock,
                          Admission admission, UUID key, Choice choice) {
        var scope = new Scope(original, lock, admission, choice);
        return scope.ledger.mutate(() -> FirstPickupAssignment.submit(orders, scope, scope.resource, key, choice));
    }

    /** Read only. Missing does not trigger submission. */
    public Lookup recover(PickupRequestReads.Current original, Exclusive lock, Admission admission,
                          UUID key, Choice choice) {
        var scope = new Scope(original, lock, admission, choice);
        return FirstPickupAssignment.recover(scope, scope.resource, key, choice);
    }

    private final class Scope implements Store {
        private final JdbcPickupAssignmentHistory.Ledger ledger;
        private final Object resource;
        private final Admission admission;
        private final Choice choice;
        private final Snapshot selected;
        private final byte[] fingerprint;
        private UUID commandKey;

        private Scope(PickupRequestReads.Current first, Exclusive lock, Admission admission, Choice choice) {
            this.admission = Objects.requireNonNull(admission);
            this.choice = Objects.requireNonNull(choice);
            selected = choice.selected();
            ledger = history.open(first, lock);
            resource = ledger.requireLocked(selected.request().id());
            var booked = first.snapshot();
            if (!selected.booking().equals(booked.booking()) || !selected.parcels().equals(booked.parcels())
                    || !choice.station().equals(booked.station().id())
                    || (selected.request().version() == 1 && !selected.equals(booked))) throw unavailable();
            fingerprint = fingerprint(environment, choice);
        }

        @Override public void requireDispatcher(Object physical, Choice target) {
            if (physical != resource || !choice.equals(target)
                    || ledger.requireLocked(selected.request().id()) != physical) throw unavailable();
            admission.requireDispatcher(physical, environment, target);
        }

        @Override public void requireCurrent(Object physical, PickupRequestReads.Purpose purpose,
                                             Ref request, UUID stationId) {
            if (purpose != PickupRequestReads.Purpose.ASSIGNMENT || !selected.request().equals(request)
                    || !choice.station().equals(stationId)) throw unavailable();
            requireDispatcher(physical, choice);
            admission.requireCurrent(physical, purpose, request, stationId);
        }

        @Override public Evidence completeHistory(UUID requestId) {
            return ledger.completeHistory(requestId);
        }

        @Override public Lookup lockAndRead(Object physical, UUID key, Choice target) {
            requireDispatcher(physical, target);
            if (commandKey == null) {
                // Same namespace as the unique constraint, even across Sites and requests.
                PickupJdbc.lock(jdbc, "dispatch.pickup_assignment_command/v1:" + target.dispatcher() + ":" + key);
                commandKey = key;
            } else if (!commandKey.equals(key)) throw unavailable();
            requireDispatcher(physical, target);
            return lookup();
        }

        private Lookup lookup() {
            var evidence = ledger.completeHistory(selected.request().id());
            if (evidence == null) return Missing.UNAVAILABLE;
            var rows = jdbc.query("""
                    SELECT assignment_id,assignment_version,recorded_at,request_id,request_revision,
                           station_id,station_version,shipment_id,courier_id,fingerprint,kind,
                           (SELECT count(*) FROM dispatch.pickup_assignment_item i WHERE i.entry_id=a.entry_id)
                    FROM dispatch.pickup_assignment a
                    WHERE dispatcher_id=? AND operation_key=?
                    """, (r,n) -> {
                        if (!(choice.revoking() ? "REVOKE" : "ASSIGN").equals(r.getString(11)))
                            throw new IllegalStateException("PICKUP_IDEMPOTENCY_CONFLICT");
                        return new Saved(new Ref(r.getObject(1, UUID.class), r.getLong(2)),
                            r.getTimestamp(3).toInstant(), new Ref(r.getObject(4, UUID.class), r.getLong(5)),
                            new Ref(r.getObject(6, UUID.class), r.getLong(7)), r.getObject(8, UUID.class),
                            r.getObject(9, UUID.class), r.getBytes(10), r.getLong(12));
                    }, choice.dispatcher(), commandKey);
            if (rows.isEmpty()) return Missing.VERIFIED_UNUSED;
            if (rows.size() != 1) throw unavailable();
            var row = rows.getFirst();
            if (!MessageDigest.isEqual(row.digest(), fingerprint))
                throw new IllegalStateException("PICKUP_IDEMPOTENCY_CONFLICT");
            // The current chain may have restarted after a revocation. Verify the original immutable receipt.
            if (row.assignment().version() != choice.version() || row.parcels() != selected.parcels().size()
                    || !Objects.equals(choice.replacement(), replacement(jdbc, row.assignment(), choice.revoking()))
                    || !selected.request().equals(row.request())
                    || !selected.station().equals(row.station()) || !selected.booking().shipmentId().equals(row.shipment())
                    || !choice.courier().equals(row.courier())) throw unavailable();
            return new Receipt(commandKey, choice, row.assignment(), row.observed());
        }

        @Override public PickupAssignmentPolicy.Current current(Choice target) {
            if (target.replacement() != null) throw unavailable();
            return evaluate(target, null);
        }

        @Override public PickupAssignmentPolicy.Current currentForReplacement(Choice target) {
            requireDispatcher(resource, target);
            var prior = target.replacement().previous();
            var courier = predecessor(jdbc, environment, selected, prior);
            if (courier.equals(target.courier())) throw new IllegalStateException("PICKUP_ALREADY_ASSIGNED");
            return evaluate(target, courier);
        }

        private PickupAssignmentPolicy.Current evaluate(Choice target, UUID previous) {
            requireDispatcher(resource, target);
            var state = ledger.completeHistory(selected.request().id());
            if (state == null || state.assignments() != target.version() - 1) throw unavailable();
            boolean eligible = admission.verifiedNonCodPickup(resource, target);
            if (!eligible) throw unavailable();
            // The Coverage issuer locks the booked merchant slot before the Courier schedule.
            // Taking parcel locks first can invert the order used by Booking and rescheduling.
            var coverage = admission.currentCoverage(resource, target);
            if (PickupAssignmentPolicy.coverage(selected, coverage) != PickupAssignmentPolicy.Result.ELIGIBLE)
                throw unavailable();
            if (previous != null) JdbcPickupCourierSchedule.lockTransfer(jdbc, previous, target.courier());
            var courier = admission.currentCourier(resource, target);
            PickupJdbc.lockLoad(jdbc, selected);
            requireUnheld();
            requireDispatcher(resource, target);
            return new PickupAssignmentPolicy.Current(environment, eligible,
                    previous == null ? RequestState.OPEN : RequestState.ASSIGNED,
                    previous == null ? AssignmentState.NONE : AssignmentState.ACTIVE,
                    selected, coverage, courier, jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant());
        }

        private void requireUnheld() {
            if (!Boolean.FALSE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT FROM dispatch.pilot_custody WHERE shipment_id=?)",
                    Boolean.class, selected.booking().shipmentId()))) throw unavailable();
        }

        @Override public SiteDetail station() {
            requireDispatcher(resource, choice);
            return admission.currentStation(resource, choice);
        }

        @Override public void revoke(UUID key, Choice target) {
            requireDispatcher(resource, target);
            if (!target.revoking() || !"TEST".equals(environment) || !key.equals(commandKey)) throw unavailable();
            var prior = target.replacement().previous();
            if (!predecessor(jdbc, environment, selected, prior).equals(target.courier()))
                throw new PickupAssignmentCommands.Rejected(PickupAssignmentCommands.Code.PRECONDITION_STALE);
            if (!Boolean.FALSE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT FROM dispatch.pickup_attempt WHERE shipment_id=?)
                        OR EXISTS (SELECT FROM dispatch.pickup_assignment WHERE recovery_assignment=?)
                    """, Boolean.class, selected.booking().shipmentId(), prior.id())))
                throw new PickupAssignmentCommands.Rejected(PickupAssignmentCommands.Code.STATE_CONFLICT);
            // Keep the customer's slot and the Courier's existing load locked, without requesting a new shift.
            if (!admission.verifiedNonCodPickup(resource, target)
                    || PickupAssignmentPolicy.coverage(selected, admission.currentCoverage(resource, target))
                        != PickupAssignmentPolicy.Result.ELIGIBLE) throw unavailable();
            JdbcPickupCourierSchedule.lockCourier(jdbc, target.courier());
            PickupJdbc.lockLoad(jdbc, selected);
            requireUnheld();
            if (!jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant().isBefore(selected.slot().end()))
                throw new IllegalStateException("PICKUP_SLOT_EXPIRED");
            requireDispatcher(resource, target);
            var entry = UUID.randomUUID();
            if (jdbc.update("""
                    INSERT INTO dispatch.pickup_assignment
                        (entry_id,kind,request_id,request_revision,shipment_id,station_id,station_version,
                         assignment_id,assignment_version,dispatcher_id,courier_id,operation_key,fingerprint,
                         previous_assignment_id,reassignment_reason)
                    VALUES (?,'REVOKE',?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, entry, selected.request().id(), selected.request().version(), selected.booking().shipmentId(),
                    selected.station().id(), selected.station().version(), prior.id(), target.version(), target.dispatcher(),
                    target.courier(), key, fingerprint, prior.id(), target.replacement().reason()) != 1) throw unavailable();
            ledger.insertItems(entry, selected);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly || !(lookup() instanceof Receipt saved) || !prior.id().equals(saved.assignment().id())
                            || ledger.completeHistory(selected.request().id()).assignments() != 0) throw unavailable();
                    requireUnheld();
                }
            });
        }

        @Override public void insert(UUID key, Choice target) {
            requireDispatcher(resource, target);
            if (!key.equals(commandKey)) throw unavailable();
            UUID id = UUID.randomUUID();
            var change = choice.replacement();
            if (change != null) {
                if (jdbc.update("""
                        INSERT INTO dispatch.pickup_assignment
                            (entry_id,kind,request_id,request_revision,shipment_id,station_id,station_version,
                             assignment_id,assignment_version,dispatcher_id,courier_id,operation_key,fingerprint,
                             previous_assignment_id,reassignment_reason)
                        VALUES (?,'ASSIGN',?,?,?,?,?,?,?,?,?,?,?,?,?)
                        """, id, selected.request().id(), selected.request().version(), selected.booking().shipmentId(),
                        selected.station().id(), selected.station().version(), id, choice.version(), choice.dispatcher(),
                        choice.courier(), key, fingerprint, change.previous().id(), change.reason()) != 1) throw unavailable();
            } else if (jdbc.update("""
                    INSERT INTO dispatch.pickup_assignment
                        (entry_id,kind,request_id,request_revision,shipment_id,station_id,station_version,
                         assignment_id,assignment_version,dispatcher_id,courier_id,operation_key,fingerprint)
                    VALUES (?,'ASSIGN',?,?,?,?,?,?,1,?,?,?,?)
                    """, id, selected.request().id(), selected.request().version(), selected.booking().shipmentId(),
                    selected.station().id(), selected.station().version(), id, choice.dispatcher(), choice.courier(),
                    key, fingerprint) != 1) throw unavailable();
            ledger.insertItems(id, selected);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    // Retain private source checks without reusing the public Orders callback.
                    if (readOnly || !(lookup() instanceof Receipt saved) || !id.equals(saved.assignment().id()))
                        throw unavailable();
                    requireUnheld();
                }
            });
        }
    }

    private record Saved(Ref assignment, java.time.Instant observed, Ref request, Ref station,
                         UUID shipment, UUID courier, byte[] digest, long parcels) {}
    private record Predecessor(UUID dispatcher, UUID courier, byte[] digest) {}

    static UUID predecessor(JdbcTemplate jdbc, String environment, Snapshot selected, Ref prior) {
        var rows = jdbc.query("""
                SELECT dispatcher_id,courier_id,fingerprint FROM dispatch.pickup_assignment a
                 WHERE kind='ASSIGN' AND request_id=? AND request_revision=? AND station_id=? AND station_version=?
                   AND assignment_id=? AND assignment_version=? AND shipment_id=? AND xmin<>pg_current_xact_id()::xid
                   AND NOT EXISTS (SELECT FROM dispatch.pickup_attempt WHERE assignment_id=a.assignment_id)
                   AND NOT EXISTS (SELECT FROM dispatch.pilot_custody WHERE shipment_id=a.shipment_id)
                   AND NOT EXISTS (SELECT FROM dispatch.pickup_assignment WHERE previous_assignment_id=a.assignment_id)
                """, (r,n) -> new Predecessor(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getBytes(3)),
                selected.request().id(), selected.request().version(), selected.station().id(), selected.station().version(),
                prior.id(), prior.version(), selected.booking().shipmentId());
        if (rows.size() != 1) throw new PickupAssignmentCommands.Rejected(
                PickupAssignmentCommands.Code.PRECONDITION_STALE);
        var previous = rows.getFirst();
        var original = new Choice(previous.dispatcher(), selected.station().id(), previous.courier(), selected,
                replacement(jdbc, prior));
        if (!MessageDigest.isEqual(previous.digest(), fingerprint(environment, original))) throw unavailable();
        return previous.courier();
    }

    static Replacement replacement(JdbcTemplate jdbc, Ref assignment) {
        return replacement(jdbc, assignment, false);
    }

    private static Replacement replacement(JdbcTemplate jdbc, Ref assignment, boolean revoke) {
        if (assignment.version() == 1) return null; // Keep V89 reads independent of the forward migration.
        var rows = jdbc.query("""
                SELECT previous_assignment_id,reassignment_reason FROM dispatch.pickup_assignment
                 WHERE kind=? AND assignment_id=? AND assignment_version=?
                """, (r,n) -> new Replacement(new Ref(r.getObject(1, UUID.class), assignment.version() - 1),
                        r.getString(2), revoke), revoke ? "REVOKE" : "ASSIGN", assignment.id(), assignment.version());
        if (rows.size() != 1) throw unavailable();
        return rows.getFirst();
    }

    static byte[] fingerprint(String environment, Choice choice) {
        var s = choice.selected();
        var b = s.booking();
        var t = s.slot();
        // Stable ordered fields. No timestamps from the client or the retry, no customer details.
        var values = List.of("pickup.assign.v1", environment, choice.dispatcher(), choice.station(), choice.courier(),
                s.request().id(), s.request().version(), b.preparation().id(), b.preparation().version(), b.quoteId(),
                b.shipmentId(), s.coverage().id(), s.coverage().version(), s.station().version(), t.ref().id(),
                t.ref().version(), t.start().toString(), t.end().toString(), t.zone().getId(),
                s.parcels().stream().map(p -> p.parcelId().toString()).toList());
        var base = PickupJdbc.digest(values);
        var change = choice.replacement();
        return change == null ? base : PickupJdbc.digest(List.of(change.revoke() ? "pickup.revoke.v1" : "pickup.reassign.v1",
                java.util.HexFormat.of().formatHex(base), change.previous().id(), change.previous().version(), change.reason()));
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_ASSIGNMENT_UNAVAILABLE");
    }
}
