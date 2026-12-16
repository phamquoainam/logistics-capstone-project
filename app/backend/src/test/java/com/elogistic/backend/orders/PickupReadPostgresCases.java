package com.elogistic.backend.orders;

import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPickupRequestReads;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** No synthetic Booking or request state is inserted to exercise these denials. */
public final class PickupReadPostgresCases {
    private PickupReadPostgresCases() {}

    public static void missingSource(DataSource source) {
        var request = new PickupRequestReads.Ref(UUID.randomUUID(),1);
        PickupRequestReads.Access access = (resource,purpose,ref,station) -> fail("No Station was resolved");
        var reads = new JdbcPickupRequestReads(source, "TEST", () -> Optional.of("isolated"));
        var inactive = new JdbcPickupRequestReads(source, "TEST", Optional::empty);
        assertThrows(IllegalStateException.class, () ->
                reads.currentForAssignment(access,request,v -> fail("No transaction")));
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.executeWithoutResult(status -> {
            assertThrows(IllegalStateException.class, () ->
                    inactive.currentForAssignment(access,request,v -> fail("Missing policy")));
            assertThrows(IllegalStateException.class, () ->
                    reads.currentForAssignment(access,request,v -> fail("No assignable request")));
            assertThrows(IllegalStateException.class, () ->
                    reads.currentForCollection(access,request,v -> fail("No collection")));
            assertThrows(IllegalStateException.class, () ->
                    reads.currentForReceiving(access,request,v -> fail("No receiving")));
        });
    }
}
