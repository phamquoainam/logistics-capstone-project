package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.customer.CustomerRecipientEligibility;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerRecipientEligibilityTests {
    private final DataSource source=mock(DataSource.class);
    private final CustomerRecipientEligibility.References proof=mock(CustomerRecipientEligibility.References.class);
    private final UUID account=UUID.randomUUID();
    @AfterEach void release(){if(TransactionSynchronizationManager.hasResource(source))TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.clear();}
    private void unavailable(){assertThrows(CustomerRecipientEligibility.Unavailable.class,()->new JdbcCustomerRecipientEligibility(source).read(proof,List.of(account),v->null));}
    private Connection physical()throws Exception{
        var c=mock(Connection.class);when(c.getAutoCommit()).thenReturn(false);when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(c));TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);return c;
    }
    @Test void exactNonemptyBoundedUniqueReferencesAreRequiredBeforeDatabaseUse(){
        var port=new JdbcCustomerRecipientEligibility(source);
        for(var ids:Arrays.asList(null,List.<UUID>of(),Arrays.asList((UUID)null),List.of(new UUID(0,0)),List.of(account,account),java.util.stream.IntStream.range(0,101).mapToObj(i->UUID.randomUUID()).toList()))
            assertThrows(IllegalArgumentException.class,()->port.read(proof,ids,v->null));
        assertThrows(IllegalArgumentException.class,()->port.read(null,List.of(account),v->null));assertThrows(IllegalArgumentException.class,()->port.read(proof,List.of(account),null));verifyNoInteractions(source,proof);
    }
    @Test void callerMustSupplyTheActualBoundReadCommittedTransaction(){unavailable();TransactionSynchronizationManager.setActualTransactionActive(true);unavailable();verifyNoInteractions(source,proof);}
    @Test void readonlyAutocommitAndDifferentIsolationCannotObtainSubjectFacts()throws Exception{
        var c=physical();TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);unavailable();TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        when(c.isReadOnly()).thenReturn(true);unavailable();when(c.isReadOnly()).thenReturn(false);when(c.getAutoCommit()).thenReturn(true);unavailable();when(c.getAutoCommit()).thenReturn(false);
        when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_REPEATABLE_READ);unavailable();verify(c,never()).prepareStatement(anyString());verifyNoInteractions(source,proof);
    }
    @Test void missingSynchronizationAndUnknownPhysicalResourceFailClosed()throws Exception{
        physical();TransactionSynchronizationManager.clearSynchronization();unavailable();TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,new Object());unavailable();verifyNoInteractions(source,proof);
    }
    @Test void returnedMetadataHasNoHumanPurposeSessionOrPiiFields(){
        assertEquals(Set.of("accountId","eligible","securityVersion"),Arrays.stream(CustomerRecipientEligibility.Subject.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).collect(java.util.stream.Collectors.toSet()));
        assertEquals("CustomerRecipientSubject[redacted]",new CustomerRecipientEligibility.Subject(account,true,1).toString());verifyNoInteractions(source,proof);
    }
}
