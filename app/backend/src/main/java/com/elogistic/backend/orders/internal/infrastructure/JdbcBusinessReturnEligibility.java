package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.ReturnHandoverReads.OriginalRequester;
import com.elogistic.backend.orders.api.ReturnHandoverReads.RequesterAccess;
import com.elogistic.backend.orders.api.ReturnHandoverReads.DropOff;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Handback;
import java.sql.Connection;
import java.util.*;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** T14-ELIGIBILITY-1339. TEST fixture only. The isolated issuer must own the full new cohort
 * and all its dispute writers. No historical eligibility, customer login or role is issued here. */
public final class JdbcBusinessReturnEligibility implements com.elogistic.backend.orders.api.ReturnHandoverReads.Approval,
        com.elogistic.backend.orders.api.ReturnApprovals.Eligibility {
    private record Boundary(String database,long firstTransaction) {}
    /** Owner-managed TEST configuration captured before Booking; never accept it from HTTP. */
    public record Checkpoint(String database,long firstTransaction,UUID organization,UUID facility,UUID booking) {
        public Checkpoint {
            if(database==null || !database.matches("^(task_c_[a-f0-9]{32}|argopost_admin_uat_[a-f0-9]{12})$")
                    || firstTransaction<3 || firstTransaction>=4294967296L
                    || organization==null || facility==null || booking==null
                    || organization.equals(new UUID(0,0)) || facility.equals(new UUID(0,0)) || booking.equals(new UUID(0,0)))
                throw blocked();
        }
        @Override public String toString(){return "ReturnCoverageCheckpoint[redacted]";}
    }
    private record Subject(UUID shipment,UUID requester,UUID organization,UUID facility,UUID booking) {
        @Override public String toString() { return "ReturnSubject[redacted]"; }
    }
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final RequesterAccess requesters;
    private final BooleanSupplier coverageCurrent;
    private final PersonalReview personal;
    /** Digest-pinned independent TEST review. Only the two reviewed parcels may proceed. */
    public record PersonalReview(String database,long firstTransaction,UUID owner,UUID shipment,UUID booking,
                                 Set<UUID> parcels,UUID reviewer,String evidenceSha256) {
        public PersonalReview {
            parcels=Set.copyOf(parcels);
            if(database==null || !database.matches("^argopost_admin_uat_[a-f0-9]{12}$")
                    || firstTransaction<3 || firstTransaction>=4294967296L || parcels.size()!=2
                    || Set.of(owner,shipment,booking,reviewer).contains(new UUID(0,0))
                    || parcels.contains(new UUID(0,0)) || evidenceSha256==null
                    || !evidenceSha256.matches("[a-f0-9]{64}")) throw blocked();
        }
        @Override public String toString(){return "PersonalReturnReview[redacted]";}
    }
    public JdbcBusinessReturnEligibility(DataSource source,RequesterAccess requesters,PersonalReview review,
                                         BooleanSupplier reviewed) {
        this.source=Objects.requireNonNull(source);
        this.requesters=Objects.requireNonNull(requesters);
        this.personal=Objects.requireNonNull(review);
        this.booking=review.booking();
        this.organization=null;
        this.facility=null;
        this.boundary=new Boundary(review.database(),review.firstTransaction());
        this.coverageCurrent=Objects.requireNonNull(reviewed);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        if(!reviewed.getAsBoolean() || TransactionSynchronizationManager.isActualTransactionActive())throw blocked();
    }
    private final Boundary boundary;
    private final UUID organization,facility,booking;

    /** Capture before the real Booking command, outside a transaction. Only a fresh isolated
     * PostgreSQL database with no XID wraparound is supported. Never derive coverage from emptiness. */
    public JdbcBusinessReturnEligibility(DataSource source, RequesterAccess requesters,
            UUID organization, UUID facility, UUID booking, BooleanSupplier exclusiveV38) {
        this(source,requesters,organization,facility,booking,exclusiveV38,null);
    }

    /** Reuses the same pre-Booking source declaration after a TEST host restart; no new coverage. */
    public static JdbcBusinessReturnEligibility restore(DataSource source,RequesterAccess requesters,
            Checkpoint checkpoint,BooleanSupplier exclusiveV38) {
        Objects.requireNonNull(checkpoint);
        return new JdbcBusinessReturnEligibility(source,requesters,checkpoint.organization(),checkpoint.facility(),
                checkpoint.booking(),exclusiveV38,checkpoint);
    }
    public Checkpoint checkpoint() {
        if(personal!=null || !coverageCurrent.getAsBoolean())throw blocked();
        return new Checkpoint(boundary.database(),boundary.firstTransaction(),organization,facility,booking);
    }
    private JdbcBusinessReturnEligibility(DataSource source, RequesterAccess requesters,
            UUID organization, UUID facility, UUID booking, BooleanSupplier exclusiveV38,Checkpoint checkpoint) {
        this.source=Objects.requireNonNull(source);
        this.requesters=Objects.requireNonNull(requesters);
        this.coverageCurrent=Objects.requireNonNull(exclusiveV38);
        this.personal=null;
        this.organization=Objects.requireNonNull(organization);
        this.facility=Objects.requireNonNull(facility);
        this.booking=Objects.requireNonNull(booking);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        if (!exclusiveV38.getAsBoolean() || TransactionSynchronizationManager.isActualTransactionActive())
            throw blocked();
        if(checkpoint!=null) {
            if(!Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT current_database()=? AND pg_snapshot_xmax(pg_current_snapshot())::text::bigint>=?
                      AND pg_snapshot_xmax(pg_current_snapshot())::text::bigint<4294967296
                      AND EXISTS(SELECT FROM pg_trigger WHERE tgrelid='orders.organization_claim_intake'::regclass
                                 AND tgname='organization_claim_guard' AND tgenabled='O')
                    """,Boolean.class,checkpoint.database(),checkpoint.firstTransaction())))throw blocked();
            boundary=new Boundary(checkpoint.database(),checkpoint.firstTransaction());
            return;
        }
        boundary=jdbc.queryForObject("""
                SELECT current_database(),pg_snapshot_xmax(pg_current_snapshot())::text::bigint
                 WHERE current_database() ~ '^(task_c_[a-f0-9]{32}|argopost_admin_uat_[a-f0-9]{12})$'
                   AND NOT EXISTS (SELECT FROM orders.organization_booking_receipt
                                    WHERE organization_id=? AND operation_key=?)
                   AND EXISTS (SELECT FROM pg_trigger WHERE tgrelid='orders.organization_claim_intake'::regclass
                               AND tgname='organization_claim_guard' AND tgenabled='O')
                """,(rs,n)->new Boundary(rs.getString(1),rs.getLong(2)),organization,booking);
        if (boundary==null || boundary.firstTransaction()<3 || boundary.firstTransaction()>=4294967296L)
            throw blocked();
    }

    /** Only call inside the issued OPS review. T14_CURRENT independently checks the physical facts. */
    @Override public void requireEligible(Object resource,Revision action,List<Handback> proof) {
        if (!(resource instanceof ConnectionHolder holder)
                || resource!=TransactionSynchronizationManager.getResource(source)) throw blocked();
        try {
            if (action.version()!=1 || proof.isEmpty()) throw blocked();
            var shipment=proof.getFirst().parcel().shipmentId();
            var ids=new HashSet<UUID>();
            for (var h:proof) {
                if (!shipment.equals(h.parcel().shipmentId()) || !ids.add(h.parcel().parcelId())) throw blocked();
            }
            var requester=jdbc.queryForObject("""
                    SELECT a.requester_id FROM orders.shipment_action_revision a
                     WHERE a.action_id=? AND a.revision=1 AND a.shipment_id=? AND a.current_booking_ref=?
                       AND a.requester_id=a.actor_id AND a.decision='REQUESTED' AND a.kind='RETURN'
                       AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                       AND NOT EXISTS (SELECT FROM orders.shipment_action_revision r
                                        WHERE r.action_id=a.action_id AND r.revision>1)
                    """,UUID.class,action.id(),shipment,booking);
            var actual=jdbc.queryForList("""
                    SELECT i.parcel_id FROM orders.shipment_action_item i
                    JOIN orders.shipment_action_revision a ON a.revision_id=i.revision_id
                     WHERE a.action_id=? AND a.revision=1 AND i.shipment_id=?
                    """,UUID.class,action.id(),shipment);
            if (personal!=null && !personal.parcels().equals(ids)) throw blocked();
            if (actual.size()!=ids.size() || !ids.containsAll(actual)) throw blocked();
            guard(holder,shipment,requester);
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    /** TEST C only. Call inside the issued trip transaction with the committed TRIP_CREATE binding.
     * Dispatch separately verifies V95.23, routing, live duties, scans and the custody chain. */
    @Override public boolean approvedDropOffLeg(StationParcelReads.Access access,
            List<StationParcelReads.Binding> load, Revision destination) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || !TransactionSynchronizationManager.isActualTransactionActive() || holder.isRollbackOnly()) throw blocked();
        access.requireCurrent(holder);
        if (load.size()!=2 || !load.getFirst().shipmentId().equals(load.getLast().shipmentId())) return false;
        load.forEach(access::requireHeld);
        UUID shipment=load.getFirst().shipmentId();
        var actions=jdbc.query("""
                SELECT action_id,revision FROM orders.shipment_action_revision
                 WHERE shipment_id=? AND kind='RETURN' AND decision='APPROVED'
                """,(r,n)->new Revision(r.getObject(1,UUID.class),r.getLong(2)),shipment);
        if (actions.isEmpty()) return false;
        if (actions.size()!=1) throw blocked();
        var decision=approved(holder,actions.getFirst(),shipment,
                load.stream().map(StationParcelReads.Binding::parcelId).toList());
        if (!new DropOff(destination).equals(decision.booking().origin())) throw blocked();
        access.requireCurrent(holder);
        return true;
    }

    @Override public void requireApproved(Object resource, Revision action, UUID shipment, List<UUID> parcels) {
        if(parcels==null) {
            if(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)holder.setRollbackOnly();
            throw blocked();
        }
        approved(resource,action,shipment,parcels);
    }
    @Override public com.elogistic.backend.orders.api.ReturnHandoverReads.Decision approved(
            Object resource,Revision action,UUID shipment) {
        return approved(resource,action,shipment,null);
    }
    private com.elogistic.backend.orders.api.ReturnHandoverReads.Decision approved(
            Object resource,Revision action,UUID shipment,List<UUID> parcels) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw blocked();
        try {
            if (resource!=TransactionSynchronizationManager.getResource(source)
                    || !coverageCurrent.getAsBoolean() || holder.isRollbackOnly()
                    || !TransactionSynchronizationManager.isActualTransactionActive()
                    || !TransactionSynchronizationManager.isSynchronizationActive()
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || action.version()!=2 || parcels!=null && parcels.size()!=2) throw blocked();
            var expected=parcels==null?null:Set.copyOf(parcels);
            if (expected!=null && expected.size()!=2) throw blocked();
            var proof=JdbcBusinessReturnHandoverReads.lock(jdbc,action);
            if (!proof.booking().shipmentId().equals(shipment) || proof.parcels().size()!=2
                    || expected!=null && proof.parcels().stream().anyMatch(p->!expected.contains(p.parcelId()))) throw blocked();
            // Resolve the original requester from committed Orders facts, never the driver or planner.
            guard(holder,shipment,proof.requester());
            Runnable verify=()->{
                if (holder!=TransactionSynchronizationManager.getResource(source) || holder.isRollbackOnly()
                        || !proof.equals(JdbcBusinessReturnHandoverReads.load(jdbc,action))) throw blocked();
            };
            verify.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw blocked();
                    verify.run();
                }
            });
            return new com.elogistic.backend.orders.api.ReturnHandoverReads.Decision(action,proof.booking(),proof.parcels());
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    // Package-local so the V38 concurrency test needs neither a fake decision nor the OPS driver.
    void guard(ConnectionHolder holder,UUID shipment,UUID requester) {
        var thread=Thread.currentThread();
        var connection=holder.getConnection();
        Runnable bound=()->{
            if (thread!=Thread.currentThread() || !coverageCurrent.getAsBoolean()
                    || !TransactionSynchronizationManager.isActualTransactionActive()
                    || !TransactionSynchronizationManager.isSynchronizationActive()
                    || TransactionSynchronizationManager.getResource(source)!=holder
                    || holder.isRollbackOnly() || connection!=holder.getConnection()) throw blocked();
            try {
                if (connection.getAutoCommit() || connection.isReadOnly()
                        || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED) throw blocked();
            } catch (java.sql.SQLException failure) { throw blocked(); }
        };
        bound.run();
        if (personal!=null) {
            if(!personal.owner().equals(requester) || !personal.shipment().equals(shipment))throw blocked();
            requesters.requirePersonal(holder,new com.elogistic.backend.orders.api.ReturnHandoverReads.Personal(requester));
            Runnable verify=()->{
                bound.run();
                var actual=jdbc.queryForList("""
                        SELECT i.id FROM orders.pilot_booking_receipt b
                        JOIN orders.pilot_shipment s ON s.id=b.shipment_id AND s.owner_id=b.owner_id
                          AND s.draft_id=b.draft_id AND s.draft_version=b.draft_version AND s.quote_id=b.quote_id
                        JOIN orders.pilot_parcel i ON i.shipment_id=s.id
                        JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.consumed_by=s.id AND q.owner_type='PERSONAL'
                        WHERE current_database()=? AND pg_snapshot_xmax(pg_current_snapshot())::text::bigint<4294967296
                          AND b.operation_key=? AND s.id=? AND s.owner_id=? AND s.owner_type='PERSONAL'
                          AND s.booking_state='CONFIRMED' AND q.drop_off_code IS NOT NULL
                          AND to_jsonb(q)->>'cod_selection' IS NULL AND to_jsonb(q)->>'pickup_selection' IS NULL
                          AND b.xmin::text::bigint>=? AND s.xmin::text::bigint>=?
                          AND b.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                          AND s.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                        """,UUID.class,boundary.database(),booking,shipment,requester,
                        boundary.firstTransaction(),boundary.firstTransaction());
                if(actual.size()!=2 || !personal.parcels().equals(Set.copyOf(actual)))throw blocked();
                bound.run();
            };
            verify.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if(readOnly)throw blocked();
                    verify.run();
                }
            });
            return;
        }
        var subject=new Subject(shipment,Objects.requireNonNull(requester),organization,facility,booking);
        requireBooking(subject);
        requesters.requireCurrent(holder,new OriginalRequester(requester,organization,facility));
        jdbc.query("SELECT pg_advisory_xact_lock(730022,1)",(rs,n)->0);
        jdbc.query("SELECT pg_advisory_xact_lock(730035,1)",(rs,n)->0);
        Runnable recheck=()->{
            bound.run();requireBooking(subject);
            if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT NOT EXISTS (SELECT FROM orders.organization_claim_intake
                                        WHERE organization_id=? AND shipment_id=?)
                    """,Boolean.class,organization,shipment))) throw blocked();
            bound.run();
        };
        recheck.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if(readOnly)throw blocked();recheck.run();
            }
        });
    }

    private void requireBooking(Subject subject) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT current_database()=? AND pg_snapshot_xmax(pg_current_snapshot())::text::bigint < 4294967296
                  AND EXISTS (SELECT FROM orders.organization_booking_receipt b
                    JOIN orders.pilot_shipment s ON s.id=b.target_id AND s.organization_id=b.organization_id
                      AND s.facility_id=b.facility_id AND s.quote_id=b.quote_id
                      AND s.organization_preparation_id=b.preparation_id
                    JOIN pricing.pilot_quote q ON q.id=b.quote_id AND q.consumed_by=s.id
                    WHERE b.organization_id=? AND b.facility_id=? AND b.operation_key=? AND b.target_id=?
                      AND b.xmin::text::bigint>=? AND s.xmin::text::bigint>=?
                      AND b.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                      AND s.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                      AND s.owner_type='BUSINESS' AND s.booking_state='CONFIRMED'
                      AND to_jsonb(q)->>'cod_selection' IS NULL)
                """,Boolean.class,boundary.database(),subject.organization(),subject.facility(),subject.booking(),
                subject.shipment(),boundary.firstTransaction(),boundary.firstTransaction()))) throw blocked();
    }
    private static IllegalStateException blocked(){return new IllegalStateException("RETURN_ELIGIBILITY_UNAVAILABLE");}
}
