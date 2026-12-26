package com.elogistic.backend.merchant.internal.infrastructure;

import com.elogistic.backend.merchant.api.customer.ReturnRecipientMandates;
import java.sql.*;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Issued-view/transaction tests; rows are component fixtures, not an approved physical Return. */
class ReturnRecipientMandateTests {
    private final UUID account=UUID.randomUUID(), mandate=UUID.randomUUID(), membership=UUID.randomUUID();
    private final ReturnRecipientMandates.Selection selection=new ReturnRecipientMandates.Selection(
            account,membership,UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),2);
    private final AtomicBoolean enabled=new AtomicBoolean(true), authorized=new AtomicBoolean(true);
    private final AtomicBoolean callbackOpen=new AtomicBoolean(true);
    private final Instant expires=Instant.now().plusSeconds(600);
    private DataSource source;
    private Connection connection;
    private ConnectionHolder holder;
    private JdbcReturnRecipientMandates provider;
    private ReturnRecipientMandates.Access access;

    @BeforeEach void setup() throws Exception {
        source=mock(DataSource.class); connection=mock(Connection.class);
        when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        var lock=mock(Statement.class);when(connection.createStatement()).thenReturn(lock);
        var locked=mock(ResultSet.class);when(lock.executeQuery(anyString())).thenReturn(locked);
        when(locked.next()).thenReturn(true,false);
        when(locked.getMetaData()).thenReturn(mock(ResultSetMetaData.class));
        var query=mock(PreparedStatement.class);when(connection.prepareStatement(anyString())).thenReturn(query);
        when(query.executeQuery()).thenAnswer(invocation->{
            var rows=mock(ResultSet.class);when(rows.next()).thenReturn(true,false);
            when(rows.getObject(1,UUID.class)).thenReturn(mandate);
            when(rows.getLong(2)).thenReturn(1L);when(rows.getObject(3,UUID.class)).thenReturn(membership);
            when(rows.getTimestamp(4)).thenReturn(Timestamp.from(expires));
            return rows;
        });
        holder=new ConnectionHolder(connection);
        TransactionSynchronizationManager.bindResource(source,holder);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        provider=new JdbcReturnRecipientMandates(source,"TEST",enabled::get);
        access=new ReturnRecipientMandates.Access() {
            public UUID accountId() { return account; }
            public void requireCurrent(Object resource,ReturnRecipientMandates.Selection expected) {
                assertSame(holder,resource);assertEquals(selection,expected);
                if (!callbackOpen.get()) throw new IllegalStateException("PUBLIC_ADMISSION_CLOSED");
                if (!authorized.get()) throw new SecurityException("REVOKED");
            }
        };
    }
    @AfterEach void cleanup() {
        if (source!=null && TransactionSynchronizationManager.hasResource(source)) TransactionSynchronizationManager.unbindResource(source);
        TransactionSynchronizationManager.clear();
    }
    @Test void currentExactMandateHasNoRoleFallbackAndViewExpires() {
        var captured=new AtomicReference<ReturnRecipientMandates.View>();
        var result=provider.withCurrent(access,selection,view->{captured.set(view);return view.requireCurrent(holder);});
        assertEquals(mandate,result.id());assertEquals(membership,result.membershipId());
        assertThrows(IllegalStateException.class,()->captured.get().requireCurrent(holder));
        assertFalse(result.toString().contains(membership.toString()));
    }
    @Test void currentAuthorizationRemainsRequiredAtCommit() {
        // Model the owning Identity issuer's private guard independently of its public callback.
        TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (!authorized.get()) throw new SecurityException("REVOKED");
            }
        });
        provider.withCurrent(access,selection,view->view.requireCurrent(holder));
        callbackOpen.set(false);
        var checks=TransactionSynchronizationManager.getSynchronizations();assertEquals(2,checks.size());
        checks.forEach(check->check.beforeCommit(false));
        authorized.set(false);
        assertThrows(SecurityException.class,()->checks.getFirst().beforeCommit(false));
        assertDoesNotThrow(()->checks.getLast().beforeCommit(false));
    }
    @Test void disabledProviderFailsBeforeLookup() throws Exception {
        enabled.set(false);
        assertThrows(IllegalStateException.class,()->provider.withCurrent(access,selection,v->null));
        verify(connection,never()).prepareStatement(anyString());
    }
    @Test void wrongAuthenticatedAccountCannotSelectAnotherRecipient() throws Exception {
        var wrong=new ReturnRecipientMandates.Selection(UUID.randomUUID(),selection.membershipId(),selection.organizationId(),
                selection.facilityId(),selection.shipmentId(),selection.actionId(),2);
        assertThrows(IllegalStateException.class,()->provider.withCurrent(access,wrong,v->null));
        verify(connection,never()).prepareStatement(anyString());
    }
    @Test void callerCannotSubstituteTransactionOrEscapeWithAuthority() {
        assertThrows(IllegalStateException.class,()->provider.withCurrent(access,selection,v->v.requireCurrent(new Object())));
        assertTrue(holder.isRollbackOnly());
    }
    @Test void currentMandateChangeBeforeCommitFailsClosed() throws Exception {
        provider.withCurrent(access,selection,v->v.requireCurrent(holder));
        var query=mock(PreparedStatement.class);when(connection.prepareStatement(anyString())).thenReturn(query);
        var empty=mock(ResultSet.class);when(query.executeQuery()).thenReturn(empty);
        assertThrows(IllegalStateException.class,()->TransactionSynchronizationManager.getSynchronizations().getFirst().beforeCommit(false));
    }
    @Test void nonTestAndUnapprovedDecisionAreRejected() {
        assertThrows(IllegalStateException.class,()->new JdbcReturnRecipientMandates(source,"LOCAL",()->true));
        assertThrows(IllegalArgumentException.class,()->new ReturnRecipientMandates.Selection(account,membership,
                selection.organizationId(),selection.facilityId(),selection.shipmentId(),selection.actionId(),1));
    }
}
