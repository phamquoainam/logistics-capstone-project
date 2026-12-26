package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import java.sql.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;

/** Exactly three closed owner functions, original native callback connection, no private table SQL. */
public final class JdbcLinehaulPlanning implements LinehaulPlanning {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private final DataSource source;private final JdbcTemplate jdbc;private final boolean enabled;private final String environment;
    public JdbcLinehaulPlanning(DataSource source,boolean enabled,String environment){
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.environment=environment;
        this.enabled=enabled&&Set.of("LOCAL","TEST").contains(Objects.toString(environment,""));
    }
    private record Query(UUID after,int limit) {}
    private record ListInput(UUID after,String code,UUID driverId,int limit) {}
    private record DetailInput(UUID tripId) {}
    private record DriverInput(UUID after,int limit,UUID manifestId) {}
    private record KeyInput(UUID key) {}
    private record ReplayInput(Command command,UUID key,String operation) {}
    private record Meta(Result result,StationNetworkRoutes.Route route) {}
    private record Envelope(Command command,StationSorting.CoverageWindow coverage) {}
    private static Failure fail(Code code){return new Failure(code);}
    private static boolean id(UUID id){return id!=null&&!id.equals(new UUID(0,0));}
    private static void page(UUID after,int limit){if(after!=null&&!id(after)||limit<1||limit>50)throw fail(VALIDATION_FAILED);}
    private Object physical(){
        if(!enabled)throw fail(TRANSFER_UNAVAILABLE);Object resource=TransactionSynchronizationManager.getResource(source);
        if(!(resource instanceof ConnectionHolder holder)||!TransactionSynchronizationManager.isActualTransactionActive()
            ||TransactionSynchronizationManager.isCurrentTransactionReadOnly()||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))throw fail(TRANSFER_UNAVAILABLE);
        try{if(holder.getConnection().getAutoCommit()||holder.getConnection().getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw fail(TRANSFER_UNAVAILABLE);}catch(SQLException unavailable){throw fail(TRANSFER_UNAVAILABLE);}return resource;
    }
    private Object ops(OpsAccess access,UUID site){if(!enabled)throw fail(TRANSFER_UNAVAILABLE);if(access==null||!id(site))throw fail(VALIDATION_FAILED);Object resource=physical();
        access.requireCurrent(resource);if(!id(access.accountId())||!id(access.sessionId())||!id(access.requestId())||access.securityVersion()<1)throw fail(AUTHORITY_REQUIRED);return resource;}
    private Object courier(CourierAccess access){if(!enabled)throw fail(TRANSFER_UNAVAILABLE);if(access==null)throw fail(AUTHORITY_REQUIRED);Object resource=physical();
        access.requireCurrent(resource);if(!id(access.accountId())||!id(access.sessionId())||!id(access.requestId())||access.securityVersion()<1)throw fail(AUTHORITY_REQUIRED);return resource;}
    private String read(OpsAccess access,UUID site,String operation,Object input){Object resource=ops(access,site);
        Object selected=ReturnPlanningInput.read(access,resource,environment,operation,input);
        String raw=readBound(access.accountId(),access.sessionId(),access.securityVersion(),site,operation,selected);
        access.requireCurrent(resource);return raw;
    }
    private String readBound(UUID actor,UUID session,long auth,UUID site,String operation,Object input){try{
        return jdbc.queryForObject("SELECT CAST(dispatch.linehaul_trip_read(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
            actor,session,auth,environment,site,operation,JSON.writeValueAsString(input));
    }catch(DataAccessException failure){throw translate(failure);}}
    private String nativeRead(CourierAccess access,String operation,Object input){Object resource=courier(access);try{
        String raw=jdbc.queryForObject("SELECT CAST(dispatch.courier_linehaul_trip_read(?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
            access.accountId(),access.sessionId(),access.securityVersion(),environment,operation,JSON.writeValueAsString(input));access.requireCurrent(resource);return raw;
    }catch(DataAccessException failure){throw translate(failure);}}
    private static <T>T parse(String raw,Class<T> type){try{if(raw==null)throw fail(TRANSFER_UNAVAILABLE);return JSON.readValue(raw,type);}catch(RuntimeException failure){throw fail(TRANSFER_UNAVAILABLE);}}
    private void same(Object resource,Connection connection,Thread thread){
        if(Thread.currentThread()!=thread||physical()!=resource||!(resource instanceof ConnectionHolder holder)||holder.getConnection()!=connection)throw fail(AUTHORITY_REQUIRED);
    }
    private void stable(Object resource,String original,Supplier<String> fresh){
        Connection connection=((ConnectionHolder)resource).getConnection();Thread thread=Thread.currentThread();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){same(resource,connection,thread);if(!Objects.equals(original,fresh.get()))throw fail(AUTHORITY_REQUIRED);}
        });
    }
    // Native admission's opaque callback has ended at beforeCommit. Recheck owner SQL using the
    // originally admitted IDs/resource; do not call a no-longer-live public Access callback there.
    private <T>T readStable(OpsAccess access,UUID site,String op,Object input,Class<T> type){Object resource=ops(access,site);
        UUID actor=access.accountId(),session=access.sessionId();long auth=access.securityVersion();
        Object selected=ReturnPlanningInput.read(access,resource,environment,op,input);
        String raw=readBound(actor,session,auth,site,op,selected);access.requireCurrent(resource);
        stable(resource,raw,()->readBound(actor,session,auth,site,op,selected));return parse(raw,type);}
    public Page list(OpsAccess a,UUID site,String code,UUID driver,UUID after,int limit){page(after,limit);if(code!=null&&(code.isBlank()||code.length()>80||!code.equals(code.trim()))||driver!=null&&!id(driver))throw fail(VALIDATION_FAILED);return readStable(a,site,"LIST",new ListInput(after,code,driver,limit),Page.class);}
    public Trip detail(OpsAccess a,UUID site,UUID trip){if(!id(trip))throw fail(VALIDATION_FAILED);return readStable(a,site,"DETAIL",new DetailInput(trip),Trip.class);}
    public EligiblePage eligible(OpsAccess a,UUID site,UUID after,int limit){page(after,limit);return readStable(a,site,"ELIGIBLE",new Query(after,limit),EligiblePage.class);}
    public Drivers drivers(OpsAccess a,UUID site,UUID manifest,UUID after,int limit){page(after,limit);if(!id(manifest))throw fail(VALIDATION_FAILED);return readStable(a,site,"DRIVERS",new DriverInput(after,limit,manifest),Drivers.class);}
    public Result recover(OpsAccess a,UUID site,UUID key){if(!id(key))throw fail(VALIDATION_FAILED);return readStable(a,site,"COMMAND",new KeyInput(key),Result.class);}
    private <T>T recorded(OpsAccess access,UUID site,UUID key,Result result,Function<RecordedView,T> work){
        if(work==null||result==null||result.trip()==null||result.receipt()==null||!key.equals(result.receipt().operationId()))throw fail(TRANSFER_UNAVAILABLE);
        Object resource=ops(access,site);var input=new KeyInput(key);String raw=read(access,site,"COMMAND",input);var persisted=parse(raw,Result.class);
        if(persisted==null||persisted.receipt()==null||!result.trip().equals(persisted.trip()))throw fail(TRANSFER_UNAVAILABLE);
        var receipt=result.receipt();var same=new Receipt(receipt.operationId(),receipt.targetId(),receipt.operation(),receipt.committedVersion(),receipt.outcome(),persisted.receipt().replayed());
        if(!same.equals(persisted.receipt())||!result.trip().id().equals(receipt.targetId())||receipt.committedVersion()!=result.trip().version()
            ||!Set.of("TRIP_CREATE","TRIP_REASSIGN").contains(receipt.operation()))throw fail(TRANSFER_UNAVAILABLE);
        // Register the existing owner-bound beforeCommit check while the admission is live.
        readStable(access,site,"COMMAND",input,Result.class);
        boolean[] live={true};Thread thread=Thread.currentThread();
        var view=new RecordedView(){
            public Result result(){requireCurrent(resource);return result;}
            public void requireCurrent(Object supplied){
                if(!live[0]||Thread.currentThread()!=thread||supplied!=resource||TransactionSynchronizationManager.getResource(source)!=resource)throw fail(AUTHORITY_REQUIRED);
                access.requireCurrent(resource);if(!raw.equals(read(access,site,"COMMAND",input)))throw fail(AUTHORITY_REQUIRED);
            }
            public void requireRecorded(UUID parcel,UUID shipment){
                requireCurrent(resource);if(!id(parcel)||!id(shipment)||result.trip().items().stream().noneMatch(i->i.parcelId().equals(parcel)&&i.shipmentId().equals(shipment)))throw fail(RESOURCE_NOT_FOUND);
            }
        };
        try{T value=work.apply(view);view.requireCurrent(resource);return value;}finally{live[0]=false;}
    }
    @Override public <T>T recover(OpsAccess access,UUID site,UUID key,Function<RecordedView,T> work){return recorded(access,site,key,recover(access,site,key),work);}
    @Override public <T>T command(OpsAccess access,UUID site,UUID key,String operation,Command input,
        Function<StationNetworkRoutes.Route,StationSorting.CoverageWindow> coverage,Function<RecordedView,T> work){
        return recorded(access,site,key,command(access,site,key,operation,input,coverage),work);
    }
    @Override public <T>T reassignWithSource(OpsAccess access,UUID site,UUID key,Command input,
        Function<ReassignmentView,StationSorting.CoverageWindow> coverage,Function<RecordedView,T> work){
        if(coverage==null||work==null)throw fail(VALIDATION_FAILED);
        return recorded(access,site,key,command(access,site,key,"REASSIGN",input,route->{
            Object resource=ops(access,site);Connection connection=((ConnectionHolder)resource).getConnection();Thread thread=Thread.currentThread();
            var query=new DetailInput(input.tripId());String raw=read(access,site,"DETAIL",query);Trip snapshot=parse(raw,Trip.class);
            if(!input.tripId().equals(snapshot.id())||input.expectedVersion()!=snapshot.version())throw fail(PRECONDITION_STALE);
            if(!route.equals(snapshot.route()))throw fail(ROUTE_STALE);
            boolean[] live={true};
            var view=new ReassignmentView(){
                public Trip trip(){requireCurrent(resource);return snapshot;}
                public void requireCurrent(Object actual){
                    if(!live[0]||actual!=resource)throw fail(AUTHORITY_REQUIRED);same(resource,connection,thread);access.requireCurrent(resource);
                    if(!raw.equals(read(access,site,"DETAIL",query)))throw fail(PRECONDITION_STALE);
                }
            };
            // This pre-write proof must not retain the old assignment/version as a
            // transaction-wide DETAIL check after the intended mutation.
            try{StationSorting.CoverageWindow window=coverage.apply(view);view.requireCurrent(resource);return window;}
            finally{live[0]=false;}
        }),work);
    }
    private static void command(String operation,Command c){if(c==null||!Set.of("CREATE","REASSIGN").contains(Objects.toString(operation,""))||!id(c.driverId())||c.expectedVersion()<0||c.expectedVersion()>=9007199254740991L
        ||(operation.equals("CREATE")?(c.tripId()!=null||c.expectedVersion()!=0||!id(c.manifestId())||!id(c.sealId())||c.manifestVersion()<1||c.manifestVersion()>9007199254740991L):(!id(c.tripId())||c.expectedVersion()<1||c.manifestId()!=null||c.sealId()!=null||c.manifestVersion()!=0)))throw fail(VALIDATION_FAILED);}
    public Result command(OpsAccess a,UUID site,UUID key,String operation,Command c,Function<StationNetworkRoutes.Route,StationSorting.CoverageWindow> coverage){
        command(operation,c);if(!id(key)||coverage==null)throw fail(VALIDATION_FAILED);Object resource=ops(a,site);
        Meta meta=parse(read(a,site,"REPLAY",new ReplayInput(c,key,operation)),Meta.class);if(meta.result()!=null)return meta.result();
        if(meta.route()==null)throw fail(TRANSFER_UNAVAILABLE);StationSorting.CoverageWindow window=coverage.apply(meta.route());if(window==null)throw fail(ROUTE_STALE);
        a.requireCurrent(resource);try{String raw=jdbc.queryForObject("SELECT CAST(dispatch.linehaul_trip_command(?,?,?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
            a.accountId(),a.sessionId(),a.securityVersion(),environment,site,key,a.requestId(),operation,JSON.writeValueAsString(ReturnPlanningInput.bind(a,resource,environment,new Envelope(c,window))));
            a.requireCurrent(resource);return parse(raw,Result.class);
        }catch(DataAccessException failure){throw translate(failure);}
    }
    public CourierPage courierList(CourierAccess a,UUID after,int limit){page(after,limit);Object resource=courier(a);UUID actor=a.accountId(),session=a.sessionId();long auth=a.securityVersion();var input=new Query(after,limit);String raw=nativeRead(a,"LIST",input);
        stable(resource,raw,()->nativeBound(actor,session,auth,"LIST",input));return parse(raw,CourierPage.class);}
    private String nativeBound(UUID actor,UUID session,long auth,String op,Object input){try{return jdbc.queryForObject("SELECT CAST(dispatch.courier_linehaul_trip_read(?,?,?,?,?,?::jsonb) AS TEXT)",String.class,actor,session,auth,environment,op,JSON.writeValueAsString(input));}catch(DataAccessException failure){throw translate(failure);}}
    public <T>T courierDetail(CourierAccess a,UUID trip,Function<TripView,T> work){if(!id(trip)||work==null)throw fail(VALIDATION_FAILED);
        Object resource=courier(a);UUID actor=a.accountId(),session=a.sessionId();long auth=a.securityVersion();var input=new DetailInput(trip);String raw=nativeRead(a,"DETAIL",input);Trip snapshot=parse(raw,Trip.class);
        stable(resource,raw,()->nativeBound(actor,session,auth,"DETAIL",input));boolean[] live={true};Thread owner=Thread.currentThread();
        var view=new TripView(){
            public Trip trip(){requireCurrent(resource);return snapshot;}
            public void requireCurrent(Object current){if(!live[0]||Thread.currentThread()!=owner||current!=resource||TransactionSynchronizationManager.getResource(source)!=resource)throw fail(AUTHORITY_REQUIRED);a.requireCurrent(resource);
                if(!raw.equals(nativeRead(a,"DETAIL",input)))throw fail(AUTHORITY_REQUIRED);}
            public void requireHeld(UUID parcel,UUID shipment){requireCurrent(resource);if(snapshot.items().stream().noneMatch(item->item.parcelId().equals(parcel)&&item.shipmentId().equals(shipment)))throw fail(RESOURCE_NOT_FOUND);}
        };
        try{return work.apply(view);}finally{live[0]=false;}
    }
    private record RoutedNative(UUID actor,UUID session,long security,UUID request) {}
    private Object routedPhysical(){
        Object resource=physical();var c=((ConnectionHolder)resource).getConnection();
        try{if(!TransactionSynchronizationManager.isSynchronizationActive()||c.isReadOnly()||(c.getMetaData()==null||!"PostgreSQL".equals(c.getMetaData().getDatabaseProductName())))throw fail(TRANSFER_UNAVAILABLE);}
        catch(SQLException unavailable){throw fail(TRANSFER_UNAVAILABLE);}return resource;
    }
    private RoutedNative routedNative(CourierAccess access,Object resource){
        if(courier(access)!=resource)throw fail(AUTHORITY_REQUIRED);
        return new RoutedNative(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId());
    }
    private String routedRead(RoutedNative nativeActor,String operation,Object input){
        try{return nativeBound(nativeActor.actor(),nativeActor.session(),nativeActor.security(),operation,input);}
        catch(Failure failure){
            // A closed internally validated new-mode request rejected by an older
            // catalogue is unavailable, never a client validation error or empty feed.
            if(failure.code()==VALIDATION_FAILED)throw fail(TRANSFER_UNAVAILABLE);throw failure;
        }
    }
    private void routedStable(Object resource,Connection connection,RoutedNative actor,String operation,Object input,String raw){
        Thread thread=Thread.currentThread();same(resource,connection,thread);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){same(resource,connection,thread);if(routedPhysical()!=resource)throw fail(AUTHORITY_REQUIRED);
                if(!raw.equals(routedRead(actor,operation,input)))throw fail(PRECONDITION_STALE);}
        });
    }
    @Override public RoutedPage courierRoutedList(CourierAccess access,UUID after,int limit){
        page(after,limit);Object resource=routedPhysical();var actor=routedNative(access,resource);var connection=((ConnectionHolder)resource).getConnection();var input=new Query(after,limit);
        String raw=routedRead(actor,"LIST_ROUTING_2",input);var result=LinehaulRouteProjection.page(raw,after,limit);
        if(!actor.equals(routedNative(access,resource)))throw fail(AUTHORITY_REQUIRED);
        if(result.items().stream().anyMatch(i->!actor.actor().equals(i.trip().assignment().driverId())))throw fail(AUTHORITY_REQUIRED);
        routedStable(resource,connection,actor,"LIST_ROUTING_2",input,raw);return result;
    }
    @Override public <T>T courierRoutedDetail(CourierAccess access,UUID trip,Function<RoutedTripView,T> work){
        if(!id(trip)||work==null)throw fail(VALIDATION_FAILED);Object resource=routedPhysical();var actor=routedNative(access,resource);
        var connection=((ConnectionHolder)resource).getConnection();var input=new DetailInput(trip);String raw=routedRead(actor,"DETAIL_ROUTING_2",input);var snapshot=LinehaulRouteProjection.detail(raw,trip);
        if(!actor.actor().equals(snapshot.trip().assignment().driverId()))throw fail(AUTHORITY_REQUIRED);
        routedStable(resource,connection,actor,"DETAIL_ROUTING_2",input,raw);Thread thread=Thread.currentThread();boolean[] live={true};
        var view=new RoutedTripView(){
            public RoutedTrip routedTrip(){requireCurrent(resource);return snapshot;}
            public void requireCurrent(Object current){
                if(!live[0]||current!=resource||Thread.currentThread()!=thread)throw fail(AUTHORITY_REQUIRED);
                same(resource,connection,thread);if(routedPhysical()!=resource||!actor.equals(routedNative(access,resource)))throw fail(AUTHORITY_REQUIRED);
                if(!raw.equals(routedRead(actor,"DETAIL_ROUTING_2",input)))throw fail(PRECONDITION_STALE);
            }
            public void requireExpected(UUID parcel,UUID shipment){requireCurrent(resource);
                if(!id(parcel)||!id(shipment)||snapshot.trip().items().stream().noneMatch(i->i.parcelId().equals(parcel)&&i.shipmentId().equals(shipment)))throw fail(RESOURCE_NOT_FOUND);}
        };
        try{T result=work.apply(view);view.requireCurrent(resource);return result;}finally{live[0]=false;}
    }
    static boolean courierKeyCollision(SQLException sql){
        String first=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");
        // Same-site collisions hit the original receipt PK before the additive
        // global Courier index. Both mean this original command key is already
        // committed; unrelated unique violations remain unavailable.
        return "23505".equals(sql.getSQLState())&&Set.of(
            "ERROR: duplicate key value violates unique constraint \"linehaul_incident_courier_operation_key\"",
            "ERROR: duplicate key value violates unique constraint \"station_command_receipt_pkey\"").contains(first);
    }
    public static Failure translate(DataAccessException failure){for(Throwable cause=failure;cause!=null;cause=cause.getCause())if(cause instanceof SQLException sql){
        String first=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");for(Code code:Code.values())if(first.equals("ERROR: "+code.name()))return fail(code);
        if(courierKeyCollision(sql))return fail(IDEMPOTENCY_CONFLICT);
        if(Set.of("22P02","22003","22007","22008").contains(Objects.toString(sql.getSQLState(),"")))return fail(VALIDATION_FAILED);
    }Failure unavailable=fail(TRANSFER_UNAVAILABLE);unavailable.initCause(failure);return unavailable;}
}
