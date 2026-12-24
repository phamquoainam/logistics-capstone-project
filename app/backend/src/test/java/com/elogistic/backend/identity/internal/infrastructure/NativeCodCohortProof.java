package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease.Reference;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease.Workspace;
import com.elogistic.backend.orders.api.StationParcelReads.Label;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Opt-in for the isolated two-parcel Business TEST run. No fixture POD or money writer. */
final class NativeCodCohortProof {
    interface Device extends CourierNativeHttpsHost.Consumer {}
    /** Device must request the independent reference while the receipt is visible. */
    @FunctionalInterface interface CollectionDevice extends Device {
        void collect(CourierNativeHttpsHost host, Pair pair,
                     java.util.function.Supplier<CollectionReference> reference) throws Exception;
        @Override default void accept(CourierNativeHttpsHost host) {
            throw new IllegalStateException("ORIGINAL_COD_CONTEXT_REQUIRED");
        }
    }

    // Exact stdin projections for cod_device.py. No actor, login, raw label or policy details.
    record Pair(String assignmentId, String movementId, List<String> parcelIds, long expectedVnd) {
        @Override public String toString() { return "Pair[redacted]"; }
    }
    record CollectionReference(String collectionId, String collectedAt) {
        @Override public String toString() { return "CollectionReference[redacted]"; }
    }

    static Pair pair(Workspace release, Reference ref, List<Label> labels, Original original) {
        requireReleased(release,ref,labels,original);
        var movement = release.completed().movementId();
        var distinct = new HashSet<>(List.of(ref.assignmentId(),movement,
                labels.getFirst().parcelId(),labels.getLast().parcelId()));
        if (distinct.size()!=4 || distinct.contains(new UUID(0,0)) || labels.stream().anyMatch(l ->
                !com.elogistic.backend.orders.internal.infrastructure.PilotLabelRenderer
                        .barcode(l.parcelId()).equals(l.barcode())))
            throw new IllegalStateException("COD_DEVICE_BINDING_REQUIRED");
        return new Pair(ref.assignmentId().toString(),movement.toString(),
                labels.stream().map(l -> l.parcelId().toString()).toList(),original.amountVnd());
    }
    static CollectionReference collection(Pair pair, Receipt receipt) {
        var id = receipt.collectionId().toString();
        if (receipt.collectionId().equals(new UUID(0,0)) || id.equals(pair.assignmentId())
                || id.equals(pair.movementId()) || pair.parcelIds().contains(id))
            throw new IllegalStateException("COD_COLLECTION_ID_REQUIRED");
        return new CollectionReference(id,receipt.collectedAt().toString());
    }

    static Instant deadline(Instant authority, Original original) {
        return original != null && original.until().isBefore(authority) ? original.until() : authority;
    }

    static void requireReleased(Workspace release, Reference ref, List<Label> labels, Original original) {
        if (release == null || release.side() != com.elogistic.backend.dispatch.api.StationDeliveryRelease.Side.COURIER)
            throw new IllegalStateException("COD_ORIGINAL_RELEASE_REQUIRED");
        requireBinding(release,ref,labels,original);
    }

    // A committed proof may also be independently read back by the Station observer.
    private static void requireBinding(Workspace release, Reference ref, List<Label> labels, Original original) {
        if (release.completed() == null || !release.load().reference().equals(ref)
                || !shipment(labels).equals(original.shipment())
                || release.load().bindings().stream().anyMatch(b -> !original.shipment().equals(b.shipmentId())))
            throw new IllegalStateException("COD_ORIGINAL_RELEASE_REQUIRED");
        requirePair(labels,release.load().bindings().stream().map(b -> b.parcelId()).toList());
    }
    private static final Set<String> WRITES = Set.of(
            "commercial:finance.cod_collection", "commercial:finance.cod_collection_item",
            "commercial:orders.cod_delivery_attempt");

    static void requireDevice(Device device, Object releaseStep, boolean jar, String av) {
        if (!(device instanceof CollectionDevice) || releaseStep != null || device instanceof CourierNativeHttpsHost.LoadConsumer
                || !jar || av == null || av.isBlank() || TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("COD_DEVICE_AFTER_RELEASE_REQUIRED");
    }

    static UUID shipment(List<Label> labels) {
        if (labels.size() != 2 || labels.getFirst().shipmentId() == null
                || !labels.getFirst().shipmentId().equals(labels.getLast().shipmentId())
                || labels.stream().anyMatch(x->x.parcelId()==null || x.barcode()==null || x.barcode().isBlank())
                || labels.getFirst().parcelId().equals(labels.getLast().parcelId())
                || labels.getFirst().barcode().equals(labels.getLast().barcode()))
            throw new IllegalStateException("COD_ORIGINAL_PAIR_REQUIRED");
        return labels.getFirst().shipmentId();
    }

    record Original(UUID shipment, UUID obligation, long amountVnd, Instant from, Instant until) {
        Original {
            if (shipment == null || obligation == null || shipment.equals(new UUID(0,0))
                    || obligation.equals(new UUID(0,0)) || amountVnd <= 0 || from == null || until == null
                    || !from.isBefore(until) || from.getNano()%1000!=0 || until.getNano()%1000!=0)
                throw new IllegalStateException("COD_ORIGINAL_OBLIGATION_REQUIRED");
        }
        @Override public String toString() { return "Original[redacted]"; }
    }

    // Check the original Booking before opening the Dispatcher page. A later NONE (revoke)
    // is not an unused cohort. The application still authorizes and locks its own command.
    static void requireUnassigned(DataSource source, List<Label> labels, Original expected,
                                  Map<String,String> before) {
        if (!expected.equals(fresh(source,labels,before)))
            throw new IllegalStateException("E_ORIGINAL_OBLIGATION_REQUIRED");
        var ids=new JdbcTemplate(source).queryForList("""
            SELECT p.id
              FROM orders.pilot_parcel p
              JOIN orders.pilot_shipment s ON s.id=p.shipment_id
              JOIN dispatch.delivery_assignment_revision r ON r.parcel_id=p.id AND r.shipment_id=s.id
              JOIN dispatch.delivery_assignment_source a ON a.reference=r.source_reference
              JOIN orders.organization_booking_receipt b ON b.target_id=s.id AND b.quote_id=s.quote_id
                   AND b.organization_id=s.organization_id AND b.actor_account_id=s.creator_account_id
                   AND b.operation_key=r.booking_operation_key
             WHERE s.id=? AND a.environment='TEST' AND a.revision=1 AND r.revision=1 AND r.observation='NONE'
               AND NOT EXISTS (SELECT FROM dispatch.delivery_assignment_revision x
                               WHERE x.parcel_id=p.id AND x.revision<>1)
               AND NOT EXISTS (SELECT FROM dispatch.delivery_assignment_item i WHERE i.parcel_id=p.id)
               AND (SELECT count(*) FROM orders.pilot_parcel z WHERE z.shipment_id=s.id)=2
            """,UUID.class,expected.shipment());
        requirePair(labels,ids);
    }

    private static Original fresh(DataSource source,List<Label> labels, Map<String,String> before) {
        if (!WRITES.stream().allMatch(k -> "EMPTY".equals(before.get(k))))
            throw new IllegalStateException("COD_FRESH_GROUP_REQUIRED");
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("COD_COMMITTED_BOOKING_REQUIRED");
        var policy = readOriginal(source,shipment(labels));
        NativeCodPreflight.requireQuote(policy.from(),policy.until());
        return policy;
    }

    static Original configure(DataSource source, List<Label> labels, Map<String,Object> p,
                              Map<String,String> before) {
        var policy=fresh(source,labels,before);
        configurePolicy(p,policy.from(),policy.until(),Instant.now());
        return policy;
    }

    static void configurePolicy(Map<String,Object> p, Instant from, Instant until, Instant now) {
        configureDispatch(p,from,until,now);
        p.put("shipping.pilot.cod-recovery-enabled",true);
        p.put("shipping.pilot.cod-collection-enabled",true);
    }

    static void configureStation(DataSource source, List<Label> labels, Original original, Map<String,Object> p) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || !readOriginal(source,shipment(labels)).equals(original))
            throw new IllegalStateException("COD_STATION_ORIGINAL_REQUIRED");
        NativeCodPreflight.requireQuote(original.from(),original.until());
        configureDispatch(p,original.from(),original.until(),Instant.now());
    }

    static void configureBooking(Map<String,Object> p) {
        configureDispatch(p,com.elogistic.backend.workflow.internal.BusinessCodBrowserConfiguration.START,
                com.elogistic.backend.workflow.internal.BusinessCodBrowserConfiguration.END,Instant.now());
        p.put("shipping.pilot.cod-booking-enabled",true);
    }

    static void configureDispatch(Map<String,Object> p, Instant from, Instant until, Instant now) {
        if (!"TEST".equals(p.get("shipping.pilot.environment")) || !"SANDBOX".equals(p.get("customer.rollout"))
                || now.isBefore(from) || !now.isBefore(until) || from.getNano()%1000!=0 || until.getNano()%1000!=0
                || p.keySet().stream().anyMatch(k -> k.startsWith("shipping.pilot.cod-")
                    && !k.equals("shipping.pilot.cod-review-coverage-enabled")))
            throw new IllegalStateException("COD_ORIGINAL_POLICY_REQUIRED");
        p.put("shipping.pilot.cod-dispatch-enabled",true);
        p.put("shipping.pilot.cod-policy-reference","BUSINESS_COD_CASH_V1");
        p.put("shipping.pilot.cod-policy-from",from.toString());
        p.put("shipping.pilot.cod-policy-until",until.toString());
    }

    static void compare(Map<String,String> before,Map<String,String> after) {
        var expected = new TreeMap<>(before);
        for (var key:WRITES) {
            var digest=after.get(key);
            if (!"EMPTY".equals(before.get(key)) || digest==null || !digest.matches("[a-f0-9]{32}"))
                throw new IllegalStateException("COD_GROUP_DELTA_REQUIRED");
            expected.put(key,digest);
        }
        if (!expected.equals(after)) throw new IllegalStateException("COD_UNRELATED_WRITE");
    }

    record Receipt(UUID collectionId, Instant collectedAt) {
        Receipt { Objects.requireNonNull(collectionId); Objects.requireNonNull(collectedAt); }
        @Override public String toString() { return "Receipt[redacted]"; }
    }
    record Item(UUID parcel, Receipt receipt) {
        @Override public String toString() { return "Item[redacted]"; }
    }

    // Memory-only input to cod_device.py reference while this device still shows the receipt.
    static Receipt reference(DataSource source, CourierNativeHttpsHost host, Original original, Workspace release) {
        host.requireCurrent();
        requireReleased(release,host.reference(),host.labels(),original);
        var result = verify(source, host.reference(), host.labels(), original, release);
        host.requireCurrent();
        return result;
    }

    // Repeat this same committed read after logout and host shutdown. Compare both receipts.
    static Receipt verify(DataSource source, Reference ref, List<Label> labels, Original original, Workspace release) {
        requireBinding(release,ref,labels,original);
        var load = release.load();
        NativeCodPreflight.requireQuote(original.from(),original.until());
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("COD_OBSERVER_TRANSACTION_ACTIVE");
        var results=new JdbcTemplate(source).query("""
            SELECT i.parcel_id, c.id, c.collected_at FROM finance.cod_collection c
            JOIN finance.cod_obligation o ON o.id=c.obligation_id AND o.environment=c.environment
            JOIN orders.cod_delivery_attempt g ON g.id=c.attempt_id AND g.obligation_id=o.id
                 AND g.courier_id=c.courier_id AND g.environment=c.environment AND g.shipment_id=o.shipment_id
            JOIN finance.cod_collection_item i ON i.collection_id=c.id
            JOIN orders.delivery_attempt a ON a.id=i.delivery_attempt_id AND a.shipment_id=g.shipment_id
                 AND a.parcel_id=i.parcel_id AND a.accepted_pod_id=i.pod_id AND a.actor_id=g.courier_id
                 AND a.site_id=g.site_id AND a.environment=g.environment AND a.assignment_id=g.assignment_id
                 AND a.assignment_version=g.assignment_version AND a.release_movement_id=g.release_movement_id
            JOIN orders.delivery_pod_evidence e ON e.id=i.pod_id AND e.screening_status='CLEAN'
            JOIN orders.terminal_delivery_revision t ON t.parcel_id=i.parcel_id AND t.shipment_id=g.shipment_id
                 AND t.attempt_id=a.id AND t.event_id=a.event_id AND t.observation='DELIVERED' AND t.revision=2
            WHERE o.shipment_id=? AND g.assignment_id=? AND g.assignment_version=? AND c.environment='TEST'
              AND o.id=? AND o.amount_vnd=? AND o.revision=1 AND o.currency='VND'
              AND o.policy_version='BUSINESS_COD_CASH_V1'
              AND g.courier_id=? AND g.site_id=? AND g.release_movement_id=?
              AND c.collected_at>=? AND c.collected_at>=? AND c.collected_at<?
              AND c.cash_confirmed AND c.method='SIMULATED_CASH' AND c.received_vnd=o.amount_vnd
              AND a.delivered_attested AND a.occurred_at<=c.collected_at
              AND e.accepted_at<=c.collected_at AND e.retain_until>c.collected_at
              AND (SELECT count(*) FROM finance.cod_collection)=1
              AND (SELECT count(*) FROM finance.cod_collection_item)=2
              AND (SELECT count(*) FROM orders.cod_delivery_attempt)=1
            """,(rs,n)->new Item(rs.getObject(1,UUID.class),
                            new Receipt(rs.getObject(2,UUID.class),rs.getTimestamp(3).toInstant())),
                original.shipment(),ref.assignmentId(),ref.assignmentVersion(),original.obligation(),
                original.amountVnd(),load.courierId(),load.siteId(),release.completed().movementId(),
                java.sql.Timestamp.from(release.completed().confirmedAt()),
                java.sql.Timestamp.from(original.from()),java.sql.Timestamp.from(original.until()));
        return receipt(labels,results);
    }

    static Receipt receipt(List<Label> labels,List<Item> rows) {
        requirePair(labels,rows.stream().map(Item::parcel).toList());
        if (!rows.getFirst().receipt().equals(rows.getLast().receipt()))
            throw new IllegalStateException("COD_ONE_COLLECTION_REQUIRED");
        return rows.getFirst().receipt();
    }

    static void requirePair(List<Label> labels,List<UUID> items) {
        shipment(labels);
        if (items.size()!=2 || !new HashSet<>(items).equals(Set.of(labels.getFirst().parcelId(),labels.getLast().parcelId())))
            throw new IllegalStateException("COD_RECEIPT_PAIR_REQUIRED");
    }
    static Original readOriginal(DataSource source,UUID shipmentId){
        return snapshot(source,shipmentId,false);
    }

    static Original readCollected(DataSource source,UUID shipmentId){
        return snapshot(source,shipmentId,true);
    }

    private static Original snapshot(DataSource source,UUID shipmentId,boolean collected){
        // Both reads bind the immutable Quote. The admission predicate must never accept a spent cohort.
        String phase=collected ? """
                   AND (SELECT count(*) FROM orders.delivery_attempt a WHERE a.shipment_id=s.id)=2
                   AND (SELECT count(DISTINCT i.parcel_id) FROM finance.cod_collection c
                        JOIN finance.cod_collection_item i ON i.collection_id=c.id
                        JOIN orders.delivery_attempt a ON a.id=i.delivery_attempt_id
                          AND a.parcel_id=i.parcel_id AND a.accepted_pod_id=i.pod_id
                        WHERE c.obligation_id=o.id AND c.environment=o.environment AND a.shipment_id=s.id
                          AND c.received_vnd=o.amount_vnd AND c.cash_confirmed AND c.method='SIMULATED_CASH'
                          AND a.delivered_attested AND a.actor_id=c.courier_id)=2
                   AND (SELECT count(*) FROM finance.cod_collection WHERE obligation_id=o.id)=1
                """ : " AND NOT EXISTS (SELECT FROM orders.delivery_attempt WHERE shipment_id=s.id)";
        var policy = new JdbcTemplate(source).queryForObject("""
                SELECT s.quote_snapshot->'codSelection'->>'validFrom',
                       s.quote_snapshot->'codSelection'->>'validUntil', s.id, o.id, o.amount_vnd
                  FROM orders.pilot_shipment s JOIN finance.cod_obligation o ON o.shipment_id=s.id
                 WHERE s.id=? AND s.organization_id=o.organization_id AND s.quote_id=o.quote_id
                   AND o.revision=1 AND o.environment='TEST' AND o.currency='VND'
                   AND o.policy_version='BUSINESS_COD_CASH_V1'
                   AND s.quote_snapshot->'codSelection'->>'policyVersion'=o.policy_version
                   AND s.quote_snapshot->'codSelection'->>'environment'=o.environment
                   AND (s.quote_snapshot->'codSelection'->>'amountVnd')::bigint=o.amount_vnd
                """+phase,(rs,n)->new Original(rs.getObject(3,UUID.class),rs.getObject(4,UUID.class),
                        rs.getLong(5),Instant.parse(rs.getString(1)),Instant.parse(rs.getString(2))),shipmentId);
        return policy;
    }
}
