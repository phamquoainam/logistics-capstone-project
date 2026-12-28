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

    /** Original clock binding, not authorization. Security clocks always remain real. */
    public record Basis(UUID organization,UUID shipment,UUID obligation,java.time.LocalDate day,
                        java.time.Instant realEnd) {
        @Override public String toString(){return "EClockBasis[redacted]";}
    }

    /** Explicit owner configuration after the original genuine Booking commit.
     * No schema creation, grant, clock mutation or existing-row repair occurs here. */
    public static Basis begin(Database db,DataSource source,FreshCodReviewCoverage original,
            UUID shipment,UUID obligation,java.time.Instant realEnd) throws Exception {
        requireTarget(db,source);
        var jdbc=new JdbcTemplate(source);
        new TransactionTemplate(new JdbcTransactionManager(source)).executeWithoutResult(t->{
            original.requireCommitted(TransactionSynchronizationManager.getResource(source),shipment,obligation);
            if(original.batchConfigured()) original.originalBatch();
        });
        UUID org=jdbc.queryForObject("SELECT organization_id FROM finance.cod_obligation WHERE id=? AND shipment_id=?",
                UUID.class,obligation,shipment);
        if(realEnd==null || !realEnd.isAfter(java.time.Instant.now())
                || !realEnd.equals(realEnd.truncatedTo(java.time.temporal.ChronoUnit.MICROS)))
            throw new IllegalStateException("E_CLOCK_ORIGINAL_DEADLINE_REQUIRED");
        // All interpolated values are typed UUID/Instant. The existing owner helper
        // selects the isolated migration owner; the DB trigger proves the binding.
        db.ownerExecute("INSERT INTO finance.e_test_business_clock(organization_id,shipment_id,obligation_id,revision,"
            +"business_date,real_anchor,business_anchor,real_end) VALUES('"+org+"','"+shipment+"','"+obligation
            +"',1,(clock_timestamp() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date,clock_timestamp(),clock_timestamp(),'"
            +realEnd+"')");
        return basis(source,org,shipment,obligation,realEnd,1);
    }

    /** Call only after the before-cutoff denial has been observed. The original
     * coverage and committed FIN03 readback are rechecked; SQL enforces both lease
     * revocations, two PODs per shipment and one forward step with unchanged end. */
    public static Basis advance(Database db,DataSource source,FreshCodReviewCoverage original,Basis expected,
            FreshCodReviewCoverage.CommittedRemittance remittance) throws Exception {
        requireTarget(db,source);
        if(expected==null || remittance==null)throw new IllegalStateException("E_CLOCK_ORIGINAL_FIN03_REQUIRED");
        if(!expected.equals(basis(source,expected.organization(),expected.shipment(),expected.obligation(),expected.realEnd(),1)))
            throw new IllegalStateException("E_CLOCK_ORIGINAL_BASIS_REQUIRED");
        var committed=new TransactionTemplate(new JdbcTransactionManager(source)).execute(t->{
            if(!original.batchConfigured())
                return original.committedRemittance(expected.shipment(),expected.obligation());
            return original.countedBatch().stream().filter(item->item.shipment().equals(expected.shipment())
                    && item.obligation().equals(expected.obligation())).findFirst().orElseThrow();
        });
        if(!remittance.equals(committed) || !expected.organization().equals(remittance.organization()))
            throw new IllegalStateException("E_CLOCK_ORIGINAL_FIN03_REQUIRED");
        db.ownerExecute("INSERT INTO finance.e_test_business_clock(organization_id,shipment_id,obligation_id,revision,"
            +"business_date,real_anchor,business_anchor,real_end) SELECT organization_id,shipment_id,obligation_id,2,"
            +"business_date,real_anchor,business_anchor,real_end FROM finance.e_test_business_clock WHERE organization_id='"
            +expected.organization()+"' AND revision=1");
        return basis(source,expected.organization(),expected.shipment(),expected.obligation(),expected.realEnd(),2);
    }

    private static void requireTarget(Database db,DataSource source) {
        if(db==null || source==null || !db.name().matches("argopost_admin_uat_[a-f0-9]{12}")
                || !Boolean.TRUE.equals(new JdbcTemplate(source).queryForObject("SELECT current_database()=? "
                    +"AND current_user=? AND identity.local_staff_environment_matches('TEST')",Boolean.class,db.name(),db.runtime())))
            throw new IllegalStateException("E_CLOCK_ISOLATED_SOURCE_REQUIRED");
    }

    private static Basis basis(DataSource source,UUID organization,UUID shipment,UUID obligation,
            java.time.Instant realEnd,int revision) {
        var result=new JdbcTemplate(source).query("""
            SELECT business_date FROM finance.e_test_business_clock
            WHERE organization_id=? AND shipment_id=? AND obligation_id=? AND real_end=? AND revision=?
              AND clock_timestamp()<real_end AND real_anchor<=clock_timestamp()
              AND (SELECT max(revision) FROM finance.e_test_business_clock WHERE organization_id=?)=?
              AND (revision=1 AND business_anchor=real_anchor OR revision=2 AND
                finance.e_test_business_now(organization_id)>=(business_date+1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')
            """,(r,n)->new Basis(organization,shipment,obligation,r.getObject(1,java.time.LocalDate.class),realEnd),
            organization,shipment,obligation,java.sql.Timestamp.from(realEnd),revision,organization,revision);
        if(result.size()!=1)throw new IllegalStateException("E_CLOCK_ORIGINAL_BASIS_REQUIRED");
        return result.getFirst();
    }
    /** Upstream contract stubs in a separate owned V87 database. They test only
     * the actual clock DDL, advance guard and time mapping, never genuine FIN03. */
    private static void installClockStubs(Database db) throws Exception {
        try(var in=EFinanceBusinessClockPostgresCases.class.getResourceAsStream(
                "/e-business-clock-migration/V98_9__e_test_business_clock.sql")){
            if(in==null)throw new IllegalStateException("CLOCK_RESOURCE_REQUIRED");
            var script=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            int boundary=script.indexOf("CREATE OR REPLACE FUNCTION finance.guard_reconciliation_write()");
            assertTrue(boundary>0);
            db.ownerExecute("""
                CREATE TABLE finance.cod_obligation(id uuid,shipment_id uuid,organization_id uuid,
                    environment text,amount_vnd bigint,xmin_dummy bigint,PRIMARY KEY(id,shipment_id,environment));
                CREATE TABLE finance.cod_review_evidence(obligation_id uuid,shipment_id uuid,organization_id uuid,kind text);
                CREATE TABLE finance.cod_collection(id uuid,obligation_id uuid,courier_id uuid,received_vnd bigint,environment text);
                CREATE TABLE finance.cod_remittance_item(collection_id uuid,request_id uuid,previous_request_id uuid,declared_vnd bigint);
                CREATE TABLE finance.cod_remittance_request(id uuid,courier_id uuid,environment text,shift_id uuid,shift_version bigint);
                CREATE TABLE finance.cod_count_receipt(id uuid,request_id uuid,cashier_id uuid,environment text,recorded_at timestamptz);
                CREATE TABLE finance.cod_count_item(request_id uuid,collection_id uuid,counted_vnd bigint,accepted_vnd bigint,
                    outstanding_vnd bigint,excess_vnd bigint,discrepancy_id uuid);
                CREATE TABLE finance.cod_shift_close_item(request_id uuid,collection_id uuid,count_receipt_id uuid,
                    shift_id uuid,close_version bigint,holder text);
                CREATE TABLE finance.cod_cashier_shift_revision(shift_id uuid,revision bigint,cashier_id uuid,
                    station_id uuid,closed boolean,recorded_at timestamptz,environment text);
                CREATE TABLE finance.cod_collection_item(collection_id uuid);
                CREATE TABLE finance.cod_reconciliation_period(organization_id uuid);
                """);
            db.ownerExecute(script.substring(0,boundary).replace("${runtimeRole}",db.runtime()));
        }
    }

    // Only a contract check against stubs. Never write a business outcome or grants in a real schema.
    public static void verifyThreeAdvanceContract(Database db) throws Exception {
        installClockStubs(db);
        db.ownerExecute("""
            ALTER TABLE finance.cod_obligation ADD currency text DEFAULT 'VND';
            ALTER TABLE finance.cod_collection ADD cash_confirmed boolean DEFAULT true,
                ADD method text DEFAULT 'SIMULATED_CASH', ADD collected_at timestamptz DEFAULT clock_timestamp();
            ALTER TABLE finance.cod_collection_item ADD pod_id uuid DEFAULT gen_random_uuid(),
                ADD parcel_id uuid DEFAULT gen_random_uuid();
            ALTER TABLE finance.cod_remittance_item ADD due_vnd bigint DEFAULT 345678;
            ALTER TABLE finance.cod_remittance_request ADD item_count integer DEFAULT 3,
                ADD recorded_at timestamptz DEFAULT clock_timestamp();
            ALTER TABLE finance.cod_cashier_shift_revision ADD actor_id uuid DEFAULT gen_random_uuid(),
                ADD item_count integer DEFAULT 3, ADD pending_count integer DEFAULT 0, ADD discrepancy_count integer DEFAULT 0,
                ADD due_vnd bigint DEFAULT 1037034, ADD declared_vnd bigint DEFAULT 1037034,
                ADD counted_vnd bigint DEFAULT 1037034, ADD accepted_vnd bigint DEFAULT 1037034;
            CREATE TABLE finance.stub_site_grant(site_id uuid,account_id uuid,permission text,state text,effective_to timestamptz);
            """);
        try(var in=EFinanceBusinessClockPostgresCases.class.getResourceAsStream(
                "/bl501-clock-three/V98_10__three_obligation_test_clock.sql")){
            var script=new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            // The real table is checked separately on V98.10 with actual Booking and no grant.
            db.ownerExecute(script.replace("dispatch.operational_site_assignment","finance.stub_site_grant"));
        }
        UUID org=UUID.randomUUID();
        db.ownerExecute("""
            INSERT INTO finance.cod_obligation(id,shipment_id,organization_id,environment,amount_vnd)
                SELECT gen_random_uuid(),gen_random_uuid(),'%s','TEST',345678 FROM generate_series(1,3);
            INSERT INTO finance.cod_review_evidence SELECT id,shipment_id,organization_id,'COVERAGE' FROM finance.cod_obligation;
            """.formatted(org));
        db.ownerExecute("""
            INSERT INTO finance.e_test_business_clock
                SELECT organization_id,shipment_id,id,1,(clock_timestamp() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date,
                    clock_timestamp(),clock_timestamp(),clock_timestamp()+interval '5 minutes','TEST'
                FROM finance.cod_obligation LIMIT 1
            """);
        String advance="""
            INSERT INTO finance.e_test_business_clock SELECT organization_id,shipment_id,obligation_id,2,
                business_date,real_anchor,business_anchor,real_end,environment FROM finance.e_test_business_clock WHERE revision=1
            """;
        db.ownerExecute("""
            INSERT INTO finance.cod_collection(id,obligation_id,courier_id,received_vnd,environment)
                SELECT gen_random_uuid(),id,'%s',amount_vnd,'TEST' FROM finance.cod_obligation;
            INSERT INTO finance.cod_collection_item(collection_id) SELECT id FROM finance.cod_collection,generate_series(1,2);
            INSERT INTO finance.cod_remittance_request(id,courier_id,environment,shift_id,shift_version)
                SELECT gen_random_uuid(),courier_id,'TEST',gen_random_uuid(),2 FROM finance.cod_collection LIMIT 1;
            INSERT INTO finance.cod_remittance_item SELECT c.id,r.id,NULL,c.received_vnd
                FROM finance.cod_collection c,finance.cod_remittance_request r;
            INSERT INTO finance.cod_count_receipt SELECT gen_random_uuid(),id,gen_random_uuid(),'TEST',clock_timestamp()
                FROM finance.cod_remittance_request;
            INSERT INTO finance.cod_count_item SELECT request_id,collection_id,345678,345678,0,0,NULL
                FROM finance.cod_remittance_item;
            INSERT INTO finance.cod_cashier_shift_revision(shift_id,revision,cashier_id,station_id,closed,recorded_at,environment)
                SELECT shift_id,1,cashier_id,gen_random_uuid(),false,clock_timestamp(),'TEST'
                FROM finance.cod_remittance_request,finance.cod_count_receipt;
            INSERT INTO finance.cod_cashier_shift_revision(shift_id,revision,cashier_id,station_id,closed,recorded_at,environment)
                SELECT shift_id,3,cashier_id,station_id,true,clock_timestamp(),'TEST' FROM finance.cod_cashier_shift_revision;
            INSERT INTO finance.cod_shift_close_item SELECT i.request_id,i.collection_id,t.id,r.shift_id,3,'CASHIER'
                FROM finance.cod_remittance_item i,finance.cod_count_receipt t,finance.cod_remittance_request r;
            """.formatted(UUID.randomUUID()));
        assertTrue(assertThrows(java.sql.SQLException.class,()->db.ownerExecute(advance))
                .getMessage().contains("E_CLOCK_FIN03_AND_CLEANUP_REQUIRED"));
        db.ownerExecute("""
            INSERT INTO finance.stub_site_grant
                SELECT a.station_id,b.actor,b.permission,'REVOKED',e.real_end
                FROM finance.cod_cashier_shift_revision a,finance.cod_remittance_request r,finance.e_test_business_clock e,
                LATERAL (VALUES (a.actor_id,'DELIVERY_RELEASE'),(a.actor_id,'COD_CASHIER_ASSIGN'),
                    (r.courier_id,'DELIVERY_LOAD_CONFIRM'),(r.courier_id,'DELIVERY_CONFIRM'),
                    (r.courier_id,'COD_COLLECTION_READ'),(r.courier_id,'COD_COLLECTION_CONFIRM'),
                    (r.courier_id,'COD_REMITTANCE_READ'),(r.courier_id,'COD_REMITTANCE_SUBMIT'),
                    (a.cashier_id,'COD_CASHIER_READ'),(a.cashier_id,'COD_CASHIER_COUNT'),
                    (a.cashier_id,'COD_CASHIER_CLOSE')) b(actor,permission) WHERE a.revision=1
            """);
        // Each deliberately invalid contract is rolled back by its rejection.
        for(String change:List.of(
                "UPDATE finance.stub_site_grant SET state='ACTIVE' WHERE permission='COD_CASHIER_CLOSE'",
                "UPDATE finance.cod_count_item SET accepted_vnd=0",
                "UPDATE finance.cod_cashier_shift_revision SET pending_count=1 WHERE closed",
                "UPDATE finance.cod_collection_item SET pod_id=(SELECT pod_id FROM finance.cod_collection_item LIMIT 1)",
                "DELETE FROM finance.cod_collection_item WHERE ctid=(SELECT ctid FROM finance.cod_collection_item LIMIT 1)")){
            var denied=assertThrows(java.sql.SQLException.class,()->db.ownerExecute(change+";"+advance));
            assertTrue(denied.getMessage().contains("E_CLOCK_FIN03_AND_CLEANUP_REQUIRED"));
        }
        db.ownerExecute(advance);
        // These upstream stubs have no runtime grants. Check the SQL contract here,
        // and the real V91 runtime read separately in verify() below.
        db.ownerExecute("""
            DO $$ BEGIN
              IF (SELECT count(*)=2 AND count(DISTINCT real_end)=1 AND clock_timestamp()<min(real_end)
                  AND finance.e_test_business_now('%s')>=((min(business_date)+1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')
                  FROM finance.e_test_business_clock) IS NOT TRUE THEN RAISE EXCEPTION 'BAD_CUTOFF'; END IF;
            END $$;
            """.formatted(org));
        assertTrue(assertThrows(java.sql.SQLException.class,()->db.ownerExecute(advance))
                .getMessage().contains("E_CLOCK_SINGLE_ADVANCE"));
        db.ownerExecute("INSERT INTO finance.cod_obligation(id,shipment_id,organization_id,environment,amount_vnd)"
                +" VALUES(gen_random_uuid(),gen_random_uuid(),'"+org+"','TEST',345678)");
        assertTrue(assertThrows(java.sql.SQLException.class,()->db.ownerExecute(
                "SELECT finance.e_test_business_now('"+org+"')")).getMessage().contains("E_CLOCK_BINDING"));
    }

    public static void verifyAdvanceContract(Database db) throws Exception {
        UUID org=UUID.randomUUID(),shipment=UUID.randomUUID(),obligation=UUID.randomUUID();
        installClockStubs(db);
        db.ownerExecute("INSERT INTO finance.cod_obligation VALUES('"+obligation+"','"+shipment+"','"+org+"','TEST',100,0);"
                +"INSERT INTO finance.cod_review_evidence VALUES('"+obligation+"','"+shipment+"','"+org+"','COVERAGE')");
        String insert="INSERT INTO finance.e_test_business_clock(organization_id,shipment_id,obligation_id,revision,"
                +"business_date,real_anchor,business_anchor,real_end) VALUES('"+org+"','"+shipment+"','"+obligation
                +"',1,(clock_timestamp() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date,clock_timestamp(),clock_timestamp(),"
                +"clock_timestamp()+interval '5 minutes')";
        db.ownerExecute(insert);
        var source=new org.springframework.jdbc.datasource.DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
        var jdbc=new JdbcTemplate(source);
        var tx=new TransactionTemplate(new JdbcTransactionManager(source));
        String advance="INSERT INTO finance.e_test_business_clock SELECT organization_id,shipment_id,obligation_id,2,"
                +"business_date,real_anchor,business_anchor,real_end,environment FROM finance.e_test_business_clock WHERE revision=1";
        assertThrows(java.sql.SQLException.class,()->db.ownerExecute(advance));
        UUID cash=UUID.randomUUID(),courier=UUID.randomUUID(),cashier=UUID.randomUUID(),request=UUID.randomUUID(),
                receipt=UUID.randomUUID(),shift=UUID.randomUUID(),station=UUID.randomUUID();
        db.ownerExecute("INSERT INTO finance.cod_collection VALUES('"+cash+"','"+obligation+"','"+courier+"',100,'TEST');"
                +"INSERT INTO finance.cod_remittance_item VALUES('"+cash+"','"+request+"',NULL,100);"
                +"INSERT INTO finance.cod_remittance_request VALUES('"+request+"','"+courier+"','TEST','"+shift+"',2);"
                +"INSERT INTO finance.cod_count_receipt VALUES('"+receipt+"','"+request+"','"+cashier+"','TEST',clock_timestamp());"
                +"INSERT INTO finance.cod_count_item VALUES('"+request+"','"+cash+"',100,100,0,0,NULL);"
                +"INSERT INTO finance.cod_cashier_shift_revision VALUES('"+shift+"',2,'"+cashier+"','"+station+"',false,clock_timestamp(),'TEST'),"
                +"('"+shift+"',3,'"+cashier+"','"+station+"',true,clock_timestamp(),'TEST');"
                +"INSERT INTO finance.cod_shift_close_item VALUES('"+request+"','"+cash+"','"+receipt+"','"+shift+"',3,'CASHIER');"
                +"INSERT INTO finance.cod_collection_item VALUES('"+cash+"'),('"+cash+"')");
        db.ownerExecute(advance);
        tx.executeWithoutResult(t->{
            assertTrue(jdbc.queryForObject("""
                SELECT finance.e_test_business_now(?) >= ((business_date+1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')
                   AND clock_timestamp() < ((business_date+1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')
                   AND clock_timestamp()<real_end AND finance.e_test_business_now(?)>real_end
                FROM finance.e_test_business_clock WHERE organization_id=? AND revision=2
                """,Boolean.class,org,org,org));
            assertTrue(FinanceBusinessTime.now(jdbc,org).toInstant().isAfter(java.time.Instant.now().plusSeconds(60)));
        });
        assertThrows(java.sql.SQLException.class,()->db.ownerExecute(advance));
        assertThrows(java.sql.SQLException.class,()->db.ownerExecute(
                "UPDATE finance.e_test_business_clock SET business_anchor=real_anchor"));
        assertTrue(jdbc.queryForObject("""
            SELECT count(*)=2 AND count(DISTINCT real_end)=1
              AND min(business_anchor-real_anchor)=interval '0'
              AND max(business_anchor-real_anchor)>interval '0'
            FROM finance.e_test_business_clock WHERE organization_id=?
            """,Boolean.class,org));
        assertEquals(Boolean.TRUE,tx.execute(t->jdbc.queryForObject("SELECT finance.e_test_business_now(?) "
                +"BETWEEN clock_timestamp()-interval '1 second' AND clock_timestamp()",Boolean.class,UUID.randomUUID())));
    }


    public static Flyway schema(Database db,UUID realm) {
        return Flyway.configure().configuration(CodReviewEvidencePostgresCases.schema(db,realm).getConfiguration())
            .locations("classpath:db/migration","classpath:remittance-workforce","classpath:cod-remittance-migration",
                "classpath:cod-reconciliation-migration","classpath:cod-settlement-migration","classpath:counter-migration",
                "classpath:settlement-freight-migration","classpath:settlement-payout-migration",
                "classpath:merchant-statement-migration","classpath:cod-review-migration",
                "classpath:e-business-clock-migration").target("98.9").load();
    }
    // Called within the countedBatch transaction, only before the one allowed advance.
    static void requireBatchPreview(JdbcTemplate jdbc,UUID organization,java.time.LocalDate day) {
        if(!Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT obj_description('finance.e_test_business_now(uuid)'::regprocedure,'pg_proc')='BL501-CLOCK-THREE'
               AND count(*)=1 AND min(revision)=1 AND min(business_date)=?
               AND min(real_anchor)=min(business_anchor) AND clock_timestamp()<min(real_end)
               AND finance.e_test_business_now(?)<((min(business_date)+1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')
            FROM finance.e_test_business_clock WHERE organization_id=?
            """,Boolean.class,day,organization,organization)))
            throw new com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable();
    }

    // Separate opt-in. Never put the three-order amendment on the singleton migration path.
    public static Flyway threeOrderSchema(Database db,UUID realm) {
        var config=schema(db,realm).getConfiguration();
        var locations=new ArrayList<>(Arrays.asList(config.getLocations()));
        locations.add(new org.flywaydb.core.api.Location("classpath:bl501-clock-three"));
        return Flyway.configure().configuration(config)
                .locations(locations.toArray(org.flywaydb.core.api.Location[]::new)).target("98.10").load();
    }
    public static void verify(Database db,UUID realm,DataSource source,UUID shipment,
            FreshCodReviewCoverage original) throws Exception {
        boolean three=original.batchConfigured();
        var schema=schema(db,realm);
        var checksums=Arrays.stream(schema.info().applied()).map(m->m.getChecksum()).toList();
        assertEquals(1,schema.migrate().migrationsExecuted);
        schema.validate();
        assertEquals(checksums,Arrays.stream(schema.info().applied()).limit(checksums.size()).map(m->m.getChecksum()).toList());
        assertEquals(0,schema.migrate().migrationsExecuted);
        if(three) {
            var batch=threeOrderSchema(db,realm);
            assertEquals(1,batch.migrate().migrationsExecuted);
            batch.validate();
            assertEquals(0,batch.migrate().migrationsExecuted);
        }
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
        var end=java.time.Instant.now().plusSeconds(600).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var binding=begin(db,source,original,shipment,obligation,end);
        var deniedClock=com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable.class;
        assertThrows(deniedClock,()->requireBatchPreview(jdbc,org,binding.day().plusDays(1)));
        assertThrows(deniedClock,()->requireBatchPreview(jdbc,UUID.randomUUID(),binding.day()));
        if(!three)assertThrows(deniedClock,()->requireBatchPreview(jdbc,org,binding.day()));
        if(three) {
            requireBatchPreview(jdbc,org,binding.day());
            tx.executeWithoutResult(t->assertEquals(3,original.originalBatch().size()));
            assertTrue(jdbc.queryForObject("""
                SELECT finance.e_test_business_now(?) BETWEEN clock_timestamp()-interval '1 second' AND clock_timestamp()
                """,Boolean.class,org));
            var late=assertThrows(java.sql.SQLException.class,()->db.ownerExecute(
                "INSERT INTO finance.e_test_business_clock SELECT organization_id,shipment_id,obligation_id,2,"
                +"business_date,real_anchor,business_anchor,real_end+interval '1 second',environment "
                +"FROM finance.e_test_business_clock"));
            assertTrue(late.getMessage().contains("E_CLOCK_SINGLE_ADVANCE"));
        }
        assertEquals(org,binding.organization());
        assertEquals(end,binding.realEnd());
        assertThrows(java.sql.SQLException.class,()->begin(db,source,original,shipment,obligation,end));
        assertThrows(IllegalStateException.class,()->advance(db,source,original,binding,null));
        assertThrows(com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable.class,()->begin(db,source,
                new FreshCodReviewCoverage(source,org),shipment,obligation,end));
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
