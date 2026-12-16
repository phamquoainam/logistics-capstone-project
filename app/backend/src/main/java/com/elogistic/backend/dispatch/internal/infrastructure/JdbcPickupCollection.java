package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.Exclusive;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Choice;
import com.elogistic.backend.dispatch.internal.application.PickupCollection;
import com.elogistic.backend.dispatch.internal.application.PickupCollection.*;
import com.elogistic.backend.dispatch.internal.application.PickupCommandHistory;
import com.elogistic.backend.dispatch.internal.application.PickupCommandHistory.*;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** CUR-05 under CHANGE. No direct write to custody. A missing owner projection aborts collection. */
public final class JdbcPickupCollection {
    private final JdbcPickupAssignmentHistory history;
    private final JdbcTemplate jdbc;
    private final String environment;

    /** Issuer supplies the server-selected attempt, original BOOK and verified assigned snapshot.
     * Keep private session, Site, task and confirm authorization through commit, including recovery.
     * New work additionally requires current Network, Coverage and non-COD policy through commit. */
    public interface Admission extends PickupRequestReads.Access {
        void requireRecovery(Object resource, String environment, Target target);
        void requireOpen(Object resource, Target target, Snapshot assigned);
    }

    public JdbcPickupCollection(DataSource source, String environment, Supplier<Optional<String>> policy) {
        history = new JdbcPickupAssignmentHistory(source, environment, policy);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        this.environment = environment;
    }

    public Receipt submit(PickupRequestReads orders, Current original, Current assigned, Exclusive lock,
                          Admission admission, UUID key, Target target, Command command) {
        var scope = new Scope(original, assigned, lock, admission, target);
        return scope.ledger.mutate(() -> PickupCollection.submit(orders, scope, scope.resource, key, target, command));
    }

    public Resolution recover(Current original, Current assigned, Exclusive lock, Admission admission,
                              UUID key, Target target) {
        var scope = new Scope(original, assigned, lock, admission, target);
        return PickupCommandHistory.recover(scope, scope.resource, key, target);
    }

    private final class Scope implements PickupCollection.Store {
        private final JdbcPickupAssignmentHistory.Ledger ledger;
        private final ConnectionHolder resource;
        private final Admission admission;
        private final Snapshot selected;
        private final Target target;
        private final UUID shipment;
        private UUID operation;
        private byte[] assignmentDigest;
        private Open reviewed;
        private Entry written;

        Scope(Current original, Current assigned, Exclusive lock, Admission admission, Target target) {
            this.admission = Objects.requireNonNull(admission);
            this.target = Objects.requireNonNull(target);
            ledger = history.open(original, lock);
            selected = assigned.snapshot();
            shipment = selected.booking().shipmentId();
            var booked = original.snapshot();
            resource = (ConnectionHolder) ledger.requireLocked(target.request().id());
            if (!target.request().equals(selected.request()) || !target.station().equals(selected.station())
                    || !selected.booking().equals(booked.booking()) || !selected.parcels().equals(booked.parcels())
                    || !selected.station().id().equals(booked.station().id())
                    || (selected.request().version() == 1 && !selected.equals(booked))) throw unavailable();
        }

        @Override public void requireRecovery(Object physical, Target expected) {
            if (physical != resource || !target.equals(expected)
                    || ledger.requireLocked(target.request().id()) != physical) throw unavailable();
            admission.requireRecovery(physical, environment, expected);
        }

        @Override public void requireCourier(Object physical, Target expected) {
            requireRecovery(physical, expected);
            admission.requireOpen(physical, expected, selected);
        }

        @Override public void requireCurrent(Object physical, Purpose purpose, Ref request, UUID station) {
            if (purpose != Purpose.COLLECTION || !target.request().equals(request)
                    || !target.station().id().equals(station)) throw unavailable();
            requireCourier(physical, target);
            admission.requireCurrent(physical, purpose, request, station);
        }

        @Override public Lookup lockAndRead(Object physical, UUID key, Target expected) {
            requireRecovery(physical, expected);
            if (operation == null) {
                PickupJdbc.lock(jdbc, "dispatch.pickup_attempt_command/v1:" + target.courier() + ":" + key);
                operation = key;
            } else if (!key.equals(operation)) throw unavailable();
            requireRecovery(physical, expected);
            var result = lookup(key);
            if (reviewed != null && result instanceof Entry entry) written = entry;
            return result;
        }

        private Lookup lookup(UUID key) {
            if (!assigned()) return Missing.UNAVAILABLE;
            var rows = jdbc.query("""
                    SELECT action_id,kind,reason,recorded_at,fingerprint,
                           assignment_id,assignment_version,attempt_id,attempt_version,shipment_id
                      FROM dispatch.pickup_attempt WHERE courier_id=? AND operation_key=?
                    """, (r,n) -> new Action(r.getObject(1, UUID.class), r.getString(2), r.getString(3),
                            r.getTimestamp(4).toInstant(), r.getBytes(5), new Ref(r.getObject(6, UUID.class), r.getLong(7)),
                            new Ref(r.getObject(8, UUID.class), r.getLong(9)), r.getObject(10, UUID.class)),
                    target.courier(), key);
            if (rows.isEmpty()) return Missing.VERIFIED_UNUSED;
            if (rows.size() != 1) throw unavailable();
            var row = rows.getFirst();
            if (!row.assignment().equals(target.assignment()) || !row.attempt().equals(target.attempt())
                    || !shipment.equals(row.shipment())) throw new IllegalStateException("PICKUP_IDEMPOTENCY_CONFLICT");
            var started = start();
            if (started == null) throw unavailable();
            var scans = scans(row.id(), row.kind());
            var outcome = outcome(row, scans);
            if (!MessageDigest.isEqual(row.digest(), digest(assignmentDigest, target, key, outcome, scans)))
                throw unavailable();
            return new Entry(new Receipt(key, target, row.time(), outcome), selected, started, scans);
        }

        private boolean assigned() {
            var evidence = ledger.completeHistory(target.request().id());
            if (evidence == null || evidence.assignments() != 1) return false;
            var rows = jdbc.query("""
                    SELECT dispatcher_id,fingerprint FROM dispatch.pickup_assignment
                     WHERE kind='ASSIGN' AND request_id=? AND request_revision=? AND station_id=? AND station_version=?
                       AND assignment_id=? AND assignment_version=? AND courier_id=? AND shipment_id=?
                       AND xmin<>pg_current_xact_id()::xid
                    """, (r,n) -> {
                        var choice = new Choice(r.getObject(1, UUID.class), selected.station().id(), target.courier(), selected);
                        byte[] digest = JdbcPickupAssignments.fingerprint(environment, choice);
                        if (!MessageDigest.isEqual(digest, r.getBytes(2))) throw unavailable();
                        return digest;
                    }, target.request().id(), target.request().version(), target.station().id(), target.station().version(),
                    target.assignment().id(), target.assignment().version(), target.courier(), shipment);
            if (rows.size() != 1) return false;
            assignmentDigest = rows.getFirst();
            return true;
        }

        private Instant start() {
            var first = jdbc.query("""
                    SELECT attempt_id,attempt_version,recorded_at FROM dispatch.pickup_attempt
                     WHERE assignment_id=? AND assignment_version=? AND first_action
                    """, (r,n) -> {
                        if (!target.attempt().equals(new Ref(r.getObject(1, UUID.class), r.getLong(2)))) throw unavailable();
                        return r.getTimestamp(3).toInstant();
                    }, target.assignment().id(), target.assignment().version());
            if (first.size() > 1) throw unavailable();
            return first.isEmpty() ? null : first.getFirst();
        }

        private List<Recorded> scans(UUID action, String kind) {
            // For COLLECT read the immutable links. A later Station movement cannot change the original scan.
            String filter = switch (kind) {
                case "SCAN" -> " AND s.action_id=?";
                case "COLLECT" -> """
                         AND EXISTS (SELECT FROM dispatch.pickup_attempt_item p
                                     WHERE p.proof_id=? AND p.parcel_id=i.parcel_id AND p.scan_id=s.action_id
                                       AND p.label_sha256=i.label_sha256)
                        """;
                case "OPEN", "FAIL" -> "";
                default -> throw unavailable();
            };
            var args = new java.util.ArrayList<Object>(List.of(target.assignment().id(), target.assignment().version(),
                    target.attempt().id(), target.attempt().version(), target.courier(), shipment));
            if (!filter.isEmpty()) args.add(action);
            return jdbc.query("""
                    SELECT s.action_id,s.recorded_at,i.parcel_id,i.label_sha256,s.operation_key,s.fingerprint,
                           s.xmin=pg_current_xact_id()::xid
                      FROM dispatch.pickup_attempt s LEFT JOIN dispatch.pickup_attempt_item i ON i.action_id=s.action_id
                     WHERE s.kind='SCAN' AND s.assignment_id=? AND s.assignment_version=? AND s.attempt_id=?
                       AND s.attempt_version=? AND s.courier_id=? AND s.shipment_id=?
                    """ + filter + " ORDER BY i.parcel_id", (r,n) -> {
                        if ("OPEN".equals(kind) && r.getBoolean(7)) throw unavailable();
                        var item = new Binding(r.getObject(3, UUID.class), shipment);
                        var scan = new Recorded(r.getObject(1, UUID.class), target, item,
                                r.getTimestamp(2).toInstant(), r.getString(4));
                        if (!MessageDigest.isEqual(r.getBytes(6), digest(assignmentDigest, target, r.getObject(5, UUID.class),
                                new Scanned(scan.id(), item), List.of(scan)))) throw unavailable();
                        return scan;
                    }, args.toArray());
        }

        @Override public Open lockOpen(Object physical, Target expected) {
            requireCourier(physical, expected);
            if (operation == null || assignmentDigest == null || reviewed != null) throw unavailable();
            PickupJdbc.lockLoad(jdbc, selected);
            if (!assigned() || !Boolean.FALSE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT FROM dispatch.pickup_attempt WHERE assignment_id=? AND kind<>'SCAN')
                    """, Boolean.class, target.assignment().id()))) throw unavailable();
            requireUnheld();
            var started = start();
            var scans = scans(null, "OPEN");
            if ((started == null) != scans.isEmpty()) throw unavailable();
            var now = jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
            reviewed = new Open(target, selected, started == null ? now : started, now, Possession.VERIFIED_UNHELD, scans);
            return reviewed;
        }

        private void requireUnheld() {
            if (!Boolean.FALSE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT FROM dispatch.pilot_custody WHERE shipment_id=?)",
                    Boolean.class, shipment))) throw unavailable();
        }

        @Override public void append(Object physical, UUID key, Target expected, Command command) {
            requireCourier(physical, expected);
            if (!key.equals(operation) || reviewed == null) throw unavailable();
            UUID id = UUID.randomUUID();
            var scans = reviewed.scans();
            Outcome outcome = switch (command) {
                case Scan scan -> new Scanned(id, scan.expected());
                case Confirm confirm -> new Collected(id, confirm.scanIds());
                case Fail fail -> new Failed(fail.reason());
            };
            String kind = switch (outcome) {
                case Scanned ignored -> "SCAN";
                case Collected ignored -> "COLLECT";
                case Failed ignored -> "FAIL";
            };
            String reason = outcome instanceof Failed failed ? failed.reason().name() : null;
            var evidence = command instanceof Scan scan
                    ? List.of(new Recorded(id, target, scan.expected(), null, PickupCommandHistory.labelHash(scan.barcode())))
                    : scans;
            var digest = digest(assignmentDigest, target, key, outcome, evidence);
            if (jdbc.update("""
                    INSERT INTO dispatch.pickup_attempt
                      (action_id,assignment_id,assignment_version,attempt_id,attempt_version,shipment_id,
                       courier_id,operation_key,fingerprint,kind,received,reason)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                    """, id, target.assignment().id(), target.assignment().version(), target.attempt().id(),
                    target.attempt().version(), shipment, target.courier(), key, digest, kind,
                    outcome instanceof Collected, reason) != 1) throw unavailable();
            if (!(outcome instanceof Failed)) {
                for (var item : evidence) {
                    if (jdbc.update("""
                            INSERT INTO dispatch.pickup_attempt_item
                              (action_id,assignment_id,assignment_version,shipment_id,parcel_id,scan_id,proof_id,label_sha256)
                            VALUES (?,?,?,?,?,?,?,?)
                            """, id, target.assignment().id(), target.assignment().version(), shipment,
                            item.parcel().parcelId(), item.id(), outcome instanceof Collected ? id : null,
                            item.labelSha256()) != 1) throw unavailable();
                }
            }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    // The caller's Identity/Orders views have expired. Their issuers retain private
                    // commit guards. Re-read the exact entry verified during submit under CHANGE.
                    if (readOnly || written == null || !written.equals(lookup(key))) throw unavailable();
                    if (outcome instanceof Collected) requireInitialHolders(written.receipt());
                    else requireUnheld();
                }
            });
        }

        private void requireInitialHolders(Receipt receipt) {
            // Only legacy columns are visible. The owner guard verifies the private proof references.
            var holders = jdbc.query("""
                    SELECT c.parcel_id FROM dispatch.pilot_custody c
                      JOIN dispatch.carrier_site s ON s.code=c.station_code
                     WHERE c.shipment_id=? AND c.actor_id=? AND c.occurred_at=? AND s.id=? AND s.type='STATION'
                       AND c.acceptance_id IS NULL AND c.scan_id IS NULL AND c.current_holder_kind='COURIER'
                       AND c.current_courier_id=c.actor_id AND c.custody_version=1
                    """, (r,n) -> new Binding(r.getObject(1, UUID.class), shipment), shipment, target.courier(),
                    Timestamp.from(receipt.recordedAt()), target.station().id());
            if (holders.size() != selected.parcels().size()
                    || !new java.util.HashSet<>(holders).equals(new java.util.HashSet<>(selected.parcels()))) throw unavailable();
        }
    }

    private record Action(UUID id, String kind, String reason, Instant time, byte[] digest,
                          Ref assignment, Ref attempt, UUID shipment) {}

    private static Outcome outcome(Action row, List<Recorded> scans) {
        return switch (row.kind()) {
            case "SCAN" -> {
                if (scans.size() != 1) throw unavailable();
                yield new Scanned(row.id(), scans.getFirst().parcel());
            }
            case "COLLECT" -> new Collected(row.id(), scans.stream().map(Recorded::id).toList());
            case "FAIL" -> new Failed(Reason.valueOf(row.reason()));
            default -> throw unavailable();
        };
    }

    static byte[] digest(byte[] assignment, Target target, UUID key, Outcome outcome, List<Recorded> scans) {
        // The assignment digest already binds environment, Courier, Site, Booking and every revision and parcel.
        var action = switch (outcome) {
            case Scanned scan -> List.of("SCAN", scan.scanId(), scan.parcel().parcelId(), scan.parcel().shipmentId());
            case Collected proof -> List.of("COLLECT", proof.proofId(), proof.scanIds().stream().sorted().toList());
            case Failed failure -> List.of("FAIL", failure.reason().name());
        };
        var evidence = scans.stream().sorted(java.util.Comparator.comparing(Recorded::id))
                .map(item -> List.of(item.id(), item.parcel().parcelId(), item.parcel().shipmentId(), item.labelSha256()))
                .toList();
        return PickupJdbc.digest(List.of("pickup.attempt.v1", HexFormat.of().formatHex(assignment),
                target.courier(), target.assignment().id(), target.assignment().version(),
                target.attempt().id(), target.attempt().version(), key, action, evidence));
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_COMMAND_UNAVAILABLE");
    }
}
