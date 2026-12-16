package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.LinehaulHandover;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Station;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationReceivingScope;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Operation.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class StationReceivingScopeTests {
    private final Instant start = Instant.parse("2026-12-16T00:00:00Z"), end = start.plusSeconds(90);
    private final UUID site = randomUUID(), clerk = randomUUID(), driver = randomUUID();
    private final Object resource = new Object();
    private boolean revoked;
    private class Session {
        private final UUID session = randomUUID(), request = randomUUID();
        public UUID sessionId() { return session; }
        public long securityVersion() { return 1; }
        public UUID requestId() { return request; }
        public void requireCurrent(Object actual) {
            if (actual != resource || revoked) throw new ScopeChanged();
        }
    }

    private final class Clerk extends Session implements LinehaulHandover.OpsAccess {
        public UUID accountId() { return clerk; }
    }
    private final class Driver extends Session implements DeliveryAssignments.CourierAccess {
        public UUID accountId() { return driver; }
    }
    private final Clerk ops = new Clerk();
    private final Driver courier = new Driver();
    private final ActiveAssignment assignment = new ActiveAssignment(randomUUID(), driver, site, 2);

    private Grant grant(UUID actor, String permission) {
        return new Grant(randomUUID(), actor, site, permission, "ACTIVE", start, end, 1);
    }
    private Station station(Grant... rows) { return new Station("TEST", site, 2, start, List.of(rows)); }
    private final Grant base = grant(clerk, "SITE_READ"), read = grant(clerk, "PICKUP_RECEIVING_READ"),
            write = grant(clerk, "PICKUP_RECEIVING_CONFIRM");
    private final Station original = station(base, read, write);

    private StationReceivingScope pickup(Station current) {
        return StationReceivingScope.ops(PICKUP_CONFIRM, "TEST", ops, resource, site, current);
    }

    @Test void viewingPickupDoesNotAuthorizeScanConfirmationOrCommandRecovery() {
        var scope = StationReceivingScope.ops(PICKUP_READ, "TEST", ops, resource, site, station(base, read));
        scope.require(PICKUP_READ, clerk, site, 2);
        assertThrows(ScopeChanged.class, () -> scope.require(PICKUP_CONFIRM, clerk, site, 2));
        for (var incomplete : List.of(station(base, read), station(base, write), station(read, write),
                station(base, read, grant(clerk, "RECEIVING_CONFIRM")),
                station(base, read, grant(clerk, "STATION_HANDBACK_CONFIRM")))) {
            assertThrows(ScopeChanged.class, () -> pickup(incomplete));
        }
    }

    @Test void checksExactActorStationEnvironmentAndNativeTransaction() {
        var scope = pickup(original);
        scope.require(PICKUP_CONFIRM, clerk, site, 2);
        assertThrows(ScopeChanged.class, () -> scope.require(PICKUP_CONFIRM, driver, site, 2));
        assertThrows(ScopeChanged.class, () -> scope.require(PICKUP_CONFIRM, clerk, randomUUID(), 2));
        assertThrows(ScopeChanged.class, () -> scope.require(PICKUP_CONFIRM, clerk, site, 3));
        assertThrows(ScopeChanged.class, () -> pickup(station(base, read, grant(driver, write.permission()))));
        assertThrows(ScopeChanged.class, () -> StationReceivingScope.ops(PICKUP_CONFIRM, "LOCAL", ops, resource, site, original));
        assertThrows(ScopeChanged.class, () -> StationReceivingScope.ops(PICKUP_CONFIRM, "TEST", ops, new Object(), site, original));
        revoked = true;
        assertThrows(ScopeChanged.class, () -> pickup(original));
    }

    @Test void deniesExpiryReplacementRevocationAndChangedStationBeforeCommit() {
        var scope = pickup(original);
        scope.requireUnchanged(new Station("TEST", site, 2, end.minusNanos(1), List.of(write, base, read)));
        for (var changed : List.of(new Station("TEST", site, 2, end, original.grants()),
                new Station("TEST", site, 2, start.minusNanos(1), original.grants()),
                new Station("TEST", site, 3, start, original.grants()),
                new Station("LOCAL", site, 2, start, original.grants()),
                station(base, read, grant(clerk, write.permission())),
                station(base, read, new Grant(write.id(), clerk, site, write.permission(), "REVOKED", start, end, 2)),
                station(base, read, new Grant(write.id(), clerk, site, write.permission(), "ACTIVE", start, end, 2)))) {
            assertThrows(ScopeChanged.class, () -> scope.requireUnchanged(changed));
        }
    }

    @Test void ambiguousDuplicateOrUnboundedGrantsCannotProvideAuthority() {
        for (var invalid : List.of(station(base, read, write, grant(clerk, write.permission())),
                station(base, read, new Grant(read.id(), clerk, site, write.permission(), "ACTIVE", start, end, 1)),
                station(base, read, new Grant(write.id(), clerk, site, write.permission(), "ACTIVE", start, null, 1)),
                station(base, read, new Grant(write.id(), clerk, randomUUID(), write.permission(), "ACTIVE", start, end, 1)))) {
            assertThrows(ScopeChanged.class, () -> pickup(invalid));
        }
    }

    @Test void handbackNeedsItsOwnPermissionsOnBothSidesAndTheAssignedCourier() {
        var view = grant(clerk, "STATION_HANDBACK_READ");
        var receive = grant(clerk, "STATION_HANDBACK_CONFIRM");
        var driverSite = grant(driver, "SITE_READ");
        var returned = station(driverSite, grant(driver, "DELIVERY_HANDBACK_CONFIRM"));
        StationReceivingScope.ops(HANDBACK_READ, "TEST", ops, resource, site, station(base, view));
        StationReceivingScope.ops(HANDBACK_CONFIRM, "TEST", ops, resource, site, station(base, view, receive));
        StationReceivingScope.courier("TEST", courier, resource, assignment, returned)
                .require(COURIER_HANDBACK, driver, site, 2);
        assertThrows(ScopeChanged.class, () -> StationReceivingScope.ops(HANDBACK_CONFIRM,
                "TEST", ops, resource, site, station(base, view)));
        assertThrows(ScopeChanged.class, () -> StationReceivingScope.ops(COURIER_HANDBACK,
                "TEST", ops, resource, site, station(base, grant(clerk, "DELIVERY_HANDBACK_CONFIRM"))));
        assertThrows(ScopeChanged.class, () -> StationReceivingScope.courier("TEST", courier, resource, assignment,
                station(driverSite, grant(driver, "DELIVERY_FAILURE_CONFIRM"))));
        for (var other : List.of(new ActiveAssignment(assignment.id(), randomUUID(), site, 2),
                new ActiveAssignment(assignment.id(), driver, randomUUID(), 2))) {
            assertThrows(ScopeChanged.class, () -> StationReceivingScope.courier("TEST", courier, resource, other, returned));
        }
    }

    @Test void disabledProductionAndMissingPhysicalTransactionDenyBeforeAnyDatabaseOrWork() {
        for (var adapter : List.of(new JdbcStationReceivingScope(new DriverManagerDataSource(), "TEST", () -> false),
                new JdbcStationReceivingScope(new DriverManagerDataSource(), "PRODUCTION", () -> true),
                new JdbcStationReceivingScope(new DriverManagerDataSource(), "TEST", () -> true))) {
            assertThrows(ScopeChanged.class, () -> adapter.operations(ops, site, PICKUP_CONFIRM,
                    (tx, actor, version) -> fail("reached work")));
            assertThrows(ScopeChanged.class, () -> adapter.recoverPickup(ops, site, randomUUID(), null));
            assertThrows(ScopeChanged.class, () -> adapter.courier(courier, assignment,
                    (tx, actor, version) -> fail("reached work")));
        }
    }
}
