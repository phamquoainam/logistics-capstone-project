package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.flywaydb.core.Flyway;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit integration entry point for the isolated V91/V96.2/V97 composition only.
 * V91 and V96 are owned by other increments. No substitute tables or positive financial events. */
final class CodReconciliationPostgresCases {
    private static final List<String> TABLES = List.of(
            "cod_reconciliation_period", "cod_reconciliation_line", "cod_discrepancy_revision");
    private static final String PERIOD = """
            INSERT INTO finance.cod_reconciliation_period
              (id,organization_id,business_date,zone_id,starts_at,ends_at,policy_version,
               assignment_id,assignment_version,revision,snapshot_digest,line_count,matched_vnd,
               actor_id,original_key,audit_id)
            SELECT gen_random_uuid(),gen_random_uuid(),d,'Asia/Ho_Chi_Minh',
                   d::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh',
                   (d+1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh',
                   'DEC-19',gen_random_uuid(),1,1,sha256('test'::bytea),1,0,
                   gen_random_uuid(),gen_random_uuid(),gen_random_uuid()
              FROM (SELECT (clock_timestamp() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date - 1 AS d) s
            """;

    private static Flyway migrations(Database db, String version) {
        return Flyway.configure().configuration(db.flyway(version).getConfiguration())
                .locations("classpath:db/migration","classpath:cod-remittance-migration",
                        "classpath:cod-reconciliation-migration").load();
    }

    static void verify(PostgreSQLContainer pg) throws Exception {
        Database db = PostgresTestcontainersSupport.database(pg);
        var old = migrations(db,"96.2");
        old.migrate();
        var baseline = Arrays.stream(old.info().applied()).map(m -> m.getChecksum()).toList();
        assertEquals("96.2",old.info().current().getVersion().toString());
        var next = migrations(db,"97");
        try (var c=db.migrationConnection(); var s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());
            var before=CourierCompletionStoragePostgresCases.inventory(c);
            assertEquals(1,next.migrate().migrationsExecuted);
            var after=CourierCompletionStoragePostgresCases.inventory(c);
            before.forEach((k,v)->assertEquals(v,after.get(k),k));
            var added=new HashSet<>(after.keySet());
            added.removeAll(before.keySet());
            var expected=new HashSet<String>();
            for (var t:TABLES) {
                try (var r=s.executeQuery("SELECT 'r:'||'finance."+t+"'::regclass::oid UNION ALL SELECT 'r:'||indexrelid FROM pg_index WHERE indrelid='finance."+t+"'::regclass")) {
                    while(r.next()) expected.add(r.getString(1));
                }
            }
            for (var f:List.of("guard_reconciliation_write","check_reconciliation_period")) {
                try(var r=s.executeQuery("SELECT 'f:'||oid,prosecdef,has_function_privilege('"+db.runtime()
                        +"',oid,'EXECUTE'),proconfig::text FROM pg_proc WHERE oid='finance."+f+"()'::regprocedure")) {
                    assertTrue(r.next()); expected.add(r.getString(1)); assertFalse(r.getBoolean(2));
                    assertFalse(r.getBoolean(3)); assertEquals("{search_path=pg_catalog}",r.getString(4));
                }
            }
            assertEquals(expected,added);
        }
        assertEquals(baseline, Arrays.stream(next.info().applied()).limit(baseline.size()).map(m -> m.getChecksum()).toList());
        verifyDatabase(db,next);
        Database fresh = PostgresTestcontainersSupport.database(pg);
        var all = migrations(fresh,"97");
        all.migrate();
        verifyDatabase(fresh,all);
    }

    private static void verifyDatabase(Database db, Flyway next) throws Exception {
        assertEquals("97",next.info().current().getVersion().toString());
        assertTrue(next.validateWithResult().validationSuccessful);
        assertEquals(0,next.migrate().migrationsExecuted);
        try(var c=db.runtimeConnection(); var s=c.createStatement()) {
            for(var name:TABLES) {
                String table="finance."+name;
                try(var rs=s.executeQuery("""
                     SELECT p,has_table_privilege(c.oid,p),has_table_privilege(c.oid,p||' WITH GRANT OPTION'),
                            pg_has_role(c.relowner,'MEMBER'),pg_get_userbyid(c.relowner),
                            EXISTS(SELECT FROM aclexplode(coalesce(c.relacl,acldefault('r',c.relowner))) a
                                WHERE a.grantee NOT IN (c.relowner,(current_user::regrole)::oid)),
                            EXISTS(SELECT FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attacl IS NOT NULL)
                       FROM pg_class c CROSS JOIN unnest(ARRAY['SELECT','INSERT','UPDATE','DELETE',
                            'TRUNCATE','REFERENCES','TRIGGER','MAINTAIN']) p
                      WHERE c.oid='"""+table+"'::regclass")) {
                    int n=0;
                    while(rs.next()) {
                        n++;
                        assertEquals(Set.of("SELECT","INSERT").contains(rs.getString(1)),rs.getBoolean(2),table);
                        assertFalse(rs.getBoolean(3)); assertFalse(rs.getBoolean(4)); assertEquals(db.owner(),rs.getString(5));
                        assertFalse(rs.getBoolean(6)); assertFalse(rs.getBoolean(7));
                    }
                    assertEquals(8,n);
                }
                String field=name.endsWith("_line")?"period_id":"id";
                for(String sql:List.of("DELETE FROM "+table,"TRUNCATE "+table,"UPDATE "+table+" SET "+field+"="+field)) {
                    assertEquals("42501",assertThrows(SQLException.class,()->s.execute(sql)).getSQLState());
                }
            }
            // A period is never visible without its declared complete line set.
            c.setAutoCommit(false);
            assertEquals(1,s.executeUpdate(PERIOD));
            assertEquals("23514",assertThrows(SQLException.class,c::commit).getSQLState());
            c.rollback();
            assertEquals("23514",assertThrows(SQLException.class,()->s.execute(
                    PERIOD.replace("::date - 1","::date"))).getSQLState());
            c.rollback();
            assertEquals("23502",assertThrows(SQLException.class,()->s.execute(
                    PERIOD.replace("sha256('test'::bytea)","NULL"))).getSQLState());
            c.rollback();
            assertEquals("23514",assertThrows(SQLException.class,()->s.execute("""
                 INSERT INTO finance.cod_reconciliation_line(period_id,obligation_id,shipment_id,
                     evidence_digest,expected_vnd,outcome)
                 VALUES(gen_random_uuid(),gen_random_uuid(),gen_random_uuid(),sha256('test'::bytea),1,'MATCHED')
                 """)).getSQLState());
            c.rollback();
            for (var name:TABLES) {
                try(var rs=s.executeQuery("SELECT count(*) FROM finance."+name)) {
                    assertTrue(rs.next()); assertEquals(0,rs.getInt(1));
                }
            }
            c.rollback();
        }
    }
}
