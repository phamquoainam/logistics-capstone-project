package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Admission only; not a positive writer, photo, native or PostgreSQL acceptance fixture. */
class CourierDeliveryCompletionAdmissionTests {
    private final CourierDeliveryCompletions.Reference reference=new CourierDeliveryCompletions.Reference(UUID.randomUUID(),1);
    private final StationParcelReads.Binding binding=new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID());
    private CourierDeliveryCompletions.Access access(){return mock(CourierDeliveryCompletions.Access.class);}
    @Test void inactiveOrUnapprovedEnvironmentCannotReadOrWriteMetadata() {
        DataSource source=mock(DataSource.class);
        for(var provider:List.of(new JdbcCourierDeliveryCompletions(source,"TEST",()->false,Clock.systemUTC(),Duration.ofMinutes(5)),
                                new JdbcCourierDeliveryCompletions(source,"PRODUCTION",()->true,Clock.systemUTC(),Duration.ofMinutes(5)))) {
            assertEquals(CourierDeliveryCompletions.Code.SOURCE_UNAVAILABLE,assertThrows(CourierDeliveryCompletions.Failure.class,()->provider.withPending(access(),reference,binding,1,p->p.detail())).code());
            assertEquals(CourierDeliveryCompletions.Code.SOURCE_UNAVAILABLE,assertThrows(CourierDeliveryCompletions.Failure.class,()->provider.reservationBinding(access(),reference.assignmentId(),binding.parcelId(),UUID.randomUUID())).code());
        }
        verifyNoInteractions(source);
    }
    @Test void originalWritableReadCommittedTransactionIsRequiredBeforeSourceUse() {
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID(),"sa","");
        var provider=new JdbcCourierDeliveryCompletions(source,"TEST",()->true,Clock.systemUTC(),Duration.ofMinutes(5));
        assertEquals(CourierDeliveryCompletions.Code.SOURCE_UNAVAILABLE,assertThrows(CourierDeliveryCompletions.Failure.class,()->provider.detail(access(),reference,binding,v->v.detail())).code());
        for(boolean readonly:List.of(false,true)) {
            var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setReadOnly(readonly);
            tx.setIsolationLevel(readonly?TransactionDefinition.ISOLATION_READ_COMMITTED:TransactionDefinition.ISOLATION_REPEATABLE_READ);
            assertEquals(CourierDeliveryCompletions.Code.SOURCE_UNAVAILABLE,assertThrows(CourierDeliveryCompletions.Failure.class,()->tx.execute(s->provider.withPending(access(),reference,binding,1,p->p.detail()))).code());
        }
    }
}
