package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.elogistic.backend.dispatch.api.LinehaulReroutes.Code.*;

/** Synthetic adapter boundaries only: these rows/mocked access are never genuine Trip authority. */
class LinehaulReroutesTests {
    private final DataSource source=mock(DataSource.class);
    private final LinehaulReroutes.OpsAccess access=mock(LinehaulReroutes.OpsAccess.class);
    private static UUID id(int n){return UUID.fromString("00000000-0000-4000-8000-"+String.format("%012d",n));}
    private static final Instant TIME=Instant.parse("2026-12-09T00:00:00Z");
    private JdbcLinehaulReroutes reader(){return new JdbcLinehaulReroutes(source,true,"TEST");}
    private static void denied(LinehaulReroutes.Code code,org.junit.jupiter.api.function.Executable action){
        assertEquals(code,assertThrows(LinehaulReroutes.Failure.class,action).code());
    }
    @AfterEach void release(){
        if(TransactionSynchronizationManager.hasResource(source))TransactionSynchronizationManager.unbindResource(source);
        TransactionSynchronizationManager.clear();
    }
    private Connection bound()throws Exception{
        var c=mock(Connection.class);when(c.getAutoCommit()).thenReturn(false);when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(c));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        TransactionSynchronizationManager.initSynchronization();
        when(access.accountId()).thenReturn(id(1));when(access.sessionId()).thenReturn(id(2));
        when(access.securityVersion()).thenReturn(1L);when(access.requestId()).thenReturn(id(3));return c;
    }
    private static LinehaulReroutes.Context valid(){
        var route=new StationNetworkRoutes.Route(id(10),1,id(11),"HUB-01",2,id(12),3,"NETWORK-1","ROAD","AREA-A","AREA-B",TIME.minusSeconds(60),TIME.plusSeconds(7200));
        var trip=new LinehaulPlanning.Trip(id(20),"TRIP-01",1,"ASSIGNED",id(21),2,new LinehaulPlanning.Seal(id(22),2,TIME),route,
            new LinehaulPlanning.Assignment(id(23),1,id(24),"Synthetic Driver"),List.of(new LinehaulPlanning.Item(id(30),id(31),"TEST-BARCODE")),TIME,TIME,"LOCAL_TEST");
        var effective=new LinehaulEffectiveRoute("LINEHAUL_EFFECTIVE_ROUTE_2",trip.id(),trip.version(),id(23),1,id(21),2,id(22),
            LinehaulEffectiveRoute.RouteKind.ORIGINAL,0,null,id(11),route,LinehaulEffectiveRoute.ContinuationStatus.NOT_CAPTURED,List.of());
        return new LinehaulReroutes.Context("LINEHAUL_REROUTE_CONTEXT_1",trip,effective,
            new LinehaulReroutes.Policy(1,"NETWORK_REROUTE_LOCAL_V1",4,200,TIME.plusSeconds(3600)),
            new LinehaulReroutes.Basis(id(40),1,id(23),1,"DELAY",TIME,null),
            List.of(new LinehaulReroutes.Cargo(id(30),id(31),1,LinehaulReroutes.HolderKind.SITE,"ST-01",null,null)),
            "a".repeat(64),List.of(id(10)),List.of());
    }
    private static String json(){return JsonMapper.builder().build().writeValueAsString(valid());}
    private PreparedStatement rows(Connection c,AtomicReference<String> raw)throws Exception{
        var metadata=mock(DatabaseMetaData.class);when(c.getMetaData()).thenReturn(metadata);
        when(metadata.getDatabaseProductName()).thenReturn("PostgreSQL");when(metadata.getDriverName()).thenReturn("PostgreSQL JDBC Driver");
        var statement=mock(PreparedStatement.class);when(c.prepareStatement(anyString())).thenReturn(statement);when(statement.getConnection()).thenReturn(c);
        when(statement.executeQuery()).thenAnswer(invocation->{
            var result=mock(ResultSet.class);var rm=mock(ResultSetMetaData.class);
            when(result.getMetaData()).thenReturn(rm);when(rm.getColumnCount()).thenReturn(1);when(result.next()).thenReturn(true,false);
            when(result.getString(1)).thenAnswer(x->raw.get());return result;
        });return statement;
    }
    @Test void disabledAndForeignEnvironmentNeverQueryOrProject(){
        for(String env:Arrays.asList("LOCAL","TEST","STAGING","PRODUCTION","DISABLED",null)){
            denied(TRANSFER_UNAVAILABLE,()->new JdbcLinehaulReroutes(source,false,env).context(access,id(10),id(20),id(40),v->fail("projection")));
            if(!Set.of("LOCAL","TEST").contains(Objects.toString(env,"")))
                denied(TRANSFER_UNAVAILABLE,()->new JdbcLinehaulReroutes(source,true,env).context(access,id(10),id(20),id(40),v->fail("projection")));
        }verifyNoInteractions(source,access);
    }
    @Test void invalidSelectorsAndUnsupportedPhysicalTransactionsFailBeforeQuery()throws Exception{
        when(access.accountId()).thenReturn(id(1));when(access.sessionId()).thenReturn(id(2));when(access.securityVersion()).thenReturn(1L);when(access.requestId()).thenReturn(id(3));
        for(UUID bad:Arrays.asList(null,new UUID(0,0)))denied(VALIDATION_FAILED,()->reader().context(access,bad,id(20),id(40),v->null));
        denied(TRANSFER_UNAVAILABLE,()->reader().context(access,id(10),id(20),id(40),v->null));
        var c=bound();
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        denied(TRANSFER_UNAVAILABLE,()->reader().context(access,id(10),id(20),id(40),v->null));
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);when(c.isReadOnly()).thenReturn(true);
        denied(TRANSFER_UNAVAILABLE,()->reader().context(access,id(10),id(20),id(40),v->null));
        when(c.isReadOnly()).thenReturn(false);when(c.getAutoCommit()).thenReturn(true);
        denied(TRANSFER_UNAVAILABLE,()->reader().context(access,id(10),id(20),id(40),v->null));
        when(c.getAutoCommit()).thenReturn(false);when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_REPEATABLE_READ);
        denied(TRANSFER_UNAVAILABLE,()->reader().context(access,id(10),id(20),id(40),v->null));
        when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);TransactionSynchronizationManager.clearSynchronization();
        denied(TRANSFER_UNAVAILABLE,()->reader().context(access,id(10),id(20),id(40),v->null));
        verify(c,never()).prepareStatement(anyString());verify(source,never()).getConnection();
    }
    @Test void malformedUnknownIncompleteAndWrongHolderSourcesNeverBecomeUsableContext()throws Exception{
        var c=bound();var raw=new AtomicReference<>(json());rows(c,raw);String good=json();
        var bad=new ArrayList<>(List.of("null",good+" {}",good.replace("LINEHAUL_REROUTE_CONTEXT_1","UNKNOWN"),
            good.replace("\"cargoRevision\":","\"privateField\":true,\"cargoRevision\":"),
            good.replace("\"maxParcels\":200","\"maxParcels\":200,\"maxParcels\":200"),
            good.replace("\"maxParcels\":200","\"maxParcels\":\"200\""),
            good.replace("\"maxParcels\":200","\"maxParcels\":200.5"),
            good.replace("\"maxParcels\":200","\"maxParcels\":null"),
            good.replace("\"maxParcels\":200,",""),good.replace("\"holderKind\":\"SITE\"","\"holderKind\":\"COURIER\""),
            good.replace("\"custodyVersion\":1","\"custodyVersion\":2"),
            good.replace("\"originalDestinationSiteId\":\""+id(11)+"\"","\"originalDestinationSiteId\":\""+id(99)+"\"")));
        for(String body:bad){assertNotEquals(good,body);raw.set(body);denied(TRANSFER_UNAVAILABLE,()->reader().context(access,id(10),id(20),id(40),v->fail("malformed projection")));}
    }
    @Test void closedReadUsesOriginalConnectionAndChecksExactParcelAndEverySite()throws Exception{
        var c=bound();var statement=rows(c,new AtomicReference<>(json()));
        var captured=reader().context(access,id(10),id(20),id(40),v->{
            assertEquals(valid(),v.context());v.requireParcel(id(30),id(31));v.requireSite(id(11));
            denied(RESOURCE_NOT_FOUND,()->v.requireParcel(id(30),id(99)));
            denied(AUTHORITY_REQUIRED,()->v.requireCurrent(new Object()));return v.context();
        });
        assertEquals(1,captured.cargo().size());assertThrows(UnsupportedOperationException.class,()->captured.cargo().clear());
        verify(c,atLeastOnce()).prepareStatement("SELECT CAST(dispatch.linehaul_reroute_read(?,?,?,?,?,?,?::jsonb) AS TEXT)");
        verify(statement,atLeastOnce()).setString(6,"CONTEXT");verify(statement,atLeastOnce()).setString(4,"TEST");
        var inputs=org.mockito.ArgumentCaptor.forClass(String.class);verify(statement,atLeastOnce()).setString(eq(7),inputs.capture());
        assertTrue(inputs.getAllValues().stream().anyMatch(s->s.contains(id(11).toString())));
        verify(source,never()).getConnection();
    }
    @Test void escapedCrossThreadChangedPrincipalAndReplacedResourceCannotRetainAuthority()throws Exception{
        var c=bound();rows(c,new AtomicReference<>(json()));var escaped=new AtomicReference<LinehaulReroutes.TripView>();
        reader().context(access,id(10),id(20),id(40),v->{escaped.set(v);return null;});
        denied(AUTHORITY_REQUIRED,()->escaped.get().context());
        reader().context(access,id(10),id(20),id(40),v->{
            var failure=new AtomicReference<Throwable>();var thread=new Thread(()->{try{v.context();}catch(Throwable x){failure.set(x);}});
            thread.start();try{thread.join();}catch(InterruptedException x){throw new AssertionError(x);}assertInstanceOf(LinehaulReroutes.Failure.class,failure.get());return null;
        });
        denied(AUTHORITY_REQUIRED,()->reader().context(access,id(10),id(20),id(40),v->{when(access.accountId()).thenReturn(id(99));return v.context();}));
        when(access.accountId()).thenReturn(id(1));Object original=TransactionSynchronizationManager.getResource(source);
        denied(TRANSFER_UNAVAILABLE,()->reader().context(access,id(10),id(20),id(40),v->{
            TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(c));return v.context();
        }));TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,original);
        when(c.prepareStatement(anyString())).thenThrow(new SQLException("ERROR: SESSION_INVALID\nprivate native detail","42501"));
        var failure=assertThrows(LinehaulReroutes.Failure.class,()->reader().context(access,id(10),id(20),id(40),v->null));
        assertEquals(SESSION_INVALID,failure.code());assertNull(failure.getCause());assertEquals("SESSION_INVALID",failure.getMessage());
    }
    @Test void privateCommitRechecksNativeSnapshotAfterPublicAccessExpires()throws Exception{
        var c=bound();var raw=new AtomicReference<>(json());rows(c,raw);var expired=new AtomicBoolean();var accessCalls=new AtomicInteger();
        doAnswer(x->{accessCalls.incrementAndGet();if(expired.get())throw new LinehaulReroutes.Failure(AUTHORITY_REQUIRED);return null;}).when(access).requireCurrent(any());
        reader().context(access,id(10),id(20),id(40),v->{v.requireSite(id(11));return v.context();});
        expired.set(true);int calls=accessCalls.get();var guards=TransactionSynchronizationManager.getSynchronizations();assertEquals(1,guards.size());
        guards.forEach(g->g.beforeCommit(false));assertEquals(calls,accessCalls.get());
        raw.set(json().replace("\"custodyVersion\":1","\"custodyVersion\":2"));
        denied(PRECONDITION_STALE,()->guards.forEach(g->g.beforeCommit(false)));assertEquals(calls,accessCalls.get());
    }
}
