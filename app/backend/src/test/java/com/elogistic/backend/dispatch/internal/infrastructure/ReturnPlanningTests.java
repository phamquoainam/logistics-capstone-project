package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Handback;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Selection;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.orders.api.ReturnHandoverReads.DropOff;
import com.elogistic.backend.orders.api.ReturnRoutingReads;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Route;
import java.util.function.Function;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

public class ReturnPlanningTests {
    private final UUID shipment = UUID.randomUUID();
    private final Revision action = new Revision(UUID.randomUUID(), 2);
    private final Handback low = handback("7fffffff-ffff-ffff-ffff-ffffffffffff");
    private final Handback high = handback("80000000-0000-0000-0000-000000000000");
    private final Selection selected = new Selection(action, shipment, List.of(high.parcel(), low.parcel()));

    private Handback handback(String parcel) {
        return new Handback(new Binding(UUID.fromString(parcel), shipment), new Revision(UUID.randomUUID(), 1), UUID.randomUUID());
    }

    @Test void retainsParcelDesignationAndReceiptInPostgresOrder() {
        var body = JdbcStationHandbackJournal.planningInput(selected, List.of(high, low));
        var json = JsonMapper.builder().build().readTree(body);
        assertEquals(action.id().toString(), json.get("actionId").asString());
        assertEquals(2, json.get("revision").asInt());
        assertEquals(shipment.toString(), json.get("shipmentId").asString());
        var expected = json.get("expected");
        assertEquals(2, expected.size());
        for (int index = 0; index < 2; index++) {
            var item = index == 0 ? low : high;
            var row = expected.get(index);
            assertEquals(4, row.size());
            assertEquals(item.parcel().parcelId().toString(), row.get("parcelId").asString());
            assertEquals(item.designation().id().toString(), row.get("designationId").asString());
            assertEquals(item.designation().version(), row.get("designationVersion").asLong());
            assertEquals(item.receiptId().toString(), row.get("receiptId").asString());
        }
    }

    @Test void refusesMissingRepeatedForeignAndOtherDecisionRevisions() {
        var foreign = new Handback(new Binding(high.parcel().parcelId(), UUID.randomUUID()),
                high.designation(), high.receiptId());
        for (var rows : List.of(List.of(low), List.of(high, high), List.of(low, foreign)))
            assertThrows(IllegalStateException.class, () -> JdbcStationHandbackJournal.planningInput(selected, rows));
        var later = new Selection(new Revision(action.id(), 3), shipment, selected.parcels());
        assertThrows(IllegalStateException.class, () -> JdbcStationHandbackJournal.planningInput(later, List.of(low, high)));
    }

    // Exercise the actual Network query and Spring commit guard. These two H2 aliases
    // stand in for the PG clock and the independently tested V95.18 duty gate only.
    public static java.sql.Timestamp observed() {
        return java.sql.Timestamp.from(java.time.Instant.now());
    }

    public static String planning(UUID actor, UUID session, long version, String env, UUID station,
                                  String mode, String input) {
        if (!"TEST".equals(env) || !"T14_PLAN".equals(mode)) throw new IllegalArgumentException();
        return "true";
    }

    @Test void rechecksTheOriginalDropOffAtCommitAndNeverFallsBackToAnOlderActiveStation() throws Exception {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL");
        try (var keepAlive = source.getConnection()) {
            var db = new JdbcTemplate(source);
            var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
            var journal = new JdbcStationHandbackJournal(source, () -> true);
            db.execute("CREATE SCHEMA dispatch");
            db.execute("CREATE ALIAS clock_timestamp FOR '" + getClass().getName() + ".observed'");
            db.execute("CREATE ALIAS dispatch.station_handback_read FOR '" + getClass().getName() + ".planning'");
            db.execute("CREATE TABLE dispatch.pilot_intake_acceptance(shipment_id UUID,site_id UUID,station_code VARCHAR,"
                    + "site_version_id UUID,inspection VARCHAR,environment VARCHAR)");
            db.execute("CREATE TABLE dispatch.carrier_site(id UUID,code VARCHAR,type VARCHAR)");
            db.execute("CREATE TABLE dispatch.carrier_site_version(id UUID,site_id UUID,version BIGINT,environment VARCHAR,"
                    + "state VARCHAR,effective_from TIMESTAMP WITH TIME ZONE,effective_to TIMESTAMP WITH TIME ZONE,capabilities VARCHAR ARRAY)");
            var station = UUID.randomUUID();
            var intakeVersion = UUID.randomUUID();
            var holding = UUID.randomUUID();
            var origin = new Revision(station, 1);
            var rows = List.of(low, high);
            var actor = new OpsAccess() {
                final UUID account = UUID.randomUUID(), session = UUID.randomUUID(), request = UUID.randomUUID();
                public UUID accountId() { return account; }
                public UUID sessionId() { return session; }
                public long securityVersion() { return 1; }
                public UUID requestId() { return request; }
                public void requireCurrent(Object holder) {
                    assertSame(TransactionSynchronizationManager.getResource(source), holder);
                }
            };
            var checks = new java.util.ArrayList<Route>();
            java.util.function.BiConsumer<Revision, Runnable> plan = (point, afterCheck) ->
                    tx.executeWithoutResult(status -> {
                        var route = new Route(selected, new Revision(UUID.randomUUID(), 1), UUID.randomUUID(), new DropOff(point));
                        class Orders implements ReturnRoutingReads {
                            private String bookedService;
                            public <T> T withCurrent(Access access, Selection selection, Function<View, T> work) {
                                assertEquals(selected, selection);
                                // Orders checks planning before it can disclose the booked service.
                                access.requirePlanning(TransactionSynchronizationManager.getResource(source), route, rows);
                                bookedService = "ROAD_STANDARD";
                                return work.apply((resource, expected) -> {
                                    access.requirePlanning(resource, route, rows);
                                    return route;
                                });
                            }
                        }
                        var orders = new Orders();
                        journal.checkPlanning(actor, holding, orders, selected, rows, (holder, value) -> {
                            assertEquals("ROAD_STANDARD", orders.bookedService);
                            checks.add(value);
                        });
                        afterCheck.run();
                    });
            Runnable valid = () -> plan.accept(origin, () -> {});
            db.update("INSERT INTO dispatch.carrier_site VALUES(?,'ORIGIN','STATION')", station);
            db.update("INSERT INTO dispatch.carrier_site_version VALUES(?,?,1,'TEST','ACTIVE',"
                    + "CURRENT_TIMESTAMP - INTERVAL '2' DAY,NULL,ARRAY['SITE_READ','STATION_INTAKE'])", intakeVersion, station);
            assertThrows(IllegalStateException.class, valid::run);
            db.update("INSERT INTO dispatch.pilot_intake_acceptance VALUES(?,?,'ORIGIN',?,'MATCHED','TEST')",
                    shipment, station, intakeVersion);
            // A Station that accepted the original parcel may not receive linehaul returns.
            Runnable intakeOnly = () -> db.update("UPDATE dispatch.carrier_site_version SET capabilities="
                    + "ARRAY['SITE_READ','STATION_INTAKE'] WHERE id=?", intakeVersion);
            assertThrows(IllegalStateException.class, valid::run);
            assertTrue(checks.isEmpty());
            db.update("UPDATE dispatch.carrier_site_version SET capabilities="
                    + "ARRAY['STATION_INTAKE','LINEHAUL_RECEIVING'] WHERE id=?", intakeVersion);
            assertThrows(IllegalStateException.class, valid::run);
            assertTrue(checks.isEmpty());
            db.update("UPDATE dispatch.carrier_site_version SET capabilities="
                    + "ARRAY['SITE_READ','STATION_INTAKE','LINEHAUL_RECEIVING'] WHERE id=?", intakeVersion);
            valid.run();
            assertEquals(2, checks.size());
            assertEquals(checks.getFirst(), checks.getLast());
            assertThrows(IllegalStateException.class, () -> plan.accept(new Revision(holding, 1), () -> {}));
            assertThrows(IllegalStateException.class, () -> plan.accept(new Revision(station, 2), () -> {}));
            assertThrows(IllegalStateException.class, () -> plan.accept(origin, intakeOnly));
            assertEquals(3, checks.size()); // The second Network check was refused before commit.
            Runnable close = () -> db.update("INSERT INTO dispatch.carrier_site_version VALUES(?,?,2,'TEST','INACTIVE',"
                    + "CURRENT_TIMESTAMP - INTERVAL '1' DAY,NULL,ARRAY['SITE_READ','LINEHAUL_RECEIVING'])", UUID.randomUUID(), station);
            assertThrows(IllegalStateException.class, () -> plan.accept(origin, close));
            assertEquals(1, db.queryForObject("SELECT count(*) FROM dispatch.carrier_site_version", Integer.class));
            valid.run();
            close.run();
            assertThrows(IllegalStateException.class, valid::run);
        }
    }
}
