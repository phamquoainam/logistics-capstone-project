package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Physical SQL/admission fixtures; genuine native PostgreSQL case remains mandatory. */
class DeliveryAssignmentCandidatesTests {
    private static final UUID ACTOR=UUID.randomUUID(),SESSION=UUID.randomUUID(),SITE=UUID.randomUUID(),CANDIDATE=UUID.randomUUID();
    private static final class Holder extends ConnectionHolder { Holder(Connection c){super(c);}void replace(Connection c){setConnection(c);} }
    private static final class Scope implements AutoCloseable {
        final DataSource source=mock(DataSource.class);
        final Connection connection=mock(Connection.class),replacement=mock(Connection.class);
        final Holder holder=new Holder(connection);
        boolean enabled=true,live=true;
        String payload="{\"items\":[{\"accountId\":\""+CANDIDATE+"\",\"displayName\":\"Synthetic Courier\"}],\"nextAfter\":null}";
        Scope()throws Exception{
            configure(connection);configure(replacement);
            TransactionSynchronizationManager.setActualTransactionActive(true);TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
            TransactionSynchronizationManager.initSynchronization();TransactionSynchronizationManager.bindResource(source,holder);
        }
        private void configure(Connection c)throws Exception{
            when(c.getAutoCommit()).thenReturn(false);when(c.isReadOnly()).thenReturn(false);when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
            var database=mock(DatabaseMetaData.class);when(c.getMetaData()).thenReturn(database);when(database.getDatabaseProductName()).thenReturn("PostgreSQL");when(database.getDriverName()).thenReturn("PostgreSQL JDBC");
            when(c.prepareStatement(anyString())).thenAnswer(call->{var statement=mock(PreparedStatement.class);when(statement.getConnection()).thenReturn(c);when(statement.executeQuery()).thenAnswer(q->{var rows=mock(ResultSet.class);var columns=mock(ResultSetMetaData.class);when(columns.getColumnCount()).thenReturn(1);when(rows.getMetaData()).thenReturn(columns);when(rows.next()).thenReturn(true,false);when(rows.getString(1)).thenAnswer(r->payload);return rows;});return statement;});
        }
        final DeliveryAssignments.OpsAccess access=new DeliveryAssignments.OpsAccess(){
            public UUID accountId(){return ACTOR;}public UUID sessionId(){return SESSION;}public long securityVersion(){return 7;}public UUID requestId(){return UUID.randomUUID();}
            public void requireCurrent(Object actual){assertTrue(live,"PUBLIC_NATIVE_CALLBACK_MUST_NOT_ESCAPE");assertSame(holder,actual);}
        };
        JdbcDeliveryAssignmentCandidates reader(){return new JdbcDeliveryAssignmentCandidates(source,"TEST",()->enabled);}
        DeliveryAssignmentCandidates.Page read(){return reader().list(access,SITE,null,25);}
        void commit(){for(var synchronization:TransactionSynchronizationManager.getSynchronizations())synchronization.beforeCommit(false);}
        public void close(){TransactionSynchronizationManager.unbindResourceIfPossible(source);TransactionSynchronizationManager.clearSynchronization();TransactionSynchronizationManager.setActualTransactionActive(false);TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);}
    }
    @Test void disabledAndUnsupportedEnvironmentNeverAcquireConnection(){
        var source=mock(DataSource.class);var access=mock(DeliveryAssignments.OpsAccess.class);
        for(String environment:List.of("TEST","PRODUCTION")){
            assertThrows(DeliveryAssignments.Failure.class,()->new JdbcDeliveryAssignmentCandidates(source,environment,()->false).list(access,SITE,null,25));
        }
        assertThrows(DeliveryAssignments.Failure.class,()->new JdbcDeliveryAssignmentCandidates(source,"PRODUCTION",()->true).list(access,SITE,null,25));
        verifyNoInteractions(source,access);
    }
    @Test void originalPhysicalConnectionAndResourceRemainMandatoryThroughCommit()throws Exception{
        try(var scope=new Scope()){scope.read();scope.holder.replace(scope.replacement);assertThrows(DeliveryAssignments.Failure.class,scope::commit);}
        try(var scope=new Scope()){scope.read();TransactionSynchronizationManager.unbindResource(scope.source);TransactionSynchronizationManager.bindResource(scope.source,new Holder(scope.connection));assertThrows(DeliveryAssignments.Failure.class,scope::commit);}
    }
    @Test void privateCommitDoesNotCallExpiredPublicNativeContextAndPolicyLossDenies()throws Exception{
        try(var scope=new Scope()){assertEquals(CANDIDATE,scope.read().items().getFirst().accountId());scope.live=false;assertDoesNotThrow(scope::commit);}
        try(var scope=new Scope()){scope.read();scope.enabled=false;assertThrows(DeliveryAssignments.Failure.class,scope::commit);}
    }
    @Test void changedPagePrivacyFieldsAndInvalidCursorCannotBecomeAcceptedProjection()throws Exception{
        try(var scope=new Scope()){scope.read();scope.payload="{\"items\":[],\"nextAfter\":null}";assertThrows(DeliveryAssignments.Failure.class,scope::commit);}
        try(var scope=new Scope()){scope.payload=scope.payload.replace("\"displayName\":","\"email\":\"forbidden@example.invalid\",\"displayName\":");assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE,assertThrows(DeliveryAssignments.Failure.class,scope::read).code());}
        try(var scope=new Scope()){scope.payload="{\"items\":[],\"nextAfter\":\""+CANDIDATE+"\"}";assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE,assertThrows(DeliveryAssignments.Failure.class,scope::read).code());}
    }
    @Test void privateCommitCannotMoveToAnotherThread()throws Exception{
        try(var scope=new Scope();var pool=Executors.newSingleThreadExecutor()){
            scope.read();var check=TransactionSynchronizationManager.getSynchronizations().getFirst();
            var thrown=pool.submit(()->assertThrows(DeliveryAssignments.Failure.class,()->check.beforeCommit(false))).get(5,TimeUnit.SECONDS);
            assertNotNull(thrown);
        }
    }
}
