package com.elogistic.backend.orders.internal.infrastructure;
import com.elogistic.backend.orders.api.CourierPodExpiryReads;
import java.time.Clock;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class CourierPodExpiryAdmissionTests {
    @Test void disabledProductionAndInvalidLimitsNeverOpenAConnection(){
        var source=mock(DataSource.class);
        for(String env:new String[]{"TEST","PRODUCTION"}){
            var reader=new JdbcCourierPodExpiryReads(source,env,()->!env.equals("TEST"),Clock.systemUTC());
            assertThrows(CourierPodExpiryReads.Unavailable.class,()->reader.due(null,10));
            for(int size:new int[]{-1,0,51})assertThrows(IllegalArgumentException.class,()->reader.due(null,size));
        }verifyNoInteractions(source);
    }
    @Test void businessTransactionsCannotIssueOrReauthorizeCleanupCapabilities(){
        var source=mock(DataSource.class);var reader=new JdbcCourierPodExpiryReads(source,"TEST",()->true,Clock.systemUTC());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try{assertThrows(CourierPodExpiryReads.Unavailable.class,()->reader.due(null,1));}finally{TransactionSynchronizationManager.clear();}
        verifyNoInteractions(source);
    }
}
