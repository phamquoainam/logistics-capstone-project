package com.elogistic.backend.testsupport;

import com.elogistic.backend.finance.internal.infrastructure.ReconciliationPreviewTestConfiguration;
import com.elogistic.backend.orders.internal.ReconciliationOrdersTestConfiguration;
import com.elogistic.backend.workflow.internal.ReconciliationBridgeTestConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

/** Explicit isolated TEST import. The host still owns the R24 admission and transaction. */
@TestConfiguration(proxyBeanMethods = false)
@Import({ReconciliationOrdersTestConfiguration.class, ReconciliationBridgeTestConfiguration.class,
        ReconciliationPreviewTestConfiguration.class})
public class ReconciliationPreviewTestHost {}
