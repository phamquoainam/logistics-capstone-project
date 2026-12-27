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
    @Test void pickupNeedsItsOwnStationEventWithoutChangingBookedDropOffOrReroute(){
        insert("BUSINESS");
        jdbc.execute("ALTER TABLE orders.pilot_tracking_event ADD (source_acceptance_id UUID,pickup_receiving_event_id UUID,station_code VARCHAR,environment VARCHAR,provenance VARCHAR)");
        var quoteView=snapshot();
        quoteView.put("pickupSelection",Map.of("environment","TEST","areaCode","AREA-A","serviceCode","LEGACY_SERVICE"));
        var raw=json.writeValueAsString(quoteView).replace("\"dropOffCode\":\"STATION-A\"","\"dropOffCode\":null");
        jdbc.update("UPDATE orders.pilot_shipment SET quote_snapshot=?",raw);
        assertThrows(IllegalStateException.class,()->inTx(()->facts.get(access(),binding())));
        jdbc.update("UPDATE orders.pilot_tracking_event SET pickup_receiving_event_id=id,station_code='STATION-A',environment='TEST',provenance='SIMULATION'");
        assertEquals("STATION-A",inTx(()->facts.get(access(),binding())).dropOffCode());
        assertEquals(raw,jdbc.queryForObject("SELECT quote_snapshot FROM orders.pilot_shipment",String.class));
        assertThrows(IllegalStateException.class,()->JdbcStationParcelRoutingReads.snapshot(quote,raw));
        jdbc.update("UPDATE orders.pilot_tracking_event SET pickup_receiving_event_id=?",UUID.randomUUID());
        assertThrows(IllegalStateException.class,()->inTx(()->facts.get(access(),binding())));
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
    // These are explicitly scoped owning-port fixtures, not a genuine issued
    // Reroute/Network/IAM workflow or shared-target acceptance.
    private StationParcelRoutingReads.TripAccess tripAccess(Set<StationParcelReads.Binding> allowed) {
        return new StationParcelRoutingReads.TripAccess() {
            public void requireCurrent(Object physical) { access().requireCurrent(physical); }
            public void requireTripBinding(StationParcelReads.Binding binding) {
                if (!allowed.contains(binding)) throw new SecurityException("FOREIGN_TRIP_BINDING");
            }
        };
    }
    private <T> T tripTx(Supplier<T> work) {
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.setIsolationLevel(java.sql.Connection.TRANSACTION_READ_COMMITTED);
        return transaction.execute(status -> work.get());
    }
    private JdbcStationParcelRoutingReads tripReader(HistoricalTariffServices service) {
        return new JdbcStationParcelRoutingReads(source, parcels, service, false, true);
    }
    @Test void tripRoutingIsImmutableOrderedPrivateAndSeparateFromHistoricalIntake() {
        insert("PERSONAL");var other = new StationParcelReads.Binding(UUID.randomUUID(), UUID.randomUUID());
        jdbc.update("INSERT INTO orders.pilot_shipment VALUES(?,?,'CONFIRMED',?,?)", other.shipmentId(), "BUSINESS", quote, json.writeValueAsString(snapshot()));
        jdbc.update("INSERT INTO orders.pilot_parcel VALUES(?,?)", other.parcelId(), other.shipmentId());
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var reader = tripReader((a,v) -> { calls.incrementAndGet(); return tariffs.get(a,v); });
        var refs = List.of(other, binding());var result = tripTx(() -> reader.bookedForTrip(tripAccess(Set.copyOf(refs)), refs));
        assertEquals(refs, result.stream().map(r -> new StationParcelReads.Binding(r.parcelId(),r.shipmentId())).toList());
        assertEquals(1, calls.get(), "Resolve each exact immutable tariff once per batch");
        for (var row : result) {
            assertEquals("LEGACY_SERVICE", row.serviceCode());assertEquals("AREA-B", row.destinationCode());
            assertEquals("STATION-A", row.dropOffCode());assertEquals("BOOKED-DATASET-1", row.datasetVersion());
            assertEquals(Set.of("parcelId","shipmentId","serviceCode","datasetVersion","originCode","destinationCode","classification","dropOffCode"), json.readTree(json.writeValueAsString(row)).propertyNames());
        }
        assertThrows(UnsupportedOperationException.class, () -> result.clear());
        // No use of Inventory's S1 event/current-held predicate for this distinct
        // immutable read; actual Trip/custody admission belongs to the issuer.
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event", Integer.class));
        assertThrows(IllegalStateException.class, () -> tripTx(() -> reader.get(access(), binding())));
    }
    @Test void tripRoutingRequiresExactActiveReadCommittedResource() throws Exception {
        insert("PERSONAL");var reader=tripReader(tariffs);var proof=tripAccess(Set.of(binding()));var refs=List.of(binding());
        assertThrows(IllegalStateException.class, () -> reader.bookedForTrip(proof,refs));
        var wrong=new TransactionTemplate(new DataSourceTransactionManager(source));wrong.setIsolationLevel(java.sql.Connection.TRANSACTION_SERIALIZABLE);
        assertThrows(IllegalStateException.class, () -> wrong.execute(s -> reader.bookedForTrip(proof,refs)));
        wrong.setIsolationLevel(java.sql.Connection.TRANSACTION_READ_COMMITTED);wrong.setReadOnly(true);
        assertThrows(IllegalStateException.class, () -> wrong.execute(s -> reader.bookedForTrip(proof,refs)));
        tripTx(() -> {
            try(var pool=java.util.concurrent.Executors.newSingleThreadExecutor()) {
                var failure=assertThrows(java.util.concurrent.ExecutionException.class, () -> pool.submit(() -> reader.bookedForTrip(proof,refs)).get(5,java.util.concurrent.TimeUnit.SECONDS));
                assertInstanceOf(IllegalStateException.class,failure.getCause());
            }
            var resource=TransactionSynchronizationManager.unbindResource(source);
            try { assertThrows(IllegalStateException.class, () -> reader.bookedForTrip(proof,refs)); }
            finally { TransactionSynchronizationManager.bindResource(source,resource); }
            return null;
        });
    }
    @Test void tripRoutingRejectsWholeBatchForInvalidMissingAndForeignBindings() {
        insert("PERSONAL");var reader=tripReader(tariffs);var proof=tripAccess(Set.of(binding()));
        assertThrows(IllegalArgumentException.class, () -> tripTx(() -> reader.bookedForTrip(proof,null)));
        assertThrows(IllegalArgumentException.class, () -> tripTx(() -> reader.bookedForTrip(proof,List.of())));
        assertThrows(IllegalArgumentException.class, () -> tripTx(() -> reader.bookedForTrip(proof,List.of(binding(),binding()))));
        assertThrows(IllegalArgumentException.class, () -> tripTx(() -> reader.bookedForTrip(proof,Arrays.asList((StationParcelReads.Binding)null))));
        assertThrows(IllegalArgumentException.class, () -> tripTx(() -> reader.bookedForTrip(proof,List.of(new StationParcelReads.Binding(new UUID(0,0),shipment)))));
        var many=new ArrayList<StationParcelReads.Binding>();for(int i=0;i<101;i++)many.add(new StationParcelReads.Binding(UUID.randomUUID(),shipment));
        assertThrows(IllegalArgumentException.class, () -> tripTx(() -> reader.bookedForTrip(proof,many)));
        var foreign=new StationParcelReads.Binding(parcel,UUID.randomUUID());
        assertThrows(SecurityException.class, () -> tripTx(() -> reader.bookedForTrip(proof,List.of(foreign))));
        assertThrows(IllegalStateException.class, () -> tripTx(() -> reader.bookedForTrip(tripAccess(Set.of(foreign)),List.of(foreign))));
        var missing=new StationParcelReads.Binding(UUID.randomUUID(),shipment);var refs=List.of(binding(),missing);
        assertThrows(IllegalStateException.class, () -> tripTx(() -> reader.bookedForTrip(tripAccess(Set.copyOf(refs)),refs)));
    }
    @Test void tripRoutingRechecksRevocationAndEveryBindingAfterPricing() {
        insert("BUSINESS");boolean[] revoked={false};var delegate=tripAccess(Set.of(binding()));
        var proof=new StationParcelRoutingReads.TripAccess(){
            public void requireCurrent(Object p){delegate.requireCurrent(p);if(revoked[0])throw new SecurityException("REVOKED");}
            public void requireTripBinding(StationParcelReads.Binding b){delegate.requireTripBinding(b);}
        };
        var reader=tripReader((a,v)->{var s=tariffs.get(a,v);revoked[0]=true;return s;});
        assertThrows(SecurityException.class, () -> tripTx(() -> reader.bookedForTrip(proof,List.of(binding()))));
        revoked[0]=false;
        var bindingProof=new StationParcelRoutingReads.TripAccess(){
            public void requireCurrent(Object p){delegate.requireCurrent(p);}
            public void requireTripBinding(StationParcelReads.Binding b){delegate.requireTripBinding(b);if(revoked[0])throw new SecurityException("CAUSAL_HOLDER_CHANGED");}
        };
        assertThrows(SecurityException.class, () -> tripTx(() -> reader.bookedForTrip(bindingProof,List.of(binding()))));
    }
    @Test void tripRoutingRejectsChangedImmutableSnapshotOrTariff() {
        insert("PERSONAL");var proof=tripAccess(Set.of(binding()));var refs=List.of(binding());String original=json.writeValueAsString(snapshot());
        var changing=tripReader((a,v)->{var s=tariffs.get(a,v);jdbc.update("UPDATE orders.pilot_shipment SET quote_snapshot=?",original.replace("AREA-B","OTHER-AREA"));return s;});
        assertThrows(IllegalStateException.class, () -> tripTx(() -> changing.bookedForTrip(proof,refs)));
        assertEquals("AREA-B",tripTx(() -> tripReader(tariffs).bookedForTrip(proof,refs)).getFirst().destinationCode(),"Source-changing fixture transaction rolls back");
        for(HistoricalTariffServices service:List.<HistoricalTariffServices>of((a,v)->null,(a,v)->new HistoricalTariffServices.Service("WRONG","WRONG"),(a,v)->{throw new IllegalStateException("UNAVAILABLE");}))
            assertThrows(IllegalStateException.class, () -> tripTx(() -> tripReader(service).bookedForTrip(proof,refs)));
    }
    @Test void tripRoutingRejectsMalformedSnapshotWithoutPhysicalEffects() {
        insert("PERSONAL");var proof=tripAccess(Set.of(binding()));var reader=tripReader(tariffs);String valid=json.writeValueAsString(snapshot());
        for(String raw:List.of("{",valid+" {}",valid.replace("\"INTER\"","\"IN_TRANSIT\""),valid.replace("\"dropOffCode\":\"STATION-A\"","\"dropOffCode\":\"\""),valid.replace("\"tariffVersion\":","\"tariffVersion\":\"DUPLICATE\",\"tariffVersion\":"))) {
            jdbc.update("UPDATE orders.pilot_shipment SET quote_snapshot=?",raw);
            assertThrows(IllegalStateException.class, () -> tripTx(() -> reader.bookedForTrip(proof,List.of(binding()))));
        }
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel_event",Integer.class));
    }
    @Test void tripRoutingDefaultAndIndependentBeanGatesStayFailClosed() {
        insert("PERSONAL");var proof=tripAccess(Set.of(binding()));var refs=List.of(binding());
        StationParcelRoutingReads legacy=(a,b)->facts.get(a,b);
        assertThrows(IllegalStateException.class, () -> tripTx(() -> legacy.bookedForTrip(proof,refs)));
        assertThrows(IllegalStateException.class, () -> tripTx(() -> facts.bookedForTrip(proof,refs)));
        var admitted=sortingEnvironment().withProperty("shipping.pilot.linehaul-reroute-enabled","true");
        var bean=new StationParcelRoutingConfiguration().stationParcelRoutingReads(source,parcels,tariffs,admitted);
        assertEquals("AREA-B",tripTx(() -> bean.bookedForTrip(proof,refs)).getFirst().destinationCode());
        assertThrows(IllegalStateException.class, () -> tripTx(() -> bean.get(access(),binding())),"Reroute opt-in does not enable Inventory/Sorting");
        var denied=new ArrayList<MockEnvironment>();denied.add(sortingEnvironment());
        for(var e:Map.of("shipping.pilot.environment","PRODUCTION","identity.admin-dashboard.environment","TEST","customer.rollout","PRODUCTION","identity.operations.enabled","false").entrySet())
            denied.add(sortingEnvironment().withProperty("shipping.pilot.linehaul-reroute-enabled","true").withProperty(e.getKey(),e.getValue()));
        for(String profile:List.of("production","prod")){var env=sortingEnvironment().withProperty("shipping.pilot.linehaul-reroute-enabled","true");env.setActiveProfiles("customer","identity",profile);denied.add(env);}
        for(var env:denied){var off=new StationParcelRoutingConfiguration().stationParcelRoutingReads(source,parcels,tariffs,env);assertThrows(IllegalStateException.class, () -> tripTx(() -> off.bookedForTrip(proof,refs)));}
    }
    private MockEnvironment sortingEnvironment(){
        var env=new MockEnvironment().withProperty("shipping.pilot.environment","LOCAL")
            .withProperty("identity.admin-dashboard.environment","LOCAL").withProperty("customer.rollout","SANDBOX")
            .withProperty("identity.operations.enabled","true").withProperty("shipping.pilot.station-inventory-enabled","true");
        env.setActiveProfiles("customer","identity");return env;
    }
}
