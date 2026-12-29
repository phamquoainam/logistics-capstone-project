package com.elogistic.backend.pricing.internal.application;

import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.api.TariffPublications.*;
import com.elogistic.backend.pricing.internal.application.port.TariffPublicationStore;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.pricing.api.TariffPublicationFailure.Code.*;

/** Storage/authority doubles prove consumer behavior only, never genuine IAM or PG publication. */
class TariffPublicationApplicationTests {
    private static final Instant START = Instant.parse("2026-12-02T01:00:00Z");
    private static final Rates RATES = new Rates(25000, 3000, 38000, 5000);
    private static final Catalog CATALOG = new Catalog(List.of(
        route("SIM-A1", "SIM-A2", "INTRA"), route("SIM-A2", "SIM-A1", "INTRA"),
        route("SIM-A1", "SIM-B1", "INTER"), route("SIM-B1", "SIM-A1", "INTER")),
        new PilotQuotes.Rules("original",25000,3000,38000,5000,500,5000,5,20000,1000,2000,900,"SIMULATION_NOT_TAX_INVOICE"));
    private static Route route(String from, String to, String classification) {
        return new Route(new Scope("ROAD_STANDARD", "ARGO-SIM-COVERAGE-1", from, to), classification);
    }
    private static Change change() { return new Change(START.plusSeconds(60), RATES); }
    private static List<PilotQuotes.Parcel> parcels() {
        return List.of(new PilotQuotes.Parcel(700,100,100,100),new PilotQuotes.Parcel(1100,100,100,100));
    }
    private static final class Time extends Clock {
        Instant instant = START;
        public Instant instant() { return instant; }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
    }
    private static final class Actor implements Access {
        final UUID id = UUID.randomUUID();
        final Map<Scope,Set<Permission>> grants = new HashMap<>();
        boolean revoked; int actions; String environment = "TEST";
        Actor() { CATALOG.routes().forEach(r -> grants.put(r.scope(), EnumSet.allOf(Permission.class))); }
        public UUID accountId() { return id; }
        public String environment() { return environment; }
        public void requireCurrent() { if (revoked) throw new SecurityException("CURRENT_AUTHORITY_REQUIRED"); }
        public void require(Scope scope, Permission permission) {
            requireCurrent();
            if (!grants.getOrDefault(scope,Set.of()).contains(permission)) throw new SecurityException("EXACT_SCOPE_REQUIRED");
        }
        public void meaningfulAction() { requireCurrent(); actions++; }
    }
    private record ReceiptKey(UUID actor, UUID key) {}
    private static final class Store implements TariffPublicationStore {
        Catalog catalog = CATALOG;
        boolean joined = true, failCommit, failAudit;
        int writes, audits, reads;
        Runnable lock = () -> {}, committed = () -> {};
        final Map<UUID,Draft> drafts = new HashMap<>();
        final Map<ReceiptKey,Receipt> receipts = new HashMap<>();
        final List<Publication> publications = new ArrayList<>();
        public void requireJoinedWriteTransaction() { if (!joined) throw new IllegalStateException("PHYSICAL_TRANSACTION_REQUIRED"); }
        public Catalog catalog(RoadService service) { return catalog; }
        public void lockService(String serviceCode) { lock.run(); }
        public Optional<Receipt> receipt(UUID actor, UUID key) { return Optional.ofNullable(receipts.get(new ReceiptKey(actor,key))); }
        public Optional<Draft> draftForUpdate(UUID id) { reads++; return Optional.ofNullable(drafts.get(id)); }
        public boolean publicationAt(String service, Instant instant) {
            return publications.stream().anyMatch(p -> p.draft().change().effectiveFrom().equals(instant));
        }
        public void previewAudit(UUID actor, UUID draft, Scope route, Instant at) {
            if (failAudit) throw new IllegalStateException("AUDIT_REQUIRED"); audits++;
        }
        public void commit(Draft before, Draft after, Publication publication, Receipt receipt) {
            if (failCommit) throw new IllegalStateException("COMMIT_REQUIRED");
            assertEquals(before, drafts.get(after.id()));
            drafts.put(after.id(),after); receipts.put(new ReceiptKey(receipt.actor(),receipt.key()),receipt);
            if (publication != null) publications.add(publication);
            writes++; committed.run();
        }
    }
    private final Time clock = new Time();
    private final Store store = new Store();
    private final Actor actor = new Actor();
    private final TariffPublicationApplication app = new TariffPublicationApplication(store,clock,UUID::randomUUID,true);
    private static void failure(TariffPublicationFailure.Code code, org.junit.jupiter.api.function.Executable operation) {
        assertEquals(code,assertThrows(TariffPublicationFailure.class,operation).code());
    }
    @Test void draftAndPreviewReuseServerPolicyWithoutIssuingQuoteOrPublication() {
        var draft = app.create(actor,change(),UUID.randomUUID());
        assertEquals(1,draft.version()); assertEquals(actor.id,draft.createdBy()); assertNull(draft.publishedVersion());
        var preview = app.preview(actor,draft.id(),CATALOG.routes().getFirst().scope(),parcels());
        assertEquals(59000,preview.totalVnd()); assertEquals(2,preview.feeLines().size());
        assertEquals("VND",preview.currency()); assertEquals("SIMULATION_NOT_TAX_INVOICE",preview.taxTreatment());
        assertEquals(1,store.writes); assertEquals(1,store.audits); assertTrue(store.publications.isEmpty());
        assertEquals(1,actor.actions); assertEquals(CATALOG.policy(),draft.catalog().policy());
    }
    @Test void roadServicesKeepScopeAndPreviewFiveHundredGramBoundaries() {
        var sharedKey = UUID.randomUUID();
        for (var service : RoadService.values()) {
            var routes = List.of("LOCAL","INTRA","INTER").stream()
                .map(zone -> new Route(new Scope(service.name(),"DATASET","ORIGIN",zone),zone)).toList();
            var rates = new Rates(25000,3000,38000,5000,new PilotQuotes.LocalRate(19000,2500));
            var selected = app.forService(service);
            store.catalog = new Catalog(routes,new PilotQuotes.Rules("baseline",25000,3000,38000,5000,
                    500,5000,5,20000,1000,2000,900,"SIMULATION_NOT_TAX_INVOICE",rates.local()));
            var change = new Change(START.plusSeconds(60 + service.ordinal()),rates);
            var key = UUID.randomUUID();
            assertThrows(SecurityException.class,()->selected.create(actor,change,key));
            routes.forEach(row -> actor.grants.put(row.scope(),EnumSet.allOf(Permission.class)));
            failure(VALIDATION_FAILED,()->selected.create(actor,change(),UUID.randomUUID()));
            failure(VALIDATION_FAILED,()->selected.create(actor,new Change(change.effectiveFrom(),
                    new Rates(1,1,1,1,new PilotQuotes.LocalRate(1,Long.MAX_VALUE))),UUID.randomUUID()));
            if (service == RoadService.values()[0]) selected.create(actor,change,sharedKey);
            else failure(IDEMPOTENCY_CONFLICT,()->selected.create(actor,
                    new Change(START.plusSeconds(60),rates),sharedKey));
            var draft = selected.create(actor,change,key);
            assertEquals(draft,selected.create(actor,change,key));
            var parcels = List.of(new PilotQuotes.Parcel(499,100,100,100),new PilotQuotes.Parcel(500,100,100,100),
                    new PilotQuotes.Parcel(501,100,100,100));
            for (var route : routes) {
                var preview = selected.preview(actor,draft.id(),route.scope(),parcels);
                var expected = switch(route.classification()) {
                    case "LOCAL" -> List.of(19000L,19000L,21500L);
                    case "INTRA" -> List.of(25000L,25000L,28000L);
                    default -> List.of(38000L,38000L,43000L);
                };
                assertEquals(expected,preview.feeLines().stream().map(PilotQuotes.Line::feeVnd).toList());
            }
            var published = selected.publish(actor,draft.id(),1,UUID.randomUUID());
            assertTrue(published.publishedVersion().startsWith("ARGO-" + service.name().replace('_','-') + "-"));
            assertEquals(rates.local(),store.publications.getLast().rules().local());
            failure(ALREADY_PUBLISHED,()->selected.update(actor,draft.id(),published.version(),change,UUID.randomUUID()));
        }
    }
    @Test void globalTariffRequiresEveryAffectedScopeAndPublishCapability() {
        actor.grants.remove(CATALOG.routes().getLast().scope());
        assertThrows(SecurityException.class,() -> app.create(actor,change(),UUID.randomUUID()));
        assertEquals(0,store.writes); assertEquals(0,store.reads);
        actor.grants.put(CATALOG.routes().getLast().scope(),EnumSet.of(Permission.TARIFF_DRAFT));
        var draft = app.create(actor,change(),UUID.randomUUID());
        assertThrows(SecurityException.class,() -> app.publish(actor,draft.id(),1,UUID.randomUUID()));
        assertEquals(1,store.writes); assertEquals(0,store.reads);
    }
    @Test void currentAuthorityPrecedesMalformedInputAndResourceExistence() {
        actor.revoked = true;
        assertThrows(SecurityException.class,() -> app.create(actor,null,null));
        assertThrows(SecurityException.class,() -> app.preview(actor,UUID.randomUUID(),null,null));
        assertEquals(0,store.reads); assertEquals(0,store.writes);
    }
    @Test void explicitActivationAndLocalTestEnvironmentAreMandatory() {
        var disabled = new TariffPublicationApplication(store,clock,UUID::randomUUID,false);
        failure(PILOT_DISABLED,() -> disabled.create(actor,change(),UUID.randomUUID()));
        for (var environment : Arrays.asList("PRODUCTION","SANDBOX",null,"")) {
            actor.environment = environment;
            failure(PILOT_DISABLED,() -> app.create(actor,change(),UUID.randomUUID()));
        }
        assertEquals(0,store.reads); assertEquals(0,store.writes);
    }
    @Test void draftUpdateUsesOriginalVersionAndKeepsPolicyAndCreationHistory() {
        var original = app.create(actor,change(),UUID.randomUUID());
        var replacement = new Change(START.plusSeconds(120),new Rates(31000,3500,41000,5500));
        var updated = app.update(actor,original.id(),1,replacement,UUID.randomUUID());
        assertEquals(2,updated.version()); assertEquals(original.createdAt(),updated.createdAt());
        assertEquals(original.createdBy(),updated.createdBy()); assertEquals(original.catalog(),updated.catalog());
        assertEquals(RATES,original.change().rates()); assertEquals(replacement,updated.change());
        failure(PRECONDITION_STALE,() -> app.update(actor,original.id(),1,replacement,UUID.randomUUID()));
        assertEquals(2,store.writes);
    }
    @Test void publicationAppendsOnceAndReceiptBindsOperationTargetAndOriginalVersion() {
        var draft = app.create(actor,change(),UUID.randomUUID()); UUID key = UUID.randomUUID();
        var published = app.publish(actor,draft.id(),1,key);
        assertEquals(2,published.version()); assertNotNull(published.publishedVersion());
        assertEquals(published,app.publish(actor,draft.id(),1,key));
        failure(IDEMPOTENCY_CONFLICT,() -> app.publish(actor,draft.id(),2,key));
        failure(IDEMPOTENCY_CONFLICT,() -> app.update(actor,draft.id(),1,change(),key));
        assertNull(draft.publishedVersion()); assertEquals(1,store.publications.size()); assertEquals(2,store.writes);
        var publication = store.publications.getFirst();
        assertEquals(published.publishedVersion(),publication.rules().version());
        assertEquals(25000,publication.rules().intraFirstVnd()); assertEquals(500,publication.rules().stepGrams());
        assertEquals(900,publication.rules().ttlSeconds()); assertEquals(actor.id,publication.publishedBy());
    }
    @Test void replayRequiresCurrentExactAuthorityAndActorBoundKey() {
        UUID key = UUID.randomUUID(); var original = app.create(actor,change(),key);
        assertEquals(original,app.create(actor,change(),key)); assertEquals(1,store.writes);
        actor.grants.clear();
        assertThrows(SecurityException.class,() -> app.create(actor,change(),key));
        var other = new Actor(); var otherDraft = app.create(other,change(),key);
        assertNotEquals(original.id(),otherDraft.id()); assertEquals(other.id,otherDraft.createdBy());
        actor.revoked = true;
        assertThrows(SecurityException.class,() -> app.create(actor,change(),key));
    }
    @Test void invalidMoneyBackdatingAndSubMicrosecondDatesHaveNoEffects() {
        var changes = Arrays.asList(null,new Change(START,null),new Change(START.minusSeconds(1),RATES),
            new Change(START.plusNanos(1),RATES),new Change(START,new Rates(0,3000,38000,5000)),
            new Change(START,new Rates(25000,-1,38000,5000)),new Change(START,new Rates(Long.MAX_VALUE,3000,38000,5000)));
        for (var change : changes) failure(VALIDATION_FAILED,() -> app.create(actor,change,UUID.randomUUID()));
        assertEquals(0,store.writes); assertTrue(store.receipts.isEmpty());
    }
    @Test void utcEffectivityBoundaryAndDuplicatePublicationDateFailClosed() {
        var atBoundary = app.create(actor,new Change(START,RATES),UUID.randomUUID());
        app.publish(actor,atBoundary.id(),1,UUID.randomUUID());
        var duplicate = app.create(actor,new Change(START,RATES),UUID.randomUUID());
        failure(EFFECTIVE_DATE_CONFLICT,() -> app.publish(actor,duplicate.id(),1,UUID.randomUUID()));
        clock.instant = START.plusSeconds(1);
        failure(VALIDATION_FAILED,() -> app.publish(actor,duplicate.id(),1,UUID.randomUUID()));
        assertEquals(1,store.publications.size());
    }
    @Test void missingPhysicalTransactionAndCanonicalCatalogDriftDenyBeforeWrites() {
        store.joined = false;
        assertThrows(IllegalStateException.class,() -> app.create(actor,change(),UUID.randomUUID()));
        store.joined = true;
        store.lock = () -> store.catalog = new Catalog(CATALOG.routes().subList(0,3),CATALOG.policy());
        failure(PRECONDITION_STALE,() -> app.create(actor,change(),UUID.randomUUID()));
        store.catalog = new Catalog(List.of(),CATALOG.policy());
        failure(DEPENDENCY_UNAVAILABLE,() -> app.create(actor,change(),UUID.randomUUID()));
        assertEquals(0,store.writes); assertEquals(0,store.reads);
    }
    @Test void publishedDraftCannotBeChangedOrRepublishedWithAnotherKey() {
        var draft = app.create(actor,change(),UUID.randomUUID());
        app.publish(actor,draft.id(),1,UUID.randomUUID());
        failure(ALREADY_PUBLISHED,() -> app.update(actor,draft.id(),2,change(),UUID.randomUUID()));
        failure(ALREADY_PUBLISHED,() -> app.publish(actor,draft.id(),2,UUID.randomUUID()));
        assertEquals(1,store.publications.size()); assertEquals(2,store.writes);
    }
    @Test void protectedPreviewRequiresAuditAndCannotExtendIdle() {
        var draft = app.create(actor,change(),UUID.randomUUID()); store.failAudit = true;
        assertThrows(IllegalStateException.class,() -> app.preview(actor,draft.id(),CATALOG.routes().getFirst().scope(),parcels()));
        assertEquals(0,store.audits); assertEquals(1,actor.actions); assertEquals(1,store.writes);
    }
    @Test void storageFailureAndFinalRevocationNeverReturnSuccessfulMutation() {
        store.failCommit = true;
        assertThrows(IllegalStateException.class,() -> app.create(actor,change(),UUID.randomUUID()));
        assertEquals(0,actor.actions); assertTrue(store.drafts.isEmpty());
        store.failCommit = false; store.committed = () -> actor.revoked = true;
        assertThrows(SecurityException.class,() -> app.create(actor,change(),UUID.randomUUID()));
        assertEquals(0,actor.actions);
        // The double does not prove rollback: genuine Identity TX + PG adapter acceptance is required.
    }
    @Test void previewResolvesCanonicalClassificationAndRejectsForeignOrExcessParcels() {
        var draft = app.create(actor,change(),UUID.randomUUID());
        assertEquals(91000,app.preview(actor,draft.id(),CATALOG.routes().get(2).scope(),parcels()).totalVnd());
        failure(RESOURCE_NOT_FOUND,() -> app.preview(actor,draft.id(),route("OTHER","SIM-A1","INTRA").scope(),parcels()));
        failure(VALIDATION_FAILED,() -> app.preview(actor,draft.id(),CATALOG.routes().getFirst().scope(),Collections.nCopies(6,parcels().getFirst())));
        assertEquals(1,store.audits); assertEquals(1,store.writes);
    }
}
