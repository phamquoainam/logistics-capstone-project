package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.BookingChargeFacts.*;
import com.elogistic.backend.pricing.api.BusinessQuotes;
import com.elogistic.backend.pricing.api.PilotQuotes;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class BookingChargeFactsTests {
    private final JsonMapper json = JsonMapper.builder().build();
    private final UUID shipment = UUID.randomUUID(), quote = UUID.randomUUID(), org = UUID.randomUUID(), facility = UUID.randomUUID();
    private final Instant at = Instant.parse("2026-12-03T00:00:00Z");
    private final List<PilotQuotes.Parcel> parcels = List.of(new PilotQuotes.Parcel(700,100,100,100), new PilotQuotes.Parcel(1100,100,100,100));
    private final List<PilotQuotes.Line> lines = List.of(new PilotQuotes.Line(1,700,1000,28000),new PilotQuotes.Line(2,1100,1500,31000));
    private JdbcDataSource source;
    private JdbcTemplate jdbc;
    private TransactionTemplate transaction;
    private JdbcBookingChargeFacts facts;
    @BeforeEach void setup() {
        source = new JdbcDataSource(); source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source); jdbc.execute("CREATE SCHEMA orders");
        jdbc.execute("CREATE TABLE orders.pilot_shipment(id UUID,owner_type VARCHAR(16),organization_id UUID,facility_id UUID,quote_id UUID,total_vnd BIGINT,code VARCHAR(80),quote_snapshot VARCHAR)");
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source)); facts = new JdbcBookingChargeFacts(source, true);
    }
    private <T> T tx(Supplier<T> work) { return transaction.execute(status -> work.get()); }
    private Binding binding(boolean business) { return new Binding(shipment,business?"BUSINESS":"PERSONAL",business?org:null,business?facility:null,quote,59000); }
    private PilotQuotes.Route route() { return new PilotQuotes.Route("DATASET-1","ORIGIN","DESTINATION","INTRA","STATION"); }
    private void insert(boolean business) {
        Object snapshot = business ? new BusinessQuotes.Quote(quote,org,facility,UUID.randomUUID(),UUID.randomUUID(),1,UUID.randomUUID(),1,"HISTORICAL-TARIFF",route(),parcels,lines,59000,"SIMULATION_NOT_TAX_INVOICE",at,at.plusSeconds(900),null)
            : new PilotQuotes.Quote(quote,UUID.randomUUID(),UUID.randomUUID(),1,"HISTORICAL-TARIFF",route(),parcels,lines,59000,"SIMULATION_NOT_TAX_INVOICE",at,at.plusSeconds(900),null);
        jdbc.update("INSERT INTO orders.pilot_shipment VALUES(?,?,?,?,?,59000,'AP-BOOKED',?)",shipment,business?"BUSINESS":"PERSONAL",business?org:null,business?facility:null,quote,json.writeValueAsString(snapshot));
    }
    @Test void personalAndBusinessReturnOnlyStoredPriceFactsWithoutRepricingOrContactData() {
        for (boolean business : List.of(false,true)) {
            jdbc.update("DELETE FROM orders.pilot_shipment"); insert(business);
            var physical = new Object[1]; int[] checks = {0};
            Snapshot result = tx(() -> facts.get(resource -> {
                assertInstanceOf(ConnectionHolder.class,resource);
                if(physical[0]==null)physical[0]=resource;assertSame(physical[0],resource);checks[0]++;
            },binding(business)));
            assertEquals(2,checks[0]);assertEquals("HISTORICAL-TARIFF",result.tariffVersion());assertEquals(quote,result.quoteId());
            assertEquals(59000,result.totalVnd());assertEquals(2,result.feeLines().size());
            assertEquals(List.of(1,2),result.feeLines().stream().map(Line::parcelNumber).toList());
            assertEquals(business,result.contractId()!=null);assertEquals(business,result.contractVersion()!=null);
            String serialized=json.writeValueAsString(result);
            for(String forbidden:List.of("accountId","creatorAccountId","recipient","sender","address","phone","parcels"))assertFalse(serialized.contains('"'+forbidden+'"'));
            assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_shipment",Integer.class));
        }
    }
    @Test void missingOrMismatchedStoredBindingFailsClosedIncludingNullFacility() {
        insert(true);
        for(Binding wrong:List.of(
                new Binding(UUID.randomUUID(),"BUSINESS",org,facility,quote,59000),
                new Binding(shipment,"BUSINESS",UUID.randomUUID(),facility,quote,59000),
                new Binding(shipment,"BUSINESS",org,null,quote,59000),
                new Binding(shipment,"BUSINESS",org,facility,UUID.randomUUID(),59000),
                new Binding(shipment,"BUSINESS",org,facility,quote,1),
                new Binding(shipment,"PERSONAL",null,null,quote,59000)))
            assertThrows(IllegalStateException.class,()->tx(()->facts.get(resource->{},wrong)));
    }
    @Test void escapedDisabledRevokedAndCorruptSnapshotCannotReturnDetail() {
        insert(false);
        assertThrows(IllegalStateException.class,()->facts.get(resource->{},binding(false)));
        assertThrows(IllegalStateException.class,()->tx(()->new JdbcBookingChargeFacts(source,false).get(resource->{},binding(false))));
        int[] checks={0};assertThrows(SecurityException.class,()->tx(()->facts.get(resource->{if(++checks[0]==2)throw new SecurityException("REVOKED");},binding(false))));
        String raw=jdbc.queryForObject("SELECT quote_snapshot FROM orders.pilot_shipment",String.class);
        jdbc.update("UPDATE orders.pilot_shipment SET quote_snapshot=?",raw.replace("\"feeVnd\":28000","\"feeVnd\":1"));
        assertThrows(IllegalStateException.class,()->tx(()->facts.get(resource->{},binding(false))));
    }
}
