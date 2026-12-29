package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.merchant.api.customer.PilotCoverage;
import com.elogistic.backend.pricing.api.*;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.*;

/** Composes existing canonical public catalog and published tariff facts; no quote calculation or new authority. */
@Configuration @Profile("customer & identity")
public class NetworkCoverageComposition {
    @Bean NetworkTariffAvailability networkTariffAvailability(ObjectProvider<PilotCoverage> coverage,ObjectProvider<PublicPilotEstimates> prices,@Qualifier("identityHttpClock")Clock clock){return request->{
        var unavailable=new NetworkTariffAvailability.Result(NetworkTariffAvailability.State.UNAVAILABLE,null);
        if(request==null||request.asOf()==null||request.asOf().isAfter(clock.instant()))return unavailable;
        var catalog=coverage.getIfAvailable();var reader=prices.getIfAvailable();if(catalog==null||reader==null)return unavailable;
        try {
            var service = RoadService.valueOf(request.serviceCode());
            var data = catalog.publicCatalog(service.name());
            if (!data.datasetVersion().equals(request.datasetVersion()) || data.effectiveFrom().isAfter(request.asOf())) return unavailable;
            var route = data.routes().stream().filter(r -> r.datasetVersion().equals(request.datasetVersion())
                    && r.originCode().equals(request.fromAreaCode()) && r.destinationCode().equals(request.toAreaCode()))
                    .findFirst().orElseThrow();
            service.requireOutbound(new PilotQuotes.Route(route.datasetVersion(), route.originCode(),
                    route.destinationCode(), route.classification(), route.dropOffCode()));
            var rules = reader.publishedRules(service,request.asOf());
            if (rules == null || "LOCAL".equals(route.classification()) && rules.local() == null)
                return new NetworkTariffAvailability.Result(NetworkTariffAvailability.State.NOT_PUBLISHED,null);
            return new NetworkTariffAvailability.Result(NetworkTariffAvailability.State.AVAILABLE,rules.version());
        }catch(RuntimeException sourceUnavailable){return unavailable;}
    };}
}
