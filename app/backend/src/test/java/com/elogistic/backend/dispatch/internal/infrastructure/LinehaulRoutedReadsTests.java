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
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;

/** Synthetic parsing/lifetime tests only; mocks do not constitute native or PG acceptance. */
class LinehaulRoutedReadsTests {
    private final DataSource source=mock(DataSource.class);
    private final LinehaulPlanning.CourierAccess access=mock(LinehaulPlanning.CourierAccess.class);
    private static UUID id(int n){return UUID.fromString("00000000-0000-4000-8000-"+String.format("%012d",n));}
    private static final Instant TIME=Instant.parse("2026-12-09T00:00:00Z");
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private JdbcLinehaulPlanning reader(){return new JdbcLinehaulPlanning(source,true,"TEST");}
    private static void denied(LinehaulPlanning.Code code,org.junit.jupiter.api.function.Executable work){assertEquals(code,assertThrows(LinehaulPlanning.Failure.class,work).code());}
    @AfterEach void release(){if(TransactionSynchronizationManager.hasResource(source))TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.clear();}
    private Connection bound()throws Exception{
        var c=mock(Connection.class);when(c.getAutoCommit()).thenReturn(false);when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        var meta=mock(DatabaseMetaData.class);when(meta.getDatabaseProductName()).thenReturn("PostgreSQL");when(c.getMetaData()).thenReturn(meta);
        TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(c));TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);TransactionSynchronizationManager.initSynchronization();
        when(access.accountId()).thenReturn(id(24));when(access.sessionId()).thenReturn(id(2));when(access.requestId()).thenReturn(id(3));when(access.securityVersion()).thenReturn(1L);return c;
    }
    private static StationNetworkRoutes.Route leg(int destination,int link){return new StationNetworkRoutes.Route(id(10),1,id(destination),"SITE-"+destination,2,id(link),3,"NETWORK-1","ROAD","AREA-A","AREA-B",TIME.minusSeconds(60),TIME.plusSeconds(3600));}
    private static LinehaulPlanning.RoutedTrip value(boolean rerouted){
        var original=leg(11,12);var effective=rerouted?leg(13,14):original;
        var trip=new LinehaulPlanning.Trip(id(20),"TRIP-01",2,"ASSIGNED",id(21),2,new LinehaulPlanning.Seal(id(22),2,TIME),original,
            new LinehaulPlanning.Assignment(id(23),1,id(24),"Synthetic Driver"),List.of(new LinehaulPlanning.Item(id(30),id(31),null)),TIME,TIME,"LOCAL_TEST");
        var route=new LinehaulEffectiveRoute("LINEHAUL_EFFECTIVE_ROUTE_2",id(20),2,id(23),1,id(21),2,id(22),rerouted?LinehaulEffectiveRoute.RouteKind.REROUTED:LinehaulEffectiveRoute.RouteKind.ORIGINAL,
            rerouted?1:0,rerouted?id(40):null,id(11),effective,rerouted?LinehaulEffectiveRoute.ContinuationStatus.APPROVED:LinehaulEffectiveRoute.ContinuationStatus.NOT_CAPTURED,
            rerouted?List.of(new LinehaulEffectiveRoute.Continuation(id(13),List.of())):List.of());
        return new LinehaulPlanning.RoutedTrip("LINEHAUL_TRIP_ROUTING_2",trip,route);
    }
    private static LinehaulPlanning.RoutedSummary summary(LinehaulPlanning.RoutedTrip v){var t=v.trip();return new LinehaulPlanning.RoutedSummary(new LinehaulPlanning.Summary(t.id(),t.code(),t.version(),t.state(),t.manifestId(),t.manifestVersion(),t.route(),t.assignment(),t.createdAt(),t.updatedAt(),t.seal().id(),t.items().size()),v.effectiveRoute());}
    private PreparedStatement rows(Connection c,AtomicReference<String> raw)throws Exception{
        var statement=mock(PreparedStatement.class);when(c.prepareStatement(anyString())).thenReturn(statement);when(statement.getConnection()).thenReturn(c);
        when(statement.executeQuery()).thenAnswer(invocation->{var rs=mock(ResultSet.class);var meta=mock(ResultSetMetaData.class);when(meta.getColumnCount()).thenReturn(1);when(rs.getMetaData()).thenReturn(meta);when(rs.next()).thenReturn(true,false);when(rs.getString(1)).thenAnswer(x->raw.get());return rs;});return statement;
    }
    @Test void originalAndReroutedProjectionNeverReplaceOriginalTripRoute(){
        for(boolean changed:List.of(false,true)){var expected=value(changed);var actual=LinehaulRouteProjection.detail(JSON.writeValueAsString(expected),id(20));assertEquals(expected,actual);assertEquals(id(11),actual.trip().route().destinationSiteId());assertEquals(changed?id(13):id(11),actual.effectiveRoute().effectiveLeg().destinationSiteId());}
    }
    @Test void malformedForeignCoercedAndIncompleteRouteProofsStayUnavailable(){
        String good=JSON.writeValueAsString(value(true));var bad=new ArrayList<>(List.of("null",good+" {}",good.replace("LINEHAUL_TRIP_ROUTING_2","UNKNOWN"),good.replace("\"schemaVersion\":","\"privateReason\":true,\"schemaVersion\":"),good.replace("\"tripVersion\":2","\"tripVersion\":\"2\""),good.replace("\"tripVersion\":2","\"tripVersion\":2.5"),good.replace("\"assignmentVersion\":1","\"assignmentVersion\":0"),good.replace("\"routeRevisionId\":\""+id(40)+"\"","\"routeRevisionId\":null"),good.replace("\"finalSiteId\":\""+id(13)+"\"","\"finalSiteId\":\""+id(99)+"\""),good.replace("\"barcode\":null","\"barcode\":\"FORGED\"")));
        for(String raw:bad){assertNotEquals(good,raw);denied(TRANSFER_UNAVAILABLE,()->LinehaulRouteProjection.detail(raw,id(20)));}denied(TRANSFER_UNAVAILABLE,()->LinehaulRouteProjection.detail(good,id(99)));
    }
    @Test void wholePageProofAndCursorValidationNeverDropMalformedMembers(){
        var item=summary(value(true));var good=new LinehaulPlanning.RoutedPage("LINEHAUL_TRIP_PAGE_ROUTING_2",List.of(item),1,null);assertEquals(good,LinehaulRouteProjection.page(JSON.writeValueAsString(good),null,25));
        denied(TRANSFER_UNAVAILABLE,()->LinehaulRouteProjection.page(JSON.writeValueAsString(good),id(20),25));
        var emptyTail = new LinehaulPlanning.RoutedPage(good.schemaVersion(), List.of(), 1, null);
        assertEquals(emptyTail, LinehaulRouteProjection.page(JSON.writeValueAsString(emptyTail), id(20), 25));
        var first = new LinehaulPlanning.RoutedPage(good.schemaVersion(), List.of(item), 2, id(20));
        assertEquals(first, LinehaulRouteProjection.page(JSON.writeValueAsString(first), null, 1));
        for (var malformed : List.of(emptyTail,
                new LinehaulPlanning.RoutedPage(good.schemaVersion(), List.of(item), 2, null),
                new LinehaulPlanning.RoutedPage(good.schemaVersion(), List.of(item), 1, id(20)))) {
            denied(TRANSFER_UNAVAILABLE, () -> LinehaulRouteProjection.page(JSON.writeValueAsString(malformed), null, 1));
        }
        assertEquals(good, LinehaulRouteProjection.page(JSON.writeValueAsString(good), id(19), 1));
        for(var bad:List.of(new LinehaulPlanning.RoutedPage("UNKNOWN",List.of(),0,null),new LinehaulPlanning.RoutedPage("LINEHAUL_TRIP_PAGE_ROUTING_2",List.of(item,item),2,null),new LinehaulPlanning.RoutedPage("LINEHAUL_TRIP_PAGE_ROUTING_2",List.of(item),0,null),new LinehaulPlanning.RoutedPage("LINEHAUL_TRIP_PAGE_ROUTING_2",List.of(item),2,id(99))))denied(TRANSFER_UNAVAILABLE,()->LinehaulRouteProjection.page(JSON.writeValueAsString(bad),null,25));
    }
    @Test void disabledForeignAndUnsupportedPhysicalReadsNeverQuery()throws Exception{
        for(String env:List.of("LOCAL","TEST","STAGING","PRODUCTION")){denied(TRANSFER_UNAVAILABLE,()->new JdbcLinehaulPlanning(source,false,env).courierRoutedList(access,null,25));if(!Set.of("LOCAL","TEST").contains(env))denied(TRANSFER_UNAVAILABLE,()->new JdbcLinehaulPlanning(source,true,env).courierRoutedDetail(access,id(20),v->null));}
        denied(TRANSFER_UNAVAILABLE,()->reader().courierRoutedList(access,null,25));var c=bound();TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);denied(TRANSFER_UNAVAILABLE,()->reader().courierRoutedList(access,null,25));TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);when(c.isReadOnly()).thenReturn(true);denied(TRANSFER_UNAVAILABLE,()->reader().courierRoutedList(access,null,25));verify(c,never()).prepareStatement(anyString());verifyNoInteractions(source);
    }
    @Test void nativeDetailUsesClosedModeExactSetAndExpiresPublicCallback()throws Exception{
        var c=bound();var statement=rows(c,new AtomicReference<>(JSON.writeValueAsString(value(true))));var escaped=new AtomicReference<LinehaulPlanning.RoutedTripView>();
        var result=reader().courierRoutedDetail(access,id(20),v->{escaped.set(v);v.requireExpected(id(30),id(31));denied(RESOURCE_NOT_FOUND,()->v.requireExpected(id(99),id(31)));return v.routedTrip();});
        assertEquals(value(true),result);verify(statement,atLeastOnce()).setString(5,"DETAIL_ROUTING_2");verify(c,atLeastOnce()).prepareStatement("SELECT CAST(dispatch.courier_linehaul_trip_read(?,?,?,?,?,?::jsonb) AS TEXT)");verify(source,never()).getConnection();denied(AUTHORITY_REQUIRED,()->escaped.get().routedTrip());
        doThrow(new IllegalStateException("EXPIRED_PUBLIC_CALLBACK")).when(access).requireCurrent(any());for(var sync:TransactionSynchronizationManager.getSynchronizations())assertDoesNotThrow(()->sync.beforeCommit(false));
    }
    @Test void lateSourceChangeAndRevokeRemainPrivateCommitDenials()throws Exception{
        var c=bound();var raw=new AtomicReference<>(JSON.writeValueAsString(value(true)));var statement=rows(c,raw);reader().courierRoutedDetail(access,id(20),v->v.routedTrip());raw.set(raw.get().replace("TRIP-01","TRIP-CHANGED"));for(var sync:TransactionSynchronizationManager.getSynchronizations())denied(PRECONDITION_STALE,()->sync.beforeCommit(false));
        when(statement.executeQuery()).thenThrow(new SQLException("ERROR: SESSION_INVALID","42501"));for(var sync:TransactionSynchronizationManager.getSynchronizations())denied(SESSION_INVALID,()->sync.beforeCommit(false));
    }
    @Test void changedPrincipalThreadAndPhysicalResourceCannotRetainExpectedProof()throws Exception{
        var c=bound();rows(c,new AtomicReference<>(JSON.writeValueAsString(value(true))));reader().courierRoutedDetail(access,id(20),v->{
            var foreign=new AtomicReference<Throwable>();Thread worker=new Thread(()->{try{v.routedTrip();}catch(Throwable e){foreign.set(e);}});worker.start();try{worker.join();}catch(InterruptedException e){throw new AssertionError(e);}assertInstanceOf(LinehaulPlanning.Failure.class,foreign.get());assertEquals(AUTHORITY_REQUIRED,((LinehaulPlanning.Failure)foreign.get()).code());
            when(access.requestId()).thenReturn(id(99));denied(AUTHORITY_REQUIRED,()->v.routedTrip());when(access.requestId()).thenReturn(id(3));
            var original=TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(c));denied(AUTHORITY_REQUIRED,()->v.routedTrip());TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,original);return null;});
    }
    @Test void missingOwnerFunctionAndForeignDriverNeverBecomeCheckedEmpty()throws Exception{
        var c=bound();var raw=new AtomicReference<>(JSON.writeValueAsString(value(true)));var statement=rows(c,raw);when(access.accountId()).thenReturn(id(99));denied(AUTHORITY_REQUIRED,()->reader().courierRoutedDetail(access,id(20),v->null));when(access.accountId()).thenReturn(id(24));
        when(statement.executeQuery()).thenThrow(new SQLException("owner function missing","42883"));denied(TRANSFER_UNAVAILABLE,()->reader().courierRoutedList(access,null,25));
        doThrow(new SQLException("ERROR: VALIDATION_FAILED","23514")).when(statement).executeQuery();denied(TRANSFER_UNAVAILABLE,()->reader().courierRoutedList(access,null,25));
    }
}
