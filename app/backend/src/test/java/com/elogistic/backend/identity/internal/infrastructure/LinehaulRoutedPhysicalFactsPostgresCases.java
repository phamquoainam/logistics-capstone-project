package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.internal.infrastructure.*;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcHistoricalTariffServices;
import com.elogistic.backend.workflow.internal.*;
import java.util.*;
import javax.sql.DataSource;
import static org.junit.jupiter.api.Assertions.*;

/** Same genuine reroute and full Receiving, existing physical read only. No assignment/NONE/eligibility or device claim. */
final class LinehaulRoutedPhysicalFactsPostgresCases {
    private static DestinationDeliveryFacts.Access access(OperationalStaffAdmission ops,OperationalStaffAdmission.Context c){return new DestinationDeliveryFacts.Access(){
        public UUID accountId(){ops.requireCurrent(c);return c.actor().accountId();}public UUID sessionId(){ops.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){ops.requireCurrent(c);return c.actor().securityVersion();}public UUID requestId(){ops.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){ops.requireCurrent(c,resource);}
    };}
    private static Map<String,String> facts(AdminOnboardingPostgresFixture f)throws Exception{
        try(var c=f.database().migrationConnection();var s=c.createStatement()){s.execute("SET ROLE "+f.database().owner());return LinehaulRoutedReadPostgresCases.facts(c);}
    }
    static void verify(AdminOnboardingPostgresFixture f,DataSource source,OperationalStaffAdmission ops,UUID trip,UUID receiver)throws Exception{
        assertEquals("86",f.database().flyway("86",f.realm()).info().current().getVersion().toString());
        var receiving=new LinehaulReceivingWorkflow(ops,null,new JdbcLinehaulTransport(source,true,"TEST"),new JdbcLinehaulReceiving(source,true,"TEST"),new JdbcStationParcelReads(source,true));
        var received=ops.execute("routed-receiving-ops",UUID.randomUUID(),c->receiving.receivingRoutedDetail(c,receiver,trip));
        assertEquals("RECEIVED",received.trip().state());assertEquals(2,received.destinationHeldParcelIds().size());
        var before=facts(f);var port=new JdbcDestinationDeliveryFacts(source,true,"TEST");
        var originals=new JdbcStationParcelRoutingReads(source,new JdbcStationParcelReads(source,true),new JdbcHistoricalTariffServices(source,true),true);
        var checks=new DestinationPhysicalChecks(originals);
        var page=ops.execute("routed-physical-read",UUID.randomUUID(),c->port.list(access(ops,c),receiver,null,null,25,view->{
            var actual=view.page();assertEquals(DestinationDeliveryFacts.SCHEMA,actual.schemaVersion());assertEquals(2,actual.total());assertEquals(2,actual.items().size());
            assertEquals(receiver,actual.site().id());assertEquals("HUB",actual.site().type());
            assertEquals(new HashSet<>(received.destinationHeldParcelIds()),new HashSet<>(actual.items().stream().map(DestinationDeliveryFacts.Held::parcelId).toList()));
            for(var held:actual.items()){
                assertEquals(3,held.custodyVersion());assertEquals(1,held.completedLegs());assertTrue(held.discrepancies().isEmpty());assertNotNull(held.currentMovementId());
                var receipt=held.receiving();assertNotNull(receipt);assertEquals(trip,receipt.tripId());assertEquals(received.receivingReceipts().getFirst().id(),receipt.receiptId());
                assertEquals(receiver,receipt.route().destinationSiteId());assertNotEquals(received.trip().route().destinationSiteId(),receipt.route().destinationSiteId());
                assertEquals(received.effectiveRoute().effectiveLeg().linkId(),receipt.route().linkId());
                var binding=new StationParcelReads.Binding(held.parcelId(),held.shipmentId());
                var physical=assertInstanceOf(DestinationPhysicalChecks.Verified.class,checks.read(view,binding,v->v));
                assertEquals(List.of(DestinationPhysicalChecks.Blocker.INTERMEDIATE_SITE),physical.blockers(),"Same booked area must remain intermediate, never delivery eligible");
            }return actual;
        }));
        var sorting = StationSortingCommandPostgresCases.workflow(source, ops);
        var continuations = received.effectiveRoute().continuations();
        assertFalse(continuations.isEmpty());
        // Both parcels in this cohort share the same frozen onward hop. Read each
        // through the actual Sorting workflow after the alternate Hub receipt.
        var onward = continuations.getFirst().hops().getFirst();
        for (var continuation : continuations) {
            assertEquals(List.of(onward), continuation.hops());
            assertEquals(onward.destinationSiteId(), continuation.finalSiteId());
        }
        assertEquals(receiver, onward.originSiteId());
        for (var held : page.items()) {
            var detail = ops.execute("routed-physical-read", UUID.randomUUID(),
                c -> sorting.detailLeg(c, receiver, held.parcelId()));
            assertEquals(held.parcelId(), detail.item().parcelId());
            assertEquals(held.shipmentId(), detail.item().shipmentId());
            assertEquals(onward, detail.item().proposedRoute());
            assertEquals("UNSORTED", detail.item().readiness());
        }
        assertEquals(2,page.items().size());assertEquals(before,facts(f),"Physical read must not mutate custody, route, commercial, receipt or audit facts");
        System.out.println("GENUINE_REROUTED_RECEIVING_CURRENT_PHYSICAL_FACTS_PASS_NOT_DELIVERY_ELIGIBLE");
    }
    private LinehaulRoutedPhysicalFactsPostgresCases(){}
}
