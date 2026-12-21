package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationClose;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.finance.api.CodReconciliationPreview;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@TestConfiguration(proxyBeanMethods = false)
public class ReconciliationPreviewTestConfiguration {
    @Bean JdbcReconciliationJournal.Sources reconciliationSources(DataSource db,
            List<ReconciliationDeliveryEvidence> collected,
            List<ReconciliationDeliveryEvidence.PendingReads> pending,
            List<JdbcCodReviewEvidence> stores, List<FreshCodReviewCoverage> originals, Environment env) {
        if (collected.size() != 1 || pending.size() != 1)
            throw new IllegalStateException("DELIVERY_EVIDENCE_AMBIGUOUS");
        String coverage=env.getProperty("shipping.pilot.cod-review-coverage-enabled","false");
        if ("false".equals(coverage) && stores.isEmpty() && originals.isEmpty())
            return new JdbcReconciliationSources(db, collected.getFirst(), pending.getFirst());
        if (!"true".equals(coverage) || stores.size()!=1
                || !"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("COD_REVIEW_COVERAGE_REQUIRED");
        // Share the Booking host's store. Preview must never create a missing review.
        var sources=new JdbcReconciliationSources(db, collected.getFirst(), pending.getFirst(),
                java.util.Optional.of(stores.getFirst()));
        if (originals.isEmpty()) return sources; // Existing storage-only preview probes.
        if (originals.size()!=1 || !originals.getFirst().owns(db,stores.getFirst())) throw new Unavailable();
        return (scope,day,obligations)->{
            if (obligations.size()!=1) throw new Unavailable();
            var due=obligations.getFirst();
            originals.getFirst().requireCommitted(scope.resource(),due.shipment(),due.id());
            return sources.verify(scope,day,obligations);
        };
    }

    // The E close must use the very same verified inputs as preview. Never
    // expose it for the storage-only probes, including ones with a TEST store.
    @Bean @ConditionalOnProperty(name="finance.reconciliation.close.enabled",havingValue="true")
    CodReconciliationClose reconciliationClose(DataSource db, Environment env,
            JdbcReconciliationJournal.Sources sources, FreshCodReviewCoverage original,
            JdbcCodReviewEvidence store) {
        if (!original.owns(db,store) || !"true".equals(env.getProperty("finance.reconciliation.read.enabled"))
                || !"true".equals(env.getProperty("shipping.pilot.cod-review-coverage-enabled")))
            throw new Unavailable();
        return new JdbcReconciliationClose(db,"TEST",SettlementTestConfiguration.ZONE,sources);
    }

    @Bean @ConditionalOnProperty(name="finance.reconciliation.read.enabled",havingValue="true")
    JdbcReconciliationReceipts reconciliationReceipts(DataSource db) {
        return new JdbcReconciliationReceipts(db,"TEST");
    }

    @Bean CodReconciliationPreview reconciliationPreview(DataSource db, Environment env,
            JdbcReconciliationJournal.Sources sources) {
        if (!"TEST".equals(env.getProperty("identity.finance-charges.environment"))
                || !"true".equals(env.getProperty("identity.finance-charges.enabled"))
                || !"true".equals(env.getProperty("finance.reconciliation.preview.enabled")))
            throw new IllegalStateException("RECONCILIATION_DISABLED");
        return new JdbcReconciliationJournal(db, "TEST").previews(SettlementTestConfiguration.ZONE, sources);
    }
}
