package com.elogistic.backend.identity.internal.infrastructure;
import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads;
import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable;
import com.elogistic.backend.finance.api.CodReconciliationPreview;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.Pending;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import javax.sql.DataSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

final class PendingBookingCheck {
    private static final class ObservedSource extends org.springframework.jdbc.datasource.DelegatingDataSource {
        int reads, reviews;
        ObservedSource(DataSource real) { super(real); }
        @Override public java.sql.Connection getConnection() throws java.sql.SQLException {
            var physical = super.getConnection();
            return (java.sql.Connection) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(),new Class<?>[]{java.sql.Connection.class},(proxy,method,args)->{
                    try {
                        var result=method.invoke(physical,args);
                        if(method.getName().equals("prepareStatement") && args[0] instanceof String sql
                              && ((sql.contains("orders.cod_delivery_attempt g") && sql.contains("AS booked_count")) || (sql.contains("FROM finance.cod_control_revision") && sql.contains("dense_rank() OVER")))){
                            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                            var holder=(org.springframework.jdbc.datasource.ConnectionHolder)
                                TransactionSynchronizationManager.getResource(this);
                            assertSame(proxy,holder.getConnection());
                            var statement=(java.sql.PreparedStatement)result;
                            return java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                                new Class<?>[]{java.sql.PreparedStatement.class},(p,m,a)->{
                                    try {
                                        var out=m.invoke(statement,a);
                                        if(m.getName().equals("executeQuery")) { if(sql.contains("FROM finance.cod_control_revision")) reviews++; else reads++; }
                                        return out;
                                    } catch(java.lang.reflect.InvocationTargetException ex){throw ex.getCause();}
                                });
                        }
                        return result;
                    } catch(java.lang.reflect.InvocationTargetException ex){throw ex.getCause();}
                });
        }
    }
    static void verify(DataSource real, UUID shipment, UUID obligation) {
        var db=new ObservedSource(real);
        var jdbc = new JdbcTemplate(db);
        var tx = new TransactionTemplate(new JdbcTransactionManager(db));
        tx.setIsolationLevel(TransactionTemplate.ISOLATION_READ_COMMITTED);
        String flag = "shipping.pilot.delivery-completed-source-enabled";
        var props = new HashMap<String,Object>(Map.of(
            flag,"true","shipping.pilot.environment","TEST","customer.rollout","SANDBOX",
            "shipping.pilot.courier-pod-evidence-policy-reference","M4-COURIER-POD-LOCAL-20261206",
            "shipping.pilot.courier-pod-evidence-policy-version","1",
            "identity.finance-charges.environment","TEST","identity.finance-charges.enabled","true",
            "finance.reconciliation.preview.enabled","true"));
        try(var ctx = new AnnotationConfigApplicationContext()){
            ctx.getBeanFactory().registerSingleton("dataSource",db);
            ctx.getEnvironment().setActiveProfiles("customer","postgres","identity");
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("scopedTest",props));
            ctx.register(com.elogistic.backend.orders.internal.ReconciliationOrdersTestConfiguration.class,
                com.elogistic.backend.workflow.internal.ReconciliationBridgeTestConfiguration.class,
                com.elogistic.backend.finance.internal.infrastructure.ReconciliationPreviewTestConfiguration.class);
            ctx.refresh();
            for(var type : List.of(CodReconciliationDeliveryReads.class, CodReconciliationDeliveryReads.PendingReads.class,
                    ReconciliationDeliveryEvidence.class, ReconciliationDeliveryEvidence.PendingReads.class, CodReconciliationPreview.class))
                assertEquals(1,ctx.getBeanNamesForType(type).length);
            var reads=ctx.getBean(ReconciliationDeliveryEvidence.PendingReads.class);
            java.util.function.Supplier<Pending> current=()->jdbc.queryForObject("""
                SELECT organization_id,quote_id,booking_operation_key FROM finance.cod_obligation o
                WHERE o.id=? AND o.shipment_id=? AND o.revision=1 AND o.environment='TEST'
                AND o.currency='VND' AND o.policy_version='BUSINESS_COD_CASH_V1' AND o.amount_vnd=345678
                AND NOT EXISTS (SELECT 1 FROM finance.cod_collection c WHERE c.obligation_id=o.id)
                """,(r,n)->new Pending(r.getObject(1,UUID.class),shipment,obligation,
                       r.getObject(2,UUID.class),r.getObject(3,UUID.class)),obligation,shipment);
            var expected=current.get();
            var parcels=jdbc.queryForList("SELECT id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",UUID.class,shipment);
            assertEquals(2,new HashSet<>(parcels).size());
            assertThrows(Unavailable.class,()->reads.requirePending(resource->expected));
            int[] calls={0};
            tx.executeWithoutResult(status->{
                var result=reads.requirePending(resource->{
                    assertSame(TransactionSynchronizationManager.getResource(db),resource);
                    assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                    calls[0]++;
                    return current.get();
                });
                assertEquals(parcels,result);
            });
            assertEquals(2,calls[0]);
            for(var bad : List.of(new Pending(UUID.randomUUID(),shipment,obligation,expected.quote(),expected.bookingKey()),
                  new Pending(expected.organization(),shipment,obligation,UUID.randomUUID(),expected.bookingKey()),
                  new Pending(expected.organization(),shipment,obligation,expected.quote(),UUID.randomUUID())))
                assertThrows(Unavailable.class,()->tx.executeWithoutResult(status->reads.requirePending(resource->bad)));
            boolean[] reached={false};
            try{
                assertThrows(Unavailable.class,()->tx.executeWithoutResult(status->{
                    assertEquals(parcels,reads.requirePending(resource->current.get()));
                    props.put(flag,"false");
                    reached[0]=true;
                }));
                assertTrue(reached[0]);
            }finally{props.put(flag,"true");}
            tx.executeWithoutResult(status->assertEquals(parcels,reads.requirePending(resource->current.get())));
            assertEquals(expected,current.get());
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.cod_delivery_attempt WHERE shipment_id=?",Integer.class,shipment));
            var freight=jdbc.queryForObject("""
                 SELECT f.amount_vnd FROM finance.pilot_shipping_obligation f
                 JOIN orders.pilot_shipment s ON s.id=f.shipment_id AND s.quote_id=f.quote_id
                 JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.consumed_by=s.id
                 WHERE s.id=? AND s.organization_id=? AND q.organization_id=s.organization_id
                   AND f.currency='VND' AND f.state='UNPAID' AND f.amount_vnd=s.total_vnd
                   AND f.amount_vnd=q.total_vnd AND f.quote_id=?
                 """,Long.class,shipment,expected.organization(),expected.quote());
            assertTrue(freight>0);
            // Never persist or call a writer. Unknown receipt, attempt and POD references must be denied.
            var collected=ctx.getBean(ReconciliationDeliveryEvidence.class);
            var absent=new ReconciliationDeliveryEvidence.Receipt(expected.organization(),shipment,obligation,
                UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),java.time.Instant.now(),
                parcels.stream().map(id->new ReconciliationDeliveryEvidence.Item(id,UUID.randomUUID(),UUID.randomUUID())).toList());
            assertThrows(Unavailable.class,()->collected.verify(resource->absent));
            assertEquals(0,db.reads);
            int[] issued={0};
            tx.executeWithoutResult(status->{
                assertThrows(Unavailable.class,()->collected.verify(resource->{
                    assertSame(TransactionSynchronizationManager.getResource(db),resource);
                    issued[0]++;
                    return absent;
                }));
                assertEquals(1,issued[0]);
                assertEquals(1,db.reads);
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt WHERE shipment_id=?",Integer.class,shipment));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_evidence WHERE shipment_id=?",Integer.class,shipment));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_collection WHERE obligation_id=?",Integer.class,obligation));
                assertEquals(parcels,reads.requirePending(resource->current.get()));
            });
            assertEquals(1,db.reads);
            assertEquals(expected,current.get());
            assertEquals(freight,jdbc.queryForObject("SELECT amount_vnd FROM finance.pilot_shipping_obligation WHERE shipment_id=? AND state='UNPAID'",Long.class,shipment));
            var day=jdbc.queryForObject("SELECT (created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date FROM finance.cod_obligation WHERE id=?",java.time.LocalDate.class,obligation);
            var preview=ctx.getBean(CodReconciliationPreview.class);
            var org=expected.organization();
            var checks=new int[]{0};
            var fixture=new com.elogistic.backend.finance.api.CodReconciliationAccess(){
                final Assignment read=new Assignment(UUID.randomUUID(),UUID.randomUUID(),1,org,Action.READ);
                public Assignment requireCurrent(Object resource,UUID organization) {
                    assertSame(TransactionSynchronizationManager.getResource(db),resource);
                    assertEquals(org,organization);
                    checks[0]++;
                    return read;
                }
                public void requireDistinct(Object resource,UUID organization,List<UUID> participants){fail("unexpected CLOSE");}
            };
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_control_revision WHERE organization_id=?",Integer.class,org));
            assertEquals(0,db.reviews);
            tx.executeWithoutResult(status->{
                var denied=assertThrows(com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable.class,
                    ()->preview.preview(fixture,org,day));
                assertTrue(Arrays.stream(denied.getStackTrace()).anyMatch(e->e.getClassName().endsWith(".JdbcReconciliationSources") && e.getMethodName().contains("reviews")));
                assertEquals(1,db.reviews);
                assertEquals(2,checks[0]);
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_reconciliation_period WHERE organization_id=?",Integer.class,org));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_simulated_payout_receipt WHERE organization_id=?",Integer.class,org));
                assertEquals(parcels,reads.requirePending(resource->current.get()));
            });
            System.out.println("ISOLATED_UNAVAILABLE_OK freightVnd="+freight);
        }
    }
}
