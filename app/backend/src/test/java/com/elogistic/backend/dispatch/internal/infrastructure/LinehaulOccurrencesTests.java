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
    private void rows(Connection connection,String json)throws SQLException{
        var databaseMetadata=mock(DatabaseMetaData.class);
        when(connection.getMetaData()).thenReturn(databaseMetadata);
        when(databaseMetadata.getDatabaseProductName()).thenReturn("PostgreSQL");
        when(databaseMetadata.getDriverName()).thenReturn("PostgreSQL JDBC Driver");
        var statement=mock(PreparedStatement.class);var result=mock(ResultSet.class);var metadata=mock(ResultSetMetaData.class);
        when(statement.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(result);when(result.next()).thenReturn(true,false);
        when(result.getMetaData()).thenReturn(metadata);when(metadata.getColumnCount()).thenReturn(1);
        when(result.getString(1)).thenReturn(json);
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
}
