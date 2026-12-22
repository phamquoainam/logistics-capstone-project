package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.SQLException;
import java.util.List;
import org.flywaydb.core.Flyway;
import static org.junit.jupiter.api.Assertions.*;

/** D-only reuse of the reviewed five TEST migrations and ACL checks from65d2edc7.
 * No business facts, account/grant creation, shared-target or Main migration activation. */
final class CancellationSchemaPostgresCases {
    private static final String CHECK = "orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)";
    private static final String ROUTE = "orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)";
    static void verifyStorage(Database db) throws Exception {
        var baseline=db.flyway("latest");
        var locations=List.of("classpath:db/migration","classpath:failed-delivery-migration",
                "classpath:return-action-migration","classpath:return-decision-migration",
                "classpath:cancellation-migration");
        var flyway=Flyway.configure().configuration(baseline.getConfiguration())
                .locations(locations.toArray(String[]::new)).load();
        var prior=Flyway.configure().configuration(baseline.getConfiguration())
                .locations(locations.toArray(String[]::new)).target("95.21").load();
        prior.migrate();
        var oldChecksums=java.util.Arrays.stream(prior.info().applied()).map(m->m.getChecksum()).toList();
        assertEquals(1,flyway.migrate().migrationsExecuted);
        assertEquals("95.22",flyway.info().current().getVersion().getVersion());
        assertEquals(oldChecksums,java.util.Arrays.stream(flyway.info().applied())
                .limit(oldChecksums.size()).map(m->m.getChecksum()).toList());
        assertTrue(flyway.validateWithResult().validationSuccessful);
        assertEquals(0,flyway.migrate().migrationsExecuted);
        verifyFinanceCoverage(db);
        try (var connection=db.runtimeConnection(); var s=connection.createStatement()) {
            for (String table:List.of("orders.shipment_action_revision","orders.shipment_action_item")) {
                try (var r=s.executeQuery("""
                        SELECT has_table_privilege('%1$s','SELECT') AND has_table_privilege('%1$s','INSERT')
                        AND NOT has_table_privilege('%1$s','DELETE,UPDATE,TRUNCATE,REFERENCES,TRIGGER,SELECT WITH GRANT OPTION,INSERT WITH GRANT OPTION')
                        AND NOT has_any_column_privilege('%1$s','UPDATE,REFERENCES')
                        AND NOT pg_has_role(relowner,'MEMBER')
                        AND NOT EXISTS (SELECT FROM aclexplode(coalesce(relacl,acldefault('r',relowner))) WHERE grantee=0)
                        FROM pg_class WHERE oid='%1$s'::regclass
                        """.formatted(table))) {
                    assertTrue(r.next() && r.getBoolean(1));
                }
                for (String command:List.of("DELETE FROM ","TRUNCATE ","UPDATE ")) {
                    String sql=command+table+(command.equals("UPDATE ")?" SET shipment_id=shipment_id":"");
                    assertEquals("42501",assertThrows(SQLException.class,()->s.execute(sql)).getSQLState());
                }
            }
            try (var r=s.executeQuery("SELECT count(*)=3 AND bool_and(NOT prosecdef AND NOT has_function_privilege(oid,'EXECUTE') "
                    +"AND proowner=(SELECT nspowner FROM pg_namespace WHERE nspname='orders') "
                    +"AND NOT EXISTS (SELECT FROM aclexplode(coalesce(proacl,acldefault('f',proowner))) grant_row "
                    +"WHERE grant_row.grantee<>proowner)) FROM pg_proc WHERE oid IN ('"+CHECK+"'::regprocedure,'"
                    +ROUTE+"'::regprocedure,'orders.guard_shipment_action()'::regprocedure)")) {
                assertTrue(r.next() && r.getBoolean(1));
            }
            assertEquals("42501",assertThrows(SQLException.class,()->s.execute(
                    "SELECT orders.require_current_return_routing(NULL,NULL,NULL,NULL,NULL)")).getSQLState());
            assertEquals("42501",assertThrows(SQLException.class,()->s.execute(
                    "SELECT orders.require_current_return_action(NULL,NULL,NULL,NULL,NULL)")).getSQLState());
        }
    }
    /** Executes the actual gate against catalog changes before any business records exist.
     * Expected results are literal: the admitted V91 schema passes; each loss of proof denies. */
    private static void verifyFinanceCoverage(Database db) throws Exception {
        String body;
        try(var connection=db.runtimeConnection();var q=connection.createStatement();var r=q.executeQuery(
                "SELECT prosrc FROM pg_proc WHERE oid='orders.guard_shipment_action()'::regprocedure")) {
            assertTrue(r.next());body=r.getString(1);
        }
        String begin="/* D_FINANCE_COVERAGE_BEGIN */",end="/* D_FINANCE_COVERAGE_END */";
        int first=body.indexOf(begin),last=body.indexOf(end);
        assertTrue(first>=0 && last>first && first==body.lastIndexOf(begin) && last==body.lastIndexOf(end));
        String query="SELECT "+body.substring(first+begin.length(),last);
        assertCoverage(db,query,true);
        try(var owner=db.migrationConnection();var q=owner.createStatement()) {
            q.execute("SET ROLE "+db.owner());
            try {
                q.execute("CREATE TABLE finance.unadmitted_d_coverage(id uuid)");
                try {assertCoverage(db,query,false);}finally {q.execute("DROP TABLE finance.unadmitted_d_coverage");}
                assertCoverage(db,query,true);
                q.execute("ALTER TABLE finance.cod_obligation DISABLE TRIGGER cod_booking_required");
                try {assertCoverage(db,query,false);}finally {
                    q.execute("ALTER TABLE finance.cod_obligation ENABLE TRIGGER cod_booking_required");
                }
                assertCoverage(db,query,true);
                String restore;
                try(var r=q.executeQuery("SELECT pg_get_functiondef('finance.check_cod_booking()'::regprocedure)")) {
                    assertTrue(r.next());restore=r.getString(1);
                }
                q.execute("CREATE OR REPLACE FUNCTION finance.check_cod_booking() RETURNS trigger LANGUAGE plpgsql "
                        +"SECURITY INVOKER SET search_path=pg_catalog AS 'BEGIN RETURN NULL; END'");
                try {assertCoverage(db,query,false);}finally {q.execute(restore);}
                assertCoverage(db,query,true);
                q.execute("ALTER TABLE finance.cod_collection DROP CONSTRAINT cod_collection_obligation_id_fkey");
                try {assertCoverage(db,query,false);}finally {
                    q.execute("ALTER TABLE finance.cod_collection ADD CONSTRAINT cod_collection_obligation_id_fkey "
                            +"FOREIGN KEY (obligation_id) REFERENCES finance.cod_obligation(id)");
                }
                assertCoverage(db,query,true);
                q.execute("ALTER TABLE finance.cod_collection_item DROP CONSTRAINT cod_collection_item_parcel_id_fkey");
                try {assertCoverage(db,query,false);}finally {
                    q.execute("ALTER TABLE finance.cod_collection_item ADD CONSTRAINT cod_collection_item_parcel_id_fkey "
                            +"FOREIGN KEY (parcel_id) REFERENCES orders.pilot_parcel(id)");
                }
                assertCoverage(db,query,true);
                q.execute("DROP TRIGGER cod_quote_guard ON pricing.pilot_quote");
                try {
                    q.execute("CREATE TRIGGER cod_quote_guard BEFORE INSERT ON pricing.pilot_quote "
                            +"FOR EACH ROW WHEN (false) EXECUTE FUNCTION pricing.check_cod_selection()");
                    assertCoverage(db,query,false);
                }finally {
                    q.execute("DROP TRIGGER IF EXISTS cod_quote_guard ON pricing.pilot_quote");
                    q.execute("CREATE TRIGGER cod_quote_guard BEFORE INSERT ON pricing.pilot_quote "
                            +"FOR EACH ROW WHEN (NEW.cod_selection IS NOT NULL) EXECUTE FUNCTION pricing.check_cod_selection()");
                }
                assertCoverage(db,query,true);
            }finally {q.execute("RESET ROLE");}
        }
    }
    private static void assertCoverage(Database db,String query,boolean expected) throws Exception {
        try(var connection=db.runtimeConnection();var q=connection.createStatement();var r=q.executeQuery(query)) {
            assertTrue(r.next());boolean actual=r.getBoolean(1);assertFalse(r.wasNull());assertFalse(r.next());
            if(expected && !actual) {
                String gate=query.substring("SELECT ".length()).strip();
                String[] clauses=gate.substring(1,gate.length()-1).split("\n         AND ");
                for(int i=0;i<clauses.length;i++)try(var diagnostic=connection.createStatement();
                        var value=diagnostic.executeQuery("SELECT ("+clauses[i]+")")) {
                    assertTrue(value.next());System.out.println("D_COVERAGE_CLAUSE "+i+" "+value.getString(1));
                }
                try(var diagnostic=connection.createStatement();var rows=diagnostic.executeQuery("""
                    SELECT 'function' kind,p.oid::regprocedure::text name,
                      jsonb_build_object('hash',md5(replace(p.prosrc,E'\\r','')),'ownerMatches',p.proowner=n.nspowner,
                        'config',p.proconfig,'language',l.lanname,'securityDefiner',p.prosecdef,'volatility',p.provolatile)::text detail
                    FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace JOIN pg_language l ON l.oid=p.prolang
                    WHERE p.oid IN ('pricing.check_cod_selection()'::regprocedure,'finance.check_cod_booking()'::regprocedure,
                      'finance.check_cod_completion()'::regprocedure,'finance.guard_cod_record()'::regprocedure)
                    UNION ALL SELECT 'trigger',t.tgname,jsonb_build_object('definition',pg_get_triggerdef(t.oid,true),
                      'kind',t.tgtype,'enabled',t.tgenabled,'deferrable',t.tgdeferrable,'initial',t.tginitdeferred,
                      'constraint',t.tgconstraint,'attrs',t.tgattr::text,'args',t.tgnargs,'parent',t.tgparentid,
                      'old',t.tgoldtable,'new',t.tgnewtable)::text
                    FROM pg_trigger t WHERE t.tgname LIKE 'cod_%' AND NOT t.tgisinternal
                    UNION ALL SELECT 'relation',c.oid::regclass::text,
                      jsonb_build_object('kind',c.relkind,'partition',c.relispartition,'ownerMatches',c.relowner=n.nspowner,
                        'runtimeOwnerMember',pg_has_role(current_user,c.relowner,'MEMBER'))::text
                    FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                    WHERE n.nspname='finance' AND c.relkind IN ('r','p','f')
                    UNION ALL SELECT 'fk',c.conname,pg_get_constraintdef(c.oid,true)
                    FROM pg_constraint c JOIN pg_class a ON a.oid=c.conrelid JOIN pg_namespace n ON n.oid=a.relnamespace
                    WHERE n.nspname='finance' AND c.contype='f'
                    """)) {
                    while(rows.next())System.out.println("D_COVERAGE_METADATA "+rows.getString(1)+" "+rows.getString(2)+" "+rows.getString(3));
                }
            }
            assertEquals(expected,actual,"D_FINANCE_STRUCTURAL_SOURCE_COVERAGE");
        }
    }

}
