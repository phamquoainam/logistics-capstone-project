package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.orders.api.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Typed source fixtures; these cases do not assert genuine last-mile producer or Mobile readiness. */
class DestinationDeliveryEligibilityWorkflowTests {
    private static UUID id(long value) { return new UUID(0, value); }
    private final UUID site = id(1), parcel = id(10), shipment = id(20);
    private final Object resource = new Object();
    private final DeliveryRestrictionReads.Policy policy = new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204", "1");
    private boolean live, admitted = true, received = true, hub, discrepancy, assigned, delivered, empty, missingRoute;
    private boolean nullLabels, foreignLabels, malformedLabels, foreignRestriction, changePage;
    private int physicalReads, labelReads, routeReads, rowReads, availabilityReads, heldChecks;
    private Runnable afterRow = () -> {};
    private DeliveryRestrictionReads.UnavailableReason rowUnavailable, globalUnavailable;
    private DeliveryRestrictionReads.Check restriction = clear(), hold = clear(), cancellation = clear(), returns = clear();
    private String bookedDestination = "A2";
    private final StationParcelReads.Binding sibling = new StationParcelReads.Binding(id(11), shipment);
    private final StationCodFixture cod = new StationCodFixture(resource, List.of(binding(), sibling));
    private boolean missingSibling, siblingAssigned, wrongSiblingRoute, siblingDelivered;

    private DestinationDeliveryEligibility.Page codPage() {
        return new DestinationDeliveryEligibilityWorkflow(physical, labels, routing, orders, policy, current,
                cod.checks()).list(access, site, null, null, 1);
    }

    @Test void codAcrossCursorChecksSameSiteProofWithoutExposingSibling() {
        var page = codPage();
        assertEquals(1, page.items().size());
        assertEquals(parcel, page.items().getFirst().parcelId());
        assertEquals(DestinationDeliveryEligibility.Status.ELIGIBLE, page.items().getFirst().status());
        assertEquals(2, physicalReads);
        assertEquals(1, cod.financeReads);
        assertEquals(0, rowReads);
        assertThrows(IllegalStateException.class, () -> cod.escaped.requireCurrent(resource));
    }

    @Test void missingOrConflictingOffPageSiblingNeverEntersPool() {
        missingSibling = true;
        assertEquals(DestinationDeliveryEligibility.Status.UNKNOWN, codPage().items().getFirst().status());
        missingSibling = false;
        siblingAssigned = true;
        assertEquals(DestinationDeliveryEligibility.Status.UNKNOWN, codPage().items().getFirst().status());
        siblingAssigned = false;
        siblingDelivered = true;
        assertEquals(DestinationDeliveryEligibility.Status.UNKNOWN, codPage().items().getFirst().status());
        siblingDelivered = false;
        wrongSiblingRoute = true;
        assertEquals(DestinationDeliveryEligibility.Status.UNKNOWN, codPage().items().getFirst().status());
        assertEquals(0, cod.financeReads);
    }

    @Test void financeLossCannotFallBackToNonCodRestrictions() {
        cod.unavailable = true;
        assertThrows(IllegalStateException.class, this::codPage);
        assertEquals(0, rowReads);
        cod.nonCod = true;
        assertEquals(DestinationDeliveryEligibility.Status.ELIGIBLE, codPage().items().getFirst().status());
        assertEquals(1, rowReads);
    }

    private final DestinationDeliveryFacts.Access access = new DestinationDeliveryFacts.Access() {
        public UUID accountId() { return id(2); }
        public UUID sessionId() { return id(3); }
        public long securityVersion() { return 1; }
        public UUID requestId() { return id(4); }
        public void requireCurrent(Object actual) {
            if (!admitted || actual != resource) throw new DestinationDeliveryFacts.Failure(DestinationDeliveryFacts.Code.AUTHORITY_REQUIRED);
        }
    };
    private static DeliveryRestrictionReads.Check clear() {
        return new DeliveryRestrictionReads.Check(DeliveryRestrictionReads.Disposition.CLEAR, DeliveryRestrictionReads.Reason.NONE);
    }
    private static DeliveryRestrictionReads.Check block(DeliveryRestrictionReads.Reason reason) {
        return new DeliveryRestrictionReads.Check(DeliveryRestrictionReads.Disposition.BLOCKING, reason);
    }
    private StationParcelReads.Binding binding() { return new StationParcelReads.Binding(parcel, shipment); }
    private Long reportedTotal;
    private long nonDeliveryVersion;
    private boolean pickupArrival;
    private DestinationDeliveryFacts.Page page() {
        var location = new DestinationDeliveryFacts.Site(site, "DEST", hub ? "HUB" : "STATION", "A2", changePage ? 2 : 1);
        var route = new StationNetworkRoutes.Route(id(5), 1, site, "DEST", 1, id(6), 1,
                "D1", "ROAD_STANDARD", "A1", "A2", Instant.parse("2026-01-01T00:00:00Z"), null);
        var receipt = new DestinationDeliveryFacts.Receiving(id(7), id(8), id(9), 7, id(11), Instant.parse("2026-12-05T00:00:00Z"), route);
        var issues = discrepancy ? List.of(new DestinationDeliveryFacts.Discrepancy(id(12), LinehaulReceiving.DiscrepancyKind.MISSING, Instant.parse("2026-12-05T00:00:00Z")))
                : List.<DestinationDeliveryFacts.Discrepancy>of();
        var held = pickupArrival ? new DestinationDeliveryFacts.Held(parcel,shipment,4,id(8),null,1,"a".repeat(64),issues)
                : nonDeliveryVersion > 0
                ? new DestinationDeliveryFacts.Held(parcel, shipment, nonDeliveryVersion, id(8), null,
                        nonDeliveryVersion == 2 ? 0 : (nonDeliveryVersion - 3) / 2, "a".repeat(64), issues)
                : new DestinationDeliveryFacts.Held(parcel, shipment, received ? 5 : 1,
                received ? id(8) : null, received ? receipt : null, received ? 2 : 0, "a".repeat(64), issues);
        return new DestinationDeliveryFacts.Page(DestinationDeliveryFacts.SCHEMA, location, empty ? List.of() : List.of(held), reportedTotal != null ? reportedTotal : empty ? 0 : 1, null);
    }
    private final DestinationDeliveryFacts physical = new DestinationDeliveryFacts() {
        public <T> T list(Access caller, UUID requested, UUID exact, UUID after, int limit, Function<View,T> projection) {
            assertSame(access, caller); assertEquals(site, requested); physicalReads++;
            if (exact != null && exact.equals(sibling.parcelId())) {
                assertEquals(1, limit);
                assertNull(after);
                var original = page();
                var held = original.items().getFirst();
                var other = new Held(exact, shipment, held.custodyVersion(), held.currentMovementId(),
                        held.receiving(), held.completedLegs(), held.physicalRevision(), held.discrepancies());
                var slice = new Page(SCHEMA, original.site(), missingSibling ? List.of() : List.of(other),
                        missingSibling ? 0 : 1, null);
                return projection.apply(new View() {
                    public Page page() { requireCurrent(resource); return slice; }
                    public void requireCurrent(Object actual) { assertTrue(live); access.requireCurrent(actual); }
                    public void requireHeld(UUID p, UUID s) {
                        requireCurrent(resource);
                        assertFalse(missingSibling);
                        assertEquals(sibling, new StationParcelReads.Binding(p, s));
                    }
                });
            }
            return issue(projection);
        }
        public <T> T detail(Access caller, UUID requested, UUID exact, Function<View,T> projection) {
            assertSame(access, caller); assertEquals(site, requested); assertEquals(parcel, exact); physicalReads++; return issue(projection);
        }
        private <T> T issue(Function<View,T> projection) {
            access.requireCurrent(resource); live = true;
            try {
                return projection.apply(new View() {
                    public Page page() { requireCurrent(resource); return DestinationDeliveryEligibilityWorkflowTests.this.page(); }
                    public void requireCurrent(Object actual) { if (!live) throw new IllegalStateException(); access.requireCurrent(actual); }
                    public void requireHeld(UUID p, UUID s) {
                        requireCurrent(resource); heldChecks++;
                        if (empty || !parcel.equals(p) || !shipment.equals(s)) throw new IllegalStateException("NOT_HELD");
                    }
                });
            } finally { live = false; }
        }
    };
    private final StationParcelReads labels = new StationParcelReads() {
        public List<Label> labels(Access caller, List<Binding> requested) {
            labelReads++; caller.requireCurrent(resource); requested.forEach(caller::requireHeld);
            if (nullLabels) return null;
            return List.of(new Label(foreignLabels ? id(99) : parcel, shipment,
                    malformedLabels ? "not-a-canonical-label" : "AP-P-" + parcel.toString().replace("-", "")));
        }
        public List<Parcel> get(Access ignored, List<Binding> bindings) { throw new AssertionError("IMMUTABLE_LABELS_ONLY"); }
        public Optional<Binding> resolve(Access ignored, String barcode) { throw new AssertionError("NO_ENUMERATION"); }
    };
    private final StationParcelRoutingReads routing = (caller, requested) -> {
        routeReads++; caller.requireCurrent(resource); caller.requireHeld(requested);
        return missingRoute ? null : new StationParcelRoutingReads.Routing(requested.parcelId(), shipment,
                "ROAD_STANDARD", "D1", "A1", wrongSiblingRoute && requested.equals(sibling) ? "A3" : bookedDestination, "INTER", "DROP", 1);
    };
    private final DeliveryRestrictionReads orders = new DeliveryRestrictionReads() {
        public <T> T readAvailability(StationParcelReads.Access caller, Function<AvailabilityView,T> projection) {
            availabilityReads++; caller.requireCurrent(resource);
            var view = new AvailabilityView() {
                public Availability result() { return globalUnavailable == null ? new SourceAvailable(SCHEMA, policy) : new SourceUnavailable(globalUnavailable); }
                public void requireCurrent(Object actual) { caller.requireCurrent(actual); }
            };
            T value = projection.apply(view); view.requireCurrent(resource); return value;
        }
        public <T> T read(StationParcelReads.Access caller, StationParcelReads.Binding requested, Function<View,T> projection) {
            rowReads++; caller.requireCurrent(resource); caller.requireHeld(requested);
            Result result = rowUnavailable == null ? new Available(new Snapshot(foreignRestriction ? new StationParcelReads.Binding(id(99), shipment) : requested,
                    id(30), 1, policy, restriction, hold, cancellation, returns)) : new Unavailable(rowUnavailable);
            var view = new View() {
                public Result result() { return result; }
                public void requireCurrent(Object actual) { caller.requireCurrent(actual); }
            };
            T value = projection.apply(view); afterRow.run(); view.requireCurrent(resource); return value;
        }
    };
    private final CurrentDeliveryFacts current = new CurrentDeliveryFacts() {
        public <T> T read(DestinationDeliveryFacts.Access caller, UUID requestedSite, List<StationParcelReads.Binding> requested, Function<View,T> projection) {
            assertEquals(site, requestedSite); caller.requireCurrent(resource);
            List<ParcelFact> facts = requested.stream().map(b -> new ParcelFact(b,
                    assigned || siblingAssigned && b.equals(sibling) ? new Present<ActiveAssignment>(new ActiveAssignment(id(40), id(41), site, 1)) : new None<ActiveAssignment>(),
                    delivered || siblingDelivered && b.equals(sibling) ? new Present<Delivered>(new Delivered(id(42), id(43), Instant.now())) : new None<Delivered>())).toList();
            var result = new Available(new Snapshot(SCHEMA, site, new Source(id(44),1), new Source(id(45),1), facts));
            var view = new View() {
                public Result result() { return result; }
                public void requireCurrent(Object actual) { caller.requireCurrent(actual); }
                public void requireBinding(StationParcelReads.Binding b) { if (!requested.contains(b)) throw new IllegalStateException(); }
            };
            T value = projection.apply(view); view.requireCurrent(resource); return value;
        }
    };
    private DestinationDeliveryEligibilityWorkflow flow(CurrentDeliveryFacts source) {
        return new DestinationDeliveryEligibilityWorkflow(physical, labels, routing, orders, policy, source);
    }
    private DestinationDeliveryEligibility.Page read() { return flow(current).list(access, site, null, null, 25); }
    private DestinationDeliveryEligibility.Item item() { return read().items().getFirst(); }
    private static void unavailable(Runnable action) {
        var error = assertThrows(DestinationDeliveryFacts.Failure.class, action::run);
        assertEquals(DestinationDeliveryFacts.Code.ELIGIBILITY_UNAVAILABLE, error.code());
    }
    @Test void onlyCompleteClearPredicatesProduceEligibleWithoutAnotherPhysicalRead() {
        var value = item(); assertEquals(DestinationDeliveryEligibility.Status.ELIGIBLE, value.status());
        assertTrue(value.reasons().isEmpty()); assertEquals("A2", value.route().destinationAreaCode());
        assertEquals(1, physicalReads); assertEquals(1, labelReads); assertEquals(1, rowReads);
    }
    @Test void assignmentAndTerminalBlockersAreBothRetained() {
        assigned = delivered = true; var value = item(); assertEquals(DestinationDeliveryEligibility.Status.INELIGIBLE, value.status());
        assertEquals(Set.of(DestinationDeliveryEligibility.Reason.ACTIVE_ASSIGNMENT, DestinationDeliveryEligibility.Reason.TERMINAL_DELIVERY), Set.copyOf(value.reasons()));
    }
    @Test void pickupAfterTransportRemainsVisibleButCannotEnterTheDeliveryPool() {
        pickupArrival=true;
        var row=codPage().items().getFirst();
        assertEquals(4,row.custodyVersion());
        assertNotNull(row.route());
        assertEquals(0,cod.financeReads);
        assertEquals(List.of(DestinationDeliveryEligibility.Reason.RESTRICTION_OUTSIDE_POLICY_SCOPE),row.reasons());
        assertEquals(DestinationDeliveryEligibility.Status.UNKNOWN,row.status());
    }
    @Test void initialHubDiscrepancyAndEveryOrdersBlockerCannotEnterThePool() {
        for (long version : List.of(2L, 5L, 7L)) {
            nonDeliveryVersion = version;
            var blocked = codPage().items().getFirst();
            assertEquals(DestinationDeliveryEligibility.Status.INELIGIBLE, blocked.status());
            assertTrue(blocked.reasons().contains(DestinationDeliveryEligibility.Reason.NOT_RECEIVED));
        }
        assertEquals(0, cod.financeReads);
        nonDeliveryVersion = 0;
        received = false; hub = discrepancy = true;
        restriction = block(DeliveryRestrictionReads.Reason.ACTIVE_RESTRICTION); hold = block(DeliveryRestrictionReads.Reason.ACTIVE_HOLD);
        cancellation = block(DeliveryRestrictionReads.Reason.BLOCKING_PENDING_CANCELLATION); returns = block(DeliveryRestrictionReads.Reason.ACTIVE_RETURN);
        var value = item(); assertEquals(DestinationDeliveryEligibility.Status.INELIGIBLE, value.status());
        assertTrue(value.reasons().containsAll(List.of(DestinationDeliveryEligibility.Reason.NOT_RECEIVED,
                DestinationDeliveryEligibility.Reason.INTERMEDIATE_SITE, DestinationDeliveryEligibility.Reason.OPEN_DISCREPANCY,
                DestinationDeliveryEligibility.Reason.ACTIVE_RESTRICTION, DestinationDeliveryEligibility.Reason.ACTIVE_HOLD,
                DestinationDeliveryEligibility.Reason.BLOCKING_PENDING_CANCELLATION, DestinationDeliveryEligibility.Reason.ACTIVE_RETURN)));
    }
    @Test void immutableBookedDestinationAndPhysicalLegMismatchRemainBlocked() {
        bookedDestination = "A3"; var value = item(); assertEquals(DestinationDeliveryEligibility.Status.INELIGIBLE, value.status());
        assertTrue(value.reasons().containsAll(List.of(DestinationDeliveryEligibility.Reason.WRONG_DESTINATION, DestinationDeliveryEligibility.Reason.ROUTE_MISMATCH)));
    }
    @Test void missingHistoricalRowIsUnknownRatherThanClear() {
        rowUnavailable = DeliveryRestrictionReads.UnavailableReason.SOURCE_INCOMPLETE;
        var value = item(); assertEquals(DestinationDeliveryEligibility.Status.UNKNOWN, value.status());
        assertEquals(List.of(DestinationDeliveryEligibility.Reason.RESTRICTION_SOURCE_INCOMPLETE), value.reasons());
    }
    @Test void knownDiscrepancyIsRetainedAlongsideMissingBookedRouting() {
        discrepancy = missingRoute = true; var value = item(); assertEquals(DestinationDeliveryEligibility.Status.INELIGIBLE, value.status());
        assertNull(value.route()); assertTrue(value.reasons().contains(DestinationDeliveryEligibility.Reason.BOOKED_ROUTE_UNAVAILABLE));
        assertTrue(value.reasons().contains(DestinationDeliveryEligibility.Reason.OPEN_DISCREPANCY));
    }
    @Test void emptyReadRequiresBothCurrentAndOrdersSourceAvailabilityWithoutFakeBindings() {
        empty = true; var value = read(); assertTrue(value.items().isEmpty()); assertEquals(0, value.totalHeld());
        assertEquals(1, availabilityReads); assertEquals(0, heldChecks); assertEquals(0, labelReads); assertEquals(0, routeReads); assertEquals(0, rowReads);
        unavailable(() -> flow(null).list(access, site, null, null, 25));
        globalUnavailable = DeliveryRestrictionReads.UnavailableReason.POLICY_UNAVAILABLE; unavailable(this::read);
    }
    @Test void inconsistentPhysicalPageFailsBeforeReadingAssignmentOrLabelSources() {
        reportedTotal = 2L;
        unavailable(this::read);
        unavailable(() -> flow(current).list(access, site, parcel, null, 25));
        empty = true;
        unavailable(this::read);
        assertEquals(0, labelReads);
        assertEquals(0, availabilityReads);
        var exhausted = flow(current).list(access, site, null, parcel, 25);
        assertTrue(exhausted.items().isEmpty());
        assertEquals(2, exhausted.totalHeld());
        assertEquals(1, availabilityReads);
    }
    @Test void missingCurrentProviderIsNeverAnEmptySuccessfulPool() { unavailable(() -> flow(null).list(access, site, null, null, 25)); }
    @Test void globalSourceOrPolicyLossFailsTheWholePageRatherThanInventingRows() {
        for (var reason : DeliveryRestrictionReads.UnavailableReason.values()) { globalUnavailable = reason; unavailable(this::read); }
    }
    @Test void sourceUnavailableAfterGlobalAttestationStillCannotBecomeRowClear() {
        rowUnavailable = DeliveryRestrictionReads.UnavailableReason.SOURCE_UNAVAILABLE; unavailable(this::read);
    }
    @Test void foreignOrMissingLabelsDenyTheWholeRead() {
        nullLabels = true; unavailable(this::read); nullLabels = false; foreignLabels = true; unavailable(this::read);
        foreignLabels = false; malformedLabels = true; unavailable(this::read);
    }
    @Test void foreignRestrictionBindingIsNotReturnedAsAnotherShipmentsUnknownRow() {
        foreignRestriction = true; assertThrows(IllegalStateException.class, this::read);
    }
    @Test void authorityLossDuringAProjectionDeniesTheEntireResponse() {
        afterRow = () -> admitted = false;
        var error = assertThrows(DestinationDeliveryFacts.Failure.class, this::read);
        assertEquals(DestinationDeliveryFacts.Code.AUTHORITY_REQUIRED, error.code());
    }
    @Test void physicalPageMutationCannotEscapeTheNestedSourceProjections() {
        afterRow = () -> changePage = true;
        var error = assertThrows(IllegalStateException.class, this::read);
        assertEquals("DESTINATION_PHYSICAL_SOURCE_CHANGED", error.getMessage());
    }
    @Test void detailUsesTheSameReadAndContainsOnlyOneExactParcel() {
        var detail = flow(current).detail(access, site, parcel); assertEquals(parcel, detail.item().parcelId());
        assertEquals(DestinationDeliveryEligibility.SCHEMA, detail.schemaVersion()); assertEquals(1, physicalReads);
    }
    @Test void invalidOrCombinedCursorInputsAreRejectedBeforeAnySourceRead() {
        for (int limit : List.of(0, 51)) assertThrows(DestinationDeliveryFacts.Failure.class, () -> flow(current).list(access, site, null, null, limit));
        assertThrows(DestinationDeliveryFacts.Failure.class, () -> flow(current).list(access, site, parcel, id(99), 25));
        assertThrows(DestinationDeliveryFacts.Failure.class, () -> flow(current).detail(access, site, null));
        assertEquals(0, physicalReads);
    }
}
