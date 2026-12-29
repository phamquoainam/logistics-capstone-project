package com.elogistic.backend.pricing.api;

import com.elogistic.backend.pricing.api.TariffPublications.*;
import java.util.*;
import java.util.function.Function;

/** Workflow adapts the genuine Identity callback. Facts are server metadata, never authority. */
public interface TariffPublicationExecution {
    record Facts(UUID actor, UUID session, UUID request, String permissionVersion) {
        @Override public String toString() { return "PricingExecutionFacts[redacted]"; }
    }
    <T> T execute(Permission permission, Function<Access,T> work);
    Facts requirePhysical(Object transactionResource);
    List<Route> routes(Object transactionResource, RoadService service);
}
