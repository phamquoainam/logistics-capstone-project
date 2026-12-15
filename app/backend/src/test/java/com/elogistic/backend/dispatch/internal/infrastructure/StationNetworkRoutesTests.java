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

    private final UUID finalSite=UUID.randomUUID(),alternate=UUID.randomUUID(),onward=UUID.randomUUID();
    private final UUID alternateDirect=UUID.randomUUID(),alternateOnward=UUID.randomUUID();
    private final Set<UUID> rerouteSites=new HashSet<>();
    private StationNetworkRoutes.RerouteParcel rerouteParcel(){return new StationNetworkRoutes.RerouteParcel(parcel,shipment,
        "CURRENT-DATASET","ROAD_STANDARD","AREA-A","AREA-B","STATION-A");}
    private void rerouteSite(UUID site,String code,String type,String area){
        jdbc.update("INSERT INTO dispatch.carrier_site VALUES(?,?,?)",site,code,type);
        jdbc.update("INSERT INTO dispatch.carrier_site_version VALUES(?,1,?,'TEST','ACTIVE','SIMULATION',ARRAY['SITE_READ','LINEHAUL_RECEIVING'],?,NULL)",site,area,Timestamp.from(now.minusSeconds(60)));
        rerouteSites.add(site);
    }
    private void rerouteLink(UUID id,UUID from,UUID to){
        jdbc.update("INSERT INTO dispatch.carrier_site_link VALUES(?,1,?,?,'CURRENT-DATASET','ROAD_STANDARD','AREA-A','STATION-A',?,NULL)",id,from,to,Timestamp.from(now.minusSeconds(60)));
    }
    private JdbcStationNetworkRoutes rerouteSetup(){
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        rerouteSites.addAll(List.of(origin,destination));
        jdbc.update("UPDATE dispatch.carrier_site_version SET capabilities=ARRAY['SITE_READ','LINEHAUL_RECEIVING']");
        rerouteSite(finalSite,"FINAL-C","STATION","AREA-B");rerouteSite(alternate,"ALT-HUB","HUB","AREA-X");
        rerouteLink(onward,destination,finalSite);rerouteLink(alternateDirect,origin,alternate);rerouteLink(alternateOnward,alternate,finalSite);
        return new JdbcStationNetworkRoutes(source,Clock.fixed(now,ZoneOffset.UTC),false,"TEST",true);
    }
    private StationNetworkRoutes.RerouteAccess rerouteAccess(){return new StationNetworkRoutes.RerouteAccess(){
        public void requireCurrent(Object actual){assertSame(TransactionSynchronizationManager.getResource(source),actual);assertInstanceOf(ConnectionHolder.class,actual);}
        public void requireParcel(UUID p,UUID s){if(!parcel.equals(p)||!shipment.equals(s))throw new SecurityException("FOREIGN_TRIP_BINDING");}
        public void requireSite(UUID site){if(!rerouteSites.contains(site))throw new SecurityException("EXACT_SITE_AUTHORITY_REQUIRED");}
    };}
    private List<StationNetworkRoutes.LinkReference> alternateRefs(){return List.of(
        new StationNetworkRoutes.LinkReference(alternateDirect,1,origin,1,alternate,1),
        new StationNetworkRoutes.LinkReference(alternateOnward,1,alternate,1,finalSite,1));}
    private StationNetworkRoutes.ReroutePath original(JdbcStationNetworkRoutes network){
        return inTx(()->network.originalContinuation(rerouteAccess(),rerouteParcel(),origin,destination,Set.of(origin),4));
    }
    private StationNetworkRoutes.ReroutePath alternate(JdbcStationNetworkRoutes network){
        return inTx(()->network.alternateContinuation(rerouteAccess(),rerouteParcel(),origin,finalSite,alternateRefs(),Set.of(origin),4));
    }
    @Test void rerouteOriginalUniqueFinalAndExactAlternativeRetainVersionsWithoutWrites(){
        var network=rerouteSetup();var before=jdbc.queryForList("SELECT * FROM dispatch.carrier_site_link ORDER BY link_id");
        var planned=original(network);assertEquals(finalSite,planned.finalSiteId());assertEquals(1,planned.finalSiteVersion());
        assertEquals(List.of(onward),planned.hops().stream().map(StationNetworkRoutes.Route::linkId).toList());
        assertEquals("AREA-B",planned.hops().getFirst().originAreaCode());
        var alternate=alternate(network);assertEquals(finalSite,alternate.finalSiteId());assertEquals(2,alternate.hops().size());
        assertEquals("AREA-X",alternate.hops().getFirst().destinationAreaCode());
        assertThrows(UnsupportedOperationException.class,()->planned.hops().clear());
        assertEquals(before,jdbc.queryForList("SELECT * FROM dispatch.carrier_site_link ORDER BY link_id"));
        assertEquals(1,inTx(()->routes.validate(access(),candidate())).linkVersion());
    }
    @Test void rerouteConvergingPathsAreAllowedButDistinctOriginalFinalsAreUnavailable(){
        var network=rerouteSetup();UUID secondHub=UUID.randomUUID();rerouteSite(secondHub,"NEXT-HUB","HUB","AREA-Y");
        rerouteLink(UUID.randomUUID(),destination,secondHub);rerouteLink(UUID.randomUUID(),secondHub,finalSite);
        assertEquals(finalSite,original(network).finalSiteId());
        UUID secondFinal=UUID.randomUUID();rerouteSite(secondFinal,"FINAL-D","STATION","AREA-B");rerouteLink(UUID.randomUUID(),secondHub,secondFinal);
        assertEquals(ROUTE_UNAVAILABLE,assertThrows(StationNetworkRoutes.Failure.class,()->original(network)).code());
        // A later explicit alternative still uses a frozen owning Final, never recomputes it from ambiguity.
        assertEquals(finalSite,alternate(network).finalSiteId());
    }
    @Test void rerouteZeroHopOriginalFinalRetainsItsActualCurrentSiteVersion(){
        var network=rerouteSetup();
        jdbc.update("INSERT INTO dispatch.carrier_site_version SELECT site_id,2,area_code,environment,state,provenance,capabilities,?,NULL FROM dispatch.carrier_site_version WHERE site_id=?",Timestamp.from(now),finalSite);
        var result=inTx(()->network.originalContinuation(rerouteAccess(),rerouteParcel(),origin,finalSite,Set.of(origin),0));
        assertEquals(2,result.finalSiteVersion());assertTrue(result.hops().isEmpty());
        assertEquals(ROUTE_UNAVAILABLE,assertThrows(StationNetworkRoutes.Failure.class,
            ()->inTx(()->network.originalContinuation(rerouteAccess(),rerouteParcel(),origin,destination,Set.of(origin),0))).code());
    }
    @Test void rerouteLoopsVisitedDisconnectedAndOverBoundSelectionsCannotReachApproval(){
        var network=rerouteSetup();var refs=alternateRefs();
        var invalid=new ArrayList<List<StationNetworkRoutes.LinkReference>>();
        invalid.add(List.of());invalid.add(Arrays.asList((StationNetworkRoutes.LinkReference)null));
        invalid.add(List.of(refs.getLast(),refs.getFirst()));invalid.add(Collections.nCopies(6,refs.getFirst()));
        invalid.add(List.of(new StationNetworkRoutes.LinkReference(alternateDirect,0,origin,1,alternate,1)));
        invalid.add(List.of(refs.getFirst(),new StationNetworkRoutes.LinkReference(UUID.randomUUID(),1,alternate,1,origin,1)));
        for(var selection:invalid)assertEquals(VALIDATION_FAILED,assertThrows(StationNetworkRoutes.Failure.class,
            ()->inTx(()->network.alternateContinuation(rerouteAccess(),rerouteParcel(),origin,finalSite,selection,Set.of(origin),4))).code());
        assertEquals(VALIDATION_FAILED,assertThrows(StationNetworkRoutes.Failure.class,
            ()->inTx(()->network.alternateContinuation(rerouteAccess(),rerouteParcel(),origin,finalSite,refs,Set.of(origin,alternate),4))).code());
        jdbc.update("DELETE FROM dispatch.carrier_site_link WHERE link_id=?",onward);
        rerouteLink(UUID.randomUUID(),destination,origin);
        assertEquals(ROUTE_UNAVAILABLE,assertThrows(StationNetworkRoutes.Failure.class,()->original(network)).code());
    }
    @Test void rerouteWrongBookedFactsExpiredOrSupersededRegistryCannotReturnClear(){
        var network=rerouteSetup();var p=rerouteParcel();
        var wrong=new StationNetworkRoutes.RerouteParcel(parcel,shipment,"FOREIGN",p.serviceCode(),p.bookedOriginAreaCode(),p.bookedDestinationAreaCode(),p.bookedDropOffCode());
        assertEquals(ROUTE_UNAVAILABLE,assertThrows(StationNetworkRoutes.Failure.class,
            ()->inTx(()->network.originalContinuation(rerouteAccess(),wrong,origin,destination,Set.of(origin),4))).code());
        jdbc.update("UPDATE dispatch.carrier_site_link SET effective_to=? WHERE link_id=?",Timestamp.from(now),onward);
        assertThrows(StationNetworkRoutes.Failure.class,()->original(network));
        jdbc.update("UPDATE dispatch.carrier_site_link SET effective_to=NULL WHERE link_id=?",onward);
        jdbc.update("INSERT INTO dispatch.carrier_site_link SELECT link_id,2,from_site_id,to_site_id,dataset_version,service_code,area_code,drop_off_code,?,NULL FROM dispatch.carrier_site_link WHERE link_id=?",Timestamp.from(now.plusSeconds(1)),alternateDirect);
        assertEquals(2,alternate(network).hops().size());
        jdbc.update("UPDATE dispatch.carrier_site_link SET effective_from=? WHERE link_id=? AND version=2",Timestamp.from(now),alternateDirect);
        assertEquals(ROUTE_STALE,assertThrows(StationNetworkRoutes.Failure.class,()->alternate(network)).code());
        jdbc.update("UPDATE dispatch.carrier_site_version SET capabilities=ARRAY['SITE_READ'] WHERE site_id=?",finalSite);
        assertEquals(ROUTE_UNAVAILABLE,assertThrows(StationNetworkRoutes.Failure.class,()->original(network)).code());
    }
    @Test void rerouteActualWritableReadCommittedAndLiveParcelAndSiteProofAreRequired(){
        var network=rerouteSetup();
        assertEquals(ROUTE_UNAVAILABLE,assertThrows(StationNetworkRoutes.Failure.class,
            ()->network.originalContinuation(rerouteAccess(),rerouteParcel(),origin,destination,Set.of(origin),4)).code());
        tx.setReadOnly(true);assertThrows(StationNetworkRoutes.Failure.class,()->original(network));tx.setReadOnly(false);
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(StationNetworkRoutes.Failure.class,()->original(network));tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        var p=rerouteParcel();var foreign=new StationNetworkRoutes.RerouteParcel(parcel,UUID.randomUUID(),p.datasetVersion(),p.serviceCode(),p.bookedOriginAreaCode(),p.bookedDestinationAreaCode(),p.bookedDropOffCode());
        assertThrows(SecurityException.class,()->inTx(()->network.originalContinuation(rerouteAccess(),foreign,origin,destination,Set.of(origin),4)));
        rerouteSites.remove(alternate);assertThrows(SecurityException.class,()->alternate(network));
    }
    @Test void rerouteRevocationIsolationAndDatabaseFailureNeverBecomeEmptyPath(){
        var network=rerouteSetup();var base=rerouteAccess();
        var revoked=new StationNetworkRoutes.RerouteAccess(){int checks;
            public void requireCurrent(Object actual){base.requireCurrent(actual);if(++checks>=6)throw new SecurityException("REVOKED_AFTER_READ");}
            public void requireParcel(UUID p,UUID s){base.requireParcel(p,s);}
            public void requireSite(UUID site){base.requireSite(site);}
        };
        assertThrows(SecurityException.class,()->inTx(()->network.originalContinuation(revoked,rerouteParcel(),origin,destination,Set.of(origin),4)));
        var changed=new StationNetworkRoutes.RerouteAccess(){
            public void requireCurrent(Object actual){base.requireCurrent(actual);TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(java.sql.Connection.TRANSACTION_REPEATABLE_READ);}
            public void requireParcel(UUID p,UUID s){base.requireParcel(p,s);}
            public void requireSite(UUID site){base.requireSite(site);}
        };
        assertEquals(ROUTE_UNAVAILABLE,assertThrows(StationNetworkRoutes.Failure.class,
            ()->inTx(()->network.originalContinuation(changed,rerouteParcel(),origin,destination,Set.of(origin),4))).code());
        jdbc.execute("DROP TABLE dispatch.carrier_site_link");
        var failure=assertThrows(StationNetworkRoutes.Failure.class,()->original(network));
        assertEquals(ROUTE_UNAVAILABLE,failure.code());assertNull(failure.getCause());
    }
    @Test void rerouteLegacyDefaultAndForeignEnvironmentCannotOpenAConnection(){
        var unavailable=org.mockito.Mockito.mock(javax.sql.DataSource.class);
        for(var network:List.of(new JdbcStationNetworkRoutes(unavailable,Clock.systemUTC(),true,"TEST"),
            new JdbcStationNetworkRoutes(unavailable,Clock.systemUTC(),false,"TEST",false),
            new JdbcStationNetworkRoutes(unavailable,Clock.systemUTC(),true,"PRODUCTION",true),
            new JdbcStationNetworkRoutes(unavailable,Clock.systemUTC(),true,null,true))){
            assertThrows(StationNetworkRoutes.Failure.class,()->network.originalContinuation(null,rerouteParcel(),origin,destination,Set.of(origin),4));
            assertThrows(StationNetworkRoutes.Failure.class,()->network.alternateContinuation(null,rerouteParcel(),origin,finalSite,alternateRefs(),Set.of(origin),4));
        }
        org.mockito.Mockito.verifyNoInteractions(unavailable);
    }

}
