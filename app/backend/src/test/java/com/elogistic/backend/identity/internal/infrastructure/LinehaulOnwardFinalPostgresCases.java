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
            // Only the driver-outage variant already upgrades the populated fixture after Trip creation.
            if (!Boolean.getBoolean("test.onward.transfer-driver-outage-web-main")) {
                CurrentLegCommandPostgresCases.upgradeTripPlanningFromV86(fixture);
            }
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
                verifyOpsPage(fixture, journey, staffName, password, scope.until(), null);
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
                        verifyOpsPage(fixture, journey, staffName, password, scope.until(), released);
                    }
                    ReleasedRerouteTrackingChecks.verify(source, labels);
                    if (Boolean.getBoolean("test.onward.released-customer-browser")) {
                        var shipments = labels.stream().map(StationParcelReads.Label::shipmentId).distinct().toList();
                        assertEquals(1, shipments.size());
                        S003CustomerBrowserRuntime.verifyReleasedCustomerBrowser(source, shipments.getFirst(),
                            Set.copyOf(journey.parcels()));
                    }
                }, () -> {
                    // Use the still-current finite grants. Do not reuse a pre-assignment session.
                    try (var login = sessions.loginIdentity(new IdentitySessionCommands.Login(staffName, password, UUID.randomUUID()))) {
                        var ops = StationSortingCommandPostgresCases.admission(source, login.access());
                        DestinationDeliveryPhysicalPostgresCases.verifyAfterDelivery(
                            fixture, source, ops, journey.destination(), journey.parcels());
                        System.out.println("OPS09_POST_DELIVERY_POOL_VERIFIED");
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

    private static void verifyOpsPage(AdminOnboardingPostgresFixture fixture, Journey journey,
            String email, String password, java.time.Instant until, Released released) throws Exception {
        var page = S003CustomerBrowserRuntime.ExistingOpsPage.FINAL_ELIGIBILITY;
        var input = new java.util.HashMap<String,Object>(java.util.Map.of("parcels", journey.parcels()));
        if (released != null) {
            page = S003CustomerBrowserRuntime.ExistingOpsPage.FINAL_RELEASE;
            input.put("assignment", released.assignment());
            input.put("movement", released.movement());
            input.put("courier", released.courier());
        }
        runOpsPage(fixture, journey.destination(), email, password, until, page, input);
    }

    record BrowserReceipt(UUID assignmentId, UUID operationKey, UUID movementId, java.time.Instant confirmedAt) {
        BrowserReceipt(UUID assignmentId, UUID operationKey, UUID movementId) {
            this(assignmentId, operationKey, movementId, null);
        }

        com.elogistic.backend.dispatch.api.StationDeliveryRelease.Completed codCompletion() {
            return new com.elogistic.backend.dispatch.api.StationDeliveryRelease.Completed(movementId, confirmedAt);
        }
    }

    static BrowserReceipt createAssignmentInBrowser(AdminOnboardingPostgresFixture fixture, UUID site,
            String email, String password, java.time.Instant until, UUID courier,
            List<StationParcelReads.Label> labels) throws Exception {
        return java.util.Objects.requireNonNull(runOpsPage(fixture, site, email, password, until,
            S003CustomerBrowserRuntime.ExistingOpsPage.FINAL_ASSIGNMENT,
            new java.util.HashMap<>(java.util.Map.of("courier", courier, "labels", List.copyOf(labels)))));
    }

    static BrowserReceipt createCodAssignmentInBrowser(AdminOnboardingPostgresFixture fixture, UUID site,
            String email, String password, java.time.Instant until, UUID courier, NativeCodStation cod) throws Exception {
        return java.util.Objects.requireNonNull(runOpsPage(fixture, site, email, password, cod.bound(until),
            S003CustomerBrowserRuntime.ExistingOpsPage.COD_ASSIGNMENT,
            new java.util.HashMap<>(java.util.Map.of("courier", courier)), null, cod));
    }

    static BrowserReceipt confirmCodReleaseInBrowser(AdminOnboardingPostgresFixture fixture, UUID site,
            String email, String password, java.time.Instant until, UUID courier, NativeCodStation cod,
            BrowserReceipt assignment, CourierNativeHttpsHost.LoadReceipts deviceKeys,
            StationReleaseWorkflowPostgresCases.Recover courierRecover, StationReleaseWorkflowPostgresCases.Read opsRead,
            StationReleaseWorkflowPostgresCases.Read courierRead, StationReleaseWorkflowPostgresCases.Recover opsRecover)
            throws Exception {
        java.util.Objects.requireNonNull(opsRecover);
        assertNull(assignment.movementId());
        assertNotNull(assignment.operationKey());
        var ref=new com.elogistic.backend.dispatch.api.StationDeliveryRelease.Reference(assignment.assignmentId(),1);
        var before=opsRead.run(v->v.workspace());
        var driver=courierRead.run(v->v.workspace());
        cod.requirePending(before,driver,ref,site,courier,deviceKeys,courierRecover);
        var receipt=java.util.Objects.requireNonNull(runOpsPage(fixture,site,email,password,cod.bound(until),
                S003CustomerBrowserRuntime.ExistingOpsPage.COD_RELEASE,
                new java.util.HashMap<>(java.util.Map.of("courier",courier,"assignment",ref.assignmentId(),
                        "version",ref.assignmentVersion(),"codRelease",true)),null,cod));
        assertEquals(ref.assignmentId(),receipt.assignmentId());
        assertNotEquals(assignment.operationKey(),receipt.operationKey());
        var command=new com.elogistic.backend.dispatch.api.StationDeliveryRelease.Command(ref,
                com.elogistic.backend.dispatch.api.StationDeliveryRelease.Operation.CONFIRM,null,true);
        var recovered=opsRecover.run(receipt.operationKey(),command);
        assertTrue(receipt.codCompletion().equals(recovered.completed()),"E_ORIGINAL_RELEASE_RECEIPT_REQUIRED");
        cod.verifyRelease(fixture,before.load(),receipt.movementId(),recovered,opsRead.run(v->v.workspace()),
                courierRead.run(v->v.workspace()));
        return receipt;
    }

    static BrowserReceipt confirmReleaseInBrowser(AdminOnboardingPostgresFixture fixture, UUID site,
            String email, String password, java.time.Instant until, UUID courier,
            List<StationParcelReads.Label> labels, com.elogistic.backend.dispatch.api.StationDeliveryRelease.Reference reference) throws Exception {
        return java.util.Objects.requireNonNull(runOpsPage(fixture, site, email, password, until,
            S003CustomerBrowserRuntime.ExistingOpsPage.FINAL_RELEASE_WRITE,
            new java.util.HashMap<>(java.util.Map.of("courier", courier, "labels", List.copyOf(labels),
                "assignment", reference.assignmentId(), "version", reference.assignmentVersion()))));
    }

    static UUID createTripWithLostResponse(AdminOnboardingPostgresFixture fixture, UUID hub, String email,
            String password, java.time.Instant until, UUID manifest, UUID seal, UUID driver,
            List<StationParcelReads.Label> labels) throws Exception {
        String custody = "SELECT md5(jsonb_agg(to_jsonb(c) ORDER BY c.parcel_id)::text) FROM dispatch.pilot_custody c";
        String before = CourierNativeAuthOnlyFixture.read(fixture, custody);
        assertNotNull(before);
        runOpsPage(fixture, hub, email, password, until, S003CustomerBrowserRuntime.ExistingOpsPage.TRANSFER_CREATE,
            new java.util.HashMap<>(java.util.Map.of("manifestId", manifest, "sealId", seal, "driverId", driver,
                "barcodes", labels.stream().map(StationParcelReads.Label::barcode).toList())));
        assertEquals(before, CourierNativeAuthOnlyFixture.read(fixture, custody));
        // The original command belongs to the Web session. Correlate via the sealed manifest,
        // then recover it through the current Ops admission rather than trusting a browser file.
        try (var connection = fixture.database().migrationConnection()) {
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try (var role = connection.createStatement()) {
                role.execute("SET LOCAL ROLE " + fixture.database().owner());
            }
            try (var query = connection.prepareStatement("""
                    SELECT r.operation_key
                    FROM dispatch.linehaul_trip t
                    JOIN dispatch.linehaul_manifest_allocation x ON x.trip_id=t.id
                        AND x.manifest_id=t.manifest_id AND x.seal_id=t.seal_id
                    JOIN dispatch.station_command_receipt r ON r.target_id=t.id AND r.site_id=t.origin_site_id
                        AND r.operation='TRIP_CREATE' AND r.actor_id=t.created_by
                    JOIN dispatch.station_command_audit a ON a.id=r.audit_id AND a.operation_key=r.operation_key
                        AND a.operation=r.operation AND a.target_id=t.id AND a.result_version=t.version
                    WHERE t.manifest_id=? AND t.seal_id=? AND t.origin_site_id=? AND t.version=1
                    """)) {
                query.setObject(1, manifest);
                query.setObject(2, seal);
                query.setObject(3, hub);
                try (var rows = query.executeQuery()) {
                    assertTrue(rows.next());
                    UUID key = rows.getObject(1, UUID.class);
                    assertFalse(rows.next());
                    return key;
                }
            } finally {
                connection.rollback();
            }
        }
    }

    static void verifyDriverOutage(AdminOnboardingPostgresFixture fixture, UUID hub, String email,
            String password, java.time.Instant until, com.elogistic.backend.dispatch.api.LinehaulPlanning.Trip trip)
            throws Exception {
        var tripSql = "SELECT md5(to_jsonb(t)::text) FROM dispatch.linehaul_trip t WHERE id='" + trip.id() + "'::uuid";
        var receiptSql = "SELECT count(*) FROM dispatch.station_command_receipt WHERE target_id='" + trip.id() + "'::uuid";
        var originalTrip = CourierNativeAuthOnlyFixture.read(fixture, tripSql);
        var originalReceipts = CourierNativeAuthOnlyFixture.read(fixture, receiptSql);
        runOpsPage(fixture, hub, email, password, until, S003CustomerBrowserRuntime.ExistingOpsPage.TRANSFER_DRIVER_OUTAGE,
            new java.util.HashMap<>(java.util.Map.of("tripId", trip.id(), "code", trip.code(),
                "manifestId", trip.manifestId(), "version", trip.version(),
                "barcodes", trip.items().stream().map(com.elogistic.backend.dispatch.api.LinehaulPlanning.Item::barcode).toList())));
        assertEquals(originalTrip, CourierNativeAuthOnlyFixture.read(fixture, tripSql));
        assertEquals(originalReceipts, CourierNativeAuthOnlyFixture.read(fixture, receiptSql));
    }

    static void verifyReassignment(AdminOnboardingPostgresFixture fixture, UUID site, String email, String password,
            java.time.Instant until, UUID assignment, UUID courier, UUID replacement, List<StationParcelReads.Label> labels,
            Runnable reassign) throws Exception {
        runOpsPage(fixture, site, email, password, until, S003CustomerBrowserRuntime.ExistingOpsPage.RELEASE_REASSIGNMENT,
            new java.util.HashMap<>(java.util.Map.of("assignment", assignment, "courier", courier,
                "replacement", replacement, "labels", List.copyOf(labels))), java.util.Objects.requireNonNull(reassign));
    }

    private static BrowserReceipt runOpsPage(AdminOnboardingPostgresFixture fixture, UUID site,
            String email, String password, java.time.Instant until, S003CustomerBrowserRuntime.ExistingOpsPage page,
            java.util.Map<String,Object> input) throws Exception {
        return runOpsPage(fixture, site, email, password, until, page, input, null);
    }

    private static BrowserReceipt runOpsPage(AdminOnboardingPostgresFixture fixture, UUID site,
            String email, String password, java.time.Instant until, S003CustomerBrowserRuntime.ExistingOpsPage page,
            java.util.Map<String,Object> input, Runnable reassign) throws Exception {
        return runOpsPage(fixture, site, email, password, until, page, input, reassign, null);
    }

    private static BrowserReceipt runOpsPage(AdminOnboardingPostgresFixture fixture, UUID site,
            String email, String password, java.time.Instant until, S003CustomerBrowserRuntime.ExistingOpsPage page,
            java.util.Map<String,Object> input, Runnable reassign, NativeCodStation cod) throws Exception {
        boolean codRelease=page == S003CustomerBrowserRuntime.ExistingOpsPage.COD_RELEASE;
        assertEquals(page == S003CustomerBrowserRuntime.ExistingOpsPage.COD_ASSIGNMENT || codRelease, cod != null);
        assertTrue(Boolean.getBoolean("test.pod.full-application"));
        assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
        var web = java.nio.file.Path.of("../../app/frontend/web").toAbsolutePath().normalize();
        var code = CourierNativeAuthOnlyFixture.read(fixture,
            "SELECT code FROM dispatch.carrier_site WHERE id='" + site + "'::uuid");
        input.putAll(java.util.Map.of("email", email, "password", password, "siteId", site, "siteCode", code));
        boolean releaseWrite = codRelease || page == S003CustomerBrowserRuntime.ExistingOpsPage.FINAL_RELEASE_WRITE;
        assertEquals(page == S003CustomerBrowserRuntime.ExistingOpsPage.RELEASE_REASSIGNMENT, reassign != null);
        try (var prepared = CourierNativeHttpsPreparation.forRun("");
             var smtp = new CustomerSmtpTestInbox(0, false, false, 250, null, 120000);
             var frontend = page == S003CustomerBrowserRuntime.ExistingOpsPage.TRANSFER_CREATE
                 ? CourierNativeOpsWebHost.createTrip(prepared, web, until, site)
                 : releaseWrite || reassign != null
                 ? CourierNativeOpsWebHost.stationRelease(prepared, web, until, site, (UUID)input.get("assignment"))
                 : new CourierNativeOpsWebHost(prepared, web, until, false, false,
                     page == S003CustomerBrowserRuntime.ExistingOpsPage.FINAL_ASSIGNMENT || cod != null ? site : null)) {
            assertNotNull(prepared.jar);
            var settings = LinehaulRoutedReceivingMainBrowserPostgresCases.properties(fixture, web, prepared, frontend, smtp);
            settings.put("shipping.pilot.destination-delivery-read-enabled", true);
            settings.put("shipping.pilot.delivery-restrictions-enabled", true);
            settings.put("shipping.pilot.delivery-restrictions-policy-reference", "M3-OPS09A-LOCAL-20261204");
            settings.put("shipping.pilot.delivery-restrictions-policy-version", "1");
            settings.put("shipping.pilot.current-delivery-facts-enabled", true);
            settings.put("shipping.pilot.current-delivery-facts-policy-reference", "M4-CURRENT-DELIVERY-FACTS-20261206");
            settings.put("shipping.pilot.current-delivery-facts-policy-version", "1");
            if (page != S003CustomerBrowserRuntime.ExistingOpsPage.FINAL_ELIGIBILITY
                    && page != S003CustomerBrowserRuntime.ExistingOpsPage.TRANSFER_CREATE) {
                settings.put("shipping.pilot.delivery-assignments-enabled", true);
                settings.put("shipping.pilot.delivery-assignments-policy-reference", "M4-DELIVERY-ASSIGNMENT-LOCAL-20261206");
                settings.put("shipping.pilot.delivery-assignments-policy-version", "1");
            }
            if (releaseWrite || reassign != null || page == S003CustomerBrowserRuntime.ExistingOpsPage.FINAL_RELEASE) {
                settings.put("shipping.pilot.station-delivery-release-enabled", true);
                settings.put("shipping.pilot.station-delivery-release-policy-reference", "M4-STATION-DELIVERY-RELEASE-LOCAL-20261206");
                settings.put("shipping.pilot.station-delivery-release-policy-version", "1");
            }
            if (cod != null) cod.configure(settings);
            try (var process = CourierCompletionFullBackendProcess.start(settings, prepared.directory, prepared.tls(), prepared.origin.toString())) {
                prepared.ready(until);
                frontend.start(process::isAlive);
                if (reassign != null) {
                    // The two empty run-private markers carry no command input. Only the fixture
                    // can issue the original assignment command, with its own fixed actor and load.
                    var scanned = prepared.directory.resolve("release-scan-observed");
                    var changed = prepared.directory.resolve("release-reassigned");
                    try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                        var browser = workers.submit(() -> {
                            S003CustomerBrowserRuntime.verifyExistingOpsPage(prepared, frontend.origin(), smtp, page, input);
                            return null;
                        });
                        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(75);
                        while (!java.nio.file.Files.isRegularFile(scanned, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                            if (browser.isDone()) {
                                browser.get();
                                fail("Browser returned before first scan");
                            }
                            prepared.requireCurrent();
                            assertTrue(process.isAlive() && System.nanoTime() < deadline, "First scan not observed");
                            Thread.sleep(100);
                        }
                        prepared.requireCurrent();
                        reassign.run();
                        java.nio.file.Files.createFile(changed);
                        browser.get(45, java.util.concurrent.TimeUnit.SECONDS);
                    } finally {
                        java.nio.file.Files.deleteIfExists(scanned);
                        java.nio.file.Files.deleteIfExists(changed);
                    }
                } else {
                    if (cod != null) {
                        cod.supply(site,code,input);
                        prepared.requireCurrent();
                    }
                    S003CustomerBrowserRuntime.verifyExistingOpsPage(prepared, frontend.origin(), smtp, page, input);
                }
                prepared.requireCurrent();
                assertTrue(process.isAlive());
                if (!releaseWrite && page != S003CustomerBrowserRuntime.ExistingOpsPage.FINAL_ASSIGNMENT && cod == null) return null;
                var file = prepared.directory.resolve(releaseWrite ? "onward-release-write-result.json" : "onward-assignment-result.json");
                try {
                    assertTrue(java.nio.file.Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS));
                    assertTrue(java.nio.file.Files.size(file) <= 256);
                    var result = tools.jackson.databind.json.JsonMapper.builder().build().readTree(java.nio.file.Files.readAllBytes(file));
                    var fields = codRelease ? Set.of("assignmentId","operationKey","movementId","confirmedAt")
                        : releaseWrite ? Set.of("assignmentId", "operationKey", "movementId") : Set.of("assignmentId", "operationKey");
                    assertEquals(fields, result.propertyNames());
                    return new BrowserReceipt(UUID.fromString(result.get("assignmentId").asString()),
                        UUID.fromString(result.get("operationKey").asString()),
                        releaseWrite ? UUID.fromString(result.get("movementId").asString()) : null,
                        codRelease ? java.time.Instant.parse(result.get("confirmedAt").asString()) : null);
                } finally {
                    java.nio.file.Files.deleteIfExists(file);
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
