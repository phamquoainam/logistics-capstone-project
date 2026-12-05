package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcDeliveryRestrictionReads;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Actual persisted source/locking probe; issued Operations Access is a fixture,
 * not native actor/site/physical acceptance. No business record is seeded here. */
final class DeliveryRestrictionSourcePostgresProbe {
    private static final String KEY="pg_catalog.hashtextextended('orders.delivery_restriction_revision/v1:'||?::text,0)";
    static void verifyAvailability(DataSource source,DeliveryRestrictionReads port,ConfigurableEnvironment environment){
        var jdbc=new JdbcTemplate(source);long before=jdbc.queryForObject("SELECT count(*) FROM orders.delivery_restriction_revision",Long.class);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var escaped=new AtomicReference<DeliveryRestrictionReads.AvailabilityView>();
        var policy=new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1");
        var expected=new DeliveryRestrictionReads.SourceAvailable(DeliveryRestrictionReads.SCHEMA,policy);
        var result=tx.execute(status->{
            Object physical=TransactionSynchronizationManager.getResource(source);assertInstanceOf(ConnectionHolder.class,physical);
            boolean[] live={true};var access=new StationParcelReads.Access(){
                public void requireCurrent(Object resource){assertTrue(live[0],"ISSUED_FIXTURE_VIEW_EXPIRED");assertSame(physical,resource);}
                public void requireHeld(StationParcelReads.Binding binding){fail("EMPTY_PAGE_MUST_NOT_INVENT_BINDING");}
            };
            var value=port.readAvailability(access,view->{escaped.set(view);view.requireCurrent(((ConnectionHolder)physical).getConnection());return view.result();});
            live[0]=false; // Owning private source check must survive public callback expiry.
            return value;
        });
        assertEquals(expected,result);assertThrows(IllegalStateException.class,()->escaped.get().result());
        var access=new StationParcelReads.Access(){
            public void requireCurrent(Object resource){assertSame(TransactionSynchronizationManager.getResource(source),resource);}
            public void requireHeld(StationParcelReads.Binding binding){fail("AVAILABILITY_IS_NOT_A_PARCEL_SNAPSHOT");}
        };
        for(var candidate:List.of(
            new JdbcDeliveryRestrictionReads(source,false,()->Optional.of(policy)),
            new JdbcDeliveryRestrictionReads(source,true,Optional::empty),
            new JdbcDeliveryRestrictionReads(source,true,()->Optional.of(new DeliveryRestrictionReads.Policy(policy.reference(),"2"))))){
            assertInstanceOf(DeliveryRestrictionReads.SourceUnavailable.class,tx.execute(status->candidate.readAvailability(access,DeliveryRestrictionReads.AvailabilityView::result)));
        }
        try{
            assertThrows(IllegalStateException.class,()->tx.execute(status->{
                assertEquals(expected,port.readAvailability(access,DeliveryRestrictionReads.AvailabilityView::result));
                environment.getPropertySources().addFirst(new MapPropertySource("availability-policy-invalidated",Map.of("shipping.pilot.delivery-restrictions-enabled",false)));
                return null;
            }));
        }finally{environment.getPropertySources().remove("availability-policy-invalidated");}
        assertEquals(expected,tx.execute(status->port.readAvailability(access,DeliveryRestrictionReads.AvailabilityView::result)));
        tx.setReadOnly(true);assertThrows(IllegalStateException.class,()->tx.execute(status->port.readAvailability(access,DeliveryRestrictionReads.AvailabilityView::result)));
        assertEquals(before,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_restriction_revision",Long.class));
    }
    private static boolean exclusive(DataSource source,UUID parcel)throws Exception{
        try(var c=source.getConnection();var q=c.prepareStatement("SELECT pg_catalog.pg_try_advisory_xact_lock("+KEY+")")){
            q.setObject(1,parcel);try(var r=q.executeQuery()){assertTrue(r.next());return r.getBoolean(1);}
        }
    }
    static void rejectInvalidWrites(PostgresTestcontainersSupport.Database db,UUID fresh,UUID historical)throws Exception{
        String columns="parcel_id,shipment_id,revision,source_reference,source_kind,booking_operation_key,policy_reference,policy_version,restriction_disposition,hold_disposition,cancellation_disposition,return_disposition,created_at";
        String[] names=columns.split(",");
        // Attempts against already committed genuine resources must never create
        // a historical baseline, even with apparently complete caller metadata.
        for(var changed:List.of(Map.of("shipment_id","'"+historical+"'::uuid"),Map.of("parcel_id","NULL::uuid"),Map.of("revision","0::bigint"),Map.of("source_reference","'00000000-0000-0000-0000-000000000000'::uuid"),Map.of("restriction_disposition","NULL::varchar"),Map.of("hold_disposition","'UNKNOWN'::varchar"),Map.of("return_disposition","'ACTIVE_RETURN'::varchar"),Map.<String,String>of())){
            String expressions=Arrays.stream(names).map(name->changed.getOrDefault(name,name)).collect(java.util.stream.Collectors.joining(","));
            try(var c=db.runtimeConnection();var q=c.prepareStatement("INSERT INTO orders.delivery_restriction_revision("+columns+") SELECT "+expressions+" FROM orders.delivery_restriction_revision WHERE shipment_id=? LIMIT 1")){
                q.setObject(1,fresh);assertEquals("23514",assertThrows(SQLException.class,q::executeUpdate).getSQLState());
            }
        }
        // A genuinely historical Parcel with no source is not initialized by a
        // reader/replay or a direct INSERT that borrows a fresh record's metadata.
        String copy="INSERT INTO orders.delivery_restriction_revision("+columns+") SELECT p.id,p.shipment_id,1,gen_random_uuid(),r.source_kind,r.booking_operation_key,r.policy_reference,r.policy_version,r.restriction_disposition,r.hold_disposition,r.cancellation_disposition,r.return_disposition,clock_timestamp() FROM orders.pilot_parcel p CROSS JOIN LATERAL(SELECT * FROM orders.delivery_restriction_revision LIMIT 1)r WHERE p.shipment_id='"+historical+"' LIMIT 1";
        try(var c=db.runtimeConnection();var q=c.createStatement()){assertEquals("23514",assertThrows(SQLException.class,()->q.execute(copy)).getSQLState());}
        // Immutability remains enforced for the owning migration fixture too;
        // runtime denial is independently verified as SQLSTATE42501 in schema cases.
        for(String mutation:List.of("UPDATE orders.delivery_restriction_revision SET revision=revision WHERE shipment_id='"+fresh+"'","DELETE FROM orders.delivery_restriction_revision WHERE shipment_id='"+fresh+"'"))assertEquals("23514",assertThrows(SQLException.class,()->db.ownerExecute(mutation)).getSQLState());
    }
    private static String reversedLockFixture(DataSource source,UUID first,UUID second,CountDownLatch held)throws Exception{
        try(var c=source.getConnection()){
            c.setAutoCommit(false);c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            try{
                for(UUID parcel:List.of(first,second)){
                    try(var q=c.prepareStatement("SELECT pg_catalog.pg_advisory_xact_lock("+KEY+")")){
                        q.setQueryTimeout(5);q.setObject(1,parcel);q.execute();
                    }
                    if(parcel.equals(first)){held.countDown();assertTrue(held.await(5,TimeUnit.SECONDS));}
                }
                c.commit();return "COMMITTED";
            }catch(SQLException failure){c.rollback();return failure.getSQLState();}
            finally{c.rollback();}
        }
    }
    static void verify(DataSource source,DeliveryRestrictionReads port,List<UUID> fresh,UUID historical,ConfigurableEnvironment environment)throws Exception{
        var jdbc=new JdbcTemplate(source);var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        for(UUID shipment:fresh){
            var bindings=jdbc.query("SELECT id,shipment_id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",(r,n)->new StationParcelReads.Binding(r.getObject(1,UUID.class),r.getObject(2,UUID.class)),shipment);
            assertEquals(2,bindings.size());
            for(var binding:bindings){
                var escaped=new AtomicReference<DeliveryRestrictionReads.View>();
                var result=tx.execute(status->{
                    Object physical=TransactionSynchronizationManager.getResource(source);assertInstanceOf(ConnectionHolder.class,physical);
                    boolean[] live={true};var access=new StationParcelReads.Access(){
                        public void requireCurrent(Object resource){assertTrue(live[0],"ISSUED_FIXTURE_VIEW_EXPIRED");assertSame(physical,resource);}
                        public void requireHeld(StationParcelReads.Binding actual){assertTrue(live[0]);assertEquals(binding,actual);}
                    };
                    var value=port.read(access,binding,v->{escaped.set(v);v.requireCurrent(((ConnectionHolder)physical).getConnection());return v.result();});
                    // The provider's private beforeCommit recheck must not reuse
                    // the caller's expired public callback or weaken its lifetime.
                    live[0]=false;
                    try{assertFalse(CompletableFuture.supplyAsync(()->{try{return exclusive(source,binding.parcelId());}catch(Exception e){throw new CompletionException(e);}}).get(5,TimeUnit.SECONDS));}
                    catch(Exception failure){throw new AssertionError(failure);}return value;
                });
                var available=assertInstanceOf(DeliveryRestrictionReads.Available.class,result);var snapshot=available.snapshot();assertEquals(binding,snapshot.binding());assertEquals(1,snapshot.revision());
                for(var check:List.of(snapshot.restriction(),snapshot.hold(),snapshot.cancellation(),snapshot.returnDisposition()))assertEquals(DeliveryRestrictionReads.Disposition.CLEAR,check.disposition());
                assertThrows(IllegalStateException.class,()->escaped.get().result());assertTrue(exclusive(source,binding.parcelId()));
            }
        }
        var legacy=jdbc.query("SELECT id,shipment_id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id LIMIT 1",(r,n)->new StationParcelReads.Binding(r.getObject(1,UUID.class),r.getObject(2,UUID.class)),historical).getFirst();
        var allowed=new StationParcelReads.Access(){
            public void requireCurrent(Object resource){assertSame(TransactionSynchronizationManager.getResource(source),resource);}
            public void requireHeld(StationParcelReads.Binding binding){assertEquals(legacy,binding);}
        };
        assertEquals(new DeliveryRestrictionReads.Unavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_INCOMPLETE),tx.execute(status->port.read(allowed,legacy,DeliveryRestrictionReads.View::result)));
        var current=jdbc.query("SELECT id,shipment_id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id LIMIT 1",(r,n)->new StationParcelReads.Binding(r.getObject(1,UUID.class),r.getObject(2,UUID.class)),fresh.getFirst()).getFirst();
        var currentAccess=new StationParcelReads.Access(){public void requireCurrent(Object r){assertSame(TransactionSynchronizationManager.getResource(source),r);}public void requireHeld(StationParcelReads.Binding b){assertEquals(current,b);}};
        try{
            assertThrows(IllegalStateException.class,()->tx.execute(status->{assertInstanceOf(DeliveryRestrictionReads.Available.class,port.read(currentAccess,current,DeliveryRestrictionReads.View::result));environment.getPropertySources().addFirst(new MapPropertySource("restriction-policy-invalidated",Map.of("shipping.pilot.delivery-restrictions-enabled",false)));return null;}));
        }finally{environment.getPropertySources().remove("restriction-policy-invalidated");}
        // Actual conflicting transaction + bounded JDBC query cancellation;
        // rollback releases resources, and subsequent source reads still work.
        try(var blocker=source.getConnection()){
            blocker.setAutoCommit(false);try(var q=blocker.prepareStatement("SELECT pg_catalog.pg_advisory_xact_lock("+KEY+")")){q.setObject(1,current.parcelId());q.execute();}
            var bounded=new JdbcDeliveryRestrictionReads(source,true,()->Optional.of(new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1")),1);
            long before=System.nanoTime();assertThrows(DataAccessException.class,()->tx.execute(status->bounded.read(currentAccess,current,DeliveryRestrictionReads.View::result)));
            assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-before)<5);blocker.rollback();
        }
        assertInstanceOf(DeliveryRestrictionReads.Available.class,tx.execute(status->port.read(currentAccess,current,DeliveryRestrictionReads.View::result)));
        // Deliberately reverse canonical ordering in this isolated lock-only
        // fixture to exercise actual PG deadlock abort/recovery. No source or
        // business data is changed; production callers must use canonical order.
        var pair=jdbc.query("SELECT id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",(r,n)->r.getObject(1,UUID.class),fresh.getFirst());
        var held=new CountDownLatch(2);
        try(var workers=Executors.newFixedThreadPool(2)){
            var left=workers.submit(()->reversedLockFixture(source,pair.get(0),pair.get(1),held));
            var right=workers.submit(()->reversedLockFixture(source,pair.get(1),pair.get(0),held));
            assertEquals(Set.of("COMMITTED","40P01"),Set.of(left.get(10,TimeUnit.SECONDS),right.get(10,TimeUnit.SECONDS)));
        }
        assertInstanceOf(DeliveryRestrictionReads.Available.class,tx.execute(status->port.read(currentAccess,current,DeliveryRestrictionReads.View::result)));
    }
}
