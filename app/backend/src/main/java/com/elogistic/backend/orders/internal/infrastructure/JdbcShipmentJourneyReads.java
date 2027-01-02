package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.ShipmentJourneyReads;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@org.springframework.stereotype.Component
@org.springframework.context.annotation.Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="shipping.pilot.environment",havingValue="TEST")
public final class JdbcShipmentJourneyReads implements ShipmentJourneyReads {
    private final DataSource source;
    private final NamedParameterJdbcTemplate db;

    public JdbcShipmentJourneyReads(DataSource source) {
        this.source=source;
        db=new NamedParameterJdbcTemplate(source);
    }

    private void current(Access access) {
        var resource=TransactionSynchronizationManager.getResource(source);
        if (resource==null || !TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException();
        access.requireCurrent(resource);
    }

    public List<Shipment> page(Access access, String origin, UUID pickupSite, List<UUID> received,
                               UUID exact, UUID parcel, UUID after) {
        current(access);
        var args=new HashMap<String,Object>();
        var scope=new ArrayList<String>();
        if (origin!=null && pickupSite!=null) {
            scope.add("s.quote_snapshot#>>'{route,dropOffCode}'=:origin");
            args.put("origin",origin);
            scope.add("EXISTS (SELECT FROM orders.pickup_request_revision x WHERE x.shipment_id=s.id AND x.station_id=:site AND x.revision=1)");
            args.put("site",pickupSite);
        }
        if (!received.isEmpty()) {
            scope.add("s.id=ANY(CAST(:received AS uuid[]))");
            args.put("received",received.toArray(UUID[]::new));
        }
        if (scope.isEmpty()) return List.of();
        var sql="""
            SELECT s.id,s.code,s.created_at,array_agg(p.id ORDER BY p.parcel_number) AS parcels,
                   s.quote_snapshot#>>'{route,dropOffCode}',s.quote_snapshot->>'tariffVersion',
                   array_agg(p.weight_grams ORDER BY p.parcel_number),array_agg(p.length_mm ORDER BY p.parcel_number),
                   array_agg(p.width_mm ORDER BY p.parcel_number),array_agg(p.height_mm ORDER BY p.parcel_number)
              FROM orders.pilot_shipment s JOIN orders.pilot_parcel p ON p.shipment_id=s.id
             WHERE s.booking_state='CONFIRMED' AND (
            """ + String.join(" OR ",scope)+")";
        if (exact!=null) {sql+=" AND s.id=:exact";args.put("exact",exact);}
        if (parcel!=null) {
            sql+=" AND EXISTS (SELECT FROM orders.pilot_parcel f WHERE f.id=:parcel AND f.shipment_id=s.id)";
            args.put("parcel",parcel);
        }
        if (after!=null) {sql+=" AND s.id>:after";args.put("after",after);}
        var rows=db.query(sql+" GROUP BY s.id ORDER BY s.id LIMIT 100",args,(r,n) -> {
            var ids=List.of((UUID[])r.getArray(4).getArray());
            var weights=(Long[])r.getArray(7).getArray();
            var lengths=(Long[])r.getArray(8).getArray();
            var widths=(Long[])r.getArray(9).getArray();
            var heights=(Long[])r.getArray(10).getArray();
            var dimensions=new HashMap<UUID,Dimensions>();
            for (int i=0;i<ids.size();i++)
                dimensions.put(ids.get(i),new Dimensions(weights[i],lengths[i],widths[i],heights[i]));
            return new Shipment(r.getObject(1,UUID.class),r.getString(2),r.getTimestamp(3).toInstant(),
                    ids,r.getString(5),r.getString(6),Map.copyOf(dimensions));
        });
        current(access);
        return rows;
    }

    public List<Attempt> attempts(Access access,UUID shipment) {
        current(access);
        var rows=db.query("""
                SELECT a.parcel_id,a.assignment_id,a.courier_id,a.attempt_number,a.reason,a.failed_at,
                       (to_jsonb(a)->>'proposed_at')::timestamptz,d.kind,
                       NOT jsonb_exists(b.quote_snapshot,'codSelection')
                  FROM orders.failed_delivery_attempt a
                  JOIN orders.pilot_shipment b ON b.id=a.shipment_id AND b.booking_state='CONFIRMED'
                  JOIN orders.failed_delivery_source s ON s.id=a.source_id AND s.environment='TEST'
                  LEFT JOIN orders.failed_delivery_disposition d ON d.attempt_id=a.id
                 WHERE a.shipment_id=:id ORDER BY a.parcel_id,a.attempt_number
                """,Map.of("id",shipment),(r,n)->new Attempt(r.getObject(1,UUID.class),r.getObject(2,UUID.class),
                r.getObject(3,UUID.class),r.getInt(4),r.getString(5),r.getTimestamp(6).toInstant(),
                r.getTimestamp(7)==null?null:r.getTimestamp(7).toInstant(),r.getString(8),r.getBoolean(9)));
        current(access);
        return rows;
    }

    public UUID pickupRequest(Access access,UUID shipment,UUID site) {
        current(access);
        var rows=db.queryForList("""
                SELECT request_id FROM orders.pickup_request_revision
                 WHERE shipment_id=:id AND station_id=:site AND revision=1
                """,Map.of("id",shipment,"site",site),UUID.class);
        current(access);
        return rows.isEmpty()?null:rows.getFirst();
    }

    public History history(Access access,List<UUID> shipments) {
        current(access);
        if (shipments.isEmpty() || shipments.size()>100) throw new IllegalArgumentException();
        var args=Map.of("ids",shipments);
        var events=db.query("""
                SELECT shipment_id,parcel_id,'ACCEPTED',occurred_at FROM orders.pilot_parcel_event
                    WHERE shipment_id IN (:ids) AND event_type='CARRIER_ACCEPTED_AT_STATION'
                UNION ALL SELECT shipment_id,parcel_id,'DELIVERY_FAILED',failed_at FROM orders.failed_delivery_attempt
                    WHERE shipment_id IN (:ids)
                UNION ALL SELECT shipment_id,parcel_id,'DELIVERED',occurred_at FROM orders.terminal_delivery_revision
                    WHERE shipment_id IN (:ids) AND observation='DELIVERED'
                UNION ALL SELECT i.shipment_id,i.parcel_id,
                       CASE a.kind WHEN 'RETURN' THEN 'RETURN_APPROVED' ELSE 'CANCELLED' END,a.recorded_at
                    FROM orders.shipment_action_revision a JOIN orders.shipment_action_item i
                      ON i.revision_id=a.revision_id AND i.shipment_id=a.shipment_id
                    WHERE a.shipment_id IN (:ids) AND ((a.kind='CANCEL' AND a.decision='CANCELLED')
                       OR (a.kind='RETURN' AND a.decision='APPROVED'))
                """,args,(r,n)->new Event(r.getObject(1,UUID.class),r.getObject(2,UUID.class),
                            r.getString(3),r.getTimestamp(4).toInstant()));
        var held=db.queryForList("""
                SELECT parcel_id FROM (SELECT DISTINCT ON(parcel_id) parcel_id,hold_disposition
                    FROM orders.delivery_restriction_revision WHERE shipment_id IN (:ids)
                    ORDER BY parcel_id,revision DESC) r WHERE hold_disposition='ACTIVE_HOLD'
                """,args,UUID.class);
        current(access);
        return new History(events,held);
    }
}
