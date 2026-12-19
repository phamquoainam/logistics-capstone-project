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
            List<ReconciliationDeliveryEvidence.PendingReads> pending) {
        if (collected.size() != 1 || pending.size() != 1)
            throw new IllegalStateException("DELIVERY_EVIDENCE_AMBIGUOUS");
        return new JdbcReconciliationSources(db, collected.getFirst(), pending.getFirst());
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
