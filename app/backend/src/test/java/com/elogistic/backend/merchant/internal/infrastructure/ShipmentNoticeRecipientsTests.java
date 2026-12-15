package com.elogistic.backend.merchant.internal.infrastructure;

import com.elogistic.backend.merchant.api.customer.*;
import java.util.*;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Isolated metadata/workspace fixtures, not genuine Merchant/Identity authority. */
class ShipmentNoticeRecipientsTests {
    JdbcDataSource source;TransactionTemplate tx;JdbcShipmentNoticeRecipients recipients;
    final UUID org=UUID.randomUUID(),member=UUID.randomUUID(),owner=UUID.randomUUID();boolean current=true;
    final BusinessWorkspaces workspaces=mock(BusinessWorkspaces.class);
    final ShipmentNoticeRecipients.Access proof=new ShipmentNoticeRecipients.Access(){
        public void requireCurrent(Object resource,UUID organization){assertSame(TransactionSynchronizationManager.getResource(source),resource);if(!current||!org.equals(organization))throw new ShipmentNoticeRecipients.Unavailable();}
        public boolean eligibleAccount(UUID account){requireCurrent(TransactionSynchronizationManager.getResource(source),org);return owner.equals(account);}
    };
    @BeforeEach void setup(){
        source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1");var jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA merchant");jdbc.execute("CREATE TABLE merchant.organization(id UUID PRIMARY KEY,environment TEXT,state TEXT,initial_owner_membership_id UUID)");
        jdbc.execute("CREATE TABLE merchant.membership(id UUID PRIMARY KEY,organization_id UUID,account_id UUID,state TEXT,role TEXT)");
        jdbc.update("INSERT INTO merchant.organization VALUES(?,'TEST','SUSPENDED',?)",org,member);jdbc.update("INSERT INTO merchant.membership VALUES(?,?,?,'REVOKED','OWNER')",member,org,owner);
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        recipients=new JdbcShipmentNoticeRecipients(source,workspaces,true,"TEST");
    }
    @Test void immutableInitialOwnerDiscoverySurvivesRevocationButCannotAuthorizeCurrentBusinessRead(){
        doThrow(new BusinessWorkspaces.Failure("BUSINESS_CONTEXT_UNAVAILABLE")).when(workspaces).inOrganization(any(),eq(org),any());
        tx.execute(s->{assertEquals(Optional.of(owner),recipients.initialOwnerReference(proof,org));assertFalse(recipients.current(proof,org,owner,null));return null;});
        verify(workspaces).inOrganization(any(),eq(org),any());

        // One synchronous workspace authorization may ask repeatedly about
        // the same locked context. Never repeat the entire Orders graph for
        // each of these internal uses or carry the proof into another check.
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        var retained = new java.util.concurrent.atomic.AtomicReference<BusinessWorkspaces.Access>();
        var counted = new ShipmentNoticeRecipients.Access() {
            public void requireCurrent(Object resource, UUID organization) {
                checks.incrementAndGet();
                proof.requireCurrent(resource, organization);
            }
            public boolean eligibleAccount(UUID account) { return proof.eligibleAccount(account); }
        };
        var scope = mock(BusinessWorkspaces.Scope.class);
        var facility = UUID.randomUUID();
        when(scope.permits("shipment.draft.read", facility)).thenReturn(true);
        doAnswer(invocation -> {
            BusinessWorkspaces.Access read = invocation.getArgument(0);
            retained.set(read);
            assertEquals(owner, read.accountId());
            assertTrue(read.eligibleAccount(owner));
            int before = checks.get();
            for (int i = 0; i < 16; i++) read.requireCurrent();
            assertEquals(before, checks.get(), "Nested workspace checks repeated the source read");
            assertThrows(ShipmentNoticeRecipients.Unavailable.class, () -> read.eligibleAccount(UUID.randomUUID()));
            var other = new TransactionTemplate(tx.getTransactionManager());
            other.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            other.executeWithoutResult(status ->
                assertThrows(ShipmentNoticeRecipients.Unavailable.class, read::requireCurrent));
            assertEquals(owner, read.accountId());
            java.util.function.Function<BusinessWorkspaces.Scope,Boolean> work = invocation.getArgument(2);
            return work.apply(scope);
        }).when(workspaces).inOrganization(any(), eq(org), any());
        tx.executeWithoutResult(status -> {
            assertTrue(recipients.current(counted, org, owner, facility));
            assertThrows(ShipmentNoticeRecipients.Unavailable.class, retained.get()::requireCurrent);
            assertThrows(ShipmentNoticeRecipients.Unavailable.class, retained.get()::accountId);
            assertThrows(ShipmentNoticeRecipients.Unavailable.class, () -> retained.get().eligibleAccount(owner));
        });
        verify(scope).requireInitialOwner();
        verify(scope).requireActiveFacility(facility);
        verify(scope).permits("shipment.draft.read", facility);
        verify(scope).requireCurrent();
        // A late loss of source authority invalidates even a positive decision.
        doAnswer(invocation -> {
            retained.set(invocation.getArgument(0));
            java.util.function.Function<BusinessWorkspaces.Scope,Boolean> work = invocation.getArgument(2);
            boolean allowed = work.apply(scope);
            current = false;
            return allowed;
        }).when(workspaces).inOrganization(any(), eq(org), any());
        tx.executeWithoutResult(status -> {
            assertThrows(ShipmentNoticeRecipients.Unavailable.class,
                () -> recipients.current(counted, org, owner, facility));
            current = true;
            assertThrows(ShipmentNoticeRecipients.Unavailable.class, retained.get()::requireCurrent);
        });
    }
    @Test void discoveryStillRequiresExactGenuineSourceScopeAndTheActualPhysicalTransaction(){
        assertThrows(ShipmentNoticeRecipients.Unavailable.class,()->recipients.initialOwnerReference(proof,org));
        current=false;assertThrows(ShipmentNoticeRecipients.Unavailable.class,()->tx.execute(s->recipients.initialOwnerReference(proof,org)));
        current=true;assertThrows(ShipmentNoticeRecipients.Unavailable.class,()->tx.execute(s->recipients.initialOwnerReference(proof,UUID.randomUUID())));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);assertThrows(ShipmentNoticeRecipients.Unavailable.class,()->tx.execute(s->recipients.initialOwnerReference(proof,org)));verifyNoInteractions(workspaces);
    }
}
