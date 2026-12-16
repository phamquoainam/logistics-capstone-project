package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * V88 source only. No Spring registration or implicit policy. Workflow admits the actor
 * and holds Network and the request lock before reading. The assignment and custody
 * checks stay with Dispatch. No request state is derived from Dispatch observations.
 */
public final class JdbcPickupRequestReads implements PickupRequestReads {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final Supplier<Optional<String>> policy;

    public JdbcPickupRequestReads(DataSource source, String environment, Supplier<Optional<String>> policy) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        if (!"LOCAL".equals(environment) && !"TEST".equals(environment)) throw unavailable();
        this.environment = environment;
        this.policy = Objects.requireNonNull(policy);
    }

    private record Position(Ref request, PoolCursor cursor) {}

    @Override public PoolBatch poolCandidates(PoolAccess access, UUID stationId, PoolCursor after, int limit) {
        return poolCandidates(access, stationId, after, limit, null);
    }

    @Override public PoolBatch poolCandidates(PoolAccess access, UUID stationId, PoolCursor after, int limit,
                                               UUID requestId) {
        if (requestId != null && (after != null || requestId.equals(new UUID(0,0))))
            throw new IllegalArgumentException("PICKUP_POOL_INVALID");
        if (access == null || stationId == null || stationId.equals(new UUID(0,0)) || limit < 1 || limit > 25)
            throw new IllegalArgumentException("PICKUP_POOL_INVALID");
        var holder = joined();
        var connection = holder.getConnection();
        var thread = Thread.currentThread();
        var policyVersion = activePolicy();
        Runnable sourceCurrent = () -> {
            if (thread != Thread.currentThread() || joined() != holder || holder.getConnection() != connection
                    || !policyVersion.equals(activePolicy())) throw unavailable();
        };
        Runnable authorize = () -> {
            sourceCurrent.run();
            access.requireStation(holder,stationId);
            sourceCurrent.run();
        };
        authorize.run();
        // Filter the latest revision before paging. Never revive an older BOOK
        // when a newer revision is cancelled or falls outside this cursor.
        String query = """
                SELECT r.request_id,r.revision,r.recorded_at
                  FROM orders.pickup_request_revision r
                 WHERE r.station_id=? AND r.operation<>'CANCEL'
                   AND NOT EXISTS (SELECT 1 FROM orders.pickup_request_revision newer
                                    WHERE newer.request_id=r.request_id AND newer.revision>r.revision)
                """ + (requestId == null ? "" : " AND r.request_id=?")
                + (after == null ? "" : " AND (r.recorded_at,r.request_id)>(?,?)")
                + " ORDER BY r.recorded_at,r.request_id LIMIT ?";
        Object[] args = requestId != null ? new Object[]{stationId,requestId,limit+1}
                : after == null ? new Object[]{stationId,limit+1}
                : new Object[]{stationId, java.sql.Timestamp.from(after.recordedAt()),after.requestId(),limit+1};
        var selected = jdbc.query(query, (row,n) -> {
            var ref = new Ref(row.getObject(1,UUID.class),row.getLong(2));
            return new Position(ref,new PoolCursor(row.getTimestamp(3).toInstant(),ref.id()));
        },args);
        authorize.run();
        if (requestId != null && (selected.size() > 1 || !selected.isEmpty()
                && !requestId.equals(selected.getFirst().request().id()))) throw unavailable();
        var items = new java.util.ArrayList<PoolCandidate>();
        for (var position : selected.subList(0,Math.min(limit,selected.size()))) {
            var ref = position.request();
            Access exact = (physical,purpose,request,site) -> {
                if (physical != holder || purpose != Purpose.ASSIGNMENT || !ref.equals(request)
                        || !stationId.equals(site)) throw unavailable();
                authorize.run();
            };
            items.add(currentForAssignment(exact,ref,view -> {
                if (!(view.result() instanceof Current active)) throw unavailable();
                var snapshot = active.snapshot();
                var route = view.bookedRoute(holder);
                if (!stationId.equals(snapshot.station().id()) || !ref.equals(snapshot.request())
                        || !snapshot.booking().equals(route.booking())) throw unavailable();
                return new PoolCandidate(ref,snapshot.station(),snapshot.slot(),snapshot.parcels().size(),
                        route.originAreaCode(),position.cursor());
            }));
        }
        authorize.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { sourceCurrent.run(); }
        });
        return new PoolBatch(items,selected.size()>limit);
    }

    @Override public List<AssignedSlot> assignedSlots(AssignedLoadAccess access, UUID courierId, UUID stationId,
                                                       List<Ref> requests) {
        var holder = joined();
        var connection = holder.getConnection();
        var thread = Thread.currentThread();
        String version = activePolicy();
        Runnable scope = () -> {
            if (Thread.currentThread() != thread || joined() != holder || holder.getConnection() != connection
                    || !version.equals(activePolicy())) throw unavailable();
        };
        var result = verifiedLoad(holder, access, courierId, stationId, requests, scope,
                refs -> loadSlots(refs, stationId, version));
        var verified = result.stream().map(AssignedSlot::request).toList();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                scope.run();
                if (!result.equals(loadSlots(verified, stationId, version))) throw unavailable();
            }
        });
        return result;
    }

    static List<AssignedSlot> verifiedLoad(Object resource, AssignedLoadAccess access, UUID courierId, UUID stationId,
                                           List<Ref> input, Runnable scope, Function<List<Ref>,List<AssignedSlot>> load) {
        if (resource == null || access == null || input == null || courierId == null || stationId == null
                || courierId.equals(new UUID(0,0)) || stationId.equals(new UUID(0,0))) throw unavailable();
        var requests = List.copyOf(input);
        var ids = new HashSet<UUID>();
        for (Ref request : requests) if (!ids.add(request.id())) throw unavailable();
        scope.run();
        access.requireComplete(resource, courierId, stationId, requests);
        scope.run();
        var result = List.copyOf(load.apply(requests));
        if (!requests.equals(result.stream().map(AssignedSlot::request).toList())) throw unavailable();
        scope.run();
        access.requireComplete(resource, courierId, stationId, requests);
        scope.run();
        return result;
    }

    private List<AssignedSlot> loadSlots(List<Ref> requests, UUID stationId, String version) {
        // Read immutable slot history in one statement under the Dispatch capacity lock.
        // Do not take other request locks here or replace the assigned slot with today's offer.
        String ids = requests.stream().map(r -> r.id().toString())
                .collect(java.util.stream.Collectors.joining(",", "{", "}"));
        return jdbc.query("""
                SELECT r.request_id,r.revision,r.slot_id,r.slot_version,s.starts_at,s.ends_at,s.zone_id
                  FROM unnest(?::uuid[]) WITH ORDINALITY AS input(id,ordinal)
                  JOIN LATERAL (SELECT request_id,revision,operation,station_id,station_version,slot_id,
                                       slot_version,shipment_id,quote_id
                                  FROM orders.pickup_request_revision
                                 WHERE request_id=input.id ORDER BY revision DESC LIMIT 1) r ON true
                  JOIN merchant.pickup_slot_revision s ON s.slot_id=r.slot_id AND s.revision=r.slot_version
                   AND s.station_id=r.station_id AND s.station_version=r.station_version
                  JOIN orders.pilot_shipment b ON b.id=r.shipment_id AND b.quote_id=r.quote_id
                 WHERE r.station_id=? AND r.operation IN ('BOOK','RESCHEDULE') AND s.environment=?
                   AND b.booking_state='CONFIRMED'
                   AND b.quote_snapshot->'pickupSelection'->>'environment'=s.environment
                   AND b.quote_snapshot->'pickupSelection'->>'policyVersion'=?
                 ORDER BY input.ordinal
                """, (row,n) -> new AssignedSlot(new Ref(row.getObject(1,UUID.class),row.getLong(2)),
                new Slot(new Ref(row.getObject(3,UUID.class),row.getLong(4)),row.getTimestamp(5).toInstant(),
                        row.getTimestamp(6).toInstant(),ZoneId.of(row.getString(7)))), ids, stationId, environment, version);
    }

    @Override public PoolArea currentPoolArea(PoolAreaAccess access, Ref request) {
        var holder = joined();
        return currentForAssignment(access, request, view -> {
            if (!(view.result() instanceof Current current)) throw unavailable();
            var locked = current.snapshot();
            access.requireOpenUnassigned(holder, locked);
            var booking = view.bookedRoute(holder).booking();
            // Select only the two approved fields from the verified immutable Booking.
            var rows = jdbc.query("""
                    SELECT draft_snapshot #>> '{sender,address,locality}',
                           draft_snapshot #>> '{sender,address,administrativeArea}'
                      FROM orders.pilot_shipment
                     WHERE id=? AND quote_id=? AND booking_state='CONFIRMED'
                       AND draft_snapshot #>> '{sender,address,country}'='VN'
                       AND jsonb_typeof(draft_snapshot #> '{sender,address,locality}')='string'
                       AND jsonb_typeof(draft_snapshot #> '{sender,address,administrativeArea}')='string'
                    """, (row, n) -> new PoolArea(row.getString(1), row.getString(2)),
                    booking.shipmentId(), booking.quoteId());
            if (rows.size() != 1) throw unavailable();
            view.requireCurrent(holder);
            access.requireOpenUnassigned(holder, locked);
            return rows.getFirst();
        });
    }

    @Override public <T> T currentForAssignment(Access access, Ref request, Function<View,T> projection) {
        return read(access, request, Purpose.ASSIGNMENT, projection);
    }

    @Override public <T> T currentForCollection(Access access, Ref request, Function<View,T> projection) {
        return read(access, request, Purpose.COLLECTION, projection);
    }

    @Override public <T> T currentForReceiving(Access access, Ref request, Function<View,T> projection) {
        return read(access, request, Purpose.RECEIVING, projection);
    }

    @Override public <T> T currentForCourierSummary(CourierDetailAccess access, Ref request, Ref assignment,
                                                    Function<Snapshot, T> projection) {
        Objects.requireNonNull(projection);
        return read(access, request, Purpose.COURIER_DETAIL,
                view -> view.courierSummary(assignment, projection));
    }

    @Override public <T> T currentForCourierDetail(CourierDetailAccess access, Ref request, Ref assignment,
                                                   BiFunction<Snapshot, PickupAddress, T> projection) {
        Objects.requireNonNull(projection);
        return read(access, request, Purpose.COURIER_DETAIL,
                view -> view.courierDetail(assignment, this::pickupAddress, projection));
    }

    // Only after scoped admission and assignment verification. The V88 request and
    // immutable Quote must describe the same Pickup. No free-text lookup or fallback.
    private PickupAddress pickupAddress(Snapshot locked) {
        var booking = locked.booking();
        var addresses = jdbc.query("""
                SELECT s.draft_snapshot #>> '{sender,address,addressLine}' AS line,
                       s.draft_snapshot #>> '{sender,address,locality}' AS locality,
                       s.draft_snapshot #>> '{sender,address,administrativeArea}' AS area,
                       s.owner_type, (s.quote_snapshot - 'pickupSelection')::text AS base_quote
                  FROM orders.pilot_shipment s
                  JOIN orders.pickup_request_revision r ON r.shipment_id=s.id AND r.quote_id=s.quote_id
                 WHERE r.request_id=? AND r.revision=? AND r.station_id=? AND r.operation<>'CANCEL'
                   AND s.id=? AND s.quote_id=? AND s.booking_state='CONFIRMED'
                   AND s.quote_snapshot->'pickupSelection'->>'environment'=? AND s.quote_snapshot->'pickupSelection'->>'policyVersion'=?
                   AND s.quote_snapshot #> '{route,dropOffCode}'='null'::jsonb
                   AND s.draft_snapshot #>> '{sender,address,country}'='VN'
                   AND jsonb_typeof(s.draft_snapshot #> '{sender,address,addressLine}')='string'
                   AND jsonb_typeof(s.draft_snapshot #> '{sender,address,locality}')='string'
                   AND jsonb_typeof(s.draft_snapshot #> '{sender,address,administrativeArea}')='string'
                """, (row, n) -> {
            // Reject unknown quote extensions, including COD. The Pickup extension
            // alone is bound to the consumed Quote by V88 require_pickup_booking.
            if (!JdbcDeliveryRestrictionReads.knownBookingFormat(row.getString("owner_type"),
                    row.getString("base_quote"), booking.shipmentId(), booking.quoteId().toString(),
                    locked.parcels().size())) throw unavailable();
            return new PickupAddress(row.getString("line"), row.getString("locality"), row.getString("area"));
        }, locked.request().id(), locked.request().version(), locked.station().id(), booking.shipmentId(),
                booking.quoteId(), environment, activePolicy());
        if (addresses.size() != 1) throw unavailable();
        return addresses.getFirst();
    }

    private record Revision(Ref request, UUID station, boolean cancelled) {}

    private Revision current(UUID id) {
        var rows = jdbc.query("""
                SELECT revision,station_id,operation FROM orders.pickup_request_revision
                WHERE request_id=? ORDER BY revision DESC LIMIT 1
                """, (r,n) -> new Revision(new Ref(id,r.getLong(1)), r.getObject(2,UUID.class),
                        "CANCEL".equals(r.getString(3))), id);
        if (rows.size()!=1) throw unavailable();
        return rows.getFirst();
    }

    String activePolicy() {
        var active = policy.get();
        if (active == null) throw unavailable();
        return active.filter(value -> !value.isBlank()).orElseThrow(JdbcPickupRequestReads::unavailable);
    }

    private <T> T read(Access access, Ref request, Purpose purpose, Function<? super PickupRequestView,T> projection) {
        Objects.requireNonNull(access);
        Objects.requireNonNull(request);
        Objects.requireNonNull(projection);
        var holder = joined();
        var thread = Thread.currentThread();
        var connection = holder.getConnection();
        String version = activePolicy();
        // Never infer a caller's authority from the locator. Check the scoped actor before
        // returning a cancellation, stale result, label match or business fact.
        var observed = current(request.id());
        access.requireCurrent(holder, purpose, request, observed.station());
        // A mutation must already hold CHANGE. A read-only consumer
        // takes shared and cannot upgrade later in this transaction.
        jdbc.query("""
                SELECT pg_catalog.pg_advisory_xact_lock_shared(
                    pg_catalog.hashtextextended('orders.pickup_request_revision/v1:' || ?::uuid::text,0))
                """, r -> {}, request.id());
        var locked = current(request.id());
        if (!observed.station().equals(locked.station())) throw unavailable();
        access.requireCurrent(holder, purpose, request, locked.station());
        Runnable check = () -> {
            if (thread != Thread.currentThread() || joined() != holder || holder.getConnection() != connection
                    || !version.equals(activePolicy()) || !locked.equals(current(request.id()))) throw unavailable();
        };
        check.run();
        Result result = !request.equals(locked.request()) ? Unavailable.STALE
                : locked.cancelled() ? new Cancelled(request) : load(request, locked.station(), version);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            // Do not call an expired public Access. The issuer retains its own IAM checks.
            @Override public void beforeCommit(boolean readOnly) { check.run(); }
        });
        return PickupRequestView.projectResult(holder, access, purpose, request, locked.station(), result,
                check, () -> load(new Ref(request.id(), 1), locked.station(), version),
                snapshot -> bookedRoute(snapshot, version), projection);
    }

    // The consumed Booking is immutable. Even after rescheduling the service comes from
    // the original selection, not the sender address, the candidate Station or today's tariff.
    BookedRoute bookedRoute(Snapshot current, String policyVersion) {
        var booking = current.booking();
        var rows = jdbc.query("""
                SELECT s.owner_type, (s.quote_snapshot - 'pickupSelection')::text AS base_quote,
                       s.quote_snapshot #>> '{route,datasetVersion}' AS dataset_version,
                       s.quote_snapshot #>> '{pickupSelection,serviceCode}' AS service_code,
                       s.quote_snapshot #>> '{route,originCode}' AS area_code,
                       s.quote_snapshot #>> '{route,destinationCode}' AS destination
                  FROM orders.pickup_request_revision r
                  JOIN orders.pilot_shipment s ON s.id=r.shipment_id AND s.quote_id=r.quote_id
                  JOIN merchant.pickup_slot_revision slot ON slot.slot_id=r.slot_id AND slot.revision=r.slot_version
                       AND slot.station_id=r.station_id AND slot.station_version=r.station_version
                 WHERE r.request_id=? AND r.revision=? AND r.operation<>'CANCEL' AND r.station_id=?
                   AND s.id=? AND s.quote_id=? AND s.booking_state='CONFIRMED'
                   AND s.quote_snapshot #> '{route,dropOffCode}'='null'::jsonb
                   AND s.quote_snapshot #> '{route,datasetVersion}'=to_jsonb(slot.dataset_version)
                   AND s.quote_snapshot #> '{route,originCode}'=to_jsonb(slot.area_code)
                   AND jsonb_typeof(s.quote_snapshot #> '{route,destinationCode}')='string'
                   AND s.quote_snapshot #> '{pickupSelection,areaCode}'=to_jsonb(slot.area_code)
                   AND s.quote_snapshot #> '{pickupSelection,serviceCode}'=to_jsonb(slot.service_code)
                   AND s.quote_snapshot #>> '{pickupSelection,environment}'=slot.environment
                   AND slot.environment=? AND s.quote_snapshot #>> '{pickupSelection,policyVersion}'=?
                """, (row, n) -> {
            if (!JdbcDeliveryRestrictionReads.knownBookingFormat(row.getString("owner_type"),
                    row.getString("base_quote"), booking.shipmentId(), booking.quoteId().toString(),
                    current.parcels().size())) throw unavailable();
            return new BookedRoute(booking, row.getString("dataset_version"), row.getString("service_code"),
                    row.getString("area_code"), row.getString("destination"));
        }, current.request().id(), current.request().version(), current.station().id(),
                booking.shipmentId(), booking.quoteId(), environment, policyVersion);
        if (rows.size()!=1) throw unavailable();
        return rows.getFirst();
    }

    ConnectionHolder joined() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || !(TransactionSynchronizationManager.getResource(source)
                    instanceof ConnectionHolder holder)
                || holder.isRollbackOnly()) throw unavailable();
        try {
            var connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (SQLException ex) { throw unavailable(); }
        return holder;
    }

    // V88 pins the original decision on revision 1. Later revisions retain the same
    // Shipment and Station, but a changed slot may legitimately have newer versions.
    private static final String LOAD = """
            SELECT r.shipment_id, r.quote_id, r.station_version, r.coverage_id, r.coverage_version,
                   r.slot_id, r.slot_version, slot.starts_at, slot.ends_at, slot.zone_id,
                   coalesce(s.draft_id,s.organization_preparation_id) AS preparation,
                   s.draft_version, coalesce(p.draft_id,b.preparation_id) AS receipt_preparation,
                   coalesce(p.draft_version,b.expected_version) AS receipt_version,
                   coalesce(p.quote_id,b.quote_id) AS receipt_quote, coalesce(p.shipment_id,b.target_id) AS target,
                   jsonb_array_length(s.draft_snapshot->'parcels') AS expected
              FROM orders.pickup_request_revision r
              JOIN orders.pickup_request_revision initial ON initial.request_id=r.request_id
                 AND initial.revision=1 AND initial.operation='BOOK' AND initial.shipment_id=r.shipment_id
                 AND initial.station_id=r.station_id AND initial.actor_id=r.actor_id
              JOIN merchant.pickup_slot_revision slot ON slot.slot_id=r.slot_id AND slot.revision=r.slot_version
                 AND slot.station_id=r.station_id AND slot.station_version=r.station_version
              JOIN orders.pilot_shipment s ON s.id=r.shipment_id AND s.quote_id=r.quote_id
                 AND s.booking_state='CONFIRMED' AND s.quote_snapshot->'pickupSelection' IS NOT NULL
              LEFT JOIN orders.pilot_booking_receipt p ON s.owner_type='PERSONAL' AND p.shipment_id=s.id
                 AND p.owner_id=s.owner_id AND p.operation_key=initial.operation_key AND p.owner_id=r.actor_id
              LEFT JOIN orders.organization_booking_receipt b ON s.owner_type='BUSINESS' AND b.target_id=s.id
                 AND b.organization_id=s.organization_id AND b.actor_account_id=r.actor_id
                 AND b.facility_id IS NOT DISTINCT FROM s.facility_id AND b.operation_key=initial.operation_key
             WHERE r.request_id=? AND r.revision=? AND r.station_id=? AND slot.environment=?
               AND s.quote_snapshot->'pickupSelection'->>'policyVersion'=?
               AND s.quote_snapshot->'pickupSelection'->>'environment'=slot.environment
               AND coalesce(p.quote_id,b.quote_id)=r.quote_id
            """;

    Current freshBooking(Snapshot expected, String version) {
        var latest = current(expected.request().id());
        if (expected.request().version() != 1 || latest.cancelled() || !latest.request().equals(expected.request())
                || !latest.station().equals(expected.station().id())) throw unavailable();
        var issued = load(latest.request(), latest.station(), version);
        if (!issued.snapshot().equals(expected)) throw unavailable();
        return issued;
    }

    Current load(Ref request, UUID station, String version) {
        var rows = jdbc.query(LOAD, (r,n) -> {
            UUID shipment = r.getObject("shipment_id",UUID.class);
            var booking = new Booking(new Ref(r.getObject("preparation",UUID.class),r.getLong("draft_version")),
                    r.getObject("quote_id",UUID.class), shipment);
            var receipt = new Booking(new Ref(r.getObject("receipt_preparation",UUID.class),r.getLong("receipt_version")),
                    r.getObject("receipt_quote",UUID.class), r.getObject("target",UUID.class));
            var slot = new Slot(new Ref(r.getObject("slot_id",UUID.class),r.getLong("slot_version")),
                    r.getTimestamp("starts_at").toInstant(),r.getTimestamp("ends_at").toInstant(),
                    ZoneId.of(r.getString("zone_id")));
            var parcels = jdbc.query("""
                    SELECT id, shipment_id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY parcel_number
                    """, (row,i) -> new Binding(row.getObject(1,UUID.class),row.getObject(2,UUID.class)), shipment);
            if (parcels.size() != r.getInt("expected")) throw unavailable();
            var snapshot = new Snapshot(request, booking, new Ref(r.getObject("coverage_id",UUID.class),
                    r.getLong("coverage_version")), new Ref(station,r.getLong("station_version")), slot, parcels);
            // V88 defines the expected load as the entire immutable Shipment, never a scan subset.
            return new Current(snapshot, receipt, parcels);
        }, request.id(), request.version(), station, environment, version);
        if (rows.size()!=1) throw unavailable();
        return rows.getFirst();
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_REQUEST_UNAVAILABLE");
    }
}
