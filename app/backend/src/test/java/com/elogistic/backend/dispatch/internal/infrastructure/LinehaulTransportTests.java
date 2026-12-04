package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Adapter boundary fixtures only, not native departure/arrival acceptance. */
class LinehaulTransportTests {
    private final DataSource source=mock(DataSource.class);
    private final LinehaulTransport.Access access=mock(LinehaulTransport.Access.class);
    private final UUID trip=UUID.randomUUID(),key=UUID.randomUUID();
    @AfterEach void release(){if(TransactionSynchronizationManager.hasResource(source))TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.clear();}
    private static void rejects(LinehaulPlanning.Code code,org.junit.jupiter.api.function.Executable work){assertEquals(code,assertThrows(LinehaulPlanning.Failure.class,work).code());}
    private Connection nativeResource()throws Exception{
        var c=mock(Connection.class);when(c.getAutoCommit()).thenReturn(false);when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(c));TransactionSynchronizationManager.setActualTransactionActive(true);TransactionSynchronizationManager.initSynchronization();TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        when(access.accountId()).thenReturn(UUID.randomUUID());when(access.sessionId()).thenReturn(UUID.randomUUID());when(access.requestId()).thenReturn(UUID.randomUUID());when(access.securityVersion()).thenReturn(1L);return c;
    }
    @Test void defaultOffAndNonapprovedEnvironmentCannotOpenAnyConnection(){
        for(String mode:List.of("LOCAL","TEST","STAGING","PRODUCTION","DISABLED")){
            rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->new JdbcLinehaulTransport(source,false,mode).list(null,null,50));
            if(!Set.of("LOCAL","TEST").contains(mode))rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->new JdbcLinehaulTransport(source,true,mode).detail(null,trip,v->null));
        }verifyNoInteractions(source,access);
    }
    @Test void actualWritableReadCommittedPhysicalResourceAndSynchronizationAreMandatory()throws Exception{
        var port=new JdbcLinehaulTransport(source,true,"TEST");rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.list(access,null,50));
        var c=nativeResource();TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.list(access,null,50));TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        when(c.isReadOnly()).thenReturn(true);rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.list(access,null,50));when(c.isReadOnly()).thenReturn(false);
        when(c.getAutoCommit()).thenReturn(true);rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.list(access,null,50));when(c.getAutoCommit()).thenReturn(false);
        when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_REPEATABLE_READ);rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.list(access,null,50));when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        TransactionSynchronizationManager.clearSynchronization();rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.list(access,null,50));verify(c,never()).prepareStatement(anyString());verifyNoInteractions(source,access);
    }
    @Test void onlyCurrentAdmittedDriverIdentifiersReachTheOwner()throws Exception{
        var c=nativeResource();var port=new JdbcLinehaulTransport(source,true,"TEST");
        doThrow(new LinehaulPlanning.Failure(LinehaulPlanning.Code.SESSION_INVALID)).when(access).requireCurrent(any());rejects(LinehaulPlanning.Code.SESSION_INVALID,()->port.list(access,null,50));verify(access,never()).accountId();verify(c,never()).prepareStatement(anyString());
    }
    @Test void absentIdentityCannotBeSubstitutedByTripOrOperationKey()throws Exception{
        var c=nativeResource();var port=new JdbcLinehaulTransport(source,true,"TEST");when(access.securityVersion()).thenReturn(0L);rejects(LinehaulPlanning.Code.AUTHORITY_REQUIRED,()->port.command(access,key,LinehaulTransport.Operation.DEPART,new LinehaulTransport.Command(trip,3),v->null));verify(c,never()).prepareStatement(anyString());
    }
    @Test void malformedIdentifiersVersionsAndOperationsAreRejectedBeforeOwnerSql()throws Exception{
        var c=nativeResource();var port=new JdbcLinehaulTransport(source,true,"TEST");
        for(long version:List.of(-1L,0L,9007199254740991L,Long.MAX_VALUE))rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.command(access,key,LinehaulTransport.Operation.DEPART,new LinehaulTransport.Command(trip,version),v->null));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.command(access,new UUID(0,0),LinehaulTransport.Operation.ARRIVE,new LinehaulTransport.Command(trip,4),v->null));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.command(access,key,null,new LinehaulTransport.Command(trip,3),v->null));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.recover(access,new UUID(0,0),v->null));rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.detail(access,null,v->null));verify(c,never()).prepareStatement(anyString());
    }
    @Test void transportInputsCannotAuthorActorTimeHolderOrReceivingFacts(){
        assertEquals(Set.of("tripId","expectedVersion"),Arrays.stream(LinehaulTransport.Command.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of("DEPART","ARRIVE"),Arrays.stream(LinehaulTransport.Operation.values()).map(Enum::name).collect(java.util.stream.Collectors.toSet()));verifyNoInteractions(source,access);
    }
    @Test void listBoundsStayFiniteAndRejectZeroCursor()throws Exception{
        var c=nativeResource();var port=new JdbcLinehaulTransport(source,true,"TEST");
        for(int limit:List.of(-1,0,51,Integer.MAX_VALUE))rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.list(access,null,limit));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.list(access,new UUID(0,0),50));verify(c,never()).prepareStatement(anyString());
    }
}
