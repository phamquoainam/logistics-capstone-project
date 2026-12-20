package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CourierDeliveryCompletions.ReleasedProof;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** V93 predicate only. The callback fixture never creates a Release, POD or assignment. */
public final class FailedDeliveryCompletionProbe {
    private final JdbcFailedDelivery store;
    private final FailedDeliveryLedger ledger;
    private final DataSource db;

    public FailedDeliveryCompletionProbe(JdbcFailedDelivery store, DataSource db) {
        this.store=store;
        this.db=db;
        ledger=new FailedDeliveryLedger(new JdbcTemplate(db),"TEST");
    }

    public void checkOriginalOrClosed(Release item, boolean expected) {
        ledger.lock(List.of(item.binding()));
        var proof=mock(ReleasedProof.class);
        assertEquals(expected,store.completionOpen(TransactionSynchronizationManager.getResource(db),item,proof));
        verifyNoInteractions(proof);
    }

    public void verifyApproval(Release original, Release successor, Revision history, Revision decision) {
        ledger.lock(List.of(original.binding()));
        var resource=TransactionSynchronizationManager.getResource(db);
        var denied=mock(ReleasedProof.class);
        doThrow(SecurityException.class).when(denied).requireRecordedSuccessor(
                same(resource),eq(original),eq(successor),eq(history),eq(decision));
        assertThrows(SecurityException.class,()->store.completionOpen(resource,successor,denied));
        assertThrows(IllegalStateException.class,()->store.completionOpen(new Object(),successor,denied));
        var proof=mock(ReleasedProof.class);
        assertTrue(store.completionOpen(resource,successor,proof));
        verify(proof).requireRecordedSuccessor(same(resource),eq(original),eq(successor),eq(history),eq(decision));
        verifyNoMoreInteractions(proof);
    }
}
