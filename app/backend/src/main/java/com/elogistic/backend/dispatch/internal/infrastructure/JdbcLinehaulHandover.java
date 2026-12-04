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

/** Closed owning functions on the original native callback transaction. */
public final class JdbcLinehaulHandover implements LinehaulHandover {
    private static final long MAX=9007199254740991L;
    private static final JsonMapper JSON=JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final boolean enabled;
    private record Native(UUID actor,UUID session,long security,UUID request,
                          Consumer<Object> current,boolean courier,UUID site) {}
    private record Query(UUID after,int limit) {}
    private record TripInput(UUID tripId) {}
    private record KeyInput(UUID key) {}
    private record ReplayInput(UUID key,Operation operation,Command command) {}
    private record Replay(Result result,StationNetworkRoutes.Route route) {}
    private record Envelope(Command command,StationSorting.CoverageWindow coverage) {}

    public JdbcLinehaulHandover(DataSource source,boolean enabled,String environment) {
        this.source=Objects.requireNonNull(source);this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        this.environment=environment;
        this.enabled=enabled && Set.of("LOCAL","TEST").contains(Objects.toString(environment,""));
    }
    private static LinehaulPlanning.Failure fail(LinehaulPlanning.Code code){return new LinehaulPlanning.Failure(code);}
    private static boolean id(UUID id){return id!=null && !id.equals(new UUID(0,0));}
    private Object physical() {
        if(!enabled)throw fail(TRANSFER_UNAVAILABLE);
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!(resource instanceof ConnectionHolder holder) || !TransactionSynchronizationManager.isActualTransactionActive()
            || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))
            throw fail(TRANSFER_UNAVAILABLE);
        try {
            if(holder.getConnection().getAutoCommit() || holder.getConnection().getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                throw fail(TRANSFER_UNAVAILABLE);
        } catch(SQLException failure){throw fail(TRANSFER_UNAVAILABLE);}
        return resource;
    }
    private Native ops(OpsAccess access,UUID site) {
        Object resource=physical();
        if(access==null || !id(site))throw fail(VALIDATION_FAILED);
        access.requireCurrent(resource);
        return admitted(new Native(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId(),access::requireCurrent,false,site));
    }
    private Native courier(CourierAccess access) {
        Object resource=physical();if(access==null)throw fail(AUTHORITY_REQUIRED);
        access.requireCurrent(resource);
        return admitted(new Native(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId(),access::requireCurrent,true,null));
    }
    private static Native admitted(Native nativeAccess) {
        if(!id(nativeAccess.actor()) || !id(nativeAccess.session()) || !id(nativeAccess.request()) || nativeAccess.security()<1)
            throw fail(AUTHORITY_REQUIRED);
        return nativeAccess;
    }
    private static void page(UUID after,int limit){if(after!=null&&!id(after) || limit<1 || limit>50)throw fail(VALIDATION_FAILED);}
    private static void command(boolean courier,Operation operation,Command command) {
        if(operation==null || command==null || !id(command.tripId()) || command.expectedVersion()<1 || command.expectedVersion()>=MAX)
            throw fail(VALIDATION_FAILED);
        if(operation==Operation.SCAN) {
            Scan scan=command.scan();
            if(command.checklist()!=null || scan==null || scan.kind()==null || scan.value()==null)throw fail(VALIDATION_FAILED);
            if(scan.kind()==ScanKind.SEAL) {
                try {UUID seal=UUID.fromString(scan.value());if(!id(seal) || !seal.toString().equals(scan.value()))throw fail(VALIDATION_FAILED);}
                catch(IllegalArgumentException invalid){throw fail(VALIDATION_FAILED);}
            } else if(!scan.value().matches("AP-P-[0-9a-f]{32}"))throw fail(VALIDATION_FAILED);
        } else if(command.scan()!=null || (courier
            ? command.checklist()==null || !command.checklist().vehicleChecked() || !command.checklist().loadChecked()
            : command.checklist()!=null))throw fail(VALIDATION_FAILED);
    }
    private String ownerRead(Native a,String operation,Object input) {
        try {
            String payload=JSON.writeValueAsString(input);
            if(a.courier())return jdbc.queryForObject("SELECT CAST(dispatch.courier_linehaul_handover_read(?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
                a.actor(),a.session(),a.security(),environment,operation,payload);
            return jdbc.queryForObject("SELECT CAST(dispatch.linehaul_handover_ops_read(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
                a.actor(),a.session(),a.security(),environment,a.site(),operation,payload);
        } catch(DataAccessException failure){throw JdbcLinehaulPlanning.translate(failure);}
    }
    private String read(Native access,String operation,Object input) {
        Object resource=physical();access.current().accept(resource);
        String raw=ownerRead(access,operation,input);access.current().accept(resource);return raw;
    }
    private static <T>T parse(String raw,Class<T> type) {
        try {return Objects.requireNonNull(JSON.readValue(Objects.requireNonNull(raw),type));}
        catch(RuntimeException failure){throw fail(TRANSFER_UNAVAILABLE);}
    }
    private void stable(Object resource,Native access,String operation,Object input,String original) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){
                // Native callback has ended here. Recheck owner SQL with its originally admitted IDs.
                if(TransactionSynchronizationManager.getResource(source)!=resource || !Objects.equals(original,ownerRead(access,operation,input)))
                    throw fail(AUTHORITY_REQUIRED);
            }
        });
    }
    @Override public Page list(OpsAccess access,UUID site,UUID after,int limit) {
        Native a=ops(access,site);page(after,limit);var query=new Query(after,limit);
        String raw=read(a,"LIST",query);stable(physical(),a,"LIST",query,raw);return parse(raw,Page.class);
    }
    @Override public LinehaulPlanning.CourierPage courierList(CourierAccess access,UUID after,int limit) {
        Native a=courier(access);page(after,limit);var query=new Query(after,limit);
        String raw=read(a,"LIST",query);stable(physical(),a,"LIST",query,raw);return parse(raw,LinehaulPlanning.CourierPage.class);
    }
    private <T>T issued(Native access,String operation,Object input,String fingerprint,
                        Workspace workspace,LinehaulPlanning.Receipt receipt,Function<View,T> work) {
        if(work==null || workspace==null || workspace.trip()==null || workspace.scans()==null)throw fail(TRANSFER_UNAVAILABLE);
        var trip=workspace.trip();
        boolean lifecycle="LIFECYCLE_DETAIL".equals(operation);
        if(lifecycle&&access.courier())throw fail(AUTHORITY_REQUIRED);
        if(!id(trip.id()) || trip.version()<1 || trip.version()>MAX
            || !(lifecycle?Set.of("ASSIGNED","HANDOVER_CONFIRMED","IN_TRANSIT","ARRIVED","RECEIVING","RECEIVED")
                :Set.of("ASSIGNED","HANDOVER_CONFIRMED")).contains(Objects.toString(trip.state(),""))
            || trip.items().isEmpty() || trip.items().size()>200 || trip.assignment()==null
            || trip.assignment().version()<1 || trip.assignment().version()>trip.version())throw fail(TRANSFER_UNAVAILABLE);
        var parcels=new HashSet<UUID>();
        for(var item:trip.items())if(item==null || !id(item.parcelId()) || !id(item.shipmentId()) || !parcels.add(item.parcelId()))throw fail(TRANSFER_UNAVAILABLE);
        if(!parcels.containsAll(workspace.scans().parcelIds())
            || new HashSet<>(workspace.scans().parcelIds()).size()!=workspace.scans().parcelIds().size())throw fail(TRANSFER_UNAVAILABLE);
        if("ASSIGNED".equals(trip.state()) ? workspace.handover()!=null
            : workspace.handover()==null || !id(workspace.handover().movementId())
                || (lifecycle?workspace.handover().tripVersion()!=trip.assignment().version()+1||workspace.handover().tripVersion()>trip.version()
                    :workspace.handover().tripVersion()!=trip.version()) || workspace.handover().confirmedAt()==null
                || !workspace.driverConfirmed() || workspace.canHandover())throw fail(TRANSFER_UNAVAILABLE);
        if(lifecycle){
            int step=List.of("ASSIGNED","HANDOVER_CONFIRMED","IN_TRANSIT","ARRIVED","RECEIVING","RECEIVED").indexOf(trip.state());
            if(step<4?trip.version()!=trip.assignment().version()+step:trip.version()<trip.assignment().version()+4)throw fail(TRANSFER_UNAVAILABLE);
        }
        if(receipt!=null && (!id(receipt.operationId()) || !trip.id().equals(receipt.targetId())
            || receipt.committedVersion()!=trip.version() || !"COMMITTED".equals(receipt.outcome())
            || !(access.courier()?Set.of("HANDOVER_COURIER_SCAN","HANDOVER_COURIER_CONFIRM")
                :Set.of("HANDOVER_OPS_SCAN","HANDOVER_OPS_CONFIRM")).contains(Objects.toString(receipt.operation(),""))))throw fail(TRANSFER_UNAVAILABLE);
        Object resource=physical();Thread thread=Thread.currentThread();boolean[] live={true};
        stable(resource,access,operation,input,fingerprint);
        var view=new View(){
            public void requireCurrent(Object supplied) {
                if(!live[0] || Thread.currentThread()!=thread || supplied!=resource
                    || TransactionSynchronizationManager.getResource(source)!=resource)throw fail(AUTHORITY_REQUIRED);
                access.current().accept(resource);
                if(!Objects.equals(fingerprint,read(access,operation,input)))throw fail(AUTHORITY_REQUIRED);
            }
            private void member(UUID parcel,UUID shipment) {
                requireCurrent(resource);
                if(!id(parcel) || !id(shipment) || workspace.trip().items().stream().noneMatch(i->i.parcelId().equals(parcel)&&i.shipmentId().equals(shipment)))
                    throw fail(RESOURCE_NOT_FOUND);
            }
            public Workspace workspace(){requireCurrent(resource);return workspace;}
            public LinehaulPlanning.Receipt receipt(){requireCurrent(resource);return receipt;}
            public void requireHeld(UUID parcel,UUID shipment) {
                member(parcel,shipment);
                if(lifecycle&&!"ASSIGNED".equals(trip.state()))throw fail(RESOURCE_NOT_FOUND);
                // An immutable receipt can describe an earlier ASSIGNED revision.
                // Present possession always comes from a fresh owning DETAIL check.
                var present=parse(read(access,"DETAIL",new TripInput(trip.id())),Workspace.class);
                if(present==null || present.trip()==null || !trip.id().equals(present.trip().id())
                    || !trip.manifestId().equals(present.trip().manifestId()) || !trip.seal().equals(present.trip().seal())
                    || present.trip().items().stream().noneMatch(i->i.parcelId().equals(parcel)&&i.shipmentId().equals(shipment))
                    || !access.courier() && !"ASSIGNED".equals(present.trip().state()))throw fail(RESOURCE_NOT_FOUND);
            }
            public void requireRecorded(UUID parcel,UUID shipment) {
                member(parcel,shipment);if(receipt==null || access.courier())throw fail(RESOURCE_NOT_FOUND);
            }
            public void requireCommittedOrigin(UUID parcel,UUID shipment) {
                member(parcel,shipment);
                // DETAIL is issued only after the owner proves current origin
                // read authority, immutable movement and exact current source.
                // COMMAND/receipt snapshots cannot supply this distinct proof.
                if(access.courier() || !Set.of("DETAIL","LIFECYCLE_DETAIL").contains(operation) || receipt!=null
                    || workspace.handover()==null || "ASSIGNED".equals(trip.state())
                    || workspace.handover().tripVersion()!=trip.assignment().version()+1
                    || workspace.handover().tripVersion()>trip.version())throw fail(RESOURCE_NOT_FOUND);
            }
        };
        try {T result=work.apply(view);view.requireCurrent(resource);return result;}
        finally {live[0]=false;}
    }
    private <T>T detail(Native access,UUID trip,Function<View,T> work) {
        if(!id(trip) || work==null)throw fail(VALIDATION_FAILED);
        var input=new TripInput(trip);String raw=read(access,"DETAIL",input);
        Workspace workspace=parse(raw,Workspace.class);
        if(workspace==null || workspace.trip()==null || !trip.equals(workspace.trip().id()))throw fail(TRANSFER_UNAVAILABLE);
        return issued(access,"DETAIL",input,raw,workspace,null,work);
    }
    @Override public <T>T detail(OpsAccess a,UUID site,UUID trip,Function<View,T> work){return detail(ops(a,site),trip,work);}
    @Override public <T>T detailLifecycle(OpsAccess a,UUID site,UUID trip,Function<View,T> work){
        if(!id(trip)||work==null)throw fail(VALIDATION_FAILED);var access=ops(a,site);var input=new TripInput(trip);
        String raw=read(access,"LIFECYCLE_DETAIL",input);Workspace workspace=parse(raw,Workspace.class);
        if(workspace==null||workspace.trip()==null||!trip.equals(workspace.trip().id()))throw fail(TRANSFER_UNAVAILABLE);
        return issued(access,"LIFECYCLE_DETAIL",input,raw,workspace,null,work);
    }
    @Override public <T>T courierDetail(CourierAccess a,UUID trip,Function<View,T> work){return detail(courier(a),trip,work);}
    private <T>T recover(Native access,UUID key,Function<View,T> work) {
        if(!id(key) || work==null)throw fail(VALIDATION_FAILED);
        var input=new KeyInput(key);String raw=read(access,"COMMAND",input);Result result=parse(raw,Result.class);
        if(result==null || result.receipt()==null || !key.equals(result.receipt().operationId()))throw fail(TRANSFER_UNAVAILABLE);
        return issued(access,"COMMAND",input,raw,result.workspace(),result.receipt(),work);
    }
    @Override public <T>T recover(OpsAccess a,UUID site,UUID key,Function<View,T> work){return recover(ops(a,site),key,work);}
    @Override public <T>T courierRecover(CourierAccess a,UUID key,Function<View,T> work){return recover(courier(a),key,work);}
    private <T>T command(Native access,UUID key,Operation operation,Command command,
                         Function<StationNetworkRoutes.Route,StationSorting.CoverageWindow> coverage,
                         Function<LinehaulPlanning.Trip,StationSorting.CoverageWindow> sourceCoverage,Function<View,T> work) {
        command(access.courier(),operation,command);
        if(!id(key) || work==null || !access.courier()&&operation==Operation.CONFIRM&&coverage==null&&sourceCoverage==null)throw fail(VALIDATION_FAILED);
        Replay replay=parse(read(access,"REPLAY",new ReplayInput(key,operation,command)),Replay.class);
        if(replay==null)throw fail(TRANSFER_UNAVAILABLE);
        Result result=replay.result();
        if(result==null) {
            StationSorting.CoverageWindow window=null;
            if(!access.courier() && operation==Operation.CONFIRM) {
                if(replay.route()==null)throw fail(TRANSFER_UNAVAILABLE);
                if(sourceCoverage==null)window=coverage.apply(replay.route());
                else {
                    var current=parse(read(access,"DETAIL",new TripInput(command.tripId())),Workspace.class);
                    if(current.trip()==null||!command.tripId().equals(current.trip().id())
                        ||command.expectedVersion()!=current.trip().version()||!"ASSIGNED".equals(current.trip().state())
                        ||!access.site().equals(current.trip().route().originSiteId())||!replay.route().equals(current.trip().route()))throw fail(PRECONDITION_STALE);
                    window=sourceCoverage.apply(current.trip());
                }
                if(window==null)throw fail(ROUTE_STALE);
            }
            Object resource=physical();access.current().accept(resource);
            try {
                String body=JSON.writeValueAsString(new Envelope(command,window));String raw;
                if(access.courier())raw=jdbc.queryForObject("SELECT CAST(dispatch.courier_linehaul_handover_command(?,?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
                    access.actor(),access.session(),access.security(),environment,key,access.request(),operation.name(),body);
                else raw=jdbc.queryForObject("SELECT CAST(dispatch.linehaul_handover_ops_command(?,?,?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
                    access.actor(),access.session(),access.security(),environment,access.site(),key,access.request(),operation.name(),body);
                access.current().accept(resource);result=parse(raw,Result.class);
            } catch(DataAccessException failure){throw JdbcLinehaulPlanning.translate(failure);}
        }
        if(result==null || result.receipt()==null || !key.equals(result.receipt().operationId())
            || !command.tripId().equals(result.receipt().targetId()))throw fail(TRANSFER_UNAVAILABLE);
        // Recovery may set replayed=true. Preserve the actual command receipt while checking
        // the immutable owner recovery snapshot, never fabricate another operation key.
        var original=new KeyInput(key);String recovery=read(access,"COMMAND",original);
        Result persisted=parse(recovery,Result.class);
        if(persisted==null || persisted.receipt()==null || !Objects.equals(result.workspace(),persisted.workspace()))throw fail(TRANSFER_UNAVAILABLE);
        var receipt=result.receipt();
        var comparable=new LinehaulPlanning.Receipt(receipt.operationId(),receipt.targetId(),receipt.operation(),
            receipt.committedVersion(),receipt.outcome(),persisted.receipt().replayed());
        if(!comparable.equals(persisted.receipt()))throw fail(TRANSFER_UNAVAILABLE);
        return issued(access,"COMMAND",original,recovery,result.workspace(),result.receipt(),work);
    }
    @Override public <T>T command(OpsAccess access,UUID site,UUID key,Operation operation,Command input,
                                  Function<StationNetworkRoutes.Route,StationSorting.CoverageWindow> coverage,Function<View,T> work) {
        return command(ops(access,site),key,operation,input,coverage,null,work);
    }
    @Override public <T>T commandWithSource(OpsAccess access,UUID site,UUID key,Operation operation,Command input,
        Function<LinehaulPlanning.Trip,StationSorting.CoverageWindow> coverage,Function<View,T> work){
        if(coverage==null)throw fail(VALIDATION_FAILED);
        return command(ops(access,site),key,operation,input,null,coverage,work);
    }
    @Override public <T>T courierCommand(CourierAccess access,UUID key,Operation operation,Command input,Function<View,T> work) {
        return command(courier(access),key,operation,input,null,null,work);
    }
}
