package com.elogistic.backend.orders.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.sql.*;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** SQL/admission fixtures only. Actual original Booking/FK/rollback is covered by PG cases. */
class TerminalDeliveryBookingProofTests {
    private static final UUID SHIPMENT=UUID.randomUUID(),OPERATION=UUID.randomUUID(),SOURCE=UUID.randomUUID();
    private static final List<StationParcelReads.Binding> BINDINGS=List.of(
        new StationParcelReads.Binding(UUID.randomUUID(),SHIPMENT),new StationParcelReads.Binding(UUID.randomUUID(),SHIPMENT));
    private static final class IssuedHolder extends ConnectionHolder {
        IssuedHolder(Connection connection){super(connection);}
        void replace(Connection connection){setConnection(connection);}
    }
    private static final class Scope implements AutoCloseable {
        final DataSource source=mock(DataSource.class);final Connection connection=mock(Connection.class);
        final Connection replacement=mock(Connection.class);
        final IssuedHolder holder=new IssuedHolder(connection);final AtomicBoolean enabled=new AtomicBoolean(true);
        final AtomicInteger inserted=new AtomicInteger();
        final AtomicLong terminalRevision=new AtomicLong(1);
        Scope() throws Exception {
            configure(connection);configure(replacement);
            TransactionSynchronizationManager.setActualTransactionActive(true);TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
            TransactionSynchronizationManager.initSynchronization();TransactionSynchronizationManager.bindResource(source,holder);
        }
        private void configure(Connection connection) throws Exception {
            when(connection.getAutoCommit()).thenReturn(false);when(connection.isReadOnly()).thenReturn(false);
            when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
            when(connection.prepareStatement(anyString())).thenAnswer(call->{
                String sql=call.getArgument(0);var ps=mock(PreparedStatement.class);
                when(ps.executeQuery()).thenAnswer(unused->rows(sql));
                when(ps.executeUpdate()).thenAnswer(unused->{inserted.incrementAndGet();return 1;});return ps;
            });
            when(connection.createStatement()).thenAnswer(call->{var statement=mock(Statement.class);
                when(statement.executeQuery(anyString())).thenAnswer(query->rows(query.getArgument(0)));return statement;});
        }
        private ResultSet rows(String sql) throws Exception {
            var row=mock(ResultSet.class);
            if(sql.contains("WHERE FALSE")){when(row.next()).thenReturn(false);return row;}
            if(sql.startsWith("SELECT reference,revision")){
                when(row.next()).thenReturn(true,false);when(row.getObject(1,UUID.class)).thenReturn(SOURCE);when(row.getLong(2)).thenReturn(1L);return row;
            }
            if(sql.startsWith("SELECT p.id,p.shipment_id")){
                var index=new AtomicInteger(-1);when(row.next()).thenAnswer(unused->index.incrementAndGet()<BINDINGS.size());
                when(row.getObject(anyInt(),eq(UUID.class))).thenAnswer(call->call.<Integer>getArgument(0)==1?BINDINGS.get(index.get()).parcelId():SHIPMENT);return row;
            }
            if(sql.startsWith("SELECT observation")){when(row.next()).thenReturn(true,false);when(row.getString(1)).thenReturn("NONE");when(row.getLong(2)).thenAnswer(unused->terminalRevision.get());return row;}
            if(sql.contains("pg_advisory_xact_lock")){when(row.next()).thenReturn(true,false);return row;}
            throw new AssertionError("Unexpected fixture SQL shape");
        }
        JdbcTerminalDeliveryFacts port(){return new JdbcTerminalDeliveryFacts(source,"TEST",enabled::get);}
        public void close(){TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.clearSynchronization();TransactionSynchronizationManager.setActualTransactionActive(false);TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);}
    }
    @Test void originalBookingViewKeepsImmutableExactSetAndExpires() throws Exception {
        try(var scope=new Scope()){
            var escaped=new AtomicReference<TerminalDeliveryFacts.BookingView>();
            scope.port().initializeFresh(SHIPMENT,OPERATION,view->{
                escaped.set(view);view.requireCurrent(scope.holder);assertEquals(SHIPMENT,view.shipmentId());assertEquals(OPERATION,view.operationKey());assertEquals(BINDINGS,view.bindings());
                assertThrows(UnsupportedOperationException.class,()->view.bindings().clear());
                assertThrows(IllegalStateException.class,()->view.requireCurrent(new Object()));
                var failure=new AtomicReference<Throwable>();var other=new Thread(()->{try{view.bindings();}catch(Throwable error){failure.set(error);}});
                other.start();try{other.join();}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError(interrupted);}
                assertInstanceOf(IllegalStateException.class,failure.get());
            });
            assertEquals(2,scope.inserted.get());assertThrows(IllegalStateException.class,()->escaped.get().bindings());
        }
    }
    @Test void privateCommitCheckSurvivesCallbackExpiryAndRejectsPolicyLoss() throws Exception {
        try(var scope=new Scope()){
            scope.port().initializeFresh(SHIPMENT,OPERATION,view->assertEquals(BINDINGS,view.bindings()));
            var checks=TransactionSynchronizationManager.getSynchronizations();assertEquals(1,checks.size());
            assertDoesNotThrow(()->checks.getFirst().beforeCommit(false));
            scope.enabled.set(false);assertThrows(IllegalStateException.class,()->checks.getFirst().beforeCommit(false));
            scope.enabled.set(true);assertDoesNotThrow(()->checks.getFirst().beforeCommit(false));
            // The same holder cannot substitute a different physical connection,
            // even when that connection returns equivalent fixture metadata.
            scope.holder.replace(scope.replacement);
            assertThrows(IllegalStateException.class,()->checks.getFirst().beforeCommit(false));
        }
    }

    @Test void nonInitialNoneRevisionCannotAuthorizeFreshBookingViewOrCommit()throws Exception{
        try(var scope=new Scope()){
            scope.port().initializeFresh(SHIPMENT,OPERATION,view->view.requireCurrent(scope.holder));
            var commit=TransactionSynchronizationManager.getSynchronizations().getFirst();
            for(long revision:new long[]{0,2}){
                scope.terminalRevision.set(revision);assertThrows(IllegalStateException.class,()->commit.beforeCommit(false));
            }
            scope.terminalRevision.set(1);assertDoesNotThrow(()->commit.beforeCommit(false));assertEquals(2,scope.inserted.get());
        }
    }
}
