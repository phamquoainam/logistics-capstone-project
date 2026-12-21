package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;

/** Approved three-table SELECT only. Exact immutable DB metadata issues a bounded
 * file capability; this class never lists/deletes files or mutates domain facts. */
public final class JdbcCourierPodExpiryReads implements CourierPodExpiryReads {
    private static final String ROWS="""
        SELECT r.id AS reservation_id,r.server_object_id,r.declared_mime AS mime,
          r.declared_bytes AS bytes,r.declared_sha256 AS sha256,r.expires_at AS not_before,FALSE AS accepted
        FROM orders.delivery_pod_reservation r
        WHERE r.environment=? AND NOT EXISTS(SELECT 1 FROM orders.delivery_pod_evidence e WHERE e.reservation_id=r.id)
        UNION ALL
        SELECT e.reservation_id,e.server_object_id,e.actual_mime AS mime,e.actual_bytes AS bytes,
          e.actual_sha256 AS sha256,e.retain_until AS not_before,TRUE AS accepted
        FROM orders.delivery_pod_evidence e JOIN orders.delivery_pod_reservation r
          ON r.id=e.reservation_id AND r.id=e.id AND r.server_object_id=e.server_object_id
          AND r.parcel_id=e.parcel_id AND r.shipment_id=e.shipment_id
          AND r.actor_id=e.actor_id AND r.environment=e.environment
          AND r.declared_mime=e.actual_mime AND r.declared_bytes=e.actual_bytes AND r.declared_sha256=e.actual_sha256
        WHERE e.environment=?
        """;
    private final DataSource source;private final JdbcTemplate jdbc;private final String environment;
    private final BooleanSupplier ready;private final Clock clock;
    private record Row(UUID reservation,UUID object,CourierDeliveryCompletions.Content content,Instant deadline,boolean accepted){}
    public JdbcCourierPodExpiryReads(DataSource source,String environment,BooleanSupplier ready,Clock clock){
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        this.environment=Objects.requireNonNull(environment);this.ready=Objects.requireNonNull(ready);this.clock=Objects.requireNonNull(clock);
    }
    private static Unavailable unavailable(){return new Unavailable();}
    private void admitted(){
        if(!ready.getAsBoolean()||!Set.of("LOCAL","TEST").contains(environment)
            ||TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.hasResource(source))throw unavailable();
    }
    private void policy(){
        var rows=jdbc.query("SELECT reference FROM orders.terminal_delivery_source WHERE environment=? AND revision=1 AND schema_version='TERMINAL_DELIVERY_SOURCE_1' AND policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND policy_version='1'",(r,n)->r.getObject(1,UUID.class),environment);
        if(rows.size()!=1||rows.getFirst()==null)throw unavailable();
    }
    private <T>T read(Supplier<T> work){
        admitted();var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);tx.setReadOnly(true);
        try{return tx.execute(s->{policy();T result=work.get();if(!ready.getAsBoolean())throw unavailable();return result;});}
        catch(DataAccessException invalid){throw unavailable();}
    }
    private static Row row(java.sql.ResultSet r,int index)throws java.sql.SQLException{
        UUID reservation=r.getObject("reservation_id",UUID.class),object=r.getObject("server_object_id",UUID.class);
        if(reservation==null||object==null||reservation.equals(new UUID(0,0))||object.equals(new UUID(0,0)))throw unavailable();
        return new Row(reservation,object,new CourierDeliveryCompletions.Content(r.getString("mime"),r.getLong("bytes"),r.getString("sha256")),r.getTimestamp("not_before").toInstant(),r.getBoolean("accepted"));
    }
    @Override public Page due(Cursor after,int limit){
        if(limit<1||limit>50)throw new IllegalArgumentException("POD_EXPIRY_LIMIT_INVALID");
        var rows=read(()->jdbc.query("WITH candidates AS ("+ROWS+") SELECT * FROM candidates WHERE not_before<=CURRENT_TIMESTAMP AND (?::timestamptz IS NULL OR (not_before,server_object_id)>(?::timestamptz,?::uuid)) ORDER BY not_before,server_object_id LIMIT ?",JdbcCourierPodExpiryReads::row,
            environment,environment,after==null?null:Timestamp.from(after.notBefore()),after==null?null:Timestamp.from(after.notBefore()),after==null?null:after.serverObjectId(),limit+1));
        if(new HashSet<>(rows.stream().map(Row::object).toList()).size()!=rows.size())throw unavailable();
        boolean more=rows.size()>limit;List<Row> selected=rows.subList(0,Math.min(limit,rows.size()));
        var leases=selected.stream().map(r->(DueObject)new Lease(r)).toList();
        Cursor next=more?new Cursor(selected.getLast().deadline(),selected.getLast().object()):null;
        return new Page(leases,next);
    }
    private final class Lease implements DueObject {
        private final Row original;private final Thread thread=Thread.currentThread();
        private final Instant expires=clock.instant().plusSeconds(30);private final long started=System.nanoTime();
        Lease(Row row){original=row;}
        public void requireCurrent(){
            if(Thread.currentThread()!=thread||!clock.instant().isBefore(expires)||System.nanoTime()-started>=30_000_000_000L)throw unavailable();
            var current=read(()->jdbc.query("WITH candidates AS ("+ROWS+") SELECT * FROM candidates WHERE reservation_id=? AND server_object_id=? AND not_before<=CURRENT_TIMESTAMP",JdbcCourierPodExpiryReads::row,environment,environment,original.reservation(),original.object()));
            if(current.size()!=1||!original.equals(current.getFirst()))throw unavailable();
        }
        public UUID serverObjectId(){requireCurrent();return original.object();}
        public CourierDeliveryCompletions.Content content(){requireCurrent();return original.content();}
        public Instant notBefore(){requireCurrent();return original.deadline();}
        @Override public String toString(){return "DuePodObject[redacted]";}
    }
}
