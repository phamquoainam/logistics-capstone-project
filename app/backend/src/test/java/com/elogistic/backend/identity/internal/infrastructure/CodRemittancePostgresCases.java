package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated schema proof only. The upstream V91 test double has no write path for the application. */
final class CodRemittancePostgresCases {
    private static final List<String> TABLES = List.of("cod_cashier_shift_revision","cod_remittance_request",
            "cod_remittance_item","cod_count_receipt","cod_count_item","cod_shift_close_item");
    private static Flyway isolated(Database db) {
        return Flyway.configure().configuration(db.flyway("latest").getConfiguration())
                .resourceProvider(historicalResources())
                .locations("classpath:db/migration","classpath:cod-remittance-migration").load();
    }

    /** Historical V87 -> V96 storage contract, with its explicit read-only
     * upstream double. The separate genuine V91 HTTPS/remittance tests retain
     * the full current migration stream. Never replace the canonical provider. */
    private static org.flywaydb.core.api.ResourceProvider historicalResources() {
        var resources=new ArrayList<org.flywaydb.core.api.resource.LoadableResource>();
        var versions=new ArrayList<String>();
        var resolver=new org.springframework.core.io.support.PathMatchingResourcePatternResolver();
        try {
            for(String location:List.of("db/migration","cod-remittance-migration")) {
                for(var resource:resolver.getResources("classpath:"+location+"/V*.sql")) {
                    var name=Objects.requireNonNull(resource.getFilename());
                    var version=org.flywaydb.core.api.MigrationVersion.fromVersion(
                            name.substring(1,name.indexOf("__")).replace('_','.'));
                    if(location.equals("db/migration") && version.compareTo(
                            org.flywaydb.core.api.MigrationVersion.fromVersion("87"))>0)continue;
                    versions.add(version.toString());
                    resources.add(new org.flywaydb.core.internal.resource.classpath.ClassPathResource(
                        new org.flywaydb.core.api.Location("classpath:"+location),location+"/"+name,
                        CodRemittancePostgresCases.class.getClassLoader(),java.nio.charset.StandardCharsets.UTF_8));
                }
            }
        } catch(java.io.IOException failure){throw new IllegalStateException("HISTORICAL_REMITTANCE_RESOURCES_REQUIRED",failure);}
        var expected=new ArrayList<>(com.elogistic.backend.testsupport.ReviewedMigrationBaseline.VERSIONS
                .stream().takeWhile(v->!v.equals("88")).toList());
        expected.addAll(List.of("96","96.1","96.2"));
        versions.sort(Comparator.comparing(org.flywaydb.core.api.MigrationVersion::fromVersion));
        assertEquals(expected,versions,"Exact historical stream; no missing or future fixture migrations");
        return new org.flywaydb.core.api.ResourceProvider() {
            public org.flywaydb.core.api.resource.LoadableResource getResource(String name){
                return resources.stream().filter(r->r.getAbsolutePath().equals(name)
                    || r.getRelativePath().equals(name) || r.getFilename().equals(name)).findFirst().orElse(null);
            }
            public Collection<org.flywaydb.core.api.resource.LoadableResource> getResources(String prefix,String[] suffixes){
                return resources.stream().filter(r->r.getFilename().startsWith(prefix)
                    && Arrays.stream(suffixes).anyMatch(s->r.getFilename().endsWith(s))).toList();
            }
        };
    }

    static void verify(PostgreSQLContainer pg) throws Exception {
        // No shared databases. This historical contract deliberately predates V91.
        // Minimal upstream read proof in a separate fixture DB only, never evidence of a payment or POD.
        var sample = PostgresTestcontainersSupport.database(pg);
        sample.flyway("87").migrate();
        var proof = new RemittanceProof(sample);
        proof.install();
        verifyUpgrade(sample);
        proof.verify();
        // An unclosed revision from V96 is deliberately not an opening.
        var legacy = proof.unverifiedAssignment();
        var next = Flyway.configure().configuration(isolated(sample).getConfiguration()).target("96.1").load();
        try (var c=sample.migrationConnection(); var s=c.createStatement()) {
            s.execute("SET ROLE "+sample.owner());
            var before=CourierCompletionStoragePostgresCases.inventory(c);
            assertEquals(1,next.migrate().migrationsExecuted);
            assertEquals(before,CourierCompletionStoragePostgresCases.inventory(c));
            assertEquals("96.1",next.info().current().getVersion().toString());
            assertTrue(next.validateWithResult().validationSuccessful);
            assertEquals(0,next.migrate().migrationsExecuted);
        }
        proof.verifyHistorical(legacy);
        holderUpgrade(sample);
        proof.verifyHistorical(legacy);

        var fresh=PostgresTestcontainersSupport.database(pg);
        fresh.flyway("87").migrate();
        var lifecycle=new RemittanceProof(fresh);
        lifecycle.install();
        verifyFresh(fresh);
        lifecycle.verifyShiftLifecycle();
    }

    static void verifyUpgrade(Database db) throws Exception {
        var old = db.flyway("87");
        var baseline = Arrays.stream(old.info().applied()).map(m -> m.getChecksum()).toList();
        // Preserve all original V96 checks on the pre-upgrade schema.
        var next = Flyway.configure().configuration(isolated(db).getConfiguration()).target("96").load();
        try (var c=db.migrationConnection(); var s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());
            var before=CourierCompletionStoragePostgresCases.inventory(c);
            assertEquals(1,next.migrate().migrationsExecuted);
            var after=CourierCompletionStoragePostgresCases.inventory(c);
            before.forEach((k,v)->assertEquals(v,after.get(k),k));
            var added=new HashSet<>(after.keySet());
            added.removeAll(before.keySet());
            var expected=new HashSet<String>();
            for(var t:TABLES) {
                try(var r=s.executeQuery("SELECT 'r:'||'finance."+t+"'::regclass::oid UNION ALL SELECT 'r:'||indexrelid FROM pg_index WHERE indrelid='finance."+t+"'::regclass")) {
                    while(r.next())expected.add(r.getString(1));
                }
            }
            for(var f:List.of("guard_remittance_write","check_remittance_commit")) {
                try(var r=s.executeQuery("SELECT 'f:'||oid,prosecdef,has_function_privilege('"+db.runtime()+"',oid,'EXECUTE'),proconfig::text FROM pg_proc WHERE oid='finance."+f+"()'::regprocedure")) {
                    assertTrue(r.next());expected.add(r.getString(1));assertFalse(r.getBoolean(2));
                    assertFalse(r.getBoolean(3));assertEquals("{search_path=pg_catalog}",r.getString(4));
                }
            }
            assertEquals(expected,added);
        }
        var applied=next.info().applied();
        assertEquals("96",applied[applied.length-1].getVersion().toString());
        assertEquals(baseline,Arrays.stream(applied).limit(baseline.size()).map(m->m.getChecksum()).toList());
        assertTrue(next.validateWithResult().validationSuccessful);
        assertEquals(0,next.migrate().migrationsExecuted);
        checkPrivileges(db,TABLES);
    }

    private static final String HOLDER = "cod_pending_holder_statement";

    private static void holderUpgrade(Database db) throws Exception {
        var next = isolated(db);
        try (var c=db.migrationConnection(); var s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());
            var before=CourierCompletionStoragePostgresCases.inventory(c);
            assertEquals(1,next.migrate().migrationsExecuted);
            var after=CourierCompletionStoragePostgresCases.inventory(c);
            before.forEach((k,v)->assertEquals(v,after.get(k),k));
            var added=new HashSet<>(after.keySet());
            added.removeAll(before.keySet());
            var expected=new HashSet<String>();
            try(var r=s.executeQuery("""
                    SELECT 'r:'||'finance.cod_pending_holder_statement'::regclass::oid
                    UNION ALL SELECT 'r:'||indexrelid FROM pg_index
                     WHERE indrelid='finance.cod_pending_holder_statement'::regclass
                    """)) {
                while(r.next())expected.add(r.getString(1));
            }
            try(var r=s.executeQuery("SELECT 'f:'||oid,prosecdef,has_function_privilege('"+db.runtime()
                    +"',oid,'EXECUTE'),proconfig::text FROM pg_proc WHERE oid="
                    +"'finance.guard_pending_holder_statement()'::regprocedure")) {
                assertTrue(r.next()); expected.add(r.getString(1)); assertFalse(r.getBoolean(2));
                assertFalse(r.getBoolean(3)); assertEquals("{search_path=pg_catalog}",r.getString(4));
            }
            assertEquals(expected,added);
        }
        assertEquals("96.2",next.info().current().getVersion().toString());
        assertTrue(next.validateWithResult().validationSuccessful);
        assertEquals(0,next.migrate().migrationsExecuted);
        checkPrivileges(db,List.of(HOLDER));
    }

    static void verifyFresh(Database db) throws Exception {
        var next=isolated(db);
        next.migrate();
        assertEquals("96.2",next.info().current().getVersion().toString());
        checkPrivileges(db,TABLES);
        checkPrivileges(db,List.of(HOLDER));
        assertTrue(next.validateWithResult().validationSuccessful);
        assertEquals(0,next.migrate().migrationsExecuted);
    }

    private static void checkPrivileges(Database db,List<String> tables) throws Exception {
        try (var c=db.runtimeConnection(); var s=c.createStatement()) {
            for(var t:tables) {
                String table="finance."+t;
                try(var rs=s.executeQuery("""
                     SELECT p,has_table_privilege(c.oid,p),has_table_privilege(c.oid,p||' WITH GRANT OPTION'),
                            pg_has_role(c.relowner,'USAGE'),pg_get_userbyid(c.relowner),
                            EXISTS(SELECT FROM aclexplode(coalesce(c.relacl,acldefault('r',c.relowner))) a
                                WHERE a.grantee NOT IN (c.relowner,(current_user::regrole)::oid)),
                            EXISTS(SELECT FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attacl IS NOT NULL)
                       FROM pg_class c CROSS JOIN unnest(ARRAY['SELECT','INSERT','UPDATE','DELETE',
                            'TRUNCATE','REFERENCES','TRIGGER','MAINTAIN']) p
                      WHERE c.oid='"""+table+"'::regclass")){
                    int n=0;
                    while(rs.next()){
                        n++;
                        assertEquals(Set.of("SELECT","INSERT").contains(rs.getString(1)),rs.getBoolean(2),table);
                        assertFalse(rs.getBoolean(3));assertFalse(rs.getBoolean(4));assertEquals(db.owner(),rs.getString(5));
                        assertFalse(rs.getBoolean(6));assertFalse(rs.getBoolean(7));
                    }
                    assertEquals(8,n);
                }
                try (var r=s.executeQuery("SELECT count(*) FROM "+table)){ assertTrue(r.next());assertEquals(0,r.getInt(1)); }
                for(String denied: List.of("DELETE FROM ","TRUNCATE ")) {
                    var error=assertThrows(SQLException.class,()->s.execute(denied+table));
                    assertEquals("42501",error.getSQLState());
                }
                String field=t.equals("cod_count_receipt") ? "cashier_id" :
                        (t.endsWith("_item") || t.equals(HOLDER) ? "collection_id" : "shift_id");
                assertEquals("42501",assertThrows(SQLException.class,()->s.execute(
                        "UPDATE "+table+" SET "+field+"="+field)).getSQLState());
            }
        }
    }
}
