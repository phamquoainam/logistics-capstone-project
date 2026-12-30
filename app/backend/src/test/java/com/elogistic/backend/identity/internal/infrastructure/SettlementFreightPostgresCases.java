package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit joined PG18 test only. No shared target, seed balance or simulated approval. */
final class SettlementFreightPostgresCases {
    static Flyway schema(Database db, UUID realm, String version) {
        return Flyway.configure().configuration(db.flyway(version,realm).getConfiguration())
                .locations("classpath:db/migration","classpath:remittance-workforce",
                        "classpath:cod-remittance-migration","classpath:cod-reconciliation-migration",
                        "classpath:cod-settlement-migration","classpath:counter-migration",
                        "classpath:settlement-freight-migration","classpath:settlement-payout-migration",
                        "classpath:merchant-statement-migration").load();
    }

    static void verify(PostgreSQLContainer pg, boolean upgrade) throws Exception {
        var realm=UUID.randomUUID();
        try (var isolated=new AdminOnboardingPostgresFixture(pg,realm,false)) {
            var db=isolated.database();
            db.flyway("91",realm).migrate();
            isolated.staffOperator(); // V91.1 requires the canonical TEST workforce binding.
            var all=schema(db,realm,"98.4");
            if (upgrade) {
                var original=schema(db,realm,"98.3");
                original.migrate();
                assertEquals("98.3", original.info().current().getVersion().toString());
                var checksums=Arrays.stream(original.info().applied()).map(m -> m.getChecksum()).toList();
                try(var c=db.migrationConnection(); var s=c.createStatement()) {
                    s.execute("SET ROLE "+db.owner());
                    var before=CourierCompletionStoragePostgresCases.inventory(c);
                    try(var r=s.executeQuery("SELECT 'r:'||'finance.freight_transaction_obligation_id_key'::regclass::oid")) {
                        assertTrue(r.next());
                        assertNotNull(before.remove(r.getString(1)));
                    }
                    assertEquals(1,all.migrate().migrationsExecuted);
                    var after=CourierCompletionStoragePostgresCases.inventory(c);
                    before.forEach((k,v) -> assertEquals(v,after.remove(k),k));
                    try(var r=s.executeQuery("""
                        SELECT 'r:'||oid FROM pg_class WHERE relnamespace='finance'::regnamespace
                         AND relkind='i' AND relname IN ('station_payment_once','freight_revision_once',
                           'freight_approval_reference','freight_transaction_audit_id_key',
                           'freight_transaction_source_receipt_ref_key')
                        UNION ALL SELECT 'f:'||oid FROM pg_proc WHERE pronamespace='finance'::regnamespace
                         AND proname IN ('guard_freight_approval','guard_freight_allocation')
                        """)) {
                        assertEquals(7,after.size());
                        while(r.next()) assertNotNull(after.remove(r.getString(1)));
                        assertTrue(after.isEmpty());
                    }
                }
                assertEquals(checksums,Arrays.stream(all.info().applied()).limit(checksums.size())
                        .map(m -> m.getChecksum()).toList());
            } else {
                all.migrate();
            }
            all.validate();
            assertEquals("98.4",all.info().current().getVersion().toString());
            assertEquals(0,all.migrate().migrationsExecuted);
            verifyGuards(db);
            try (var check=db.runtimeConnection();var ps=check.createStatement();
                 var rs=ps.executeQuery("""
                    SELECT count(*) FROM pg_catalog.pg_constraint c
                    WHERE (c.conrelid,c.conname) IN (
                        ('dispatch.operational_site_assignment'::regclass,'operational_site_assignment_permission_check'),
                        ('dispatch.workforce_assignment_receipt'::regclass,'workforce_assignment_receipt_permission_check'))
                      AND c.convalidated
                      AND strpos(pg_get_constraintdef(c.oid),'''PICKUP_TEAM_READ''')>0
                      AND strpos(pg_get_constraintdef(c.oid),'''COD_CASHIER_ASSIGN''')>0
                      AND strpos(pg_get_constraintdef(c.oid),'''COD_REMITTANCE_SUBMIT''')>0
                      AND strpos(pg_get_constraintdef(c.oid),'''COD_COLLECTION_CONFIRM''')>0
                    """)) {
                assertTrue(rs.next());
                assertEquals(2,rs.getInt(1));
            }

            var prior=Arrays.stream(all.info().applied()).map(m->m.getChecksum()).toList();
            var payout=schema(db,realm,"98.5");
            assertEquals(1,payout.migrate().migrationsExecuted);
            payout.validate();
            assertEquals("98.5",payout.info().current().getVersion().toString());
            assertEquals(prior,Arrays.stream(payout.info().applied()).limit(prior.size())
                    .map(m->m.getChecksum()).toList());
            assertEquals(0,payout.migrate().migrationsExecuted);
            var statement=schema(db,realm,"98.6");
            MerchantStatementScopePostgresCases.migrate(db,payout,statement);
            var locations=new java.util.ArrayList<>(Arrays.stream(statement.getConfiguration().getLocations())
                    .map(org.flywaydb.core.api.Location::getDescriptor).toList());
            locations.add("classpath:refund-migration");
            var refund=Flyway.configure().configuration(statement.getConfiguration())
                    .locations(locations.toArray(String[]::new)).target("98.7").load();
            assertEquals(1,refund.migrate().migrationsExecuted);
            refund.validate();
            assertEquals(0,refund.migrate().migrationsExecuted);
            try(var c=db.runtimeConnection(); var s=c.createStatement();
                var roles=s.executeQuery("""
                    SELECT has_table_privilege('finance.freight_refund','SELECT,INSERT,UPDATE,DELETE,TRUNCATE')
                        OR has_table_privilege('finance.freight_refund_entry','SELECT,INSERT,UPDATE,DELETE')
                        OR has_function_privilege('finance.check_freight_refund()','EXECUTE')
                    """)) {
                assertTrue(roles.next());
                assertFalse(roles.getBoolean(1));
            }
            try(var c=db.runtimeConnection(); var s=c.createStatement();
                var rows=s.executeQuery("SELECT count(*) FROM finance.cod_simulated_payout_receipt")) {
                assertTrue(rows.next());
                assertEquals(0,rows.getLong(1));
            }
        }
    }

    /** Called after the two-parcel Business Booking test, before any charge approval. */
    static void validateFinalPreview(Database db,UUID realm)throws Exception{
        var payout=schema(db,realm,"98.5");
        assertEquals(1,payout.migrate().migrationsExecuted);
        payout.validate();
        assertEquals("98.5",payout.info().current().getVersion().toString());
        assertEquals(0,payout.migrate().migrationsExecuted);
    }
    static void verifyBookingUpgrade(Database db, UUID realm) throws Exception {
        var original=booking(db);
        var upgrade=schema(db,realm,"98.4");
        upgrade.migrate();
        upgrade.validate();
        assertEquals(original,booking(db));
        try(var c=db.runtimeConnection(); var s=c.createStatement()) {
            // Reject invalid commands against the real obligation. No positive balance is seeded.
            var sql="""
                    INSERT INTO finance.freight_transaction(receipt_id,obligation_id,operation_key,
                        actor_id,content_digest,amount_vnd,currency,organization_id,shipment_id,policy,
                        revision,charge_vnd,paid_vnd,deducted_vnd,assignment_id,assignment_version,
                        audit_id,source_receipt_ref,reason_code)
                    SELECT gen_random_uuid(),id,gen_random_uuid(),creator_account_id,sha256(''::bytea),
                        1,'VND',%s,%s,'DEC-19',%s,amount_vnd,%s,0,gen_random_uuid(),1,
                        gen_random_uuid(),gen_random_uuid(),'INVALID_TEST'
                    FROM finance.pilot_shipping_obligation WHERE owner_type='BUSINESS'
                    """;
            for (var command:List.of(
                    sql.formatted("gen_random_uuid()","shipment_id","1","0"),
                    sql.formatted("organization_id","gen_random_uuid()","1","0"))) {
                var denied=assertThrows(SQLException.class,()->s.executeUpdate(command));
                assertEquals("23514",denied.getSQLState());
                assertTrue(denied.getMessage().contains("FREIGHT_ORIGINAL_UNAVAILABLE"));
            }
            var history=sql.formatted("organization_id","shipment_id","2","0");
            assertTrue(assertThrows(SQLException.class,()->s.executeUpdate(history))
                    .getMessage().contains("FREIGHT_HISTORY_MISSING"));
            for (String paid:List.of("NULL","amount_vnd","-1")) {
                var command=sql.formatted("organization_id","shipment_id","1",paid);
                var denied=assertThrows(SQLException.class,()->s.executeUpdate(command));
                assertEquals("23514",denied.getSQLState());
                assertTrue(denied.getMessage().contains("freight_operation_shape"));
            }
            try(var rows=s.executeQuery("""
                    SELECT (SELECT count(*) FROM finance.freight_transaction)
                         + (SELECT count(*) FROM finance.freight_entry)
                         + (SELECT count(*) FROM finance.cod_settlement_deduction)
                    """)) {
                assertTrue(rows.next()); assertEquals(0,rows.getInt(1));
            }
        }
        assertEquals(original,booking(db));
    }

    static void verifyStatementScope(Database db, UUID realm, javax.sql.DataSource source, UUID shipment) throws Exception {
        var payout = schema(db,realm,"98.5");
        payout.migrate();
        payout.validate();
        MerchantStatementScopePostgresCases.migrate(db,payout,schema(db,realm,"98.6"));
        MerchantStatementScopePostgresCases.verify(db,source,shipment);
    }

    private static List<UUID> booking(Database db) throws Exception {
        try(var c=db.runtimeConnection(); var s=c.createStatement(); var r=s.executeQuery("""
                SELECT f.id,f.shipment_id,f.organization_id,f.quote_id,b.operation_key
                FROM finance.pilot_shipping_obligation f JOIN orders.organization_booking_receipt b
                  ON b.target_id=f.shipment_id AND b.organization_id=f.organization_id AND b.quote_id=f.quote_id
                WHERE f.owner_type='BUSINESS' AND f.state='UNPAID' AND f.amount_vnd=53000
                  AND (SELECT count(*) FROM orders.pilot_parcel p WHERE p.shipment_id=f.shipment_id)=2
                """)) {
            assertTrue(r.next());
            var keys=List.of(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),
                    r.getObject(4,UUID.class),r.getObject(5,UUID.class));
            assertFalse(r.next()); return keys;
        }
    }

    private static void verifyGuards(Database db) throws Exception {
        try(var c=db.runtimeConnection(); var s=c.createStatement()) {
            for (String name:List.of("freight_transaction","freight_entry","cod_settlement_deduction")) {
                String table="finance."+name;
                try(var r=s.executeQuery("""
                        SELECT p,has_table_privilege(c.oid,p),has_table_privilege(c.oid,p||' WITH GRANT OPTION'),
                               pg_has_role(c.relowner,'MEMBER'),pg_get_userbyid(c.relowner),
                               EXISTS(SELECT FROM aclexplode(coalesce(c.relacl,acldefault('r',c.relowner))) a
                                   WHERE a.grantee NOT IN (c.relowner,(current_user::regrole)::oid)),
                               EXISTS(SELECT FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attacl IS NOT NULL)
                          FROM pg_class c CROSS JOIN unnest(ARRAY['SELECT','INSERT','UPDATE','DELETE',
                               'TRUNCATE','REFERENCES','TRIGGER','MAINTAIN']) p
                         WHERE c.oid='"""+table+"'::regclass")) {
                    int count=0;
                    while (r.next()) {
                        count++;
                        assertEquals(Set.of("SELECT","INSERT").contains(r.getString(1)),r.getBoolean(2));
                        assertFalse(r.getBoolean(3)); assertFalse(r.getBoolean(4));
                        assertEquals(db.owner(),r.getString(5)); assertFalse(r.getBoolean(6)); assertFalse(r.getBoolean(7));
                    }
                    assertEquals(8,count);
                }
                var key=name.equals("cod_settlement_deduction")?"charge_id":"receipt_id";
                for (var sql:List.of("UPDATE "+table+" SET "+key+"="+key+" WHERE false",
                        "DELETE FROM "+table+" WHERE false","TRUNCATE "+table+" CASCADE"))
                    assertEquals("42501",assertThrows(SQLException.class,()->s.execute(sql)).getSQLState());
            }
            try(var r=s.executeQuery("""
                    SELECT prosecdef,has_function_privilege(oid,'EXECUTE'),proconfig::text
                      FROM pg_proc WHERE pronamespace='finance'::regnamespace
                       AND proname IN ('guard_station_payment','guard_freight_approval','guard_freight_allocation')
                    """)) {
                int count=0;
                while(r.next()) {
                    count++;
                    assertFalse(r.getBoolean(1)); assertFalse(r.getBoolean(2));
                    assertEquals("{search_path=pg_catalog}",r.getString(3));
                }
                assertEquals(3,count);
            }
            try(var r=s.executeQuery("""
                    SELECT convalidated,pg_get_constraintdef(oid) FROM pg_constraint
                     WHERE conrelid='finance.cod_settlement_deduction'::regclass
                       AND confrelid='finance.freight_transaction'::regclass AND contype='f'
                    """)) {
                assertTrue(r.next()); assertTrue(r.getBoolean(1));
                assertTrue(r.getString(2).contains("(evidence_id, charge_id, evidence_version, approved_vnd, charge_vnd, paid_vnd, deducted_vnd)"));
                assertTrue(r.getString(2).endsWith("(receipt_id, obligation_id, revision, amount_vnd, charge_vnd, paid_vnd, deducted_vnd)"));
                assertFalse(r.next());
            }
            String insert="""
                    INSERT INTO finance.freight_transaction(receipt_id,obligation_id,operation_key,actor_id,
                        content_digest,amount_vnd,currency,organization_id,policy,recorded_at,posting_xid)
                    VALUES(gen_random_uuid(),gen_random_uuid(),gen_random_uuid(),gen_random_uuid(),
                        sha256(''::bytea),1,'VND',gen_random_uuid(),?,clock_timestamp(),pg_current_xact_id())
                    """;
            try(var p=c.prepareStatement(insert)) {
                p.setNull(1,java.sql.Types.VARCHAR);
                assertEquals("23502",assertThrows(SQLException.class,p::executeUpdate).getSQLState());
                for (var policy:List.of("DEC-19","DEC11_STATION_CASH_V1","OTHER")) {
                    p.setString(1,policy);
                    var error=assertThrows(SQLException.class,p::executeUpdate);
                    assertEquals("23514",error.getSQLState());
                    assertTrue(error.getMessage().contains(switch(policy) {
                        case "DEC-19" -> "FREIGHT_ORIGINAL_UNAVAILABLE";
                        case "DEC11_STATION_CASH_V1" -> "FREIGHT_OBLIGATION_MISMATCH";
                        default -> "freight_operation_shape";
                    }));
                }
            }
            try(var r=s.executeQuery("SELECT count(*) FROM finance.freight_transaction")) {
                assertTrue(r.next()); assertEquals(0,r.getInt(1));
            }
        }
    }
}
