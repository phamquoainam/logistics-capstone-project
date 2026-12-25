package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.merchant.api.customer.ReturnRecipientMandates;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcReturnRecipientMandates;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;

/** Empty-source/ACL/migration proof on owned PG18; never seeds a Return approval or receipt. */
final class ReturnRecipientSchemaPostgresCases {
    private ReturnRecipientSchemaPostgresCases() {}

    static void verify(Database db,Flyway previous,List<String> locations,Map<String,String> placeholders) throws Exception {
        var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
        var jdbc=new JdbcTemplate(source);
        var inputs=new ArrayList<>(locations);inputs.add("classpath:return-recipient-migration");
        var inherited=Arrays.stream(previous.info().applied()).map(m->m.getChecksum()).toList();
        String oldAcl=jdbc.queryForObject("""
                SELECT md5(string_agg(oid::text||proowner::text||prosecdef::text||coalesce(proacl::text,'')
                       ||coalesce(proconfig::text,''),'/' ORDER BY oid)) FROM pg_proc
                 WHERE pronamespace IN(SELECT oid FROM pg_namespace WHERE nspname IN('dispatch','identity','orders'))
                """,String.class);
        String countsSql="""
                SELECT jsonb_build_array((SELECT count(*) FROM identity.user_account),
                 (SELECT count(*) FROM dispatch.operational_site_assignment),
                 (SELECT count(*) FROM dispatch.pilot_custody),
                 (SELECT count(*) FROM dispatch.custody_movement),
                 (SELECT count(*) FROM orders.shipment_action_revision))::text
                """;
        String oldCounts=ownerRead(db,countsSql);
        var bad=new HashMap<>(placeholders);bad.put("persistentTestDatabase","argopost_admin_uat_000000000000");
        assertThrows(org.flywaydb.core.api.FlywayException.class,()->Flyway.configure()
                .configuration(previous.getConfiguration()).locations(inputs.toArray(String[]::new))
                .placeholders(bad).target("101").load().migrate());
        assertNull(jdbc.queryForObject("SELECT to_regclass('merchant.return_recipient_mandate')",String.class));
        var forward=Flyway.configure().configuration(previous.getConfiguration()).locations(inputs.toArray(String[]::new))
                .placeholders(placeholders).target("101").load();
        assertEquals(1,forward.migrate().migrationsExecuted);forward.validate();
        assertEquals(0,forward.migrate().migrationsExecuted);
        assertEquals(inherited,
                Arrays.stream(forward.info().applied()).filter(m->!"101".equals(m.getVersion().toString())).map(m->m.getChecksum()).toList());
        assertEquals(oldAcl,jdbc.queryForObject("""
                SELECT md5(string_agg(oid::text||proowner::text||prosecdef::text||coalesce(proacl::text,'')
                       ||coalesce(proconfig::text,''),'/' ORDER BY oid)) FROM pg_proc
                 WHERE pronamespace IN(SELECT oid FROM pg_namespace WHERE nspname IN('dispatch','identity','orders'))
                """,String.class));
        assertEquals(oldCounts,ownerRead(db,countsSql));
        assertTrue(jdbc.queryForObject("SELECT has_table_privilege('merchant.return_recipient_mandate','SELECT')",Boolean.class));
        assertFalse(jdbc.queryForObject("SELECT has_table_privilege('merchant.return_recipient_mandate','INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER,SELECT WITH GRANT OPTION')",Boolean.class));
        assertEquals(0,jdbc.queryForObject("""
                SELECT count(*) FROM pg_class c CROSS JOIN LATERAL
                aclexplode(coalesce(c.relacl,acldefault('r',c.relowner))) a
                WHERE c.oid='merchant.return_recipient_mandate'::regclass AND a.grantee=0
                """,Integer.class));
        for (String sql:List.of("INSERT INTO merchant.return_recipient_mandate DEFAULT VALUES",
                "UPDATE merchant.return_recipient_mandate SET valid_until=clock_timestamp()",
                "DELETE FROM merchant.return_recipient_mandate","TRUNCATE merchant.return_recipient_mandate"))
            assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.execute(sql));
        assertThrows(java.sql.SQLException.class,()->db.ownerExecute("TRUNCATE merchant.return_recipient_mandate"));
        var provider=new JdbcReturnRecipientMandates(source,"TEST",()->true);
        var selected=new ReturnRecipientMandates.Selection(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),
                UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),2);
        var transaction=new TransactionTemplate(new DataSourceTransactionManager(source));
        assertThrows(IllegalStateException.class,()->transaction.execute(status->provider.withCurrent(new ReturnRecipientMandates.Access() {
            public UUID accountId(){return selected.accountId();}
            public void requireCurrent(Object resource,ReturnRecipientMandates.Selection actual) {
                assertSame(TransactionSynchronizationManager.getResource(source),resource);assertEquals(selected,actual);
            }
        },selected,view->view.requireCurrent(TransactionSynchronizationManager.getResource(source)))));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM merchant.return_recipient_mandate",Integer.class));
        reverseWorkflow(db,forward,inputs,placeholders);
    }

    private static void reverseWorkflow(Database db,Flyway previous,List<String> locations,Map<String,String> placeholders) throws Exception {
        var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
        var jdbc=new JdbcTemplate(source);
        String runtimeAbiSql="""
                SELECT jsonb_agg(jsonb_build_array(p.oid::regprocedure::text,p.proowner,p.prosecdef,p.proconfig,p.proacl)
                       ORDER BY p.oid)::text FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname IN('dispatch','orders','identity','merchant')
                  AND has_function_privilege(current_user,p.oid,'EXECUTE')
                """;
        String abi=jdbc.queryForObject(runtimeAbiSql,String.class);
        var inherited=Arrays.stream(previous.info().applied()).map(m->m.getChecksum()).toList();
        var inputs=new ArrayList<>(locations);inputs.add("classpath:return-reverse-compatibility");
        var bad=new HashMap<>(placeholders);bad.put("persistentTestDatabase","argopost_admin_uat_000000000000");
        assertThrows(org.flywaydb.core.api.FlywayException.class,()->Flyway.configure()
                .configuration(previous.getConfiguration()).locations(inputs.toArray(String[]::new))
                .placeholders(bad).target("102").load().migrate());
        assertNull(jdbc.queryForObject("SELECT to_regclass('dispatch.return_planning_assignment')",String.class));
        var forward=Flyway.configure().configuration(previous.getConfiguration()).locations(inputs.toArray(String[]::new))
                .placeholders(placeholders).target("102").load();
        db.ownerExecute("ALTER TABLE dispatch.station_command_receipt ADD COLUMN return_plan jsonb");
        try { assertThrows(org.flywaydb.core.api.FlywayException.class,forward::migrate); }
        finally { db.ownerExecute("ALTER TABLE dispatch.station_command_receipt DROP COLUMN return_plan"); }
        assertNull(jdbc.queryForObject("SELECT to_regclass('dispatch.return_planning_assignment')",String.class));
        assertNull(jdbc.queryForObject("SELECT to_regprocedure('orders.require_current_return_leg(uuid,bigint,uuid,uuid,jsonb,jsonb)')",String.class));
        assertNull(jdbc.queryForObject("SELECT to_regprocedure('merchant.require_published_return_leg(jsonb,jsonb)')",String.class));
        assertEquals(abi,jdbc.queryForObject(runtimeAbiSql,String.class));
        assertFalse(jdbc.queryForObject("SELECT has_schema_privilege('merchant_coverage_reader','merchant','CREATE')",Boolean.class));
        assertEquals(1,forward.migrate().migrationsExecuted);forward.validate();
        assertEquals(0,forward.migrate().migrationsExecuted);
        assertEquals(inherited,Arrays.stream(forward.info().applied()).filter(m->!"102".equals(m.getVersion().toString()))
                .map(m->m.getChecksum()).toList());
        assertEquals(abi,jdbc.queryForObject(runtimeAbiSql,String.class));
        assertFalse(jdbc.queryForObject("SELECT has_schema_privilege('merchant_coverage_reader','merchant','CREATE')",Boolean.class));
        assertFalse(jdbc.queryForObject("SELECT has_table_privilege('dispatch.return_planning_assignment','SELECT,INSERT,UPDATE,DELETE,TRUNCATE')",Boolean.class));
        for(String helper:List.of("orders.require_current_return_leg(uuid,bigint,uuid,uuid,jsonb,jsonb)",
                "merchant.require_published_return_leg(jsonb,jsonb)",
                "dispatch.return_handover_pair_matches(dispatch.linehaul_trip,jsonb,uuid)",
                "dispatch.require_return_handover(dispatch.linehaul_trip,text)"))
            assertFalse(jdbc.queryForObject("SELECT has_function_privilege(?,'EXECUTE')",Boolean.class,helper));
        assertEquals("0",ownerRead(db,"SELECT count(*)::text FROM dispatch.return_planning_assignment"));
        assertEquals("0",ownerRead(db,"SELECT count(*)::text FROM dispatch.station_command_receipt WHERE return_plan IS NOT NULL"));
        assertEquals("true",ownerRead(db,"""
                SELECT (position('RETURN_HANDOVER_SOURCE_UNAVAILABLE' IN prosrc)>0)::text
                FROM pg_proc WHERE oid='dispatch.require_return_handover(dispatch.linehaul_trip,text)'::regprocedure
                """));
        // The inherited transit guard remains closed until the approved current-source extension exists.
        // Installing planning metadata is never evidence of Handover, transport or final Return.
    }

    private static String ownerRead(Database db,String sql) throws java.sql.SQLException {
        try(var connection=db.migrationConnection();var statement=connection.createStatement()) {
            connection.setReadOnly(true);connection.setAutoCommit(false);
            statement.execute("SET LOCAL ROLE "+db.owner());
            try(var result=statement.executeQuery(sql)) {
                assertTrue(result.next());var value=result.getString(1);assertFalse(result.next());
                connection.rollback();return value;
            }
        }
    }
}
