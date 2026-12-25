package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationNetworkRoutes;
import com.elogistic.backend.dispatch.api.StationSorting;
import java.sql.Connection;
import java.sql.SQLException;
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
import static com.elogistic.backend.dispatch.api.StationSorting.Code.*;

/** No private table access from runtime: only the two published narrow owner functions. */
public final class JdbcStationSorting implements StationSorting {
    private static final JsonMapper JSON=JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final String environment;
    public JdbcStationSorting(DataSource source, boolean enabled, String environment) {
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        this.environment=environment;
        this.enabled=enabled&&environment!=null&&Set.of("LOCAL","TEST").contains(environment);
    }
    private record ParcelInput(UUID parcelId) {}
    private record HistoryInput(UUID parcelId,Long beforeVersion,int limit) {}
    private record KeyInput(UUID key) {}
    private record ReplayInput(UUID key,Command command) {}
    private static Failure fail(Code code){return new Failure(code);}
    private static boolean id(UUID value){return value!=null&&!value.equals(new UUID(0,0));}
    private Object physical(Access access,UUID site) {
        if(!enabled)throw fail(SORTING_UNAVAILABLE);
        if(access==null||!id(site))throw fail(VALIDATION_FAILED);
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!(resource instanceof ConnectionHolder holder)
            ||!TransactionSynchronizationManager.isActualTransactionActive()
            ||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))throw fail(SORTING_UNAVAILABLE);
        try {if(holder.getConnection().getAutoCommit()||holder.getConnection().getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw fail(SORTING_UNAVAILABLE);}
        catch(SQLException unavailable){throw fail(SORTING_UNAVAILABLE);}
        access.requireCurrent(resource);
        if(!id(access.accountId())||!id(access.sessionId())||!id(access.requestId())||access.securityVersion()<1)throw fail(AUTHORITY_REQUIRED);
        return resource;
    }
    private String read(Access access,UUID site,String operation,Object input) {
        Object resource=physical(access,site);
        try {
            String result=jdbc.queryForObject("SELECT CAST(dispatch.station_sort_read(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
                access.accountId(),access.sessionId(),access.securityVersion(),environment,site,operation,
                JSON.writeValueAsString(ReturnPlanningInput.read(access,resource,environment,operation,input)));
            access.requireCurrent(resource);return result;
        }catch(DataAccessException denied){throw classify(denied);}
    }
    private static <T>T decode(String raw,Class<T> type) {
        if(raw==null||raw.length()>262144)throw fail(SORTING_UNAVAILABLE);
        try{return JSON.readValue(raw,type);}catch(RuntimeException malformed){throw fail(SORTING_UNAVAILABLE);}
    }
    private static void decision(Decision d,UUID site,UUID parcel) {
        if(d==null||!id(d.id())||!id(d.shipmentId())||!id(d.actorId())||!site.equals(d.siteId())
            ||!parcel.equals(d.parcelId())||d.version()<1||d.handlingVersion()!=1||d.decidedAt()==null
            ||!"LOCAL_TEST".equals(d.provenance())||d.bookingDatasetVersion()==null||d.dropOffCode()==null)throw fail(SORTING_UNAVAILABLE);
        StationNetworkRoutes.Route r=d.route();
        if(r==null||!site.equals(r.originSiteId())||!id(r.destinationSiteId())||!id(r.linkId())
            ||r.linkVersion()<1||r.originSiteVersion()<1||r.destinationSiteVersion()<1
            ||r.datasetVersion()==null||r.serviceCode()==null||r.destinationCode()==null||r.effectiveFrom()==null)throw fail(SORTING_UNAVAILABLE);
    }
    private static Result result(String raw,Access access,UUID site,UUID key) {
        Result result=decode(raw,Result.class);
        if(result==null||result.decision()==null||result.receipt()==null)throw fail(SORTING_UNAVAILABLE);
        Decision d=result.decision();Receipt r=result.receipt();decision(d,site,d.parcelId());
        if(!access.accountId().equals(d.actorId())||!key.equals(r.operationId())||!d.id().equals(r.targetId())
            ||r.committedVersion()!=d.version()||!"COMMITTED".equals(r.outcome()))throw fail(SORTING_UNAVAILABLE);
        access.requireHeld(d.parcelId(),d.shipmentId());return result;
    }
    @Override public State current(Access access,UUID site,UUID parcel) {
        if(!id(parcel))throw fail(VALIDATION_FAILED);
        State state=decode(read(access,site,"CURRENT",new ParcelInput(parcel)),State.class);
        if(state==null||state.allocated()&&state.decision()==null)throw fail(SORTING_UNAVAILABLE);
        if(state.decision()!=null){decision(state.decision(),site,parcel);access.requireHeld(parcel,state.decision().shipmentId());}
        return state;
    }
    @Override public History history(Access access,UUID site,UUID parcel,Long before,int limit) {
        if(!id(parcel)||before!=null&&before<1||limit<1||limit>50)throw fail(VALIDATION_FAILED);
        History history=decode(read(access,site,"HISTORY",new HistoryInput(parcel,before,limit)),History.class);
        if(history==null||history.items()==null||history.items().size()>limit)throw fail(SORTING_UNAVAILABLE);
        Long previous=before;
        for(Decision d:history.items()){
            decision(d,site,parcel);if(previous!=null&&d.version()>=previous)throw fail(SORTING_UNAVAILABLE);previous=d.version();
            access.requireHeld(parcel,d.shipmentId());
        }
        if(history.nextBeforeVersion()!=null&&(history.items().isEmpty()||!history.nextBeforeVersion().equals(previous)))throw fail(SORTING_UNAVAILABLE);
        return history;
    }
    @Override public LegState currentLeg(Access access,UUID site,UUID parcel){
        if(!id(parcel))throw fail(VALIDATION_FAILED);
        LegState state=decode(read(access,site,"CURRENT_LEG",new ParcelInput(parcel)),LegState.class);
        if(state==null||state.expectedDecisionVersion()<0||state.expectedDecisionVersion()>9007199254740990L
            ||state.allocated()&&state.decision()==null)throw fail(SORTING_UNAVAILABLE);
        if(state.decision()!=null){decision(state.decision(),site,parcel);
            if(state.decision().version()!=state.expectedDecisionVersion())throw fail(SORTING_UNAVAILABLE);
            access.requireHeld(parcel,state.decision().shipmentId());}
        return state;
    }
    private static RouteReference reference(StationNetworkRoutes.Route route) {
        return new RouteReference(route.destinationSiteId(),route.linkId(),route.linkVersion(),route.originSiteVersion(),route.destinationSiteVersion());
    }
    private static void command(Command c) {
        if(c==null||!id(c.parcelId())||c.handlingVersion()!=1||c.expectedDecisionVersion()<0
            ||c.expectedDecisionVersion()==Long.MAX_VALUE||c.route()==null||!id(c.route().destinationSiteId())||!id(c.route().linkId())
            ||c.route().linkVersion()<1||c.route().originSiteVersion()<1||c.route().destinationSiteVersion()<1
            ||c.expectedDecisionVersion()>0&&c.reason()==null||c.reason()!=null&&(c.reason().isBlank()
              ||!c.reason().equals(c.reason().strip())||c.reason().length()>500||c.reason().chars().anyMatch(Character::isISOControl)))throw fail(VALIDATION_FAILED);
    }
    @Override public Result confirm(Access access,UUID site,UUID key,Command command,Supplier<Facts> resolver) {
        command(command);if(!id(key)||resolver==null)throw fail(VALIDATION_FAILED);
        Object resource=physical(access,site);
        String replay=read(access,site,"REPLAY",new ReplayInput(key,command));
        if(replay!=null){Result value=result(replay,access,site,key);access.requireCurrent(resource);return value;}
        Facts facts=resolver.get();access.requireCurrent(resource);
        if(facts==null||facts.route()==null||!command.parcelId().equals(facts.parcelId())
            ||command.handlingVersion()!=facts.handlingVersion()||!command.route().equals(reference(facts.route())))throw fail(ROUTE_STALE);
        access.requireHeld(facts.parcelId(),facts.shipmentId());
        try {
            String raw=jdbc.queryForObject("SELECT CAST(dispatch.station_sort_confirm(?,?,?,?,?,?,?,?::jsonb,?::jsonb) AS TEXT)",String.class,
                access.accountId(),access.sessionId(),access.securityVersion(),environment,site,key,access.requestId(),
                JSON.writeValueAsString(command),JSON.writeValueAsString(ReturnPlanningInput.bind(access,resource,environment,facts)));
            access.requireCurrent(resource);Result value=result(raw,access,site,key);
            if(!command.parcelId().equals(value.decision().parcelId())||value.decision().version()!=command.expectedDecisionVersion()+1)throw fail(SORTING_UNAVAILABLE);
            return value;
        }catch(DataAccessException denied){throw classify(denied);}
    }
    @Override public Result recover(Access access,UUID site,UUID key) {
        if(!id(key))throw fail(VALIDATION_FAILED);
        return result(read(access,site,"COMMAND",new KeyInput(key)),access,site,key);
    }
    private static Failure classify(DataAccessException failure) {
        Throwable current=failure;String state=null;
        while(current!=null){
            if(current instanceof SQLException sql){
                state=sql.getSQLState();String message=sql.getMessage();
                if(message!=null)for(Code code:Code.values())if(message.matches("(?s).*\\b"+code.name()+"\\b.*"))return fail(code);
            }
            current=current.getCause();
        }
        if(state!=null&&state.startsWith("22"))return fail(VALIDATION_FAILED);
        Failure unavailable=fail(SORTING_UNAVAILABLE);unavailable.initCause(failure);return unavailable;
    }
}
