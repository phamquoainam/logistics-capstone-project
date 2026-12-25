package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import java.sql.*;
import java.util.*;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.dispatch.api.StationManifest.Code.*;

/** Runtime invokes only the published narrow Manifest functions, never private tables. */
public final class JdbcStationManifest implements StationManifest {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private final DataSource source;private final JdbcTemplate jdbc;private final boolean enabled;private final String environment;
    public JdbcStationManifest(DataSource source,boolean enabled,String environment){
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.environment=environment;
        this.enabled=enabled&&environment!=null&&Set.of("LOCAL","TEST").contains(environment);
    }
    private record ListInput(String code,String state,UUID linkId,UUID destinationSiteId,UUID after,int limit) {}
    private record DetailInput(UUID manifestId) {}
    private record RouteInput(UUID after,int limit) {}
    private record RouteLookupInput(StationSorting.RouteReference route,String operation) {}
    private record EligibleInput(StationSorting.RouteReference route,UUID editableManifestId,UUID parcelId,UUID after,int limit) {}
    private record KeyInput(UUID key) {}
    private record ReplayInput(UUID key,String operation,Command command) {}
    private static Failure fail(Code code){return new Failure(code);}
    private static boolean id(UUID value){return value!=null&&!value.equals(new UUID(0,0));}
    private static void page(UUID after,int limit){if(after!=null&&!id(after)||limit<1||limit>50)throw fail(VALIDATION_FAILED);}
    private Object physical(Access access,UUID site){
        if(!enabled)throw fail(MANIFEST_UNAVAILABLE);if(access==null||!id(site))throw fail(VALIDATION_FAILED);
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!(resource instanceof ConnectionHolder holder)||!TransactionSynchronizationManager.isActualTransactionActive()
            ||TransactionSynchronizationManager.isCurrentTransactionReadOnly()||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))throw fail(MANIFEST_UNAVAILABLE);
        try{if(holder.getConnection().getAutoCommit()||holder.getConnection().getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw fail(MANIFEST_UNAVAILABLE);}catch(SQLException unavailable){throw fail(MANIFEST_UNAVAILABLE);}
        access.requireCurrent(resource);if(!id(access.accountId())||!id(access.sessionId())||!id(access.requestId())||access.securityVersion()<1)throw fail(AUTHORITY_REQUIRED);return resource;
    }
    private String read(Access access,UUID site,String operation,Object input){
        Object resource=physical(access,site);
        try{String raw=jdbc.queryForObject("SELECT CAST(dispatch.station_manifest_read(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,access.accountId(),access.sessionId(),access.securityVersion(),environment,site,operation,JSON.writeValueAsString(ReturnPlanningInput.read(access,resource,environment,operation,input)));access.requireCurrent(resource);return raw;}
        catch(DataAccessException failure){throw classify(failure);}
    }
    private static <T>T decode(String raw,Class<T> type){if(raw==null||raw.length()>524288)throw fail(MANIFEST_UNAVAILABLE);try{return JSON.readValue(raw,type);}catch(RuntimeException malformed){throw fail(MANIFEST_UNAVAILABLE);}}
    private static void route(StationNetworkRoutes.Route route,UUID site){
        if(route==null||!site.equals(route.originSiteId())||route.originSiteVersion()<1||!id(route.destinationSiteId())||site.equals(route.destinationSiteId())
            ||route.destinationSiteVersion()<1||!id(route.linkId())||route.linkVersion()<1||route.effectiveFrom()==null
            ||route.effectiveTo()!=null&&!route.effectiveTo().isAfter(route.effectiveFrom())
            ||route.destinationCode()==null||!route.destinationCode().matches("[A-Z0-9][A-Z0-9-]{0,31}")
            ||route.datasetVersion()==null||!route.datasetVersion().matches("[A-Z0-9][A-Z0-9_-]{0,63}")
            ||route.serviceCode()==null||!route.serviceCode().matches("[A-Z0-9][A-Z0-9_-]{0,31}")
            ||route.originAreaCode()==null||route.destinationAreaCode()==null)throw fail(MANIFEST_UNAVAILABLE);
    }
    private static void item(Item item){if(item==null||!id(item.parcelId())||!id(item.shipmentId())||!id(item.decisionId())||item.decisionVersion()<1||item.handlingVersion()!=1)throw fail(MANIFEST_UNAVAILABLE);}
    private static void snapshot(Snapshot value,UUID site){
        if(value==null||!id(value.id())||!site.equals(value.siteId())||!("AP-M-"+value.id().toString().replace("-","")).equals(value.code())
            ||value.version()<1||value.state()==null||!Set.of("DRAFT","SEALED").contains(value.state())||!id(value.createdBy())||!id(value.updatedBy())
            ||value.createdAt()==null||value.updatedAt()==null||value.updatedAt().isBefore(value.createdAt())||!"LOCAL_TEST".equals(value.provenance())
            ||value.items()==null||value.items().size()>200)throw fail(MANIFEST_UNAVAILABLE);
        route(value.route(),site);var ids=new HashSet<UUID>();
        for(var item:value.items()){item(item);if(!ids.add(item.parcelId()))throw fail(MANIFEST_UNAVAILABLE);}
        if(value.state().equals("SEALED")){
            var seal=value.seal();if(seal==null||value.items().isEmpty()||!id(seal.id())||!id(seal.operationId())||!value.updatedBy().equals(seal.actorId())
                ||!value.updatedAt().equals(seal.sealedAt())||seal.manifestVersion()!=value.version())throw fail(MANIFEST_UNAVAILABLE);
        }else if(value.seal()!=null)throw fail(MANIFEST_UNAVAILABLE);
    }
    private static void cursor(UUID previous,UUID current){if(!id(current)||previous!=null&&current.toString().compareTo(previous.toString())<=0)throw fail(MANIFEST_UNAVAILABLE);}
    private static void next(UUID last,UUID next,int count,int limit){if(next!=null&&(!next.equals(last)||count!=limit))throw fail(MANIFEST_UNAVAILABLE);}
    @Override public Page list(Access access,UUID site,String code,String state,UUID link,UUID destination,UUID after,int limit){
        page(after,limit);if(code!=null&&!code.matches("AP-M-[0-9a-f]{32}")||state!=null&&!Set.of("DRAFT","SEALED").contains(state)||link!=null&&!id(link)||destination!=null&&!id(destination))throw fail(VALIDATION_FAILED);
        Page result=decode(read(access,site,"LIST",new ListInput(code,state,link,destination,after,limit)),Page.class);
        if(result==null||!site.equals(result.siteId())||result.items()==null||result.items().size()>limit||result.total()<result.items().size())throw fail(MANIFEST_UNAVAILABLE);
        UUID previous=after;for(var row:result.items()){
            if(row==null||!id(row.id())||row.route()==null||row.version()<1||row.itemCount()<0||row.itemCount()>200||row.createdAt()==null||row.updatedAt()==null
                ||!("AP-M-"+row.id().toString().replace("-","")).equals(row.code())||row.state()==null||!Set.of("DRAFT","SEALED").contains(row.state())
                ||code!=null&&!code.equals(row.code())||state!=null&&!state.equals(row.state())
                ||link!=null&&!link.equals(row.route().linkId())||destination!=null&&!destination.equals(row.route().destinationSiteId()))throw fail(MANIFEST_UNAVAILABLE);
            route(row.route(),site);cursor(previous,row.id());previous=row.id();
        }next(previous,result.nextAfter(),result.items().size(),limit);return result;
    }
    @Override public View detail(Access access,UUID site,UUID manifest){
        if(!id(manifest))throw fail(VALIDATION_FAILED);View result=decode(read(access,site,"DETAIL",new DetailInput(manifest)),View.class);
        if(result==null)throw fail(MANIFEST_UNAVAILABLE);snapshot(result.manifest(),site);if(!manifest.equals(result.manifest().id()))throw fail(MANIFEST_UNAVAILABLE);
        for(var item:result.manifest().items())access.requireHeld(item.parcelId(),item.shipmentId());return result;
    }
    @Override public Routes routes(Access access,UUID site,UUID after,int limit){
        page(after,limit);Routes result=decode(read(access,site,"ROUTES",new RouteInput(after,limit)),Routes.class);
        if(result==null||result.items()==null||result.items().size()>limit)throw fail(MANIFEST_UNAVAILABLE);UUID previous=after;
        for(var row:result.items()){route(row,site);cursor(previous,row.linkId());previous=row.linkId();}next(previous,result.nextAfter(),result.items().size(),limit);return result;
    }
    private static void reference(StationSorting.RouteReference route){if(route==null||!id(route.destinationSiteId())||!id(route.linkId())||route.linkVersion()<1||route.originSiteVersion()<1||route.destinationSiteVersion()<1)throw fail(VALIDATION_FAILED);}
    private static StationSorting.RouteReference reference(StationNetworkRoutes.Route route){return new StationSorting.RouteReference(route.destinationSiteId(),route.linkId(),route.linkVersion(),route.originSiteVersion(),route.destinationSiteVersion());}
    @Override public StationNetworkRoutes.Route route(Access access,UUID site,StationSorting.RouteReference reference,String operation){
        reference(reference);if(!Set.of("READ","CREATE","REPLACE","SEAL").contains(Objects.toString(operation,"")))throw fail(VALIDATION_FAILED);
        var result=decode(read(access,site,"ROUTE",new RouteLookupInput(reference,operation)),StationNetworkRoutes.Route.class);route(result,site);
        if(!reference.equals(reference(result)))throw fail(MANIFEST_UNAVAILABLE);return result;
    }
    @Override public Eligible eligible(Access access,UUID site,StationSorting.RouteReference route,UUID editable,UUID parcel,UUID after,int limit){
        page(after,limit);reference(route);if(editable!=null&&!id(editable)||parcel!=null&&!id(parcel))throw fail(VALIDATION_FAILED);
        Eligible result=decode(read(access,site,"ELIGIBLE",new EligibleInput(route,editable,parcel,after,limit)),Eligible.class);
        if(result==null||result.items()==null||result.items().size()>limit||result.total()<result.items().size())throw fail(MANIFEST_UNAVAILABLE);UUID previous=after;
        for(var row:result.items()){item(row);cursor(previous,row.parcelId());previous=row.parcelId();if(parcel!=null&&!parcel.equals(row.parcelId()))throw fail(MANIFEST_UNAVAILABLE);access.requireHeld(row.parcelId(),row.shipmentId());}
        next(previous,result.nextAfter(),result.items().size(),limit);return result;
    }
    private static void command(String operation,Command command){
        if(!Set.of("CREATE","REPLACE","SEAL").contains(Objects.toString(operation,""))||command==null||command.expectedVersion()<0||command.expectedVersion()==Long.MAX_VALUE
            ||command.items()==null||command.items().size()>200||operation.equals("CREATE")&&(command.manifestId()!=null||command.expectedVersion()!=0)
            ||!operation.equals("CREATE")&&(!id(command.manifestId())||command.expectedVersion()<1))throw fail(VALIDATION_FAILED);
        reference(command.route());var ids=new HashSet<UUID>();
        for(var item:command.items())if(item==null||!id(item.parcelId())||!id(item.decisionId())||item.decisionVersion()<1||item.handlingVersion()!=1||!ids.add(item.parcelId()))throw fail(VALIDATION_FAILED);
    }
    private static Result result(String raw,Access access,UUID site,UUID key){
        Result result=decode(raw,Result.class);if(result==null||result.receipt()==null)throw fail(MANIFEST_UNAVAILABLE);snapshot(result.manifest(),site);
        var receipt=result.receipt();if(!key.equals(receipt.operationId())||!result.manifest().id().equals(receipt.targetId())||receipt.committedVersion()!=result.manifest().version()
            ||receipt.operation()==null||!Set.of("MANIFEST_CREATE","MANIFEST_REPLACE","MANIFEST_SEAL").contains(receipt.operation())||!"COMMITTED".equals(receipt.outcome())
            ||!access.accountId().equals(result.manifest().updatedBy()))throw fail(MANIFEST_UNAVAILABLE);
        for(var item:result.manifest().items())access.requireHeld(item.parcelId(),item.shipmentId());return result;
    }
    @Override public Result command(Access access,UUID site,UUID key,String operation,Command command,Supplier<Facts> resolver){
        command(operation,command);if(!id(key)||resolver==null)throw fail(VALIDATION_FAILED);Object resource=physical(access,site);
        String replay=read(access,site,"REPLAY",new ReplayInput(key,operation,command));if(replay!=null)return result(replay,access,site,key);
        Facts facts=resolver.get();access.requireCurrent(resource);
        if(facts==null||facts.route()==null||facts.coverage()==null||!command.route().equals(reference(facts.route()))||facts.items()==null||facts.items().size()!=command.items().size())throw fail(ROUTE_STALE);
        var ids=new HashSet<UUID>();for(var fact:facts.items()){
            if(fact==null||!ids.add(fact.parcelId())||!command.items().stream().anyMatch(item->item.parcelId().equals(fact.parcelId())&&item.handlingVersion()==fact.handlingVersion())||!facts.route().equals(fact.route())||!facts.coverage().equals(fact.coverage()))throw fail(ROUTE_STALE);
            access.requireHeld(fact.parcelId(),fact.shipmentId());
        }
        try{
            String raw=jdbc.queryForObject("SELECT CAST(dispatch.station_manifest_command(?,?,?,?,?,?,?,?,?::jsonb,?::jsonb) AS TEXT)",String.class,access.accountId(),access.sessionId(),access.securityVersion(),environment,site,key,access.requestId(),operation,JSON.writeValueAsString(command),JSON.writeValueAsString(ReturnPlanningInput.bind(access,resource,environment,facts)));
            access.requireCurrent(resource);Result result=result(raw,access,site,key);
            if(!result.receipt().operation().equals("MANIFEST_"+operation)||result.manifest().version()!=command.expectedVersion()+1||command.manifestId()!=null&&!command.manifestId().equals(result.manifest().id()))throw fail(MANIFEST_UNAVAILABLE);return result;
        }catch(DataAccessException failure){throw classify(failure);}
    }
    @Override public Result recover(Access access,UUID site,UUID key){if(!id(key))throw fail(VALIDATION_FAILED);return result(read(access,site,"COMMAND",new KeyInput(key)),access,site,key);}
    private static Failure classify(DataAccessException failure){
        String state=null;for(Throwable cause=failure;cause!=null;cause=cause.getCause())if(cause instanceof SQLException sql){state=sql.getSQLState();String first=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");for(Code code:Code.values())if(first.equals("ERROR: "+code.name()))return fail(code);}
        if(state!=null&&state.startsWith("22"))return fail(VALIDATION_FAILED);
        // Retain diagnostics inside the owning process; HTTP exposes only the finite code.
        Failure unavailable=fail(MANIFEST_UNAVAILABLE);unavailable.initCause(failure);return unavailable;
    }
}
