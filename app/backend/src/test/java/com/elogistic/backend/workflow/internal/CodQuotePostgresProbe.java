package com.elogistic.backend.workflow.internal;
import java.util.UUID;
import java.util.Map;
import java.util.List;
import java.time.Clock;
import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcBusinessQuotes;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcPilotQuoteStore;
import static org.junit.jupiter.api.Assertions.*;
public final class CodQuotePostgresProbe {
    public static UUID book(javax.sql.DataSource ds, byte[] secret, Clock clock, BusinessQuotes.Access access,
              com.elogistic.backend.orders.internal.infrastructure.JdbcBusinessPreparations drafts,
              com.elogistic.backend.orders.internal.infrastructure.BusinessPreparationProtection protection,
              UUID draft,long version, UUID bookingKey, boolean invalidate,
              java.util.Optional<com.elogistic.backend.finance.internal.infrastructure.JdbcBusinessCodBookings.FreshCoverage> issuer){
        return book(ds,secret,clock,access,drafts,protection,draft,version,bookingKey,invalidate,issuer,null);
    }
    static UUID book(javax.sql.DataSource ds, byte[] secret, Clock clock, BusinessQuotes.Access access,
              com.elogistic.backend.orders.internal.infrastructure.JdbcBusinessPreparations drafts,
              com.elogistic.backend.orders.internal.infrastructure.BusinessPreparationProtection protection,
              UUID draft,long version, UUID bookingKey, boolean invalidate,
              java.util.Optional<com.elogistic.backend.finance.internal.infrastructure.JdbcBusinessCodBookings.FreshCoverage> issuer,
              RoadService service){
        var keys=new JdbcPilotQuoteStore(ds,Map.of("v1",secret),"v1",service!=null);
        var stamp=clock.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var policy=new BusinessCodQuotePolicy.Policy(BusinessCodQuotePolicy.Edition.BUSINESS_COD_CASH_V1, BusinessCodBrowserConfiguration.START,BusinessCodBrowserConfiguration.END);
        var active=new java.util.concurrent.atomic.AtomicReference<>(policy);
        var quotes=new JdbcBusinessQuotes(ds,keys,clock,true,BusinessCodQuotePolicy.pricing("TEST",active::get));
        var route=new PilotQuotes.Route("ARGO-SIM-COVERAGE-1","SIM-A1","SIM-A2","INTRA","SIM-DROP-A1");
        var parcels=List.of(new PilotQuotes.Parcel(500,100,100,100),new PilotQuotes.Parcel(600,100,100,100));
        var request=new BusinessQuotes.Request(draft,version,null,route,parcels,true,345678L,null,service);
        var quoteKey=UUID.randomUUID();
        if(service!=null) {
            var excessive=new BusinessQuotes.Request(draft,version,null,route,parcels,true,10_000_001L,null,service);
            assertEquals("COD_AMOUNT_INVALID",assertThrows(IllegalArgumentException.class,
                ()->quotes.create(access,excessive,UUID.randomUUID())).getMessage());
        }
        var q=quotes.create(access,request,quoteKey);
        if(service!=null) {
            assertEquals(keys.dropOffOffers(stamp).get(service).version(),q.tariffVersion());
            assertEquals(q.id(),quotes.create(access,request,quoteKey).id());
        }
        var restrictions=new com.elogistic.backend.orders.internal.infrastructure.JdbcDeliveryRestrictionReads(ds,true,
             java.util.Optional::empty,5,BusinessCodQuotePolicy.restrictions("TEST",active::get,clock));
        var shipping=new com.elogistic.backend.orders.internal.infrastructure.JdbcBusinessShipments(ds,drafts,protection,clock,true,restrictions);
        var orders=(com.elogistic.backend.orders.api.BusinessPreparations.Access)access;
        var finance=(com.elogistic.backend.finance.api.BusinessObligations.Access)access;
        var ready=shipping.requireBookable(orders,draft,version);
        UUID id=UUID.randomUUID();
        var consumed=quotes.consume(access,q.id(),draft,version,id);
        var shipment=shipping.confirm(orders,ready,consumed,bookingKey,id);
        assertEquals(q.codSelection(),shipment.quote().codSelection());
        assertFalse(tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(shipment).contains("codSelection"));
        new com.elogistic.backend.finance.internal.infrastructure.JdbcBusinessObligations(ds,clock,true)
            .recordUnpaid(finance,null,id,q.id(),shipment.totalVnd());
        var terminal=new com.elogistic.backend.orders.internal.infrastructure.JdbcTerminalDeliveryFacts(ds,"TEST",()->true);
        var facts=new com.elogistic.backend.dispatch.internal.infrastructure.JdbcCurrentDeliveryFacts(ds,
             new com.elogistic.backend.dispatch.internal.infrastructure.JdbcDestinationDeliveryFacts(ds,true,"TEST"),terminal,"TEST",()->true);
        var terms=new FreshDeliveryBaselineWorkflow(terminal,facts).initializeFreshCod(bookingKey,shipment,finance,
             BusinessCodQuotePolicy.selection(consumed,"TEST"),"TEST",active::get,clock,
             new com.elogistic.backend.finance.internal.infrastructure.JdbcBusinessCodBookings(ds,"TEST",issuer));
        assertEquals(345678L,terms.expected().minorUnits());
        assertEquals(2,terms.bookedParcelIds().size());
        assertEquals(shipment,shipping.replay(orders,draft,version,q.id(),bookingKey).orElseThrow());
        if(invalidate) active.set(null);
        return id;
    }
}
