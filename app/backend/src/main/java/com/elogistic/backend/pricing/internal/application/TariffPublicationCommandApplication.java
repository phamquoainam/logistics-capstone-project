package com.elogistic.backend.pricing.internal.application;

import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.api.TariffPublications.*;
import java.util.*;

public final class TariffPublicationCommandApplication implements TariffPublicationCommands {
    private final TariffPublications pricing;
    private final TariffPublicationExecution execution;
    public TariffPublicationCommandApplication(TariffPublications pricing, TariffPublicationExecution execution) {
        this.pricing = Objects.requireNonNull(pricing); this.execution = Objects.requireNonNull(execution);
    }
    public TariffPublicationCommands forService(RoadService service) {
        return new TariffPublicationCommandApplication(pricing.forService(service), execution);
    }
    public Page list(int page) { return execution.execute(Permission.TARIFF_DRAFT, a -> pricing.list(a, page)); }
    public Draft get(UUID id) { return execution.execute(Permission.TARIFF_DRAFT, a -> pricing.get(a, id)); }
    public Receipt receipt(UUID key, Operation op) {
        return execution.execute(op == Operation.PUBLISH ? Permission.TARIFF_PUBLISH : Permission.TARIFF_DRAFT, a -> pricing.receipt(a, key, op));
    }
    public Draft create(Change change, UUID key) { return execution.execute(Permission.TARIFF_DRAFT, a -> pricing.create(a, change, key)); }
    public Draft update(UUID id, long version, Change change, UUID key) { return execution.execute(Permission.TARIFF_DRAFT, a -> pricing.update(a,id,version,change,key)); }
    public Draft publish(UUID id, long version, UUID key) { return execution.execute(Permission.TARIFF_PUBLISH, a -> pricing.publish(a,id,version,key)); }
    public Preview preview(UUID id, Scope route, List<PilotQuotes.Parcel> parcels) { return execution.execute(Permission.TARIFF_DRAFT, a -> pricing.preview(a,id,route,parcels)); }
}
