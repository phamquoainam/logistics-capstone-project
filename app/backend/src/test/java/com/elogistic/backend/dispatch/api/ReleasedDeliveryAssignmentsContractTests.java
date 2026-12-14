package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationDeliveryRelease;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReleasedDeliveryAssignmentsContractTests {
    private final UUID id=UUID.randomUUID(),site=UUID.randomUUID(),courier=UUID.randomUUID(),movement=UUID.randomUUID();
    @Test void completeCurrentVersionsAreImmutableAndCannotBeAnAssignmentTimeObservation(){
        var items=new ArrayList<DeliveryAssignments.Item>();
        for(int i=1;i<=201;i++)items.add(new DeliveryAssignments.Item(new StationParcelReads.Binding(new UUID(0,i),UUID.randomUUID()),6));
        var value=new ReleasedDeliveryAssignments.Snapshot(new StationDeliveryRelease.Reference(id,1),site,courier,movement,Instant.now(),items);
        items.clear();assertEquals(201,value.items().size());assertThrows(UnsupportedOperationException.class,()->value.items().clear());
        assertThrows(StationDeliveryRelease.Failure.class,()->new ReleasedDeliveryAssignments.Snapshot(value.reference(),site,courier,movement,Instant.now(),List.of()));
        assertThrows(StationDeliveryRelease.Failure.class,()->new ReleasedDeliveryAssignments.Snapshot(value.reference(),site,courier,movement,Instant.now(),List.of(value.items().getFirst(),value.items().getFirst())));
        assertThrows(StationDeliveryRelease.Failure.class,()->new ReleasedDeliveryAssignments.Snapshot(value.reference(),site,courier,movement,Instant.now(),List.of(new DeliveryAssignments.Item(value.items().getFirst().binding(),1))));
    }
    @Test void defaultOffProofCannotOpenConnectionOrNativeDisclosure(){
        var source=mock(DataSource.class);var access=mock(ReleasedDeliveryAssignments.CourierAccess.class);
        var adapter=new JdbcStationDeliveryRelease(source,"TEST",()->false);
        var error=assertThrows(StationDeliveryRelease.Failure.class,()->adapter.withCurrent(access,new StationDeliveryRelease.Reference(id,1),new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID()),view->view.snapshot()));
        assertEquals(StationDeliveryRelease.Code.RELEASE_UNAVAILABLE,error.code());verifyNoInteractions(source,access);
    }
    @Test void immutableSnapshotNeverContainsTerminalOrPodWriteAuthority(){
        assertEquals(Set.of("reference","siteId","courierId","movementId","releasedAt","items"),Arrays.stream(ReleasedDeliveryAssignments.Snapshot.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of("snapshot","binding","requireCurrent","requireReleased"),Arrays.stream(ReleasedDeliveryAssignments.View.class.getDeclaredMethods()).map(java.lang.reflect.Method::getName).collect(java.util.stream.Collectors.toSet()));
    }
    @Test void issuedProofRejectsAnotherThreadAndEscapedCallbackBeforeAnyNewQuery() throws Exception {
        var source=mock(DataSource.class);var connection=mock(java.sql.Connection.class);var statement=mock(java.sql.PreparedStatement.class);
        when(connection.getAutoCommit()).thenReturn(false);when(connection.getTransactionIsolation()).thenReturn(java.sql.Connection.TRANSACTION_READ_COMMITTED);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        UUID parcel=UUID.randomUUID(),shipment=UUID.randomUUID();var binding=new StationParcelReads.Binding(parcel,shipment);
        String json="{\"snapshot\":{\"reference\":{\"assignmentId\":\""+id+"\",\"assignmentVersion\":1},\"siteId\":\""+site+"\",\"courierId\":\""+courier+"\",\"movementId\":\""+movement+"\",\"releasedAt\":\"2026-12-06T00:00:00Z\",\"items\":[{\"binding\":{\"parcelId\":\""+parcel+"\",\"shipmentId\":\""+shipment+"\"},\"custodyVersion\":6}]},\"authorityFingerprint\":\""+"a".repeat(64)+"\"}";
        when(statement.executeQuery()).thenAnswer(invocation->{
            var rows=mock(java.sql.ResultSet.class);var metadata=mock(java.sql.ResultSetMetaData.class);
            when(rows.next()).thenReturn(true,false);when(rows.getMetaData()).thenReturn(metadata);when(metadata.getColumnCount()).thenReturn(1);when(rows.getString(1)).thenReturn(json);return rows;
        });
        var access=mock(ReleasedDeliveryAssignments.CourierAccess.class);when(access.accountId()).thenReturn(courier);when(access.sessionId()).thenReturn(UUID.randomUUID());when(access.requestId()).thenReturn(UUID.randomUUID());when(access.securityVersion()).thenReturn(1L);
        org.springframework.transaction.support.TransactionSynchronizationManager.bindResource(source,new org.springframework.jdbc.datasource.ConnectionHolder(connection));
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        var escaped=new java.util.concurrent.atomic.AtomicReference<ReleasedDeliveryAssignments.View>();
        try {
            var adapter=new JdbcStationDeliveryRelease(source,"TEST",()->true);
            adapter.withCurrent(access,new StationDeliveryRelease.Reference(id,1),binding,view->{
                escaped.set(view);assertEquals(binding,view.binding());
                try(var executor=java.util.concurrent.Executors.newSingleThreadExecutor()){
                    var error=assertThrows(java.util.concurrent.ExecutionException.class,()->executor.submit(view::snapshot).get(3,java.util.concurrent.TimeUnit.SECONDS));
                    assertInstanceOf(StationDeliveryRelease.Failure.class,error.getCause());assertEquals(StationDeliveryRelease.Code.AUTHORITY_REQUIRED,((StationDeliveryRelease.Failure)error.getCause()).code());
                }return view.snapshot();
            });
            assertEquals(StationDeliveryRelease.Code.AUTHORITY_REQUIRED,assertThrows(StationDeliveryRelease.Failure.class,()->escaped.get().snapshot()).code());
        }finally{org.springframework.transaction.support.TransactionSynchronizationManager.unbindResource(source);org.springframework.transaction.support.TransactionSynchronizationManager.clear();}
    }

}
