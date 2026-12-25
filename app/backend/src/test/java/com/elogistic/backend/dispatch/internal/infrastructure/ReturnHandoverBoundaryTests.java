package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.ReturnHandovers;
import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Component transaction/DTO boundaries only; JSON fixtures never prove physical Return. */
class ReturnHandoverBoundaryTests {
    private final UUID parcel=UUID.randomUUID();
    private final ReturnHandovers.Selection selected=new ReturnHandovers.Selection(UUID.randomUUID(),2,
            UUID.randomUUID(),UUID.randomUUID(),1,List.of(parcel));
    private final ReturnHandovers.Subject subject=new ReturnHandovers.Subject(UUID.randomUUID(),UUID.randomUUID(),1);
    private final AtomicBoolean enabled=new AtomicBoolean(true),authorized=new AtomicBoolean(true),sourceCurrent=new AtomicBoolean(true);
    private DataSource source;
    private Connection connection;
    private ConnectionHolder holder;
    private PreparedStatement query;
    private JdbcReturnHandovers adapter;
    private ReturnHandovers.Access access;
    private String response;

    @BeforeEach void setup() throws Exception {
        source=mock(DataSource.class);connection=mock(Connection.class);query=mock(PreparedStatement.class);
        when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        when(connection.prepareStatement(anyString())).thenReturn(query);
        when(query.executeQuery()).thenAnswer(ignored->{
            var rows=mock(ResultSet.class);var metadata=mock(ResultSetMetaData.class);
            when(metadata.getColumnCount()).thenReturn(1);when(rows.getMetaData()).thenReturn(metadata);
            when(rows.next()).thenReturn(true,false);when(rows.getString(1)).thenReturn(response);return rows;
        });
        holder=new ConnectionHolder(connection);
        TransactionSynchronizationManager.bindResource(source,holder);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        adapter=new JdbcReturnHandovers(source,"TEST",enabled::get);
        access=new ReturnHandovers.Access() {
            public ReturnHandovers.Subject requireCurrent(Object resource,ReturnHandovers.Selection selection) {
                assertSame(holder,resource);assertEquals(selected,selection);
                if(!authorized.get()) throw new SecurityException("REVOKED");return subject;
            }
            public void requireCurrentReturn(Object resource,ReturnHandovers.Selection selection) {
                assertSame(holder,resource);assertEquals(selected,selection);
                if(!sourceCurrent.get()) throw new IllegalStateException("RETURN_SOURCE_UNAVAILABLE");
            }
        };
        response=JsonMapper.builder().build().writeValueAsString(Map.ofEntries(
                Map.entry("returnId",selected.action()),Map.entry("returnVersion",2),
                Map.entry("shipmentId",selected.shipment()),Map.entry("stationId",selected.station()),
                Map.entry("stationVersion",1),Map.entry("parcelIds",List.of(parcel)),
                Map.entry("sourceDigest","a".repeat(64)),Map.entry("stage","AVAILABLE"),
                Map.entry("canConfirmRecipient",true),Map.entry("canCompleteHandover",false)));
        // SQL emits explicit nulls; retain them rather than accepting a missing binding.
        response=response.substring(0,response.length()-1)+",\"confirmationId\":null,\"handoverReceiptId\":null}";
    }
    @AfterEach void cleanup() {
        if(source!=null && TransactionSynchronizationManager.hasResource(source)) TransactionSynchronizationManager.unbindResource(source);
        TransactionSynchronizationManager.clear();
    }
    @Test void defaultOffRejectsBeforeSqlAndMarksRollback() {
        enabled.set(false);
        assertThrows(IllegalStateException.class,()->adapter.current(access,selected));
        assertTrue(holder.isRollbackOnly());verifyNoInteractions(query);
    }
    @Test void currentSourceAndAuthorizationRemainRequiredThroughCommit() {
        assertEquals(ReturnHandovers.Stage.AVAILABLE,adapter.current(access,selected).stage());
        authorized.set(false);
        for(var sync:TransactionSynchronizationManager.getSynchronizations())
            assertThrows(SecurityException.class,()->sync.beforeCommit(false));
    }
    @Test void missingCoverageCannotReachThePhysicalWriter() {
        sourceCurrent.set(false);
        var command=new ReturnHandovers.Command(UUID.randomUUID(),selected,"a".repeat(64),true,null);
        assertThrows(IllegalStateException.class,()->adapter.confirmRecipient(access,command));
        assertTrue(holder.isRollbackOnly());verifyNoInteractions(query);
    }
    @Test void historicalReceiptLookupNeverRequiresFreshEligibilityOrWrites() throws Exception {
        sourceCurrent.set(false);response=null;
        var command=new ReturnHandovers.Command(UUID.randomUUID(),selected,"a".repeat(64),true,null);
        assertTrue(adapter.recipientReceipt(access,command).isEmpty());
        verify(connection).prepareStatement(startsWith("SELECT dispatch.return_handover_read("));
        verify(query,never()).executeUpdate();assertFalse(holder.isRollbackOnly());
    }
    @Test void wrongResponseResourceFailsClosed() {
        response=response.replace(selected.shipment().toString(),UUID.randomUUID().toString());
        assertThrows(IllegalStateException.class,()->adapter.current(access,selected));assertTrue(holder.isRollbackOnly());
    }
    @Test void operationsCannotSubstituteForRecipientConfirmation() {
        var command=new ReturnHandovers.Command(UUID.randomUUID(),selected,"a".repeat(64),true,null);
        assertThrows(IllegalArgumentException.class,()->adapter.completeHandover(access,command));
        var complete=new ReturnHandovers.Command(command.originalKey(),selected,command.sourceDigest(),true,UUID.randomUUID());
        assertThrows(IllegalArgumentException.class,()->adapter.confirmRecipient(access,complete));verifyNoInteractions(query);
    }
    @Test void exactSetUsesPostgresUuidOrderAndRejectsImplicitAcknowledgement() {
        UUID lower=UUID.fromString("40000000-0000-0000-0000-000000000001"),higher=UUID.fromString("80000000-0000-0000-0000-000000000001");
        var ordered=new ReturnHandovers.Selection(selected.action(),2,selected.shipment(),selected.station(),1,List.of(higher,lower));
        assertEquals(List.of(lower,higher),ordered.parcels());
        assertThrows(IllegalArgumentException.class,()->new ReturnHandovers.Selection(selected.action(),2,selected.shipment(),selected.station(),1,List.of(parcel,parcel)));
        assertThrows(IllegalArgumentException.class,()->new ReturnHandovers.Command(UUID.randomUUID(),selected,"a".repeat(64),false,null));
        assertThrows(IllegalStateException.class,()->new JdbcReturnHandovers(source,"PRODUCTION",()->true));
    }
}
