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

/** Two approved owning functions, existing native resource, no direct table DML. */
public final class JdbcLinehaulTransport implements LinehaulTransport {
    private static final long MAX=9007199254740991L;
    private static final Set<String> STATES=Set.of("ASSIGNED","HANDOVER_CONFIRMED","IN_TRANSIT","ARRIVED","RECEIVING","RECEIVED");
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private final DataSource source;private final JdbcTemplate jdbc;private final boolean enabled;private final String environment;
    private record Physical(Object holder,Connection connection) {}
    private record Native(UUID actor,UUID session,long security,UUID request,Consumer<Object> current) {}
    private record Query(UUID after,int limit) {}
    private record TripInput(UUID tripId) {}
    private record KeyInput(UUID key) {}
    private record ReplayInput(UUID key,Operation operation,Command command) {}
    private record Replay(Result result) {}
    private record RoutedReplayInput(UUID key,Operation operation,RoutedCommand command) {}
    private record RoutedReplay(RoutedResult result) {}
    public JdbcLinehaulTransport(DataSource source,boolean enabled,String environment){
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        this.environment=environment;this.enabled=enabled&&Set.of("LOCAL","TEST").contains(Objects.toString(environment,""));
    }
    private static LinehaulPlanning.Failure fail(LinehaulPlanning.Code code){return new LinehaulPlanning.Failure(code);}
    private static boolean id(UUID id){return id!=null&&!id.equals(new UUID(0,0));}
    private Physical physical(){
        if(!enabled)throw fail(TRANSFER_UNAVAILABLE);
        Object holder=TransactionSynchronizationManager.getResource(source);
        if(!(holder instanceof ConnectionHolder connection)||!TransactionSynchronizationManager.isActualTransactionActive()
            ||!TransactionSynchronizationManager.isSynchronizationActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))throw fail(TRANSFER_UNAVAILABLE);
        try{var c=connection.getConnection();if(c.getAutoCommit()||c.isReadOnly()||c.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw fail(TRANSFER_UNAVAILABLE);return new Physical(holder,c);}
        catch(SQLException failure){throw fail(TRANSFER_UNAVAILABLE);}
    }
    private void same(Physical expected){var current=physical();if(current.holder()!=expected.holder()||current.connection()!=expected.connection())throw fail(AUTHORITY_REQUIRED);}
    private Native admitted(Access access){
        var resource=physical();if(access==null)throw fail(AUTHORITY_REQUIRED);access.requireCurrent(resource.holder());
        var value=new Native(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId(),access::requireCurrent);
        if(!id(value.actor())||!id(value.session())||!id(value.request())||value.security()<1)throw fail(AUTHORITY_REQUIRED);return value;
    }
    private String owner(Native actor,String mode,Object input){
        try{return jdbc.queryForObject("SELECT CAST(dispatch.linehaul_transport_read(?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
            actor.actor(),actor.session(),actor.security(),environment,mode,JSON.writeValueAsString(input));}
        catch(DataAccessException failure){throw JdbcLinehaulPlanning.translate(failure);}
    }
    private String read(Native actor,String mode,Object input){var p=physical();actor.current().accept(p.holder());String value=owner(actor,mode,input);same(p);actor.current().accept(p.holder());return value;}
    private static <T>T parse(String value,Class<T> type){try{return Objects.requireNonNull(JSON.readValue(Objects.requireNonNull(value),type));}catch(RuntimeException error){throw fail(TRANSFER_UNAVAILABLE);}}
    private void stable(Physical resource,Native actor,String mode,Object input,String value){
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){same(resource);if(!Objects.equals(value,owner(actor,mode,input)))throw fail(AUTHORITY_REQUIRED);}
        });
    }
    private static void valid(Workspace w){
        if(w==null||!"LINEHAUL_TRANSPORT_1".equals(w.schemaVersion())||w.trip()==null||!id(w.trip().id())
            ||w.trip().version()<1||w.trip().version()>MAX||!STATES.contains(Objects.toString(w.trip().state(),""))
            ||w.trip().assignment()==null||!id(w.trip().assignment().id())||!id(w.trip().assignment().driverId())
            ||w.trip().assignment().version()<1||w.trip().assignment().version()>w.trip().version()
            ||w.trip().route()==null||!id(w.trip().route().originSiteId())||!id(w.trip().route().destinationSiteId())
            ||w.trip().seal()==null||!id(w.trip().seal().id())||w.trip().items().isEmpty()||w.trip().items().size()>200)throw fail(TRANSFER_UNAVAILABLE);
        var ids=new HashSet<UUID>();for(var item:w.trip().items())if(item==null||!id(item.parcelId())||!id(item.shipmentId())||!ids.add(item.parcelId()))throw fail(TRANSFER_UNAVAILABLE);
        if(new HashSet<>(w.courierHeldParcelIds()).size()!=w.courierHeldParcelIds().size()||!ids.containsAll(w.courierHeldParcelIds()))throw fail(TRANSFER_UNAVAILABLE);
        boolean assigned=w.trip().state().equals("ASSIGNED"),handover=w.trip().state().equals("HANDOVER_CONFIRMED"),transit=w.trip().state().equals("IN_TRANSIT");
        if(assigned?(w.handoverId()!=null||w.departure()!=null||w.arrival()!=null):!id(w.handoverId()))throw fail(TRANSFER_UNAVAILABLE);
        if(assigned&&!w.courierHeldParcelIds().isEmpty()||handover&&(w.departure()!=null||w.arrival()!=null)||!assigned&&!handover&&w.departure()==null)throw fail(TRANSFER_UNAVAILABLE);
        if((handover||transit||w.trip().state().equals("ARRIVED"))&&w.courierHeldParcelIds().size()!=ids.size()
            ||w.trip().state().equals("RECEIVED")&&!w.courierHeldParcelIds().isEmpty()
            ||w.trip().state().equals("RECEIVING")&&(w.courierHeldParcelIds().isEmpty()||w.courierHeldParcelIds().size()==ids.size()))throw fail(TRANSFER_UNAVAILABLE);
        if(transit&&w.arrival()!=null||!assigned&&!handover&&!transit&&w.arrival()==null)throw fail(TRANSFER_UNAVAILABLE);
        if(w.departure()!=null)event(w.departure(),Operation.DEPART,w,null);
        if(w.arrival()!=null)event(w.arrival(),Operation.ARRIVE,w,w.departure());
        if(w.canDepart()&&(!handover||w.courierHeldParcelIds().size()!=ids.size())||w.canArrive()&&!transit)throw fail(TRANSFER_UNAVAILABLE);
    }
    private static void event(Event e,Operation kind,Workspace w,Event departure){
        if(!id(e.id())||e.operation()!=kind||e.tripVersion()<1||e.tripVersion()>w.trip().version()||e.occurredAt()==null||!w.handoverId().equals(e.handoverId())
            ||(kind==Operation.DEPART?e.departureEventId()!=null:departure==null||!departure.id().equals(e.departureEventId())||e.tripVersion()<=departure.tripVersion()||e.occurredAt().isBefore(departure.occurredAt())))throw fail(TRANSFER_UNAVAILABLE);
    }
    private <T>T issued(Native actor,String mode,Object input,String raw,Workspace workspace,LinehaulPlanning.Receipt receipt,Function<View,T> work){
        return issued(actor,mode,input,raw,workspace,receipt,null,work);
    }
    private <T>T issued(Native actor,String mode,Object input,String raw,Workspace workspace,LinehaulPlanning.Receipt receipt,RoutedWorkspace routed,Function<View,T> work){
        valid(workspace);if(work==null)throw fail(VALIDATION_FAILED);if(!actor.actor().equals(workspace.trip().assignment().driverId()))throw fail(TRANSFER_UNAVAILABLE);
        if(receipt!=null&&(!id(receipt.operationId())||!workspace.trip().id().equals(receipt.targetId())||receipt.committedVersion()!=workspace.trip().version()
            ||!Set.of("TRANSPORT_DEPART","TRANSPORT_ARRIVE").contains(Objects.toString(receipt.operation(),""))||!"COMMITTED".equals(receipt.outcome())))throw fail(TRANSFER_UNAVAILABLE);
        var resource=physical();stable(resource,actor,mode,input,raw);Thread thread=Thread.currentThread();boolean[] live={true};
        var view=new RoutedView(){
            public void requireCurrent(Object supplied){if(!live[0]||Thread.currentThread()!=thread||supplied!=resource.holder())throw fail(AUTHORITY_REQUIRED);same(resource);actor.current().accept(supplied);if(!Objects.equals(raw,read(actor,mode,input)))throw fail(AUTHORITY_REQUIRED);}
            public Workspace workspace(){requireCurrent(resource.holder());return workspace;}
            public RoutedWorkspace routedWorkspace(){requireCurrent(resource.holder());if(routed==null)throw fail(TRANSFER_UNAVAILABLE);return routed;}
            public LinehaulPlanning.Receipt receipt(){requireCurrent(resource.holder());return receipt;}
            public void requireExpected(UUID parcel,UUID shipment){requireCurrent(resource.holder());if(!id(parcel)||!id(shipment)||workspace.trip().items().stream().noneMatch(i->i.parcelId().equals(parcel)&&i.shipmentId().equals(shipment)))throw fail(RESOURCE_NOT_FOUND);}
            public void requireHeld(UUID parcel,UUID shipment){requireExpected(parcel,shipment);var present=routed==null?parse(read(actor,"DETAIL",new TripInput(workspace.trip().id())),Workspace.class):JdbcLinehaulTransport.routedWorkspace(read(actor,"DETAIL_ROUTING_2",new TripInput(workspace.trip().id())),workspace.trip().id()).workspace();valid(present);if(!workspace.trip().id().equals(present.trip().id())||!workspace.trip().manifestId().equals(present.trip().manifestId())||!workspace.trip().seal().equals(present.trip().seal())
                    ||present.trip().items().stream().noneMatch(i->i.parcelId().equals(parcel)&&i.shipmentId().equals(shipment))||!present.courierHeldParcelIds().contains(parcel))throw fail(RESOURCE_NOT_FOUND);}
        };
        try{T value=work.apply(view);view.requireCurrent(resource.holder());return value;}finally{live[0]=false;}
    }
    @Override public LinehaulPlanning.CourierPage list(Access access,UUID after,int limit){
        var actor=admitted(access);if(after!=null&&!id(after)||limit<1||limit>50)throw fail(VALIDATION_FAILED);var input=new Query(after,limit);String raw=read(actor,"LIST",input);stable(physical(),actor,"LIST",input,raw);return parse(raw,LinehaulPlanning.CourierPage.class);
    }
    @Override public <T>T detail(Access access,UUID trip,Function<View,T> work){
        var actor=admitted(access);if(!id(trip)||work==null)throw fail(VALIDATION_FAILED);var input=new TripInput(trip);String raw=read(actor,"DETAIL",input);var w=parse(raw,Workspace.class);valid(w);if(!trip.equals(w.trip().id()))throw fail(TRANSFER_UNAVAILABLE);return issued(actor,"DETAIL",input,raw,w,null,work);
    }
    @Override public <T>T recover(Access access,UUID key,Function<View,T> work){
        var actor=admitted(access);if(!id(key)||work==null)throw fail(VALIDATION_FAILED);var input=new KeyInput(key);String raw=read(actor,"COMMAND",input);var r=parse(raw,Result.class);if(r.receipt()==null||!key.equals(r.receipt().operationId()))throw fail(TRANSFER_UNAVAILABLE);return issued(actor,"COMMAND",input,raw,r.workspace(),r.receipt(),work);
    }
    @Override public <T>T command(Access access,UUID key,Operation operation,Command command,Function<View,T> work){
        var actor=admitted(access);if(!id(key)||operation==null||command==null||!id(command.tripId())||command.expectedVersion()<1||command.expectedVersion()>=MAX||work==null)throw fail(VALIDATION_FAILED);
        var check=new ReplayInput(key,operation,command);var replay=parse(read(actor,"REPLAY",check),Replay.class);var r=replay.result();
        if(r==null){
            try{String raw=jdbc.queryForObject("SELECT CAST(dispatch.linehaul_transport_command(?,?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,actor.actor(),actor.session(),actor.security(),environment,key,actor.request(),operation.name(),JSON.writeValueAsString(command));r=parse(raw,Result.class);}
            catch(DataAccessException failure){throw JdbcLinehaulPlanning.translate(failure);}
        }
        if(r.receipt()==null||!key.equals(r.receipt().operationId())||!command.tripId().equals(r.receipt().targetId())||!("TRANSPORT_"+operation.name()).equals(r.receipt().operation()))throw fail(TRANSFER_UNAVAILABLE);
        var input=new KeyInput(key);String persisted=read(actor,"COMMAND",input);var stored=parse(persisted,Result.class);
        var a=r.receipt();var b=stored.receipt();if(b==null||!Objects.equals(r.workspace(),stored.workspace())||!new LinehaulPlanning.Receipt(a.operationId(),a.targetId(),a.operation(),a.committedVersion(),a.outcome(),b.replayed()).equals(b))throw fail(TRANSFER_UNAVAILABLE);
        return issued(actor,"COMMAND",input,persisted,r.workspace(),r.receipt(),work);
    }
    private static RoutedWorkspace routedWorkspace(String raw,UUID expected){
        var value=LinehaulRouteProjection.parse(raw,RoutedWorkspace.class);
        if(!"LINEHAUL_TRANSPORT_ROUTING_2".equals(value.schemaVersion())||value.trip()==null||!Objects.equals(expected,value.trip().id()))throw fail(TRANSFER_UNAVAILABLE);
        valid(value.workspace());
        LinehaulRouteProjection.detail(JSON.writeValueAsString(new LinehaulPlanning.RoutedTrip("LINEHAUL_TRIP_ROUTING_2",value.trip(),value.effectiveRoute())),expected);
        phaseRoute(value,value.departure(),value.departureRoute(),"IN_TRANSIT");phaseRoute(value,value.arrival(),value.arrivalRoute(),"ARRIVED");
        return value;
    }
    private static void phaseRoute(RoutedWorkspace w,Event event,LinehaulEffectiveRoute route,String state){
        if(event==null){if(route!=null)throw fail(TRANSFER_UNAVAILABLE);return;}
        if(route==null||route.tripVersion()!=event.tripVersion())throw fail(TRANSFER_UNAVAILABLE);
        var t=w.trip();var summary=new LinehaulPlanning.Summary(t.id(),t.code(),event.tripVersion(),state,t.manifestId(),t.manifestVersion(),t.route(),t.assignment(),t.createdAt(),event.occurredAt(),t.seal().id(),t.items().size());
        LinehaulRouteProjection.page(JSON.writeValueAsString(new LinehaulPlanning.RoutedPage("LINEHAUL_TRIP_PAGE_ROUTING_2",List.of(new LinehaulPlanning.RoutedSummary(summary,route)),1,null)),null,1);
    }
    private <T>T routedIssued(Native actor,String mode,Object input,String raw,RoutedWorkspace workspace,LinehaulPlanning.Receipt receipt,Function<RoutedView,T> work){
        if(work==null)throw fail(VALIDATION_FAILED);routedWorkspace(JSON.writeValueAsString(workspace),workspace.trip().id());
        return issued(actor,mode,input,raw,workspace.workspace(),receipt,workspace,v->work.apply((RoutedView)v));
    }
    @Override public LinehaulPlanning.RoutedPage routedList(Access access,UUID after,int limit){
        var actor=admitted(access);if(after!=null&&!id(after)||limit<1||limit>50)throw fail(VALIDATION_FAILED);var input=new Query(after,limit);String raw=read(actor,"LIST_ROUTING_2",input);
        var page=LinehaulRouteProjection.parse(raw,LinehaulPlanning.RoutedPage.class);if(!"LINEHAUL_TRANSPORT_PAGE_ROUTING_2".equals(page.schemaVersion()))throw fail(TRANSFER_UNAVAILABLE);
        LinehaulRouteProjection.page(JSON.writeValueAsString(new LinehaulPlanning.RoutedPage("LINEHAUL_TRIP_PAGE_ROUTING_2",page.items(),page.total(),page.nextAfter())),after,limit);
        stable(physical(),actor,"LIST_ROUTING_2",input,raw);return page;
    }
    @Override public <T>T routedDetail(Access access,UUID trip,Function<RoutedView,T> work){
        var actor=admitted(access);if(!id(trip)||work==null)throw fail(VALIDATION_FAILED);var input=new TripInput(trip);String raw=read(actor,"DETAIL_ROUTING_2",input);
        return routedIssued(actor,"DETAIL_ROUTING_2",input,raw,routedWorkspace(raw,trip),null,work);
    }
    @Override public <T>T routedRecover(Access access,UUID key,Function<RoutedView,T> work){
        var actor=admitted(access);if(!id(key)||work==null)throw fail(VALIDATION_FAILED);var input=new KeyInput(key);String raw=read(actor,"COMMAND_ROUTING_2",input);var result=LinehaulRouteProjection.parse(raw,RoutedResult.class);
        if(result.receipt()==null||!key.equals(result.receipt().operationId()))throw fail(TRANSFER_UNAVAILABLE);
        return routedIssued(actor,"COMMAND_ROUTING_2",input,raw,result.workspace(),result.receipt(),work);
    }
    @Override public <T>T routedCommand(Access access,UUID key,Operation operation,RoutedCommand command,Function<RoutedView,T> work){
        var actor=admitted(access);if(!id(key)||operation==null||command==null||!id(command.tripId())||command.expectedVersion()<1||command.expectedVersion()>=MAX||work==null||command.routing()==null)throw fail(VALIDATION_FAILED);
        var ref=command.routing();if(ref.routeVersion()<0||ref.routeVersion()>MAX||(ref.routeVersion()==0?ref.routeRevisionId()!=null:!id(ref.routeRevisionId())))throw fail(VALIDATION_FAILED);
        var check=new RoutedReplayInput(key,operation,command);var replay=LinehaulRouteProjection.parse(read(actor,"REPLAY_ROUTING_2",check),RoutedReplay.class);var result=replay.result();
        if(result==null){
            try{String raw=jdbc.queryForObject("SELECT CAST(dispatch.linehaul_transport_command(?,?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,actor.actor(),actor.session(),actor.security(),environment,key,actor.request(),operation.name()+"_ROUTING_2",JSON.writeValueAsString(command));result=LinehaulRouteProjection.parse(raw,RoutedResult.class);}
            catch(DataAccessException failure){throw JdbcLinehaulPlanning.translate(failure);}
        }
        if(result.receipt()==null||!key.equals(result.receipt().operationId())||!command.tripId().equals(result.receipt().targetId())||!("TRANSPORT_"+operation.name()).equals(result.receipt().operation()))throw fail(TRANSFER_UNAVAILABLE);
        var input=new KeyInput(key);String persisted=read(actor,"COMMAND_ROUTING_2",input);var stored=LinehaulRouteProjection.parse(persisted,RoutedResult.class);var a=result.receipt();var b=stored.receipt();
        if(b==null||!Objects.equals(result.workspace(),stored.workspace())||!new LinehaulPlanning.Receipt(a.operationId(),a.targetId(),a.operation(),a.committedVersion(),a.outcome(),b.replayed()).equals(b))throw fail(TRANSFER_UNAVAILABLE);
        return routedIssued(actor,"COMMAND_ROUTING_2",input,persisted,result.workspace(),result.receipt(),work);
    }

}
