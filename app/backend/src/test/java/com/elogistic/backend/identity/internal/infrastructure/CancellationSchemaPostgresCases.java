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
    /** Reinstall the identical guard after the genuine browser Bookings, as a forward upgrade does.
     * No Booking, Parcel, receipt or financial fact is rewritten. */
    static void verifyHistoricalReadCompatibility(Database db)throws Exception {
        try(var owner=db.migrationConnection();var q=owner.createStatement()) {
            q.execute("SET ROLE "+db.owner());
            String definition;
            try(var rows=q.executeQuery("SELECT pg_get_functiondef('orders.guard_shipment_action()'::regprocedure)")) {
                assertTrue(rows.next());definition=rows.getString(1);
            }
            q.execute(definition);
        }
        var source=new org.springframework.jdbc.datasource.DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);
        var writer=new com.elogistic.backend.orders.internal.infrastructure.JdbcPreIntakeCancellations(source,"TEST",()->true);
        var transaction=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
        var shipments=jdbc.queryForList("SELECT id FROM orders.pilot_shipment ORDER BY id",java.util.UUID.class);
        assertEquals(2,shipments.size());
        var charges=new com.elogistic.backend.orders.internal.infrastructure.JdbcBookingChargeFacts(source,true);
        for(var shipment:shipments) {
            var parcels=jdbc.queryForList("SELECT id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",java.util.UUID.class,shipment);
            boolean cancelled=jdbc.queryForObject("SELECT EXISTS(SELECT FROM orders.shipment_action_revision WHERE shipment_id=? AND decision='CANCELLED')",Boolean.class,shipment);
            // Use only the original payment binding and real browser cancellation within this
            // scoped Orders adapter test. No Finance session or disclosure is authorized here.
            var binding=jdbc.queryForObject("""
                    SELECT owner_type,organization_id,facility_id,quote_id,total_vnd
                    FROM orders.pilot_shipment WHERE id=?
                    """,(rs,n)->new com.elogistic.backend.orders.api.BookingChargeFacts.Binding(shipment,
                            rs.getString(1),rs.getObject(2,java.util.UUID.class),rs.getObject(3,java.util.UUID.class),
                            rs.getObject(4,java.util.UUID.class),rs.getLong(5)),shipment);
            transaction.executeWithoutResult(status->{
                var resource=org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source);
                var checks=new java.util.concurrent.atomic.AtomicInteger();
                assertEquals(cancelled,charges.cancelledBeforeService(actual->{
                    assertSame(resource,actual);
                    checks.incrementAndGet();
                },binding));
                assertEquals(2,checks.get());
                assertThrows(SecurityException.class,()->charges.cancelledBeforeService(
                        ignored->{throw new SecurityException();},binding));
            });
            Runnable check=()->transaction.execute(status->{
                writer.requireNotCancelled(org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source),shipment,parcels);
                return null;
            });
            if(cancelled)assertEquals("SHIPMENT_CANCELLED",assertThrows(IllegalStateException.class,check::run).getMessage());
            else assertDoesNotThrow(check::run);
        }
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_revision WHERE decision='CANCELLED'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation WHERE state='UNPAID'",Integer.class));
        assertEquals(2,jdbc.queryForObject("""
                SELECT count(DISTINCT s.id) FROM orders.pilot_shipment s
                JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.consumed_by=s.id
                JOIN finance.pilot_shipping_obligation f ON f.shipment_id=s.id AND f.quote_id=q.id
                WHERE f.state='UNPAID' AND f.currency='VND'
                  AND f.amount_vnd=s.total_vnd AND f.amount_vnd=q.total_vnd
                  AND to_jsonb(q)->>'cod_selection' IS NULL AND to_jsonb(q)->>'pickup_selection' IS NULL
                """,Integer.class));
        var facts=new com.elogistic.backend.orders.internal.infrastructure.JdbcAdminShipmentFacts(source);
        var from=jdbc.queryForObject("SELECT min(created_at) FROM orders.pilot_shipment",java.sql.Timestamp.class).toInstant();
        var cancelledAt=jdbc.queryForObject(
                "SELECT recorded_at FROM orders.shipment_action_revision WHERE kind='CANCEL' AND decision='CANCELLED'",
                java.sql.Timestamp.class).toInstant();
        var cancelledId=jdbc.queryForObject(
                "SELECT shipment_id FROM orders.shipment_action_revision WHERE kind='CANCEL' AND decision='CANCELLED'",
                java.util.UUID.class);
        var until=cancelledAt.plusSeconds(1);
        assertThrows(SecurityException.class,()->facts.capture(()->{throw new SecurityException();},from,until,cancelledAt,null));
        // Scoped adapter check against the real browser cancellation. No grant or endpoint is added.
        com.elogistic.backend.orders.api.AdminShipmentFacts.Access read=()->{};
        assertTrue(facts.capture(read,from,until,cancelledAt.minusNanos(1000),"BOOKED").stream()
                .anyMatch(row->row.id().equals(cancelledId)));
        assertTrue(facts.capture(read,from,until,cancelledAt,null).stream()
                .anyMatch(row->row.id().equals(cancelledId)&&row.status().equals("CANCELLED")));
        assertFalse(facts.capture(read,from,until,cancelledAt,"BOOKED").stream()
                .anyMatch(row->row.id().equals(cancelledId)));
    }
    /** Executes the actual gate against catalog changes before any business records exist.
     * Expected results are literal: the admitted V91 schema passes; each loss of proof denies. */
    static void verifyFinanceCoverage(Database db) throws Exception {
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
            assertEquals(expected,actual,"D_FINANCE_STRUCTURAL_SOURCE_COVERAGE");
        }
    }

}
