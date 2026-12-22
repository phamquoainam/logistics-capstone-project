package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationPreview;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence;
import java.time.ZoneId;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@TestConfiguration(proxyBeanMethods = false)
public class ReconciliationPreviewTestConfiguration {
    @Bean JdbcReconciliationJournal.Sources reconciliationSources(DataSource db,
            List<ReconciliationDeliveryEvidence> collected,
            List<ReconciliationDeliveryEvidence.PendingReads> pending,
            List<JdbcCodReviewEvidence> stores, Environment env) {
        if (collected.size() != 1 || pending.size() != 1)
            throw new IllegalStateException("DELIVERY_EVIDENCE_AMBIGUOUS");
        String coverage=env.getProperty("shipping.pilot.cod-review-coverage-enabled","false");
        if ("false".equals(coverage) && stores.isEmpty())
            return new JdbcReconciliationSources(db, collected.getFirst(), pending.getFirst());
        if (!"true".equals(coverage) || stores.size()!=1
                || !"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("COD_REVIEW_COVERAGE_REQUIRED");
        // Share the Booking host's store. Preview must never create a missing review.
        return new JdbcReconciliationSources(db, collected.getFirst(), pending.getFirst(),
                java.util.Optional.of(stores.getFirst()));
    }

    @Bean CodReconciliationPreview reconciliationPreview(DataSource db, Environment env,
            JdbcReconciliationJournal.Sources sources) {
        if (!"TEST".equals(env.getProperty("identity.finance-charges.environment"))
                || !"true".equals(env.getProperty("identity.finance-charges.enabled"))
                || !"true".equals(env.getProperty("finance.reconciliation.preview.enabled")))
            throw new IllegalStateException("RECONCILIATION_DISABLED");
        return new JdbcReconciliationJournal(db, "TEST").previews(ZoneId.of("Asia/Ho_Chi_Minh"), sources);
    }
}
