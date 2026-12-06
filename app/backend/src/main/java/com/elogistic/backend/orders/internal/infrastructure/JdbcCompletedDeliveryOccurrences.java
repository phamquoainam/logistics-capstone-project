package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Internal immutable source, not Customer authorization or a completion writer.
 * Intentionally unregistered until genuine owning storage/policy/writer readiness.
 * The readiness supplier must attest owning source policy, not merely a UI flag.
 * No transaction, source row, event, checkpoint or recipient is created here. */
public final class JdbcCompletedDeliveryOccurrences implements CompletedDeliveryOccurrences {
    private final DataSource source;private final JdbcTemplate jdbc;
    private final String environment;private final BooleanSupplier ready;
    public JdbcCompletedDeliveryOccurrences(DataSource source,String environment,BooleanSupplier ready){
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        this.environment=environment;this.ready=Objects.requireNonNull(ready);
    }
    private record Physical(ConnectionHolder holder,Connection connection,Thread thread){}
    private Physical physical(){
        if(!ready.getAsBoolean()||!Set.of("LOCAL","TEST").contains(Objects.toString(environment,""))
            ||!TransactionSynchronizationManager.isActualTransactionActive()
            ||!(TransactionSynchronizationManager.getResource(source)instanceof ConnectionHolder holder))throw new Unavailable();
        try{Connection c=holder.getConnection();if(c.getAutoCommit()||c.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw new Unavailable();
            return new Physical(holder,c,Thread.currentThread());
        }catch(SQLException failure){throw new Unavailable();}
    }
    private void same(Physical original){var now=physical();if(now.holder()!=original.holder()||now.connection()!=original.connection()||now.thread()!=original.thread())throw new Unavailable();}
    private void available(){
        // Probes are mandatory even for a zero-row page/event lookup. Missing V71
        // extension, storage, source catalog or SELECT privilege is unavailable.
        jdbc.query("SELECT id,event_id,source_position,source_schema,actor_id,assignment_id,assignment_version,release_movement_id,parcel_id,shipment_id,accepted_pod_id,result_version,outcome,occurred_at,environment FROM orders.delivery_attempt WHERE FALSE",(r,n)->0);
        jdbc.query("SELECT id,reservation_id,server_object_id,actor_id,environment,assignment_id,assignment_version,parcel_id,shipment_id,actual_mime,actual_bytes,actual_sha256,screening_status,screened_at,accepted_at,retain_until FROM orders.delivery_pod_evidence WHERE FALSE",(r,n)->0);
        jdbc.query("SELECT id,server_object_id,actor_id,environment,assignment_id,assignment_version,parcel_id,shipment_id,declared_mime,declared_bytes,declared_sha256 FROM orders.delivery_pod_reservation WHERE FALSE",(r,n)->0);
        jdbc.query("SELECT parcel_id,shipment_id,revision,source_reference,booking_operation_key,observation,attempt_id,event_id,occurred_at FROM orders.terminal_delivery_revision WHERE FALSE",(r,n)->0);
        var catalogs=jdbc.query("SELECT reference,revision FROM orders.terminal_delivery_source WHERE environment=? AND schema_version='TERMINAL_DELIVERY_SOURCE_1' AND policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND policy_version='1'",
            (r,n)->r.getObject(1,UUID.class)!=null&&!r.getObject(1,UUID.class).equals(new UUID(0,0))&&r.getLong(2)==1,environment);
        if(catalogs.size()!=1||!catalogs.getFirst())throw new Unavailable();
    }
    private static final String BASE="""
        SELECT a.event_id,a.source_position,a.id AS attempt_id,a.parcel_id,a.shipment_id,
          a.assignment_id,a.assignment_version,a.release_movement_id,a.actor_id,a.occurred_at,
          e.actual_mime,e.actual_bytes,e.actual_sha256,e.accepted_at,e.retain_until,
          (a.source_schema='DELIVERY_COMPLETED_1' AND a.outcome='DELIVERED' AND e.screening_status='CLEAN' AND a.result_version=2
           AND e.id IS NOT NULL AND r.id IS NOT NULL AND e.id=r.id AND t.parcel_id IS NOT NULL AND s.reference IS NOT NULL
           AND e.actor_id=a.actor_id AND r.actor_id=a.actor_id AND e.environment=a.environment AND r.environment=a.environment
           AND e.assignment_id=a.assignment_id AND r.assignment_id=a.assignment_id
           AND e.assignment_version=a.assignment_version AND r.assignment_version=a.assignment_version
           AND e.parcel_id=a.parcel_id AND r.parcel_id=a.parcel_id AND e.shipment_id=a.shipment_id AND r.shipment_id=a.shipment_id
           AND e.server_object_id=r.server_object_id AND e.actual_mime=r.declared_mime AND e.actual_bytes=r.declared_bytes
           AND e.actual_sha256=r.declared_sha256 AND e.screened_at<=e.accepted_at AND e.accepted_at<=a.occurred_at
           AND e.retain_until>e.accepted_at AND t.observation='DELIVERED' AND t.revision=a.result_version
           AND t.event_id=a.event_id AND t.occurred_at=a.occurred_at
           AND s.environment=a.environment AND s.schema_version='TERMINAL_DELIVERY_SOURCE_1'
           AND s.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND s.policy_version='1') AS proof_valid
        FROM orders.delivery_attempt a
        LEFT JOIN orders.delivery_pod_evidence e ON e.id=a.accepted_pod_id
        LEFT JOIN orders.delivery_pod_reservation r ON r.id=e.reservation_id
        LEFT JOIN orders.terminal_delivery_revision t ON t.attempt_id=a.id AND t.parcel_id=a.parcel_id AND t.shipment_id=a.shipment_id
        LEFT JOIN orders.terminal_delivery_source s ON s.reference=t.source_reference
        WHERE a.environment=?
        """;
    private Event event(ResultSet r)throws SQLException{
        if(!r.getBoolean("proof_valid")||r.wasNull())throw new Unavailable();
        try{
        new CourierDeliveryCompletions.Content(r.getString("actual_mime"),r.getLong("actual_bytes"),r.getString("actual_sha256"));
        if(!r.getTimestamp("accepted_at").toInstant().plus(java.time.Duration.ofDays(7)).equals(r.getTimestamp("retain_until").toInstant()))throw new Unavailable();
        return new Event(r.getObject("event_id",UUID.class),r.getLong("source_position"),r.getObject("attempt_id",UUID.class),
            new StationParcelReads.Binding(r.getObject("parcel_id",UUID.class),r.getObject("shipment_id",UUID.class)),
            new CourierDeliveryCompletions.Reference(r.getObject("assignment_id",UUID.class),r.getLong("assignment_version")),
            r.getObject("release_movement_id",UUID.class),r.getObject("actor_id",UUID.class),r.getTimestamp("occurred_at").toInstant());
        }catch(RuntimeException invalid){throw new Unavailable();}
    }
    private Page query(String predicate,List<Object> input,long after,int limit){
        Physical captured=physical();
        try{
            available();var args=new ArrayList<Object>();args.add(environment);args.addAll(input);args.add(limit);
            var rows=jdbc.query(BASE+predicate+" ORDER BY a.source_position LIMIT ?",(r,n)->event(r),args.toArray());
            long previous=after;var seen=new HashSet<UUID>();
            for(var e:rows){if(e.position()<=previous||!seen.add(e.id()))throw new Unavailable();previous=e.position();}
            same(captured);return new Page(rows,previous);
        }catch(DataAccessException|IllegalArgumentException failure){throw new Unavailable();}
    }
    private static void page(long after,int limit){if(after<0||after>9_007_199_254_740_991L||limit<1||limit>50)throw new IllegalArgumentException("DELIVERY_SOURCE_QUERY_INVALID");}
    private static void id(UUID value){if(value==null||value.equals(new UUID(0,0)))throw new IllegalArgumentException("DELIVERY_SOURCE_QUERY_INVALID");}
    @Override public Page read(long after,int limit){page(after,limit);return query(" AND a.source_position>?",List.of(after),after,limit);}
    @Override public Page forShipment(UUID shipment,long after,int limit){id(shipment);page(after,limit);return query(" AND a.shipment_id=? AND a.source_position>?",List.of(shipment,after),after,limit);}
    @Override public Optional<Event> find(UUID event){id(event);return query(" AND a.event_id=?",List.of(event),0,1).items().stream().findFirst();}
}
