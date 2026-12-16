package com.elogistic.backend.demo;

import com.elogistic.backend.testsupport.ReviewedMigrationBaseline;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.parallel.*;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

@Tag("task-c")
@Testcontainers
@Execution(ExecutionMode.SAME_THREAD)
class PostgresTestcontainersTests {
    @Container static final PostgreSQLContainer POSTGRES=PostgresTestcontainersSupport.container();

    @Test void pickupRequestLockSerializesChangesAndReleasesAfterCommit() throws Exception {
        var db = PostgresTestcontainersSupport.database(POSTGRES);
        try {
            new com.elogistic.backend.workflow.internal.PickupRequestLockPostgresCases(db)
                    .serializesChangesAndReleasesAfterCommit();
        } finally {
            com.elogistic.backend.testsupport.OwnedTestDatabase.release(db);
        }
    }

    @Test void pickupRequestLockSharesReadsAndDeniesUpgrades() throws Exception {
        var db = PostgresTestcontainersSupport.database(POSTGRES);
        try {
            new com.elogistic.backend.workflow.internal.PickupRequestLockPostgresCases(db)
                    .sharesReadsAndDeniesUpgrades();
        } finally {
            com.elogistic.backend.testsupport.OwnedTestDatabase.release(db);
        }
    }

    @Test void pickupRequestLockRejectsWrongContextAndIsolation() throws Exception {
        var db = PostgresTestcontainersSupport.database(POSTGRES);
        try {
            new com.elogistic.backend.workflow.internal.PickupRequestLockPostgresCases(db)
                    .rejectsWrongContextAndIsolation();
        } finally {
            com.elogistic.backend.testsupport.OwnedTestDatabase.release(db);
        }
    }

    @Test void pickupRequestLockRequiresExplicitHistoryThroughCommit() throws Exception {
        var db = PostgresTestcontainersSupport.database(POSTGRES);
        try {
            db.flyway("89").migrate();
            new com.elogistic.backend.workflow.internal.PickupRequestLockPostgresCases(db)
                    .missingHistoryCannotAuthorizeChanges();
        } finally {
            com.elogistic.backend.testsupport.OwnedTestDatabase.release(db);
        }
    }

    @Test void pickupAssignmentCommandRequiresSourceAndRetainsActorKey() throws Exception {
        var db = PostgresTestcontainersSupport.database(POSTGRES);
        try {
            db.flyway("89").migrate();
            new com.elogistic.backend.workflow.internal.PickupRequestLockPostgresCases(db)
                    .assignmentCommandRequiresSourceAndRetainsActorKey();
        } finally {
            com.elogistic.backend.testsupport.OwnedTestDatabase.release(db);
        }
    }

    @Test void pickupCollectionCommandRequiresAssignmentAndRollsBackOnCaughtDenial() throws Exception {
        var db = PostgresTestcontainersSupport.database(POSTGRES);
        try {
            db.flyway("89").migrate();
            new com.elogistic.backend.workflow.internal.PickupRequestLockPostgresCases(db)
                    .collectionCommandRequiresAssignmentAndRollsBackOnCaughtDenial();
        } finally {
            com.elogistic.backend.testsupport.OwnedTestDatabase.release(db);
        }
    }

    @Test void pickupScheduleRequiresSlotLockAndSerializesCourierAcrossConnections() throws Exception {
        var db = PostgresTestcontainersSupport.database(POSTGRES);
        try {
            db.flyway("89").migrate();
            new com.elogistic.backend.workflow.internal.PickupRequestLockPostgresCases(db)
                    .scheduleLocksBeforeObservingCapacity();
        } finally {
            com.elogistic.backend.testsupport.OwnedTestDatabase.release(db);
        }
    }

    @Test void pickupStationRequiresCurrentGrantsAndCommittedAssignmentBeforeOrders() throws Exception {
        var db = PostgresTestcontainersSupport.database(POSTGRES);
        try {
            db.flyway("89").migrate();
            new com.elogistic.backend.workflow.internal.PickupRequestLockPostgresCases(db)
                    .stationDeniesBeforeOrders();
        } finally {
            com.elogistic.backend.testsupport.OwnedTestDatabase.release(db);
        }
    }

    @Test void pickupRequestLockChecksRollbackAndSavepointLoss() throws Exception {
        var db = PostgresTestcontainersSupport.database(POSTGRES);
        try {
            new com.elogistic.backend.workflow.internal.PickupRequestLockPostgresCases(db)
                    .checksRollbackAndSavepointLoss();
        } finally {
            com.elogistic.backend.testsupport.OwnedTestDatabase.release(db);
        }
    }

    @Test void publicTrackingReferenceFreshUpgradeBackfillImmutablePrivilegesCollisionAndReplay()throws Exception {
        new com.elogistic.backend.workflow.internal.web.PublicTrackingReferencePostgresCases(POSTGRES).freshUpgradeBackfillImmutablePrivilegesCollisionAndReplay();
    }

    @Test void shipmentNoticeFreshUpgradeExactAclImmutableDedupStateRollbackAndConcurrency()throws Exception {
        new com.elogistic.backend.workflow.internal.web.ShipmentNoticePersistencePostgresCases(POSTGRES).freshUpgradeExactAclImmutableDedupStateRollbackAndConcurrency();
    }

    @AfterAll static void verifyFinalPolicy() throws Exception { PostgresTestcontainersSupport.verifyRuntime(POSTGRES); }

    @Test void ownedDatabaseReleaseRetainsNeighborAndRefusesMismatchedIdentity() throws Exception {
        Database first=PostgresTestcontainersSupport.database(POSTGRES), neighbor=PostgresTestcontainersSupport.database(POSTGRES);
        marker(neighbor);
        for(String name:List.of("elogistics_dev","postgres","task_c_invalid",first.name()+"; SELECT 1")) {
            Database foreign=new Database(name,first.owner(),first.migrator(),first.runtime(),first.migrationPassword(),first.runtimePassword(),POSTGRES);
            assertThrows(IllegalArgumentException.class,()->com.elogistic.backend.testsupport.OwnedTestDatabase.release(foreign));
        }
        Database mismatch=new Database(first.name(),neighbor.owner(),first.migrator(),first.runtime(),first.migrationPassword(),first.runtimePassword(),POSTGRES);
        assertThrows(IllegalArgumentException.class,()->com.elogistic.backend.testsupport.OwnedTestDatabase.release(mismatch));
        com.elogistic.backend.testsupport.OwnedTestDatabase.release(first);
        com.elogistic.backend.testsupport.OwnedTestDatabase.release(first);
        try(var admin=DriverManager.getConnection(PostgresTestcontainersSupport.currentUrl(POSTGRES,"postgres"),POSTGRES.getUsername(),POSTGRES.getPassword());var q=admin.prepareStatement("SELECT count(*) FROM pg_database WHERE datname=?")) {
            q.setString(1,first.name());try(var rows=q.executeQuery()){assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
        }
        assertMarker(neighbor);
        com.elogistic.backend.testsupport.OwnedTestDatabase.release(neighbor);
    }

    @Test void ownedDatabaseReleaseRefusesLiveConnectionsAndChangedOwner() throws Exception {
        Database target=PostgresTestcontainersSupport.database(POSTGRES), neighbor=PostgresTestcontainersSupport.database(POSTGRES);
        try(var active=target.runtimeConnection()) {
            assertThrows(IllegalStateException.class,()->com.elogistic.backend.testsupport.OwnedTestDatabase.release(target));
            assertTrue(active.isValid(2));
        }
        try(var admin=DriverManager.getConnection(PostgresTestcontainersSupport.currentUrl(POSTGRES,"postgres"),POSTGRES.getUsername(),POSTGRES.getPassword());var q=admin.createStatement()) {
            q.execute("ALTER DATABASE "+target.name()+" OWNER TO "+neighbor.owner());
            try { assertThrows(IllegalStateException.class,()->com.elogistic.backend.testsupport.OwnedTestDatabase.release(target)); }
            finally { q.execute("ALTER DATABASE "+target.name()+" OWNER TO "+target.owner()); }
        }
        com.elogistic.backend.testsupport.OwnedTestDatabase.release(target);
        com.elogistic.backend.testsupport.OwnedTestDatabase.release(neighbor);
    }

    @Test void ownedDatabaseReleaseWaitsForOwnerToCloseConnectionWithoutForce() throws Exception {
        Database target=PostgresTestcontainersSupport.database(POSTGRES);
        try(var scheduler=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();var connection=target.runtimeConnection()) {
            var closed=scheduler.schedule(()->{connection.close();return true;},2,java.util.concurrent.TimeUnit.SECONDS);
            com.elogistic.backend.testsupport.OwnedTestDatabase.release(target);
            assertTrue(closed.isDone(),"Cleanup must wait for the connection owner, never terminate its session");
            assertTrue(closed.get(5,java.util.concurrent.TimeUnit.SECONDS));
        } finally { com.elogistic.backend.testsupport.OwnedTestDatabase.release(target); }
    }

    @Test void actualPostgres18UsesPinnedIsolatedContainer() throws Exception {
        PostgresTestcontainersSupport.verifyRuntime(POSTGRES);
        try(Connection c=DriverManager.getConnection(PostgresTestcontainersSupport.currentUrl(POSTGRES,"postgres"),POSTGRES.getUsername(),POSTGRES.getPassword());Statement s=c.createStatement()) {
            assertEquals("PostgreSQL",c.getMetaData().getDatabaseProductName());assertEquals(18,c.getMetaData().getDatabaseMajorVersion());
            for(String setting:List.of("fsync","synchronous_commit")) try(ResultSet r=s.executeQuery("SHOW "+setting)) { assertTrue(r.next());assertEquals("on",r.getString(1)); }
        }
    }

    @Test void coldStartAppliesV1AndV2() throws Exception {
        Database db=PostgresTestcontainersSupport.database(POSTGRES);
        Flyway flyway=db.flyway("latest");assertEquals(0,flyway.info().applied().length);
        // Retain the report-policy method identity and assert the complete current stream.
        assertEquals(ReviewedMigrationBaseline.COUNT,flyway.migrate().migrationsExecuted);assertTrue(flyway.validateWithResult().validationSuccessful);
        assertEquals(ReviewedMigrationBaseline.VERSIONS,Arrays.stream(flyway.info().applied()).map(m->m.getVersion().toString()).toList());
    }

    private List<String> checksums(Flyway flyway) { return Arrays.stream(flyway.info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList(); }
    private void marker(Database db) throws SQLException {
        try(Connection c=db.migrationConnection();Statement s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());s.execute("CREATE TABLE platform.task_c_marker(id integer PRIMARY KEY,value text NOT NULL)");
            s.execute("INSERT INTO platform.task_c_marker VALUES (1,'preserve-task-c')");
        }
    }
    private void assertMarker(Database db) throws SQLException {
        try(Connection c=db.migrationConnection();Statement s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());try(ResultSet r=s.executeQuery("SELECT value FROM platform.task_c_marker WHERE id=1")) { assertTrue(r.next());assertEquals("preserve-task-c",r.getString(1)); }
        }
    }

    @Test void validateAndRerunPreserveDataAndChecksums() throws Exception {
        Database db=PostgresTestcontainersSupport.database(POSTGRES);Flyway prior=db.flyway("78");prior.migrate();marker(db);
        var oldHistory=checksums(prior);Flyway flyway=db.flyway("latest");
        assertEquals(ReviewedMigrationBaseline.pendingVersionsAfter("78"),Arrays.stream(flyway.info().pending()).map(m->m.getVersion().toString()).toList());
        assertEquals(ReviewedMigrationBaseline.pendingAfter("78"),flyway.migrate().migrationsExecuted);
        assertEquals(oldHistory,checksums(flyway).subList(0,oldHistory.size()));assertMarker(db);
        var before=checksums(flyway);flyway.validate();assertEquals(0,flyway.migrate().migrationsExecuted);
        assertEquals(before,checksums(flyway));assertMarker(db);
        try(var c=db.runtimeConnection();var q=c.createStatement()){
            try(var rows=q.executeQuery("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch' AND p.proname LIKE 'linehaul_reroute_%' AND has_function_privilege(current_user,p.oid,'EXECUTE')")){assertTrue(rows.next());assertEquals(2,rows.getInt(1));}
            for(String table:List.of("linehaul_reroute_policy","linehaul_reroute_revision","linehaul_reroute_item")){
                try(var rows=q.executeQuery("SELECT has_table_privilege(current_user,'dispatch."+table+"','SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')")){assertTrue(rows.next());assertFalse(rows.getBoolean(1));}
            }
            assertEquals("42501",assertThrows(SQLException.class,()->q.execute("SELECT dispatch.configure_local_reroute_policy('TEST',0,'NETWORK_REROUTE_LOCAL_V1',clock_timestamp())")).getSQLState());
        }
        try(var c=db.migrationConnection();var q=c.createStatement()){
            q.execute("SET ROLE "+db.owner());
            for(String table:List.of("linehaul_reroute_policy","linehaul_reroute_revision","linehaul_reroute_item"))try(var rows=q.executeQuery("SELECT count(*) FROM dispatch."+table)){assertTrue(rows.next());assertEquals(0,rows.getInt(1),"No policy seed or business rows from forward migration");}
        }
    }

    @Test void upgradeV1ToV2PreservesExistingData() throws Exception {
        Database db=PostgresTestcontainersSupport.database(POSTGRES);assertEquals(1,db.flyway("1").migrate().migrationsExecuted);marker(db);
        Flyway latest=db.flyway("2");assertEquals(1,latest.migrate().migrationsExecuted);latest.validate();
        assertEquals(2,latest.info().applied().length);assertMarker(db);assertEquals(0,latest.migrate().migrationsExecuted);
    }

    @Test void schemasAndObjectsBelongToOwner() throws Exception {
        Database db=PostgresTestcontainersSupport.database(POSTGRES);db.flyway("latest").migrate();
        try(Connection c=db.migrationConnection();Statement s=c.createStatement()) {
            try(ResultSet r=s.executeQuery("SELECT session_user,current_user")) { assertTrue(r.next());assertEquals(db.migrator(),r.getString(1));assertEquals(db.migrator(),r.getString(2)); }
            s.execute("SET ROLE "+db.owner());
            try(ResultSet r=s.executeQuery("SELECT current_user")) { assertTrue(r.next());assertEquals(db.owner(),r.getString(1)); }
            try(ResultSet r=s.executeQuery("SELECT count(*) FROM pg_namespace WHERE nspowner=(SELECT oid FROM pg_roles WHERE rolname='"+db.owner()+"') AND nspname IN ('platform','identity','merchant','orders','pricing','warehouse','dispatch','finance','routing','notification')")) { assertTrue(r.next());assertEquals(10,r.getInt(1)); }
            // Exact current inventory, including the explicit V50/V57 Identity authority tables.
            Set<String> expectedTables=Set.of(
                "merchant.pickup_slot_revision","orders.pickup_request_revision","dispatch.pickup_assignment",
                "dispatch.pickup_assignment_item","dispatch.pickup_attempt","dispatch.pickup_attempt_item",
                "dispatch.pickup_receiving_scan","dispatch.pickup_receiving_receipt","dispatch.pickup_receiving_item",
                "dispatch.linehaul_incident_policy","dispatch.linehaul_incident_case","dispatch.linehaul_incident_case_event","dispatch.linehaul_reroute_policy","dispatch.linehaul_reroute_revision","dispatch.linehaul_reroute_item","dispatch.linehaul_incident_report","dispatch.delivery_release_scan","dispatch.delivery_release_confirmation","orders.delivery_pod_reservation","orders.delivery_pod_evidence","orders.delivery_attempt","dispatch.delivery_assignment","dispatch.delivery_assignment_item","dispatch.delivery_assignment_source","dispatch.delivery_assignment_revision","orders.terminal_delivery_source","orders.terminal_delivery_revision","orders.delivery_restriction_revision","dispatch.linehaul_transport_event","dispatch.linehaul_receiving_scan","dispatch.linehaul_receiving_receipt","dispatch.linehaul_receiving_item","dispatch.linehaul_receiving_discrepancy","dispatch.linehaul_handover_scan","dispatch.linehaul_handover_confirmation","dispatch.custody_movement","dispatch.custody_movement_item","dispatch.linehaul_shipment_occurrence","dispatch.linehaul_manifest_allocation","dispatch.linehaul_trip","dispatch.linehaul_trip_assignment","dispatch.linehaul_trip_revision","notification.shipment_notice","dispatch.station_manifest","dispatch.station_manifest_revision","dispatch.station_manifest_item","dispatch.station_manifest_seal","dispatch.station_sort_decision","dispatch.station_sort_current","dispatch.station_parcel_allocation","dispatch.station_command_receipt","dispatch.station_command_audit","identity.finance_charge_capability","identity.finance_charge_capability_audit","identity.finance_charge_capability_receipt","identity.finance_charge_admission_audit","pricing.tariff_draft","pricing.tariff_draft_revision","pricing.tariff_publication","pricing.tariff_command_receipt","pricing.tariff_audit","merchant.network_coverage_version","merchant.network_coverage_audit","merchant.network_coverage_receipt","dispatch.network_command_audit","dispatch.network_command_receipt","identity.workforce_audit","identity.workforce_command_receipt","identity.workforce_query_snapshot","identity.workforce_query_page","identity.workforce_account_change","identity.workforce_scope_intent","identity.workforce_scope_completion","dispatch.workforce_assignment_receipt","identity.pricing_capability","identity.pricing_capability_audit","identity.pricing_capability_receipt","identity.pricing_admission_audit","merchant.application_review_comment","merchant.organization_governance_policy","merchant.organization_governance_case","merchant.organization_governance_event","merchant.organization_governance_receipt","merchant.organization_case_review","merchant.organization_current_owner","dispatch.carrier_site","dispatch.carrier_site_version","dispatch.carrier_site_link","dispatch.operational_site_assignment","dispatch.network_operator_audit","dispatch.network_operator_receipt","identity.admin_governance_reauthentication","identity.business_contact_attestation","identity.governance_proof_receipt","merchant.application_policy","merchant.business_reviewer_scope","merchant.governance_event","merchant.governance_receipt","merchant.application_revision","merchant.application_evidence_reservation","merchant.application_evidence","merchant.application_revision_evidence","merchant.application_reviewer_assignment","merchant.business_key_registry","merchant.application_activation","notification.merchant_application_notice","identity.local_admin_environment","identity.local_admin_principal","identity.local_admin_operator_receipt","identity.local_staff_environment","identity.local_staff_principal","identity.local_staff_operator_receipt","orders.support_grant_operator_receipt","orders.organization_claim_intake","orders.organization_claim_intake_event","orders.organization_claim_intake_receipt","orders.organization_claim_evidence","orders.organization_claim_notice","orders.organization_support_ticket","orders.organization_support_message","orders.organization_support_assignment","orders.organization_support_assignment_event","orders.organization_support_case_assignment","orders.organization_support_staff_scope","orders.organization_support_notification_preference","orders.organization_support_notice","orders.organization_support_receipt","orders.organization_support_audit","orders.organization_support_window","orders.support_operator_audit","merchant.team_policy","merchant.team_invitation","merchant.team_invitation_grant","merchant.team_audit","merchant.team_command_receipt","merchant.facility_default","merchant.facility_team","merchant.facility_responsibility","merchant.facility_version","merchant.facility_command_receipt","merchant.facility_audit","merchant.facility_grant_audit","orders.merchant_parcel_preparation","orders.merchant_preparation_check","orders.merchant_handover_preparation","orders.merchant_handover_shipment","orders.merchant_handover_check","orders.merchant_facility_work_event","orders.merchant_facility_work_receipt","merchant.organization_contact","merchant.organization_contact_version","merchant.organization_contact_default","merchant.organization_contact_command_receipt","merchant.organization_contact_audit","merchant.organization_contact_import_job","merchant.organization_contact_import_row","merchant.organization_contact_export_audit","orders.organization_action_task","orders.organization_action_event","orders.organization_action_command_receipt","notification.organization_action_notice","orders.organization_report_export_audit","orders.organization_shipment_assignment","orders.organization_shipment_assignment_event","orders.organization_shipment_assignment_receipt","orders.organization_shipment_export_audit","platform.flyway_schema_history", "identity.demo_account",
                "merchant.demo_merchant", "orders.demo_shipment", "orders.demo_event", "orders.demo_operation",
                "identity.user_account", "identity.account_grant", "identity.auth_session", "identity.refresh_token",
                "identity.action_proof", "identity.csrf_binding", "identity.command_receipt", "identity.audit_entry", "identity.realm", "identity.invitation_outbox", "identity.rate_limit_subject", "identity.rate_limit_attempt", "identity.customer_identifier", "identity.customer_auth_session", "identity.customer_refresh_token", "identity.customer_csrf_binding", "identity.customer_enrollment", "identity.customer_phone_contact", "identity.customer_proof", "identity.customer_delivery", "identity.customer_command_receipt", "identity.customer_proof_receipt", "identity.customer_security_receipt", "identity.customer_owner_consent_receipt",
                "merchant.customer_profile", "merchant.customer_profile_version", "merchant.business_audit", "merchant.command_receipt", "merchant.application", "merchant.application_draft_version", "merchant.customer_address", "merchant.customer_address_version", "orders.shipping_draft", "orders.shipping_draft_version", "orders.shipping_draft_audit", "orders.shipping_draft_receipt", "merchant.pilot_coverage_dataset", "merchant.pilot_area", "merchant.pilot_route", "pricing.pilot_tariff_version", "pricing.pilot_quote", "orders.pilot_shipment", "orders.pilot_parcel", "orders.pilot_booking_receipt", "finance.pilot_shipping_obligation","dispatch.pilot_station","dispatch.pilot_station_assignment","dispatch.pilot_station_assignment_audit","dispatch.pilot_intake_scan","dispatch.pilot_intake_acceptance","dispatch.pilot_custody","dispatch.pilot_intake_receipt","dispatch.pilot_intake_audit","orders.pilot_tracking_event","orders.pilot_parcel_event",
                "orders.personal_support_ticket","orders.personal_support_message","orders.support_staff_grant","orders.personal_support_assignment","orders.support_command_receipt","orders.support_business_audit","orders.support_request_window","merchant.organization","merchant.membership","merchant.member_grant","merchant.workspace_audit","merchant.workspace_command_receipt","merchant.facility","orders.organization_preparation","orders.organization_preparation_version","orders.organization_preparation_receipt","orders.organization_preparation_audit","orders.organization_import_job","orders.organization_import_row","pricing.organization_pilot_contract","pricing.organization_quote_receipt","orders.organization_booking_receipt");
            Map<String,String> actualTables=new TreeMap<>();
            try(ResultSet r=s.executeQuery("SELECT schemaname||'.'||tablename,tableowner FROM pg_tables WHERE schemaname IN ('platform','identity','merchant','orders','pricing','finance','dispatch','notification')")) {
                while(r.next()) actualTables.put(r.getString(1),r.getString(2));
            }
            assertEquals(expectedTables,actualTables.keySet());
            Set<String> identityWriterTables=Set.of("identity.finance_charge_capability","identity.finance_charge_capability_audit","identity.finance_charge_capability_receipt","identity.finance_charge_admission_audit","identity.pricing_capability","identity.pricing_capability_audit","identity.pricing_capability_receipt","identity.pricing_admission_audit","identity.workforce_audit","identity.workforce_command_receipt","identity.workforce_query_snapshot","identity.workforce_query_page","identity.workforce_account_change","identity.workforce_scope_intent","identity.workforce_scope_completion");
            Map<String,String> expectedOwners=expectedTables.stream().collect(java.util.stream.Collectors.toMap(java.util.function.Function.identity(),table->Set.of("merchant.network_coverage_version","merchant.network_coverage_audit","merchant.network_coverage_receipt").contains(table)?"merchant_coverage_reader":identityWriterTables.contains(table)?"identity_staff_writer":Set.of("dispatch.workforce_assignment_receipt","dispatch.network_command_audit","dispatch.network_command_receipt").contains(table)?"dispatch_network_writer":db.owner()));
            assertEquals(expectedOwners,actualTables,"Every expected table must retain its exact authorized owner");
            // Cross-check the same canonical-owner subset asserted by Foundation.
            assertEquals(228L,actualTables.values().stream().filter(db.owner()::equals).count());
            Set<String> realmFunctions=new HashSet<>();
            try(ResultSet r=s.executeQuery("SELECT p.proname,pg_get_userbyid(p.proowner),p.prosecdef FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='identity' AND p.proname IN ('bootstrap_system_realm_admin','activate_system_realm')")) {
                while(r.next()) { assertTrue(realmFunctions.add(r.getString(1)));assertEquals(db.owner(),r.getString(2));assertFalse(r.getBoolean(3)); }
            }
            assertEquals(Set.of("bootstrap_system_realm_admin","activate_system_realm"),realmFunctions);
        }
    }

    @Test void runtimeCannotDdlAssumeOwnerOrReadHistory() throws Exception {
        Database db=PostgresTestcontainersSupport.database(POSTGRES);db.flyway("latest").migrate();
        for(String statement:List.of("CREATE SCHEMA forbidden_runtime","CREATE TABLE orders.forbidden_runtime(id integer)","CREATE TABLE public.forbidden_runtime(id integer)","ALTER TABLE orders.demo_shipment ADD COLUMN forbidden integer","DROP TABLE orders.demo_event","TRUNCATE orders.demo_shipment","SET ROLE "+db.owner(),"SELECT * FROM platform.flyway_schema_history")) {
            try(Connection c=db.runtimeConnection();Statement s=c.createStatement()) { assertEquals(db.runtime(),c.getMetaData().getUserName());assertEquals("42501",assertThrows(SQLException.class,()->s.execute(statement)).getSQLState()); }
        }
        try(Connection c=db.runtimeConnection();Statement s=c.createStatement()) {
            try(ResultSet r=s.executeQuery("SELECT rolcanlogin FROM pg_roles WHERE rolname='"+db.owner()+"'")) { assertTrue(r.next());assertFalse(r.getBoolean(1)); }
            try(ResultSet r=s.executeQuery("SELECT bool_or(rolsuper OR rolcreatedb OR rolcreaterole) FROM pg_roles WHERE rolname IN ('"+db.runtime()+"','"+db.migrator()+"')")) { assertTrue(r.next());assertFalse(r.getBoolean(1)); }
        }
    }

    @Test void restartPreservesCommittedDataAndHistory() throws Exception {
        Database db=PostgresTestcontainersSupport.database(POSTGRES);Flyway flyway=db.flyway("latest");flyway.migrate();marker(db);var before=checksums(flyway);
        String id=POSTGRES.getContainerId();PostgresTestcontainersSupport.restart(POSTGRES);
        assertEquals(id,POSTGRES.getContainerId());assertMarker(db);assertEquals(before,checksums(db.flyway("latest")));
        db.flyway("latest").validate();assertEquals(0,db.flyway("latest").migrate().migrationsExecuted);
    }
}
