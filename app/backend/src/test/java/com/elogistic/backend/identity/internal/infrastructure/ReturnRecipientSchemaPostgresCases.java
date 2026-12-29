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
        handoverSchema(db,forward,inputs,placeholders);
    }

    private static void handoverSchema(Database db,Flyway previous,List<String> locations,Map<String,String> placeholders) throws Exception {
        var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
        var jdbc=new JdbcTemplate(source);
        var inputs=new ArrayList<>(locations);inputs.add("classpath:return-handover-compatibility");
        var inherited=Arrays.stream(previous.info().applied()).map(m->m.getChecksum()).toList();
        String metadataSql="""
                SELECT jsonb_agg(jsonb_build_array(oid,proowner,prosecdef,proconfig,proacl) ORDER BY oid)::text
                FROM pg_proc WHERE oid IN('dispatch.guard_linehaul_current_holder()'::regprocedure,
                    'dispatch.check_linehaul_handover_rows()'::regprocedure,
                    'dispatch.guard_operational_site_assignment()'::regprocedure,
                    'identity.prepare_workforce_site_change(uuid,uuid,bigint,uuid,text,uuid,jsonb)'::regprocedure,
                    'dispatch.grant_workforce_site(uuid,uuid,uuid,uuid,uuid,uuid,text,timestamptz,timestamptz)'::regprocedure)
                """;
        String oldMetadata=jdbc.queryForObject(metadataSql,String.class);
        String countsSql="""
                SELECT jsonb_build_array((SELECT count(*) FROM identity.user_account),
                 (SELECT count(*) FROM dispatch.operational_site_assignment),
                 (SELECT count(*) FROM dispatch.pilot_custody),(SELECT count(*) FROM dispatch.custody_movement),
                 (SELECT count(*) FROM orders.shipment_action_revision))::text
                """;
        String before=ownerRead(db,countsSql);
        var bad=new HashMap<>(placeholders);bad.put("persistentTestDatabase","argopost_admin_uat_000000000000");
        assertThrows(org.flywaydb.core.api.FlywayException.class,()->Flyway.configure()
                .configuration(previous.getConfiguration()).locations(inputs.toArray(String[]::new))
                .placeholders(bad).target("103").load().migrate());
        assertNull(jdbc.queryForObject("SELECT to_regclass('dispatch.return_recipient_confirmation')",String.class));
        var forward=Flyway.configure().configuration(previous.getConfiguration()).locations(inputs.toArray(String[]::new))
                .placeholders(placeholders).target("103").load();
        // Fail after the new tables/columns exist, then prove DDL and temporary privileges roll back.
        String guard=jdbc.queryForObject("SELECT pg_get_functiondef('dispatch.guard_linehaul_current_holder()'::regprocedure)",String.class);
        db.ownerExecute(guard.replace("CUSTODY_HISTORY_IMMUTABLE","TEST_ALTERED_CUSTODY_BASELINE"));
        try { assertThrows(org.flywaydb.core.api.FlywayException.class,forward::migrate); }
        finally { db.ownerExecute(guard); }
        assertNull(jdbc.queryForObject("SELECT to_regclass('dispatch.return_recipient_confirmation')",String.class));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema='dispatch' AND column_name IN('current_recipient_id','return_handover_receipt_id')",Integer.class));
        assertEquals(oldMetadata,jdbc.queryForObject(metadataSql,String.class));
        assertEquals(1,forward.migrate().migrationsExecuted);forward.validate();
        assertEquals(0,forward.migrate().migrationsExecuted);
        assertEquals(inherited,Arrays.stream(forward.info().applied()).filter(m->!"103".equals(m.getVersion().toString()))
                .map(m->m.getChecksum()).toList());
        assertEquals(before,ownerRead(db,countsSql));assertEquals(oldMetadata,jdbc.queryForObject(metadataSql,String.class));
        for(String table:List.of("dispatch.return_recipient_confirmation","dispatch.return_handover_receipt","dispatch.return_handover_item")) {
            assertFalse(jdbc.queryForObject("SELECT has_table_privilege(?,'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')",Boolean.class,table));
            assertEquals("0",ownerRead(db,"SELECT count(*)::text FROM "+table));
            assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.execute("INSERT INTO "+table+" DEFAULT VALUES"));
            assertThrows(java.sql.SQLException.class,()->db.ownerExecute("TRUNCATE "+table+" CASCADE"));
        }
        assertEquals(2,jdbc.queryForObject("""
                SELECT count(*) FROM pg_proc p WHERE p.oid IN(
                  'dispatch.return_handover_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure,
                  'dispatch.return_handover_command(uuid,uuid,bigint,text,uuid,uuid,text,jsonb)'::regprocedure)
                 AND p.prosecdef AND p.proowner=(SELECT nspowner FROM pg_namespace WHERE nspname='dispatch')
                 AND p.proconfig=ARRAY['search_path=pg_catalog'] AND has_function_privilege(p.oid,'EXECUTE')
                 AND NOT EXISTS(SELECT FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 OR a.is_grantable)
                """,Integer.class));
        assertFalse(jdbc.queryForObject("SELECT has_function_privilege('dispatch.check_return_handover_completion()','EXECUTE')",Boolean.class));
        assertEquals("false",ownerRead(db,"SELECT prosecdef::text FROM pg_proc WHERE oid='dispatch.check_return_handover_completion()'::regprocedure"));
        assertEquals("3",ownerRead(db,"SELECT count(*)::text FROM pg_trigger WHERE tgfoid='dispatch.check_return_handover_completion()'::regprocedure AND tgdeferrable AND tginitdeferred AND tgenabled='O'"));
        for(String mode:List.of("CURRENT_RETURN","RECIPIENT_CONFIRMATION_RECEIPT","HANDOVER_RECEIPT","UNKNOWN"))
            assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.queryForObject(
                "SELECT dispatch.return_handover_read(?,?,1,'TEST',?,?,'{}'::jsonb)",String.class,
                UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),mode));
        for(String mode:List.of("RECIPIENT_CONFIRM","STATION_HANDOVER_COMPLETE","UNKNOWN"))
            assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.queryForObject(
                "SELECT dispatch.return_handover_command(?,?,1,'TEST',?,?,?,'{}'::jsonb)",String.class,
                UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),mode));
        assertEquals(before,ownerRead(db,countsSql));
        assertEquals("false",ownerRead(db,"SELECT (position('RETURN_HANDOVER_SOURCE_UNAVAILABLE' IN prosrc)>0)::text FROM pg_proc WHERE oid='dispatch.require_return_handover(dispatch.linehaul_trip,text)'::regprocedure"));
        for(String helper:List.of("dispatch.linehaul_transport_trip_versioned(uuid,uuid,bigint,text,uuid,boolean)",
                "dispatch.linehaul_receiving_trip_versioned(uuid,uuid,text,boolean)")) {
            assertFalse(jdbc.queryForObject("SELECT has_function_privilege(?,'EXECUTE')",Boolean.class,helper));
            assertEquals("true",ownerRead(db,"SELECT (position('PERFORM dispatch.require_return_handover(t,p_environment)' IN prosrc)>0)::text FROM pg_proc WHERE oid='"+helper+"'::regprocedure"));
        }
        assertEquals("0",ownerRead(db,"SELECT count(*)::text FROM dispatch.operational_site_assignment WHERE permission='RETURN_HANDOVER_CONFIRM'"));
        originCall(db,forward);
        // Empty-source/ACL/DDL checks only. Positive business execution remains unqualified.
    }

    /**95904d64: exactly one existing NOLOGIN caller, never runtime or PUBLIC expansion. */
    static void originCall(Database db,Flyway previous)throws Exception {
        var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
        var jdbc=new JdbcTemplate(source);
        var locations=new ArrayList<>(Arrays.stream(previous.getConfiguration().getLocations())
                .map(org.flywaydb.core.api.Location::getDescriptor).toList());
        locations.add("classpath:return-origin-call-compatibility");
        var inherited=Arrays.stream(previous.info().applied()).map(m->m.getChecksum()).toList();
        String metadata="""
                SELECT md5(jsonb_build_array(
                  (SELECT jsonb_agg(jsonb_build_array(oid,proowner,prosecdef,provolatile,proconfig,prosrc,
                    CASE WHEN oid='merchant.application_origin_admitted(uuid)'::regprocedure THEN NULL ELSE proacl END) ORDER BY oid)
                   FROM pg_proc WHERE pronamespace IN(SELECT oid FROM pg_namespace WHERE nspname IN('identity','merchant','orders','dispatch'))),
                  (SELECT jsonb_agg(to_jsonb(r) ORDER BY oid) FROM pg_roles r),
                  (SELECT jsonb_agg(to_jsonb(r) ORDER BY roleid,member,grantor) FROM pg_auth_members r))::text)
                """;
        String before=jdbc.queryForObject(metadata,String.class);
        String aclSql="""
                SELECT grantee||':'||grantor||':'||privilege_type||':'||is_grantable FROM pg_proc p
                CROSS JOIN LATERAL aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a
                WHERE p.oid='merchant.application_origin_admitted(uuid)'::regprocedure
                ORDER BY grantee,grantor,privilege_type,is_grantable
                """;
        var oldAcl=jdbc.queryForList(aclSql,String.class);
        assertFalse(jdbc.queryForObject("SELECT has_function_privilege(?,'merchant.application_origin_admitted(uuid)','EXECUTE')",Boolean.class,db.owner()));
        assertTrue(jdbc.queryForObject("SELECT has_function_privilege('merchant.application_origin_admitted(uuid)','EXECUTE')",Boolean.class));
        var bad=new HashMap<>(previous.getConfiguration().getPlaceholders());bad.put("persistentTestDatabase","argopost_admin_uat_000000000000");
        assertThrows(org.flywaydb.core.api.FlywayException.class,()->Flyway.configure().configuration(previous.getConfiguration())
                .locations(locations.toArray(String[]::new)).placeholders(bad).target("104").load().migrate());
        assertEquals(oldAcl,jdbc.queryForList(aclSql,String.class));
        String input;
        try(var resource=ReturnRecipientSchemaPostgresCases.class.getResourceAsStream(
                "/return-origin-call-compatibility/V104__return_owner_merchant_origin_execute.sql")) {
            assertNotNull(resource);input=new String(resource.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        }
        for(var item:previous.getConfiguration().getPlaceholders().entrySet())
            input=input.replace("${"+item.getKey()+"}",item.getValue());
        db.ownerExecute("BEGIN;"+input+";ROLLBACK;");
        assertEquals(oldAcl,jdbc.queryForList(aclSql,String.class));
        assertEquals(before,jdbc.queryForObject(metadata,String.class));
        var forward=Flyway.configure().configuration(previous.getConfiguration())
                .locations(locations.toArray(String[]::new)).target("104").load();
        assertEquals(1,forward.migrate().migrationsExecuted);forward.validate();assertEquals(0,forward.migrate().migrationsExecuted);
        assertEquals(inherited,Arrays.stream(forward.info().applied()).filter(m->!"104".equals(m.getVersion().toString())).map(m->m.getChecksum()).toList());
        assertEquals(before,jdbc.queryForObject(metadata,String.class));
        var newAcl=new HashSet<>(jdbc.queryForList(aclSql,String.class));assertEquals(oldAcl.size()+1,newAcl.size());
        assertTrue(newAcl.removeAll(oldAcl));assertEquals(1,newAcl.size());
        var expected=jdbc.queryForObject("SELECT r.oid||':'||p.proowner||':EXECUTE:false' FROM pg_roles r CROSS JOIN pg_proc p WHERE r.rolname=? AND p.oid='merchant.application_origin_admitted(uuid)'::regprocedure",
                String.class,db.owner());
        assertEquals(Set.of(expected),newAcl);
        assertTrue(jdbc.queryForObject("SELECT has_function_privilege(?,'merchant.application_origin_admitted(uuid)','EXECUTE')",Boolean.class,db.owner()));
        assertFalse(jdbc.queryForObject("SELECT merchant.application_origin_admitted(?)",Boolean.class,UUID.randomUUID()));
        reverseFacts(db,forward);
    }

    private static void reverseFacts(Database db,Flyway previous)throws Exception {
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword()));
        var locations=new ArrayList<>(Arrays.stream(previous.getConfiguration().getLocations()).map(org.flywaydb.core.api.Location::getDescriptor).toList());
        locations.add("classpath:return-reverse-facts-compatibility");
        String metadata="SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text FROM pg_proc WHERE oid='dispatch.station_require_sort_facts(uuid,text,jsonb)'::regprocedure";
        String before=jdbc.queryForObject(metadata,String.class);
        String body=jdbc.queryForObject("SELECT md5(replace(prosrc,E'\\r','')) FROM pg_proc WHERE oid='dispatch.station_require_sort_facts(uuid,text,jsonb)'::regprocedure",String.class);
        assertEquals("83dc57e8f1ef0d9c63499a0596225fa1",body);
        var bad=new HashMap<>(previous.getConfiguration().getPlaceholders());bad.put("persistentTestDatabase","argopost_admin_uat_000000000000");
        assertThrows(org.flywaydb.core.api.FlywayException.class,()->Flyway.configure().configuration(previous.getConfiguration())
                .locations(locations.toArray(String[]::new)).placeholders(bad).target("105").load().migrate());
        assertEquals(before,jdbc.queryForObject(metadata,String.class));
        var forward=Flyway.configure().configuration(previous.getConfiguration()).locations(locations.toArray(String[]::new)).target("105").load();
        assertEquals(1,forward.migrate().migrationsExecuted);forward.validate();assertEquals(0,forward.migrate().migrationsExecuted);
        assertEquals(before,jdbc.queryForObject(metadata,String.class));
        assertFalse(jdbc.queryForObject("SELECT has_function_privilege('dispatch.station_require_sort_facts(uuid,text,jsonb)','EXECUTE')",Boolean.class));
        assertEquals(Arrays.stream(previous.info().applied()).filter(m->!"105".equals(m.getVersion().toString())).map(m->m.getChecksum()).toList(),
                Arrays.stream(forward.info().applied()).filter(m->!"105".equals(m.getVersion().toString())).map(m->m.getChecksum()).toList());
        locations.add("classpath:return-delivery-read-compatibility");
        String reader=metadata.replace("station_require_sort_facts(uuid,text,jsonb)",
                "destination_delivery_read(uuid,uuid,bigint,text,uuid,text,jsonb)");
        String authority=jdbc.queryForObject(reader,String.class);
        assertThrows(org.flywaydb.core.api.FlywayException.class,()->Flyway.configure().configuration(forward.getConfiguration())
                .locations(locations.toArray(String[]::new)).placeholders(bad).target("106").load().migrate());
        assertEquals(authority,jdbc.queryForObject(reader,String.class));
        var mixed=Flyway.configure().configuration(forward.getConfiguration()).locations(locations.toArray(String[]::new)).target("106").load();
        assertEquals(1,mixed.migrate().migrationsExecuted);mixed.validate();assertEquals(0,mixed.migrate().migrationsExecuted);
        assertEquals(authority,jdbc.queryForObject(reader,String.class));
        locations.add("classpath:return-personal-test");
        var testOnly=new HashMap<>(mixed.getConfiguration().getPlaceholders());
        testOnly.put("isolatedRestore","true");
        var amended=Flyway.configure().configuration(mixed.getConfiguration()).locations(locations.toArray(String[]::new))
                .placeholders(testOnly).target("116").load();
        assertEquals(1,amended.migrate().migrationsExecuted);
        amended.validate();
        assertEquals(0,amended.migrate().migrationsExecuted);
        assertEquals(authority,jdbc.queryForObject(reader,String.class));
    }

    static Flyway roadServices(Database db,Flyway baseline)throws Exception {
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword()));
        var locations=new ArrayList<>(List.of("classpath:db/migration","classpath:remittance-workforce",
                "classpath:cod-remittance-migration","classpath:persistent-admin-compatibility",
                "classpath:persistent-exception-compatibility","classpath:persistent-reattempt-pod-compatibility",
                "classpath:return-recipient-migration","classpath:return-reverse-compatibility",
                "classpath:return-handover-compatibility","classpath:return-origin-call-compatibility",
                "classpath:return-reverse-facts-compatibility","classpath:return-delivery-read-compatibility"));
        var inherited=new HashMap<>(baseline.getConfiguration().getPlaceholders());
        inherited.put("persistentTestDatabase",db.name());
        var mixed=Flyway.configure().configuration(baseline.getConfiguration()).locations(locations.toArray(String[]::new))
                .placeholders(inherited).target("106").load();
        mixed.migrate();
        String acl="""
                SELECT jsonb_agg(jsonb_build_array(oid,proowner,proacl,prosecdef,proconfig) ORDER BY oid)::text
                FROM pg_proc WHERE proname IN ('pilot_drop_off_bound','check_business_booking','station_require_sort_facts',
                'station_sort_read','station_manifest_read','linehaul_source','destination_delivery_read')
                """;
        var before=jdbc.queryForObject(acl,String.class);
        locations.add("classpath:road-services-test");
        var params=new HashMap<>(mixed.getConfiguration().getPlaceholders());
        params.put("isolatedRoadTestDatabase","wrong_target");
        assertThrows(org.flywaydb.core.api.FlywayException.class,()->Flyway.configure().configuration(mixed.getConfiguration())
                .locations(locations.toArray(String[]::new)).placeholders(params).target("107").load().migrate());
        params.put("isolatedRoadTestDatabase",jdbc.queryForObject("SELECT current_database()",String.class));
        var services=Flyway.configure().configuration(mixed.getConfiguration()).locations(locations.toArray(String[]::new))
                .placeholders(params).target("109").load();
        assertEquals(3,services.migrate().migrationsExecuted);
        services.validate();
        assertEquals(0,services.migrate().migrationsExecuted);
        locations.add("classpath:pickup-inventory-test");
        params.put("isolatedRestore","false");
        assertThrows(org.flywaydb.core.api.FlywayException.class,()->Flyway.configure().configuration(services.getConfiguration())
                .locations(locations.toArray(String[]::new)).placeholders(params).target("111").load().migrate());
        params.put("isolatedRestore","true");
        var inventory=Flyway.configure().configuration(services.getConfiguration()).locations(locations.toArray(String[]::new))
                .placeholders(params).target("111").load();
        assertEquals(1,inventory.migrate().migrationsExecuted);
        var destination=Flyway.configure().configuration(inventory.getConfiguration()).target("112").load();
        assertEquals(1,destination.migrate().migrationsExecuted);
        destination.validate();
        assertEquals(0,destination.migrate().migrationsExecuted);
        var recovery=Flyway.configure().configuration(destination.getConfiguration()).target("113").load();
        assertEquals(1,recovery.migrate().migrationsExecuted);
        recovery.validate();
        assertEquals(0,recovery.migrate().migrationsExecuted);
        var successors=Flyway.configure().configuration(recovery.getConfiguration()).target("118").load();
        assertEquals(1,successors.migrate().migrationsExecuted);
        successors.validate();
        assertEquals(0,successors.migrate().migrationsExecuted);
        locations.add("classpath:pickup-calendar-test");
        var calendar=Flyway.configure().configuration(successors.getConfiguration())
                .locations(locations.toArray(String[]::new)).target("119").load();
        assertEquals(1,calendar.migrate().migrationsExecuted);
        calendar.validate();
        assertEquals(0,calendar.migrate().migrationsExecuted);
        assertFalse(jdbc.queryForObject("SELECT has_function_privilege('dispatch.guard_pickup_successor()','EXECUTE')",Boolean.class));
        assertFalse(jdbc.queryForObject("SELECT has_function_privilege('dispatch.guard_pickup_recovery()','EXECUTE')",Boolean.class));
        assertFalse(jdbc.queryForObject("SELECT has_table_privilege('dispatch.pickup_assignment','UPDATE')",Boolean.class));
        for (String kind:List.of("CONSENT","CLOSE")) {
            var missing = assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                    () -> jdbc.update("""
                        INSERT INTO dispatch.pickup_assignment (entry_id,kind,request_id,recovery_assignment,recovery_slot)
                        VALUES (gen_random_uuid(),?,gen_random_uuid(),gen_random_uuid(),gen_random_uuid())
                        """,kind));
            assertTrue(missing.getMostSpecificCause().getMessage().contains("PICKUP_RECOVERY_CONFLICT"));
        }
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pickup_assignment",Integer.class));
        assertFalse(jdbc.queryForObject("SELECT has_table_privilege('dispatch.pickup_receiving_receipt','SELECT')",Boolean.class));
        assertFalse(jdbc.queryForObject("SELECT has_column_privilege('dispatch.pilot_custody','pickup_proof_id','SELECT')",Boolean.class));
        assertEquals(before,jdbc.queryForObject(acl,String.class));
        assertFalse(jdbc.queryForObject("SELECT has_schema_privilege('merchant_coverage_reader','merchant','CREATE')",Boolean.class));
        assertEquals(8,jdbc.queryForObject("SELECT count(*) FROM merchant.pilot_route WHERE service_code IN ('ROAD_ECO','ROAD_EXPRESS')",Integer.class));
        for (var table:List.of("pricing.organization_contract_service","dispatch.intake_measurement")) {
            for (var op:List.of("SELECT","INSERT","UPDATE","DELETE","TRUNCATE","REFERENCES","TRIGGER")) {
                assertEquals(op.equals("SELECT") || op.equals("INSERT") && table.startsWith("dispatch."),
                        jdbc.queryForObject("SELECT has_table_privilege(?,?)",Boolean.class,table,op));
            }
        }
        return calendar;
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
