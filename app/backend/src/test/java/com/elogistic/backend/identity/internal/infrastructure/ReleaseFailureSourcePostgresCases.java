package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationDeliveryRelease;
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
        assertEquals(labels.size(), jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_source", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt", Integer.class));
        for (var label : labels) {
            var binding = new StationParcelReads.Binding(label.parcelId(), label.shipmentId());
            issuer.execute("assignment-courier", java.util.UUID.randomUUID(), actor -> {
                var access = DeliveryAssignmentNativePostgresCases.releasedCourier(issuer, actor);
                return released.withCurrent(access, reference, binding, view -> {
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
