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
    private final boolean rerouteEnabled;
    private final String environment;
    public JdbcStationNetworkRoutes(DataSource source, Clock clock, boolean enabled, String environment) {
        this(source,clock,enabled,environment,false);
    }
    public JdbcStationNetworkRoutes(DataSource source,Clock clock,boolean enabled,String environment,boolean rerouteEnabled) {
        this.source=Objects.requireNonNull(source); jdbc=new JdbcTemplate(source); jdbc.setQueryTimeout(3);
        this.clock=Objects.requireNonNull(clock); this.environment=environment;
        this.enabled=enabled&&Set.of("LOCAL","TEST").contains(Objects.toString(environment,""));
        this.rerouteEnabled=rerouteEnabled&&Set.of("LOCAL","TEST").contains(Objects.toString(environment,""));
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

    /** Actual accepted LOCAL policy/engine support, not an inferred global product ceiling. */
    private static final int MAX_SUPPORTED_CONTINUATION_LINKS=4;
    private static final long MAX_SAFE_VERSION=9007199254740991L;
    private record RerouteConnection(Object resource,java.sql.Connection connection,Thread thread) {}
    private record RerouteSite(UUID id,long version,String type,String area) {}
    private Failure unavailable(){return failure(ROUTE_UNAVAILABLE);}
    private static boolean safe(long version){return version>0&&version<=MAX_SAFE_VERSION;}
    private static void rerouteInput(RerouteParcel parcel,int limit){
        if(parcel==null||!id(parcel.parcelId())||!id(parcel.shipmentId())
            ||parcel.datasetVersion()==null||!parcel.datasetVersion().matches("[A-Z0-9][A-Z0-9_-]{0,63}")
            ||parcel.serviceCode()==null||!parcel.serviceCode().matches("[A-Z][A-Z0-9_]{0,31}")
            ||!code(parcel.bookedOriginAreaCode())||!code(parcel.bookedDestinationAreaCode())||!code(parcel.bookedDropOffCode())
            ||limit<0||limit>MAX_SUPPORTED_CONTINUATION_LINKS)throw failure(VALIDATION_FAILED);
    }
    private RerouteConnection rerouteConnection(RerouteAccess access,RerouteParcel parcel){
        if(!rerouteEnabled)throw unavailable();
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(access==null||!(resource instanceof ConnectionHolder holder)
            ||!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),java.sql.Connection.TRANSACTION_READ_COMMITTED))throw unavailable();
        var result=new RerouteConnection(resource,holder.getConnection(),Thread.currentThread());
        rerouteCurrent(access,parcel,result);return result;
    }
    private void rerouteCurrent(RerouteAccess access,RerouteParcel parcel,RerouteConnection expected){
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(Thread.currentThread()!=expected.thread()||resource!=expected.resource()||!(resource instanceof ConnectionHolder holder)
            ||holder.getConnection()!=expected.connection()||!TransactionSynchronizationManager.isActualTransactionActive()
            ||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),java.sql.Connection.TRANSACTION_READ_COMMITTED))throw unavailable();
        try{if(expected.connection().getAutoCommit()||expected.connection().getTransactionIsolation()!=java.sql.Connection.TRANSACTION_READ_COMMITTED)throw unavailable();}
        catch(java.sql.SQLException failure){throw unavailable();}
        access.requireCurrent(resource);access.requireParcel(parcel.parcelId(),parcel.shipmentId());
        if(TransactionSynchronizationManager.getResource(source)!=resource||holder.getConnection()!=expected.connection()
            ||Thread.currentThread()!=expected.thread()||!TransactionSynchronizationManager.isActualTransactionActive()
            ||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),java.sql.Connection.TRANSACTION_READ_COMMITTED))throw unavailable();
        try{if(expected.connection().getAutoCommit()||expected.connection().getTransactionIsolation()!=java.sql.Connection.TRANSACTION_READ_COMMITTED)throw unavailable();}
        catch(java.sql.SQLException failure){throw unavailable();}
    }
    private RerouteSite rerouteSite(RerouteAccess access,RerouteParcel parcel,RerouteConnection tx,UUID site){
        if(!id(site))throw failure(VALIDATION_FAILED);
        rerouteCurrent(access,parcel,tx);access.requireSite(site);rerouteCurrent(access,parcel,tx);
        Timestamp at=Timestamp.from(clock.instant());
        final java.util.List<RerouteSite> rows;
        try{rows=jdbc.query("""
            SELECT s.id,v.version,s.type,v.area_code FROM dispatch.carrier_site s
            JOIN dispatch.carrier_site_version v ON v.site_id=s.id
            WHERE s.id=? AND s.type IN('STATION','HUB') AND v.environment=?
              AND v.state='ACTIVE' AND v.provenance='SIMULATION' AND 'SITE_READ'=ANY(v.capabilities)
              AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
              AND v.effective_from<=? AND(v.effective_to IS NULL OR v.effective_to>?)
              AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=?)
            """,(row,n)->new RerouteSite(row.getObject(1,UUID.class),row.getLong(2),row.getString(3),row.getString(4)),site,environment,at,at,at);}
        catch(org.springframework.dao.DataAccessException failure){throw unavailable();}
        rerouteCurrent(access,parcel,tx);access.requireSite(site);rerouteCurrent(access,parcel,tx);
        if(rows.size()!=1||!safe(rows.getFirst().version()))throw unavailable();return rows.getFirst();
    }
    private java.util.List<Route> rerouteLinks(RerouteAccess access,RerouteParcel parcel,RerouteConnection tx,
        UUID from,LinkReference selected){
        rerouteCurrent(access,parcel,tx);access.requireSite(from);rerouteCurrent(access,parcel,tx);Timestamp at=Timestamp.from(clock.instant());
        var args=new java.util.ArrayList<Object>();args.add(from);args.add(parcel.datasetVersion());args.add(parcel.serviceCode());
        args.add(parcel.bookedOriginAreaCode());args.add(parcel.bookedDropOffCode());args.add(parcel.bookedDestinationAreaCode());
        args.add(environment);args.add(environment);for(int i=0;i<9;i++)args.add(at);
        String chosen="";
        if(selected!=null){chosen=" AND l.link_id=? AND l.version=? AND l.to_site_id=? AND o.version=? AND d.version=?";
            args.add(selected.linkId());args.add(selected.linkVersion());args.add(selected.destinationSiteId());args.add(selected.originSiteVersion());args.add(selected.destinationSiteVersion());}
        final java.util.List<Route> rows;
        try{rows=jdbc.query("""
            SELECT o.site_id,o.version,d.site_id,ds.code,d.version,l.link_id,l.version,
              l.dataset_version,l.service_code,o.area_code,d.area_code,l.effective_from,l.effective_to
            FROM dispatch.carrier_site_link l JOIN dispatch.carrier_site os ON os.id=l.from_site_id
            JOIN dispatch.carrier_site ds ON ds.id=l.to_site_id
            JOIN dispatch.carrier_site_version o ON o.site_id=os.id JOIN dispatch.carrier_site_version d ON d.site_id=ds.id
            WHERE l.from_site_id=? AND l.dataset_version=? AND l.service_code=? AND l.area_code=? AND l.drop_off_code=?
              AND(ds.type='HUB' OR(ds.type='STATION' AND d.area_code=?)) AND os.type IN('STATION','HUB') AND os.id<>ds.id
              AND o.environment=? AND d.environment=? AND o.state='ACTIVE' AND d.state='ACTIVE'
              AND o.provenance='SIMULATION' AND d.provenance='SIMULATION'
              AND 'SITE_READ'=ANY(o.capabilities) AND 'SITE_READ'=ANY(d.capabilities)
              AND 'LINEHAUL_RECEIVING'=ANY(d.capabilities)
              AND l.effective_from<=? AND(l.effective_to IS NULL OR l.effective_to>?)
              AND o.effective_from<=? AND(o.effective_to IS NULL OR o.effective_to>?)
              AND d.effective_from<=? AND(d.effective_to IS NULL OR d.effective_to>?)
              AND l.version=(SELECT max(x.version) FROM dispatch.carrier_site_link x WHERE x.link_id=l.link_id AND x.effective_from<=?)
              AND o.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=o.site_id AND x.effective_from<=?)
              AND d.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=d.site_id AND x.effective_from<=?)
            """+chosen+" ORDER BY l.link_id"+(selected==null?"":" LIMIT 2"),(row,n)->new Route(row.getObject(1,UUID.class),row.getLong(2),row.getObject(3,UUID.class),
                row.getString(4),row.getLong(5),row.getObject(6,UUID.class),row.getLong(7),row.getString(8),row.getString(9),row.getString(10),
                row.getString(11),row.getTimestamp(12).toInstant(),row.getTimestamp(13)==null?null:row.getTimestamp(13).toInstant()),args.toArray());}
        catch(org.springframework.dao.DataAccessException failure){throw unavailable();}
        rerouteCurrent(access,parcel,tx);access.requireSite(from);
        for(Route route:rows){access.requireSite(route.destinationSiteId());
            if(!safe(route.linkVersion())||!safe(route.originSiteVersion())||!safe(route.destinationSiteVersion()))throw unavailable();}
        return rows;
    }
    @Override public ReroutePath originalContinuation(RerouteAccess access,RerouteParcel parcel,
        UUID tripOrigin,UUID originalReceiver,java.util.Set<UUID> visitedSites,int maxLinks){
        if(!rerouteEnabled)throw unavailable();rerouteInput(parcel,maxLinks);
        if(!id(tripOrigin)||!id(originalReceiver)||tripOrigin.equals(originalReceiver)||visitedSites==null
            ||visitedSites.stream().anyMatch(site->!id(site)))throw failure(VALIDATION_FAILED);
        RerouteConnection tx=rerouteConnection(access,parcel);access.requireSite(tripOrigin);rerouteCurrent(access,parcel,tx);
        var seen=new java.util.HashSet<>(visitedSites);seen.add(tripOrigin);
        if(seen.contains(originalReceiver))throw unavailable();
        var sites=new java.util.HashMap<UUID,RerouteSite>();var links=new java.util.HashMap<UUID,java.util.List<Route>>();
        var finals=new java.util.LinkedHashMap<UUID,ReroutePath>();
        originalFinals(access,parcel,tx,originalReceiver,maxLinks,seen,new java.util.ArrayList<>(),sites,links,finals);
        if(finals.size()!=1)throw unavailable();rerouteCurrent(access,parcel,tx);return finals.values().iterator().next();
    }
    private void originalFinals(RerouteAccess access,RerouteParcel parcel,RerouteConnection tx,UUID site,int maxLinks,
        java.util.Set<UUID> seen,java.util.List<Route> path,java.util.Map<UUID,RerouteSite> sites,
        java.util.Map<UUID,java.util.List<Route>> links,java.util.Map<UUID,ReroutePath> finals){
        if(!seen.add(site))return;
        try{
            RerouteSite current=sites.computeIfAbsent(site,id->rerouteSite(access,parcel,tx,id));
            if(!path.isEmpty()&&path.getLast().destinationSiteVersion()!=current.version())throw unavailable();
            if(current.type().equals("STATION")){
                if(current.area().equals(parcel.bookedDestinationAreaCode())){
                    finals.putIfAbsent(site,new ReroutePath(site,current.version(),path));
                    if(finals.size()>1)throw unavailable();
                }
                return;
            }
            if(path.size()>=maxLinks)return;
            for(Route link:links.computeIfAbsent(site,id->rerouteLinks(access,parcel,tx,id,null))){
                if(link.originSiteVersion()!=current.version())throw unavailable();
                path.add(link);
                try{originalFinals(access,parcel,tx,link.destinationSiteId(),maxLinks,seen,path,sites,links,finals);}
                finally{path.removeLast();}
            }
        }finally{seen.remove(site);}
    }
    @Override public ReroutePath alternateContinuation(RerouteAccess access,RerouteParcel parcel,UUID tripOrigin,UUID frozenFinal,
        java.util.List<LinkReference> selected,java.util.Set<UUID> visitedSites,int maxLinks){
        if(!rerouteEnabled)throw unavailable();rerouteInput(parcel,maxLinks);
        if(!id(tripOrigin)||!id(frozenFinal)||selected==null||selected.isEmpty()||selected.size()>maxLinks+1
            ||visitedSites==null||visitedSites.stream().anyMatch(s->!id(s)))throw failure(VALIDATION_FAILED);
        var input=new java.util.ArrayList<>(selected);var visited=new java.util.HashSet<>(visitedSites);visited.add(tripOrigin);
        if(input.isEmpty()||input.size()>maxLinks+1||visited.stream().anyMatch(site->!id(site)))throw failure(VALIDATION_FAILED);
        UUID previous=tripOrigin;var linkIds=new java.util.HashSet<UUID>();
        for(LinkReference ref:input){
            if(ref==null||!id(ref.linkId())||!safe(ref.linkVersion())||!id(ref.originSiteId())||!safe(ref.originSiteVersion())
                ||!id(ref.destinationSiteId())||!safe(ref.destinationSiteVersion())||!ref.originSiteId().equals(previous)
                ||!visited.add(ref.destinationSiteId())||!linkIds.add(ref.linkId()))throw failure(VALIDATION_FAILED);
            previous=ref.destinationSiteId();
        }
        if(!previous.equals(frozenFinal))throw failure(VALIDATION_FAILED);
        RerouteConnection tx=rerouteConnection(access,parcel);var hops=new java.util.ArrayList<Route>();
        for(LinkReference ref:input){
            var rows=rerouteLinks(access,parcel,tx,ref.originSiteId(),ref);
            if(rows.size()!=1)throw failure(ROUTE_STALE);Route route=rows.getFirst();
            // A Station is a final receiver, never an inferred intermediate transit Hub.
            RerouteSite destination=rerouteSite(access,parcel,tx,route.destinationSiteId());
            if(destination.version()!=route.destinationSiteVersion()
                ||(!destination.id().equals(frozenFinal)&&destination.type().equals("STATION")))throw unavailable();hops.add(route);
        }
        RerouteSite end=rerouteSite(access,parcel,tx,frozenFinal);
        if(!end.type().equals("STATION")||!end.area().equals(parcel.bookedDestinationAreaCode())
            ||hops.getLast().destinationSiteVersion()!=end.version())throw unavailable();
        rerouteCurrent(access,parcel,tx);return new ReroutePath(frozenFinal,end.version(),hops);
    }

}
