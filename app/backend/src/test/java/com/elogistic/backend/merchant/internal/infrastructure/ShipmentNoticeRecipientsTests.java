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
    }
    @Test void discoveryStillRequiresExactGenuineSourceScopeAndTheActualPhysicalTransaction(){
        assertThrows(ShipmentNoticeRecipients.Unavailable.class,()->recipients.initialOwnerReference(proof,org));
        current=false;assertThrows(ShipmentNoticeRecipients.Unavailable.class,()->tx.execute(s->recipients.initialOwnerReference(proof,org)));
        current=true;assertThrows(ShipmentNoticeRecipients.Unavailable.class,()->tx.execute(s->recipients.initialOwnerReference(proof,UUID.randomUUID())));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);assertThrows(ShipmentNoticeRecipients.Unavailable.class,()->tx.execute(s->recipients.initialOwnerReference(proof,org)));verifyNoInteractions(workspaces);
    }
}
