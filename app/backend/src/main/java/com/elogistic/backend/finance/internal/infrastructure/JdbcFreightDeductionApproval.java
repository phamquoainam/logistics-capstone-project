package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.FreightAdjustmentAccess;
import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess.Action;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess.Assignment;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess.Binding;
import com.elogistic.backend.finance.api.SettlementFreight;
import com.elogistic.backend.finance.internal.domain.SettlementStatement;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.Control;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.Allocation;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.Decision;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.Period;
import java.time.LocalDate;
import java.time.ZoneId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** DEC-19 approval only. No default provider, posting, payout or change to the Booking obligation. */
final class JdbcFreightDeductionApproval {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final Balances balances;
    private final IndependentReview independent;
    private final SettlementStatement.Results results;

    /** Sole Finance source for new Business COD TEST cohorts. Under the same transaction it
     * must prove eligible period membership and lock the original receipt, complete payment,
     * adjustment, deduction and dispute history, restrictions and policy through commit.
     * It authenticates the same independent reviewer on two distinct receipts
     * and checks the complete roster (collection,
     * remittance, count, close, deduction and payout) by underlying person, including
     * aliases. Unknown coverage is unavailable, including when no payments were found. */
    interface Balances {
        Balance locked(Object resource, Binding document, Review review);
    }

    /** Identity pins the underlying people and the finite duty through commit. No key until PAYOUT. */
    @FunctionalInterface
    interface IndependentReview {
        void requireCurrent(Object resource, UUID organization, Checks checks,
                            Optional<CodSettlementAccess.Assignment> payer);
    }

    record Review(UUID sourceReceipt, long revision) {
        Review {
            if (!valid(sourceReceipt) || revision<1) throw unavailable();
        }
        @Override public String toString() { return "FreightReview[redacted]"; }
    }

    /** Each role must be proven independently before deduplicating accounts for Identity.
     * The planned payout duty is pinned by the locked source, never selected by the caller. */
    record Roster(UUID collector, UUID submitter, UUID cashier, UUID closer, UUID deductionApprover,
                  UUID payer, UUID payoutAssignment, long payoutVersion) {
        Roster {
            if (!valid(collector) || !valid(submitter) || !valid(cashier) || !valid(closer)
                    || !valid(deductionApprover) || !valid(payer) || !valid(payoutAssignment)
                    || payoutVersion < 1) throw unavailable();
            if (cashier.equals(submitter) || cashier.equals(collector)) throw new SecurityException();
        }
        java.util.Set<UUID> participants() {
            return java.util.Set.copyOf(java.util.List.of(collector,submitter,cashier,closer,deductionApprover,payer));
        }
        void requirePayer(com.elogistic.backend.finance.api.CodSettlementAccess.Assignment issued,UUID organization) {
            if (issued == null || !payer.equals(issued.actorId()) || !payoutAssignment.equals(issued.assignmentId())
                    || payoutVersion != issued.version() || !organization.equals(issued.operation().organization())
                    || issued.operation().action()!=com.elogistic.backend.finance.api.CodSettlementAccess.Action.PAYOUT)
                throw new SecurityException();
        }
        @Override public String toString() { return "FreightRoster[redacted]"; }
    }

    /** Private source binding, never supplied by the HTTP caller. The two results stay separate. */
    record Checks(Review controls, UUID controlReviewer, UUID balanceReviewer, Roster roster) {
        Checks {
            if (controls==null || !valid(controlReviewer) || !controlReviewer.equals(balanceReviewer)
                    || roster==null)
                throw unavailable();
        }
        @Override public String toString() { return "FreightChecks[redacted]"; }
    }

    record Balance(UUID organization, UUID shipment, UUID obligation, UUID quote, Review review,
                   UUID period, LocalDate businessDate, ZoneId zone,
                   long chargeVnd, long paidVnd, long deductedVnd, long requestedVnd, String reason, Control control,
                   Checks checks) {
        Balance {
            if (!valid(organization) || !valid(shipment) || !valid(obligation) || !valid(quote) || review==null
                    || checks==null || review.sourceReceipt().equals(checks.controls().sourceReceipt())
                    || !valid(period) || businessDate==null || zone==null
                    || chargeVnd<1 || paidVnd<0 || paidVnd>chargeVnd || deductedVnd<0 || deductedVnd>chargeVnd-paidVnd
                    || requestedVnd<1 || requestedVnd!=chargeVnd-paidVnd-deductedVnd
                    || reason==null || !reason.matches("[A-Z][A-Z0-9_]{0,63}") || control!=Control.CLEAR)
                throw unavailable();
        }
        @Override public String toString() { return "FreightBalance[redacted]"; }
    }

    record Receipt(UUID id, long revision, long approvedVnd) {
        Receipt {
            if (!valid(id) || revision<1 || approvedVnd<1) throw unavailable();
        }
        @Override public String toString() { return "FreightApproval[redacted]"; }
    }

    JdbcFreightDeductionApproval(DataSource source,String environment,SettlementStatement.Results results,
                                 IndependentReview independent,Balances balances) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.independent=Objects.requireNonNull(independent);
        this.results=Objects.requireNonNull(results);
        this.source=Objects.requireNonNull(source);
        this.balances=Objects.requireNonNull(balances);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    Receipt approve(FreightAdjustmentAccess access,Binding document,Review review) {
        return execute(access,document,review,Action.APPROVE).orElseThrow(JdbcFreightDeductionApproval::unavailable);
    }

    Optional<Receipt> receipt(FreightAdjustmentAccess access,Binding document,Review review) {
        return execute(access,document,review,Action.RECEIPT);
    }

    private Optional<Receipt> execute(FreightAdjustmentAccess access,Binding document,Review review,Action action) {
        if (access==null || document==null || document.action()!=action || review==null) throw new SecurityException();
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw unavailable();
        var connection=holder.getConnection();
        var owner=Thread.currentThread();
        Runnable bound=() -> JdbcSettlementPeriod.requireBound(source,holder,connection,owner);
        bound.run();
        var duty=access.requireCurrent(holder,document);
        if (duty==null || !document.equals(duty.binding())) throw new SecurityException();
        Runnable authorize=() -> {
            bound.run();
            if (!duty.equals(access.requireCurrent(holder,document))) throw new SecurityException();
            bound.run();
        };
        bound.run();
        JdbcSettlementPeriod.lockOrganization(jdbc,document.organization(),action==Action.APPROVE);
        authorize.run();
        var prior=original(duty,review);
        authorize.run();
        if (prior.isPresent() || action==Action.RECEIPT) return prior;
        var original=JdbcFreightDeductionReview.readOriginal(jdbc,document);
        var balance=balances.locked(holder,document,review);
        authorize.run();
        if (balance==null || !balance.organization().equals(document.organization())
                || !balance.shipment().equals(document.shipment()) || !balance.obligation().equals(document.obligation())
                || !balance.review().equals(review) || !balance.quote().equals(original.quote())
                || balance.chargeVnd()!=original.bookedVnd()) throw unavailable();
        var eligible=eligible(balance,duty.actorId());
        independent.requireCurrent(holder,balance.organization(),balance.checks(),Optional.empty());
        bound.run();
        verifyHistory(balance);
        authorize.run();
        var receipt=new Receipt(UUID.randomUUID(),review.revision(),balance.requestedVnd());
        try {
            if (jdbc.update("""
                    INSERT INTO finance.freight_transaction(receipt_id,obligation_id,actor_id,operation_key,
                        content_digest,amount_vnd,currency,policy,organization_id,shipment_id,revision,charge_vnd,
                        paid_vnd,deducted_vnd,assignment_id,assignment_version,audit_id,source_receipt_ref,reason_code)
                    VALUES(?,?,?,?,?,?,'VND','DEC-19',?,?,?,?,?,?,?,?,?,?,?)
                    """,receipt.id(),document.obligation(),duty.actorId(),document.originalKey(),digest(document,review),
                    receipt.approvedVnd(),document.organization(),document.shipment(),receipt.revision(),balance.chargeVnd(),
                    balance.paidVnd(),balance.deductedVnd(),duty.assignmentId(),duty.version(),UUID.randomUUID(),
                    review.sourceReceipt(),balance.reason())!=1) throw unavailable();
            authorize.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    bound.run();
                    if (!balance.equals(balances.locked(holder,document,review))
                            || !eligible.equals(eligible(balance,duty.actorId()))) throw unavailable();
                    bound.run();
                }
            });
            return Optional.of(receipt);
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private Optional<Receipt> original(Assignment duty,Review review) {
        var doc=duty.binding();
        return jdbc.query("""
                SELECT receipt_id,actor_id,organization_id,shipment_id,obligation_id,revision,
                       source_receipt_ref,amount_vnd,content_digest,policy,
                       xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid) AS committed
                  FROM finance.freight_transaction WHERE operation_key=?
                """,rs -> {
            if (!rs.next()) return Optional.empty();
            if (!duty.actorId().equals(rs.getObject("actor_id",UUID.class))) throw new SecurityException();
            if (!"DEC-19".equals(rs.getString("policy"))
                    || !doc.organization().equals(rs.getObject("organization_id",UUID.class))
                    || !doc.shipment().equals(rs.getObject("shipment_id",UUID.class))
                    || !doc.obligation().equals(rs.getObject("obligation_id",UUID.class))
                    || !review.sourceReceipt().equals(rs.getObject("source_receipt_ref",UUID.class))
                    || review.revision()!=rs.getLong("revision")
                    || !MessageDigest.isEqual(digest(doc,review),rs.getBytes("content_digest")))
                throw new com.elogistic.backend.finance.api.FreightDeductionApprovals.Conflict();
            var result=new Receipt(rs.getObject("receipt_id",UUID.class),review.revision(),rs.getLong("amount_vnd"));
            if (!rs.getBoolean("committed") || rs.next()) throw unavailable();
            return Optional.of(result);
        },doc.originalKey());
    }

    private record Eligibility(Period period, Decision shipmentControl) {}

    // Check the source against committed FIN-04 facts, not a period supplied by the caller.
    // Issued receipts stay readable even after allocation, closure or a later hold.
    private Eligibility eligible(Balance balance,UUID approver) {
        var organization=balance.organization();
        var closed=JdbcSettlementPeriod.closed(jdbc,balance.zone(),organization,balance.businessDate());
        if (!closed.id().equals(balance.period())) throw unavailable();
        var item=closed.lines().stream().filter(l->l.shipment().equals(balance.shipment())).findFirst()
                .orElseThrow(JdbcFreightDeductionApproval::unavailable);
        var controls=JdbcSettlementPeriod.controls(jdbc,organization,closed.id(),closed.lines().size());
        var merchant=controls.get(Optional.empty());
        var current=controls.get(Optional.of(item.obligation()));
        if (merchant==null || current==null || merchant.state()!=Control.CLEAR || current.state()!=Control.CLEAR)
            throw unavailable();
        requireChecks(jdbc,balance,item.obligation(),approver);
        var period=new Period(organization,closed.id(),balance.businessDate(),closed.digest(),closed.lines(),
                closed.total(),merchant);
        if (JdbcSettlementJournal.allocations(jdbc,period).get(item.obligation())!=Allocation.UNALLOCATED)
            throw unavailable();
        return new Eligibility(period,current);
    }

    // The organization lock is held. Re-read the exact current obligation evidence
    // when consuming an approval as well as when issuing it. Never fall back to an older clear row.
    static void requireChecks(JdbcTemplate jdbc,Balance balance,UUID codObligation,UUID approver) {
        var reviewer=balance.checks().balanceReviewer();
        var controls=balance.checks().controls();
        var roster=balance.checks().roster();
        if (!roster.deductionApprover().equals(approver) || roster.participants().contains(reviewer))
            throw new SecurityException();
        var closers=jdbc.query("""
                SELECT p.actor_id
                  FROM finance.cod_reconciliation_period p
                  JOIN finance.cod_reconciliation_line l ON l.period_id=p.id
                  JOIN finance.cod_obligation booking ON booking.id=l.obligation_id
                       AND booking.organization_id=p.organization_id AND booking.shipment_id=l.shipment_id
                       AND booking.environment='TEST' AND booking.policy_version IN ('BUSINESS_COD_CASH_V1','PERSONAL_COD_CASH_V1')
                       AND booking.quote_id=? AND booking.booking_operation_key IS NOT NULL
                       AND booking.booking_operation_key<>CAST('00000000-0000-0000-0000-000000000000' AS uuid)
                  JOIN finance.cod_collection cash ON cash.id=l.collection_id
                       AND cash.obligation_id=l.obligation_id AND cash.environment='TEST'
                  JOIN finance.cod_remittance_request remit ON remit.id=l.request_id
                       AND remit.courier_id=cash.courier_id AND remit.environment=cash.environment
                  JOIN finance.cod_count_receipt tally ON tally.id=l.count_receipt_id
                       AND tally.request_id=remit.id AND tally.environment=cash.environment
                  JOIN finance.cod_control_revision c ON c.organization_id=p.organization_id
                       AND c.obligation_id=l.obligation_id
                 WHERE p.organization_id=? AND p.id=? AND l.shipment_id=? AND l.obligation_id=?
                   AND l.outcome='MATCHED' AND c.evidence_id=? AND c.evidence_version=? AND c.actor_id=?
                   AND cash.courier_id=? AND remit.courier_id=? AND tally.cashier_id=?
                   AND c.environment='TEST' AND c.policy_version='DEC-19'
                   AND NOT c.disputed AND NOT c.held AND NOT c.restricted
                   AND c.recorded_at<=clock_timestamp() AND c.valid_until>clock_timestamp()
                   AND c.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
                   AND NOT EXISTS (SELECT FROM finance.cod_control_revision newer
                       WHERE newer.organization_id=c.organization_id AND newer.obligation_id=c.obligation_id
                         AND newer.revision>c.revision)
                """,(rs,n)->rs.getObject(1,UUID.class),balance.quote(),balance.organization(),balance.period(),balance.shipment(),
                codObligation,controls.sourceReceipt(),controls.revision(),balance.checks().controlReviewer(),
                roster.collector(),roster.submitter(),roster.cashier());
        if (closers.size()!=1 || !valid(closers.getFirst())) throw unavailable();
        if (!roster.closer().equals(closers.getFirst())) throw new SecurityException();
    }

    private void verifyHistory(Balance balance) {
        // A reservation may survive a failed payout. Reconcile each prior deduction under
        // the same organization lock before accepting a reduced outstanding balance.
        jdbc.query("""
                SELECT a.receipt_id,a.revision,a.paid_vnd,a.deducted_vnd,a.amount_vnd,s.settlement_id,
                       a.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid) AS committed,
                       d.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid) AS allocated
                  FROM finance.freight_transaction a
                  LEFT JOIN finance.cod_settlement_deduction d ON d.evidence_id=a.receipt_id
                       AND d.charge_id=a.obligation_id AND d.evidence_version=a.revision
                       AND d.approved_vnd=a.amount_vnd AND d.charge_vnd=a.charge_vnd
                       AND d.paid_vnd=a.paid_vnd AND d.deducted_vnd=a.deducted_vnd
                  LEFT JOIN finance.cod_settlement s ON s.settlement_id=d.settlement_id
                       AND s.organization_id=a.organization_id
                 WHERE a.organization_id=? AND a.obligation_id=? AND a.policy='DEC-19' ORDER BY a.revision
                """,rs -> {
            long revision=1, deducted=0, paid=0;
            while (rs.next()) {
                if (!rs.getBoolean("committed") || !rs.getBoolean("allocated") || rs.getObject("settlement_id")==null
                        || rs.getLong("revision")!=revision || rs.getLong("deducted_vnd")!=deducted
                        || rs.getLong("paid_vnd")<paid) throw unavailable();
                requireDischarge(balance,rs.getObject("settlement_id",UUID.class),rs.getObject("receipt_id",UUID.class));
                paid=rs.getLong("paid_vnd");
                deducted=Math.addExact(deducted,rs.getLong("amount_vnd"));
                revision++;
            }
            if (revision!=balance.review().revision() || deducted!=balance.deductedVnd() || paid>balance.paidVnd())
                throw unavailable();
            return null;
        },balance.organization(),balance.obligation());
    }

    private void requireDischarge(Balance balance,UUID settlement,UUID evidence) {
        try {
            var prior=JdbcSettlementJournal.find(jdbc,balance.zone(),balance.organization(),null,settlement)
                    .orElseThrow(JdbcFreightDeductionApproval::unavailable);
            var history=JdbcSettlementHistory.project(prior,results);
            if (SettlementFreight.history(history).deductedVnd()==0
                    || history.deductions().stream().noneMatch(d -> d.evidence().equals(evidence)
                        && d.charge().equals(balance.obligation()))) throw unavailable();
        } catch (IllegalArgumentException inconsistentJournal) {
            throw unavailable();
        }
    }

    private static byte[] digest(Binding document,Review review) {
        String text="DEC-19/freight/v1|"+document.organization()+"|"+document.shipment()+"|"+document.obligation()
                +"|"+review.sourceReceipt()+"|"+review.revision();
        try { return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII)); }
        catch (NoSuchAlgorithmException cause) { throw new IllegalStateException(cause); }
    }

    private static boolean valid(UUID value) { return value!=null && !value.equals(new UUID(0,0)); }
    private static IllegalStateException unavailable() { return new IllegalStateException("FREIGHT_APPROVAL_UNAVAILABLE"); }
}
