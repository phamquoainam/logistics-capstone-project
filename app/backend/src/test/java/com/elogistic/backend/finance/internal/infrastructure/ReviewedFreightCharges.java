package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.FreightAdjustmentAccess.Action;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess.Binding;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.Allocation;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.Deduction;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.Deductions;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.Period;
import com.elogistic.backend.finance.internal.infrastructure.JdbcFreightDeductionApproval.Balances;
import com.elogistic.backend.finance.internal.infrastructure.JdbcFreightDeductionApproval.IndependentReview;
import com.elogistic.backend.finance.internal.infrastructure.JdbcFreightDeductionApproval.Review;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Isolated E composition for matched shipments with approved outstanding freight.
 * The caller holds the organization lock. Only the Finance owner can attest complete history.
 * The normal settlement journal still checks membership, allocation and current controls.
 */
@TestConfiguration(proxyBeanMethods = false)
public final class ReviewedFreightCharges implements JdbcSettlementApproval.Charges {
    /** Test composition boundary. Neither the financial documents nor their contents leave Finance. */
    public record Participants(UUID organization, UUID controlReviewer, UUID balanceReviewer, UUID collector,
                               UUID submitter, UUID cashier, UUID closer, UUID deductionApprover, UUID payer,
                               UUID assignmentId, long version) {
        @Override public String toString() { return "Participants[redacted]"; }
    }

    @FunctionalInterface
    public interface PayoutReview {
        void requireCurrent(Object holder, Participants roles,
                            java.util.Optional<com.elogistic.backend.finance.api.CodSettlementAccess.Assignment> payer);
    }

    static IndependentReview bind(PayoutReview identity) {
        Objects.requireNonNull(identity);
        return (holder,organization,checks,payer) -> {
            var r=checks.roster();
            identity.requireCurrent(holder,new Participants(organization,checks.controlReviewer(),checks.balanceReviewer(),
                    r.collector(),r.submitter(),r.cashier(),r.closer(),r.deductionApprover(),r.payer(),
                    r.payoutAssignment(),r.payoutVersion()),payer);
        };
    }

    private final DataSource source;
    private final Balances balances;
    private final IndependentReview independent;
    private final JdbcTemplate jdbc;

    public ReviewedFreightCharges(DataSource source, Environment env, List<Balances> candidates,
                                  List<PayoutReview> reviewers) {
        if (!SettlementTestConfiguration.enabled(env) || candidates.size()!=1 || reviewers.size()!=1) throw unavailable();
        independent=bind(reviewers.getFirst());
        this.source=Objects.requireNonNull(source);
        var owner=Objects.requireNonNull(candidates.getFirst());
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        // Both approval and consumption already hold the organization lock and re-read
        // balances before commit. Never substitute these receipts for the live owner.
        balances=(resource,document,review) -> {
            if (!(resource instanceof ConnectionHolder holder)) throw unavailable();
            var connection=holder.getConnection();
            var thread=Thread.currentThread();
            JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
            var value=owner.locked(resource,document,review);
            JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
            if (value==null) throw unavailable();
            requireReviewPair(jdbc,value);
            return value;
        };
    }

    /** V98.7 uses the COD obligation. Tie it to the separate freight obligation by
     * organization, shipment and original quote. The BALANCE row id is immutable,
     * independent of the successive freight approval numbers. */
    static void requireReviewPair(JdbcTemplate jdbc,JdbcFreightDeductionApproval.Balance value) {
        var checks=value.checks();
        var control=checks.controls();
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM finance.cod_obligation o
                    JOIN finance.pilot_shipping_obligation f ON f.organization_id=o.organization_id
                         AND f.shipment_id=o.shipment_id AND f.quote_id=o.quote_id
                    JOIN finance.cod_review_evidence b ON b.obligation_id=o.id AND b.kind='BALANCE'
                         AND b.shipment_id=o.shipment_id AND b.organization_id=o.organization_id
                    JOIN finance.cod_review_evidence c ON c.obligation_id=o.id AND c.kind='CONTROL'
                         AND c.shipment_id=b.shipment_id AND c.organization_id=b.organization_id
                         AND c.revision=b.revision-1 AND c.business_date=b.business_date AND c.actor_id=b.actor_id
                    JOIN finance.cod_review_evidence h ON h.obligation_id=o.id AND h.kind='COVERAGE'
                         AND h.revision=1 AND h.shipment_id=b.shipment_id AND h.organization_id=b.organization_id
                    WHERE o.organization_id=? AND o.shipment_id=? AND o.quote_id=? AND f.id=?
                      AND o.environment='TEST' AND o.policy_version='BUSINESS_COD_CASH_V1'
                      AND b.id=? AND b.source_version=? AND b.business_date=? AND b.actor_id=? AND c.source_id=? AND c.source_version=?
                      AND b.charge_vnd=f.amount_vnd AND b.charge_vnd=? AND b.paid_vnd=? AND b.deducted_vnd=?
                      AND NOT c.disputed AND NOT c.held AND NOT c.restricted
                      AND c.valid_until>clock_timestamp() AND b.valid_until>clock_timestamp()
                      AND h.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
                      AND c.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
                      AND b.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
                      AND NOT EXISTS (SELECT 1 FROM finance.cod_review_evidence later
                                      WHERE later.obligation_id=o.id AND later.revision>b.revision))
                """,Boolean.class,value.organization(),value.shipment(),value.quote(),value.obligation(),
                value.review().sourceReceipt(),value.review().revision(),value.businessDate(),checks.balanceReviewer(),control.sourceReceipt(),
                control.revision(),value.chargeVnd(),value.paidVnd(),value.deductedVnd()))) throw unavailable();
    }

    @Bean JdbcFreightDeductionApproval freightApproval(JdbcSimulatedPayoutReceipts receipts) {
        return new JdbcFreightDeductionApproval(source,"TEST",receipts,independent,balances);
    }

    /** Existing owner service and transaction, not a second approval engine. */
    @Bean com.elogistic.backend.finance.api.FreightDeductionApprovals freightApprovalCommands(JdbcFreightDeductionApproval owner){
        return new com.elogistic.backend.finance.api.FreightDeductionApprovals(){
            private JdbcFreightDeductionApproval.Review original(Review review){
                return new JdbcFreightDeductionApproval.Review(review.id(),review.revision());
            }
            private Receipt project(JdbcFreightDeductionApproval.Receipt receipt){
                return new Receipt(receipt.id(),receipt.revision(),receipt.approvedVnd());
            }
            public Receipt approve(com.elogistic.backend.finance.api.FreightAdjustmentAccess access,Binding binding,Review review){
                return project(owner.approve(access,binding,original(review)));
            }
            public java.util.Optional<Receipt> receipt(com.elogistic.backend.finance.api.FreightAdjustmentAccess access,Binding binding,Review review){
                return owner.receipt(access,binding,original(review)).map(this::project);
            }
        };
    }

    /** Explicit E reader. Only committed independently verified documents supply
     * amounts and controls; Booking UNPAID and absent rows never establish either. */
    public static void installCommittedBalances(org.springframework.context.ConfigurableApplicationContext host,
            UUID shipment,Participants planned){
        installCommittedBalances(host,java.util.Map.of(shipment,planned));
    }

    public static void installCommittedBalances(org.springframework.context.ConfigurableApplicationContext host,
            java.util.Map<UUID,Participants> roster){
        var beans=host.getBeanFactory();
        if(host.isActive() || !SettlementTestConfiguration.enabled(host.getEnvironment())
                || !(beans.getSingleton("dataSource") instanceof DataSource source)
                || beans.getBeanNamesForType(Balances.class,true,false).length!=0)
            throw unavailable();
        var planned=java.util.Map.copyOf(roster);
        if(planned.isEmpty() || planned.values().stream().map(Participants::organization).distinct().count()!=1)
            throw unavailable();
        beans.registerSingleton("committedEReviewBalances",committedBalances(source,planned));
    }

    static Balances committedBalances(DataSource source,UUID shipment,Participants planned) {
        return committedBalances(source,java.util.Map.of(shipment,planned));
    }

    private static Balances committedBalances(DataSource source,java.util.Map<UUID,Participants> roster) {
        Objects.requireNonNull(source);
        var jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        return (resource,document,review)->{
            if(!(resource instanceof ConnectionHolder holder))throw unavailable();
            var connection=holder.getConnection();var thread=Thread.currentThread();
            JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
            var planned=roster.get(document.shipment());
            if(planned==null || !planned.organization().equals(document.organization()))
                throw new SecurityException();
            if(review==null || review.revision()!=1)throw unavailable();
            JdbcSettlementPeriod.lockOrganization(jdbc,document.organization(),false);
            var captured=committedBalance(jdbc,document,review,planned);
            requireReviewPair(jdbc,captured);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void beforeCommit(boolean readOnly){
                    JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
                    if(readOnly || !captured.equals(committedBalance(jdbc,document,review,planned)))throw unavailable();
                    requireReviewPair(jdbc,captured);
                }
            });
            return captured;
        };
    }

    private static JdbcFreightDeductionApproval.Balance committedBalance(JdbcTemplate jdbc,Binding document,
            Review review,Participants planned){
        var rows=jdbc.query("""
            SELECT f.quote_id,f.amount_vnd,b.paid_vnd,b.deducted_vnd,
                   b.actor_id balance_reviewer,c.actor_id control_reviewer,c.source_id control_document,
                   c.source_version,p.id period_id,p.business_date,p.zone_id,cash.courier_id collector,
                   remit.courier_id submitter,tally.cashier_id cashier,p.actor_id closer
              FROM finance.pilot_shipping_obligation f
              JOIN finance.cod_obligation o ON o.organization_id=f.organization_id
                   AND o.shipment_id=f.shipment_id AND o.quote_id=f.quote_id
              JOIN finance.cod_review_evidence b ON b.obligation_id=o.id AND b.kind='BALANCE'
                   AND b.organization_id=o.organization_id AND b.shipment_id=o.shipment_id
              JOIN finance.cod_review_evidence c ON c.obligation_id=o.id AND c.kind='CONTROL'
                   AND c.organization_id=b.organization_id AND c.shipment_id=b.shipment_id
                   AND c.revision=b.revision-1 AND c.actor_id=b.actor_id AND c.business_date=b.business_date
              JOIN finance.cod_reconciliation_line l ON l.obligation_id=o.id AND l.shipment_id=o.shipment_id
              JOIN finance.cod_reconciliation_period p ON p.id=l.period_id AND p.organization_id=o.organization_id
                   AND p.business_date=b.business_date AND p.zone_id='Asia/Ho_Chi_Minh'
              JOIN finance.cod_collection cash ON cash.id=l.collection_id AND cash.obligation_id=o.id
              JOIN finance.cod_remittance_request remit ON remit.id=l.request_id AND remit.courier_id=cash.courier_id
              JOIN finance.cod_count_receipt tally ON tally.id=l.count_receipt_id AND tally.request_id=remit.id
             WHERE f.id=? AND f.organization_id=? AND f.shipment_id=? AND b.id=? AND b.source_version=?
               AND f.owner_type='BUSINESS' AND f.currency='VND' AND f.policy_version='BR13-BUSINESS-LOCAL-01'
               AND f.payer='SENDER' AND f.method='CASH_ON_HANDOVER' AND f.state='UNPAID'
               AND o.environment='TEST' AND o.policy_version='BUSINESS_COD_CASH_V1' AND o.currency='VND'
               AND b.environment='TEST' AND b.policy_version='DEC-19'
               AND c.environment='TEST' AND c.policy_version='DEC-19'
               AND NOT c.disputed AND NOT c.held AND NOT c.restricted
               AND cash.environment='TEST' AND remit.environment='TEST' AND tally.environment='TEST'
               AND l.outcome='MATCHED' AND p.revision=1 AND p.policy_version='DEC-19'
               AND p.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
               AND l.expected_vnd=o.amount_vnd AND l.collected_vnd=l.expected_vnd AND l.accepted_vnd=l.expected_vnd
             LIMIT 2
            """,(r,n)->{
                var actual=new Participants(document.organization(),r.getObject("control_reviewer",UUID.class),
                        r.getObject("balance_reviewer",UUID.class),r.getObject("collector",UUID.class),
                        r.getObject("submitter",UUID.class),r.getObject("cashier",UUID.class),r.getObject("closer",UUID.class),
                        planned.deductionApprover(),planned.payer(),planned.assignmentId(),planned.version());
                if(!planned.equals(actual))throw unavailable();
                var roster=new JdbcFreightDeductionApproval.Roster(actual.collector(),actual.submitter(),actual.cashier(),
                        actual.closer(),actual.deductionApprover(),actual.payer(),actual.assignmentId(),actual.version());
                var checks=new JdbcFreightDeductionApproval.Checks(new Review(r.getObject("control_document",UUID.class),
                        r.getLong("source_version")),actual.controlReviewer(),actual.balanceReviewer(),roster);
                long charge=r.getLong("amount_vnd"),paid=r.getLong("paid_vnd"),deducted=r.getLong("deducted_vnd");
                return new JdbcFreightDeductionApproval.Balance(document.organization(),document.shipment(),document.obligation(),
                        r.getObject("quote_id",UUID.class),review,r.getObject("period_id",UUID.class),
                        r.getDate("business_date").toLocalDate(),java.time.ZoneId.of(r.getString("zone_id")),charge,paid,deducted,
                        Math.subtractExact(Math.subtractExact(charge,paid),deducted),"OUTSTANDING_FREIGHT",
                        com.elogistic.backend.finance.internal.domain.SettlementCalculation.Control.CLEAR,checks);
            },document.obligation(),document.organization(),document.shipment(),review.sourceReceipt(),review.revision());
        if(rows.size()!=1)throw unavailable();
        return rows.getFirst();
    }

    @Override public Deductions current(Object resource, Period period, UUID reservedBy,
            java.util.Optional<com.elogistic.backend.finance.api.CodSettlementAccess.Assignment> payer) {
        if (!(resource instanceof ConnectionHolder holder) || TransactionSynchronizationManager.getResource(source)!=holder
                || period==null || period.matched().isEmpty()) throw unavailable();
        // A new shipment hold after close excludes both its COD and its freight.
        // The journal independently checks the same controls and reservations at commit.
        var controls=JdbcSettlementPeriod.controls(jdbc,period.organization(),period.id(),period.matched().size());
        var lines = new java.util.ArrayList<Deduction>();
        for (var item : period.matched()) {
            var current=controls.get(java.util.Optional.of(item.obligation()));
            if(current==null)throw unavailable();
            if(current.state()==com.elogistic.backend.finance.internal.domain.SettlementCalculation.Control.BLOCKED) continue;
            lines.add(currentLine(holder,period,item.shipment(),item.obligation(),reservedBy,payer));
        }
        return new Deductions(period.organization(),period.id(),List.copyOf(lines));
    }

    private Deduction currentLine(ConnectionHolder holder, Period period, UUID shipment, UUID obligation,
            UUID reservedBy, java.util.Optional<com.elogistic.backend.finance.api.CodSettlementAccess.Assignment> payer) {
        var connection=holder.getConnection();
        var thread=Thread.currentThread();
        Runnable bound=() -> JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
        bound.run();
        var org=period.organization();
        var approval=jdbc.query("""
                SELECT a.receipt_id,a.obligation_id,a.source_receipt_ref,a.revision,a.reason_code,a.actor_id,
                       a.charge_vnd,a.paid_vnd,a.deducted_vnd,a.amount_vnd,d.settlement_id,
                       a.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid) AS committed
                  FROM finance.freight_transaction a
                  LEFT JOIN finance.cod_settlement_deduction d ON d.evidence_id=a.receipt_id
                 WHERE a.organization_id=? AND a.shipment_id=? AND a.policy='DEC-19'
                   AND NOT EXISTS (SELECT FROM finance.freight_transaction later
                                    WHERE later.obligation_id=a.obligation_id AND later.revision>a.revision)
                 LIMIT 2
                """,rs -> {
            if (!rs.next() || !rs.getBoolean("committed")
                    || !Objects.equals(reservedBy,rs.getObject("settlement_id",UUID.class))) throw unavailable();
            var review=new Review(rs.getObject("source_receipt_ref",UUID.class),rs.getLong("revision"));
            var result=new Approved(review,rs.getObject("obligation_id",UUID.class),rs.getObject("receipt_id",UUID.class),
                    rs.getObject("amount_vnd",Long.class),rs.getObject("charge_vnd",Long.class),
                    rs.getObject("paid_vnd",Long.class),rs.getObject("deducted_vnd",Long.class),rs.getString("reason_code"),
                    rs.getObject("actor_id",UUID.class));
            if (rs.next()) throw unavailable();
            return result;
        },org,shipment);
        var document=new Binding(org,shipment,approval.charge(),Action.PREVIEW,null);
        var original=JdbcFreightDeductionReview.readOriginal(jdbc,document);
        var balance=balances.locked(holder,document,approval.review());
        bound.run();
        if (balance==null || !org.equals(balance.organization()) || !shipment.equals(balance.shipment())
                || !approval.charge().equals(balance.obligation()) || !original.quote().equals(balance.quote())
                || original.bookedVnd()!=balance.chargeVnd() || !approval.review().equals(balance.review())
                || !period.id().equals(balance.period()) || !period.businessDate().equals(balance.businessDate())
                || !SettlementTestConfiguration.ZONE.equals(balance.zone()) || !balance.reason().equals(approval.reason())
                || !Objects.equals(approval.chargeVnd(),balance.chargeVnd()) || !Objects.equals(approval.paidVnd(),balance.paidVnd())
                || !Objects.equals(approval.deductedVnd(),balance.deductedVnd()) || !Objects.equals(approval.amountVnd(),balance.requestedVnd()))
            throw unavailable();
        JdbcFreightDeductionApproval.requireChecks(jdbc,balance,obligation,approval.actor());
        payer.ifPresent(issued -> balance.checks().roster().requirePayer(issued,org));
        independent.requireCurrent(holder,org,balance.checks(),payer);
        bound.run();
        var line=new Deduction(org,balance.obligation(),approval.receipt(),balance.review().revision(),
                balance.requestedVnd(),balance.chargeVnd(),balance.paidVnd(),balance.deductedVnd(),
                balance.control(),Allocation.UNALLOCATED);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                bound.run();
                if (!balance.equals(balances.locked(holder,document,approval.review()))) throw unavailable();
                JdbcFreightDeductionApproval.requireChecks(jdbc,balance,obligation,approval.actor());
                bound.run();
            }
        });
        return line;
    }

    private record Approved(Review review, UUID charge, UUID receipt, Long amountVnd, Long chargeVnd,
                            Long paidVnd, Long deductedVnd, String reason, UUID actor) {
        @Override public String toString() { return "ApprovedFreight[redacted]"; }
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("FREIGHT_SOURCE_UNAVAILABLE"); }
}
