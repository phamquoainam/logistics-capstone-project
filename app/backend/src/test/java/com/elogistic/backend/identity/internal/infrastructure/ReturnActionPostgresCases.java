package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import com.elogistic.backend.dispatch.api.StationHandbackReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.RequestedReturns;
import com.elogistic.backend.orders.api.CustomerReturnRequests;
import com.elogistic.backend.orders.api.ReturnHandoverReads.DropOff;
import com.elogistic.backend.orders.internal.infrastructure.JdbcCustomerReturnRequests;
import com.elogistic.backend.orders.api.ReturnApprovals;
import com.elogistic.backend.orders.internal.infrastructure.JdbcReturnApprovals;
import com.elogistic.backend.orders.api.ReturnRoutingReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcReturnRoutingReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcRequestedReturns;
import com.elogistic.backend.workflow.internal.CurrentReturnEvidence;
import javax.sql.DataSource;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;

import static org.junit.jupiter.api.Assertions.*;

/** Isolated SQL contract. Uses existing Booking and committed V93 designations,
 * not a substitute for Identity duty, physical receipt, or a Return decision. */
final class ReturnActionPostgresCases {
    private static final String CHECK = "orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)";
    private static final String ROUTE = "orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)";
    static void verifyStorage(Database db) throws Exception {
        verifyStorage(db,true);
    }

    private static void verifyStorage(Database db, boolean includeCancellation) throws Exception {
        // Cancellation belongs to disposable Task C databases only. The physical Handback
        // fixture exercises the full T14 chain under the isolated Admin database contract.
        var locations=new ArrayList<>(List.of("classpath:db/migration","classpath:failed-delivery-migration",
                "classpath:return-action-migration","classpath:return-decision-migration"));
        if (includeCancellation) locations.add("classpath:cancellation-migration");
        var baseline=db.flyway("latest");
        // The joined Admin driver may already have installed V94 and V94.1 after V93.
        // Resolve that history for validation without opting standalone fixtures into reattempts.
        if (!includeCancellation && java.util.Arrays.stream(baseline.info().applied())
                .anyMatch(m -> "94.1".equals(String.valueOf(m.getVersion())))) {
            locations.add("classpath:reattempt-migration");
        }
        var flyway=Flyway.configure().configuration(baseline.getConfiguration())
                .locations(locations.toArray(String[]::new)).load();
        flyway.migrate();
        assertEquals(includeCancellation ? "95.21" : "95.19",flyway.info().current().getVersion().getVersion());
        assertTrue(flyway.validateWithResult().validationSuccessful);
        assertEquals(0,flyway.migrate().migrationsExecuted);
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

    // The issuer and original intake adapter below are scoped test inputs. Booking, V93,
    // customer writes, rollback, recovery and subsequent selectors run against PostgreSQL.
    private static CustomerReturnRequests.Receipt customerRequest(Statement sql, DataSource data,
                                                                    Designation designation) throws SQLException {
        var shipment=designation.shipmentId();
        var parcels=designation.items().stream().map(i->i.release().binding().parcelId()).toList();
        var command=new CustomerReturnRequests.Command(shipment,parcels,UUID.randomUUID());
        UUID account,org,facility;
        DropOff origin;
        String code;
        try (var facts=sql.executeQuery("""
                SELECT coalesce(s.owner_id,s.creator_account_id),s.organization_id,s.facility_id,
                       i.site_id,v.version,i.station_code
                FROM orders.pilot_shipment s JOIN dispatch.pilot_intake_acceptance i ON i.shipment_id=s.id
                JOIN dispatch.carrier_site_version v ON v.id=i.site_version_id AND v.site_id=i.site_id
                WHERE i.inspection='MATCHED' AND i.environment='TEST' AND s.id='%s'
                """.formatted(shipment))) {
            assertTrue(facts.next());
            account=facts.getObject(1,UUID.class);
            org=facts.getObject(2,UUID.class);
            facility=facts.getObject(3,UUID.class);
            origin=new DropOff(new Revision(facts.getObject(4,UUID.class),facts.getLong(5)));
            code=facts.getString(6);
            assertFalse(facts.next());
        }
        var enabled=new AtomicBoolean(true);
        var store=new JdbcCustomerReturnRequests(data,"TEST",enabled::get,(resource,id,booked)->{
            assertSame(TransactionSynchronizationManager.getResource(data),resource);
            assertEquals(shipment,id);
            assertEquals(code,booked);
            return origin;
        });
        var tx=new TransactionTemplate(new DataSourceTransactionManager(data));
        tx.setIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        var session=UUID.randomUUID();
        var wrong=new CustomerReturnRequests.Requester(UUID.randomUUID(),session,org,org==null?null:UUID.randomUUID());
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.request((r,id)->wrong,command)));
        if (org!=null && facility==null) {
            // The legacy selector fixture can exercise SQL only. No facility may be invented.
            assertThrows(IllegalStateException.class,()->tx.execute(s->store.request((r,id)->
                    new CustomerReturnRequests.Requester(account,session,org,wrong.facility()),command)));
            return null;
        }
        var who=new CustomerReturnRequests.Requester(account,session,org,facility);
        CustomerReturnRequests.Access access=(resource,id)->{
            assertSame(TransactionSynchronizationManager.getResource(data),resource);
            assertEquals(shipment,id);
            return who;
        };
        assertThrows(IllegalStateException.class,()->store.request(access,command));
        var partial=new CustomerReturnRequests.Command(shipment,List.of(parcels.getFirst()),command.originalKey());
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.request(access,partial)));
        var missing=new JdbcCustomerReturnRequests(data,"TEST",enabled::get,(resource,id,booked)->{
            throw new IllegalStateException("MISSING_ORIGIN");
        });
        assertEquals("MISSING_ORIGIN",assertThrows(IllegalStateException.class,
                ()->tx.execute(s->missing.request(access,command))).getMessage());
        try {
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
                assertNotNull(store.request(access,command));
                enabled.set(false);
            }));
            assertFalse(enabled.get(),"request must reach the late revocation check");
        } finally { enabled.set(true); }
        assertEquals(java.util.Optional.empty(),tx.execute(s->store.receipt(access,command)));
        var original=tx.execute(s->store.request(access,command));
        assertNotNull(original);
        assertEquals(original,tx.execute(s->store.receipt(access,command).orElseThrow()));
        var reordered=new CustomerReturnRequests.Command(shipment,parcels.reversed(),command.originalKey());
        assertEquals(original,tx.execute(s->store.request(access,reordered)));
        assertEquals("RETURN_KEY_CONFLICT",assertThrows(IllegalStateException.class,
                ()->tx.execute(s->store.request(access,partial))).getMessage());
        assertThrows(SecurityException.class,()->tx.execute(s->store.receipt((r,id)->{
            throw new SecurityException("REVOKED");
        },command)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.receipt((r,id)->wrong,command)));
        return original;
    }

    static void verifySelection(Database db,DataSource data,Designation designation) throws Exception {
        var shipment=designation.shipmentId();
        verifyStorage(db,false);
        var action=UUID.randomUUID();
        var actor=UUID.randomUUID();
        var revision=UUID.randomUUID();
        try (var connection=db.migrationConnection(); var s=connection.createStatement()) {
            s.execute("SET ROLE "+db.owner());
            connection.setAutoCommit(false);
            // Source the test request from the original receipt, frozen intake and V69.
            String insert="""
                INSERT INTO orders.shipment_action_revision
                    (revision_id,action_id,revision,kind,shipment_id,current_booking_ref,source_ref,source_version,
                     reason_code,decision,origin_kind,origin_ref,origin_version,requester_id,actor_id,
                     original_key,content_digest,audit_id)
                SELECT '%s','%s',1,'RETURN',s.id,r.booking_operation_key,coalesce(s.draft_id,s.organization_preparation_id),
                     s.draft_version,'FAILED_DELIVERY','REQUESTED','DROP_OFF',i.site_id,v.version,
                     coalesce(s.owner_id,s.creator_account_id),coalesce(s.owner_id,s.creator_account_id),
                     gen_random_uuid(),sha256(uuid_send(s.id)),gen_random_uuid()
                FROM orders.pilot_shipment s
                JOIN dispatch.pilot_intake_acceptance i ON i.shipment_id=s.id
                JOIN dispatch.carrier_site_version v ON v.id=i.site_version_id AND v.site_id=i.site_id
                JOIN orders.delivery_restriction_revision r ON r.shipment_id=s.id AND r.revision=1
                WHERE s.id='%s' LIMIT 1
                """.formatted(revision,action,shipment);
            assertEquals(1,s.executeUpdate(insert));
            assertEquals("23514",assertThrows(SQLException.class,connection::commit).getSQLState());
            connection.rollback();
            assertEquals(1,s.executeUpdate(insert));
            String items="""
                INSERT INTO orders.shipment_action_item (revision_id,shipment_id,parcel_id,restriction_revision)
                SELECT '%s',shipment_id,parcel_id,revision FROM orders.delivery_restriction_revision
                WHERE shipment_id='%s' AND revision=1
                """.formatted(revision,shipment);
            assertEquals(2,s.executeUpdate(items));
            var expected="(SELECT jsonb_agg(jsonb_build_object('parcelId',b.parcel_id,'designationId',h.id,"
                    +"'designationVersion',h.revision) ORDER BY b.parcel_id) FROM orders.handback_request_item b "
                    +"JOIN orders.handback_request h ON h.id=b.request_id WHERE b.shipment_id='"+shipment+"')";
            var call="SELECT orders.require_current_return_action('"+actor+"','"+action+"',1,'"+shipment+"',";
            deny(s,call+expected+")");
            connection.rollback();
            var customer=customerRequest(s,data,designation);
            if (customer==null) {
                assertEquals(1,s.executeUpdate(insert));
                assertEquals(2,s.executeUpdate(items));
                connection.commit();
            } else {
                call=call.replace(action.toString(),customer.request().id().toString());
                action=customer.request().id();
                revision=customer.receiptId();
            }
            UUID requester;
            try (var row=s.executeQuery("SELECT requester_id FROM orders.shipment_action_revision WHERE revision_id='"+revision+"'")) {
                assertTrue(row.next());
                requester=row.getObject(1,UUID.class);
            }
            consumer(data,designation,new Revision(action,1),actor,requester);
            var route=call.replace("require_current_return_action","require_current_return_routing");
            deny(s,route+expected+")");
            deny(s,route.replace(",1,",",2,")+expected+")");
            deny(s,route.replace(",1,",",2,")+"'{}'::jsonb)");
            deny(s,"SELECT orders.require_current_return_routing(NULL,NULL,NULL,NULL,NULL)");
            try (var r=s.executeQuery(call+expected+")")) {
                assertTrue(r.next() && r.getBoolean(1),"committed Orders binding");
            }
            for (String wrong:List.of("NULL","'[]'::jsonb","'{}'::jsonb",expected+"-0",
                    expected+"||"+expected,"jsonb_build_array("+expected+"->1,"+expected+"->0)",
                    "jsonb_set("+expected+",'{1,designationVersion}','2')",
                    "jsonb_set("+expected+",'{0,parcelId}',to_jsonb(gen_random_uuid()))",
                    "jsonb_set("+expected+",'{0,designationId}',to_jsonb(gen_random_uuid()))",
                    "jsonb_set("+expected+",'{0,untrusted}','true')"))
                deny(s,call+wrong+")");
            deny(s,call.replace(",1,",",2,")+expected+")");
            deny(s,call.replace(shipment.toString(),UUID.randomUUID().toString())+expected+")");
            deny(s,call.replace("'"+actor+"'","(SELECT requester_id FROM orders.shipment_action_revision WHERE "
                    +"revision_id='"+revision+"')")+expected+")");
            connection.rollback();
            var committedItems=items.replaceFirst("'[0-9a-f-]{36}'","'"+revision+"'");
            assertEquals("23514",assertThrows(SQLException.class,()->s.execute(committedItems)).getSQLState());
            connection.rollback();
            assertEquals("23514",assertThrows(SQLException.class,()->s.execute(
                    "DELETE FROM orders.shipment_action_revision")).getSQLState());
            connection.rollback();
        }
    }

    // Test the Orders selector against the committed V93 facts. This cohort has no Station receipt.
    private static void consumer(DataSource data, Designation original, Revision action, UUID actor, UUID requester) {
        var enabled = new AtomicBoolean(true);
        var orders = new JdbcRequestedReturns(data,"TEST",enabled::get);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(data));
        var routing = new JdbcReturnRoutingReads(data,"TEST",enabled::get);
        var selection = new ReturnRoutingReads.Selection(new Revision(action.id(),2),original.shipmentId(),
                original.items().stream().map(i -> i.release().binding()).toList());
        var planning = new ReturnRoutingReads.Access() {
            private final UUID planner = UUID.randomUUID();
            public UUID plannerId(Object physical,ReturnRoutingReads.Selection reference) {
                requireCurrent(physical,reference);
                return planner;
            }
            public void requireCurrent(Object physical,ReturnRoutingReads.Selection reference) {
                assertSame(TransactionSynchronizationManager.getResource(data),physical);
                assertEquals(selection,reference);
            }
            public void requirePlanning(Object physical,ReturnRoutingReads.Route route,
                                        java.util.List<ReturnRoutingReads.Handback> handbacks) {
                fail("REQUESTED cannot authorize a physical operation");
            }
        };
        var absent=assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(status ->
                routing.withCurrent(planning,selection,view -> fail("decision has not been committed"))));
        assertEquals("RETURN_ROUTE_UNAVAILABLE",absent.getMessage());
        RequestedReturns.Access access = (physical,selected) -> {
            assertSame(TransactionSynchronizationManager.getResource(data),physical);
            return actor;
        };
        var escaped = new AtomicReference<RequestedReturns.View>();
        tx.executeWithoutResult(status -> orders.withRequest(access,action,view -> {
            var locked = view.requireCurrent(TransactionSynchronizationManager.getResource(data));
            assertEquals(original.shipmentId(),locked.shipment());
            assertEquals(original.station().id(),locked.station());
            assertEquals(action,locked.action());
            assertEquals(original.items().stream().map(i -> i.release().binding().parcelId().toString()).sorted().toList(),
                    locked.items().stream().map(i -> i.parcel().toString()).toList());
            assertTrue(locked.items().stream().allMatch(i -> original.request().equals(i.designation())));
            escaped.set(view);
            return true;
        }));
        assertThrows(IllegalStateException.class,() -> escaped.get().requireCurrent(null));
        assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s ->
                orders.withRequest((r,a) -> requester,action,v -> fail("Requester acted as decider"))));
        assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s ->
                orders.withRequest(access,new Revision(action.id(),2),v -> fail("Stale action"))));
        assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s ->
                orders.withRequest(access,action,v -> v.requireCurrent(new Object()))));
        assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s -> {
            orders.withRequest(access,action,v -> v.requireCurrent(TransactionSynchronizationManager.getResource(data)));
            enabled.set(false);
        }));
        assertFalse(enabled.get());
        enabled.set(true);
        var visited = new AtomicBoolean();
        assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s -> {
            var holder = TransactionSynchronizationManager.getResource(data);
            CurrentReturnEvidence.review(holder,action,access,orders,station -> {
                assertEquals(original.station().id(),station);
                return new StationHandbackReads() {
                    @Override public <T> T withCurrent(Access admission,Selection selection,Function<Proof,T> work) {
                        admission.requireCurrent(holder,selection);
                        assertEquals(original.shipmentId(),selection.shipmentId());
                        assertEquals(2,selection.parcels().size());
                        visited.set(true);
                        return work.apply((resource,expected) -> List.of());
                    }
                };
            },rows -> fail("Missing proof must not authorize review"));
        }));
        assertTrue(visited.get());

        // A caller claiming a duty and invented receipt identifiers cannot replace
        // the independently verified T14_CURRENT proof in PostgreSQL.
        var writer = new JdbcReturnApprovals(data,"TEST",enabled::get);
        var duty = new ReturnApprovals.Duty(actor,UUID.randomUUID(),1);
        var claimed = new ReturnApprovals.Access() {
            public ReturnApprovals.Duty requireDuty(Object resource,Revision request) {
                assertSame(TransactionSynchronizationManager.getResource(data),resource);
                assertEquals(action,request);
                return duty;
            }
            public void requireEligible(Object resource,Revision request,List<ReturnRoutingReads.Handback> rows) {
                assertEquals(2,rows.size());
            }
        };
        var command=new ReturnApprovals.Command(action,UUID.randomUUID());
        ReturnApprovals.Receipts receipts=writer;
        ReturnApprovals.ReceiptAccess read=(resource,originalCommand)->{
            assertSame(TransactionSynchronizationManager.getResource(data),resource);
            assertEquals(command,originalCommand);
            return duty;
        };
        assertThrows(IllegalStateException.class,()->receipts.receipt(read,command));
        ReturnApprovals.ReceiptAccess denied=(r,c)->{ throw new SecurityException(); };
        assertThrows(SecurityException.class,()->tx.execute(s->receipts.receipt(denied,command)));
        var checks=new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(SecurityException.class,()->tx.execute(s->receipts.receipt((r,c)->{
            if (checks.incrementAndGet()==4) throw new SecurityException();
            return read.requireReceiptDuty(r,c);
        },command)));
        assertTrue(tx.execute(s->receipts.receipt(read,command)).isEmpty());
        try {
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
                assertTrue(receipts.receipt(read,command).isEmpty());
                enabled.set(false);
            }));
            assertFalse(enabled.get());
        } finally {
            enabled.set(true);
        }
        var invalid=original.items().stream().map(i->new ReturnRoutingReads.Handback(
                i.release().binding(),original.request(),UUID.randomUUID())).toList();
        var rejected=assertThrows(org.springframework.dao.DataAccessException.class,()->tx.executeWithoutResult(s->
                writer.approve(claimed,command,apply->apply.apply(invalid))));
        assertEquals("42501",assertInstanceOf(SQLException.class,rejected.getMostSpecificCause()).getSQLState());
        assertTrue(tx.execute(s->receipts.receipt(read,command)).isEmpty());
        var runtime=new org.springframework.jdbc.core.JdbcTemplate(data);
        assertEquals(1,runtime.queryForObject(
                "SELECT count(*) FROM orders.shipment_action_revision WHERE action_id=?",Integer.class,action.id()));
        assertThrows(org.springframework.transaction.UnexpectedRollbackException.class,()->tx.executeWithoutResult(s->{
            var stale=assertThrows(IllegalStateException.class,()->writer.approve(claimed,command,apply->null));
            assertEquals("RETURN_DECISION_UNAVAILABLE",stale.getMessage());
            assertTrue(s.isRollbackOnly());
        }));
    }

    private static void deny(Statement s,String query) throws SQLException {
        try (var r=s.executeQuery(query)) {
            assertTrue(r.next());
            assertEquals(Boolean.FALSE,r.getObject(1));
        }
    }
}
