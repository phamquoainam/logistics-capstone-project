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

/** Exact destination native actor; all persisted facts remain in the two owning
 * functions. Historical receipt membership never implies present possession. */
public final class JdbcLinehaulReceiving implements LinehaulReceiving {
    private static final long MAX=9007199254740991L;
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final boolean enabled;
    private record Physical(Object holder,Connection connection) {}
    private record Native(UUID actor,UUID session,long security,UUID request,UUID site,Consumer<Object> current) {}
    private record Query(UUID after,int limit) {}
    private record TripInput(UUID tripId) {}
    private record KeyInput(UUID key) {}
    private record ReplayInput(UUID key,Operation operation,Command command) {}
    private record Replay(Result result) {}
    private record RoutedReplayInput(UUID key,Operation operation,RoutedCommand command) {}
    private record RoutedReplay(RoutedResult result) {}

    public JdbcLinehaulReceiving(DataSource source,boolean enabled,String environment) {
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        this.environment=environment;this.enabled=enabled&&Set.of("LOCAL","TEST").contains(Objects.toString(environment,""));
    }
    private static LinehaulPlanning.Failure fail(LinehaulPlanning.Code code){return new LinehaulPlanning.Failure(code);}
    private static boolean id(UUID id){return id!=null&&!id.equals(new UUID(0,0));}
    private static boolean version(long value){return value>0&&value<=MAX;}
    private Physical physical() {
        if(!enabled)throw fail(TRANSFER_UNAVAILABLE);
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!(resource instanceof ConnectionHolder holder)||!TransactionSynchronizationManager.isActualTransactionActive()
            ||!TransactionSynchronizationManager.isSynchronizationActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))throw fail(TRANSFER_UNAVAILABLE);
        try {
            var connection=holder.getConnection();
            if(connection.getAutoCommit()||connection.isReadOnly()||connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw fail(TRANSFER_UNAVAILABLE);
            return new Physical(resource,connection);
        }catch(SQLException error){throw fail(TRANSFER_UNAVAILABLE);}
    }
    private void same(Physical expected){var current=physical();if(current.holder()!=expected.holder()||current.connection()!=expected.connection())throw fail(AUTHORITY_REQUIRED);}
    private Native admitted(Access access,UUID site) {
        var resource=physical();if(access==null)throw fail(AUTHORITY_REQUIRED);if(!id(site))throw fail(VALIDATION_FAILED);
        access.requireCurrent(resource.holder());
        var actor=new Native(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId(),site,access::requireCurrent);
        if(!id(actor.actor())||!id(actor.session())||!id(actor.request())||!version(actor.security()))throw fail(AUTHORITY_REQUIRED);
        return actor;
    }
    private String owner(Native actor,String mode,Object input) {
        try{return jdbc.queryForObject("SELECT CAST(dispatch.linehaul_receiving_read(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
            actor.actor(),actor.session(),actor.security(),environment,actor.site(),mode,JSON.writeValueAsString(input));}
        catch(DataAccessException error){throw JdbcLinehaulPlanning.translate(error);}
    }
    private String read(Native actor,String mode,Object input) {
        var resource=physical();actor.current().accept(resource.holder());String value=owner(actor,mode,input);
        same(resource);actor.current().accept(resource.holder());return value;
    }
    private static <T>T parse(String raw,Class<T> type){try{return Objects.requireNonNull(JSON.readValue(Objects.requireNonNull(raw),type));}catch(RuntimeException error){throw fail(TRANSFER_UNAVAILABLE);}}
    private void stable(Physical resource,Native actor,String mode,Object input,String raw) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){same(resource);if(!Objects.equals(raw,owner(actor,mode,input)))throw fail(AUTHORITY_REQUIRED);}
        });
    }
    private static Set<UUID> ids(List<UUID> values,Set<UUID> expected) {
        if(values==null||values.size()>200)throw fail(TRANSFER_UNAVAILABLE);
        var unique=new HashSet<UUID>();for(var value:values)if(!id(value)||!expected.contains(value)||!unique.add(value))throw fail(TRANSFER_UNAVAILABLE);
        return unique;
    }
    private static void valid(Workspace workspace,UUID site){valid(workspace,site,false);}
    private static void valid(Workspace workspace,UUID site,boolean routed) {
        if(workspace==null||!"LINEHAUL_RECEIVING_1".equals(workspace.schemaVersion())||!site.equals(workspace.destinationSiteId()))throw fail(TRANSFER_UNAVAILABLE);
        var trip=workspace.trip();var arrival=workspace.arrival();
        if(trip==null||!id(trip.id())||!version(trip.version())||!Set.of("ARRIVED","RECEIVING","RECEIVED").contains(Objects.toString(trip.state(),""))
            ||trip.assignment()==null||!id(trip.assignment().id())||!id(trip.assignment().driverId())||!version(trip.assignment().version())||trip.assignment().version()>trip.version()
            ||trip.route()==null||!routed&&!site.equals(trip.route().destinationSiteId())
            ||trip.seal()==null||!id(trip.seal().id())||trip.items().isEmpty()||trip.items().size()>200
            ||arrival==null||!id(arrival.id())||arrival.operation()!=LinehaulTransport.Operation.ARRIVE||!id(arrival.handoverId())||!id(arrival.departureEventId())
            ||arrival.occurredAt()==null||!version(arrival.tripVersion())||arrival.tripVersion()>trip.version())throw fail(TRANSFER_UNAVAILABLE);
        var bindings=new HashMap<UUID,UUID>();
        for(var item:trip.items())if(item==null||!id(item.parcelId())||!id(item.shipmentId())||bindings.put(item.parcelId(),item.shipmentId())!=null)throw fail(TRANSFER_UNAVAILABLE);
        var expected=bindings.keySet();var r=workspace.reconciliation();if(r==null)throw fail(TRANSFER_UNAVAILABLE);
        var remaining=ids(r.remainingParcelIds(),expected);var valid=ids(r.validScannedParcelIds(),remaining);
        var missing=ids(r.missingParcelIds(),remaining);var damaged=ids(r.damagedParcelIds(),remaining);
        if(!Collections.disjoint(valid,missing)||!Collections.disjoint(valid,damaged)||!Collections.disjoint(missing,damaged))throw fail(TRANSFER_UNAVAILABLE);
        var classified=new HashSet<>(valid);classified.addAll(missing);classified.addAll(damaged);
        if(!classified.equals(remaining)||workspace.canConfirm()&&(!r.sealVerified()||valid.isEmpty()))throw fail(TRANSFER_UNAVAILABLE);
        if(workspace.scans().size()>1000||r.discrepancies().size()>1000||workspace.receivingReceipts().size()>200
            ||r.extraLocators().size()>200||new HashSet<>(r.extraLocators()).size()!=r.extraLocators().size()
            ||r.extraLocators().stream().anyMatch(x->x==null||x.isBlank()||x.length()>160))throw fail(TRANSFER_UNAVAILABLE);
        var scans=new HashMap<UUID,ObservedScan>();
        var observedValid=new HashSet<UUID>();boolean observedSeal=false;
        for(var scan:workspace.scans()) {
            if(scan==null||!id(scan.id())||scan.kind()==null||scan.classification()==null||scan.value()==null||scan.value().isBlank()||scan.value().length()>160||scan.observedAt()==null||scans.put(scan.id(),scan)!=null)throw fail(TRANSFER_UNAVAILABLE);
            if(scan.kind()==ScanKind.SEAL) {
                if(scan.parcelId()!=null||!Set.of(Classification.MATCHED,Classification.SEAL_MISMATCH).contains(scan.classification()))throw fail(TRANSFER_UNAVAILABLE);
                observedSeal|=scan.classification()==Classification.MATCHED;
            } else if(scan.classification()==Classification.MATCHED||scan.classification()==Classification.ALREADY_RECEIVED) {
                if(!id(scan.parcelId())||!expected.contains(scan.parcelId()))throw fail(TRANSFER_UNAVAILABLE);
                if(scan.classification()==Classification.MATCHED)observedValid.add(scan.parcelId());
            } else if(scan.classification()!=Classification.EXTRA||scan.parcelId()!=null)throw fail(TRANSFER_UNAVAILABLE);
        }
        if(!observedValid.containsAll(valid)||r.sealVerified()&&!observedSeal)throw fail(TRANSFER_UNAVAILABLE);
        var received=new HashSet<UUID>();var receiptIds=new HashSet<UUID>();var movements=new HashSet<UUID>();
        // After ARRIVE only a confirmation advances the trip. Every revision
        // up to this snapshot must be backed by one distinct receipt.
        if (trip.version() - arrival.tripVersion() != workspace.receivingReceipts().size()) throw fail(TRANSFER_UNAVAILABLE);
        var confirmedVersions = new HashSet<Long>();
        for(var receipt:workspace.receivingReceipts()) {
            if(receipt==null||!id(receipt.id())||!receiptIds.add(receipt.id())||!id(receipt.movementId())||!movements.add(receipt.movementId())||!arrival.id().equals(receipt.arrivalId())
                ||!version(receipt.tripVersion())||receipt.tripVersion()<=arrival.tripVersion()||receipt.tripVersion()>trip.version()
                ||!confirmedVersions.add(receipt.tripVersion())||receipt.confirmedAt()==null||receipt.confirmedAt().isBefore(arrival.occurredAt())
                ||receipt.items().isEmpty()||receipt.items().size()>200)throw fail(TRANSFER_UNAVAILABLE);
            for(var item:receipt.items()) {
                var scan=item==null?null:scans.get(item.scanId());
                if(item==null||!Objects.equals(bindings.get(item.parcelId()),item.shipmentId())||!received.add(item.parcelId())
                    ||scan==null||scan.kind()!=ScanKind.PARCEL||scan.classification()!=Classification.MATCHED||!item.parcelId().equals(scan.parcelId())||scan.observedAt().isAfter(receipt.confirmedAt())
                    ||!version(item.previousCustodyVersion())||!version(item.currentCustodyVersion())||item.previousCustodyVersion()+1!=item.currentCustodyVersion())throw fail(TRANSFER_UNAVAILABLE);
            }
        }
        if(!Collections.disjoint(received,remaining)){throw fail(TRANSFER_UNAVAILABLE);}
        var all=new HashSet<>(remaining);all.addAll(received);if(!all.equals(expected))throw fail(TRANSFER_UNAVAILABLE);
        ids(workspace.destinationHeldParcelIds(),received);
        if(trip.state().equals("ARRIVED")&&!received.isEmpty()||trip.state().equals("RECEIVING")&&(received.isEmpty()||remaining.isEmpty())||trip.state().equals("RECEIVED")&&!remaining.isEmpty())throw fail(TRANSFER_UNAVAILABLE);
        var discrepancyIds=new HashSet<UUID>();
        for(var discrepancy:r.discrepancies())if(discrepancy==null||!id(discrepancy.id())||!discrepancyIds.add(discrepancy.id())||discrepancy.kind()==null||!"OPEN".equals(discrepancy.state())||discrepancy.recordedAt()==null
            ||(discrepancy.kind()==DiscrepancyKind.EXTRA?discrepancy.parcelId()!=null||discrepancy.extraLocator()==null||discrepancy.extraLocator().isBlank():discrepancy.extraLocator()!=null||
                (discrepancy.kind()==DiscrepancyKind.SEAL_MISMATCH?discrepancy.parcelId()!=null:!id(discrepancy.parcelId())||!expected.contains(discrepancy.parcelId()))))throw fail(TRANSFER_UNAVAILABLE);
    }
    private static void command(Operation operation,Command input) {
        if(operation==null||input==null||!id(input.tripId())||!version(input.expectedVersion())||input.expectedVersion()==MAX)throw fail(VALIDATION_FAILED);
        if(operation==Operation.SCAN) {
            if(input.scan()==null||input.scan().kind()==null||input.scan().value()==null||input.scan().value().isBlank()||!input.scan().value().equals(input.scan().value().trim())||input.scan().value().length()>160
                ||input.scanIds()!=null||input.damagedParcelIds()!=null)throw fail(VALIDATION_FAILED);
        }else {
            if(input.scan()!=null||input.scanIds()==null||input.scanIds().size()>201||input.scanIds().stream().anyMatch(x->!id(x))||new HashSet<>(input.scanIds()).size()!=input.scanIds().size())throw fail(VALIDATION_FAILED);
            if(operation==Operation.RECONCILE) {
                if(input.damagedParcelIds()==null||input.damagedParcelIds().size()>200||input.damagedParcelIds().stream().anyMatch(x->!id(x))||new HashSet<>(input.damagedParcelIds()).size()!=input.damagedParcelIds().size())throw fail(VALIDATION_FAILED);
            }else if(input.scanIds().isEmpty()||input.damagedParcelIds()!=null)throw fail(VALIDATION_FAILED);
        }
    }
    private <T>T issued(Native actor,String mode,Object input,String raw,Workspace workspace,LinehaulPlanning.Receipt receipt,Function<View,T> work) {
        return issued(actor,mode,input,raw,workspace,receipt,null,work);
    }
    private <T>T issued(Native actor,String mode,Object input,String raw,Workspace workspace,LinehaulPlanning.Receipt receipt,RoutedWorkspace routed,Function<View,T> work) {
        valid(workspace,actor.site(),routed!=null);if(work==null)throw fail(VALIDATION_FAILED);
        if(receipt!=null&&(!id(receipt.operationId())||!workspace.trip().id().equals(receipt.targetId())||receipt.committedVersion()!=workspace.trip().version()
            ||!Set.of("RECEIVING_SCAN","RECEIVING_RECONCILE","RECEIVING_CONFIRM").contains(Objects.toString(receipt.operation(),""))||!"COMMITTED".equals(receipt.outcome())))throw fail(TRANSFER_UNAVAILABLE);
        var resource=physical();stable(resource,actor,mode,input,raw);var thread=Thread.currentThread();boolean[] live={true};
        var view=new RoutedView(){
            public void requireCurrent(Object supplied){if(!live[0]||Thread.currentThread()!=thread||supplied!=resource.holder())throw fail(AUTHORITY_REQUIRED);same(resource);actor.current().accept(supplied);if(!Objects.equals(raw,read(actor,mode,input)))throw fail(AUTHORITY_REQUIRED);}
            public Workspace workspace(){requireCurrent(resource.holder());return workspace;}
            public RoutedWorkspace routedWorkspace(){requireCurrent(resource.holder());if(routed==null)throw fail(TRANSFER_UNAVAILABLE);return routed;}
            public LinehaulPlanning.Receipt receipt(){requireCurrent(resource.holder());return receipt;}
            public void requireExpected(UUID parcel,UUID shipment){requireCurrent(resource.holder());if(!id(parcel)||!id(shipment)||workspace.trip().items().stream().noneMatch(i->i.parcelId().equals(parcel)&&i.shipmentId().equals(shipment)))throw fail(RESOURCE_NOT_FOUND);}
            public void requireHeld(UUID parcel,UUID shipment) {
                requireExpected(parcel,shipment);var current=routed==null?parse(read(actor,"DETAIL",new TripInput(workspace.trip().id())),Workspace.class):JdbcLinehaulReceiving.routedWorkspace(read(actor,"DETAIL_ROUTING_2",new TripInput(workspace.trip().id())),actor.site(),workspace.trip().id()).workspace();valid(current,actor.site(),routed!=null);
                if(!workspace.trip().id().equals(current.trip().id())||!workspace.trip().manifestId().equals(current.trip().manifestId())||!workspace.trip().seal().equals(current.trip().seal())
                    ||current.trip().items().stream().noneMatch(i->i.parcelId().equals(parcel)&&i.shipmentId().equals(shipment))||!current.destinationHeldParcelIds().contains(parcel))throw fail(RESOURCE_NOT_FOUND);
            }
            public void requireRecorded(UUID parcel,UUID shipment) {
                requireExpected(parcel,shipment);
                if(receipt==null||!"RECEIVING_CONFIRM".equals(receipt.operation())||workspace.receivingReceipts().stream().filter(r->r.tripVersion()==receipt.committedVersion()).flatMap(r->r.items().stream())
                    .noneMatch(i->i.parcelId().equals(parcel)&&i.shipmentId().equals(shipment)))throw fail(RESOURCE_NOT_FOUND);
            }
        };
        try{T result=work.apply(view);view.requireCurrent(resource.holder());return result;}finally{live[0]=false;}
    }
    @Override public Page list(Access access,UUID site,UUID after,int limit) {
        var actor=admitted(access,site);if(after!=null&&!id(after)||limit<1||limit>50)throw fail(VALIDATION_FAILED);
        var input=new Query(after,limit);String raw=read(actor,"LIST",input);var page=parse(raw,Page.class);
        if(!site.equals(page.siteId())||page.total()<page.items().size()||page.items().size()>limit||page.nextAfter()!=null&&!id(page.nextAfter()))throw fail(TRANSFER_UNAVAILABLE);
        stable(physical(),actor,"LIST",input,raw);return page;
    }
    @Override public <T>T detail(Access access,UUID site,UUID trip,Function<View,T> work) {
        var actor=admitted(access,site);if(!id(trip)||work==null)throw fail(VALIDATION_FAILED);
        var input=new TripInput(trip);String raw=read(actor,"DETAIL",input);var workspace=parse(raw,Workspace.class);valid(workspace,site);
        if(!trip.equals(workspace.trip().id()))throw fail(TRANSFER_UNAVAILABLE);return issued(actor,"DETAIL",input,raw,workspace,null,work);
    }
    @Override public <T>T recover(Access access,UUID site,UUID key,Function<View,T> work) {
        var actor=admitted(access,site);if(!id(key)||work==null)throw fail(VALIDATION_FAILED);
        var input=new KeyInput(key);String raw=read(actor,"COMMAND",input);var result=parse(raw,Result.class);
        if(result.receipt()==null||!key.equals(result.receipt().operationId()))throw fail(TRANSFER_UNAVAILABLE);
        return issued(actor,"COMMAND",input,raw,result.workspace(),result.receipt(),work);
    }
    @Override public <T>T command(Access access,UUID site,UUID key,Operation operation,Command input,Function<View,T> work) {
        var actor=admitted(access,site);if(!id(key)||work==null)throw fail(VALIDATION_FAILED);command(operation,input);
        var replay=parse(read(actor,"REPLAY",new ReplayInput(key,operation,input)),Replay.class);var result=replay.result();
        if(result==null) {
            try{String raw=jdbc.queryForObject("SELECT CAST(dispatch.linehaul_receiving_command(?,?,?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
                actor.actor(),actor.session(),actor.security(),environment,site,key,actor.request(),operation.name(),JSON.writeValueAsString(input));result=parse(raw,Result.class);}
            catch(DataAccessException error){throw JdbcLinehaulPlanning.translate(error);}
        }
        if(result.receipt()==null||!key.equals(result.receipt().operationId())||!input.tripId().equals(result.receipt().targetId())||!("RECEIVING_"+operation.name()).equals(result.receipt().operation()))throw fail(TRANSFER_UNAVAILABLE);
        var keyInput=new KeyInput(key);String raw=read(actor,"COMMAND",keyInput);var stored=parse(raw,Result.class);
        var a=result.receipt();var b=stored.receipt();
        if(b==null||!Objects.equals(result.workspace(),stored.workspace())||!new LinehaulPlanning.Receipt(a.operationId(),a.targetId(),a.operation(),a.committedVersion(),a.outcome(),b.replayed()).equals(b))throw fail(TRANSFER_UNAVAILABLE);
        return issued(actor,"COMMAND",keyInput,raw,result.workspace(),result.receipt(),work);
    }

    private static RoutedWorkspace routedWorkspace(String raw,UUID site,UUID expected){
        var w=LinehaulRouteProjection.parse(raw,RoutedWorkspace.class);
        if(!"LINEHAUL_RECEIVING_ROUTING_2".equals(w.schemaVersion())||w.trip()==null||!Objects.equals(expected,w.trip().id()))throw fail(TRANSFER_UNAVAILABLE);
        valid(w.workspace(),site,true);
        LinehaulRouteProjection.detail(JSON.writeValueAsString(new LinehaulPlanning.RoutedTrip("LINEHAUL_TRIP_ROUTING_2",w.trip(),w.effectiveRoute())),expected);
        var arrival=w.arrival();var route=w.arrivalRoute();var t=w.trip();
        if(route==null||route.tripVersion()!=arrival.tripVersion()||!site.equals(w.effectiveRoute().effectiveLeg().destinationSiteId()))throw fail(TRANSFER_UNAVAILABLE);
        var summary=new LinehaulPlanning.Summary(t.id(),t.code(),arrival.tripVersion(),"ARRIVED",t.manifestId(),t.manifestVersion(),t.route(),t.assignment(),t.createdAt(),arrival.occurredAt(),t.seal().id(),t.items().size());
        LinehaulRouteProjection.page(JSON.writeValueAsString(new LinehaulPlanning.RoutedPage("LINEHAUL_TRIP_PAGE_ROUTING_2",List.of(new LinehaulPlanning.RoutedSummary(summary,route)),1,null)),null,1);
        // An approved reroute after ARRIVE is forbidden: current and captured arrival
        // must name the same routing revision, while their Trip versions may differ.
        if(route.routeVersion()!=w.effectiveRoute().routeVersion()||!Objects.equals(route.routeRevisionId(),w.effectiveRoute().routeRevisionId())
            ||!route.effectiveLeg().equals(w.effectiveRoute().effectiveLeg())||!route.continuations().equals(w.effectiveRoute().continuations()))throw fail(TRANSFER_UNAVAILABLE);
        return w;
    }
    private <T>T routedIssued(Native actor,String mode,Object input,String raw,RoutedWorkspace workspace,LinehaulPlanning.Receipt receipt,Function<RoutedView,T> work){
        if(work==null)throw fail(VALIDATION_FAILED);if(workspace==null||workspace.trip()==null)throw fail(TRANSFER_UNAVAILABLE);routedWorkspace(JSON.writeValueAsString(workspace),actor.site(),workspace.trip().id());
        return issued(actor,mode,input,raw,workspace.workspace(),receipt,workspace,v->work.apply((RoutedView)v));
    }
    @Override public RoutedPage routedList(Access access,UUID site,UUID after,int limit){
        var actor=admitted(access,site);if(after!=null&&!id(after)||limit<1||limit>50)throw fail(VALIDATION_FAILED);
        var input=new Query(after,limit);String raw=read(actor,"LIST_ROUTING_2",input);var page=LinehaulRouteProjection.parse(raw,RoutedPage.class);
        if(!"LINEHAUL_RECEIVING_PAGE_ROUTING_2".equals(page.schemaVersion())||!site.equals(page.siteId()))throw fail(TRANSFER_UNAVAILABLE);
        LinehaulRouteProjection.page(JSON.writeValueAsString(new LinehaulPlanning.RoutedPage("LINEHAUL_TRIP_PAGE_ROUTING_2",page.items(),page.total(),page.nextAfter())),after,limit);
        for(var item:page.items())if(!site.equals(item.effectiveRoute().effectiveLeg().destinationSiteId()))throw fail(TRANSFER_UNAVAILABLE);
        stable(physical(),actor,"LIST_ROUTING_2",input,raw);return page;
    }
    @Override public <T>T routedDetail(Access access,UUID site,UUID trip,Function<RoutedView,T> work){
        var actor=admitted(access,site);if(!id(trip)||work==null)throw fail(VALIDATION_FAILED);var input=new TripInput(trip);String raw=read(actor,"DETAIL_ROUTING_2",input);
        return routedIssued(actor,"DETAIL_ROUTING_2",input,raw,routedWorkspace(raw,site,trip),null,work);
    }
    @Override public <T>T routedRecover(Access access,UUID site,UUID key,Function<RoutedView,T> work){
        var actor=admitted(access,site);if(!id(key)||work==null)throw fail(VALIDATION_FAILED);var input=new KeyInput(key);String raw=read(actor,"COMMAND_ROUTING_2",input);var result=LinehaulRouteProjection.parse(raw,RoutedResult.class);
        if(result.receipt()==null||!key.equals(result.receipt().operationId()))throw fail(TRANSFER_UNAVAILABLE);
        return routedIssued(actor,"COMMAND_ROUTING_2",input,raw,result.workspace(),result.receipt(),work);
    }
    @Override public <T>T routedCommand(Access access,UUID site,UUID key,Operation operation,RoutedCommand input,Function<RoutedView,T> work){
        var actor=admitted(access,site);if(!id(key)||input==null||work==null)throw fail(VALIDATION_FAILED);command(operation,input.command());
        var ref=input.routing();if(ref==null||ref.routeVersion()<0||ref.routeVersion()>MAX||(ref.routeVersion()==0?ref.routeRevisionId()!=null:!id(ref.routeRevisionId())))throw fail(VALIDATION_FAILED);
        var replay=LinehaulRouteProjection.parse(read(actor,"REPLAY_ROUTING_2",new RoutedReplayInput(key,operation,input)),RoutedReplay.class);var result=replay.result();
        if(result==null){
            try{String raw=jdbc.queryForObject("SELECT CAST(dispatch.linehaul_receiving_command(?,?,?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
                actor.actor(),actor.session(),actor.security(),environment,site,key,actor.request(),operation.name()+"_ROUTING_2",JSON.writeValueAsString(input));result=LinehaulRouteProjection.parse(raw,RoutedResult.class);}
            catch(DataAccessException error){throw JdbcLinehaulPlanning.translate(error);}
        }
        if(result.receipt()==null||!key.equals(result.receipt().operationId())||!input.tripId().equals(result.receipt().targetId())||!("RECEIVING_"+operation.name()).equals(result.receipt().operation()))throw fail(TRANSFER_UNAVAILABLE);
        var keyInput=new KeyInput(key);String raw=read(actor,"COMMAND_ROUTING_2",keyInput);var stored=LinehaulRouteProjection.parse(raw,RoutedResult.class);var a=result.receipt();var b=stored.receipt();
        if(b==null||!Objects.equals(result.workspace(),stored.workspace())||!new LinehaulPlanning.Receipt(a.operationId(),a.targetId(),a.operation(),a.committedVersion(),a.outcome(),b.replayed()).equals(b))throw fail(TRANSFER_UNAVAILABLE);
        return routedIssued(actor,"COMMAND_ROUTING_2",keyInput,raw,result.workspace(),result.receipt(),work);
    }
}
