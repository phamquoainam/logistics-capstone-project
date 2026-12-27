package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.sql.Connection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** C only. No route planner or customer request can supply the recipient. */
public final class JdbcBusinessReturnHandoverReads implements ReturnHandoverReads {
    /** The issuer verifies the actual person and retains private Identity guards through commit.
     * Access.requireHandover independently binds V95.22, current physical proof and clearance. */
    @FunctionalInterface public interface VerifiedRecipient {
        UUID requireAccount(Object resource, Revision authorization);
    }

    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;
    private final JdbcBusinessReturnEligibility eligibility;
    private final VerifiedRecipient recipient;

    public JdbcBusinessReturnHandoverReads(DataSource source, String environment, BooleanSupplier enabled,
            JdbcBusinessReturnEligibility eligibility, VerifiedRecipient recipient) {
        if (!"TEST".equals(environment)) throw denied();
        this.source=Objects.requireNonNull(source);
        this.enabled=Objects.requireNonNull(enabled);
        this.eligibility=Objects.requireNonNull(eligibility);
        this.recipient=Objects.requireNonNull(recipient);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public <T> T read(Access access, Revision authorization, Function<View,T> projection) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw denied();
        try {
            var owner=Thread.currentThread();
            var connection=holder.getConnection();
            Runnable bound=()->{
                if (Thread.currentThread()!=owner || !enabled.getAsBoolean()
                        || !TransactionSynchronizationManager.isActualTransactionActive()
                        || !TransactionSynchronizationManager.isSynchronizationActive()
                        || TransactionSynchronizationManager.getResource(source)!=holder
                        || holder.isRollbackOnly() || holder.getConnection()!=connection) throw denied();
                try {
                    if (connection.getAutoCommit() || connection.isReadOnly()
                            || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED) throw denied();
                } catch (java.sql.SQLException failure) { throw denied(); }
            };
            bound.run();
            if (authorization.version()!=2) throw denied();
            access.requireCurrent(holder,authorization);
            bound.run();
            var original=lock(jdbc,authorization);
            Runnable verify=()->{
                bound.run();
                if (!original.equals(load(jdbc,authorization))) throw denied();
            };
            verify.run();
            access.requireCurrent(holder,authorization);
            var account=recipient.requireAccount(holder,authorization);
            var decision=new Decision(authorization,original.booking(),original.parcels());
            var current=new Current(decision,new Recipient(account,original.booking().sender()));
            eligibility.guard(holder,original.booking().shipmentId(),original.requester());
            var value=ReturnHandoverView.project(holder,authorization,access,current,()->{
                verify.run();
                if (!account.equals(recipient.requireAccount(holder,authorization))) throw denied();
                bound.run();
            },projection);
            bound.run();
            // Do not retain the public Access, Identity callback or View beyond projection.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw denied();
                    verify.run();
                }
            });
            return value;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    // Shared with the TEST-only transit check. No recipient is inferred from an approved trip.
    static Proof lock(JdbcTemplate jdbc,Revision authorization) {
        if (authorization.version()!=2) throw denied();
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||?::text,0))",
                (rs,n)->0,authorization.id());
        var original=load(jdbc,authorization);
        // PostgreSQL UUID order, identical to the routing reader. Take a fresh snapshot after waiting.
        for (var parcel:original.parcels()) {
            jdbc.query("SELECT pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||?::text,0))",
                    (rs,n)->0,parcel.parcelId());
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||?::text,0))",
                    (rs,n)->0,parcel.parcelId());
        }
        return original;
    }

    record Proof(UUID revision, UUID requester, Booking booking, List<Binding> parcels) {
        @Override public String toString() { return "ReturnProof[redacted]"; }
    }

    // Keep the sender and original receipt bound to the approved action in both route and handover reads.
    static final String ORIGINAL_BOOKING = """
              AND ((s.owner_type='BUSINESS' AND s.organization_preparation_id=a.source_ref
                AND s.organization_preparation_version=a.source_version
                AND s.quote_snapshot->>'organizationId'=s.organization_id::text
                AND s.quote_snapshot->>'facilityId'=s.facility_id::text
                AND s.quote_snapshot->>'preparationId'=s.organization_preparation_id::text
                AND s.quote_snapshot->>'preparationVersion'=s.organization_preparation_version::text
                AND EXISTS (SELECT FROM orders.organization_booking_receipt b
                  WHERE b.target_id=s.id AND b.operation_key=a.current_booking_ref
                    AND b.organization_id=s.organization_id AND b.facility_id=s.facility_id
                    AND b.preparation_id=a.source_ref AND b.quote_id=s.quote_id))
              OR (s.owner_type='PERSONAL' AND s.owner_id=a.requester_id
                AND s.organization_id IS NULL AND s.facility_id IS NULL
                AND s.draft_id=a.source_ref AND s.draft_version=a.source_version
                AND s.quote_snapshot->>'accountId'=s.owner_id::text
                AND s.quote_snapshot->>'draftId'=s.draft_id::text
                AND s.quote_snapshot->>'draftVersion'=s.draft_version::text
                AND EXISTS (SELECT FROM orders.pilot_booking_receipt b
                  WHERE b.shipment_id=s.id AND b.owner_id=s.owner_id AND b.operation_key=a.current_booking_ref
                    AND b.draft_id=s.draft_id AND b.draft_version=s.draft_version AND b.quote_id=s.quote_id)))
              AND s.quote_snapshot->>'id'=s.quote_id::text AND s.quote_snapshot->>'consumedBy'=s.id::text
            """;

    static Proof load(JdbcTemplate jdbc,Revision ref) {
        return jdbc.query("""
                SELECT a.revision_id,a.requester_id,a.source_ref,a.source_version,a.shipment_id,s.quote_id,
                       s.owner_type,s.owner_id,s.organization_id,s.facility_id,a.origin_ref,a.origin_version,i.parcel_id
                FROM orders.shipment_action_revision a
                JOIN orders.shipment_action_revision p ON p.action_id=a.action_id AND p.revision=1
                JOIN orders.shipment_action_item i ON i.revision_id=a.revision_id AND i.shipment_id=a.shipment_id
                JOIN orders.shipment_action_item j ON j.revision_id=p.revision_id AND j.parcel_id=i.parcel_id
                  AND j.restriction_revision=i.restriction_revision AND i.previous_decision_ref=j.revision_id
                JOIN orders.pilot_shipment s ON s.id=a.shipment_id AND s.booking_state='CONFIRMED'
                JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.consumed_by=s.id AND q.owner_type=s.owner_type
                JOIN orders.delivery_restriction_revision r ON r.parcel_id=i.parcel_id AND r.shipment_id=i.shipment_id
                  AND r.revision=i.restriction_revision AND r.booking_operation_key=a.current_booking_ref
                JOIN orders.terminal_delivery_revision t ON t.parcel_id=i.parcel_id AND t.shipment_id=i.shipment_id
                  AND t.booking_operation_key=a.current_booking_ref
                JOIN orders.terminal_delivery_source ts ON ts.reference=t.source_reference AND ts.environment='TEST'
                  AND ts.schema_version='TERMINAL_DELIVERY_SOURCE_1'
                  AND ts.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND ts.policy_version='1'
                WHERE a.action_id=? AND a.revision=2 AND a.decision='APPROVED' AND a.kind='RETURN'
                  AND a.origin_kind='DROP_OFF' AND a.actor_id<>a.requester_id
                  AND p.decision='REQUESTED' AND p.reason_code='FAILED_DELIVERY' AND p.actor_id=p.requester_id
                  AND (p.shipment_id,p.kind,p.requester_id,p.current_booking_ref,p.source_ref,p.source_version,
                       p.origin_kind,p.origin_ref,p.origin_version) =
                      (a.shipment_id,a.kind,a.requester_id,a.current_booking_ref,a.source_ref,a.source_version,
                       a.origin_kind,a.origin_ref,a.origin_version)
                  AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND i.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND r.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND t.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND ts.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND q.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND to_jsonb(q)->>'cod_selection' IS NULL AND to_jsonb(q)->>'pickup_selection' IS NULL
                  AND length(trim(q.drop_off_code))>0 AND i.handback_receipt_ref IS NOT NULL
                  AND i.handback_receipt_ref<>'00000000-0000-0000-0000-000000000000'::uuid
                  AND r.policy_reference='M3-OPS09A-LOCAL-20261204' AND r.policy_version='1'
                  AND r.restriction_disposition='CLEAR' AND r.hold_disposition='CLEAR'
                  AND r.cancellation_disposition='CLEAR' AND r.return_disposition='CLEAR'
                  AND t.observation='NONE' AND t.revision=1
                  AND (SELECT count(*) FROM orders.pilot_parcel x WHERE x.shipment_id=s.id)=2
                  AND (SELECT count(*) FROM orders.shipment_action_item x WHERE x.revision_id=p.revision_id)=2
                  AND (SELECT count(*) FROM orders.shipment_action_item x WHERE x.revision_id=a.revision_id)=2
                  AND NOT EXISTS (SELECT FROM orders.shipment_action_revision n WHERE n.action_id=a.action_id AND n.revision>2)
                  AND NOT EXISTS (SELECT FROM orders.delivery_restriction_revision n WHERE n.parcel_id=i.parcel_id AND n.revision>r.revision)
                  AND NOT EXISTS (SELECT FROM orders.terminal_delivery_revision n WHERE n.parcel_id=i.parcel_id AND n.revision>t.revision)
                  AND NOT EXISTS (SELECT FROM orders.delivery_attempt d WHERE d.parcel_id=i.parcel_id)
                  AND NOT EXISTS (SELECT FROM orders.delivery_pod_evidence e WHERE e.parcel_id=i.parcel_id)
                """ + ORIGINAL_BOOKING + """
                ORDER BY i.parcel_id
                """,rs->{
            if (!rs.next()) throw denied();
            var revision=rs.getObject("revision_id",UUID.class);
            var requester=rs.getObject("requester_id",UUID.class);
            var shipment=rs.getObject("shipment_id",UUID.class);
            var booking=new Booking(new Revision(rs.getObject("source_ref",UUID.class),rs.getLong("source_version")),
                    rs.getObject("quote_id",UUID.class),shipment,
                    "PERSONAL".equals(rs.getString("owner_type")) ? new Personal(rs.getObject("owner_id",UUID.class))
                            : new Business(rs.getObject("organization_id",UUID.class),rs.getObject("facility_id",UUID.class)),
                    new DropOff(new Revision(rs.getObject("origin_ref",UUID.class),rs.getLong("origin_version"))));
            var first=new Binding(rs.getObject("parcel_id",UUID.class),shipment);
            if (!rs.next() || !revision.equals(rs.getObject("revision_id",UUID.class))) throw denied();
            var second=new Binding(rs.getObject("parcel_id",UUID.class),shipment);
            if (first.equals(second) || rs.next()) throw denied();
            return new Proof(revision,requester,booking,List.of(first,second));
        },ref.id());
    }

    private static IllegalStateException denied(){return new IllegalStateException("RETURN_HANDOVER_UNAVAILABLE");}
}
