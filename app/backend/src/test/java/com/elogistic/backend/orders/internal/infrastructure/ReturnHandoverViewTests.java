package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads.UnavailableReason;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads.*;
import com.elogistic.backend.orders.api.ReturnRoutingReads;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Handback;
import com.elogistic.backend.orders.internal.infrastructure.JdbcReturnRoutingReads.Evidence;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Route;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Selection;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import com.elogistic.backend.pricing.api.HistoricalTariffServices;
import com.elogistic.backend.pricing.api.HistoricalTariffServices.Service;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.Test;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class ReturnHandoverViewTests {
    private final Object tx = new Object();
    private final Revision authorization = new Revision(randomUUID(), 3);
    private final Origin original = new DropOff(new Revision(randomUUID(), 1));
    private final UUID account = randomUUID(), shipment = randomUUID();
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final Business business = new Business(randomUUID(), randomUUID());
    private boolean membership = true, source = true, hold;
    private final UUID decider = randomUUID(), assignedPlanner = randomUUID();
    private UUID activePlanner = assignedPlanner;

    private final ReturnRoutingReads.Access planning = new ReturnRoutingReads.Access() {
        public UUID plannerId(Object resource, Selection selection) {
            assertSame(tx,resource);
            return activePlanner;
        }
        public void requireCurrent(Object resource,Selection selection) {
            assertSame(tx,resource);
            if (!membership || !authorization.equals(selection.authorization())) throw new SecurityException();
        }
        public void requirePlanning(Object resource,Route route,List<Handback> handbacks) {
            assertSame(tx,resource);
            assertEquals(route.selection().parcels(),handbacks.stream().map(Handback::parcel).toList());
            assertThrows(UnsupportedOperationException.class,handbacks::clear);
            if (hold) throw new SecurityException();
        }
    };

    private Evidence evidence(Route route) {
        return new Evidence(route,route.selection().parcels().stream()
                .map(parcel -> new Handback(parcel,new Revision(randomUUID(),1),randomUUID())).toList(),decider);
    }

    @Test void routingUsesOnlyTheDecidedSetAndTheOriginalBookingWithoutSenderData() {
        for (var point:List.of(original,new Pickup(new Revision(randomUUID(),1)))) {
            var decision=current(business,point).decision();
            var route=Route.from(decision);
            var exact=new Selection(authorization,shipment,List.of(b,a));
            assertEquals(decision.booking().preparation(),route.preparation());
            assertEquals(decision.booking().quoteId(),route.quoteId());
            assertEquals(point,route.origin());
            assertEquals(exact,route.selection());
            assertFalse(route.toString().contains(business.organizationId().toString()));
            assertEquals(4,Route.class.getRecordComponents().length);
            var proof=evidence(route);
            var first=proof.handbacks().get(0);
            assertThrows(IllegalStateException.class,()->new Evidence(route,List.of(first),decider));
            assertThrows(IllegalStateException.class,()->new Evidence(route,List.of(first,first),decider));
            assertThrows(IllegalArgumentException.class,()->new Handback(first.parcel(),first.designation(),new UUID(0,0)));
            var escaped=JdbcReturnRoutingReads.project(tx,exact,planning,assignedPlanner,proof,()->{},view -> {
                assertEquals(route,view.requireCurrent(tx,exact));
                assertThrows(IllegalStateException.class,()->view.requireCurrent(new Object(),exact));
                java.util.concurrent.CompletableFuture.runAsync(()->assertThrows(IllegalStateException.class,()->view.requireCurrent(tx,exact))).join();
                return view;
            });
            assertThrows(IllegalStateException.class,()->escaped.requireCurrent(tx,exact));
            for (var changed:List.of(new Selection(authorization,shipment,List.of(a)),
                    new Selection(new Revision(authorization.id(),2),shipment,List.of(a,b))))
                assertThrows(IllegalStateException.class,()->JdbcReturnRoutingReads.project(tx,changed,planning,assignedPlanner,proof,
                        ()->{},view -> fail()));
        }
        assertThrows(IllegalArgumentException.class,()->new Selection(new Revision(randomUUID(),1),shipment,List.of(a)));
        for (var bad:List.of(List.<Binding>of(),List.of(a,a),List.of(new Binding(a.parcelId(),randomUUID()))))
            assertThrows(IllegalArgumentException.class,()->new Selection(authorization,shipment,bad));
    }

    @Test void routingRejectsUnverifiedUseAndLateHoldRevocationOrChangedSource() {
        var route=Route.from(current(new Personal(account),original).decision());
        var selection=route.selection();
        Runnable verify=()->{if (!source) throw new IllegalStateException();};
        var proof=evidence(route);
        assertThrows(IllegalStateException.class,()->JdbcReturnRoutingReads.project(tx,selection,planning,assignedPlanner,proof,verify,v->true));
        for (UUID invalid : new UUID[]{decider,null,new UUID(0,0)}) {
            activePlanner=invalid;
            assertThrows(IllegalStateException.class,()->JdbcReturnRoutingReads.project(tx,selection,planning,invalid,proof,verify,v->fail()));
        }
        for (String change:List.of("hold","revoked","source","actor")) {
            activePlanner=assignedPlanner;
            membership=source=true;
            hold=false;
            var failure=assertThrows(RuntimeException.class,()->JdbcReturnRoutingReads.project(tx,selection,planning,assignedPlanner,proof,
                    verify,v->{
                        v.requireCurrent(tx,selection);
                        if (change.equals("actor")) activePlanner=randomUUID();
                        hold=change.equals("hold");
                        membership=!change.equals("revoked");
                        source=!change.equals("source");
                        return true;
                    }));
            assertTrue(change.equals("source") || change.equals("actor")
                    ? failure instanceof IllegalStateException : failure instanceof SecurityException);
        }
    }

    private Current current(Sender sender, Origin point) {
        var booking = new Booking(new Revision(randomUUID(), 1), randomUUID(), shipment, sender, point);
        return new Current(new Decision(authorization, booking, List.of(a, b)), new Recipient(account, sender));
    }

    private final Access access = new Access() {
        public void requireCurrent(Object resource, Revision ref) {
            assertSame(tx, resource);
            assertEquals(authorization, ref);
        }
        public void requireHandover(Object resource, Current c) {
            if (hold || !membership) throw new SecurityException();
        }
    };

    private View verify(Result result) {
        return ReturnHandoverView.project(tx, authorization, access, result, () -> {
            if (!source) throw new IllegalStateException();
        }, v -> {
            assertSame(result, v.result());
            if (result instanceof Current c)
                v.requireExact(tx, c.decision().booking().origin(), account, List.of(b, a));
            return v;
        });
    }

    @Test void requiresVerifiedOwnerOrExactOrganizationAndFacility() {
        var personal = new Personal(account);
        var home = current(personal, original);
        verify(home);
        assertThrows(SecurityException.class, () -> new Current(home.decision(), new Recipient(randomUUID(), personal)));
        var pickup = current(business, new Pickup(new Revision(randomUUID(), 2)));
        verify(pickup);
        for (Sender wrong : List.of(personal, new Business(randomUUID(), business.facilityId()),
                new Business(business.organizationId(), randomUUID()))) {
            assertThrows(SecurityException.class, () -> new Current(pickup.decision(), new Recipient(account, wrong)));
        }
        assertFalse(pickup.toString().contains(account.toString()));
        assertThrows(IllegalStateException.class, () -> ReturnHandoverView.project(tx,
                new Revision(authorization.id(), 4), access, pickup, () -> {}, v -> fail()));
    }

    @Test void rejectsWrongOriginRecipientAndAnyMismatchInAuthorizedSet() {
        var current = current(business, original);
        ReturnHandoverView.project(tx, authorization, access, current, () -> {}, view -> {
            var correct = List.of(a, b);
            for (Origin other : List.of(new Pickup(((DropOff) original).originalStation()),
                    new DropOff(new Revision(randomUUID(), 1))))
                assertThrows(SecurityException.class, () -> view.requireExact(tx, other, account, correct));
            assertThrows(SecurityException.class, () -> view.requireExact(tx, original, randomUUID(), correct));
            for (var wrong : List.of(List.of(a), List.of(a, b, new Binding(randomUUID(), shipment))))
                assertThrows(SecurityException.class, () -> view.requireExact(tx, original, account, wrong));
            for (var wrong : List.of(List.<Binding>of(), List.of(a, a), List.of(a, new Binding(b.parcelId(), randomUUID()))))
                assertThrows(IllegalArgumentException.class, () -> view.requireExact(tx, original, account, wrong));
            return null;
        });
    }

    @Test void staleSourceHoldRevocationAndEscapedViewsFailClosed() {
        var current = current(business, original);
        var closed = verify(current);
        assertThrows(IllegalStateException.class, closed::result);
        var missing = new Unavailable(UnavailableReason.SOURCE_UNAVAILABLE);
        ReturnHandoverView.project(tx, authorization, access, missing, () -> {}, view -> {
            assertThrows(IllegalStateException.class, () -> view.requireExact(tx, original, account, List.of(a, b)));
            return null;
        });
        assertThrows(SecurityException.class, () -> ReturnHandoverView.project(tx, authorization,
                access, current, () -> {}, view -> {
                    assertThrows(IllegalStateException.class, () -> view.requireCurrent(new Object()));
                    java.util.concurrent.CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class, view::result)).join();
                    view.requireExact(tx, original, account, List.of(a, b));
                    membership = false;
                    return null;
                }));
        membership = true;
        hold = true;
        assertThrows(SecurityException.class, () -> verify(current));
        hold = false;
        source = false;
        assertThrows(IllegalStateException.class, () -> verify(current));
    }
    private final JdbcDataSource returnServiceSource = returnServiceDataSource();
    private final String bookedTariffVersion = "BOOKED-V1";
    private static JdbcDataSource returnServiceDataSource() {
        var data=new JdbcDataSource(); data.setURL("jdbc:h2:mem:"+UUID.randomUUID()); return data;
    }
    @Test void outboundAreasAndServiceStayBoundToTheApprovedSelection() {
        var shipment = UUID.randomUUID();
        var items = java.util.List.of(new Binding(UUID.randomUUID(), shipment), new Binding(UUID.randomUUID(), shipment));
        var selection = new Selection(new Revision(UUID.randomUUID(), 2), shipment, items);
        var route = new Route(selection, new Revision(UUID.randomUUID(), 1), UUID.randomUUID(),
                new DropOff(new Revision(UUID.randomUUID(), 1)));
        var raw = """
                {"id":"%s","tariffVersion":"BOOKED-V1","route":{"originCode":"AREA-A","destinationCode":"AREA-B",
                "datasetVersion":"DATA-V3","classification":"INTER","dropOffCode":"ST-A"}}
                """.formatted(route.quoteId());
        new TransactionTemplate(new DataSourceTransactionManager(returnServiceSource)).executeWithoutResult(status -> {
            var resource = TransactionSynchronizationManager.getResource(returnServiceSource);
            var reader = new JdbcBusinessReturnService(returnServiceSource,"TEST",()->true,(proof, requested) -> {
                proof.requireCurrent(resource);
                assertEquals(bookedTariffVersion, requested);
                return new Service(requested, "BOOKED_SERVICE");
            });
            var issued = reader.project(resource, route, raw);
            assertEquals(new ReturnRoutingReads.BookedRoute(selection, "BOOKED_SERVICE",
                    "DATA-V3","AREA-A","AREA-B","ST-A",route.origin()), issued.booked());
            assertNotEquals(issued, reader.project(resource, route, raw.replace("DATA-V3", "DATA-V4")));
            assertNotEquals(issued, reader.project(resource, route, raw.replace("AREA-A", "AREA-C")));
            assertFalse(issued.booked().toString().contains("AREA-A"));
            for (String bad : new String[]{raw.replace("DATA-V3",""), raw.replace("originCode","returnServiceSource"),
                    raw.replace("\"AREA-B\"","null"), raw.replace(route.quoteId().toString(),UUID.randomUUID().toString())}) {
                assertThrows(IllegalStateException.class, () -> reader.project(resource, route, bad));
            }
            var stale = new Selection(new Revision(selection.authorization().id(), 3), shipment, items);
            var other = new Route(stale, route.preparation(), route.quoteId(), route.origin());
            assertThrows(IllegalStateException.class, () -> reader.project(resource, other, raw));
        });
    }

    @Test void originalVersionOnlyOnTheIssuedThreadAndResource() {
        var escaped = new java.util.concurrent.atomic.AtomicReference<HistoricalTariffServices.Access>();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(returnServiceSource));
        tx.executeWithoutResult(status -> {
            var resource = TransactionSynchronizationManager.getResource(returnServiceSource);
            var service = JdbcBusinessReturnService.resolve((proof, requested) -> {
                assertEquals(bookedTariffVersion, requested);
                proof.requireCurrent(resource);
                escaped.set(proof);
                assertThrows(IllegalStateException.class, () -> proof.requireCurrent(new Object()));
                java.util.concurrent.CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class,
                        () -> proof.requireCurrent(resource))).join();
                return new Service(requested, "ORIGINAL_SERVICE");
            }, resource, returnServiceSource, bookedTariffVersion);
            assertEquals("ORIGINAL_SERVICE", service.serviceCode());
            assertThrows(IllegalStateException.class, () -> escaped.get().requireCurrent(resource));
        });
    }

    @Test void missingOrIncompatibleSourcesNeverSelectADefaultService() {
        assertThrows(IllegalStateException.class, () ->
                new JdbcBusinessReturnService(returnServiceSource, "LOCAL", () -> true, (a,v) -> fail()));
        assertThrows(IllegalStateException.class, () ->
                JdbcBusinessReturnService.resolve((a,v) -> fail(), new Object(), returnServiceSource, bookedTariffVersion));
        new TransactionTemplate(new DataSourceTransactionManager(returnServiceSource)).executeWithoutResult(status -> {
            var resource = TransactionSynchronizationManager.getResource(returnServiceSource);
            for (var bad : new Service[]{null, new Service("LATEST","ROAD"), new Service(bookedTariffVersion,null),
                    new Service(bookedTariffVersion,""), new Service(bookedTariffVersion,"bad service")}) {
                assertThrows(IllegalStateException.class, () ->
                        JdbcBusinessReturnService.resolve((a,v) -> bad, resource, returnServiceSource, bookedTariffVersion));
            }
            for (String invalid : new String[]{null, "", "  ", "A".repeat(65)}) {
                assertThrows(IllegalStateException.class, () ->
                        JdbcBusinessReturnService.resolve((a,v) -> fail(), resource, returnServiceSource, invalid));
            }
        });
    }
}
