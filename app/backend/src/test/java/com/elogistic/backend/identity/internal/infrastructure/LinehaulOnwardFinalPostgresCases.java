package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.DestinationDeliveryEligibility;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDestinationDeliveryFacts;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationInventory;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.api.IdentitySessionCommands;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcStationParcelReads;
import com.elogistic.backend.workflow.internal.StationInventoryQueries;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import static org.junit.jupiter.api.Assertions.*;

/** Continue only after the original reroute, replay, denial and intermediate custody assertions have finished. */
final class LinehaulOnwardFinalPostgresCases {
    private record Released(UUID assignment, UUID movement, UUID courier) {}
    private record Journey(UUID hub, UUID destination, List<UUID> parcels) {}

    private static Journey captured(AdminOnboardingPostgresFixture fixture, UUID trip) throws Exception {
        try (var connection = fixture.database().migrationConnection(); var role = connection.createStatement()) {
            role.execute("SET ROLE " + fixture.database().owner());
            try (var statement = connection.prepareStatement("""
                SELECT r.destination_site_id, i.original_final_site_id, p.parcel_id
                  FROM dispatch.linehaul_trip t
                  JOIN dispatch.linehaul_reroute_revision r ON r.id=t.current_reroute_revision_id AND r.trip_id=t.id
                  JOIN dispatch.linehaul_reroute_item i ON i.reroute_revision_id=r.id AND i.trip_id=t.id
                  CROSS JOIN LATERAL unnest(i.parcel_ids) p(parcel_id)
                 WHERE t.id=? AND t.state='RECEIVED'
                 ORDER BY p.parcel_id
                """)) {
                statement.setObject(1, trip);
                try (var result = statement.executeQuery()) {
                    assertTrue(result.next());
                    var hub = result.getObject(1, UUID.class);
                    var destination = result.getObject(2, UUID.class);
                    assertNotEquals(hub, destination);
                    var parcels = new ArrayList<UUID>();
                    do {
                        assertEquals(hub, result.getObject(1, UUID.class));
                        assertEquals(destination, result.getObject(2, UUID.class));
                        parcels.add(result.getObject(3, UUID.class));
                    } while (result.next());
                    assertEquals(2, parcels.size());
                    assertNotEquals(parcels.getFirst(), parcels.getLast());
                    return new Journey(hub, destination, List.copyOf(parcels));
                }
            }
        }
    }

    static void verify(AdminOnboardingPostgresFixture fixture, DataSource source, UUID originalTrip, String password,
            UUID staff, String staffName, UUID driver, String driverName, CurrentLegCommandPostgresCases.Scope scope,
            ReleasedCompletionCohortConsumer.DeadlineAware completion) throws Exception {
        var journey = captured(fixture, originalTrip);
        var added = new ArrayList<WorkforceSiteAssignments.Grant>();
        try {
            grant(source, scope, added, staff, journey.hub(), List.of("SITE_READ", "STATION_INVENTORY_READ",
                "STATION_SORT_WRITE", "STATION_MANIFEST_READ", "STATION_MANIFEST_WRITE", "STATION_MANIFEST_SEAL",
                "TRANSFER_READ", "TRANSFER_PREPARE", "TRANSFER_HANDOVER"));
            grant(source, scope, added, staff, journey.destination(), List.of("SITE_READ", "STATION_INVENTORY_READ",
                "RECEIVING_READ", "RECEIVING_CONFIRM", "DELIVERY_ELIGIBILITY_READ"));
            grant(source, scope, added, driver, journey.hub(), List.of("SITE_READ", "LINEHAUL_TRIP_READ",
                "LINEHAUL_HANDOVER", "LINEHAUL_TRANSPORT"));
            grant(source, scope, added, driver, journey.destination(), List.of("SITE_READ", "LINEHAUL_TRIP_READ", "LINEHAUL_TRANSPORT"));
            var sessions = IdentitySessions.staff(new JdbcIdentitySessionStore(source, IdentitySessionStorage.OPS),
                new ProtectedSessionCredentials(), (operation, request, session, present) -> {}, Clock.systemUTC());
            List<StationParcelReads.Label> labels;
            try (var login = sessions.loginIdentity(new IdentitySessionCommands.Login(staffName, password, UUID.randomUUID()))) {
                var ops = StationSortingCommandPostgresCases.admission(source, login.access());
                var inventory = new StationInventoryQueries(ops, new JdbcStationInventory(source, Clock.systemUTC(), true, "TEST"),
                    new JdbcStationParcelReads(source, true));
                var held = ops.execute("scoped-issued-ops", UUID.randomUUID(), c -> inventory.list(c, journey.hub(), null, null, 25));
                labels = held.items().stream().map(i -> new StationParcelReads.Label(i.parcelId(), i.shipmentId(), i.barcode())).toList();
                assertEquals(journey.parcels(), labels.stream().map(StationParcelReads.Label::parcelId).toList());
            }
            CurrentLegCommandPostgresCases.receiveNextLeg(fixture, source, password, staff, staffName, driver,
                driverName, journey.hub(), journey.destination(), scope, labels, 0);
            try (var login = sessions.loginIdentity(new IdentitySessionCommands.Login(staffName, password, UUID.randomUUID()))) {
                var ops = StationSortingCommandPostgresCases.admission(source, login.access());
                var reader = new JdbcDestinationDeliveryFacts(source, true, "TEST");
                var page = ops.execute("scoped-issued-ops", UUID.randomUUID(), c -> reader.list(
                    DestinationDeliveryPhysicalPostgresCases.access(ops, c), journey.destination(), null, null, 25, DestinationDeliveryFacts.View::page));
                assertEquals(journey.destination(), page.site().id());
                assertEquals(journey.parcels(), page.items().stream().map(DestinationDeliveryFacts.Held::parcelId).toList());
                for (var item : page.items()) {
                    assertEquals(5, item.custodyVersion());
                    assertEquals(2, item.completedLegs());
                    assertNotEquals(originalTrip, item.receiving().tripId());
                    assertEquals(journey.hub(), item.receiving().route().originSiteId());
                    assertEquals(journey.destination(), item.receiving().route().destinationSiteId());
                }
                var eligibility = ops.execute("scoped-issued-ops", UUID.randomUUID(), c ->
                    DestinationDeliveryPhysicalPostgresCases.currentEligibility(source, reader, ops, c, journey.destination(), true));
                assertEquals(journey.parcels(), eligibility.items().stream().map(DestinationDeliveryEligibility.Item::parcelId).toList());
                for (var item : eligibility.items()) {
                    assertEquals(DestinationDeliveryEligibility.Status.ELIGIBLE, item.status());
                    assertTrue(item.reasons().isEmpty());
                    assertEquals(5, item.custodyVersion());
                }
            }
            if (Boolean.getBoolean("test.onward.final-web-main")) {
                verifyOpsPage(fixture, journey.destination(), journey.parcels(), staffName, password, scope.until(), null, null, null);
            }
            // Close onward authority before the existing assignment fixture issues its finite grants.
            for (var iterator = added.reversed().iterator(); iterator.hasNext();) {
                var g = iterator.next();
                if (g.siteId().equals(journey.destination())
                        && List.of("SITE_READ", "STATION_INVENTORY_READ", "RECEIVING_READ").contains(g.permission())) continue;
                revoke(scope, g);
                iterator.remove();
            }
            DeliveryAssignmentNativePostgresCases.verifyOnwardRelease(fixture, source, password, staff, staffName, driver,
                driverName, journey.destination(), scope, labels, completion, () -> {
                    var released = currentRelease(fixture, journey, driver);
                    if (Boolean.getBoolean("test.onward.release-web-main")) {
                        verifyOpsPage(fixture, journey.destination(), journey.parcels(), staffName, password, scope.until(), released, null, null);
                    }
                    ReleasedRerouteTrackingChecks.verify(source, labels);
                    if (Boolean.getBoolean("test.onward.released-customer-browser")) {
                        var shipments = labels.stream().map(StationParcelReads.Label::shipmentId).distinct().toList();
                        assertEquals(1, shipments.size());
                        S003CustomerBrowserRuntime.verifyReleasedCustomerBrowser(source, shipments.getFirst(),
                            Set.copyOf(journey.parcels()));
                    }
                });
        } finally {
            for (var g : added.reversed()) revoke(scope, g);
        }
    }

    private static Released currentRelease(AdminOnboardingPostgresFixture fixture, Journey journey, UUID driver) throws Exception {
        Released reference = null;
        try (var connection = fixture.database().migrationConnection(); var role = connection.createStatement()) {
            role.execute("SET ROLE " + fixture.database().owner());
            try (var read = connection.prepareStatement("""
                SELECT c.parcel_id, m.delivery_assignment_id, m.id FROM dispatch.pilot_custody c
                JOIN dispatch.custody_movement m ON m.id=c.current_movement_id
                WHERE m.movement_kind='STATION_DELIVERY_RELEASE' AND m.origin_site_id=?
                  AND c.current_holder_kind='COURIER' AND c.current_courier_id=? AND c.custody_version=6
                ORDER BY c.parcel_id
                """)) {
                read.setObject(1, journey.destination());
                read.setObject(2, driver);
                var released = new ArrayList<UUID>();
                try (var rows = read.executeQuery()) {
                    while (rows.next()) {
                        released.add(rows.getObject(1, UUID.class));
                        var current = new Released(rows.getObject(2, UUID.class), rows.getObject(3, UUID.class), driver);
                        if (reference == null) reference = current;
                        else assertEquals(reference, current);
                    }
                }
                assertEquals(journey.parcels(), released);
            }
        }
        return java.util.Objects.requireNonNull(reference);
    }

    record BrowserAssignment(UUID assignmentId, UUID operationKey) {}

    private record AssignmentParcel(String barcode, UUID parcelId, UUID shipmentId, long custodyVersion) {}

    private record AssignmentDraft(UUID courier, List<AssignmentParcel> parcels) {}

    static BrowserAssignment createBrowserAssignment(AdminOnboardingPostgresFixture fixture, UUID site,
            String email, String password, UUID courier, List<com.elogistic.backend.dispatch.api.DeliveryAssignments.Item> items,
            List<StationParcelReads.Label> labels, java.time.Instant until) throws Exception {
        assertEquals(2, labels.size());
        assertEquals(Set.copyOf(labels.stream().map(StationParcelReads.Label::parcelId).toList()),
            Set.copyOf(items.stream().map(item -> item.binding().parcelId()).toList()));
        var parcels = items.stream().map(item -> {
            var label = labels.stream().filter(value -> value.parcelId().equals(item.binding().parcelId()))
                .findFirst().orElseThrow();
            assertEquals(label.shipmentId(), item.binding().shipmentId());
            return new AssignmentParcel(label.barcode(), label.parcelId(), label.shipmentId(), item.custodyVersion());
        }).toList();
        var outcome = java.util.Objects.requireNonNull(verifyOpsPage(fixture, site,
            labels.stream().map(StationParcelReads.Label::parcelId).toList(), email, password, until, null,
            new AssignmentDraft(courier, parcels), null));
        return new BrowserAssignment(outcome.id(), outcome.operationKey());
    }

    private record PendingRelease(UUID courier, com.elogistic.backend.dispatch.api.StationDeliveryRelease.Reference reference,
                                  List<StationParcelReads.Label> labels) {}

    private record BrowserWrite(UUID id, UUID operationKey) {}

    static StationReleaseWorkflowPostgresCases.BrowserConfirmation confirmBrowserRelease(AdminOnboardingPostgresFixture fixture,
            UUID site, String email, String password, UUID courier,
            com.elogistic.backend.dispatch.api.StationDeliveryRelease.Reference reference,
            List<StationParcelReads.Label> labels, java.time.Instant until) throws Exception {
        assertEquals(2, labels.size());
        var outcome = java.util.Objects.requireNonNull(verifyOpsPage(fixture, site,
            labels.stream().map(StationParcelReads.Label::parcelId).toList(), email, password, until, null, null,
            new PendingRelease(courier, reference, List.copyOf(labels))));
        return new StationReleaseWorkflowPostgresCases.BrowserConfirmation(outcome.operationKey(), outcome.id());
    }

    private static BrowserWrite verifyOpsPage(AdminOnboardingPostgresFixture fixture, UUID site, List<UUID> parcels,
            String email, String password, java.time.Instant until, Released released, AssignmentDraft draft,
            PendingRelease pending) throws Exception {
        assertTrue(Boolean.getBoolean("test.pod.full-application"));
        assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
        var web = java.nio.file.Path.of("../../app/frontend/web").toAbsolutePath().normalize();
        var code = CourierNativeAuthOnlyFixture.read(fixture,
            "SELECT code FROM dispatch.carrier_site WHERE id='" + site + "'::uuid");
        try (var prepared = CourierNativeHttpsPreparation.forRun("");
             var smtp = new CustomerSmtpTestInbox(0, false, false, 250, null, 120000);
             var frontend = new CourierNativeOpsWebHost(prepared, web, until, false, false,
                 draft == null && pending == null ? null : site,
                 pending == null ? null : pending.reference().assignmentId())) {
            assertNotNull(prepared.jar);
            var settings = LinehaulRoutedReceivingMainBrowserPostgresCases.properties(fixture, web, prepared, frontend, smtp);
            settings.put("shipping.pilot.destination-delivery-read-enabled", true);
            settings.put("shipping.pilot.delivery-restrictions-enabled", true);
            settings.put("shipping.pilot.delivery-restrictions-policy-reference", "M3-OPS09A-LOCAL-20261204");
            settings.put("shipping.pilot.delivery-restrictions-policy-version", "1");
            settings.put("shipping.pilot.current-delivery-facts-enabled", true);
            settings.put("shipping.pilot.current-delivery-facts-policy-reference", "M4-CURRENT-DELIVERY-FACTS-20261206");
            settings.put("shipping.pilot.current-delivery-facts-policy-version", "1");
            var page = S003CustomerBrowserRuntime.ExistingOpsPage.FINAL_ELIGIBILITY;
            var input = new java.util.HashMap<String,Object>(java.util.Map.of("email", email, "password", password,
                "siteId", site, "siteCode", code, "parcels", parcels));
            if (released != null || draft != null || pending != null) {
                settings.put("shipping.pilot.delivery-assignments-enabled", true);
                settings.put("shipping.pilot.delivery-assignments-policy-reference", "M4-DELIVERY-ASSIGNMENT-LOCAL-20261206");
                settings.put("shipping.pilot.delivery-assignments-policy-version", "1");
            }
            if (draft != null) {
                page = S003CustomerBrowserRuntime.ExistingOpsPage.ASSIGNMENT_CREATE;
                input.put("courierId", draft.courier());
                input.put("parcels", draft.parcels());
            }
            if (released != null) {
                page = S003CustomerBrowserRuntime.ExistingOpsPage.FINAL_RELEASE;
                input.put("assignment", released.assignment());
                input.put("movement", released.movement());
                input.put("courier", released.courier());
            }
            if (pending != null) {
                page = S003CustomerBrowserRuntime.ExistingOpsPage.FINAL_RELEASE_CONFIRM;
                input.remove("parcels");
                input.put("labels", pending.labels());
                input.put("assignmentId", pending.reference().assignmentId());
                input.put("assignmentVersion", pending.reference().assignmentVersion());
                input.put("courierId", pending.courier());
            }
            if (released != null || pending != null) {
                settings.put("shipping.pilot.station-delivery-release-enabled", true);
                settings.put("shipping.pilot.station-delivery-release-policy-reference", "M4-STATION-DELIVERY-RELEASE-LOCAL-20261206");
                settings.put("shipping.pilot.station-delivery-release-policy-version", "1");
            }
            try (var process = CourierCompletionFullBackendProcess.start(settings, prepared.directory, prepared.tls(), prepared.origin.toString())) {
                prepared.ready(until);
                frontend.start(process::isAlive);
                var outcome = prepared.directory.resolve(pending == null ? "onward-assignment-created-private.json"
                    : "onward-release-confirmed-private.json");
                try {
                    S003CustomerBrowserRuntime.verifyExistingOpsPage(prepared, frontend.origin(), smtp, page, input);
                    prepared.requireCurrent();
                    assertTrue(process.isAlive());
                    if (draft == null && pending == null) return null;
                    assertTrue(java.nio.file.Files.isRegularFile(outcome));
                    assertFalse(java.nio.file.Files.isSymbolicLink(outcome));
                    assertTrue(java.nio.file.Files.size(outcome) <= 256);
                    var result = tools.jackson.databind.json.JsonMapper.builder().build()
                        .readTree(java.nio.file.Files.readAllBytes(outcome));
                    String binding = pending == null ? "assignmentId" : "movementId";
                    assertEquals(Set.of(binding, "operationKey"), result.propertyNames());
                    return new BrowserWrite(UUID.fromString(result.get(binding).asString()),
                        UUID.fromString(result.get("operationKey").asString()));
                } finally {
                    if (draft != null || pending != null) java.nio.file.Files.deleteIfExists(outcome);
                }
            }
        }
    }

    private static void revoke(CurrentLegCommandPostgresCases.Scope scope, WorkforceSiteAssignments.Grant grant) {
        scope.administration().execute(scope.request(), grant.accountId(), context -> {
            var command = new com.elogistic.backend.identity.api.WorkforceCommands.ScopeMutation(grant.accountId(),
                grant.version(), "REVOKE_SITE", null, grant.id(), null, null, null, "Completed owned onward journey");
            var plan = scope.workforce().prepareScope(context, UUID.randomUUID(), command);
            return scope.assignments().revoke(StationSortingCommandPostgresCases.grantAccess(context, plan), grant.version());
        });
    }

    private static void grant(DataSource source, CurrentLegCommandPostgresCases.Scope scope, List<WorkforceSiteAssignments.Grant> added,
            UUID account, UUID site, List<String> permissions) {
        for (String permission : permissions) {
            added.add(LinehaulPlanningCommandPostgresCases.grant(source, scope.request(), account, site, permission,
                scope.until(), scope.administration(), scope.workforce(), scope.assignments()));
        }
    }

    private LinehaulOnwardFinalPostgresCases() {}
}
