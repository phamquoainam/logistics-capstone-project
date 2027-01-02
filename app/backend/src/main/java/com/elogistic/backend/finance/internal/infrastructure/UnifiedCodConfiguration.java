package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.*;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Shared TEST journal only. No simulator, assignments or review files are active by default. */
@Configuration(proxyBeanMethods=false)
@org.springframework.context.annotation.Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="shipping.pilot.unified-cod-enabled", havingValue="true")
class UnifiedCodConfiguration extends JdbcReviewedFreightCharges {
    private static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");

    UnifiedCodConfiguration(DataSource db,Environment env,PersistentCodReviews reviews,CodBeneficiaryScope.PayoutPlan plan) {
        super(db,active(env),List.of(reviews::balance),List.of((holder,roles,payer)->{
            var actors=List.of(roles.collector(),roles.submitter(),roles.cashier(),roles.closer(),roles.deductionApprover(),roles.payer());
            if (!roles.controlReviewer().equals(roles.balanceReviewer())) throw new SecurityException();
            reviews.requireCurrent(holder,roles.organization(),plan.personal(holder,roles.organization(),
                    roles.controlReviewer(),actors,roles.payer(),roles.assignmentId(),roles.version()));
        }));
    }

    private static boolean active(Environment env) {
        return "true".equals(env.getProperty("shipping.pilot.unified-cod-enabled"))
                && "true".equals(env.getProperty("shipping.pilot.cod-review-coverage-enabled"))
                && "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "TEST".equals(env.getProperty("identity.finance-charges.environment"))
                && "true".equals(env.getProperty("identity.finance-charges.enabled"))
                && "SANDBOX".equals(env.getProperty("customer.rollout"));
    }

    @Bean static PersistentCodReviews persistentCodReviews(DataSource db,Environment env,CodBeneficiaryScope.PayoutPlan plan) {
        return new PersistentCodReviews(db,env,plan);
    }

    @Bean JdbcBusinessCodBookings.FreshCoverage unifiedBookingEvidence(PersistentCodReviews reviews) {
        return (holder,beneficiary,shipment,obligation)->{
            var scope=new JdbcCodReviewEvidence.Scope(beneficiary,shipment,obligation);
            reviews.booking(holder,scope);
            reviews.store.bindFresh(scope);
        };
    }

    @Bean CodReviewRecords unifiedReviewRecords(PersistentCodReviews reviews) {
        return new CodReviewRecords() {
            public Receipt record(CodCaseAccess access,CodControlRevisions.Command command) {
                if (command.binding().operation()!=CodCaseAccess.Operation.CONFIRM) throw new SecurityException();
                var receipt=reviews.store.record(access,command);
                return new Receipt(receipt.id(),receipt.revision());
            }
            public Receipt receipt(CodCaseAccess access,CodControlRevisions.Command command) {
                var receipt=reviews.store.receipt(access,command);
                return new Receipt(receipt.id(),receipt.revision());
            }
        };
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="finance.reconciliation.corrections.enabled", havingValue="true")
    UnifiedCorrectionDuties unifiedCorrectionDuties(DataSource db,Environment env) {
        if (!active(env)) throw new IllegalStateException("CORRECTION_TEST_REQUIRED");
        return new UnifiedCorrectionDuties(db,env);
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="finance.reconciliation.corrections.enabled", havingValue="true")
    CodCorrections unifiedCorrections(DataSource db,UnifiedCorrectionDuties duties) {
        return new JdbcCodCorrections(db,"TEST",duties);
    }

    @Bean JdbcDiscrepancyResolutions unifiedDiscrepancies(DataSource db) {
        return new JdbcDiscrepancyResolutions(db,"TEST");
    }

    @Bean JdbcControlRevisions unifiedControlRevisions(DataSource db,PersistentCodReviews reviews) {
        return new JdbcControlRevisions(db,"TEST",reviews::control);
    }

    @Bean JdbcReconciliationSources unifiedReconciliationSources(DataSource db,ReconciliationDeliveryEvidence collected,
            ReconciliationDeliveryEvidence.PendingReads pending,PersistentCodReviews reviews) {
        return new JdbcReconciliationSources(db,collected,pending,Optional.of(reviews.store));
    }

    static boolean demoCutoff(Environment env) {
        String origin=env.getProperty("finance.unified.demo-cutoff-origin");
        if (origin==null || origin.isEmpty()) return false;
        if (!active(env) || !List.of("https://localhost:44443","https://localhost:45443").contains(origin)
                || !origin.equals(env.getProperty("G4_ORIGIN")))
            throw new IllegalStateException("UNIFIED_DEMO_TARGET_REQUIRED");
        return true;
    }

    @Bean JdbcReconciliationJournal unifiedReconciliationJournal(DataSource db,
            ReconciliationDeliveryEvidence.Cancellations cancelled,Environment env) {
        return new JdbcReconciliationJournal(db,"TEST",cancelled,new ReconciliationCutoffs(demoCutoff(env)));
    }

    @Bean CodReconciliationPreview unifiedReconciliationPreview(JdbcReconciliationJournal journal,JdbcReconciliationSources sources) {
        return journal.previews(ZONE,sources);
    }

    @Bean JdbcReconciliationClose unifiedReconciliationClose(DataSource db,JdbcReconciliationJournal journal,
            JdbcReconciliationSources sources) {
        return new JdbcReconciliationClose(db,"TEST",ZONE,sources,journal);
    }

    @Bean JdbcReconciliationReceipts unifiedReconciliationReceipts(DataSource db) {
        return new JdbcReconciliationReceipts(db,"TEST");
    }

    @Bean JdbcSimulatedPayoutReceipts unifiedPayoutReceipts(DataSource db,Environment env) {
        return new JdbcSimulatedPayoutReceipts(db,"TEST",ZONE,()->active(env),
                JdbcSimulatedPayoutReceipts.Mode.CREDIT,this);
    }

    @Bean JdbcSettlementPeriod unifiedSettlementPeriod(DataSource db) {
        return JdbcSettlementPeriod.withJournal(db,"TEST",ZONE,(holder,period)->current(holder,period,null,Optional.empty()));
    }

    @Bean JdbcSettlementApproval unifiedSettlementApproval(DataSource db) {
        return new JdbcSettlementApproval(db,"TEST",ZONE,this);
    }

    @Bean JdbcSettlementPayout unifiedSettlementPayout(DataSource db,JdbcSimulatedPayoutReceipts receipts) {
        return new JdbcSettlementPayout(db,"TEST",ZONE,this,receipts);
    }

    @Bean JdbcSettlementHistory unifiedSettlementHistory(DataSource db,JdbcSimulatedPayoutReceipts receipts) {
        return new JdbcSettlementHistory(db,"TEST",ZONE,receipts,true);
    }

    @Bean CodSettlementPayout.Simulation unifiedSimulation(JdbcSettlementPayout payout,JdbcSimulatedPayoutReceipts receipts) {
        return new CodSettlementPayout.Simulation() {
            public void post(CodSettlementAccess access,CodSettlementReceipts.Receipt intent) {
                var evidence=receipts.post(access,intent.original(),intent.reference());
                if (!intent.settlement().equals(evidence.settlement()) || !intent.reference().equals(evidence.attempt())
                        || !intent.original().command().key().equals(evidence.originalKey()) || evidence.amountVnd()!=intent.netVnd())
                    throw new IllegalStateException("SIMULATED_RECEIPT_MISMATCH");
            }
            public CodSettlementReceipts.Receipt recover(CodSettlementAccess access,CodSettlementReceipts.Original original) {
                return payout.recoverOriginal(access,original);
            }
        };
    }
}
