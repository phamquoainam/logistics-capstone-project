package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Isolated adapter tests; these synthetic rows are not physical source evidence. */
class LinehaulOccurrencesTests {
    private final DataSource source=mock(DataSource.class);
    @AfterEach void release(){
        if(TransactionSynchronizationManager.hasResource(source))TransactionSynchronizationManager.unbindResource(source);
        TransactionSynchronizationManager.clear();
    }
    private static String event(int position,String id,String shipment,String movement,String parcels){
        return "{\"id\":\""+id+"\",\"position\":"+position+",\"shipmentId\":\""+shipment
            +"\",\"parcelIds\":"+parcels+",\"type\":\"HANDOVER_CONFIRMED\",\"occurredAt\":\"2026-12-04T02:00:00Z\","
            +"\"siteCode\":\"ST-01\",\"tripId\":\"11111111-1111-4111-8111-111111111111\",\"movementId\":\""+movement+"\"}";
    }
    private static String id(int value){return "00000000-0000-4000-8000-"+String.format("%012d",value);}
    private static String event(int position){return event(position,id(position),id(10),id(20+position),"[\""+id(30)+"\"]");}
    private Connection bound() throws SQLException {
        var connection=mock(Connection.class);
        when(connection.getAutoCommit()).thenReturn(false);
        when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(connection));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        return connection;
    }
    private PreparedStatement rows(Connection connection,String json)throws SQLException{
        var databaseMetadata=mock(DatabaseMetaData.class);
        when(connection.getMetaData()).thenReturn(databaseMetadata);
        when(databaseMetadata.getDatabaseProductName()).thenReturn("PostgreSQL");
        when(databaseMetadata.getDriverName()).thenReturn("PostgreSQL JDBC Driver");
        var statement=mock(PreparedStatement.class);var result=mock(ResultSet.class);var metadata=mock(ResultSetMetaData.class);
        when(statement.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(result);when(result.next()).thenReturn(true,false);
        when(result.getMetaData()).thenReturn(metadata);when(metadata.getColumnCount()).thenReturn(1);
        when(result.getString(1)).thenReturn(json);return statement;
    }
    @Test void disabledOrWrongEnvironmentIsUnavailableBeforeAnyConnectionOrQuery(){
        for(String mode:List.of("LOCAL","TEST","STAGING","PRODUCTION","DISABLED")){
            assertThrows(LinehaulOccurrences.Unavailable.class,()->new JdbcLinehaulOccurrences(source,false,mode).read(0,25));
            if(!Set.of("LOCAL","TEST").contains(mode))assertThrows(LinehaulOccurrences.Unavailable.class,
                ()->new JdbcLinehaulOccurrences(source,true,mode).read(0,25));
        }
        assertThrows(LinehaulOccurrences.Unavailable.class,()->new JdbcLinehaulOccurrences(source,true,null).read(0,25));
        verifyNoInteractions(source);
    }
    @Test void missingOrWrongPhysicalTransactionNeverOpensAnIndependentConnection()throws Exception{
        var reader=new JdbcLinehaulOccurrences(source,true,"TEST");
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.read(0,25));
        var connection=bound();
        TransactionSynchronizationManager.setActualTransactionActive(false);
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.read(0,25));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_SERIALIZABLE);
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.read(0,25));
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        when(connection.getAutoCommit()).thenReturn(true);
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.read(0,25));
        when(connection.getAutoCommit()).thenReturn(false);
        when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_REPEATABLE_READ);
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.read(0,25));
        verify(source,never()).getConnection();verify(connection,never()).prepareStatement(anyString());
    }
    @Test void queryBoundsCannotBecomeAnUnboundedInternalReader(){
        var reader=new JdbcLinehaulOccurrences(source,true,"TEST");
        for(long after:List.of(-1L,9007199254740992L,Long.MAX_VALUE))assertThrows(IllegalArgumentException.class,()->reader.read(after,25));
        for(int limit:List.of(0,-1,51,Integer.MAX_VALUE))assertThrows(IllegalArgumentException.class,()->reader.read(0,limit));
        for(UUID invalid:Arrays.asList(null,new UUID(0,0))){
            assertThrows(IllegalArgumentException.class,()->reader.forShipment(invalid,0,25));
            assertThrows(IllegalArgumentException.class,()->reader.find(invalid));
        }
        verifyNoInteractions(source);
    }
    @Test void committedMetadataIsReadOnTheOriginalConnectionWithStablePersistedIds()throws Exception{
        var connection=bound();rows(connection,"{\"items\":["+event(1)+","+event(2)+"],\"nextPosition\":2}");
        var page=new JdbcLinehaulOccurrences(source,true,"TEST").read(0,2);
        assertEquals(List.of(UUID.fromString(id(1)),UUID.fromString(id(2))),page.items().stream().map(LinehaulOccurrences.Occurrence::id).toList());
        assertEquals(2L,page.nextPosition());assertEquals(UUID.fromString(id(10)),page.items().getFirst().shipmentId());
        assertThrows(UnsupportedOperationException.class,()->page.items().clear());
        assertThrows(UnsupportedOperationException.class,()->page.items().getFirst().parcelIds().clear());
        verify(connection).prepareStatement("SELECT CAST(dispatch.linehaul_occurrences_read(?,?,?,?,?) AS TEXT)");
        verify(source,never()).getConnection();
        rows(connection,"{\"items\":[],\"nextPosition\":null}");
        assertTrue(new JdbcLinehaulOccurrences(source,true,"TEST").read(9007199254740991L,2).items().isEmpty());
        rows(connection,"{\"items\":["+event(1)+"],\"nextPosition\":null}");
        var reader=new JdbcLinehaulOccurrences(source,true,"TEST");
        assertEquals(UUID.fromString(id(1)),reader.forShipment(UUID.fromString(id(10)),0,2).items().getFirst().id());
        rows(connection,"{\"items\":["+event(1)+"],\"nextPosition\":null}");
        assertEquals(UUID.fromString(id(1)),reader.find(UUID.fromString(id(1))).orElseThrow().id());
        rows(connection,"{\"items\":[],\"nextPosition\":null}");
        assertTrue(reader.find(UUID.fromString(id(99))).isEmpty());
        rows(connection,"{\"items\":["+event(1)+"],\"nextPosition\":null}");
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.forShipment(UUID.fromString(id(99)),0,2));
        rows(connection,"{\"items\":["+event(1)+"],\"nextPosition\":null}");
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.find(UUID.fromString(id(99))));
    }
    @Test void malformedSourceFailsClosedRatherThanDroppingEventsOrReturningEmpty()throws Exception{
        var connection=bound();var valid=event(1);
        var bad=new ArrayList<String>();
        bad.add("{\"items\":["+valid+","+valid+"],\"nextPosition\":null}");
        bad.add("{\"items\":["+event(2)+","+event(1)+"],\"nextPosition\":null}");
        bad.add("{\"items\":["+valid+","+event(2,id(2),id(10),id(21),"[\""+id(30)+"\"]")+"],\"nextPosition\":null}");
        bad.add("{\"items\":["+valid.replace("HANDOVER_CONFIRMED","ASSIGNED")+"],\"nextPosition\":null}");
        bad.add("{\"items\":["+valid.replace("[\""+id(30)+"\"]","[]")+"],\"nextPosition\":null}");
        bad.add("{\"items\":["+valid.replace("[\""+id(30)+"\"]","[\""+id(30)+"\",\""+id(30)+"\"]")+"],\"nextPosition\":null}");
        bad.add("{\"items\":["+valid.replace("\"ST-01\"","\" bad\"")+"],\"nextPosition\":null}");
        bad.add("{\"items\":["+valid.replace("\"siteCode\"", "\"actorId\":\""+id(40)+"\",\"siteCode\"")+"],\"nextPosition\":null}");
        bad.add("{\"items\":["+valid+"],\"nextPosition\":99}");
        bad.add("{\"items\":[],\"nextPosition\":1}");
        bad.add("{\"items\":[],\"nextPosition\":null,\"nextPosition\":null}");
        bad.add("{\"items\":[],\"nextPosition\":null} {}");
        bad.add("null");
        for(String body:bad){rows(connection,body);assertThrows(LinehaulOccurrences.Unavailable.class,
            ()->new JdbcLinehaulOccurrences(source,true,"TEST").read(0,2));}
    }
    @Test void databaseFailureIsUnavailableAndNeverAFakeEmptyPage()throws Exception{
        var connection=bound();when(connection.prepareStatement(anyString())).thenThrow(new SQLException("sensitive private detail"));
        var failure=assertThrows(LinehaulOccurrences.Unavailable.class,()->new JdbcLinehaulOccurrences(source,true,"TEST").read(0,25));
        assertEquals("LINEHAUL_SOURCE_UNAVAILABLE",failure.getMessage());assertNull(failure.getCause());
    }
    private static String lifecycleEvent(int position,String type,String kind,int cause){
        String base=event(position,id(position),id(10),id(20),"[\""+id(30)+"\"]").replace("HANDOVER_CONFIRMED",type);
        return base.substring(0,base.length()-1)+",\"causeKind\":\""+kind+"\",\"causeId\":\""+id(cause)+"\"}";
    }
    private static String page(String...events){return "{\"items\":["+String.join(",",events)+"],\"nextPosition\":null}";}
    @Test void lifecycleRequiresSeparateDefaultOffFlagAndSamePhysicalTransaction()throws Exception{
        var reader=new JdbcLinehaulOccurrences(source,true,"TEST");
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readLifecycle(0,25));verifyNoInteractions(source);
        var enabled=new JdbcLinehaulOccurrences(source,true,"TEST",true);
        assertThrows(LinehaulOccurrences.Unavailable.class,()->enabled.readLifecycle(0,25));
        var connection=bound();rows(connection,page());assertTrue(enabled.readLifecycle(0,25).items().isEmpty());
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
        assertThrows(LinehaulOccurrences.Unavailable.class,()->enabled.readLifecycle(0,25));verify(source,never()).getConnection();
    }
    @Test void lifecycleUsesClosedVersionedModesAndSeparateMetadataShape()throws Exception{
        var connection=bound();rows(connection,page(lifecycleEvent(1,"HANDOVER_CONFIRMED","OUTBOUND_HANDOVER",20)));
        var reader=new JdbcLinehaulOccurrences(source,true,"TEST",true);var result=reader.readLifecycle(0,25);
        assertEquals(LinehaulOccurrences.CauseKind.OUTBOUND_HANDOVER,result.items().getFirst().causeKind());
        assertEquals(UUID.fromString(id(20)),result.items().getFirst().causeId());
        assertThrows(UnsupportedOperationException.class,()->result.items().clear());
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.read(0,25));
        rows(connection,page(lifecycleEvent(1,"HANDOVER_CONFIRMED","OUTBOUND_HANDOVER",20)));
        assertEquals(result,reader.forShipmentLifecycle(UUID.fromString(id(10)),0,25));
        rows(connection,page(lifecycleEvent(1,"HANDOVER_CONFIRMED","OUTBOUND_HANDOVER",20)));
        assertEquals(result.items().getFirst(),reader.findLifecycle(UUID.fromString(id(1))).orElseThrow());
        rows(connection,page());assertTrue(reader.findLifecycle(UUID.fromString(id(99))).isEmpty());
        verify(connection,atLeastOnce()).prepareStatement("SELECT CAST(dispatch.linehaul_occurrences_read(?,?,?,?,?) AS TEXT)");
    }
    @Test void lifecycleRetainsDistinctTransportCausesForSameMovementAndShipment()throws Exception{
        var connection=bound();rows(connection,page(lifecycleEvent(1,"HANDOVER_CONFIRMED","OUTBOUND_HANDOVER",20),
            lifecycleEvent(2,"DEPARTED","TRANSPORT_EVENT",42),lifecycleEvent(3,"ARRIVED","TRANSPORT_EVENT",43),
            lifecycleEvent(4,"RECEIVING_CONFIRMED","RECEIVING_RECEIPT",44)));
        var result=new JdbcLinehaulOccurrences(source,true,"TEST",true).readLifecycle(0,25);
        assertEquals(4,result.items().size());assertEquals(1,result.items().stream().map(LinehaulOccurrences.LifecycleOccurrence::movementId).distinct().count());
        assertEquals(4,result.items().stream().map(LinehaulOccurrences.LifecycleOccurrence::causeId).distinct().count());
    }
    @Test void lifecycleRejectsInvalidCauseTypesAndExcessDisclosure()throws Exception{
        var connection=bound();var reader=new JdbcLinehaulOccurrences(source,true,"TEST",true);
        var valid=lifecycleEvent(1,"DEPARTED","TRANSPORT_EVENT",42);
        for(String event:List.of(valid.replace("TRANSPORT_EVENT","RECEIVING_RECEIPT"),valid.replace("DEPARTED","DELIVERED"),
            valid.replace("TRANSPORT_EVENT","CUSTOMER"),valid.replace(id(42),"00000000-0000-0000-0000-000000000000"),valid.replace("\"causeKind\"","\"actorId\""),
            lifecycleEvent(1,"HANDOVER_CONFIRMED","OUTBOUND_HANDOVER",42),valid.replace("\"siteCode\"","\"proof\":{},\"siteCode\""))){
            rows(connection,page(event));assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readLifecycle(0,25));
        }
    }
    @Test void lifecycleRejectsSelectorOrderingBoundsAndBrokenPagination()throws Exception{
        var connection=bound();var reader=new JdbcLinehaulOccurrences(source,true,"TEST",true);var event=lifecycleEvent(1,"ARRIVED","TRANSPORT_EVENT",42);
        for(UUID invalid:Arrays.asList(null,new UUID(0,0))){assertThrows(IllegalArgumentException.class,()->reader.findLifecycle(invalid));assertThrows(IllegalArgumentException.class,()->reader.forShipmentLifecycle(invalid,0,25));}
        assertThrows(IllegalArgumentException.class,()->reader.readLifecycle(-1,25));assertThrows(IllegalArgumentException.class,()->reader.readLifecycle(0,51));
        for(String body:List.of(page(event,event),page(lifecycleEvent(2,"ARRIVED","TRANSPORT_EVENT",42),event),page(event).replace("null","99"),page(event)+" {}")){
            rows(connection,body);assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readLifecycle(0,25));
        }
        rows(connection,page(event));assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.forShipmentLifecycle(UUID.fromString(id(99)),0,25));
        rows(connection,page(event));assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.findLifecycle(UUID.fromString(id(99))));
    }
    @Test void lifecycleRejectsConnectionReplacementAndDatabaseFailure()throws Exception{
        var connection=bound();var reader=new JdbcLinehaulOccurrences(source,true,"TEST",true);
        var statement=rows(connection,page());var result=statement.executeQuery();
        when(statement.executeQuery()).thenAnswer(invocation->{
            TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(mock(Connection.class)));
            return result;
        });
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readLifecycle(0,25));
        TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(connection));
        when(connection.prepareStatement(anyString())).thenThrow(new SQLException("private credentials and SQL must not escape"));
        var error=assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readLifecycle(0,25));
        assertEquals("LINEHAUL_SOURCE_UNAVAILABLE",error.getMessage());assertNull(error.getCause());verify(source,never()).getConnection();
    }


    private static String routingEvent(int position,int shipment,int revision,int version){
        return """
            {"schemaVersion":"LINEHAUL_ROUTING_OCCURRENCE_1","id":"%s","position":%d,
             "shipmentId":"%s","parcelIds":["%s"],"type":"LINEHAUL_REROUTE_APPROVED",
             "occurredAt":"2026-12-09T00:00:00Z","siteCode":"ST-01","tripId":"%s",
             "rerouteRevisionId":"%s","routeVersion":%d}
            """.formatted(id(position),position,id(shipment),id(30),id(8),id(revision),version);
    }
    private JdbcLinehaulOccurrences retainedRouting(){return new JdbcLinehaulOccurrences(source,false,"TEST",false,true);}
    @Test void routingDefaultOffAndForeignEnvironmentNeverOpenConnection(){
        for(var reader:List.of(new JdbcLinehaulOccurrences(source,true,"TEST"),new JdbcLinehaulOccurrences(source,true,"TEST",true),
            new JdbcLinehaulOccurrences(source,true,"TEST",true,false),new JdbcLinehaulOccurrences(source,true,"PRODUCTION",true,true),
            new JdbcLinehaulOccurrences(source,true,null,true,true))){
            assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readRouting(0,25));
            assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.forShipmentRouting(UUID.fromString(id(10)),0,25));
            assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.findRouting(UUID.fromString(id(1))));
        }
        verifyNoInteractions(source);
    }
    @Test void routingRequiresOriginalReadCommittedTransactionAndBoundedSelectors()throws Exception{
        var reader=retainedRouting();assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readRouting(0,25));
        var connection=bound();
        for(UUID bad:Arrays.asList(null,new UUID(0,0))){
            assertThrows(IllegalArgumentException.class,()->reader.findRouting(bad));
            assertThrows(IllegalArgumentException.class,()->reader.forShipmentRouting(bad,0,25));
        }
        for(long bad:List.of(-1L,9007199254740992L))assertThrows(IllegalArgumentException.class,()->reader.readRouting(bad,25));
        for(int bad:List.of(0,51))assertThrows(IllegalArgumentException.class,()->reader.readRouting(0,bad));
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readRouting(0,25));
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        when(connection.getAutoCommit()).thenReturn(true);assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readRouting(0,25));
        verify(connection,never()).prepareStatement(anyString());verify(source,never()).getConnection();
    }
    @Test void routingUsesExistingClosedFunctionAndIndependentRetainedGate()throws Exception{
        var connection=bound();var statement=rows(connection,page(routingEvent(1,10,50,1)));var reader=retainedRouting();
        var result=reader.readRouting(0,25);assertEquals(1,result.items().size());
        assertEquals(1,result.items().getFirst().routeVersion());assertThrows(UnsupportedOperationException.class,()->result.items().clear());
        assertThrows(UnsupportedOperationException.class,()->result.items().getFirst().parcelIds().clear());
        verify(statement).setString(2,"FEED_ROUTING");
        rows(connection,page(routingEvent(1,10,50,1)));assertEquals(result,reader.forShipmentRouting(UUID.fromString(id(10)),0,25));
        rows(connection,page(routingEvent(1,10,50,1)));assertEquals(result.items().getFirst(),reader.findRouting(UUID.fromString(id(1))).orElseThrow());
        rows(connection,page());assertTrue(reader.findRouting(UUID.fromString(id(99))).isEmpty());
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.read(0,25));
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readLifecycle(0,25));
        verify(connection,atLeastOnce()).prepareStatement("SELECT CAST(dispatch.linehaul_occurrences_read(?,?,?,?,?) AS TEXT)");
        verify(source,never()).getConnection();
    }
    @Test void routingRetainsDistinctShipmentsAndRevisionsWithoutMergingCauses()throws Exception{
        var connection=bound();rows(connection,page(routingEvent(1,10,50,1),routingEvent(2,11,50,1),routingEvent(3,10,51,2)));
        var result=retainedRouting().readRouting(0,25);assertEquals(3,result.items().size());
        assertEquals(2,result.items().stream().map(e->e.shipmentId()).distinct().count());
        assertEquals(2,result.items().stream().map(e->e.rerouteRevisionId()).distinct().count());
    }
    @Test void routingRejectsMalformedVersionsPhysicalClaimsPrivacyAndIncompleteSets()throws Exception{
        var connection=bound();var reader=retainedRouting();String valid=routingEvent(1,10,50,1);
        var bad=new ArrayList<String>();
        for(String replacement:List.of("\"movementId\":\""+id(90)+"\",","\"actorId\":\""+id(90)+"\",","\"reason\":\"private\","))
            bad.add(valid.replace("\"siteCode\":",replacement+"\"siteCode\":"));
        bad.add(valid.replace("LINEHAUL_ROUTING_OCCURRENCE_1","LINEHAUL_LIFECYCLE_2"));
        bad.add(valid.replace("LINEHAUL_REROUTE_APPROVED","ARRIVED"));
        bad.add(valid.replace("\"routeVersion\":1","\"routeVersion\":0"));
        bad.add(valid.replace("\"routeVersion\":1","\"routeVersion\":9007199254740992"));
        bad.add(valid.replace("\"routeVersion\":1","\"routeVersion\":\"1\""));
        bad.add(valid.replace("\"routeVersion\":1","\"routeVersion\":1.2"));
        bad.add(valid.replace("\"routeVersion\":1","\"routeVersion\":null"));
        bad.add(valid.replace("\"routeVersion\":1","\"routeVersion\":1,\"routeVersion\":1"));
        bad.add(valid.replace(id(50),"00000000-0000-0000-0000-000000000000"));
        bad.add(valid.replace("[\""+id(30)+"\"]","[]"));
        bad.add(valid.replace("[\""+id(30)+"\"]","[\""+id(30)+"\",\""+id(30)+"\"]"));
        bad.add(valid.replace("2026-12-09T00:00:00Z","yesterday"));
        for(String event:bad){assertNotEquals(valid,event);rows(connection,page(event));assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readRouting(0,25));}
        for(String body:List.of("null",page(valid)+" {}","{\"items\":[],\"nextPosition\":null,\"nextPosition\":null}","{\"items\":[]}")){
            rows(connection,body);assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readRouting(0,25));
        }
    }
    @Test void routingRejectsDuplicateGroupsWrongSelectorsAndBrokenPagination()throws Exception{
        var connection=bound();var reader=retainedRouting();String first=routingEvent(1,10,50,1);
        for(String body:List.of(page(first,first),page(routingEvent(2,10,50,1),first),page(first,routingEvent(2,10,50,1)),
            page(first).replace("\"nextPosition\":null","\"nextPosition\":99"),page().replace("null","1"))){
            rows(connection,body);assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readRouting(0,2));
        }
        rows(connection,page(first));assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.forShipmentRouting(UUID.fromString(id(99)),0,25));
        rows(connection,page(first));assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.findRouting(UUID.fromString(id(99))));
        rows(connection,page(first).replace("\"nextPosition\":null","\"nextPosition\":1"));
        assertEquals(1,reader.readRouting(0,1).nextPosition());
    }
    @Test void routingRejectsConnectionReplacementLateIsolationAndDatabaseFailure()throws Exception{
        var connection=bound();var reader=retainedRouting();var statement=rows(connection,page());var result=statement.executeQuery();
        when(statement.executeQuery()).thenAnswer(invocation->{TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);return result;});
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readRouting(0,25));
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        when(statement.executeQuery()).thenAnswer(invocation->{TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(mock(Connection.class)));return result;});
        assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readRouting(0,25));
        TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(connection));
        when(connection.prepareStatement(anyString())).thenThrow(new SQLException("private credentials and SQL"));
        var failure=assertThrows(LinehaulOccurrences.Unavailable.class,()->reader.readRouting(0,25));
        assertEquals("LINEHAUL_SOURCE_UNAVAILABLE",failure.getMessage());assertNull(failure.getCause());verify(source,never()).getConnection();
    }
    @Test void legacyImplementationsCannotReportAvailableEmptyRouting(){
        var legacy=new LinehaulOccurrences(){
            public Page read(long after,int limit){return new Page(List.of(),null);}
            public Page forShipment(UUID shipment,long after,int limit){return read(after,limit);}
            public Optional<Occurrence> find(UUID event){return Optional.empty();}
        };
        assertTrue(legacy.read(0,25).items().isEmpty());
        assertThrows(LinehaulOccurrences.Unavailable.class,()->legacy.readRouting(0,25));
        assertThrows(LinehaulOccurrences.Unavailable.class,()->legacy.forShipmentRouting(UUID.fromString(id(10)),0,25));
        assertThrows(LinehaulOccurrences.Unavailable.class,()->legacy.findRouting(UUID.fromString(id(1))));
    }

}
