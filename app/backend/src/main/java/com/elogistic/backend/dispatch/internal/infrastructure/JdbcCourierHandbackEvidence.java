package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.KeyState;
import com.elogistic.backend.dispatch.internal.domain.StationHandback;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.AttemptEvidence;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.HandbackRequestReads.Item;
import com.elogistic.backend.orders.api.HandbackRequestReads.ExpiredSuccessor;
import tools.jackson.databind.node.ObjectNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** BC-077 persistence half only. The owner still verifies Orders and physical possession
 * inside the live Courier callback. No HTTP binding, Spring registration or automatic retry. */
public final class JdbcCourierHandbackEvidence {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;

    public JdbcCourierHandbackEvidence(DataSource source, BooleanSupplier enabled) {
        this.source = Objects.requireNonNull(source);
        this.enabled = Objects.requireNonNull(enabled);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    /** Independent V95 scalars for the consumer's StoredConfirmation.bind. No client-provided values. */
    public record Stored(UUID id, Revision request, UUID shipmentId, UUID courierId, Revision station,
                         int itemCount, String environment, UUID operationKey, Instant confirmedAt) {
        @Override public String toString() { return "StoredHandback[redacted]"; }
    }

    public record ReceiptSnapshot(Stored row, boolean verifiedHandbackTerms) {
        @Override public String toString() { return "ReceiptSnapshot[redacted]"; }
    }

    /** Values are available only while the callback owns the locks. */
    public interface Locked {
        KeyState state();
        Instant observedAt();
        Stored stored();
        /** Orders ReceiptAccess method reference for a historical read in this callback only. */
        void requireRecorded(Object resource, UUID operationKey, Designation expected);
        default ReceiptSnapshot confirmation(Object resource, UUID operationKey, Designation expected) {
            requireRecorded(resource, operationKey, expected);
            return new ReceiptSnapshot(stored(), original().verifiedHandbackTerms());
        }
        /** New confirmation only. Prove the entire original Release privately, even for a one-item successor. */
        void requireOriginalRelease(Object resource, DeliveryReattemptLink link, AttemptEvidence second);
        default void requireExpiredRelease(Object resource, DeliveryReattemptLink link, ExpiredSuccessor expired) {
            throw unavailable();
        }
        Committed original();
        UUID record(StationHandback.Request checked, Instant observedAt);
    }

    /** A fresh public lookup must never observe this transaction's provisional receipt.
     * The writer verifies its own snapshot through its original Locked object only.
     * Spring suspends and discards synchronizations with the transaction. */
    private static final class PendingWrite implements TransactionSynchronization {}

    static void requireSeparateTransaction() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.getSynchronizations().stream().anyMatch(PendingWrite.class::isInstance))
            throw unavailable();
    }

    static void beginWrite() {
        requireSeparateTransaction();
        TransactionSynchronizationManager.registerSynchronization(new PendingWrite());
    }

    /** BC077-COURIER-PENDING-1. Only filter revisions from Orders under the same
     * Courier admission. A true result does not replace the assignment and holder checks. */
    public boolean pending(DeliveryAssignments.CourierAccess actor, UUID stationId, Revision request) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            requireSeparateTransaction();
            if (actor == null || stationId == null || request == null || request.version() != 1) throw unavailable();
            actor.requireCurrent(holder);
            var tx = new Binding(holder, holder.getConnection(), Thread.currentThread(), actor.accountId(),
                    actor.sessionId(), actor.securityVersion(), actor.requestId());
            var selection = JSON.writeValueAsString(Map.of("request", request.id(), "requestVersion", request.version()));
            boolean result = readPending(tx, stationId, selection);
            actor.requireCurrent(holder);
            if (!tx.actor().equals(actor.accountId()) || !tx.session().equals(actor.sessionId())
                    || tx.securityVersion() != actor.securityVersion() || !tx.request().equals(actor.requestId()))
                throw unavailable();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    requireSeparateTransaction();
                    if (readOnly || result != readPending(tx, stationId, selection)) throw unavailable();
                }
            });
            return result;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private boolean readPending(Binding tx, UUID site, String selection) {
        verify(tx);
        var raw = jdbc.queryForObject("""
                SELECT dispatch.station_handback_read(?,?,?,'TEST',?,'COURIER_PENDING',?::jsonb)::text
                """, String.class, tx.actor(), tx.session(), tx.securityVersion(), site, selection);
        verify(tx);
        if ("true".equals(raw)) return true;
        if ("false".equals(raw)) return false;
        throw unavailable();
    }

    public <T> T withKey(DeliveryAssignments.CourierAccess actor, UUID key, Designation original,
                         boolean confirmed, Function<Locked, T> work) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            requireSeparateTransaction();
            if (!confirmed || actor == null || key == null || original == null || work == null) throw unavailable();
            actor.requireCurrent(holder);
            if (!original.courierId().equals(actor.accountId())) throw unavailable();
            var tx = new Binding(holder, holder.getConnection(), Thread.currentThread(), actor.accountId(),
                    actor.sessionId(), actor.securityVersion(), actor.requestId());
            var pending = new Pending(tx, actor, key, original);
            try {
                pending.open();
                var result = work.apply(pending);
                pending.current();
                var expected = pending.snapshot;
                var selection = pending.selection;
                var site = original.station().id();
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) {
                        if (readOnly || !expected.equals(read(tx, site, selection))) throw unavailable();
                    }
                });
                return result;
            } finally { pending.live = false; }
        } catch (RuntimeException | Error failed) {
            holder.setRollbackOnly();
            throw failed;
        }
    }

    private record Binding(ConnectionHolder holder, Connection connection, Thread thread, UUID actor,
                           UUID session, long securityVersion, UUID request) {
        @Override public String toString() { return "CourierHandbackBinding[redacted]"; }
    }

    private void verify(Binding tx) {
        try {
            if (!enabled.getAsBoolean() || tx.thread() != Thread.currentThread() || tx.holder().isRollbackOnly()
                    || TransactionSynchronizationManager.getResource(source) != tx.holder()
                    || !TransactionSynchronizationManager.isSynchronizationActive()
                    || !TransactionSynchronizationManager.isActualTransactionActive()
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || tx.connection() != tx.holder().getConnection() || tx.connection().getAutoCommit()
                    || tx.connection().isReadOnly()
                    || tx.connection().getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (SQLException failure) { throw unavailable(); }
    }

    private JsonNode read(Binding tx, UUID site, String selection) {
        verify(tx);
        var raw = jdbc.queryForObject("""
                SELECT dispatch.station_handback_read(?,?,?,'TEST',?,'COURIER_RECEIPT',?::jsonb)::text
                """, String.class, tx.actor(), tx.session(), tx.securityVersion(), site, selection);
        verify(tx);
        if (raw == null) throw unavailable();
        return JSON.readTree(raw);
    }

    private final class Pending implements Locked {
        private final Binding tx;
        private final DeliveryAssignments.CourierAccess actor;
        private final Designation original;
        private final UUID key;
        private final String command;
        private final String selection;
        private JsonNode snapshot;
        private Stored saved;
        private Instant observed;
        private boolean live = true;

        Pending(Binding tx, DeliveryAssignments.CourierAccess actor, UUID key, Designation original) {
            this.tx = tx;
            this.actor = actor;
            this.key = key;
            this.original = original;
            var envelope = payload(original);
            command = JSON.writeValueAsString(envelope);
            selection = JSON.writeValueAsString(Map.of("key", key, "command", envelope, "stored", true));
        }

        void current() {
            if (!live) throw unavailable();
            verify(tx);
            actor.requireCurrent(tx.holder());
            if (!tx.actor().equals(actor.accountId()) || !tx.session().equals(actor.sessionId())
                    || tx.securityVersion() != actor.securityVersion() || !tx.request().equals(actor.requestId()))
                throw unavailable();
        }

        void open() {
            current();
            snapshot = read(tx, original.station().id(), selection);
            current();
            if (snapshot.isObject() && snapshot.propertyNames().equals(Set.of("state", "observedAt"))
                    && "VERIFIED_UNUSED".equals(snapshot.get("state").asString())) {
                observed = Instant.parse(snapshot.get("observedAt").asString());
            } else {
                saved = decode(original, key, snapshot);
                observed = saved.confirmedAt();
            }
        }

        public KeyState state() { current(); return saved == null ? KeyState.VERIFIED_UNUSED : KeyState.RECORDED; }
        public Instant observedAt() { current(); return observed; }

        public void requireOriginalRelease(Object resource, DeliveryReattemptLink link, AttemptEvidence second) {
            current();
            try {
                if (resource != tx.holder() || saved != null || link == null || second == null) throw unavailable();
                var prior = link.approvalEvidence();
                var first = prior.failure();
                var release = first.release();
                var failure = second.failure();
                var effective = failure.release();
                var assigned = effective.assignment();
                var active = new ActiveAssignment(assigned.id(), original.courierId(),
                        original.station().id(), assigned.version());
                if (!(first.disposition() instanceof FailedDeliveryReads.Decision approval)
                        || !approval.attempt().equals(first.attempt())
                        || first.source().history().version() != approval.reference().version()
                        || !first.source().history().id().equals(failure.source().history().id())
                        || !failure.source().policy().equals(DeliveryReattemptLink.POLICY)
                        || failure.source().maxAttempts() != DeliveryReattemptLink.MAX_ATTEMPTS
                        || failure.confirmedAttempts() != 2 || !(failure.disposition() instanceof FailedDeliveryReads.NoDecision)
                        || first.attempt().version() != 1 || first.attempt().id().equals(failure.attempt().id())
                        || !active.equals(link.next()) || !original.courierId().equals(effective.courierId())
                        || !release.binding().equals(effective.binding()) || !release.movementId().equals(effective.movementId())
                        || release.custodyVersion() != effective.custodyVersion()
                        || !original.items().contains(new Item(effective, failure.attempt(), failure.source().history()))
                        || link.assignedAt().isAfter(second.failedAt()) || second.failedAt().isAfter(observed)
                        || prior.failedAt().getNano() % 1000 != 0 || second.failedAt().getNano() % 1000 != 0
                        || link.assignedAt().getNano() % 1000 != 0) throw unavailable();
                var facts = releaseFacts(link, approval);
                facts.put("secondReason", second.reason().name());
                facts.put("secondAt", second.failedAt().toString());
                verifyOriginal(facts);
            } catch (RuntimeException | Error failure) {
                tx.holder().setRollbackOnly();
                throw failure;
            }
        }

        @Override public void requireExpiredRelease(Object resource, DeliveryReattemptLink link, ExpiredSuccessor expired) {
            current();
            try {
                if (resource != tx.holder() || saved != null) throw unavailable();
                verifyOriginal(expiredReleaseFacts(original, link, expired, observed));
            } catch (RuntimeException | Error failure) {
                tx.holder().setRollbackOnly();
                throw failure;
            }
        }

        private void verifyOriginal(ObjectNode facts) {
            var query = JSON.writeValueAsString(Map.of("key", key, "command", payload(original),
                    "stored", true, "originalRelease", facts));
            var site = original.station().id();
            if (!snapshot.equals(read(tx, site, query))) throw unavailable();
            current();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly || !snapshot.equals(read(tx, site, query))) throw unavailable();
                }
            });
        }

        public void requireRecorded(Object resource, UUID operationKey, Designation expected) {
            current();
            if (resource != tx.holder() || !key.equals(operationKey) || !original.equals(expected)
                    || !stored().operationKey().equals(operationKey)) throw unavailable();
        }

        @Override public ReceiptSnapshot confirmation(Object resource, UUID operationKey, Designation expected) {
            // requireRecorded re-reads the complete COURIER_RECEIPT snapshot and checks the owner.
            // Use the row and mode from that same read. Repeat on every check, including after Orders.
            requireRecorded(resource, operationKey, expected);
            return new ReceiptSnapshot(saved, verifiedTerms(snapshot));
        }

        public Committed original() {
            var row = stored();
            return new Committed(original, verifiedTerms(snapshot), new StationHandback.Confirmation(
                    row.id(), request(original), row.courierId(), row.confirmedAt()));
        }

        public Stored stored() {
            current();
            if (saved == null || !snapshot.equals(read(tx, original.station().id(), selection))) throw unavailable();
            current();
            return saved;
        }

        public UUID record(StationHandback.Request checked, Instant observedAt) {
            current();
            try {
                if (saved != null || !observed.equals(observedAt) || !request(original).equals(checked)) throw unavailable();
                beginWrite();
                var raw = jdbc.queryForObject("""
                        SELECT dispatch.station_handback_command(?,?,?,?,'TEST',?,?,
                            'HANDBACK_COURIER_CONFIRM',?::jsonb)::text
                        """, String.class, tx.actor(), tx.session(), tx.securityVersion(), tx.request(),
                        original.station().id(), key, command);
                current();
                if (raw == null) throw unavailable();
                var written = JSON.readTree(raw);
                snapshot = read(tx, original.station().id(), selection);
                saved = decode(original, key, snapshot);
                if (!written.isObject() || !written.propertyNames().equals(Set.of("entry", "replayed"))
                        || !written.get("replayed").isBoolean() || written.get("replayed").asBoolean()
                        || !snapshot.get("result").equals(written.get("entry"))
                        || !observedAt.equals(saved.confirmedAt())) throw unavailable();
                current();
                return saved.id();
            } catch (RuntimeException | Error failure) {
                tx.holder().setRollbackOnly();
                throw failure;
            }
        }
    }

    private static ObjectNode releaseFacts(DeliveryReattemptLink link, FailedDeliveryReads.Decision approval) {
        var prior = link.approvalEvidence();
        var first = prior.failure();
        var release = first.release();
        var facts = JSON.createObjectNode();
        facts.put("parcel", release.binding().parcelId().toString());
        facts.put("original", release.assignment().id().toString());
        facts.put("version", release.assignment().version());
        facts.put("releaseKey", link.originalOpsConfirmationKey().toString());
        facts.put("firstAttempt", first.attempt().id().toString());
        facts.put("approval", approval.reference().id().toString());
        facts.put("revision", approval.reference().version());
        facts.put("firstReason", prior.reason().name());
        facts.put("firstAt", prior.failedAt().toString());
        facts.put("assignedAt", link.assignedAt().toString());
        return facts;
    }

    // V95.27 checks the archived Release, with no invented second failure or client-supplied facts.
    static ObjectNode expiredReleaseFacts(Designation original, DeliveryReattemptLink link,
                                          ExpiredSuccessor expired, Instant observed) {
        var prior = link.approvalEvidence();
        var first = prior.failure();
        var item = expired.effective();
        var ref = item.release().assignment();
        if (!(first.disposition() instanceof FailedDeliveryReads.Decision approval)
                || !approval.reference().equals(expired.approval())
                || !first.release().equals(expired.original().release()) || !first.attempt().equals(item.attempt())
                || !first.source().history().equals(item.history())
                || original.items().size() != 1 || !original.items().getFirst().equals(item)
                || !link.next().equals(new ActiveAssignment(ref.id(), original.courierId(),
                        original.station().id(), ref.version()))
                || prior.failedAt().getNano() % 1000 != 0 || link.assignedAt().getNano() % 1000 != 0
                || link.assignedAt().isAfter(observed)) throw unavailable();
        var facts = releaseFacts(link, approval);
        facts.put("successor", ref.id().toString());
        facts.put("successorVersion", ref.version());
        return facts;
    }

    // V99 proves non-COD only. V126 admits a complete, uncollected COD group too.
    static boolean verifiedTerms(JsonNode response) {
        if (response == null || !response.isObject()) return false;
        String key = response.has("verifiedHandbackTerms") ? "verifiedHandbackTerms" : "verifiedNonCod";
        return response.propertyNames().equals(Set.of("state", "result", "stored", key))
                && response.get(key).isBoolean() && response.get(key).asBoolean()
                && "RECORDED".equals(response.get("state").asString());
    }

    private static Stored decode(Designation original, UUID key, JsonNode response) {
        if (!verifiedTerms(response)) throw unavailable();
        var result = response.get("result");
        var row = response.get("stored");
        if (!result.isObject() || !result.propertyNames().equals(Set.of("id", "confirmedAt"))
                || !row.isObject() || !row.propertyNames().equals(Set.of("id", "request", "requestVersion",
                        "shipment", "courier", "station", "stationVersion", "itemCount", "environment",
                        "key", "confirmedAt")) || !result.get("id").equals(row.get("id"))
                || !row.get("itemCount").isInt() || !row.get("requestVersion").isIntegralNumber()
                || !row.get("stationVersion").isIntegralNumber()) throw unavailable();
        var saved = new Stored(uuid(row, "id"), new Revision(uuid(row, "request"), row.get("requestVersion").asLong()),
                uuid(row, "shipment"), uuid(row, "courier"),
                new Revision(uuid(row, "station"), row.get("stationVersion").asLong()), row.get("itemCount").asInt(),
                row.get("environment").asString(), uuid(row, "key"), Instant.parse(row.get("confirmedAt").asString()));
        if (!key.equals(saved.operationKey()) || !"TEST".equals(saved.environment())
                || !original.request().equals(saved.request()) || !original.station().equals(saved.station())
                || !original.shipmentId().equals(saved.shipmentId()) || !original.courierId().equals(saved.courierId())
                || original.items().size() != saved.itemCount() || saved.confirmedAt().getNano() % 1000 != 0
                || !saved.confirmedAt().equals(Instant.parse(result.get("confirmedAt").asString()))) throw unavailable();
        return saved;
    }

    private static UUID uuid(JsonNode row, String field) {
        var id = UUID.fromString(row.get(field).asString());
        if (id.equals(new UUID(0, 0)) || !id.toString().equals(row.get(field).asString())) throw unavailable();
        return id;
    }

    static StationHandback.Request request(Designation original) {
        return new StationHandback.Request(original.request().id(), original.request().version(), original.station().id(),
                original.shipmentId(), original.courierId(), original.items().stream().map(item -> {
                    var release = item.release();
                    return new StationHandback.Expected(new DeliveryAssignments.Item(release.binding(), release.custodyVersion()),
                            release.movementId(), item.attempt().id(), item.attempt().version(),
                            new ActiveAssignment(release.assignment().id(), release.courierId(),
                                    original.station().id(), release.assignment().version()));
                }).toList());
    }

    private static Map<String, Object> payload(Designation value) {
        return Map.of("request", value.request().id(), "requestVersion", value.request().version(),
                "stationVersion", value.station().version(), "shipment", value.shipmentId(),
                "courier", value.courierId(), "confirmed", true, "items", value.items().stream()
                    .sorted(Comparator.comparing(i -> i.release().binding().parcelId().toString()))
                    .map(JdbcCourierHandbackEvidence::item).toList());
    }

    private static Map<String, Object> item(Item item) {
        var release = item.release();
        return Map.of("parcel", release.binding().parcelId(), "assignment", release.assignment().id(),
                "assignmentVersion", release.assignment().version(), "movement", release.movementId(),
                "custodyVersion", release.custodyVersion(), "attempt", item.attempt().id(),
                "attemptVersion", item.attempt().version(), "history", item.history().id(),
                "historyVersion", item.history().version());
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COURIER_HANDBACK_UNAVAILABLE");
    }
}
