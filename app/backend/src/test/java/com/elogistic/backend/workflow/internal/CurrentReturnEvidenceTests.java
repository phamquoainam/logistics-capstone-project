package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.StationHandbackReads;
import com.elogistic.backend.dispatch.api.StationHandbackReads.Received;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.RequestedReturns;
import com.elogistic.backend.orders.api.ReturnApprovals;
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
}
