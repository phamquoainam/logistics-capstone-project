package com.elogistic.backend.pricing.internal.application;

import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.api.TariffPublications.*;
import com.elogistic.backend.pricing.internal.application.port.TariffPublicationStore;
import com.elogistic.backend.pricing.internal.domain.RoadTariffCalculation;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;
import static com.elogistic.backend.pricing.api.TariffPublicationFailure.Code.*;

/** Pricing commands run only inside a genuine current, scoped, physically bound admission. */
public final class TariffPublicationApplication implements TariffPublications {
    private final TariffPublicationStore store;
    private final Clock clock;
    private final Supplier<UUID> ids;
    private final boolean enabled;
    private final RoadService selected;
    public TariffPublicationApplication(TariffPublicationStore store, Clock clock, Supplier<UUID> ids, boolean enabled) {
        this(store,clock,ids,enabled,RoadService.ROAD_STANDARD);
    }
    @Override public TariffPublications forService(RoadService service) {
        return new TariffPublicationApplication(store,clock,ids,enabled,service);
    }
    private TariffPublicationApplication(TariffPublicationStore store, Clock clock, Supplier<UUID> ids,
                                         boolean enabled, RoadService service) {
        this.selected = Objects.requireNonNull(service);
        this.store = Objects.requireNonNull(store); this.clock = Objects.requireNonNull(clock);
        this.ids = Objects.requireNonNull(ids); this.enabled = enabled;
    }
    private static TariffPublicationFailure fail(TariffPublicationFailure.Code code) { return new TariffPublicationFailure(code); }
    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }
    private void authorize(Access access, Catalog catalog, Permission permission) {
        access.requireCurrent();
        if (!enabled || !("LOCAL".equals(access.environment()) || "TEST".equals(access.environment()))) throw fail(PILOT_DISABLED);
        if (catalog.policy().local()!=null && !"TEST".equals(access.environment())) throw fail(PILOT_DISABLED);
        if (!selected.name().equals(catalog.routes().getFirst().scope().serviceCode())) throw fail(RESOURCE_NOT_FOUND);
        // A service-wide tariff affects every canonical route: one route grant cannot publish it.
        for (var route : catalog.routes()) access.require(route.scope(), permission);
    }
    private Catalog catalog(Access access, Permission permission) {
        access.requireCurrent();
        if (!enabled || !("LOCAL".equals(access.environment()) || "TEST".equals(access.environment()))) throw fail(PILOT_DISABLED);
        if (access.accountId() == null) throw fail(DEPENDENCY_UNAVAILABLE);
        store.requireJoinedWriteTransaction();
        var catalog = checked(store.catalog(selected));
        authorize(access, catalog, permission);
        store.lockService(catalog.routes().getFirst().scope().serviceCode());
        var locked = checked(store.catalog(selected));
        if (!locked.equals(catalog)) throw fail(PRECONDITION_STALE);
        authorize(access, locked, permission);
        return locked;
    }
    private static Catalog checked(Catalog catalog) {
        if (catalog == null || catalog.policy() == null || catalog.routes().isEmpty()) throw fail(DEPENDENCY_UNAVAILABLE);
        var policy = catalog.policy();
        if (policy.stepGrams() < 1 || policy.volumetricDivisor() < 1 || policy.maxParcels() < 1
                || policy.maxActualGrams() < 1 || policy.maxDimensionMm() < 1 || policy.maxGirthMm() < 1
                || policy.ttlSeconds() < 1 || !"SIMULATION_NOT_TAX_INVOICE".equals(policy.taxTreatment())) throw fail(DEPENDENCY_UNAVAILABLE);
        if (catalog.routes().getFirst() == null) throw fail(DEPENDENCY_UNAVAILABLE);
        var first = catalog.routes().getFirst().scope();
        if (first == null) throw fail(DEPENDENCY_UNAVAILABLE);
        Set<Scope> scopes = new HashSet<>();
        for (var route : catalog.routes()) {
            if (route == null) throw fail(DEPENDENCY_UNAVAILABLE);
            var scope = route.scope();
            if (scope == null || scope.serviceCode() == null || scope.datasetVersion() == null
                    || scope.originCode() == null || scope.destinationCode() == null
                    || scope.serviceCode().isBlank() || scope.datasetVersion().isBlank()
                    || scope.originCode().isBlank() || scope.destinationCode().isBlank()
                    || scope.originCode().equals(scope.destinationCode()) || !scopes.add(scope)
                    || !scope.serviceCode().equals(first.serviceCode()) || !scope.datasetVersion().equals(first.datasetVersion())
                    || route.classification() == null || !Set.of("INTRA", "INTER", "LOCAL").contains(route.classification())) throw fail(DEPENDENCY_UNAVAILABLE);
        }
        if ((policy.local()!=null) != catalog.routes().stream().anyMatch(r -> "LOCAL".equals(r.classification())))
            throw fail(DEPENDENCY_UNAVAILABLE);
        return new Catalog(catalog.routes().stream().sorted(Comparator.comparing((Route r) -> r.scope().originCode())
            .thenComparing(r -> r.scope().destinationCode())).toList(), policy);
    }
    private static PilotQuotes.Rules rules(Catalog catalog, Rates rates, String version) {
        var p = catalog.policy();
        return new PilotQuotes.Rules(version, rates.intraFirstVnd(), rates.intraStepVnd(), rates.interFirstVnd(),
            rates.interStepVnd(), p.stepGrams(), p.volumetricDivisor(), p.maxParcels(), p.maxActualGrams(),
            p.maxDimensionMm(), p.maxGirthMm(), p.ttlSeconds(), p.taxTreatment(), rates.local());
    }
    private void validate(Change change, Catalog catalog) {
        if (change == null || change.rates() == null || change.effectiveFrom() == null
                || !change.effectiveFrom().equals(change.effectiveFrom().truncatedTo(ChronoUnit.MICROS))
                || change.effectiveFrom().isBefore(now())) throw fail(VALIDATION_FAILED);
        var r = change.rates();
        if (r.intraFirstVnd() <= 0 || r.intraStepVnd() <= 0 || r.interFirstVnd() <= 0 || r.interStepVnd() <= 0) throw fail(VALIDATION_FAILED);
        // Technical exact-integer wire/arithmetic ceiling, not a business rate or new pricing formula.
        var p = catalog.policy();
        if ((p.local()==null)!=(r.local()==null)) throw fail(VALIDATION_FAILED);
        BigInteger step = BigInteger.valueOf(p.stepGrams());
        BigInteger divisor = BigInteger.valueOf(p.volumetricDivisor()).multiply(step);
        BigInteger volume = BigInteger.valueOf(p.maxDimensionMm()).pow(3);
        BigInteger maximumSteps = volume.add(divisor).subtract(BigInteger.ONE).divide(divisor)
            .max(BigInteger.valueOf(p.maxActualGrams()).add(step).subtract(BigInteger.ONE).divide(step));
        var bands = new ArrayList<>(List.of(new long[]{r.intraFirstVnd(), r.intraStepVnd()}, new long[]{r.interFirstVnd(), r.interStepVnd()}));
        if (r.local()!=null) bands.add(new long[]{r.local().firstVnd(), r.local().stepVnd()});
        for (var amounts : bands) {
            var ceiling = BigInteger.valueOf(amounts[0]).add(maximumSteps.subtract(BigInteger.ONE).multiply(BigInteger.valueOf(amounts[1])))
                .multiply(BigInteger.valueOf(p.maxParcels()));
            if (ceiling.compareTo(BigInteger.valueOf(9_007_199_254_740_991L)) > 0) throw fail(VALIDATION_FAILED);
        }
    }
    private Draft replay(Access access, UUID key, Binding binding, Permission permission) {
        if (key == null) throw fail(VALIDATION_FAILED);
        var previous = store.receipt(access.accountId(), key);
        if (previous.isEmpty()) return null;
        var receipt = previous.get();
        if (!receipt.actor().equals(access.accountId()) || !receipt.key().equals(key)) throw fail(DEPENDENCY_UNAVAILABLE);
        var previousCatalog = checked(receipt.result().catalog());
        if (!selected.name().equals(previousCatalog.routes().getFirst().scope().serviceCode())) throw fail(IDEMPOTENCY_CONFLICT);
        authorize(access, previousCatalog, permission);
        if (!receipt.binding().equals(binding)) throw fail(IDEMPOTENCY_CONFLICT);
        return receipt.result();
    }
    private Draft editable(Access access, Catalog catalog, UUID id, long expectedVersion, Permission permission) {
        if (id == null || expectedVersion < 1) throw fail(VALIDATION_FAILED);
        var draft = store.draftForUpdate(id).orElseThrow(() -> fail(RESOURCE_NOT_FOUND));
        var original = checked(draft.catalog());
        authorize(access, original, permission);
        if (draft.publishedVersion() != null) throw fail(ALREADY_PUBLISHED);
        if (catalog.policy().local()!=null && !original.policy().version().equals(catalog.policy().version()))
            throw fail(PRECONDITION_STALE);
        if (!original.routes().equals(catalog.routes())
                || !rules(original, draft.change().rates(), "POLICY").equals(rules(catalog, draft.change().rates(), "POLICY"))) throw fail(PRECONDITION_STALE);
        if (draft.version() != expectedVersion) throw fail(PRECONDITION_STALE);
        return draft;
    }
    private Draft commit(Access access, Catalog catalog, Draft before, Draft after, Publication publication, UUID key, Binding binding, Permission permission) {
        authorize(access, catalog, permission);
        store.commit(before, after, publication, new Receipt(access.accountId(), key, binding, after, now()));
        authorize(access, catalog, permission);
        access.meaningfulAction();
        return after;
    }
    @Override public Draft create(Access access, Change change, UUID key) {
        var catalog = catalog(access, Permission.TARIFF_DRAFT);
        var binding = new Binding(Operation.CREATE, null, 0, change);
        var replay = replay(access, key, binding, Permission.TARIFF_DRAFT);
        if (replay != null) return replay;
        validate(change, catalog);
        var now = now();
        var draft = new Draft(Objects.requireNonNull(ids.get()), 1, catalog, change, access.accountId(), now, now, null);
        return commit(access, catalog, null, draft, null, key, binding, Permission.TARIFF_DRAFT);
    }
    @Override public Draft update(Access access, UUID id, long version, Change change, UUID key) {
        var catalog = catalog(access, Permission.TARIFF_DRAFT);
        var binding = new Binding(Operation.UPDATE, id, version, change);
        var replay = replay(access, key, binding, Permission.TARIFF_DRAFT);
        if (replay != null) return replay;
        var before = editable(access, catalog, id, version, Permission.TARIFF_DRAFT);
        validate(change, catalog);
        var after = new Draft(before.id(), Math.incrementExact(before.version()), before.catalog(), change,
            before.createdBy(), before.createdAt(), now(), null);
        return commit(access, catalog, before, after, null, key, binding, Permission.TARIFF_DRAFT);
    }
    @Override public Draft publish(Access access, UUID id, long version, UUID key) {
        var catalog = catalog(access, Permission.TARIFF_PUBLISH);
        var binding = new Binding(Operation.PUBLISH, id, version, null);
        var replay = replay(access, key, binding, Permission.TARIFF_PUBLISH);
        if (replay != null) return replay;
        var before = editable(access, catalog, id, version, Permission.TARIFF_PUBLISH);
        validate(before.change(), catalog);
        String service = catalog.routes().getFirst().scope().serviceCode();
        if (store.publicationAt(service, before.change().effectiveFrom())) throw fail(EFFECTIVE_DATE_CONFLICT);
        String prefix = catalog.policy().local() == null ? "ARGO-ROAD-" : selected.publicationPrefix();
        String published = prefix + Objects.requireNonNull(ids.get()).toString().toUpperCase(Locale.ROOT);
        var after = new Draft(before.id(), Math.incrementExact(before.version()), before.catalog(), before.change(),
            before.createdBy(), before.createdAt(), now(), published);
        var publication = new Publication(published, after, rules(catalog, after.change().rates(), published), access.accountId(), now());
        return commit(access, catalog, before, after, publication, key, binding, Permission.TARIFF_PUBLISH);
    }
    @Override public Preview preview(Access access, UUID id, Scope route, List<PilotQuotes.Parcel> parcels) {
        var catalog = catalog(access, Permission.TARIFF_DRAFT);
        if (id == null) throw fail(VALIDATION_FAILED);
        var draft = store.draftForUpdate(id).orElseThrow(() -> fail(RESOURCE_NOT_FOUND));
        var original = checked(draft.catalog());
        authorize(access, original, Permission.TARIFF_DRAFT);
        var canonical = original.routes().stream().filter(r -> r.scope().equals(route)).findFirst().orElseThrow(() -> fail(RESOURCE_NOT_FOUND));
        List<PilotQuotes.Line> lines;
        try { lines = RoadTariffCalculation.calculate(rules(original, draft.change().rates(), "PREVIEW"), canonical.classification(), parcels); }
        catch (IllegalArgumentException | ArithmeticException invalid) { throw fail(VALIDATION_FAILED); }
        long total = 0; for (var line : lines) total = Math.addExact(total, line.feeVnd());
        store.previewAudit(access.accountId(), draft.id(), canonical.scope(), now());
        authorize(access, catalog, Permission.TARIFF_DRAFT);
        return new Preview(lines, total, "VND", original.policy().taxTreatment());
    }
    @Override public com.elogistic.backend.pricing.api.TariffPublicationCommands.Page list(Access access, int page) {
        var current = catalog(access, Permission.TARIFF_DRAFT);
        if (page < 0 || page > 1000) throw fail(VALIDATION_FAILED);
        var scope = current.routes().getFirst().scope();
        var rows = store.page(scope.serviceCode(), scope.datasetVersion(), page);
        for (var row : rows) authorize(access, checked(row.catalog()), Permission.TARIFF_DRAFT);
        store.readAudit(access.accountId(), null);
        authorize(access, current, Permission.TARIFF_DRAFT);
        return new com.elogistic.backend.pricing.api.TariffPublicationCommands.Page(current, rows.stream().limit(20).toList(), page, rows.size() > 20);
    }
    @Override public Draft get(Access access, UUID id) {
        var current = catalog(access, Permission.TARIFF_DRAFT);
        if (id == null) throw fail(VALIDATION_FAILED);
        var draft = store.draftForUpdate(id).orElseThrow(() -> fail(RESOURCE_NOT_FOUND));
        authorize(access, checked(draft.catalog()), Permission.TARIFF_DRAFT);
        store.readAudit(access.accountId(), draft.id());
        authorize(access, current, Permission.TARIFF_DRAFT);
        return draft;
    }
    @Override public Receipt receipt(Access access, UUID key, Operation operation) {
        if (operation == null) throw fail(VALIDATION_FAILED);
        var permission = operation == Operation.PUBLISH ? Permission.TARIFF_PUBLISH : Permission.TARIFF_DRAFT;
        var current = catalog(access, permission);
        if (key == null) throw fail(VALIDATION_FAILED);
        var receipt = store.receipt(access.accountId(), key).orElseThrow(() -> fail(RESOURCE_NOT_FOUND));
        if (receipt.binding().operation() != operation) throw fail(RESOURCE_NOT_FOUND);
        authorize(access, checked(receipt.result().catalog()), permission);
        store.readAudit(access.accountId(), receipt.result().id());
        authorize(access, current, permission);
        return receipt;
    }
}
