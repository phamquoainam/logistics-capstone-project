package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcReturnDropOffOrigins;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcFailedDelivery;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Reuses the genuine two-party Release fixture, including rollback, concurrency and replay.
 * This proves provider composition on isolated PG; it is not Mobile acceptance. */
final class ReleaseFailureSourcePostgresCases implements ReleasedCompletionCohortConsumer {
    private JdbcFailedDelivery failures;

    FailedDeliveryCommands install(AdminOnboardingPostgresFixture fixture, DataSource source) {
        var db = fixture.database();
        var schema = Flyway.configure().configuration(db.flyway("latest").getConfiguration())
                .locations("classpath:db/migration", "classpath:failed-delivery-migration").load();
        assertEquals(1, schema.migrate().migrationsExecuted);
        schema.validate();
        failures = new JdbcFailedDelivery(source, "TEST", () -> true);
        return failures;
    }

    @Override public void accept(AdminOnboardingPostgresFixture fixture, DataSource source, JdbcCourierAdmission issuer,
            JdbcStationDeliveryRelease released, StationDeliveryRelease.Reference reference,
            List<StationParcelReads.Label> labels, String login, String password) {
        var jdbc = new JdbcTemplate(source);
        var origins=new JdbcReturnDropOffOrigins(source,()->true);
        assertEquals(labels.size(), jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_source", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt", Integer.class));
        assertTrue(jdbc.queryForObject("SELECT has_table_privilege(current_user,'dispatch.pilot_intake_acceptance','SELECT')",Boolean.class));
        assertFalse(jdbc.queryForObject("SELECT has_table_privilege(current_user,'dispatch.pilot_intake_acceptance','UPDATE')",Boolean.class));
        assertThrows(IllegalStateException.class,()->origins.requireOriginal(new Object(),labels.getFirst().shipmentId(),"wrong-code"));
        assertThrows(IllegalStateException.class,()->issuer.execute("assignment-courier",java.util.UUID.randomUUID(),actor->
                origins.requireOriginal(org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source),
                        labels.getFirst().shipmentId(),"wrong-code")));
        assertThrows(IllegalStateException.class,()->issuer.execute("assignment-courier",java.util.UUID.randomUUID(),actor->
                new JdbcReturnDropOffOrigins(source,()->false).requireOriginal(
                        org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source),
                        labels.getFirst().shipmentId(),"wrong-code")));
        for (var label : labels) {
            var binding = new StationParcelReads.Binding(label.parcelId(), label.shipmentId());
            issuer.execute("assignment-courier", java.util.UUID.randomUUID(), actor -> {
                var access = DeliveryAssignmentNativePostgresCases.releasedCourier(issuer, actor);
                return released.withCurrent(access, reference, binding, view -> {
                    var resource=org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source);
                    var booked=jdbc.queryForObject("SELECT q.drop_off_code FROM orders.pilot_shipment s JOIN pricing.pilot_quote q ON q.id=s.quote_id WHERE s.id=?",
                            String.class,binding.shipmentId());
                    var origin=origins.requireOriginal(resource,binding.shipmentId(),booked);
                    assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_acceptance a JOIN dispatch.carrier_site_version v ON v.id=a.site_version_id WHERE a.shipment_id=? AND a.site_id=? AND v.version=?",
                            Integer.class,binding.shipmentId(),origin.originalStation().id(),origin.originalStation().version()));
                    var snapshot = view.snapshot();
                    var item = snapshot.items().stream().filter(p -> p.binding().equals(binding)).findFirst().orElseThrow();
                    var original = new FailedDeliveryReads.Release(binding,
                            new FailedDeliveryReads.Revision(reference.assignmentId(), reference.assignmentVersion()),
                            actor.actor().accountId(), snapshot.movementId(), item.custodyVersion());
                    var root = failures.initial((tx, actual) -> {
                        assertEquals(original, actual);
                        view.requireCurrent(tx);
                        view.requireReleased(actual.binding());
                    }, original);
                    assertEquals(1, root.version());
                    assertEquals(1, jdbc.queryForObject("""
                            SELECT count(*) FROM orders.failed_delivery_source
                             WHERE id=? AND parcel_id=? AND shipment_id=? AND assignment_id=?
                               AND assignment_version=? AND courier_id=? AND movement_id=? AND custody_version=?
                            """, Integer.class, root.id(), binding.parcelId(), binding.shipmentId(),
                            reference.assignmentId(), reference.assignmentVersion(), original.courierId(),
                            snapshot.movementId(), item.custodyVersion()));
                    return root;
                });
            });
        }
        assertEquals(labels.size(), jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_source", Integer.class));
    }
}
