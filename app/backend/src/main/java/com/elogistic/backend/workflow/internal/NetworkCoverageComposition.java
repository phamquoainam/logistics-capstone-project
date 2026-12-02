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
        if(request==null||request.asOf()==null||request.asOf().isAfter(clock.instant())||!"ROAD_STANDARD".equals(request.serviceCode()))return unavailable;
        var catalog=coverage.getIfAvailable();var reader=prices.getIfAvailable();if(catalog==null||reader==null)return unavailable;
        try{var data=catalog.publicCatalog();if(!data.datasetVersion().equals(request.datasetVersion())||data.effectiveFrom().isAfter(request.asOf())||data.routes().stream().noneMatch(route->route.datasetVersion().equals(request.datasetVersion())&&route.originCode().equals(request.fromAreaCode())&&route.destinationCode().equals(request.toAreaCode())))return unavailable;
            var rules=reader.rules(request.asOf());return new NetworkTariffAvailability.Result(NetworkTariffAvailability.State.AVAILABLE,rules.version());
        }catch(RuntimeException sourceUnavailable){return unavailable;}
    };}
}
