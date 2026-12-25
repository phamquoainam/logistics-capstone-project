package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.StationHandbackReads;
import com.elogistic.backend.dispatch.api.StationHandbackReads.Received;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.RequestedReturns;
import com.elogistic.backend.orders.api.ReturnApprovals;
import com.elogistic.backend.orders.api.ReturnRoutingReads;
import com.elogistic.backend.orders.api.ReturnHandoverReads.DropOff;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Handback;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Contract-level rows only. This does not install a Station receipt provider. */
class CurrentReturnEvidenceTests {
    private final Object holder = new Object();
    private final Revision action = new Revision(randomUUID(),1);
    private final UUID shipment = randomUUID(), station = randomUUID(), actor = randomUUID();
    private final RequestedReturns.Item low = new RequestedReturns.Item(
            UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff"),new Revision(randomUUID(),1));
    private final RequestedReturns.Item high = new RequestedReturns.Item(
            UUID.fromString("80000000-0000-0000-0000-000000000000"),new Revision(randomUUID(),1));
    private final RequestedReturns orders = new RequestedReturns() {
        @Override public <T> T withRequest(Access access, Revision requested, Function<View,T> work) {
            assertEquals(action,requested);
            return work.apply(resource -> {
                assertSame(holder,resource);
                assertEquals(actor,access.requireDecider(resource,requested));
                return new Selection(action,shipment,station,List.of(low,high));
            });
        }
    };

    private Received row(RequestedReturns.Item item, UUID site, Revision designation) {
        return new Received(new Binding(item.parcel(),shipment),designation,randomUUID(),
                new Revision(site,1),randomUUID(),3,Instant.parse("2026-12-18T02:00:00Z"));
    }
    private final Received first = row(high,station,high.designation());
    private final Received second = row(low,station,low.designation());

    private StationHandbackReads provider(Supplier<List<Received>> rows) {
        return new StationHandbackReads() {
            @Override public <T> T withCurrent(Access access,Selection selection,Function<Proof,T> work) {
                assertEquals(action,selection.action());
                assertEquals(shipment,selection.shipmentId());
                assertEquals(List.of(high.parcel(),low.parcel()),
                        selection.parcels().stream().map(Expected::parcelId).toList());
                access.requireCurrent(holder,selection);
                return work.apply((resource,expected) -> {
                    assertSame(holder,resource);
                    assertEquals(selection,expected);
                    return rows.get();
                });
            }
        };
    }

    @Test void preservesParcelDesignationsAcrossUnsignedDatabaseAndJavaOrdering() {
        var rows = List.of(first,second);
        var seen = new AtomicInteger();
        var result = CurrentReturnEvidence.review(holder,action,(r,a) -> actor,orders,site -> {
            assertEquals(station,site);
            return provider(() -> { seen.incrementAndGet(); return rows; });
        }, facts -> facts.stream().map(Received::movementId).toList());
        assertEquals(List.of(first.movementId(),second.movementId()),result);
        assertEquals(2,seen.get());

        var duty=new ReturnApprovals.Duty(actor,randomUUID(),1);
        var admission=new ReturnApprovals.Access() {
            public ReturnApprovals.Duty requireDuty(Object resource,Revision request) {
                assertSame(holder,resource);
                assertEquals(action,request);
                return duty;
            }
            public void requireEligible(Object resource,Revision request,List<Handback> facts) {
                assertSame(holder,resource);
                assertEquals(action,request);
                assertEquals(List.of(new Handback(first.parcel(),high.designation(),first.receiptId()),
                        new Handback(second.parcel(),low.designation(),second.receiptId())),facts);
            }
        };
        var cmd=new ReturnApprovals.Command(action,randomUUID());
        assertThrows(IllegalArgumentException.class,()->new ReturnApprovals.Command(new Revision(action.id(),2),randomUUID()));
        var receipt=new ReturnApprovals.Receipt(new Revision(action.id(),2),randomUUID(),Instant.now());
        ReturnApprovals approvals=(issuer,command,live)->live.withCurrent(facts->{
            assertSame(admission,issuer);
            assertSame(cmd,command);
            issuer.requireEligible(holder,command.request(),facts);
            return receipt;
        });
        assertSame(receipt,CurrentReturnEvidence.approve(holder,cmd,admission,orders,site->provider(()->rows),approvals));
        var checks=new AtomicInteger();
        assertThrows(IllegalStateException.class,()->CurrentReturnEvidence.approve(holder,cmd,admission,orders,
                site->provider(()->checks.incrementAndGet()==1 ? rows : List.of()),approvals));
        assertEquals(2,checks.get());
    }

    @Test void rejectsMissingDuplicateForeignOrMisboundProofBeforeWork() {
        assertThrows(IllegalStateException.class,()->provider(()->List.of(first,second)).requireDecisionDuty(holder,action));
        assertThrows(IllegalStateException.class,()->orders.receiptStation((r,a)->actor,action));
        for (var rows : List.of(List.of(first),List.of(first,first),
                List.of(first,row(low,randomUUID(),low.designation())),
                List.of(first,row(low,station,high.designation())))) {
            assertThrows(IllegalStateException.class,() -> CurrentReturnEvidence.review(holder,action,
                    (r,a) -> actor,orders,site -> provider(() -> rows),facts -> fail("Invalid evidence escaped")));
        }
    }

    @Test void lostOrChangedStationProofInvalidatesTheResult() {
        var count = new AtomicInteger();
        assertThrows(IllegalStateException.class,() -> CurrentReturnEvidence.review(holder,action,
                (r,a) -> actor,orders,site -> provider(() -> count.incrementAndGet()==1
                        ? List.of(first,second) : List.of(first,row(low,station,low.designation()))),facts -> true));
        assertEquals(2,count.get());
        assertThrows(IllegalStateException.class,() -> CurrentReturnEvidence.review(holder,action,
                (r,a) -> actor,orders,site -> null,facts -> fail("No provider")));
    }
    private final ReturnRoutingReads.Selection planned = new ReturnRoutingReads.Selection(
            new Revision(action.id(),2),shipment,List.of(first.parcel(),second.parcel()));
    private final ReturnRoutingReads.Route plannedRoute = new ReturnRoutingReads.Route(planned,
            new Revision(randomUUID(),1),randomUUID(),new DropOff(new Revision(randomUUID(),1)));
    private final ReturnRoutingReads.BookedRoute booked = new ReturnRoutingReads.BookedRoute(
            planned,"ROAD_STANDARD","BOOKED-DATA","AREA-A","AREA-B","BOOKED-DROP",plannedRoute.origin());
    private final List<Handback> plannedRows=List.of(
            new Handback(first.parcel(),first.designation(),first.receiptId()),
            new Handback(second.parcel(),second.designation(),second.receiptId()));
    private final ReturnRoutingReads.Access planner=new ReturnRoutingReads.Access() {
        public void requireCurrent(Object resource,ReturnRoutingReads.Selection selection) {
            assertSame(holder,resource);assertEquals(planned,selection);
        }
        public UUID plannerId(Object resource,ReturnRoutingReads.Selection selection) {
            requireCurrent(resource,selection);return actor;
        }
        public void requirePlanning(Object resource,ReturnRoutingReads.Route route,List<Handback> rows) {
            requireCurrent(resource,route.selection());assertEquals(plannedRoute,route);
            assertEquals(plannedRows,rows);
        }
    };
    private final com.elogistic.backend.dispatch.api.StationSorting.Access physical =
            new com.elogistic.backend.dispatch.api.StationSorting.Access() {
        public UUID accountId(){return actor;}
        public UUID sessionId(){return actor;}
        public UUID requestId(){return actor;}
        public long securityVersion(){return 1;}
        public void requireCurrent(Object resource){assertSame(holder,resource);}
        public void requireHeld(UUID parcel,UUID selectedShipment){assertEquals(shipment,selectedShipment);}
    };
    private ReturnRoutingReads.Services service(AtomicBoolean current,boolean issuePlan,
                                                ReturnRoutingReads.BookedRoute result) {
        return new ReturnRoutingReads.Services() {
            public <T> T withBookedRoute(ReturnRoutingReads.Access access,ReturnRoutingReads.Selection selected,
                    BiFunction<ReturnRoutingReads.View,ReturnRoutingReads.BookedRoute,T> work) {
                access.requireCurrent(holder,selected);
                ReturnRoutingReads.View view=(resource,expected)->{
                    if(!current.get())throw new IllegalStateException("SOURCE_CHANGED");
                    access.requireCurrent(resource,expected);
                    if(issuePlan)access.requirePlanning(resource,plannedRoute,plannedRows);
                    return plannedRoute;
                };
                return work.apply(view,result);
            }
        };
    }
    @Test void reversePlanningUsesTheSameBookedServiceAndExactCommittedHandbacks() {
        var value=CurrentReturnEvidence.plan(holder,planned,planner,physical,service(new AtomicBoolean(true),true,booked),
                (original,plan)->{
                    assertSame(booked,original);assertEquals(planned,plan.returnPlan(holder).selected());
                    assertEquals(planned.parcels(),plan.returnPlan(holder).handbacks().stream().map(Handback::parcel).toList());
                    assertEquals(actor,plan.accountId());plan.requireHeld(low.parcel(),shipment);
                    return "PLANNED_USING_EXISTING_ADAPTERS";
                });
        assertEquals("PLANNED_USING_EXISTING_ADAPTERS",value);
    }
    @Test void reversePlanningRejectsMissingProofOrAnotherBookedSelectionBeforeWork() {
        assertThrows(IllegalStateException.class,()->CurrentReturnEvidence.plan(holder,planned,planner,physical,
                service(new AtomicBoolean(true),false,booked),(b,p)->fail("No source proof")));
        var foreign=new ReturnRoutingReads.Selection(new Revision(randomUUID(),2),shipment,planned.parcels());
        var wrong=new ReturnRoutingReads.BookedRoute(foreign,"ROAD_STANDARD","BOOKED-DATA","AREA-A","AREA-B","BOOKED-DROP",plannedRoute.origin());
        assertThrows(IllegalStateException.class,()->CurrentReturnEvidence.plan(holder,planned,planner,physical,
                service(new AtomicBoolean(true),true,wrong),(b,p)->fail("Wrong decision")));
    }
    @Test void reversePlanningRechecksSourceAfterConsumerAndRejectsForeignTransactions() {
        var current=new AtomicBoolean(true);
        assertThrows(IllegalStateException.class,()->CurrentReturnEvidence.plan(holder,planned,planner,physical,
                service(current,true,booked),(b,p)->{current.set(false);return true;}));
        assertThrows(IllegalStateException.class,()->CurrentReturnEvidence.plan(new Object(),planned,planner,physical,
                service(new AtomicBoolean(true),true,booked),(b,p)->fail("Foreign transaction")));
    }
    @Test void reversePlanningAccessCannotEscapeOrSwitchThreadParcelOrTransaction() {
        var escaped=new java.util.concurrent.atomic.AtomicReference<CurrentReturnEvidence.PlanningAccess>();
        CurrentReturnEvidence.plan(holder,planned,planner,physical,service(new AtomicBoolean(true),true,booked),(b,a)->{
            escaped.set(a);
            assertThrows(IllegalStateException.class,()->a.requireCurrent(new Object()));
            assertThrows(IllegalStateException.class,()->a.requireHeld(randomUUID(),shipment));
            java.util.concurrent.CompletableFuture.runAsync(()->assertThrows(IllegalStateException.class,a::accountId)).join();
            return true;
        });
        assertThrows(IllegalStateException.class,()->escaped.get().returnPlan(holder));
    }

    private final UUID reverseLink=randomUUID();
    private final com.elogistic.backend.orders.api.StationParcelReads.Parcel returnParcel=
            new com.elogistic.backend.orders.api.StationParcelReads.Parcel(low.parcel(),shipment,"AP-P-source",
                    "AT_STATION","AT_STATION",1);
    private com.elogistic.backend.merchant.api.NetworkCoverageReads.Availability reversePublication() {
        return new com.elogistic.backend.merchant.api.NetworkCoverageReads.Availability(true,null,booked.datasetVersion(),
                booked.serviceCode(),station,((DropOff)plannedRoute.origin()).originalStation().id(),reverseLink,3L);
    }
    private com.elogistic.backend.merchant.api.OperationsCoverageReads.Validity reverseWindow() {
        return new com.elogistic.backend.merchant.api.OperationsCoverageReads.Validity(randomUUID(),2,Instant.EPOCH,null);
    }
    private com.elogistic.backend.dispatch.api.StationNetworkRoutes.Route reverseRoute(long originalStationVersion) {
        return new com.elogistic.backend.dispatch.api.StationNetworkRoutes.Route(station,2,
                ((DropOff)plannedRoute.origin()).originalStation().id(),"BOOKED-DROP",originalStationVersion,
                reverseLink,3,booked.datasetVersion(),booked.serviceCode(),"AREA-B","AREA-A",Instant.EPOCH,null);
    }
    private com.elogistic.backend.dispatch.api.StationSorting.Facts reverse(
            com.elogistic.backend.merchant.api.NetworkCoverageReads.Availability publication,
            com.elogistic.backend.merchant.api.OperationsCoverageReads.Validity window,
            com.elogistic.backend.dispatch.api.StationNetworkRoutes.Route route,
            com.elogistic.backend.orders.api.StationParcelReads.Parcel parcel) {
        var coverage=org.mockito.Mockito.mock(com.elogistic.backend.merchant.api.OperationsCoverageReads.class);
        var network=org.mockito.Mockito.mock(com.elogistic.backend.dispatch.api.StationNetworkRoutes.class);
        org.mockito.Mockito.when(coverage.resolve(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq("AREA-B"),
                org.mockito.ArgumentMatchers.eq("AREA-A"),org.mockito.ArgumentMatchers.eq("ROAD_STANDARD")))
                .thenAnswer(i->{i.<com.elogistic.backend.merchant.api.OperationsCoverageReads.Access>getArgument(0).requireCurrent(holder);
                    return new com.elogistic.backend.merchant.api.OperationsCoverageReads.Resolution(publication,window);});
        org.mockito.Mockito.when(network.validate(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenAnswer(i->{
            var admitted=i.<com.elogistic.backend.dispatch.api.StationNetworkRoutes.Access>getArgument(0);
            var candidate=i.<com.elogistic.backend.dispatch.api.StationNetworkRoutes.Candidate>getArgument(1);
            admitted.requireCurrent(holder);admitted.requireHeld(parcel.parcelId(),parcel.shipmentId(),station);
            assertEquals("AREA-B",candidate.originAreaCode());assertEquals("AREA-A",candidate.destinationAreaCode());
            assertEquals("RETURN-SITE",candidate.dropOffCode());assertEquals(booked.serviceCode(),candidate.serviceCode());
            assertEquals(reverseLink,candidate.linkId());
            assertThrows(IllegalStateException.class,()->admitted.requireHeld(parcel.parcelId(),parcel.shipmentId(),randomUUID()));
            return route;
        });
        return CurrentReturnEvidence.plan(holder,planned,planner,physical,service(new AtomicBoolean(true),true,booked),
                (original,admitted)->CurrentReturnEvidence.reverseLeg(holder,original,admitted,station,"RETURN-SITE",parcel,coverage,network));
    }
    @Test void reverseRoutingRequiresSeparatePublicationAndKeepsOriginalBookingFacts() {
        var result=reverse(reversePublication(),reverseWindow(),reverseRoute(1),returnParcel);
        assertEquals(booked.datasetVersion(),result.bookingDatasetVersion());
        assertEquals("BOOKED-DROP",result.dropOffCode());assertEquals(1,result.handlingVersion());
        assertEquals("AREA-B",result.route().originAreaCode());assertEquals("AREA-A",result.route().destinationAreaCode());
        assertEquals(((DropOff)booked.origin()).originalStation().id(),result.route().destinationSiteId());
        assertNotEquals("RETURN-SITE",result.dropOffCode());
    }
    @Test void reverseRoutingDeniesWrongPublicationFrozenPointAndParcelBeforeWrite() {
        var valid=reversePublication();
        for(var unavailable:java.util.Arrays.asList(null,
                new com.elogistic.backend.merchant.api.NetworkCoverageReads.Availability(false,"UNAVAILABLE",null,null,null,null,null,null),
                new com.elogistic.backend.merchant.api.NetworkCoverageReads.Availability(true,null,"OTHER-DATA",valid.serviceCode(),station,valid.destinationSiteId(),reverseLink,3L),
                new com.elogistic.backend.merchant.api.NetworkCoverageReads.Availability(true,null,valid.datasetVersion(),"OTHER_SERVICE",station,valid.destinationSiteId(),reverseLink,3L),
                new com.elogistic.backend.merchant.api.NetworkCoverageReads.Availability(true,null,valid.datasetVersion(),valid.serviceCode(),randomUUID(),valid.destinationSiteId(),reverseLink,3L),
                new com.elogistic.backend.merchant.api.NetworkCoverageReads.Availability(true,null,valid.datasetVersion(),valid.serviceCode(),station,randomUUID(),reverseLink,3L))) {
            assertThrows(IllegalStateException.class,()->reverse(unavailable,reverseWindow(),reverseRoute(1),returnParcel));
        }
        assertThrows(IllegalStateException.class,()->reverse(valid,null,reverseRoute(1),returnParcel));
        assertThrows(IllegalStateException.class,()->reverse(valid,new com.elogistic.backend.merchant.api.OperationsCoverageReads.Validity(
                randomUUID(),1,Instant.EPOCH,null),reverseRoute(1),returnParcel));
        assertThrows(IllegalStateException.class,()->reverse(valid,reverseWindow(),reverseRoute(2),returnParcel));
        var another=new com.elogistic.backend.orders.api.StationParcelReads.Parcel(randomUUID(),shipment,"AP-P-foreign","AT_STATION","AT_STATION",1);
        assertThrows(IllegalStateException.class,()->reverse(valid,reverseWindow(),reverseRoute(1),another));
        var moved=new com.elogistic.backend.orders.api.StationParcelReads.Parcel(returnParcel.parcelId(),shipment,"AP-P-source","IN_TRANSIT","AT_STATION",1);
        assertThrows(IllegalStateException.class,()->reverse(valid,reverseWindow(),reverseRoute(1),moved));
        var forged=new ReturnRoutingReads.BookedRoute(planned,booked.serviceCode(),booked.datasetVersion(),booked.originCode(),
                booked.destinationCode(),booked.dropOffCode(),new DropOff(new Revision(randomUUID(),1)));
        assertThrows(IllegalStateException.class,()->CurrentReturnEvidence.plan(holder,planned,planner,physical,
                service(new AtomicBoolean(true),true,forged),(b,a)->fail("Another original point escaped")));
        var wrongData=new ReturnRoutingReads.BookedRoute(planned,booked.serviceCode(),"OTHER-DATA",booked.originCode(),
                booked.destinationCode(),booked.dropOffCode(),booked.origin());
        var coverage=org.mockito.Mockito.mock(com.elogistic.backend.merchant.api.OperationsCoverageReads.class);
        var network=org.mockito.Mockito.mock(com.elogistic.backend.dispatch.api.StationNetworkRoutes.class);
        assertThrows(IllegalStateException.class,()->CurrentReturnEvidence.plan(holder,planned,planner,physical,
                service(new AtomicBoolean(true),true,booked),(b,a)->CurrentReturnEvidence.reverseLeg(
                        holder,wrongData,a,station,"RETURN-SITE",returnParcel,coverage,network)));
        org.mockito.Mockito.verifyNoInteractions(coverage,network);
    }
}
