package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.util.*;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Real PostgreSQL schema/ACL/clock checks. No collection or successful E claim. */
public final class EFinanceBusinessClockPostgresCases {
    private EFinanceBusinessClockPostgresCases() {}
    public static Flyway schema(Database db,UUID realm) {
        return Flyway.configure().configuration(CodReviewEvidencePostgresCases.schema(db,realm).getConfiguration())
            .locations("classpath:db/migration","classpath:remittance-workforce","classpath:cod-remittance-migration",
                "classpath:cod-reconciliation-migration","classpath:cod-settlement-migration","classpath:counter-migration",
                "classpath:settlement-freight-migration","classpath:settlement-payout-migration",
                "classpath:merchant-statement-migration","classpath:cod-review-migration",
                "classpath:e-business-clock-migration").target("98.9").load();
    }
    public static void verify(Database db,UUID realm,DataSource source,UUID shipment) throws Exception {
        var schema=schema(db,realm);
        var checksums=Arrays.stream(schema.info().applied()).map(m->m.getChecksum()).toList();
        assertEquals(1,schema.migrate().migrationsExecuted);
        schema.validate();
        assertEquals(checksums,Arrays.stream(schema.info().applied()).limit(checksums.size()).map(m->m.getChecksum()).toList());
        assertEquals(0,schema.migrate().migrationsExecuted);
        var jdbc=new JdbcTemplate(source);
        UUID org=jdbc.queryForObject("SELECT organization_id FROM finance.cod_obligation WHERE shipment_id=?",UUID.class,shipment);
        UUID obligation=jdbc.queryForObject("SELECT id FROM finance.cod_obligation WHERE shipment_id=?",UUID.class,shipment);
        var tx=new TransactionTemplate(new JdbcTransactionManager(source));
        tx.executeWithoutResult(t->{
            var time=FinanceBusinessTime.now(jdbc,org);
            assertTrue(jdbc.queryForObject("SELECT ?::timestamptz BETWEEN clock_timestamp()-interval '3 seconds' AND clock_timestamp()",
                    Boolean.class,time));
        });
        String row="'"+org+"','"+shipment+"','"+obligation+"'";
        String values="INSERT INTO finance.e_test_business_clock(organization_id,shipment_id,obligation_id,revision,"
                +"business_date,real_anchor,business_anchor,real_end) VALUES("+row
                +",1,(clock_timestamp() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date,clock_timestamp(),clock_timestamp(),"
                +"clock_timestamp()+interval '10 minutes')";
        db.ownerExecute(values);
        assertTrue(jdbc.queryForObject("""
            SELECT revision=1 AND business_anchor=real_anchor
              AND business_anchor<((business_date+1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')
              FROM finance.e_test_business_clock WHERE organization_id=?
            """,Boolean.class,org));
        // Same Backend writer and same PG clock. Before cutoff it must reject
        // before attempting source verification or issuing a receipt.
        var day=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        var command=new com.elogistic.backend.finance.api.CodReconciliationReceipts.Original(
                org,day,UUID.randomUUID(),"a".repeat(64));
        var actor=UUID.randomUUID();var duty=UUID.randomUUID();
        var authority=new com.elogistic.backend.finance.api.CodReconciliationAccess(){
            public Assignment requireCurrent(Object resource,UUID organization){
                assertSame(TransactionSynchronizationManager.getResource(source),resource);
                assertEquals(org,organization);
                return new Assignment(actor,duty,1,org,Action.CLOSE);
            }
            public void requireDistinct(Object r,UUID o,List<UUID> people){fail("before cutoff");}
        };
        var closer=new JdbcReconciliationClose(source,"TEST",java.time.ZoneId.of("Asia/Ho_Chi_Minh"),
                (scope,date,items)->{throw new AssertionError("must reject before cutoff");});
        assertThrows(com.elogistic.backend.finance.api.CodReconciliationReceipts.Conflict.class,
                ()->tx.execute(t->closer.close(authority,command)));
        var denied=assertThrows(java.sql.SQLException.class,()->db.ownerExecute(
            "INSERT INTO finance.e_test_business_clock SELECT organization_id,shipment_id,obligation_id,2,"
            +"business_date,real_anchor,business_anchor,real_end,environment FROM finance.e_test_business_clock"));
        assertTrue(denied.getMessage().contains("E_CLOCK_FIN03_AND_CLEANUP_REQUIRED"));
        for(String sql:List.of(values,"UPDATE finance.e_test_business_clock SET revision=1",
                "DELETE FROM finance.e_test_business_clock","TRUNCATE finance.e_test_business_clock")){
            try(var c=db.runtimeConnection();var s=c.createStatement()){
                assertEquals("42501",assertThrows(java.sql.SQLException.class,()->s.execute(sql)).getSQLState());
            }
        }
        assertTrue(jdbc.queryForObject("""
            SELECT has_table_privilege('finance.e_test_business_clock','SELECT')
              AND NOT has_table_privilege('finance.e_test_business_clock','INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
              AND has_function_privilege('finance.e_test_business_now(uuid)','EXECUTE')
              AND NOT has_function_privilege('finance.guard_e_test_business_clock()','EXECUTE')
              AND NOT EXISTS(SELECT FROM pg_proc p CROSS JOIN LATERAL aclexplode(p.proacl) a
                  WHERE p.oid='finance.e_test_business_now(uuid)'::regprocedure AND a.grantee=0)
            """,Boolean.class));
        assertThrows(DataAccessException.class,()->tx.execute(t->
                jdbc.queryForObject("SELECT finance.e_test_business_now(NULL)",java.sql.Timestamp.class)));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM finance.e_test_business_clock",Integer.class));
        for(String table:List.of("cod_collection","cod_reconciliation_period","cod_settlement","cod_simulated_payout_receipt"))
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance."+table,Integer.class));
    }
}
