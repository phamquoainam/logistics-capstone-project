package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.FreshPickupBookings;
import com.elogistic.backend.orders.api.PickupRequestReads.Current;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * V88 BOOK only. No reader-side initialization or automatic registration.
 * The trigger verifies fresh Shipment/receipt xmin, slot capacity, Coverage and Quote.
 * Derive the actor and selection from the frozen Booking, never from an HTTP body.
 */
public final class JdbcFreshPickupBookings implements FreshPickupBookings {
    private static final String INSERT = """
            INSERT INTO orders.pickup_request_revision (
                request_id, revision, operation, shipment_id, quote_id, slot_id, slot_version,
                coverage_id, coverage_version, station_id, station_version, actor_id,
                operation_key, fingerprint)
            SELECT ?, 1, 'BOOK', s.id, s.quote_id,
                   (choice->>'slotId')::uuid, (choice->>'slotVersion')::bigint,
                   (choice->>'coverageId')::uuid, (choice->>'coverageVersion')::bigint,
                   (choice->>'stationId')::uuid, (choice->>'stationVersion')::bigint,
                   coalesce(s.owner_id, s.creator_account_id), ?,
                   sha256(convert_to(jsonb_build_array('BOOK', s.owner_type,
                       coalesce(s.owner_id, s.creator_account_id), s.organization_id, s.facility_id,
                       coalesce(s.draft_id, s.organization_preparation_id), s.draft_version, s.quote_id,
                       choice)::text, 'UTF8'))
              FROM orders.pilot_shipment s
              CROSS JOIN LATERAL (SELECT s.quote_snapshot->'pickupSelection' AS choice) selected
             WHERE s.id=? AND s.quote_id=? AND s.booking_state='CONFIRMED'
               AND s.carrier_state='NOT_ACCEPTED' AND s.xmin=pg_current_xact_id()::xid
               AND s.quote_snapshot #> '{route,dropOffCode}'='null'::jsonb
               AND choice->>'policyVersion'=? AND choice->>'environment'=?
            """;

    private final JdbcTemplate jdbc;
    private final JdbcPickupRequestReads reads;
    private final JdbcDeliveryRestrictionReads restrictions;
    private final String environment;
    private final String bookingCutoff;

    public JdbcFreshPickupBookings(DataSource source, String environment, Supplier<Optional<String>> policy,
                                    JdbcDeliveryRestrictionReads restrictions) {
        this(source, environment, policy, restrictions, false);
    }

    public JdbcFreshPickupBookings(DataSource source, String environment, Supplier<Optional<String>> policy,
                                    JdbcDeliveryRestrictionReads restrictions, boolean continuousPickup) {
        this.bookingCutoff = continuousPickup && "TEST".equals(environment) ? "ends_at" : "starts_at";
        this.reads = new JdbcPickupRequestReads(source, environment, policy);
        this.environment = environment;
        this.restrictions = Objects.requireNonNull(restrictions);
        this.jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public java.util.Set<Ref> vacancies(Object resource, String mode, String policy,
            java.util.List<Ref> slots, SlotAccess access) {
        var holder = reads.joined();
        if (holder != resource || !environment.equals(mode) || !reads.activePolicy().equals(policy)
                || slots == null || slots.size() > 25 || access == null || holder.isRollbackOnly()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw unavailable();
        var connection = holder.getConnection();
        var refs = java.util.List.copyOf(slots);
        refs.forEach(slot -> access.requireCurrent(holder, slot));
        if (reads.joined() != holder || holder.getConnection() != connection) throw unavailable();
        var ids = refs.stream().map(slot -> slot.id().toString())
                .collect(java.util.stream.Collectors.joining(",", "{", "}"));
        var available = jdbc.query("""
                SELECT t.slot_id,t.revision FROM merchant.pickup_slot_revision t
                 WHERE t.slot_id=ANY(?::uuid[]) AND t.environment=?
                   AND NOT EXISTS (SELECT FROM merchant.pickup_slot_revision newer
                                   WHERE newer.slot_id=t.slot_id AND newer.revision>t.revision)
                   AND t.effective_from<=statement_timestamp() AND statement_timestamp()<t.%s
                   AND t.capacity > (SELECT count(*) FROM orders.pickup_request_revision r
                        JOIN merchant.pickup_slot_revision occupied ON (occupied.slot_id,occupied.revision)=(r.slot_id,r.slot_version)
                        WHERE (occupied.station_id,occupied.area_code,occupied.starts_at,occupied.ends_at) =
                              (t.station_id,t.area_code,t.starts_at,t.ends_at) AND r.operation<>'CANCEL'
                          AND NOT EXISTS (SELECT FROM orders.pickup_request_revision newer
                                WHERE newer.request_id=r.request_id AND newer.revision>r.revision))
                """.formatted(bookingCutoff), (row,n) -> new Ref(row.getObject(1,UUID.class),row.getLong(2)), ids, environment);
        refs.forEach(slot -> access.requireCurrent(holder, slot));
        if (reads.joined() != holder || holder.getConnection() != connection || holder.isRollbackOnly()
                || !reads.activePolicy().equals(policy)) throw unavailable();
        return available.stream().filter(refs::contains).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    @Override public void requireVacancy(Object resource, Ref slot,
                                         SlotAccess access) {
        var holder = reads.joined();
        if (holder != resource || slot == null || access == null
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw unavailable();
        var version = reads.activePolicy();
        var connection = holder.getConnection();
        access.requireCurrent(resource, slot);
        if (reads.joined() != holder || holder.getConnection() != connection) throw unavailable();
        // The issuer has already taken V88's exclusive slot lock. Require that exact key.
        // A request moved or cancelled on a later revision no longer occupies its old slot.
        Boolean free = jdbc.queryForObject("""
                WITH target AS (
                    SELECT slot_id, revision, environment, effective_from, station_id, area_code, starts_at, ends_at, capacity,
                           pg_catalog.hashtextextended('merchant.pickup_slot_revision/v1:' || slot_id::text,0) AS key
                      FROM merchant.pickup_slot_revision WHERE slot_id=? ORDER BY revision DESC LIMIT 1
                )
                SELECT EXISTS (
                    SELECT FROM target t
                     WHERE t.revision=? AND t.environment=?
                       AND t.effective_from<=clock_timestamp() AND clock_timestamp()<t.%s
                       AND EXISTS (SELECT FROM pg_catalog.pg_locks l
                            WHERE l.pid=pg_catalog.pg_backend_pid() AND l.locktype='advisory'
                              AND l.granted AND l.mode='ExclusiveLock' AND l.objsubid=1
                              AND l.classid::bigint=((t.key >> 32) & 4294967295)
                              AND l.objid::bigint=(t.key & 4294967295))
                       AND t.capacity > (SELECT count(*) FROM orders.pickup_request_revision r
                            JOIN merchant.pickup_slot_revision occupied ON (occupied.slot_id,occupied.revision)=(r.slot_id,r.slot_version)
                        WHERE (occupied.station_id,occupied.area_code,occupied.starts_at,occupied.ends_at) =
                              (t.station_id,t.area_code,t.starts_at,t.ends_at) AND r.operation<>'CANCEL'
                              AND NOT EXISTS (SELECT FROM orders.pickup_request_revision newer
                                    WHERE newer.request_id=r.request_id AND newer.revision>r.revision)))
                """.formatted(bookingCutoff), Boolean.class, slot.id(), slot.version(), environment);
        access.requireCurrent(resource, slot);
        if (reads.joined() != holder || holder.getConnection() != connection
                || !version.equals(reads.activePolicy()) || !Boolean.TRUE.equals(free))
            throw new IllegalStateException("PICKUP_SLOT_UNAVAILABLE");
    }

    @Override public void initialize(Object resource, UUID operation, Snapshot expected, Admission admission,
                                     Consumer<Current> initializeDelivery) {
        var holder = reads.joined();
        if (holder != resource || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || initializeDelivery == null || expected == null || expected.request().version() != 1 || admission == null
                || operation == null || operation.equals(new UUID(0, 0))) throw unavailable();
        var connection = holder.getConnection();
        var thread = Thread.currentThread();
        String version = reads.activePolicy();
        Runnable scope = () -> {
            if (Thread.currentThread() != thread || reads.joined() != holder || connection != holder.getConnection()
                    || !version.equals(reads.activePolicy())) throw unavailable();
        };
        try {
            admission.requireFresh(holder, operation, expected);
            scope.run();
            if (jdbc.update(INSERT, expected.request().id(), operation, expected.booking().shipmentId(),
                    expected.booking().quoteId(), version, environment) != 1) throw unavailable();
            Current issued = reads.freshBooking(expected, version);
            admission.requireFresh(holder, operation, issued.snapshot());
            scope.run();
            restrictions.initializeFreshPickup(holder, issued, operation);
            admission.requireFresh(holder, operation, issued.snapshot());
            scope.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw unavailable();
                    scope.run();
                    reads.freshBooking(expected, version);
                }
            });
            initializeDelivery.accept(issued);
            scope.run();
            admission.requireFresh(holder, operation, issued.snapshot());
        } catch (RuntimeException failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_BOOKING_UNAVAILABLE");
    }
}
