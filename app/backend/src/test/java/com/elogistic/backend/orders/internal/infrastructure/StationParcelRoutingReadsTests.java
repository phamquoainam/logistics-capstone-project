package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import com.elogistic.backend.orders.internal.StationParcelRoutingConfiguration;
import com.elogistic.backend.pricing.api.HistoricalTariffServices;
import java.util.*;
import java.util.function.Supplier;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class StationParcelRoutingReadsTests {
    private JdbcDataSource source; private JdbcTemplate jdbc; private TransactionTemplate tx;
    private JdbcStationParcelReads parcels; private HistoricalTariffServices tariffs; private JdbcStationParcelRoutingReads facts;
    private final UUID shipment=UUID.randomUUID(),parcel=UUID.randomUUID(),quote=UUID.randomUUID(),event=UUID.randomUUID();
    private final JsonMapper json=JsonMapper.builder().build();
    @BeforeEach void setup(){
        source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA orders");
        jdbc.execute("CREATE TABLE orders.pilot_shipment(id UUID PRIMARY KEY,owner_type VARCHAR,booking_state VARCHAR,quote_id UUID,quote_snapshot VARCHAR)");
        jdbc.execute("CREATE TABLE orders.pilot_parcel(id UUID PRIMARY KEY,shipment_id UUID)");
        jdbc.execute("CREATE TABLE orders.pilot_tracking_event(id UUID PRIMARY KEY,shipment_id UUID,version BIGINT,event_type VARCHAR,occurred_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE orders.pilot_parcel_event(event_id UUID,shipment_id UUID,parcel_id UUID PRIMARY KEY,event_type VARCHAR,occurred_at TIMESTAMP)");
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));parcels=new JdbcStationParcelReads(source,true);
        // Scoped public-port fixture. Pricing's own tests exercise its historical database read.
        tariffs=(a,v)->{a.requireCurrent(TransactionSynchronizationManager.getResource(source));if(!"HISTORICAL-2026".equals(v))throw new IllegalStateException("UNKNOWN_VERSION");return new HistoricalTariffServices.Service(v,"LEGACY_SERVICE");};
        facts=reader(tariffs,true);
    }
    private JdbcStationParcelRoutingReads reader(HistoricalTariffServices service,boolean enabled){return new JdbcStationParcelRoutingReads(source,parcels,service,enabled);}
    private StationParcelReads.Binding binding(){return new StationParcelReads.Binding(parcel,shipment);}
    private Map<String,Object> snapshot(){return new LinkedHashMap<>(Map.of("id",quote.toString(),"tariffVersion","HISTORICAL-2026","accountId",UUID.randomUUID().toString(),"totalVnd",59000,
        "route",new LinkedHashMap<>(Map.of("datasetVersion","BOOKED-DATASET-1","originCode","AREA-A","destinationCode","AREA-B","classification","INTER","dropOffCode","STATION-A"))));}
    private void insert(String owner){
        jdbc.update("INSERT INTO orders.pilot_shipment VALUES(?,?,'CONFIRMED',?,?)",shipment,owner,quote,json.writeValueAsString(snapshot()));
        jdbc.update("INSERT INTO orders.pilot_parcel VALUES(?,?)",parcel,shipment);
        jdbc.update("INSERT INTO orders.pilot_tracking_event VALUES(?,?,1,'CARRIER_ACCEPTED_AT_STATION','2026-12-01')",event,shipment);
        jdbc.update("INSERT INTO orders.pilot_parcel_event VALUES(?,?,?,'CARRIER_ACCEPTED_AT_STATION','2026-12-01')",event,shipment,parcel);
    }
    private StationParcelReads.Access access(){return new StationParcelReads.Access(){
        public void requireCurrent(Object physical){assertInstanceOf(ConnectionHolder.class,physical);assertSame(TransactionSynchronizationManager.getResource(source),physical);}
        public void requireHeld(StationParcelReads.Binding b){if(!binding().equals(b))throw new SecurityException("FOREIGN_HELD_BINDING");}
    };}
    private <T>T inTx(Supplier<T> work){return tx.execute(status->work.get());}
    @Test void personalAndBusinessKeepHistoricalServiceAndBookedRouteWithoutPrivateData(){
        for(String owner:List.of("PERSONAL","BUSINESS")){
            for(String table:List.of("pilot_parcel_event","pilot_tracking_event","pilot_parcel","pilot_shipment"))jdbc.update("DELETE FROM orders."+table);
            insert(owner);var result=inTx(()->facts.get(access(),binding()));
            assertEquals("LEGACY_SERVICE",result.serviceCode());assertEquals("BOOKED-DATASET-1",result.datasetVersion());assertEquals("AREA-B",result.destinationCode());assertEquals("STATION-A",result.dropOffCode());assertEquals(1,result.handlingVersion());
            assertEquals(Set.of("parcelId","shipmentId","serviceCode","datasetVersion","originCode","destinationCode","classification","dropOffCode","handlingVersion"),json.readTree(json.writeValueAsString(result)).propertyNames());
            assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event",Integer.class));
        }
    }
    @Test void missingMismatchedEventQuoteOrServiceBindingCannotReturnRouting(){
        insert("PERSONAL");assertThrows(SecurityException.class,()->inTx(()->facts.get(access(),new StationParcelReads.Binding(UUID.randomUUID(),shipment))));
        jdbc.update("UPDATE orders.pilot_parcel_event SET event_id=?",UUID.randomUUID());assertThrows(IllegalStateException.class,()->inTx(()->facts.get(access(),binding())));
        jdbc.update("UPDATE orders.pilot_parcel_event SET event_id=?",event);jdbc.update("UPDATE orders.pilot_shipment SET quote_id=?",UUID.randomUUID());assertThrows(IllegalStateException.class,()->inTx(()->facts.get(access(),binding())));
        jdbc.update("UPDATE orders.pilot_shipment SET quote_id=?",quote);
        assertThrows(IllegalStateException.class,()->inTx(()->reader((a,v)->{throw new IllegalStateException("MISSING_SERVICE");},true).get(access(),binding())));
        assertThrows(IllegalStateException.class,()->inTx(()->reader((a,v)->new HistoricalTariffServices.Service("FOREIGN_VERSION","CURRENT_SERVICE"),true).get(access(),binding())));
    }
    @Test void currentAuthorityHoldingAndHandlingAreRecheckedAcrossBothOwnerReads(){
        insert("BUSINESS");assertThrows(IllegalStateException.class,()->facts.get(access(),binding()));assertThrows(IllegalStateException.class,()->inTx(()->reader(tariffs,false).get(access(),binding())));
        boolean[] revoked={false};var guarded=new StationParcelReads.Access(){public void requireCurrent(Object p){access().requireCurrent(p);if(revoked[0])throw new SecurityException("REVOKED");}public void requireHeld(StationParcelReads.Binding b){access().requireHeld(b);}};
        var revoking=reader((a,v)->{var s=tariffs.get(a,v);revoked[0]=true;return s;},true);assertThrows(SecurityException.class,()->inTx(()->revoking.get(guarded,binding())));
        var changing=reader((a,v)->{var s=tariffs.get(a,v);jdbc.update("UPDATE orders.pilot_tracking_event SET version=2");return s;},true);assertThrows(IllegalStateException.class,()->inTx(()->changing.get(access(),binding())));
        jdbc.update("UPDATE orders.pilot_tracking_event SET version=1");
        var releasing=reader((a,v)->{var s=tariffs.get(a,v);revoked[0]=true;return s;},true);revoked[0]=false;
        var held=new StationParcelReads.Access(){public void requireCurrent(Object p){access().requireCurrent(p);}public void requireHeld(StationParcelReads.Binding b){access().requireHeld(b);if(revoked[0])throw new SecurityException("RELEASED");}};
        assertThrows(SecurityException.class,()->inTx(()->releasing.get(held,binding())));
    }
    @Test void malformedSnapshotFailsClosedWithoutInventingCurrentRouteEligibility(){
        insert("PERSONAL");String valid=json.writeValueAsString(snapshot());
        for(String raw:List.of("{",valid+" {}",valid.replace("\"INTER\"","\"IN_TRANSIT\""),valid.replace("\"dropOffCode\":\"STATION-A\"","\"dropOffCode\":\"\""),valid.replace("\"tariffVersion\":","\"tariffVersion\":\"DUPLICATE\",\"tariffVersion\":"))){
            jdbc.update("UPDATE orders.pilot_shipment SET quote_snapshot=?",raw);assertThrows(IllegalStateException.class,()->inTx(()->facts.get(access(),binding())));
        }
        // Preserve immutable facts; current route eligibility belongs to Dispatch/Network.
        jdbc.update("UPDATE orders.pilot_shipment SET quote_snapshot=?",valid.replace("\"AREA-B\"","\"AREA-A\"").replace("\"INTER\"","\"INTRA\""));
        assertEquals("INTRA",inTx(()->facts.get(access(),binding())).classification());
    }
    @Test void ownerLocalBeanExposesRoutingOnlyWithinMatchingSortingSandbox(){
        insert("BUSINESS");
        for(String mode:List.of("LOCAL","TEST")){
            var env=sortingEnvironment().withProperty("shipping.pilot.environment",mode)
                .withProperty("identity.admin-dashboard.environment",mode)
                .withProperty("shipping.pilot.station-sorting-enabled","true");
            try(var context=new AnnotationConfigApplicationContext()){
                context.setEnvironment(env);
                context.registerBean(javax.sql.DataSource.class,()->source);
                context.registerBean(StationParcelReads.class,()->parcels);
                context.registerBean(HistoricalTariffServices.class,()->tariffs);
                context.register(StationParcelRoutingConfiguration.class);context.refresh();
                var bean=context.getBean(StationParcelRoutingReads.class);
                var result=inTx(()->bean.get(access(),binding()));
                assertEquals("LEGACY_SERVICE",result.serviceCode());
                assertEquals("BOOKED-DATASET-1",result.datasetVersion());
                assertEquals("AREA-B",result.destinationCode());
            }
        }
        var denied=new ArrayList<MockEnvironment>();
        denied.add(new MockEnvironment());
        denied.add(sortingEnvironment()); // Sorting opt-in is absent, not implicitly enabled by Inventory.
        for(var entry:Map.of("shipping.pilot.environment","PRODUCTION",
                "identity.admin-dashboard.environment","TEST","customer.rollout","PRODUCTION",
                "identity.operations.enabled","false","shipping.pilot.station-inventory-enabled","false").entrySet())
            denied.add(sortingEnvironment().withProperty("shipping.pilot.station-sorting-enabled","true")
                .withProperty(entry.getKey(),entry.getValue()));
        for(String profile:List.of("production","prod")){
            var env=sortingEnvironment().withProperty("shipping.pilot.station-sorting-enabled","true");
            env.setActiveProfiles("customer","identity",profile);denied.add(env);
        }
        for(var env:denied){
            var bean=new StationParcelRoutingConfiguration().stationParcelRoutingReads(source,parcels,tariffs,env);
            assertEquals("STATION_PARCEL_ROUTING_UNAVAILABLE",assertThrows(IllegalStateException.class,
                ()->inTx(()->bean.get(access(),binding()))).getMessage());
        }
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event",Integer.class));
    }
    private MockEnvironment sortingEnvironment(){
        var env=new MockEnvironment().withProperty("shipping.pilot.environment","LOCAL")
            .withProperty("identity.admin-dashboard.environment","LOCAL").withProperty("customer.rollout","SANDBOX")
            .withProperty("identity.operations.enabled","true").withProperty("shipping.pilot.station-inventory-enabled","true");
        env.setActiveProfiles("customer","identity");return env;
    }
}
