package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.ShipmentMovementReads;
import com.elogistic.backend.orders.api.ShipmentJourneyReads.Access;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@org.springframework.stereotype.Component
@org.springframework.context.annotation.Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="shipping.pilot.environment",havingValue="TEST")
public final class JdbcShipmentMovementReads implements ShipmentMovementReads {
    private final DataSource source;
    private final JdbcTemplate db;

    public JdbcShipmentMovementReads(DataSource source) {
        this.source=source;
        db=new JdbcTemplate(source);
    }

    private void current(Access access) {
        var resource=TransactionSynchronizationManager.getResource(source);
        if(resource==null || !TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException();
        access.requireCurrent(resource);
    }

    public boolean available(Access access) {
        current(access);
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT has_function_privilege(to_regprocedure('dispatch.shipment_movements(uuid[])'),'EXECUTE')
                """,Boolean.class));
    }

    public List<UUID> received(Access access, UUID site, String code) {
        current(access);
        // A current holding or a committed assignment at this site, never just the intended destination.
        var ids=db.queryForList("""
                SELECT shipment_id FROM dispatch.pilot_custody
                 WHERE current_holder_kind='SITE' AND current_site_code=? AND custody_version>1
                UNION SELECT i.shipment_id FROM dispatch.delivery_assignment h
                 JOIN dispatch.delivery_assignment_item i ON i.assignment_id=h.id AND i.assignment_version=h.version
                 WHERE h.site_id=? AND h.environment='TEST'
                """,UUID.class,code,site);
        current(access);
        return ids;
    }

    public List<Delivery> deliveries(Access access,UUID site,UUID shipment) {
        current(access);
        var result=db.query("""
                SELECT h.id,h.courier_id,i.parcel_id,i.shipment_id,h.created_at,h.state='REVOKED',
                       c.current_holder_kind='COURIER' AND c.current_courier_id=h.courier_id
                  FROM dispatch.delivery_assignment h
                  JOIN dispatch.delivery_assignment_item i ON i.assignment_id=h.id AND i.assignment_version=h.version
                  JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id
                 WHERE h.site_id=? AND h.environment='TEST' AND (?::uuid IS NULL OR i.shipment_id=?)
                   AND NOT EXISTS (SELECT FROM dispatch.delivery_assignment v WHERE v.id=h.id AND v.version>h.version)
                 ORDER BY h.created_at DESC,h.id,i.parcel_id
                """,(r,n)->new Delivery(r.getObject(1,UUID.class),r.getObject(2,UUID.class),
                r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getTimestamp(5).toInstant(),
                r.getBoolean(6),r.getBoolean(7)),site,shipment,shipment);
        current(access);
        return result;
    }

    public List<Movement> movements(Access access, List<UUID> shipments) {
        current(access);
        if (shipments.isEmpty() || shipments.size()>100) throw new IllegalArgumentException();
        var result=db.query("""
                SELECT shipment_id,parcel_id,movement_kind,occurred_at,site_id,site_code,manifest_id,courier_id
                  FROM dispatch.shipment_movements(?::uuid[])
                UNION ALL SELECT l.shipment_id,l.parcel_id,'REATTEMPT',a.created_at,a.site_id,s.code,NULL,a.courier_id
                  FROM dispatch.delivery_reattempt_link l
                  JOIN dispatch.delivery_assignment a ON a.id=l.assignment_id AND a.version=l.assignment_version
                  JOIN dispatch.carrier_site s ON s.id=a.site_id
                 WHERE l.shipment_id=ANY(?::uuid[]) AND a.environment='TEST'
                """,(r,n)->new Movement(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),
                        r.getTimestamp(4).toInstant(),r.getObject(5,UUID.class),r.getString(6),
                        r.getObject(7,UUID.class),r.getObject(8,UUID.class)),
                shipments.toArray(UUID[]::new),shipments.toArray(UUID[]::new));
        current(access);
        return result;
    }
}
