package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationReceipts;
import java.util.UUID;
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
            "cod_reconciliation_period", "cod_reconciliation_line", "cod_discrepancy_revision",
            "cod_control_revision", "cod_discrepancy_correction");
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
        var original = migrations(db,"97");
        var next = migrations(db,"97.2");
        try (var c=db.migrationConnection(); var s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());
            var before=CourierCompletionStoragePostgresCases.inventory(c);
            assertEquals(1,original.migrate().migrationsExecuted);
            assertEquals(2,next.migrate().migrationsExecuted);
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
            for (var f:List.of("guard_reconciliation_write","check_reconciliation_period",
                    "guard_cod_control_revision","guard_cod_correction")) {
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
        var all = migrations(fresh,"97.2");
        all.migrate();
        verifyDatabase(fresh,all);
        // Reuse the existing TEST organization fixture. No shared credentials or runtime grants.
        var organization = FinanceHttpsRuntime.organization(fresh,UUID.randomUUID().toString());
        var runtime = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                fresh.url(),fresh.runtime(),fresh.runtimePassword());
        com.elogistic.backend.finance.internal.infrastructure.ControlRevisionPostgresCases.verify(runtime,organization);
    }

    /** This transaction intentionally cannot close. It must not disclose its provisional period as a receipt. */
    private static void verifyUncommittedReceipt(Database db) throws Exception {
        try (var c = db.runtimeConnection()) {
            var source = new org.springframework.jdbc.datasource.SingleConnectionDataSource(c, true);
            var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
            var tx = new org.springframework.transaction.support.TransactionTemplate(
                    new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
            tx.setIsolationLevel(java.sql.Connection.TRANSACTION_READ_COMMITTED);
            var reader = new com.elogistic.backend.finance.internal.infrastructure.JdbcReconciliationReceipts(source,"TEST");
            tx.executeWithoutResult(status -> {
                var original = jdbc.queryForObject(PERIOD + " RETURNING organization_id, business_date, original_key, "
                                + "encode(snapshot_digest,'hex'), actor_id, assignment_id", (rs,n) ->
                        new java.util.AbstractMap.SimpleImmutableEntry<>(
                                new CodReconciliationReceipts.Original(rs.getObject(1,UUID.class),
                                        rs.getObject(2,java.time.LocalDate.class),rs.getObject(3,UUID.class),rs.getString(4)),
                                new CodReconciliationAccess.Assignment(rs.getObject(5,UUID.class),rs.getObject(6,UUID.class),
                                        1,rs.getObject(1,UUID.class),CodReconciliationAccess.Action.READ)));
                var request = original.getKey();
                var actor = original.getValue();
                class Reader implements CodReconciliationAccess {
                    int checks;
                    Assignment current = actor;
                    boolean revoke;
                    @Override public Assignment requireCurrent(Object resource, UUID organization) {
                        assertSame(resource,org.springframework.transaction.support.TransactionSynchronizationManager
                                .getResource(source));
                        assertEquals(request.organization(), organization);
                        if (++checks > 1 && revoke) throw new SecurityException();
                        return current;
                    }
                    @Override public void requireDistinct(Object resource, UUID organization, List<UUID> accounts) {
                        fail("No close authority on receipt lookup");
                    }
                }
                var read = new Reader();
                assertThrows(CodReconciliationReceipts.Unavailable.class, () -> reader.lookup(read,request));
                assertEquals(2, read.checks);
                for (var filter : com.elogistic.backend.finance.api.CodReconciliationHistory.Filter.values()) {
                    var query = new com.elogistic.backend.finance.api.CodReconciliationHistory.Query(
                            request.organization(),request.day(),filter,null,10);
                    assertThrows(CodReconciliationReceipts.Unavailable.class, () -> reader.history(new Reader(),query));
                }
                var revoked = new Reader();
                revoked.revoke = true;
                assertThrows(SecurityException.class, () -> reader.lookup(revoked, request));
                for (var scope : List.of(
                        new CodReconciliationAccess.Assignment(actor.actorId(),actor.assignmentId(),1,
                                UUID.randomUUID(),CodReconciliationAccess.Action.READ),
                        new CodReconciliationAccess.Assignment(actor.actorId(),actor.assignmentId(),1,
                                actor.organizationId(),CodReconciliationAccess.Action.CLOSE))) {
                    var wrong = new Reader();
                    wrong.current = scope;
                    assertThrows(SecurityException.class, () -> reader.lookup(wrong, request));
                }
                assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM finance.cod_reconciliation_period",Integer.class));
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_reconciliation_line",Integer.class));
                status.setRollbackOnly();
            });
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_reconciliation_period",Integer.class));
        }
    }

    private static void verifyDatabase(Database db, Flyway next) throws Exception {
        verifyUncommittedReceipt(db);
        assertEquals("97.2",next.info().current().getVersion().toString());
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
            // Failure at the owner boundary, before a missing FK or a provisional case can leak.
            for (String attempt : List.of("""
                    INSERT INTO finance.cod_control_revision
                    (id,organization_id,revision,actor_id,assignment_id,assignment_version,evidence_id,
                     evidence_version,policy_version,environment,disputed,held,restricted,content_digest,
                     valid_until,original_key,audit_id)
                    VALUES(gen_random_uuid(),gen_random_uuid(),1,gen_random_uuid(),gen_random_uuid(),1,
                           gen_random_uuid(),1,'DEC-19','TEST',false,false,false,sha256('test'::bytea),
                           clock_timestamp()+interval '1 hour',gen_random_uuid(),gen_random_uuid())
                    ""","""
                    INSERT INTO finance.cod_discrepancy_correction
                    (id,case_id,source_revision,request_id,collection_id,organization_id,station_id,shift_id,
                     shift_version,action,actor_id,amount_vnd,original_key,content_digest,audit_id)
                    VALUES(gen_random_uuid(),gen_random_uuid(),1,gen_random_uuid(),gen_random_uuid(),
                           gen_random_uuid(),gen_random_uuid(),gen_random_uuid(),1,'ACCEPT_SHORTAGE',
                           gen_random_uuid(),1,gen_random_uuid(),sha256('test'::bytea),gen_random_uuid())
                    """)) {
                assertEquals("23514",assertThrows(SQLException.class,()->s.execute(attempt)).getSQLState());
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
