package com.elogistic.backend.pricing.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Pricing-owned operations. Workflow adapts the genuine callback-scoped IAM producer;
 * transport uses TariffPublicationCommands and never supplies an Access implementation. */
public interface TariffPublications {
    enum Permission { TARIFF_DRAFT, TARIFF_PUBLISH }
    enum Operation { CREATE, UPDATE, PUBLISH }
    record Scope(String serviceCode, String datasetVersion, String originCode, String destinationCode) {}
    record Route(Scope scope, String classification) {}
    record Catalog(List<Route> routes, PilotQuotes.Rules policy) {
        public Catalog { routes = List.copyOf(routes); }
    }
    /** Never an HTTP/body identity, grant issuer or portable permission snapshot. */
    interface Access {
        UUID accountId();
        String environment();
        void requireCurrent();
        void require(Scope scope, Permission permission);
        void meaningfulAction();
    }
    TariffPublications forService(RoadService service);
    record Rates(long intraFirstVnd, long intraStepVnd, long interFirstVnd, long interStepVnd,
                 @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                 PilotQuotes.LocalRate local) {
        public Rates(long intraFirst, long intraStep, long interFirst, long interStep) {
            this(intraFirst, intraStep, interFirst, interStep, null);
        }
    }
    record Change(Instant effectiveFrom, Rates rates) {}
    record Draft(UUID id, long version, Catalog catalog, Change change, UUID createdBy,
                 Instant createdAt, Instant updatedAt, String publishedVersion) {
        @Override public String toString() { return "TariffDraft[redacted]"; }
    }
    record Preview(List<PilotQuotes.Line> feeLines, long totalVnd, String currency, String taxTreatment) {
        public Preview { feeLines = List.copyOf(feeLines); }
    }
    record Publication(String version, Draft draft, PilotQuotes.Rules rules, UUID publishedBy, Instant publishedAt) {
        @Override public String toString() { return "TariffPublication[redacted]"; }
    }
    record Binding(Operation operation, UUID target, long expectedVersion, Change change) {}
    record Receipt(UUID actor, UUID key, Binding binding, Draft result, Instant recordedAt) {
        @Override public String toString() { return "TariffReceipt[redacted]"; }
    }
    Draft create(Access access, Change change, UUID operationKey);
    Draft update(Access access, UUID draftId, long expectedVersion, Change change, UUID operationKey);
    Draft publish(Access access, UUID draftId, long expectedVersion, UUID operationKey);
    Preview preview(Access access, UUID draftId, Scope route, List<PilotQuotes.Parcel> parcels);
    TariffPublicationCommands.Page list(Access access, int page);
    Draft get(Access access, UUID id);
    Receipt receipt(Access access, UUID key, Operation operation);
}
