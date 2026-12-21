package com.elogistic.backend.dispatch.internal.infrastructure;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** V95.25 on an empty, isolated database. The harness owns both transactions. */
public final class ReturnBindingPostgresCases {
    private ReturnBindingPostgresCases() {}

    public static void verifyEmpty(Connection owner, Connection runtime) throws SQLException {
        assertFalse(owner.getAutoCommit());
        assertFalse(runtime.getAutoCommit());
        String name = scalar(owner, "SELECT current_database()");
        assertTrue(name.matches("argopost_admin_uat_[0-9a-f]{12}"));
        assertEquals(name, scalar(runtime, "SELECT current_database()"));
        assertEquals("t", scalar(owner, """
            SELECT nspowner=current_user::regrole FROM pg_namespace WHERE nspname='dispatch'
            """));
        assertEquals("0", scalar(owner, "SELECT count(*) FROM dispatch.station_command_receipt"));
        assertEquals("f", scalar(owner, "SELECT has_schema_privilege('merchant_coverage_reader','merchant','CREATE')"));
        assertEquals("f", scalar(owner, "SELECT has_table_privilege(current_user,'merchant.network_coverage_version','SELECT')"));
        assertEquals("t", scalar(owner, """
            SELECT p.prosecdef AND p.proowner='merchant_coverage_reader'::regrole
               AND has_function_privilege(current_user,p.oid,'EXECUTE')
               AND NOT EXISTS (SELECT FROM aclexplode(p.proacl) a
                   WHERE a.grantee NOT IN (p.proowner,current_user::regrole::oid))
            FROM pg_proc p WHERE p.oid='merchant.require_published_return_leg(jsonb,jsonb)'::regprocedure
            """));

        // Dates alone are insufficient, even with a plausible link and publishedVersion.
        String window = """
            jsonb_build_object('coverageId',gen_random_uuid(),'publishedVersion',2,
                'effectiveFrom',clock_timestamp()-interval '1 day','effectiveTo',null)
            """;
        scalar(owner, "SELECT dispatch.station_require_coverage_window(" + window + ")");
        for (int revision : List.of(1, 2)) {
            assertEquals("f", scalar(owner, """
                SELECT merchant.require_published_return_leg(jsonb_build_object(
                    'serviceCode','ROAD_STANDARD','originAreaCode','SIM-A2','destinationAreaCode','SIM-A1',
                    'datasetVersion','ARGO-SIM-COVERAGE-1','linkId',gen_random_uuid(),
                    'originSiteId',gen_random_uuid(),'destinationSiteId',gen_random_uuid(),'linkVersion',%d),%s)
                """.formatted(revision, window)));
        }
        assertEquals("f", scalar(owner, "SELECT merchant.require_published_return_leg(null,null)"));
        assertEquals("f", scalar(owner, "SELECT merchant.require_published_return_leg('{}','{}')"));

        // No row is inserted. A changed or omitted selection cannot recover a bound receipt.
        String receipt = """
            SELECT dispatch.check_return_receipt(jsonb_populate_record(
                null::dispatch.station_command_receipt,
                '{"environment":"TEST","return_plan":{"revision":2},"operation":"SORT_CONFIRM"}'::jsonb),
                gen_random_uuid(),1,'TEST',
            """;
        denied(owner, receipt + "null)", "23514", "IDEMPOTENCY_CONFLICT");
        denied(owner, receipt + "'{\"revision\":1}')", "23514", "IDEMPOTENCY_CONFLICT");
        denied(owner, receipt + "'{\"revision\":2}')", "23514", "RETURN_SORT_REQUIRED");

        // V95.25. Both manifest paths must reach the plan guard even when no
        // allocation exists. PostgreSQL resolves the route comparison lazily.
        for (String operation : List.of("MANIFEST_CREATE", "MANIFEST_SEAL")) {
            denied(owner, receipt.replace("SORT_CONFIRM", operation) + "'{\"revision\":2}')",
                    "42501", "RETURN_PLAN_REQUIRED");
        }

        String base = "gen_random_uuid(),gen_random_uuid(),1,'TEST',gen_random_uuid(),";
        String guard = "SELECT dispatch.require_return_plan(" + base;
        String end = ",'{}','{}',ARRAY[gen_random_uuid()],NULL,NULL,false)";
        String missing = "'{\"revision\":2,\"expected\":[{},{}]}'::jsonb";
        denied(owner, guard + "'TRIP_REASSIGN',gen_random_uuid()," + missing + end, "42501", "RETURN_PLAN_REQUIRED");
        denied(owner, guard + "'SORT_CONFIRM',gen_random_uuid()," + missing + end, "42501", "RETURN_PLAN_SET_REQUIRED");
        denied(owner, guard + "'MANIFEST_CREATE',gen_random_uuid(),'{}'" + end, "42501", "RETURN_PLAN_REQUIRED");
        scalar(owner, guard + "'SORT_CONFIRM',gen_random_uuid(),NULL" + end);

        denied(runtime, "SELECT merchant.require_published_return_leg('{}','{}')", "42501", null);
        denied(runtime, "SELECT return_plan FROM dispatch.station_command_receipt LIMIT 0", "42501", null);
        assertEquals("0", scalar(runtime, """
            SELECT count(*) FROM pg_proc p WHERE p.pronamespace='dispatch'::regnamespace
             AND p.proname IN ('require_return_plan','check_return_receipt','check_return_commit')
             AND has_function_privilege(current_user,p.oid,'EXECUTE')
            """));
        for (String function : List.of("station_sort_read", "station_manifest_read", "linehaul_trip_read")) {
            for (String mode : List.of("COMMAND", "REPLAY")) {
                denied(runtime, "SELECT dispatch." + function + "(" + base + "'" + mode
                        + "','{\"returnPlan\":{}}')", "42501", "SESSION_INVALID");
            }
        }
        String keys = base + "gen_random_uuid(),gen_random_uuid(),";
        denied(runtime, "SELECT dispatch.station_sort_confirm(" + keys
                + "'{}','{\"returnPlan\":{}}')", "42501", "SESSION_INVALID");
        for (String op : List.of("CREATE", "SEAL")) {
            denied(runtime, "SELECT dispatch.station_manifest_command(" + keys
                    + "'" + op + "','{}','{\"returnPlan\":{}}')", "42501", "SESSION_INVALID");
        }
        denied(runtime, "SELECT dispatch.linehaul_trip_command(" + keys
                + "'CREATE','{\"returnPlan\":{}}')", "42501", "SESSION_INVALID");
        assertEquals("0", scalar(owner, "SELECT count(*) FROM dispatch.station_command_receipt"));
    }


    /** Optional V95.26. No business rows or assignments are inserted. */
    public static void verifyHandoverEmpty(Connection owner, Connection runtime) throws SQLException {
        verifyEmpty(owner, runtime);
        String trip = "null::dispatch.linehaul_trip";
        String guard = "SELECT dispatch.require_return_handover(" + trip + ",'TEST')";
        denied(owner, guard, "42501", "RETURN_TRIP_REQUIRED");
        denied(runtime, guard, "42501", null);
        // Even a well-shaped UUID pair cannot stand in for an issued trip.
        denied(owner, guard.replace(trip, """
            jsonb_populate_record(null::dispatch.linehaul_trip,
                jsonb_build_object('id',gen_random_uuid(),'manifest_id',gen_random_uuid(),
                    'state','ASSIGNED','version',1))
            """), "42501", "RETURN_TRIP_REQUIRED");
        String pair = "SELECT dispatch.return_handover_pair_matches(" + trip + ",?,gen_random_uuid())";
        denied(runtime, pair.replace("?", "'{}'::jsonb"), "42501", null);
        for (String expected : List.of("[]", "[{}]", "[{},{}]")) {
            String input = "jsonb_build_object('shipmentId',gen_random_uuid(),'expected','" + expected + "'::jsonb)";
            assertEquals("f", scalar(owner, pair.replace("?", input)));
        }
        assertEquals("t", scalar(owner, """
            SELECT NOT prosecdef AND proowner=current_user::regrole
                AND position('dispatch.require_return_handover(t,p_environment)' IN prosrc)>0
              FROM pg_proc WHERE oid='dispatch.linehaul_handover_trip_versioned(uuid,uuid,bigint,text,text,uuid,uuid,boolean,boolean)'::regprocedure
            """));
        assertEquals("0", scalar(owner, "SELECT count(*) FROM dispatch.station_command_receipt"));
    }


    /** B only. Run after Orders V95.26 and Dispatch V95.27, without the C handover location. */
    public static void verifyExpiredSuccessorEmpty(Connection owner, Connection runtime) throws SQLException {
        verifyEmpty(owner, runtime);
        assertEquals("3", scalar(owner, """
                SELECT count(*) FROM pg_attribute WHERE attrelid='orders.handback_request_item'::regclass
                AND attname IN ('expired_approval_id','successor_assignment_id','legacy_request_id')
                AND NOT attisdropped AND atttypid='uuid'::regtype
                """));
        assertEquals("4", scalar(runtime, """
                SELECT count(*) FROM pg_proc WHERE pronamespace='dispatch'::regnamespace
                AND proname IN ('handback_designation','require_handback_state',
                    'handback_before_station_history_read','handback_before_current_return')
                AND NOT has_function_privilege(current_user,oid,'EXECUTE')
                AND position('expired_approval_id' IN prosrc)>0
                """));
        String lookup = "SELECT dispatch.handback_designation(gen_random_uuid(),gen_random_uuid(),1,gen_random_uuid())";
        assertNull(scalar(owner, lookup));
        denied(runtime, lookup, "42501", null);
        denied(owner, """
                SELECT dispatch.require_handback_state(gen_random_uuid(),gen_random_uuid(),gen_random_uuid(),
                    transaction_timestamp(),NULL)
                """, "23514", "HANDBACK_SOURCE_REQUIRED");
        for (String table : List.of("orders.handback_request", "dispatch.handback_courier_confirmation",
                "dispatch.station_handback_receipt", "dispatch.custody_movement"))
            assertEquals("0", scalar(owner, "SELECT count(*) FROM " + table));
    }


    private static String scalar(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            assertTrue(result.next());
            String value = result.getString(1);
            assertFalse(result.next());
            return value;
        }
    }

    private static void denied(Connection connection, String sql, String state, String reason) throws SQLException {
        var savepoint = connection.setSavepoint();
        try (var statement = connection.createStatement()) {
            var failure = assertThrows(SQLException.class, () -> statement.execute(sql));
            assertEquals(state, failure.getSQLState());
            if (reason != null) assertTrue(failure.getMessage().contains(reason));
        } finally {
            connection.rollback(savepoint);
            connection.releaseSavepoint(savepoint);
        }
    }
}
