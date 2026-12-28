package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.AdminShipmentFacts;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component @Profile("identity")
public final class JdbcAdminShipmentFacts implements AdminShipmentFacts {
    private final JdbcTemplate jdbc;
    public JdbcAdminShipmentFacts(DataSource source){jdbc=new JdbcTemplate(source);}
    @Override public List<Row> capture(Access actor,Instant from,Instant until,Instant cutoff,String status){
        actor.requireShipmentFacts();
        if(from==null||until==null||cutoff==null||!until.isAfter(from)||status!=null&&!Set.of("BOOKED","AT_STATION").contains(status))throw new IllegalArgumentException("ADMIN_QUERY_INVALID");
        // Earlier schemas predate cancellation. A present but unreadable revision source
        // must fail the whole read rather than silently counting cancelled shipments.
        boolean hasActions=Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT to_regclass('orders.shipment_action_revision') IS NOT NULL",Boolean.class));
        String cancellation=hasActions ? """
            EXISTS (SELECT 1 FROM orders.shipment_action_revision a
                    WHERE a.shipment_id=s.id AND a.kind='CANCEL'
                      AND a.decision='CANCELLED' AND a.recorded_at<=?)
            """ : "FALSE";
        var args=new ArrayList<Timestamp>();
        args.add(Timestamp.from(cutoff));
        if(hasActions)args.add(Timestamp.from(cutoff));
        args.addAll(List.of(Timestamp.from(from),Timestamp.from(until),Timestamp.from(cutoff)));
        var rows=jdbc.query("""
            SELECT s.id,s.code,s.owner_type,s.created_at,
             EXISTS(SELECT 1 FROM orders.pilot_tracking_event e WHERE e.shipment_id=s.id
                AND e.event_type='CARRIER_ACCEPTED_AT_STATION' AND e.occurred_at<=?) AS accepted, %s AS cancelled,
             (SELECT count(*) FROM orders.pilot_parcel p WHERE p.shipment_id=s.id) AS parcels
            FROM orders.pilot_shipment s WHERE s.booking_state='CONFIRMED'
             AND s.created_at>=? AND s.created_at<? AND s.created_at<=?
            ORDER BY s.created_at DESC,s.id DESC LIMIT 100001
            """.formatted(cancellation),(r,n)->{
                boolean accepted=r.getBoolean("accepted"),cancelled=r.getBoolean("cancelled");
                if(accepted&&cancelled)throw new IllegalStateException("ADMIN_COHORT_UNAVAILABLE");
                return new Row(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getTimestamp(4).toInstant(),
                        cancelled?"CANCELLED":accepted?"AT_STATION":"BOOKED",r.getInt("parcels"));
            },args.toArray());
        if(rows.size()>100000||rows.stream().anyMatch(r->r.parcelCount()<1||r.parcelCount()>5||!Set.of("PERSONAL","BUSINESS").contains(r.ownerKind())))throw new IllegalStateException("ADMIN_COHORT_UNAVAILABLE");
        return rows.stream().filter(r->status==null||r.status().equals(status)).toList();
    }
}
