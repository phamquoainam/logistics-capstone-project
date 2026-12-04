package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.orders.api.PilotHandling;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;

/** Composition only: the owning source retains its default-off activation policy. */
@Configuration @Profile("customer & identity")
public class CustomerLinehaulTrackingConfiguration {
    @Bean CustomerLinehaulTracking customerLinehaulTracking(DataSource source, PilotHandling handling, LinehaulOccurrences occurrences) {
        return new CustomerLinehaulTracking(source, handling, occurrences, true);
    }
}
