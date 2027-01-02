package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.orders.api.ShipmentJourneyFilter;
import com.elogistic.backend.workflow.internal.CustomerDeliveryTracking;
import com.elogistic.backend.workflow.internal.ShipmentJourney;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DataAccessException;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

final class CustomerJourneyFilter {
    private CustomerJourneyFilter() {}

    static ShipmentJourneyFilter extract(Map<String,String> parameters, ShipmentJourney source, Runnable current) {
        String category=parameters.remove("journey");
        if (category==null) return null;
        if (parameters.containsKey("status") || !Set.of("TRANSIT","COMPLETED","RETURNED","CANCELLED").contains(category))
            throw problem(400,"VALIDATION_FAILED");
        if (source==null) throw problem(503,"TRACKING_SOURCE_UNAVAILABLE");
        return candidates->{
            try {
                return source.matching(resource->current.run(),category,candidates);
            } catch (CustomerDeliveryTracking.Unavailable | DataAccessException | IllegalStateException unavailable) {
                throw problem(503,"TRACKING_SOURCE_UNAVAILABLE");
            }
        };
    }
}
