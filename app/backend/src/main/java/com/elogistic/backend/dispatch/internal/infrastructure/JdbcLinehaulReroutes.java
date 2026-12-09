package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulReroutes;
import com.elogistic.backend.dispatch.api.LinehaulEffectiveRoute;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.dispatch.api.LinehaulReroutes.Code.*;

/** Closed native SQL admission/source. No private relation reads or caller-fabricated held proof. */
public final class JdbcLinehaulReroutes implements LinehaulReroutes {
    private static final long MAX=9007199254740991L;
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();
    private final DataSource source;private final JdbcTemplate jdbc;private final String environment;private final boolean enabled;
    public JdbcLinehaulReroutes(DataSource source,boolean enabled,String environment){
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.environment=environment;
        this.enabled=enabled&&Set.of("LOCAL","TEST").contains(Objects.toString(environment,""));
    }
    private record Native(UUID actor,UUID session,long security) {}
    private record Physical(Object resource,Connection connection,Thread thread) {}
    private record Input(UUID tripId,UUID reportId,List<UUID> checkedSites) {}
    private static Failure fail(Code code){return new Failure(code);}
    private static boolean id(UUID value){return value!=null&&!value.equals(new UUID(0,0));}
    private static boolean version(long value){return value>0&&value<=MAX;}
    private Physical joined(){
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!(resource instanceof ConnectionHolder holder))throw fail(TRANSFER_UNAVAILABLE);
        var result=new Physical(resource,holder.getConnection(),Thread.currentThread());same(result);return result;
    }
    private void same(Physical expected){
        Object actual=TransactionSynchronizationManager.getResource(source);
        if(actual!=expected.resource()||!(actual instanceof ConnectionHolder holder)||holder.getConnection()!=expected.connection()
            ||Thread.currentThread()!=expected.thread()||!TransactionSynchronizationManager.isActualTransactionActive()
            ||!TransactionSynchronizationManager.isSynchronizationActive()
            ||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))throw fail(TRANSFER_UNAVAILABLE);
        try{if(expected.connection().getAutoCommit()||expected.connection().isReadOnly()||expected.connection().getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw fail(TRANSFER_UNAVAILABLE);}
        catch(SQLException invalid){throw fail(TRANSFER_UNAVAILABLE);}
    }
    private String read(Native actor,Physical physical,UUID site,Input input){
        same(physical);
        try{
            String raw=jdbc.queryForObject("SELECT CAST(dispatch.linehaul_reroute_read(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
                actor.actor(),actor.session(),actor.security(),environment,site,"CONTEXT",JSON.writeValueAsString(input));
            same(physical);return Objects.requireNonNull(raw);
        }catch(DataAccessException failure){throw translate(failure);}
        catch(RuntimeException failure){if(failure instanceof Failure known)throw known;throw fail(TRANSFER_UNAVAILABLE);}
    }
    private static Context parse(String raw,UUID trip,UUID report){
        try{Context result=JSON.readValue(raw,Context.class);validate(result,trip,report);return result;}
        catch(RuntimeException invalid){throw fail(TRANSFER_UNAVAILABLE);}
    }
    private static void validate(Context c,UUID tripId,UUID reportId){
        if(c==null||!"LINEHAUL_REROUTE_CONTEXT_1".equals(c.schemaVersion())||c.trip()==null||c.effectiveRoute()==null||c.policy()==null||c.basis()==null
            ||!tripId.equals(c.trip().id())||!version(c.trip().version())||!Set.of("ASSIGNED","HANDOVER_CONFIRMED","IN_TRANSIT").contains(c.trip().state())
            ||c.trip().route()==null||c.trip().assignment()==null||!id(c.trip().assignment().id())||!id(c.trip().assignment().driverId())
            ||!version(c.trip().assignment().version())||!id(c.trip().manifestId())||!version(c.trip().manifestVersion())||c.trip().seal()==null
            ||!id(c.trip().seal().id())||c.trip().seal().manifestVersion()!=c.trip().manifestVersion()||c.trip().createdAt()==null||c.trip().updatedAt()==null
            ||!"LOCAL_TEST".equals(c.trip().provenance())||!version(c.policy().version())||!"NETWORK_REROUTE_LOCAL_V1".equals(c.policy().profile())
            ||c.policy().maxContinuationLinks()!=4||c.policy().maxParcels()!=200||c.policy().expiresAt()==null
            ||!reportId.equals(c.basis().reportId())||!version(c.basis().tripVersion())||c.basis().tripVersion()>c.trip().version()
            ||!c.trip().assignment().id().equals(c.basis().assignmentId())||c.trip().assignment().version()!=c.basis().assignmentVersion()
            ||!Set.of("DELAY","INCIDENT","ROUTE_CHANGE_REQUEST").contains(c.basis().kind())||c.basis().reportedAt()==null
            ||c.cargo().isEmpty()||c.cargo().size()>c.policy().maxParcels()||c.trip().items().size()!=c.cargo().size()
            ||c.cargoRevision()==null||!c.cargoRevision().matches("[a-f0-9]{64}")||c.visitedSiteIds().isEmpty()
            ||c.visitedSiteIds().stream().anyMatch(v->!id(v))||new HashSet<>(c.visitedSiteIds()).size()!=c.visitedSiteIds().size()
            ||!c.visitedSiteIds().contains(c.trip().route().originSiteId()))throw fail(TRANSFER_UNAVAILABLE);
        var e=c.effectiveRoute();
        if(!"LINEHAUL_EFFECTIVE_ROUTE_2".equals(e.schemaVersion())||!tripId.equals(e.tripId())||e.tripVersion()!=c.trip().version()
            ||!c.trip().assignment().id().equals(e.assignmentId())||e.assignmentVersion()!=c.trip().assignment().version()
            ||!c.trip().manifestId().equals(e.manifestId())||e.manifestVersion()!=c.trip().manifestVersion()||!c.trip().seal().id().equals(e.sealId())
            ||!c.trip().route().destinationSiteId().equals(e.originalDestinationSiteId())||e.effectiveLeg()==null
            ||!c.trip().route().originSiteId().equals(e.effectiveLeg().originSiteId())
            ||!Objects.equals(c.basis().routeRevisionId(),e.routeRevisionId()))throw fail(TRANSFER_UNAVAILABLE);
        if(e.routeKind()==LinehaulEffectiveRoute.RouteKind.ORIGINAL){
            if(e.routeVersion()!=0||e.routeRevisionId()!=null||e.continuationStatus()!=LinehaulEffectiveRoute.ContinuationStatus.NOT_CAPTURED
                ||!e.continuations().isEmpty()||!c.originalFinals().isEmpty()||!e.effectiveLeg().equals(c.trip().route()))throw fail(TRANSFER_UNAVAILABLE);
        }else if(e.routeKind()!=LinehaulEffectiveRoute.RouteKind.REROUTED||!version(e.routeVersion())||!id(e.routeRevisionId())
            ||e.continuationStatus()!=LinehaulEffectiveRoute.ContinuationStatus.APPROVED||e.continuations().isEmpty()||c.originalFinals().isEmpty())throw fail(TRANSFER_UNAVAILABLE);
        var parcels=new HashSet<UUID>();var shipments=new HashSet<UUID>();
        for(int i=0;i<c.cargo().size();i++){
            Cargo cargo=c.cargo().get(i);var item=c.trip().items().get(i);
            if(cargo==null||item==null||!id(cargo.parcelId())||!id(cargo.shipmentId())||!parcels.add(cargo.parcelId())||!version(cargo.custodyVersion())
                ||!cargo.parcelId().equals(item.parcelId())||!cargo.shipmentId().equals(item.shipmentId())
                ||cargo.custodyVersion()>1&&!id(cargo.movementId())||cargo.custodyVersion()==1&&cargo.movementId()!=null)throw fail(TRANSFER_UNAVAILABLE);
            shipments.add(cargo.shipmentId());
            if(c.trip().state().equals("ASSIGNED")){
                if(cargo.holderKind()!=HolderKind.SITE||cargo.siteCode()==null||!cargo.siteCode().matches("[A-Z0-9][A-Z0-9_-]{0,63}")||cargo.courierId()!=null)throw fail(TRANSFER_UNAVAILABLE);
            }else if(cargo.holderKind()!=HolderKind.COURIER||cargo.siteCode()!=null||!c.trip().assignment().driverId().equals(cargo.courierId())||!id(cargo.movementId()))throw fail(TRANSFER_UNAVAILABLE);
        }
        if(e.routeKind()==LinehaulEffectiveRoute.RouteKind.REROUTED){
            var finalShipments=new HashSet<UUID>();
            for(OriginalFinal original:c.originalFinals())if(original==null||!id(original.shipmentId())||!finalShipments.add(original.shipmentId())
                ||!id(original.finalSiteId())||!version(original.finalSiteVersion())||original.originalContinuation().size()>c.policy().maxContinuationLinks())throw fail(TRANSFER_UNAVAILABLE);
            if(!shipments.equals(finalShipments)||e.continuations().size()!=finalShipments.size())throw fail(TRANSFER_UNAVAILABLE);
        }
    }
    @Override public <T>T context(OpsAccess access,UUID site,UUID trip,UUID report,Function<TripView,T> projection){
        return issue(access,site,trip,report,projection,true);
    }
    /** Approval will use this pre-write phase without retaining the old snapshot as a post-write guard. */
    private <T>T issue(OpsAccess access,UUID site,UUID trip,UUID report,Function<TripView,T> projection,boolean stableAtCommit){
        if(!enabled)throw fail(TRANSFER_UNAVAILABLE);
        if(access==null||projection==null||!id(site)||!id(trip)||!id(report)||!id(access.accountId())||!id(access.sessionId())
            ||!version(access.securityVersion())||!id(access.requestId()))throw fail(VALIDATION_FAILED);
        Physical physical=joined();access.requireCurrent(physical.resource());same(physical);
        Native actor=new Native(access.accountId(),access.sessionId(),access.securityVersion());Input input=new Input(trip,report,List.of());
        String captured=read(actor,physical,site,input);Context snapshot=parse(captured,trip,report);var checkedSites=new LinkedHashSet<UUID>();boolean[] live={true};
        var view=new TripView(){
            private void live(){if(!live[0])throw fail(AUTHORITY_REQUIRED);same(physical);access.requireCurrent(physical.resource());same(physical);
                if(!actor.actor().equals(access.accountId())||!actor.session().equals(access.sessionId())||actor.security()!=access.securityVersion())throw fail(AUTHORITY_REQUIRED);}
            public Context context(){requireCurrent(physical.resource());return snapshot;}
            public void requireCurrent(Object actual){live();if(actual!=physical.resource())throw fail(AUTHORITY_REQUIRED);
                if(!captured.equals(read(actor,physical,site,input)))throw fail(PRECONDITION_STALE);}
            public void requireParcel(UUID parcel,UUID shipment){requireCurrent(physical.resource());
                if(!id(parcel)||!id(shipment)||snapshot.cargo().stream().noneMatch(c->parcel.equals(c.parcelId())&&shipment.equals(c.shipmentId())))throw fail(RESOURCE_NOT_FOUND);}
            public void requireSite(UUID requested){live();if(!id(requested))throw fail(VALIDATION_FAILED);
                if(!captured.equals(read(actor,physical,site,new Input(trip,report,List.of(requested)))))throw fail(PRECONDITION_STALE);checkedSites.add(requested);}
        };
        try{
            T value=projection.apply(view);view.requireCurrent(physical.resource());
            if(stableAtCommit)TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void beforeCommit(boolean readOnly){
                    if(readOnly)throw fail(TRANSFER_UNAVAILABLE);same(physical);
                    // Native SQL reauthorizes captured identities directly after public callbacks expire.
                    if(!captured.equals(read(actor,physical,site,input)))throw fail(PRECONDITION_STALE);
                    for(UUID checked:checkedSites)if(!captured.equals(read(actor,physical,site,new Input(trip,report,List.of(checked)))))throw fail(PRECONDITION_STALE);
                }
            });
            return value;
        }finally{live[0]=false;}
    }
    private static Failure translate(DataAccessException failure){
        for(Throwable cause=failure;cause!=null;cause=cause.getCause())if(cause instanceof SQLException sql){
            String line=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");
            for(Code code:Code.values())if(line.equals("ERROR: "+code.name()))return fail(code);
            if(Set.of("22P02","22003","22007","22008").contains(Objects.toString(sql.getSQLState(),"")))return fail(VALIDATION_FAILED);
        }return fail(TRANSFER_UNAVAILABLE);
    }
}
