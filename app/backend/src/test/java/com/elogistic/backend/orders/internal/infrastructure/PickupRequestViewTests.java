package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.PilotHandling.PickupStationEvent;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupRequestViewTests {
    private final Object physical = new Object();
    private final Booking booking = new Booking(ref(), randomUUID(), randomUUID());
    private final Binding first = new Binding(randomUUID(), booking.shipmentId());
    private final Binding second = new Binding(randomUUID(), booking.shipmentId());
    private final String code = PilotLabelRenderer.barcode(first.parcelId());
    private final Slot slot = new Slot(ref(), Instant.EPOCH, Instant.EPOCH.plusSeconds(60), ZoneId.of("UTC"));
    private final Snapshot snapshot = new Snapshot(ref(), booking, ref(), ref(), slot, List.of(first, second));
    private final Current current = new Current(snapshot, booking, List.of(second, first));
    private boolean revoked, stale;

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private void checkSource() { if (stale) throw new IllegalStateException("STALE"); }
    private Access access(Purpose expected) {
        return (resource, purpose, request, station) -> {
            assertSame(physical, resource);
            assertEquals(expected, purpose);
            assertEquals(snapshot.request(), request);
            assertEquals(snapshot.station().id(), station);
            if (revoked) throw new SecurityException();
        };
    }

    private static String digest(String barcode) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                barcode.getBytes(StandardCharsets.UTF_8)));
    }

    private final Ref assignment = ref();
    private final PickupAddress point = new PickupAddress("12 Sample", "Locality", "Area");
    private boolean closed;
    private final CourierDetailAccess detail = new CourierDetailAccess() {
        @Override public void requireCurrent(Object resource, Purpose purpose, Ref ref, java.util.UUID station) {
            access(Purpose.COURIER_DETAIL).requireCurrent(resource, purpose, ref, station);
        }
        @Override public void requireOpenAssignment(Object resource, Ref assigned, Snapshot locked) {
            if (resource != physical || !assignment.equals(assigned) || locked != snapshot || closed)
                throw new SecurityException();
        }
    };

    private <T> T projectDetail(Access actor, Purpose purpose, Result result,
                                java.util.function.Function<PickupRequestView,T> consumer) {
        return PickupRequestView.projectResult(physical, actor, purpose, snapshot.request(), snapshot.station().id(),
                result, this::checkSource, () -> fail("No history lookup"), consumer);
    }

    @Test void courierSummaryRequiresTheSameLiveAssignmentWithoutLoadingAnAddress() {
        var result = projectDetail(detail, Purpose.COURIER_DETAIL, current,
                v -> v.courierSummary(assignment, s -> {
                    assertSame(snapshot, s);
                    return v;
                }));
        assertThrows(IllegalStateException.class, () -> result.courierSummary(assignment, s -> fail()));
        assertThrows(IllegalStateException.class, () -> projectDetail(access(Purpose.COURIER_DETAIL),
                Purpose.COURIER_DETAIL, current, v -> v.courierSummary(assignment, s -> fail())));
        assertThrows(IllegalStateException.class, () -> projectDetail(detail, Purpose.COURIER_DETAIL,
                Unavailable.STALE, v -> v.courierSummary(assignment, s -> fail())));
        for (Ref other : List.of(ref(), new Ref(assignment.id(), assignment.version()+1)))
            assertThrows(SecurityException.class, () -> projectDetail(detail, Purpose.COURIER_DETAIL, current,
                    v -> v.courierSummary(other, s -> fail())));
        assertThrows(SecurityException.class, () -> projectDetail(detail, Purpose.COURIER_DETAIL, current,
                v -> v.courierSummary(assignment, s -> { closed = true; return s.slot(); })));
        closed = false;
        assertThrows(SecurityException.class, () -> projectDetail(detail, Purpose.COURIER_DETAIL, current,
                v -> v.courierSummary(assignment, s -> { revoked = true; return s.slot(); })));
    }

    @Test void courierDetailBindsOpenAssignmentAndRechecksBeforeReturning() {
        var result = projectDetail(detail, Purpose.COURIER_DETAIL, current, view ->
                view.courierDetail(assignment, selected -> {
                    assertSame(snapshot, selected);
                    return point;
                }, (selected, address) -> {
                    assertSame(snapshot, selected);
                    assertSame(point, address);
                    return view;
                }));
        assertThrows(IllegalStateException.class, () -> result.courierDetail(assignment,
                selected -> fail("Expired"), (s,p) -> fail()));
        assertThrows(SecurityException.class, () -> projectDetail(detail, Purpose.COURIER_DETAIL, current,
                view -> view.courierDetail(assignment, s -> point, (s,p) -> { revoked = true; return p; })));
    }

    @Test void courierDetailRejectsMissingProofWrongPurposeAndClosedAssignment() {
        for (var p : Purpose.values())
            assertThrows(IllegalStateException.class, () -> projectDetail(access(p), p, current,
                    v -> v.courierDetail(assignment, s -> fail("Ordinary access"), (s,a) -> fail())));
        for (Ref other : List.of(ref(), new Ref(assignment.id(), assignment.version()+1)))
            assertThrows(SecurityException.class, () -> projectDetail(detail, Purpose.COURIER_DETAIL, current,
                    v -> v.courierDetail(other, s -> fail("Foreign assignment"), (s,a) -> fail())));
        closed = true;
        assertThrows(SecurityException.class, () -> projectDetail(detail, Purpose.COURIER_DETAIL, current,
                v -> v.courierDetail(assignment, s -> fail("Closed assignment"), (s,a) -> fail())));
    }

    @Test void courierDetailDeniesLateClosureAndIncompleteSources() {
        for (Result missing : List.of(Unavailable.STALE, new Cancelled(snapshot.request())))
            assertThrows(IllegalStateException.class, () -> projectDetail(detail, Purpose.COURIER_DETAIL, missing,
                    v -> v.courierDetail(assignment, s -> fail(), (s,a) -> fail())));
        assertThrows(IllegalStateException.class, () -> projectDetail(detail, Purpose.COURIER_DETAIL, current,
                v -> v.courierDetail(assignment, s -> null, (s,a) -> fail())));
        assertThrows(SecurityException.class, () -> projectDetail(detail, Purpose.COURIER_DETAIL, current,
                v -> v.courierDetail(assignment, s -> { closed = true; return point; }, (s,a) -> fail())));
        closed = false;
        assertThrows(SecurityException.class, () -> projectDetail(detail, Purpose.COURIER_DETAIL, current,
                v -> v.courierDetail(assignment, s -> point, (s,a) -> { closed = true; return a; })));
    }

    @Test void pickupAddressIsMinimalStrictAndRedacted() {
        assertEquals("PickupAddress[redacted]", point.toString());
        assertEquals(3, PickupAddress.class.getRecordComponents().length);
        assertDoesNotThrow(() -> new PickupAddress("X".repeat(500), "Y".repeat(160), "Z".repeat(160)));
        for (String bad : new String[]{null, " ", " leading", "trailing ", "a\nb", "x".repeat(501)}) {
            assertThrows(IllegalStateException.class, () -> new PickupAddress(bad,"Y","Z"));
            assertThrows(IllegalStateException.class, () -> new PickupAddress("X",bad,"Z"));
            assertThrows(IllegalStateException.class, () -> new PickupAddress("X","Y",bad));
        }
        assertThrows(IllegalStateException.class, () -> new PickupAddress("X","Y".repeat(161),"Z"));
        assertThrows(IllegalStateException.class, () -> new PickupAddress("X","Y","Z".repeat(161)));
    }

    private final java.util.UUID courier = randomUUID();
    private final java.util.UUID stationId = snapshot.station().id();
    private final Ref otherRequest = ref();
    private final List<Ref> requests = List.of(otherRequest, snapshot.request());
    private final AssignedLoadAccess authorizedLoad = (resource, actor, site, refs) -> {
        if (physical != resource || !courier.equals(actor) || !stationId.equals(site)
                || !requests.equals(refs) || revoked) throw new SecurityException();
    };

    @Test void assignedSlotsPreserveOrderAndSharedSlotMultiplicity() {
        var source = new java.util.ArrayList<>(requests.stream().map(r -> new AssignedSlot(r,slot)).toList());
        var selected = new java.util.ArrayList<>(requests);
        var result = JdbcPickupRequestReads.verifiedLoad(physical,authorizedLoad,courier,stationId,
                selected,this::checkSource,refs -> {
                    selected.clear();
                    assertEquals(requests,refs);
                    assertThrows(UnsupportedOperationException.class,refs::clear);
                    return source;
                });
        source.clear();
        assertEquals(2,result.size());
        assertEquals(requests,result.stream().map(AssignedSlot::request).toList());
        assertEquals(List.of(slot,slot),result.stream().map(AssignedSlot::slot).toList());
        assertThrows(UnsupportedOperationException.class,result::clear);
        assertEquals(2,AssignedSlot.class.getRecordComponents().length);
    }

    @Test void loadRejectsIncompleteOrReorderedSourceAndDuplicateRevision() {
        var firstSlot = new AssignedSlot(otherRequest,slot);
        var secondSlot = new AssignedSlot(snapshot.request(),slot);
        var changed = new AssignedSlot(new Ref(otherRequest.id(),2),slot);
        for (var rows : List.of(List.of(firstSlot),List.of(secondSlot,firstSlot),List.of(changed,secondSlot),
                List.of(firstSlot,firstSlot),List.of(firstSlot,secondSlot,changed)))
            assertThrows(IllegalStateException.class, () -> JdbcPickupRequestReads.verifiedLoad(
                    physical,authorizedLoad,courier,stationId,requests,this::checkSource,refs -> rows));
        for (var duplicate : List.of(otherRequest,changed.request()))
            assertThrows(IllegalStateException.class, () -> JdbcPickupRequestReads.verifiedLoad(
                    physical,authorizedLoad,courier,stationId,List.of(duplicate,otherRequest),
                    this::checkSource, refs -> fail("Duplicate request")));
    }

    @Test void loadChecksCompleteScopeEvenWhenEmptyAndRechecksRevocation() {
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        AssignedLoadAccess empty = (r,c,s,refs) -> {
            assertTrue(refs.isEmpty());
            checks.incrementAndGet();
        };
        assertTrue(JdbcPickupRequestReads.verifiedLoad(physical,empty,courier,stationId,
                List.of(),this::checkSource,refs -> List.of()).isEmpty());
        assertEquals(2,checks.get());
        assertThrows(SecurityException.class, () -> JdbcPickupRequestReads.verifiedLoad(
                physical,authorizedLoad,courier,stationId,List.of(),this::checkSource,refs -> fail()));
        assertThrows(SecurityException.class, () -> JdbcPickupRequestReads.verifiedLoad(
                physical,authorizedLoad,courier,stationId,requests,this::checkSource,refs -> {
                    revoked = true;
                    return refs.stream().map(r -> new AssignedSlot(r,slot)).toList();
                }));
    }

    @Test void loadCannotMixCourierOrStationOrEscapeChangedPolicy() {
        assertThrows(SecurityException.class, () -> JdbcPickupRequestReads.verifiedLoad(
                physical,authorizedLoad,randomUUID(),stationId,requests,this::checkSource,refs -> fail()));
        assertThrows(SecurityException.class, () -> JdbcPickupRequestReads.verifiedLoad(
                physical,authorizedLoad,courier,randomUUID(),requests,this::checkSource,refs -> fail()));
        assertThrows(SecurityException.class, () -> JdbcPickupRequestReads.verifiedLoad(
                new Object(),authorizedLoad,courier,stationId,requests,this::checkSource,refs -> fail()));
        assertThrows(IllegalStateException.class, () -> JdbcPickupRequestReads.verifiedLoad(
                physical,authorizedLoad,courier,stationId,requests,this::checkSource,refs -> {
                    stale = true;
                    return refs.stream().map(r -> new AssignedSlot(r,slot)).toList();
                }));
    }

    @Test void stationConfirmationBindsOriginalOccurrenceAndExactCurrentLoad() {
        var actor = randomUUID();
        var id = randomUUID();
        var event = new PickupStationEvent(snapshot.request(), snapshot.station(), id, booking.shipmentId(),
                "SITE-A", actor, "TEST", Instant.EPOCH, List.of(second,first));
        event.requireExact(snapshot, "TEST", actor, "SITE-A");
        assertEquals(id, event.eventId());
        assertEquals(snapshot.parcels(), event.parcels());
        assertFalse(event.toString().contains(actor.toString()));
        assertThrows(IllegalStateException.class, () -> event.requireExact(snapshot, "LOCAL", actor, "SITE-A"));
        assertThrows(IllegalStateException.class, () -> event.requireExact(snapshot, "TEST", randomUUID(), "SITE-A"));
        assertThrows(IllegalStateException.class, () -> event.requireExact(snapshot, "TEST", actor, "SITE-B"));
        for (var changed : List.of(
                new Snapshot(new Ref(snapshot.request().id(), 2), booking, ref(), snapshot.station(), slot, snapshot.parcels()),
                new Snapshot(snapshot.request(), booking, ref(), new Ref(snapshot.station().id(), 2), slot, snapshot.parcels()),
                new Snapshot(snapshot.request(), booking, ref(), snapshot.station(), slot, List.of(first))))
            assertThrows(IllegalStateException.class, () -> event.requireExact(changed, "TEST", actor, "SITE-A"));
    }

    @Test void stationConfirmationRejectsInvalidIdsTimesAndCrossShipmentSubstitution() {
        for (var invalid : List.of(List.of(first,first), List.of(first, new Binding(randomUUID(),randomUUID())),
                List.<Binding>of()))
            assertThrows(IllegalArgumentException.class, () -> new PickupStationEvent(snapshot.request(),
                    snapshot.station(),randomUUID(),booking.shipmentId(),"SITE-A",randomUUID(),"TEST",Instant.EPOCH,invalid));
        assertThrows(IllegalArgumentException.class, () -> new PickupStationEvent(snapshot.request(),
                snapshot.station(),new java.util.UUID(0,0),booking.shipmentId(),"SITE-A",randomUUID(),
                "TEST",Instant.EPOCH,snapshot.parcels()));
        assertThrows(IllegalArgumentException.class, () -> new PickupStationEvent(snapshot.request(),
                snapshot.station(),randomUUID(),booking.shipmentId(),"SITE-A",randomUUID(),
                "TEST",Instant.EPOCH.plusNanos(1),snapshot.parcels()));
    }

    @Test void rescheduleKeepsOriginalHistoryAnchorSeparateFromAssignableSlot() {
        var changed = new Ref(snapshot.request().id(), 2);
        var nextSlot = new Slot(ref(), slot.end(), slot.end().plusSeconds(60), slot.zone());
        var station = new Ref(snapshot.station().id(), 2);
        var later = new Current(new Snapshot(changed, booking, ref(), station, nextSlot, snapshot.parcels()),
                booking, snapshot.parcels());
        Access scope = (holder, purpose, request, site) -> {
            assertSame(physical, holder);
            assertEquals(Purpose.ASSIGNMENT, purpose);
            assertEquals(changed, request);
            assertEquals(station.id(), site);
        };
        View escaped = PickupRequestView.projectResult(physical, scope, Purpose.ASSIGNMENT, changed,
                station.id(), later, this::checkSource, () -> current, view -> {
                    assertSame(later, view.result());
                    assertThrows(IllegalStateException.class, () -> view.originalBooking(new Object()));
                    assertSame(current, view.originalBooking(physical));
                    assertSame(nextSlot, ((Current)view.result()).snapshot().slot());
                    return view;
                });
        assertThrows(IllegalStateException.class, () -> escaped.originalBooking(physical));
        Access courier = (holder, purpose, request, site) -> {
            assertSame(physical, holder);
            assertEquals(Purpose.COLLECTION, purpose);
            assertEquals(changed, request);
            assertEquals(station.id(), site);
            if (revoked) throw new SecurityException();
        };
        PickupRequestView.projectResult(physical, courier, Purpose.COLLECTION, changed, station.id(), later,
                this::checkSource, () -> current, view -> {
                    assertSame(current, view.originalBooking(physical));
                    assertSame(later, view.result());
                    return null;
                });
        assertThrows(SecurityException.class, () -> PickupRequestView.projectResult(physical, courier,
                Purpose.COLLECTION, changed, station.id(), later, this::checkSource,
                () -> { revoked = true; return current; }, view -> view.originalBooking(physical)));
        var wrong = new Current(new Snapshot(snapshot.request(), booking, ref(), snapshot.station(), slot,
                List.of(first)), booking, List.of(first));
        var foreign = new Current(new Snapshot(ref(), booking, ref(), station, slot, snapshot.parcels()),
                booking, snapshot.parcels());
        for (var mismatch : List.of(wrong, foreign, later))
            assertThrows(IllegalStateException.class, () -> PickupRequestView.projectResult(physical, scope,
                    Purpose.ASSIGNMENT, changed, station.id(), later, this::checkSource, () -> mismatch,
                    view -> view.originalBooking(physical)));
        assertThrows(IllegalStateException.class, () -> PickupRequestView.projectResult(physical, scope,
                Purpose.ASSIGNMENT, changed, station.id(), later, this::checkSource,
                () -> { stale = true; return current; }, view -> view.originalBooking(physical)));
    }

    private final BookedRoute route = new BookedRoute(booking, "dataset-v1", "ROAD_STANDARD", "FROM", "TO");

    private <T> T routeView(Purpose purpose, Result result, java.util.function.Function<Snapshot, BookedRoute> reader,
                            java.util.function.Function<PickupRequestView, T> action) {
        return PickupRequestView.projectResult(physical, access(purpose), purpose, snapshot.request(),
                snapshot.station().id(), result, this::checkSource, () -> fail("No history needed"), reader, action);
    }

    @Test void bookedRouteRequiresLiveScopedViewAndNeverRunsForReceiptRecovery() {
        for (Purpose purpose : Purpose.values()) {
            var escaped = routeView(purpose, current, locked -> {
                assertTrue(purpose == Purpose.ASSIGNMENT || purpose == Purpose.COLLECTION);
                assertSame(snapshot, locked);
                return route;
            }, view -> {
                assertThrows(IllegalStateException.class, () -> view.bookedRoute(new Object()));
                if (purpose == Purpose.ASSIGNMENT || purpose == Purpose.COLLECTION)
                    assertSame(route, view.bookedRoute(physical));
                else assertThrows(IllegalStateException.class, () -> view.bookedRoute(physical));
                return view;
            });
            assertThrows(IllegalStateException.class, () -> escaped.bookedRoute(physical));
        }
        assertSame(current, routeView(Purpose.ASSIGNMENT, current, ignored -> fail("Recovery must skip route"),
                view -> view.originalBooking(physical)));
        for (Result absent : List.of(Unavailable.STALE, new Cancelled(snapshot.request())))
            routeView(Purpose.ASSIGNMENT, absent, ignored -> fail("No current request"), view ->
                    assertThrows(IllegalStateException.class, () -> view.bookedRoute(physical)));
        assertFalse(route.toString().contains("FROM"));
    }

    @Test void bookedRouteRejectsSubstitutedOrMissingSourceAndRechecksRevocation() {
        var other = new BookedRoute(new Booking(booking.preparation(), randomUUID(), booking.shipmentId()),
                "dataset-v1", "ROAD_STANDARD", "FROM", "TO");
        assertThrows(IllegalStateException.class, () -> routeView(Purpose.ASSIGNMENT, current,
                ignored -> other, view -> view.bookedRoute(physical)));
        assertThrows(IllegalStateException.class, () -> routeView(Purpose.ASSIGNMENT, current,
                ignored -> null, view -> view.bookedRoute(physical)));
        for (String malformed : List.of("", " TO", "A B", "X".repeat(33)))
            assertThrows(IllegalStateException.class, () ->
                    new BookedRoute(booking, "dataset-v1", "ROAD_STANDARD", "FROM", malformed));
        assertThrows(SecurityException.class, () -> routeView(Purpose.COLLECTION, current,
                ignored -> { revoked = true; return route; }, view -> view.bookedRoute(physical)));
        revoked = false;
        assertThrows(IllegalStateException.class, () -> routeView(Purpose.ASSIGNMENT, current,
                ignored -> { stale = true; return route; }, view -> view.bookedRoute(physical)));
    }

    @Test void onlyLiveAssignmentAndCollectionViewsCanResolveOriginalBooking() {
        for (Purpose purpose : Purpose.values())
            PickupRequestView.project(physical, access(purpose), purpose, current, this::checkSource, view -> {
                if (purpose == Purpose.ASSIGNMENT || purpose == Purpose.COLLECTION)
                    assertSame(current, view.originalBooking(physical));
                else assertThrows(IllegalStateException.class, () -> view.originalBooking(physical));
                return null;
            });
        for (Result missing : List.of(Unavailable.STALE, new Cancelled(snapshot.request())))
            PickupRequestView.projectResult(physical, access(Purpose.ASSIGNMENT), Purpose.ASSIGNMENT,
                    snapshot.request(), snapshot.station().id(), missing, this::checkSource,
                    () -> fail("must not query history"), view -> {
                        assertThrows(IllegalStateException.class, () -> view.originalBooking(physical));
                        return null;
                    });
    }

    @Test void staleOrCancelledRequestsNeverAuthorizeScansOrBypassRevocation() {
        for (Result result : List.of(new Cancelled(snapshot.request()), Unavailable.STALE)) {
            revoked = false;
            PickupRequestView.projectResult(physical, access(Purpose.COLLECTION), Purpose.COLLECTION,
                    snapshot.request(), snapshot.station().id(), result, this::checkSource, view -> {
                        assertSame(result, view.result());
                        assertThrows(IllegalStateException.class,
                                () -> view.requireCollectionScan(physical, first, code));
                        return null;
                    });
            assertThrows(SecurityException.class, () -> PickupRequestView.projectResult(physical,
                    access(Purpose.RECEIVING), Purpose.RECEIVING, snapshot.request(), snapshot.station().id(),
                    result, () -> revoked = true, view -> fail()));
        }
    }

    @Test void rejectsMismatchedRequestOrStationBeforeDisclosure() {
        assertThrows(IllegalStateException.class, () -> PickupRequestView.projectResult(physical,
                access(Purpose.ASSIGNMENT), Purpose.ASSIGNMENT, snapshot.request(), randomUUID(),
                current, this::checkSource, view -> fail()));
        assertThrows(IllegalStateException.class, () -> PickupRequestView.projectResult(physical,
                access(Purpose.ASSIGNMENT), Purpose.ASSIGNMENT, snapshot.request(), snapshot.station().id(),
                new Cancelled(ref()), this::checkSource, view -> fail()));
    }

    @Test void recordedScansMatchOnlyExactLabelsAndNeverReplaceRawScans() throws Exception {
        String hash = digest(code);
        String other = digest(PilotLabelRenderer.barcode(second.parcelId()));
        String padded = digest(code + " ");
        for (var p : List.of(Purpose.COLLECTION, Purpose.RECEIVING)) {
            PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
                checkRecorded(view, p, physical, first, hash);
                checkRecorded(view, p, physical, second, other);
                for (String wrong : new String[]{null, "", code, other, padded, hash + " ", "A".repeat(64)})
                    assertEquals("PICKUP_SCAN_MISMATCH", assertThrows(IllegalArgumentException.class,
                            () -> checkRecorded(view, p, physical, first, wrong)).getMessage());
                for (Binding wrong : new Binding[]{null, new Binding(first.parcelId(), randomUUID()),
                        new Binding(randomUUID(), booking.shipmentId())})
                    assertThrows(IllegalArgumentException.class, () -> checkRecorded(view, p, physical, wrong, hash));
                assertThrows(IllegalArgumentException.class, () -> {
                    if (p == Purpose.COLLECTION) view.requireCollectionScan(physical, first, hash);
                    else view.requireReceivingScan(physical, first, hash);
                });
                return null;
            });
        }
    }

    private static void checkRecorded(View view, Purpose purpose, Object resource, Binding parcel, String hash) {
        if (purpose == Purpose.COLLECTION) view.requireRecordedCollectionScan(resource, parcel, hash);
        else view.requireRecordedReceivingScan(resource, parcel, hash);
    }

    @Test void recordedChecksEnforcePurposePhysicalResourceThreadAndLifetime() throws Exception {
        String hash = digest(code);
        for (var p : Purpose.values()) {
            View expired = PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
                for (var operation : List.of(Purpose.COLLECTION, Purpose.RECEIVING)) {
                    if (p != operation)
                        assertThrows(IllegalStateException.class, () -> checkRecorded(view, operation, physical, first, hash));
                    assertThrows(IllegalStateException.class, () -> checkRecorded(view, operation, new Object(), first, hash));
                    CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class,
                            () -> checkRecorded(view, operation, physical, first, hash))).join();
                }
                return view;
            });
            assertThrows(IllegalStateException.class, () -> expired.requireRecordedCollectionScan(physical, first, hash));
            assertThrows(IllegalStateException.class, () -> expired.requireRecordedReceivingScan(physical, first, hash));
        }
    }

    @Test void recordedChecksRejectChangedAuthorityOrSourceBeforeReturning() throws Exception {
        String hash = digest(code);
        for (var p : List.of(Purpose.COLLECTION, Purpose.RECEIVING)) {
            for (boolean revoke : List.of(true, false)) {
                int[] checks = {0};
                Access authority = (resource, purpose, request, station) -> {
                    access(p).requireCurrent(resource, purpose, request, station);
                    if (++checks[0] == 3 && revoke) throw new SecurityException();
                };
                Runnable source = () -> {
                    if (checks[0] == 3) throw new IllegalStateException("STALE");
                };
                Class<? extends RuntimeException> failure = revoke ? SecurityException.class : IllegalStateException.class;
                assertThrows(failure, () ->
                        PickupRequestView.project(physical, authority, p, current, source, view -> {
                            checkRecorded(view, p, physical, first, hash);
                            fail("A stale digest check returned to Dispatch");
                            return null;
                        }));
                assertEquals(3, checks[0]);
            }
        }
    }

    @Test void verifiedCollectionMatchesBothOriginalLabelsBeforeCustody() {
        var p = Purpose.COLLECTION;
        var result = PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
            view.requireCollectionScan(physical, first, code);
            view.requireCollectionScan(physical, second, PilotLabelRenderer.barcode(second.parcelId()));
            return view.result();
        });
        assertSame(current, result);
    }

    @Test void rejectsForeignShipmentSubstitutionAndNonCanonicalBarcodesUniformly() {
        var p = Purpose.COLLECTION;
        PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
            for (var wrong : List.of(second, new Binding(first.parcelId(), randomUUID()),
                    new Binding(randomUUID(), booking.shipmentId()))) {
                assertEquals("PICKUP_SCAN_MISMATCH", assertThrows(IllegalArgumentException.class,
                        () -> view.requireCollectionScan(physical, wrong, code)).getMessage());
            }
            for (String wrong : new String[]{null, "", code + " ", code.substring(5), "apt-" + code})
                assertEquals("PICKUP_SCAN_MISMATCH", assertThrows(IllegalArgumentException.class,
                        () -> view.requireCollectionScan(physical, first, wrong)).getMessage());
            return null;
        });
    }

    @Test void assignmentReceivingAndOlderViewsDoNotGrantScanAuthority() {
        for (var p : List.of(Purpose.RECEIVING, Purpose.ASSIGNMENT))
            PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
                assertThrows(IllegalStateException.class, () -> view.requireCollectionScan(physical, first, code));
                return null;
            });
        View old = new View() {
            public Result result() { return current; }
            public void requireCurrent(Object resource) { assertSame(physical, resource); }
        };
        assertThrows(IllegalStateException.class, () -> old.requireCollectionScan(physical, first, code));
        assertThrows(IllegalStateException.class, () -> old.requireReceivingScan(physical, first, code));
        assertThrows(IllegalStateException.class, () -> old.requireRecordedCollectionScan(physical, first, code));
        assertThrows(IllegalStateException.class, () -> old.requireRecordedReceivingScan(physical, first, code));
    }

    @Test void receivingMatchesExactBookingLabelsWithoutUsingCollectionAuthority() {
        var p = Purpose.RECEIVING;
        PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
            view.requireReceivingScan(physical, second, PilotLabelRenderer.barcode(second.parcelId()));
            view.requireReceivingScan(physical, first, code);
            assertSame(current, view.result());
            assertThrows(IllegalStateException.class, () -> view.requireCollectionScan(physical, first, code));
            return null;
        });
        for (var wrong : List.of(Purpose.COLLECTION, Purpose.ASSIGNMENT))
            PickupRequestView.project(physical, access(wrong), wrong, current, this::checkSource, view -> {
                assertThrows(IllegalStateException.class, () -> view.requireReceivingScan(physical, first, code));
                return null;
            });
    }

    @Test void receivingRejectsMismatchedScansWithoutRevealingOtherBookings() {
        var p = Purpose.RECEIVING;
        PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
            for (var wrong : new Binding[]{null, second, new Binding(first.parcelId(), randomUUID()),
                    new Binding(randomUUID(), booking.shipmentId())})
                assertEquals("PICKUP_SCAN_MISMATCH", assertThrows(IllegalArgumentException.class,
                        () -> view.requireReceivingScan(physical, wrong, code)).getMessage());
            for (var raw : new String[]{null, "", " " + code, code.substring(5), code + " "})
                assertEquals("PICKUP_SCAN_MISMATCH", assertThrows(IllegalArgumentException.class,
                        () -> view.requireReceivingScan(physical, first, raw)).getMessage());
            return null;
        });
    }

    @Test void receivingRequiresLiveAuthorityUnchangedSourceAndSameTransaction() {
        var p = Purpose.RECEIVING;
        var leaked = new AtomicReference<View>();
        assertThrows(SecurityException.class, () ->
                PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
                    leaked.set(view);
                    assertThrows(IllegalStateException.class, () -> view.requireReceivingScan(new Object(), first, code));
                    CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class,
                            () -> view.requireReceivingScan(physical, first, code))).join();
                    view.requireReceivingScan(physical, first, code);
                    revoked = true;
                    view.requireReceivingScan(physical, second, PilotLabelRenderer.barcode(second.parcelId()));
                    return null;
                }));
        revoked = false;
        assertThrows(IllegalStateException.class, () -> leaked.get().requireReceivingScan(physical, first, code));
        assertThrows(IllegalStateException.class, () ->
                PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
                    view.requireReceivingScan(physical, first, code);
                    stale = true;
                    return true;
                }));
    }

    @Test void onlyOriginalResourceThreadAndCallbackCanCheckALabel() {
        var p = Purpose.COLLECTION;
        View leaked = PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
            assertThrows(IllegalStateException.class, () -> view.requireCollectionScan(new Object(), first, code));
            CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class,
                    () -> view.requireCollectionScan(physical, first, code))).join();
            return view;
        });
        assertThrows(IllegalStateException.class, () -> leaked.requireCollectionScan(physical, first, code));
        assertThrows(IllegalStateException.class, leaked::result);
    }

    @Test void preparationMatchesOnlyTheExactReviewedLabelSet() {
        var other = PilotLabelRenderer.barcode(second.parcelId());
        var verified = PickupPreparationLabels.match(snapshot, current, List.of(other, code));
        assertEquals(snapshot.parcels(), verified);
        assertThrows(UnsupportedOperationException.class, verified::clear);
        for (var invalid : List.of(List.of(code), List.of(code, code), List.of(code, other, other),
                List.of(code, PilotLabelRenderer.barcode(randomUUID())), List.of(code, " " + other),
                List.of(code, other.toLowerCase(java.util.Locale.ROOT)), List.of(code, booking.shipmentId().toString()),
                java.util.Arrays.asList(code, null))) {
            var failure = assertThrows(IllegalArgumentException.class,
                    () -> PickupPreparationLabels.match(snapshot, current, invalid));
            assertEquals("PICKUP_PREPARATION_LABEL_MISMATCH", failure.getMessage());
        }
    }

    @Test void preparationCannotReuseScansForAnotherRevisionOrUnavailableRequest() {
        var labels = List.of(code, PilotLabelRenderer.barcode(second.parcelId()));
        var changed = new Ref(snapshot.request().id(), snapshot.request().version() + 1);
        var load = snapshot.parcels();
        for (var different : List.of(
                new Snapshot(changed, booking, snapshot.coverage(), snapshot.station(), slot, load),
                new Snapshot(snapshot.request(), booking, ref(), snapshot.station(), slot, load),
                new Snapshot(snapshot.request(), booking, snapshot.coverage(), ref(), slot, load),
                new Snapshot(snapshot.request(), booking, snapshot.coverage(), snapshot.station(),
                        new Slot(ref(), slot.start(), slot.end(), slot.zone()), load),
                new Snapshot(snapshot.request(), new Booking(ref(), booking.quoteId(), booking.shipmentId()),
                        snapshot.coverage(), snapshot.station(), slot, load))) {
            assertThrows(IllegalStateException.class, () -> PickupPreparationLabels.match(different, current, labels));
        }
        assertThrows(IllegalStateException.class,
                () -> PickupPreparationLabels.match(snapshot, new Cancelled(changed), labels));
        for (var unavailable : Unavailable.values()) {
            assertThrows(IllegalStateException.class, () -> PickupPreparationLabels.match(snapshot, unavailable, labels));
        }
    }

    @Test void lateRevocationAndChangedSourceAbortAndCloseTheView() {
        var p = Purpose.COLLECTION;
        var leaked = new AtomicReference<View>();
        assertThrows(SecurityException.class, () ->
                PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
                    leaked.set(view);
                    revoked = true;
                    view.requireCollectionScan(physical, first, code);
                    return null;
                }));
        revoked = false;
        assertThrows(IllegalStateException.class, leaked.get()::result);
        assertThrows(IllegalStateException.class, () ->
                PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
                    view.requireCollectionScan(physical, first, code);
                    stale = true;
                    return true;
                }));
    }
}
