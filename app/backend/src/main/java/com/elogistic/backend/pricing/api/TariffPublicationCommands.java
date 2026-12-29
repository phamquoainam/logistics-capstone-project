package com.elogistic.backend.pricing.api;

import com.elogistic.backend.pricing.api.TariffPublications.*;
import java.util.*;

/** HTTP never supplies an Access implementation, account, grant, policy or publication version. */
public interface TariffPublicationCommands {
    record Page(Catalog catalog, List<Draft> items, int page, boolean hasNext) {
        public Page { items = List.copyOf(items); }
    }
    TariffPublicationCommands forService(RoadService service);
    Page list(int page);
    Draft get(UUID id);
    Receipt receipt(UUID key, Operation operation);
    Draft create(Change change, UUID key);
    Draft update(UUID id, long version, Change change, UUID key);
    Draft publish(UUID id, long version, UUID key);
    Preview preview(UUID id, Scope route, List<PilotQuotes.Parcel> parcels);
}
