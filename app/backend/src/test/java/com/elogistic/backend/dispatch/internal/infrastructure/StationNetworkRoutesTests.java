package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationNetworkRoutes;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static com.elogistic.backend.dispatch.api.StationNetworkRoutes.Code.*;
import static org.junit.jupiter.api.Assertions.*;

/** Scoped SQL/owner-port fixtures only; genuine IAM, PostgreSQL and full Sorting remain required. */
class StationNetworkRoutesTests {
    private JdbcDataSource source; private JdbcTemplate jdbc; private TransactionTemplate tx;
    private JdbcStationNetworkRoutes routes;
    private final Instant now=Instant.parse("2026-12-03T05:00:00Z");
    private final UUID origin=UUID.randomUUID(), destination=UUID.randomUUID(), link=UUID.randomUUID();
    private final UUID parcel=UUID.randomUUID(), shipment=UUID.randomUUID();
    @BeforeEach void setup(){
        source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA dispatch");
        jdbc.execute("CREATE TABLE dispatch.carrier_site(id UUID PRIMARY KEY,code VARCHAR,type VARCHAR)");
        jdbc.execute("CREATE TABLE dispatch.carrier_site_version(site_id UUID,version BIGINT,area_code VARCHAR,environment VARCHAR,state VARCHAR,provenance VARCHAR,capabilities VARCHAR ARRAY,effective_from TIMESTAMP,effective_to TIMESTAMP)");
        jdbc.execute("CREATE TABLE dispatch.carrier_site_link(link_id UUID,version BIGINT,from_site_id UUID,to_site_id UUID,dataset_version VARCHAR,service_code VARCHAR,area_code VARCHAR,drop_off_code VARCHAR,effective_from TIMESTAMP,effective_to TIMESTAMP)");
        jdbc.update("INSERT INTO dispatch.carrier_site VALUES(?,'STATION-A','STATION'),(?,'HUB-B','HUB')",origin,destination);
        for(var id:List.of(origin,destination))jdbc.update("INSERT INTO dispatch.carrier_site_version VALUES(?,1,?,'TEST','ACTIVE','SIMULATION',ARRAY['SITE_READ'],?,NULL)",id,id.equals(origin)?"AREA-A":"AREA-B",Timestamp.from(now.minusSeconds(60)));
        jdbc.update("INSERT INTO dispatch.carrier_site_link VALUES(?,1,?,?,'CURRENT-DATASET','ROAD_STANDARD','AREA-A','STATION-A',?,NULL)",link,origin,destination,Timestamp.from(now.minusSeconds(60)));
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        routes=new JdbcStationNetworkRoutes(source,Clock.fixed(now,ZoneOffset.UTC),true,"TEST");
    }
    private StationNetworkRoutes.Candidate candidate(){return new StationNetworkRoutes.Candidate(parcel,shipment,origin,destination,link,1,"CURRENT-DATASET","ROAD_STANDARD","AREA-A","AREA-B","STATION-A");}
    private StationNetworkRoutes.Access access(){return new StationNetworkRoutes.Access(){
        public void requireCurrent(Object physical){assertInstanceOf(ConnectionHolder.class,physical);assertSame(TransactionSynchronizationManager.getResource(source),physical);}
        public void requireHeld(UUID p,UUID s,UUID site){if(!parcel.equals(p)||!shipment.equals(s)||!origin.equals(site))throw new SecurityException("FOREIGN_HELD_BINDING");}
    };}
    private <T>T inTx(Supplier<T> work){return tx.execute(status->work.get());}
    private StationNetworkRoutes.Route read(){return inTx(()->routes.validate(access(),candidate()));}
    private void stale(){assertEquals(ROUTE_STALE,assertThrows(StationNetworkRoutes.Failure.class,this::read).code());}
    @Test void currentExactDirectRouteReturnsOnlyVersionedNetworkFactsWithoutWrites(){
        var before=jdbc.queryForList("SELECT * FROM dispatch.carrier_site_link");var route=read();
        assertEquals(origin,route.originSiteId());assertEquals(destination,route.destinationSiteId());assertEquals("HUB-B",route.destinationCode());
        assertEquals(1,route.linkVersion());assertEquals(1,route.originSiteVersion());assertEquals(1,route.destinationSiteVersion());
        assertEquals("CURRENT-DATASET",route.datasetVersion());assertNull(route.effectiveTo());
        assertEquals(before,jdbc.queryForList("SELECT * FROM dispatch.carrier_site_link"));
        // The new physical Hub area is not the immutable customer origin area.
        jdbc.update("UPDATE dispatch.carrier_site SET type='HUB',code='HUB-A' WHERE id=?",origin);
        jdbc.update("UPDATE dispatch.carrier_site_version SET area_code='AREA-B',capabilities=ARRAY['SITE_READ','LINEHAUL_RECEIVING'] WHERE site_id=?",origin);
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        var booked=new StationNetworkRoutes.BookedLeg(parcel,shipment,origin,"CURRENT-DATASET","ROAD_STANDARD","AREA-A","AREA-B","STATION-A");
        var physical=inTx(()->routes.next(access(),booked));assertEquals("AREA-B",physical.originAreaCode());assertEquals("AREA-B",physical.destinationAreaCode());
        assertEquals(origin,physical.originSiteId());assertEquals(link,physical.linkId());
        assertEquals(ROUTE_UNAVAILABLE,assertThrows(StationNetworkRoutes.Failure.class,()->inTx(()->routes.next(access(),
            new StationNetworkRoutes.BookedLeg(parcel,shipment,origin,"OTHER-DATASET","ROAD_STANDARD","AREA-A","AREA-B","STATION-A")))).code());
        assertEquals(ROUTE_UNAVAILABLE,assertThrows(StationNetworkRoutes.Failure.class,()->inTx(()->routes.next(access(),
            new StationNetworkRoutes.BookedLeg(parcel,shipment,origin,"CURRENT-DATASET","ROAD_STANDARD","AREA-B","AREA-B","STATION-A")))).code());
        jdbc.update("INSERT INTO dispatch.carrier_site_link SELECT ?,version,from_site_id,to_site_id,dataset_version,service_code,area_code,drop_off_code,effective_from,effective_to FROM dispatch.carrier_site_link",UUID.randomUUID());
        assertEquals(ROUTE_UNAVAILABLE,assertThrows(StationNetworkRoutes.Failure.class,()->inTx(()->routes.next(access(),booked))).code());
    }
    @Test void newerFutureVersionDoesNotShadowCurrentButEffectiveOrExpiredSuccessorDoes(){
        jdbc.update("INSERT INTO dispatch.carrier_site_link SELECT link_id,2,from_site_id,to_site_id,dataset_version,service_code,area_code,drop_off_code,?,NULL FROM dispatch.carrier_site_link",Timestamp.from(now.plusSeconds(1)));
        assertEquals(1,read().linkVersion());
        jdbc.update("UPDATE dispatch.carrier_site_link SET effective_from=? WHERE version=2",Timestamp.from(now));stale();
        jdbc.update("UPDATE dispatch.carrier_site_link SET effective_from=?,effective_to=? WHERE version=2",Timestamp.from(now.minusSeconds(2)),Timestamp.from(now));stale();
        // An expired latest revision never resurrects the original version.
        jdbc.update("DELETE FROM dispatch.carrier_site_link WHERE version=2");
        jdbc.update("INSERT INTO dispatch.carrier_site_version SELECT site_id,2,area_code,environment,state,provenance,capabilities,?,NULL FROM dispatch.carrier_site_version WHERE site_id=?",Timestamp.from(now),destination);
        assertEquals(2,read().destinationSiteVersion());
        jdbc.update("UPDATE dispatch.carrier_site_version SET state='INACTIVE' WHERE site_id=? AND version=2",destination);stale();
    }
    @Test void foreignRouteServiceDatasetDestinationAndDropOffFailClosed(){
        for(String column:List.of("service_code","dataset_version","area_code","drop_off_code")){
            String original=jdbc.queryForObject("SELECT "+column+" FROM dispatch.carrier_site_link",String.class);
            jdbc.update("UPDATE dispatch.carrier_site_link SET "+column+"='FOREIGN'");stale();
            jdbc.update("UPDATE dispatch.carrier_site_link SET "+column+"=?",original);
        }
        jdbc.update("UPDATE dispatch.carrier_site_link SET to_site_id=?",UUID.randomUUID());stale();
        // No fallback to another link or inferred multi-hop path.
    }
    @Test void currentEnvironmentCapabilitiesAndExactExpiryAreRequiredOnBothSites(){
        for(UUID site:List.of(origin,destination)){
            jdbc.update("UPDATE dispatch.carrier_site_version SET environment='LOCAL' WHERE site_id=?",site);stale();
            jdbc.update("UPDATE dispatch.carrier_site_version SET environment='TEST',capabilities=ARRAY[] WHERE site_id=?",site);stale();
            jdbc.update("UPDATE dispatch.carrier_site_version SET capabilities=ARRAY['SITE_READ'],effective_to=? WHERE site_id=?",Timestamp.from(now),site);stale();
            jdbc.update("UPDATE dispatch.carrier_site_version SET effective_to=NULL WHERE site_id=?",site);
        }
        jdbc.update("UPDATE dispatch.carrier_site_link SET effective_to=?",Timestamp.from(now));stale();
    }
    @Test void realPhysicalResourceAndCurrentHeldAccessAreRecheckedAroundRead(){
        assertEquals(ROUTE_UNAVAILABLE,assertThrows(StationNetworkRoutes.Failure.class,()->routes.validate(access(),candidate())).code());
        assertEquals(ROUTE_UNAVAILABLE,assertThrows(StationNetworkRoutes.Failure.class,()->inTx(()->new JdbcStationNetworkRoutes(source,Clock.systemUTC(),true,"PRODUCTION").validate(access(),candidate()))).code());
        int[] checks={0};var denied=new StationNetworkRoutes.Access(){
            public void requireCurrent(Object p){access().requireCurrent(p);if(++checks[0]>1)throw new SecurityException("REVOKED");}
            public void requireHeld(UUID p,UUID s,UUID site){access().requireHeld(p,s,site);}
        };
        assertThrows(SecurityException.class,()->inTx(()->routes.validate(denied,candidate())));assertEquals(2,checks[0]);
        var released=new StationNetworkRoutes.Access(){int checks;public void requireCurrent(Object p){access().requireCurrent(p);}
            public void requireHeld(UUID p,UUID s,UUID site){access().requireHeld(p,s,site);if(++checks>1)throw new SecurityException("RELEASED");}};
        assertThrows(SecurityException.class,()->inTx(()->routes.validate(released,candidate())));
    }
    @Test void candidateCannotReadAnotherHeldOriginOrAcceptMalformedVersion(){
        var c=candidate();
        var foreign=new StationNetworkRoutes.Candidate(parcel,shipment,UUID.randomUUID(),destination,link,1,c.datasetVersion(),c.serviceCode(),c.originAreaCode(),c.destinationAreaCode(),c.dropOffCode());
        assertThrows(SecurityException.class,()->inTx(()->routes.validate(access(),foreign)));
        var invalid=new StationNetworkRoutes.Candidate(parcel,shipment,origin,destination,link,0,c.datasetVersion(),c.serviceCode(),c.originAreaCode(),c.destinationAreaCode(),c.dropOffCode());
        assertEquals(VALIDATION_FAILED,assertThrows(StationNetworkRoutes.Failure.class,()->inTx(()->routes.validate(access(),invalid))).code());
    }
}
