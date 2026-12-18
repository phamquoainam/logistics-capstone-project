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

/** Explicit combined PG18 test. Requires the actual V91, V96 and V97 sources. */
final class CodSettlementPostgresCases {
    private static final List<String> TABLES = List.of("cod_settlement","cod_settlement_item",
            "cod_settlement_deduction","cod_settlement_event");

    private static Flyway migrations(Database db, String version) {
        return Flyway.configure().configuration(db.flyway(version).getConfiguration())
                .locations("classpath:db/migration","classpath:cod-remittance-migration",
                        "classpath:cod-reconciliation-migration","classpath:cod-settlement-migration").load();
    }

    static void verify(PostgreSQLContainer pg) throws Exception {
        var db = PostgresTestcontainersSupport.database(pg);
        var previous = migrations(db,"97.2");
        previous.migrate();
        assertEquals("97.2",previous.info().current().getVersion().toString());
        var checksums = Arrays.stream(previous.info().applied()).map(m -> m.getChecksum()).toList();
        var next = migrations(db,"97.3");
        try (var c=db.migrationConnection(); var s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());
            var before=CourierCompletionStoragePostgresCases.inventory(c);
            assertEquals(1,next.migrate().migrationsExecuted);
            var after=CourierCompletionStoragePostgresCases.inventory(c);
            before.forEach((k,v)->assertEquals(v,after.get(k),k));
            var added=new HashSet<>(after.keySet());
            added.removeAll(before.keySet());
            var expected=new HashSet<String>();
            for (var table:TABLES) {
                try (var r=s.executeQuery("SELECT 'r:'||'finance."+table+"'::regclass::oid UNION ALL "
                        +"SELECT 'r:'||indexrelid FROM pg_index WHERE indrelid='finance."+table+"'::regclass")) {
                    while(r.next()) expected.add(r.getString(1));
                }
            }
            for (var name:List.of("guard_cod_settlement","check_cod_settlement")) {
                try(var r=s.executeQuery("SELECT 'f:'||oid,prosecdef,has_function_privilege('"+db.runtime()
                        +"',oid,'EXECUTE'),proconfig::text FROM pg_proc WHERE oid='finance."+name+"()'::regprocedure")) {
                    assertTrue(r.next()); expected.add(r.getString(1)); assertFalse(r.getBoolean(2));
                    assertFalse(r.getBoolean(3)); assertEquals("{search_path=pg_catalog}",r.getString(4));
                }
            }
            assertEquals(expected,added);
        }
        assertEquals(checksums,Arrays.stream(next.info().applied()).limit(checksums.size()).map(m -> m.getChecksum()).toList());
        verifyDatabase(db,next);
        var fresh=PostgresTestcontainersSupport.database(pg);
        var all=migrations(fresh,"97.3");
        all.migrate();
        verifyDatabase(fresh,all);
    }

    private static void verifyDatabase(Database db,Flyway schema) throws Exception {
        assertEquals("97.3",schema.info().current().getVersion().toString());
        assertTrue(schema.validateWithResult().validationSuccessful);
        assertEquals(0,schema.migrate().migrationsExecuted);
        try (var c=db.runtimeConnection(); var s=c.createStatement()) {
            for (var name:TABLES) {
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
                        assertEquals(Set.of("SELECT","INSERT").contains(rs.getString(1)),rs.getBoolean(2));
                        assertFalse(rs.getBoolean(3)); assertFalse(rs.getBoolean(4));
                        assertEquals(db.owner(),rs.getString(5)); assertFalse(rs.getBoolean(6)); assertFalse(rs.getBoolean(7));
                    }
                    assertEquals(8,n);
                }
                for(String sql:List.of("UPDATE "+table+" SET settlement_id=settlement_id",
                        "DELETE FROM "+table,"TRUNCATE "+table+" CASCADE")) {
                    assertEquals("42501",assertThrows(SQLException.class,()->s.execute(sql)).getSQLState());
                }
                try(var r=s.executeQuery("SELECT count(*) FROM "+table)) {
                    assertTrue(r.next()); assertEquals(0,r.getInt(1));
                }
            }
            // No matching committed period, allocation or approval. Never mint a financial event.
            for (var table:TABLES) {
                var failure=assertThrows(SQLException.class,()->s.execute(
                        "INSERT INTO finance."+table+" (settlement_id) VALUES (gen_random_uuid())"));
                assertTrue(Set.of("23502","23503","23514").contains(failure.getSQLState()),failure.getSQLState());
            }
        }
    }
}
