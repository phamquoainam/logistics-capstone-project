package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Component input/lifetime boundaries only; fixtures never represent native proof. */
class LinehaulHandoverTests {
    private final DataSource source=mock(DataSource.class);
    private final UUID trip=UUID.randomUUID(),key=UUID.randomUUID(),site=UUID.randomUUID();
    private final LinehaulHandover.OpsAccess ops=mock(LinehaulHandover.OpsAccess.class);
    private final LinehaulHandover.CourierAccess courier=mock(LinehaulHandover.CourierAccess.class);
    @AfterEach void release(){
        if(TransactionSynchronizationManager.hasResource(source))TransactionSynchronizationManager.unbindResource(source);
        TransactionSynchronizationManager.clear();
    }
    private Connection admitted()throws Exception{
        var connection=mock(Connection.class);when(connection.getAutoCommit()).thenReturn(false);
        when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(connection));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        when(ops.accountId()).thenReturn(UUID.randomUUID());when(ops.sessionId()).thenReturn(UUID.randomUUID());
        when(ops.requestId()).thenReturn(UUID.randomUUID());when(ops.securityVersion()).thenReturn(1L);
        when(courier.accountId()).thenReturn(UUID.randomUUID());when(courier.sessionId()).thenReturn(UUID.randomUUID());
        when(courier.requestId()).thenReturn(UUID.randomUUID());when(courier.securityVersion()).thenReturn(1L);
        return connection;
    }
    private static void rejects(LinehaulPlanning.Code code,org.junit.jupiter.api.function.Executable work){
        assertEquals(code,assertThrows(LinehaulPlanning.Failure.class,work).code());
    }
    @Test void disabledAndForeignEnvironmentCannotOpenAnyConnection(){
        for(String mode:List.of("LOCAL","TEST","STAGING","PRODUCTION","DISABLED")){
            rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->new JdbcLinehaulHandover(source,false,mode).list(null,site,null,25));
            if(!Set.of("LOCAL","TEST").contains(mode))rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,
                ()->new JdbcLinehaulHandover(source,true,mode).courierList(null,null,25));
        }
        verifyNoInteractions(source,ops,courier);
    }
    @Test void physicalReadCommittedWritableNativeTransactionIsMandatory()throws Exception{
        var adapter=new JdbcLinehaulHandover(source,true,"TEST");
        rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->adapter.list(ops,site,null,25));
        rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->adapter.commandWithSource(ops,site,key,LinehaulHandover.Operation.CONFIRM,new LinehaulHandover.Command(trip,2,null,null),t->null,v->null));
        var connection=admitted();TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->adapter.list(ops,site,null,25));
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
        rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->adapter.courierList(courier,null,25));
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        when(connection.getAutoCommit()).thenReturn(true);
        rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->adapter.list(ops,site,null,25));
        verifyNoInteractions(source);verify(connection,never()).prepareStatement(anyString());
    }
    @Test void scannerCannotInjectMalformedSealOrArbitraryParcelLocator()throws Exception{
        var connection=admitted();var adapter=new JdbcLinehaulHandover(source,true,"TEST");
        for(String value:List.of("1","00000000-0000-0000-0000-000000000000","AAAAAAAA-AAAA-4AAA-8AAA-AAAAAAAAAAAA","AP-P-FAKE")){
            var command=new LinehaulHandover.Command(trip,2,new LinehaulHandover.Scan(LinehaulHandover.ScanKind.SEAL,value),null);
            rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->adapter.courierCommand(courier,key,LinehaulHandover.Operation.SCAN,command,v->null));
        }
        for(String value:List.of(trip.toString(),"AP-P-FAKE","AP-P-"+"A".repeat(32)," AP-P-"+"a".repeat(32))){
            var command=new LinehaulHandover.Command(trip,2,new LinehaulHandover.Scan(LinehaulHandover.ScanKind.PARCEL,value),null);
            rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->adapter.command(ops,site,key,LinehaulHandover.Operation.SCAN,command,null,v->null));
        }
        verify(connection,never()).prepareStatement(anyString());verifyNoInteractions(source);
    }
    @Test void driverConfirmationRequiresBothAttestationsAndOpsCannotSubmitDriverProof()throws Exception{
        var connection=admitted();var adapter=new JdbcLinehaulHandover(source,true,"TEST");
        for(var checklist:Arrays.asList(null,new LinehaulHandover.Checklist(false,true),new LinehaulHandover.Checklist(true,false))){
            var command=new LinehaulHandover.Command(trip,2,null,checklist);
            rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->adapter.courierCommand(courier,key,LinehaulHandover.Operation.CONFIRM,command,v->null));
        }
        var driverProof=new LinehaulHandover.Command(trip,2,null,new LinehaulHandover.Checklist(true,true));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->adapter.command(ops,site,key,LinehaulHandover.Operation.CONFIRM,driverProof,r->null,v->null));
        var confirmWithoutCoverage=new LinehaulHandover.Command(trip,2,null,null);
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->adapter.command(ops,site,key,LinehaulHandover.Operation.CONFIRM,confirmWithoutCoverage,null,v->null));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->adapter.commandWithSource(ops,site,key,LinehaulHandover.Operation.CONFIRM,confirmWithoutCoverage,null,v->null));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->adapter.commandWithSource(ops,site,key,LinehaulHandover.Operation.CONFIRM,driverProof,t->null,v->null));
        verify(connection,never()).prepareStatement(anyString());verifyNoInteractions(source);
    }
    @Test void unsafeVersionsKeysAndMissingCurrentNativeIdentityNeverReachOwnerSql()throws Exception{
        var connection=admitted();var adapter=new JdbcLinehaulHandover(source,true,"TEST");
        for(long version:List.of(-1L,0L,9007199254740991L,Long.MAX_VALUE)){
            var command=new LinehaulHandover.Command(trip,version,null,new LinehaulHandover.Checklist(true,true));
            rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->adapter.courierCommand(courier,key,LinehaulHandover.Operation.CONFIRM,command,v->null));
        }
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->adapter.courierRecover(courier,new UUID(0,0),v->null));
        when(courier.securityVersion()).thenReturn(0L);
        rejects(LinehaulPlanning.Code.AUTHORITY_REQUIRED,()->adapter.courierList(courier,null,25));
        verify(connection,never()).prepareStatement(anyString());verifyNoInteractions(source);
    }
    @Test void expiredOrEscapedNativeCallbackCannotBeReplacedByAccountIds()throws Exception{
        var connection=admitted();var adapter=new JdbcLinehaulHandover(source,true,"TEST");
        doThrow(new LinehaulPlanning.Failure(LinehaulPlanning.Code.SESSION_INVALID)).when(ops).requireCurrent(any());
        rejects(LinehaulPlanning.Code.SESSION_INVALID,()->adapter.list(ops,site,null,25));
        verify(ops,never()).accountId();verify(connection,never()).prepareStatement(anyString());verifyNoInteractions(source);
    }
}
