package com.elogistic.backend.orders;

import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.internal.infrastructure.JdbcDeliveryRestrictionReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcFreshPickupBookings;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
        var courier = UUID.randomUUID();
        var site = UUID.randomUUID();
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        AssignedLoadAccess proof = (physical, actor, station, refs) -> {
            assertSame(TransactionSynchronizationManager.getResource(source),physical);
            assertEquals(courier,actor);
            assertEquals(site,station);
            checks.incrementAndGet();
        };
        assertThrows(IllegalStateException.class, () -> reads.assignedSlots(proof,courier,site,List.of()));
        tx.executeWithoutResult(status -> {
            assertThrows(IllegalStateException.class, () -> inactive.assignedSlots(proof,courier,site,List.of()));
            assertEquals(0,checks.get());
            assertTrue(reads.assignedSlots(proof,courier,site,List.of()).isEmpty());
        });
        assertEquals(2,checks.get()); // Private commit check never reuses an expired public proof.
        tx.executeWithoutResult(status -> assertThrows(IllegalStateException.class,
                () -> reads.assignedSlots(proof,courier,site,List.of(request))));
        var active = new java.util.concurrent.atomic.AtomicBoolean(true);
        var changing = new JdbcPickupRequestReads(source,"TEST",
                () -> active.get() ? Optional.of("isolated") : Optional.empty());
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            assertTrue(changing.assignedSlots(proof,courier,site,List.of()).isEmpty());
            active.set(false);
        }));
        rejectUnbookedShipment(source, tx, request);
    }

    private static void rejectUnbookedShipment(DataSource source, TransactionTemplate tx, Ref request) {
        var writer = new JdbcFreshPickupBookings(source, "TEST", () -> Optional.of("isolated"),
                new JdbcDeliveryRestrictionReads(source, true, Optional::empty));
        var shipment = UUID.randomUUID();
        var key = UUID.randomUUID();
        var slot = new Slot(new Ref(UUID.randomUUID(),1), Instant.EPOCH, Instant.EPOCH.plusSeconds(60), ZoneOffset.UTC);
        var missing = new Snapshot(request, new Booking(new Ref(UUID.randomUUID(),1),UUID.randomUUID(),shipment),
                new Ref(UUID.randomUUID(),1), new Ref(UUID.randomUUID(),1), slot,
                List.of(new Binding(UUID.randomUUID(),shipment)));
        tx.executeWithoutResult(status -> {
            var holder = TransactionSynchronizationManager.getResource(source);
            var checks = new java.util.concurrent.atomic.AtomicInteger();
            var missingSlot = assertThrows(IllegalStateException.class, () ->
                    writer.requireVacancy(holder, slot.ref(), (physical, ref) -> {
                        assertSame(holder,physical);
                        assertEquals(slot.ref(),ref);
                        checks.incrementAndGet();
                    }));
            assertEquals("PICKUP_SLOT_UNAVAILABLE", missingSlot.getMessage());
            assertEquals(2, checks.get());
            assertThrows(IllegalStateException.class, () -> writer.requireVacancy(
                    new Object(), slot.ref(), (physical, ref) -> fail("Foreign transaction")));
            var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
            jdbc.query("""
                    SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(
                        'orders.pickup_request_revision/v1:' || ?::uuid::text,0))
                    """, row -> {}, request.id());
            assertThrows(IllegalStateException.class, () -> writer.initialize(new Object(),key,missing,
                    (r,k,s) -> fail("Foreign resource"), current -> fail("No Booking")));
            var failure = assertThrows(IllegalStateException.class, () -> writer.initialize(holder,key,missing,
                    (r,k,s) -> {
                        assertSame(holder,r);
                        assertEquals(key,k);
                        assertEquals(missing,s);
                    }, current -> fail("No Booking")));
            assertEquals("PICKUP_BOOKING_UNAVAILABLE", failure.getMessage());
            assertTrue(status.isRollbackOnly());
            status.setRollbackOnly();
        });
        var count = new org.springframework.jdbc.core.JdbcTemplate(source).queryForObject(
                "SELECT count(*) FROM orders.pickup_request_revision WHERE request_id=?", Long.class, request.id());
        assertEquals(0L,count);
    }
}
