package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.ReturnHandovers;
import com.elogistic.backend.dispatch.api.StationSorting;
import com.elogistic.backend.orders.api.ReturnRoutingReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.sql.*;
import java.time.Instant;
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
    @Test void currentSourceAndAuthorizationRemainRequiredThroughCommit() throws Exception {
        assertEquals(ReturnHandovers.Stage.AVAILABLE,adapter.current(access,selected).stage());
        // The public admission is closed before the transaction manager invokes beforeCommit.
        authorized.set(false);
        for(var sync:TransactionSynchronizationManager.getSynchronizations()) sync.beforeCommit(false);
        when(query.executeQuery()).thenThrow(new SQLException("RETURN_AUTHORITY_REQUIRED","42501"));
        for(var sync:TransactionSynchronizationManager.getSynchronizations())
            assertThrows(org.springframework.dao.DataAccessException.class,()->sync.beforeCommit(false));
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
        // A later canonical write can resolve this miss; it does not invalidate the read.
        response=JsonMapper.builder().build().writeValueAsString(Map.ofEntries(
                Map.entry("returnId",selected.action()),Map.entry("returnVersion",2),
                Map.entry("shipmentId",selected.shipment()),Map.entry("stationId",selected.station()),
                Map.entry("stationVersion",1),Map.entry("parcelIds",selected.parcels()),
                Map.entry("confirmationId",UUID.randomUUID()),Map.entry("confirmedAt",Instant.now().toString()),
                Map.entry("stage","RECIPIENT_CONFIRMED")));
        response=response.substring(0,response.length()-1)+",\"handoverReceiptId\":null,\"handedOverAt\":null}";
        for(var sync:TransactionSynchronizationManager.getSynchronizations())sync.beforeCommit(false);
        when(query.executeQuery()).thenThrow(new SQLException("RETURN_AUTHORITY_REQUIRED","42501"));
        for(var sync:TransactionSynchronizationManager.getSynchronizations())
            assertThrows(org.springframework.dao.DataAccessException.class,()->sync.beforeCommit(false));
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
    private StationSorting.ReturnPlan planning() {
        var first=new Binding(parcel,selected.shipment());
        var second=new Binding(UUID.randomUUID(),selected.shipment());
        var selection=new ReturnRoutingReads.Selection(new Revision(selected.action(),2),selected.shipment(),List.of(first,second));
        return new StationSorting.ReturnPlan(selection,List.of(
                new ReturnRoutingReads.Handback(second,new Revision(UUID.randomUUID(),1),UUID.randomUUID()),
                new ReturnRoutingReads.Handback(first,new Revision(UUID.randomUUID(),1),UUID.randomUUID())));
    }
    @Test void forwardPlanningKeepsTheExistingPayloadWithoutReturnMetadata() {
        var original=Map.of("key",UUID.randomUUID());var access=mock(StationSorting.Access.class);
        assertSame(original,ReturnPlanningInput.bind(access,holder,"TEST",original));
        assertSame(original,ReturnPlanningInput.read(access,holder,"LOCAL","COMMAND",original));
    }
    @Test void reversePlanningBindsOnlyTheApprovedExactSetInCanonicalOrder() throws Exception {
        var access=mock(StationSorting.Access.class);var plan=planning();
        when(access.returnPlan(holder)).thenReturn(plan);
        var original=Map.of("key",UUID.randomUUID());
        var bound=JsonMapper.builder().build().valueToTree(ReturnPlanningInput.bind(access,holder,"TEST",original));
        assertEquals(original.get("key").toString(),bound.path("key").asString());
        var stored=bound.path("returnPlan");
        assertEquals(selected.action().toString(),stored.path("actionId").asString());
        assertEquals(2,stored.path("revision").asInt());assertEquals(2,stored.path("expected").size());
        for(int i=0;i<2;i++) {
            var expected=plan.handbacks().get(i);var row=stored.path("expected").get(i);
            assertEquals(expected.parcel().parcelId().toString(),row.path("parcelId").asString());
            assertEquals(expected.designation().id().toString(),row.path("designationId").asString());
            assertEquals(expected.receiptId().toString(),row.path("receiptId").asString());
        }
        assertFalse(original.containsKey("returnPlan"));assertFalse(holder.isRollbackOnly());

        var planner=mock(com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess.class);
        when(planner.accountId()).thenReturn(subject.account());
        when(planner.sessionId()).thenReturn(subject.session());
        when(planner.securityVersion()).thenReturn(subject.securityVersion());
        when(planner.requestId()).thenReturn(UUID.randomUUID());
        response="true";
        JdbcStationHandbackRecovery.requireReturnPlanning(source,enabled::get,planner,selected.station(),plan);
        verify(query).setString(5,"T14_PLAN");
        var input=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(query).setString(eq(6),input.capture());
        var json=JsonMapper.builder().build();
        assertEquals(json.readTree(stored.toString()),json.readTree(input.getValue()));
        // SQL owns the retained duty/session check after the public admission expires.
        doThrow(new SecurityException("EXPIRED_CALLBACK")).when(planner).requireCurrent(any());
        for(var sync:TransactionSynchronizationManager.getSynchronizations())sync.beforeCommit(false);
        response="false";
        for(var sync:TransactionSynchronizationManager.getSynchronizations())
            assertThrows(IllegalStateException.class,()->sync.beforeCommit(false));
        clearInvocations(query);enabled.set(false);
        assertThrows(IllegalStateException.class,()->JdbcStationHandbackRecovery.requireReturnPlanning(
                source,enabled::get,planner,selected.station(),plan));
        verifyNoInteractions(query);assertTrue(holder.isRollbackOnly());
    }
    @Test void reversePlanningRejectsIncompleteDuplicateAndWrongShipmentProofs() {
        var plan=planning();var first=plan.handbacks().getFirst();
        assertThrows(IllegalArgumentException.class,()->new StationSorting.ReturnPlan(plan.selected(),List.of(first)));
        assertThrows(IllegalArgumentException.class,()->new StationSorting.ReturnPlan(plan.selected(),List.of(first,first)));
        var wrong=new ReturnRoutingReads.Handback(new Binding(first.parcel().parcelId(),UUID.randomUUID()),first.designation(),first.receiptId());
        assertThrows(IllegalArgumentException.class,()->new StationSorting.ReturnPlan(plan.selected(),List.of(wrong,plan.handbacks().getLast())));
    }
    @Test void returnPlanningMetadataIsTestOnlyAndAbsentFromOrdinaryReads() throws Exception {
        var legacy=mock(com.elogistic.backend.dispatch.api.StationHandbackReads.class,CALLS_REAL_METHODS);
        assertThrows(IllegalStateException.class,()->legacy.requireReturnPlanning(holder,planning()));
        var access=mock(StationSorting.Access.class);when(access.returnPlan(holder)).thenReturn(planning());
        var input=Map.of("key",UUID.randomUUID());
        assertSame(input,ReturnPlanningInput.read(access,holder,"TEST","DETAIL",input));
        verify(access,never()).returnPlan(any());
        assertThrows(SecurityException.class,()->ReturnPlanningInput.bind(access,holder,"LOCAL",input));
        assertThrows(SecurityException.class,()->ReturnPlanningInput.bind(access,holder,"TEST",Map.of("returnPlan",Map.of())));
        assertTrue(holder.isRollbackOnly());

        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        when(access.accountId()).thenReturn(subject.account());when(access.sessionId()).thenReturn(subject.session());
        when(access.securityVersion()).thenReturn(subject.securityVersion());when(access.requestId()).thenReturn(UUID.randomUUID());
        var privateFailure=new SQLException("PRIVATE_SOURCE_DIAGNOSTIC","XX000");
        when(query.executeQuery()).thenThrow(privateFailure);
        var result=assertThrows(StationSorting.Failure.class,()->new JdbcStationSorting(source,true,"TEST").current(access,selected.station(),parcel));
        assertEquals(StationSorting.Code.SORTING_UNAVAILABLE,result.code());assertEquals("SORTING_UNAVAILABLE",result.getMessage());
        assertSame(privateFailure,result.getCause().getCause());
    }
}
