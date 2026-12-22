package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.identity.api.customer.CustomerRecipientEligibility;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients;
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
public final class JdbcBusinessReturnEligibility {
    private record Boundary(String database,long firstTransaction) {}
    private record Subject(UUID shipment,UUID requester,UUID organization,UUID facility,UUID booking) {
        @Override public String toString() { return "ReturnSubject[redacted]"; }
    }
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final CustomerRecipientEligibility identities;
    private final BusinessWorkspaces merchants;
    private final ShipmentNoticeRecipients owners;
    private final BooleanSupplier exclusiveV38;
    private final Boundary boundary;
    private final UUID organization,facility,booking;

    /** Capture before the real Booking command, outside a transaction. Only a fresh isolated
     * PostgreSQL database with no XID wraparound is supported. Never derive coverage from emptiness. */
    public JdbcBusinessReturnEligibility(DataSource source, CustomerRecipientEligibility identities,
            BusinessWorkspaces merchants, ShipmentNoticeRecipients owners,
            UUID organization, UUID facility, UUID booking, BooleanSupplier exclusiveV38) {
        this.source=Objects.requireNonNull(source);
        this.identities=Objects.requireNonNull(identities);
        this.merchants=Objects.requireNonNull(merchants);
        this.owners=Objects.requireNonNull(owners);
        this.exclusiveV38=Objects.requireNonNull(exclusiveV38);
        this.organization=Objects.requireNonNull(organization);
        this.facility=Objects.requireNonNull(facility);
        this.booking=Objects.requireNonNull(booking);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        if (!exclusiveV38.getAsBoolean() || TransactionSynchronizationManager.isActualTransactionActive())
            throw blocked();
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
    public void requireEligible(Object resource,Revision action,List<Handback> proof) {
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
            if (actual.size()!=ids.size() || !ids.containsAll(actual)) throw blocked();
            guard(holder,shipment,requester);
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    /** TEST C only. Call inside the issued trip transaction with the committed TRIP_CREATE binding.
     * Dispatch separately verifies V95.23, routing, live duties, scans and the custody chain. */
    public void requireApproved(Object resource, Revision action, UUID shipment, List<UUID> parcels) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw blocked();
        try {
            if (resource!=holder || !exclusiveV38.getAsBoolean() || holder.isRollbackOnly()
                    || !TransactionSynchronizationManager.isActualTransactionActive()
                    || !TransactionSynchronizationManager.isSynchronizationActive()
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || action.version()!=2 || parcels.size()!=2) throw blocked();
            var expected=Set.copyOf(parcels);
            if (expected.size()!=2) throw blocked();
            var proof=JdbcBusinessReturnHandoverReads.lock(jdbc,action);
            if (!proof.booking().shipmentId().equals(shipment) || proof.parcels().size()!=2
                    || proof.parcels().stream().anyMatch(p->!expected.contains(p.parcelId()))) throw blocked();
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
            if (thread!=Thread.currentThread() || !exclusiveV38.getAsBoolean()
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
        var subject=new Subject(shipment,Objects.requireNonNull(requester),organization,facility,booking);
        requireBooking(subject);
        var owner=owners.initialOwnerReference(new ShipmentNoticeRecipients.Access() {
            public void requireCurrent(Object physical, UUID org) {
                bound.run();
                if (physical!=holder || !organization.equals(org)) throw blocked();
            }
            public boolean eligibleAccount(UUID account) { throw blocked(); }
        },organization).orElseThrow(JdbcBusinessReturnEligibility::blocked);
        var accounts=java.util.stream.Stream.of(requester,owner).distinct().toList();
        identities.read(new CustomerRecipientEligibility.References() {
            public void requireCurrent(Object physical) {
                bound.run();
                if (physical!=holder) throw blocked();
            }
            public void requireReferenced(UUID account) { if (!accounts.contains(account)) throw blocked(); }
        },accounts,view->{
            view.requireCurrent(holder);
            var held=view.subjects().stream().filter(CustomerRecipientEligibility.Subject::eligible)
                    .map(CustomerRecipientEligibility.Subject::accountId).collect(java.util.stream.Collectors.toUnmodifiableSet());
            if (held.size()!=accounts.size() || !held.containsAll(accounts)) throw blocked();
            // Identity owns an independent locked-subject recheck through commit. Do not
            // retain its expiring callback or the Merchant scope outside this block.
            var context=membership(subject,owner,held,bound);
            jdbc.query("SELECT pg_advisory_xact_lock(730022,1)",(rs,n)->0);
            jdbc.query("SELECT pg_advisory_xact_lock(730035,1)",(rs,n)->0);
            Runnable recheck=()->{
                bound.run();
                requireBooking(subject);
                if (!context.equals(membership(subject,owner,held,bound))) throw blocked();
                if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT NOT EXISTS (SELECT FROM orders.organization_claim_intake
                                            WHERE organization_id=? AND shipment_id=?)
                        """,Boolean.class,organization,shipment))) throw blocked();
                bound.run();
            };
            recheck.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw blocked();
                    recheck.run();
                }
            });
            return true;
        });
    }

    private BusinessWorkspaces.Context membership(Subject subject,UUID owner,Set<UUID> held,Runnable bound) {
        // BusinessWorkspaces takes the first lock (730023,1) in the same order as V38 intake.
        return merchants.inOrganization(new BusinessWorkspaces.Access() {
            public void requireCurrent() { bound.run(); }
            public UUID accountId() { bound.run(); return subject.requester(); }
            public boolean eligibleAccount(UUID value) {
                bound.run();
                if (!owner.equals(value)) throw blocked();
                return held.contains(value);
            }
        },subject.organization(),scope->{
            scope.requireCurrent();
            scope.requireActiveFacility(subject.facility());
            if (!organization.equals(scope.context().organizationId())
                    || !scope.permits("shipment.actions.manage",subject.facility())) throw blocked();
            return scope.context();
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
