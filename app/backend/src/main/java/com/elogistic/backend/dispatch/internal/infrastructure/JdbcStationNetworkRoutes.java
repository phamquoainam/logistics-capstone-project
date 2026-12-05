package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationNetworkRoutes;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.elogistic.backend.dispatch.api.StationNetworkRoutes.Code.*;

/** Existing Dispatch registry SELECT privileges only; no new function, ACL or business write. */
public final class JdbcStationNetworkRoutes implements StationNetworkRoutes {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final boolean enabled;
    private final String environment;
    public JdbcStationNetworkRoutes(DataSource source, Clock clock, boolean enabled, String environment) {
        this.source=Objects.requireNonNull(source); jdbc=new JdbcTemplate(source); jdbc.setQueryTimeout(3);
        this.clock=Objects.requireNonNull(clock); this.environment=environment;
        this.enabled=enabled&&Set.of("LOCAL","TEST").contains(environment);
    }
    @Override public Route validate(Access access, Candidate c) {
        if(!enabled)throw failure(ROUTE_UNAVAILABLE);
        if(access==null||c==null)throw failure(VALIDATION_FAILED);
        Object physical=TransactionSynchronizationManager.getResource(source);
        if(!(physical instanceof ConnectionHolder)||!TransactionSynchronizationManager.isActualTransactionActive())throw failure(ROUTE_UNAVAILABLE);
        access.requireCurrent(physical);
        input(c); access.requireHeld(c.parcelId(),c.shipmentId(),c.originSiteId());
        Timestamp at=Timestamp.from(clock.instant());
        var rows=jdbc.query("""
            SELECT o.site_id,o.version,d.site_id,ds.code,d.version,l.link_id,l.version,
              l.dataset_version,l.service_code,o.area_code,d.area_code,l.effective_from,l.effective_to
            FROM dispatch.carrier_site_link l
            JOIN dispatch.carrier_site os ON os.id=l.from_site_id
            JOIN dispatch.carrier_site ds ON ds.id=l.to_site_id
            JOIN dispatch.carrier_site_version o ON o.site_id=os.id
            JOIN dispatch.carrier_site_version d ON d.site_id=ds.id
            WHERE l.link_id=? AND l.version=? AND l.from_site_id=? AND l.to_site_id=?
              AND l.dataset_version=? AND l.service_code=? AND l.area_code=? AND l.drop_off_code=?
              AND os.type='STATION' AND os.code=? AND o.area_code=? AND d.area_code=?
              AND o.environment=? AND d.environment=? AND o.state='ACTIVE' AND d.state='ACTIVE'
              AND o.provenance='SIMULATION' AND d.provenance='SIMULATION'
              AND 'SITE_READ'=ANY(o.capabilities) AND 'SITE_READ'=ANY(d.capabilities)
              AND l.effective_from<=? AND (l.effective_to IS NULL OR l.effective_to>?)
              AND o.effective_from<=? AND (o.effective_to IS NULL OR o.effective_to>?)
              AND d.effective_from<=? AND (d.effective_to IS NULL OR d.effective_to>?)
              AND l.version=(SELECT max(x.version) FROM dispatch.carrier_site_link x WHERE x.link_id=l.link_id AND x.effective_from<=?)
              AND o.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=o.site_id AND x.effective_from<=?)
              AND d.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=d.site_id AND x.effective_from<=?)
            """,
            (r,n)->new Route(r.getObject(1,UUID.class),r.getLong(2),r.getObject(3,UUID.class),r.getString(4),r.getLong(5),
                r.getObject(6,UUID.class),r.getLong(7),r.getString(8),r.getString(9),r.getString(10),r.getString(11),
                r.getTimestamp(12).toInstant(),r.getTimestamp(13)==null?null:r.getTimestamp(13).toInstant()),
            c.linkId(),c.linkVersion(),c.originSiteId(),c.destinationSiteId(),c.datasetVersion(),c.serviceCode(),
            c.originAreaCode(),c.dropOffCode(),c.dropOffCode(),c.originAreaCode(),c.destinationAreaCode(),environment,environment,
            at,at,at,at,at,at,at,at,at);
        access.requireCurrent(physical); access.requireHeld(c.parcelId(),c.shipmentId(),c.originSiteId());
        if(rows.size()!=1)throw failure(ROUTE_STALE);
        return rows.getFirst();
    }
    private static boolean id(UUID value){return value!=null&&!value.equals(new UUID(0,0));}
    @Override public Route next(Access access,BookedLeg c){
        if(!enabled)throw failure(ROUTE_UNAVAILABLE);
        if(access==null||c==null||!id(c.parcelId())||!id(c.shipmentId())||!id(c.currentSiteId())
            ||c.datasetVersion()==null||!c.datasetVersion().matches("[A-Z0-9][A-Z0-9_-]{0,63}")
            ||c.serviceCode()==null||!c.serviceCode().matches("[A-Z][A-Z0-9_]{0,31}")
            ||!code(c.bookedOriginAreaCode())||!code(c.bookedDestinationAreaCode())||!code(c.bookedDropOffCode()))throw failure(VALIDATION_FAILED);
        Object physical=TransactionSynchronizationManager.getResource(source);
        if(!(physical instanceof ConnectionHolder holder)||!TransactionSynchronizationManager.isActualTransactionActive()
            ||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),java.sql.Connection.TRANSACTION_READ_COMMITTED))throw failure(ROUTE_UNAVAILABLE);
        try{if(holder.getConnection().getAutoCommit()||holder.getConnection().getTransactionIsolation()!=java.sql.Connection.TRANSACTION_READ_COMMITTED)throw failure(ROUTE_UNAVAILABLE);}
        catch(java.sql.SQLException unavailable){throw failure(ROUTE_UNAVAILABLE);}
        access.requireCurrent(physical);access.requireHeld(c.parcelId(),c.shipmentId(),c.currentSiteId());Timestamp at=Timestamp.from(clock.instant());
        var rows=jdbc.query("""
            SELECT o.site_id,o.version,d.site_id,ds.code,d.version,l.link_id,l.version,
              l.dataset_version,l.service_code,o.area_code,d.area_code,l.effective_from,l.effective_to
            FROM dispatch.carrier_site_link l JOIN dispatch.carrier_site os ON os.id=l.from_site_id
            JOIN dispatch.carrier_site ds ON ds.id=l.to_site_id
            JOIN dispatch.carrier_site_version o ON o.site_id=os.id JOIN dispatch.carrier_site_version d ON d.site_id=ds.id
            WHERE l.from_site_id=? AND l.dataset_version=? AND l.service_code=? AND l.area_code=? AND l.drop_off_code=?
              AND d.area_code=? AND os.type='HUB' AND ds.type IN('STATION','HUB') AND os.id<>ds.id
              AND o.environment=? AND d.environment=? AND o.state='ACTIVE' AND d.state='ACTIVE'
              AND o.provenance='SIMULATION' AND d.provenance='SIMULATION'
              AND 'SITE_READ'=ANY(o.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(o.capabilities) AND 'SITE_READ'=ANY(d.capabilities)
              AND l.effective_from<=? AND(l.effective_to IS NULL OR l.effective_to>?)
              AND o.effective_from<=? AND(o.effective_to IS NULL OR o.effective_to>?)
              AND d.effective_from<=? AND(d.effective_to IS NULL OR d.effective_to>?)
              AND l.version=(SELECT max(x.version) FROM dispatch.carrier_site_link x WHERE x.link_id=l.link_id AND x.effective_from<=?)
              AND o.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=o.site_id AND x.effective_from<=?)
              AND d.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=d.site_id AND x.effective_from<=?)
            ORDER BY l.link_id LIMIT 2
            """,(r,n)->new Route(r.getObject(1,UUID.class),r.getLong(2),r.getObject(3,UUID.class),r.getString(4),r.getLong(5),
                r.getObject(6,UUID.class),r.getLong(7),r.getString(8),r.getString(9),r.getString(10),r.getString(11),
                r.getTimestamp(12).toInstant(),r.getTimestamp(13)==null?null:r.getTimestamp(13).toInstant()),
            c.currentSiteId(),c.datasetVersion(),c.serviceCode(),c.bookedOriginAreaCode(),c.bookedDropOffCode(),c.bookedDestinationAreaCode(),environment,environment,
            at,at,at,at,at,at,at,at,at);
        access.requireCurrent(physical);access.requireHeld(c.parcelId(),c.shipmentId(),c.currentSiteId());
        if(rows.size()!=1)throw failure(ROUTE_UNAVAILABLE);return rows.getFirst();
    }
    private static boolean code(String value){return value!=null&&value.matches("[A-Z0-9][A-Z0-9-]{0,31}");}
    private static void input(Candidate c){
        if(!id(c.parcelId())||!id(c.shipmentId())||!id(c.originSiteId())||!id(c.destinationSiteId())
            ||c.originSiteId().equals(c.destinationSiteId())||!id(c.linkId())||c.linkVersion()<1
            ||c.datasetVersion()==null||!c.datasetVersion().matches("[A-Z0-9][A-Z0-9_-]{0,63}")
            ||c.serviceCode()==null||!c.serviceCode().matches("[A-Z][A-Z0-9_]{0,31}")
            ||!code(c.originAreaCode())||!code(c.destinationAreaCode())||!code(c.dropOffCode()))throw failure(VALIDATION_FAILED);
    }
    private static Failure failure(Code code){return new Failure(code);}
}
