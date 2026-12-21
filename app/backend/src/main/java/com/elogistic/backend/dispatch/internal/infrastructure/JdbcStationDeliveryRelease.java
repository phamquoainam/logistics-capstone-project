package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.sql.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.dispatch.api.StationDeliveryRelease.Code.*;

/** Original native transaction only. Public capabilities expire with the callback;
 * private synchronization retains native SQL admission and expected NEW custody,
 * never an escaped old held/Orders/assignment capability. */
public final class JdbcStationDeliveryRelease implements StationDeliveryRelease,ReleasedDeliveryAssignments {
    private static final JsonMapper JSON=JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final BooleanSupplier enabled;
    private record Physical(ConnectionHolder holder,Connection connection,Thread thread) {}
    private record Native(UUID actor,UUID session,long security,UUID request,UUID site,Side side,Consumer<Object> current) {}
    private record AssignmentInput(UUID assignmentId) {}
    private record ReleasedInput(UUID assignmentId,long assignmentVersion,UUID parcelId,UUID shipmentId) {}
    private record ReleasedSnapshot(ReleasedDeliveryAssignments.Snapshot snapshot,String authorityFingerprint) {}
    private record FlatCommand(UUID assignmentId,long expectedVersion,String barcode,UUID parcelId,UUID shipmentId,Boolean loadChecked) {}
    private record ReplayInput(UUID key,Operation operation,FlatCommand command) {}
    private record Envelope(Result result) {}
    private record Snapshot(Load load,List<DestinationDeliveryFacts.Page> physical,String authorityFingerprint,Workspace workspace) {
        private Snapshot { physical=List.copyOf(physical); }
    }
    public JdbcStationDeliveryRelease(DataSource source,String environment,BooleanSupplier enabled) {
        this.source=Objects.requireNonNull(source);this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        this.environment=environment;this.enabled=Objects.requireNonNull(enabled);
    }
    private static Failure fail(Code code){return new Failure(code);}
    private static void id(UUID value){if(value==null||value.equals(new UUID(0,0)))throw fail(VALIDATION_FAILED);}
    private Physical physical() {
        if(!Set.of("LOCAL","TEST").contains(Objects.toString(environment,""))||!enabled.getAsBoolean())throw fail(RELEASE_UNAVAILABLE);
        if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.isSynchronizationActive()
            ||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))throw fail(RELEASE_UNAVAILABLE);
        try {
            Connection connection=holder.getConnection();
            if(connection.getAutoCommit()||connection.isReadOnly()||connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw fail(RELEASE_UNAVAILABLE);
            return new Physical(holder,connection,Thread.currentThread());
        }catch(SQLException failure){throw fail(RELEASE_UNAVAILABLE);}
    }
    private void same(Physical captured) {
        if(Thread.currentThread()!=captured.thread()||TransactionSynchronizationManager.getResource(source)!=captured.holder())throw fail(AUTHORITY_REQUIRED);
        var now=physical();
        if(now.holder()!=captured.holder()||now.connection()!=captured.connection()||now.thread()!=captured.thread())throw fail(AUTHORITY_REQUIRED);
    }
    private Native nativeOps(OpsAccess access,UUID site,Physical resource) {
        if(access==null)throw fail(AUTHORITY_REQUIRED);id(site);access.requireCurrent(resource.holder());
        return admitted(new Native(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId(),site,Side.OPS,access::requireCurrent));
    }
    private Native nativeCourier(StationDeliveryRelease.CourierAccess access,Physical resource) {
        if(access==null)throw fail(AUTHORITY_REQUIRED);access.requireCurrent(resource.holder());
        return admitted(new Native(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId(),null,Side.COURIER,access::requireCurrent));
    }
    private static Native admitted(Native nativeAccess) {
        id(nativeAccess.actor());id(nativeAccess.session());id(nativeAccess.request());
        if(nativeAccess.security()<1||nativeAccess.security()>9007199254740991L)throw fail(AUTHORITY_REQUIRED);return nativeAccess;
    }
    private static FlatCommand flat(Command command) {
        Objects.requireNonNull(command);var scan=command.scan();
        return new FlatCommand(command.reference().assignmentId(),command.reference().assignmentVersion(),scan==null?null:scan.barcode(),
            scan==null?null:scan.binding().parcelId(),scan==null?null:scan.binding().shipmentId(),command.loadChecked());
    }
    private static Failure translate(DataAccessException failure) {
        if(failure.getMostSpecificCause() instanceof SQLException sql&&JdbcLinehaulPlanning.courierKeyCollision(sql))return fail(IDEMPOTENCY_CONFLICT);
        String message=Objects.toString(failure.getMostSpecificCause().getMessage(),"");
        for(Code code:Code.values())if(message.contains(code.name()))return fail(code);
        if(message.contains("STATION_RELEASE_EXACT_SET_REQUIRED")||message.contains("COURIER_CONFIRMATION_REQUIRED"))return fail(STATE_CONFLICT);
        if(failure.getMostSpecificCause() instanceof SQLException sql&&"42501".equals(sql.getSQLState()))return fail(AUTHORITY_REQUIRED);
        return fail(RELEASE_UNAVAILABLE);
    }
    private <T>T decode(String value,Class<T> type) {
        if(value==null)throw fail(RELEASE_UNAVAILABLE);
        try{return Objects.requireNonNull(JSON.readValue(value,type));}
        catch(RuntimeException failure){throw fail(RELEASE_UNAVAILABLE);}
    }
    private String read(Native actor,String mode,Object input) {
        try {
            String json=JSON.writeValueAsString(input);
            if(actor.side()==Side.OPS)return jdbc.queryForObject("SELECT dispatch.delivery_release_ops_read(?,?,?, ?,?,?,?::jsonb)::text",String.class,
                actor.actor(),actor.session(),actor.security(),environment,actor.site(),mode,json);
            return jdbc.queryForObject("SELECT dispatch.delivery_release_courier_read(?,?,?,?,?,?::jsonb)::text",String.class,
                actor.actor(),actor.session(),actor.security(),environment,mode,json);
        }catch(DataAccessException failure){throw translate(failure);}
    }
    private Snapshot snapshot(Native actor,UUID assignment) {
        Snapshot captured=decode(read(actor,"DETAIL",new AssignmentInput(assignment)),Snapshot.class);
        if(captured.load()==null||captured.workspace()==null||!captured.load().equals(captured.workspace().load())
            ||captured.workspace().side()!=actor.side()||!captured.load().reference().assignmentId().equals(assignment)
            ||actor.side()==Side.OPS&&!captured.load().siteId().equals(actor.site())
            ||actor.side()==Side.COURIER&&!captured.load().courierId().equals(actor.actor())
            ||captured.authorityFingerprint()==null||!captured.authorityFingerprint().matches("[0-9a-f]{64}"))throw fail(RELEASE_UNAVAILABLE);
        if(captured.workspace().completed()!=null) {
            if(!captured.physical().isEmpty())throw fail(RELEASE_UNAVAILABLE);
        }else {
            if(captured.physical().size()!=captured.load().items().size())throw fail(RELEASE_UNAVAILABLE);
            Set<StationParcelReads.Binding> seen=new HashSet<>();
            for(var page:captured.physical()) {
                if(page==null||!DestinationDeliveryFacts.SCHEMA.equals(page.schemaVersion())||page.site()==null||!page.site().id().equals(captured.load().siteId())
                    ||page.total()!=1||page.nextAfter()!=null||page.items().size()!=1)throw fail(RELEASE_UNAVAILABLE);
                var item=page.items().getFirst();var binding=new StationParcelReads.Binding(item.parcelId(),item.shipmentId());
                if(!seen.add(binding)||captured.load().items().stream().noneMatch(expected->expected.binding().equals(binding)&&expected.custodyVersion()==item.custodyVersion()))throw fail(RELEASE_UNAVAILABLE);
            }
        }
        return captured;
    }
    private Result replay(Native actor,UUID key,Command command) {
        return decode(read(actor,"REPLAY",new ReplayInput(key,command.operation(),flat(command))),Envelope.class).result();
    }
    private Result write(Native actor,UUID key,Command command) {
        try {
            String input=JSON.writeValueAsString(flat(command));String value;
            if(actor.side()==Side.OPS)value=jdbc.queryForObject("SELECT dispatch.delivery_release_ops_command(?,?,?,?,?,?,?,?,?::jsonb)::text",String.class,
                actor.actor(),actor.session(),actor.security(),actor.request(),environment,actor.site(),key,command.operation().name(),input);
            else value=jdbc.queryForObject("SELECT dispatch.delivery_release_courier_command(?,?,?,?,?,?,?,?::jsonb)::text",String.class,
                actor.actor(),actor.session(),actor.security(),actor.request(),environment,key,command.operation().name(),input);
            Result result=decode(value,Envelope.class).result();if(result==null)throw fail(RELEASE_UNAVAILABLE);return result;
        }catch(DataAccessException failure){throw translate(failure);}
    }
    private void retain(Runnable privateCheck) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){if(readOnly)throw fail(AUTHORITY_REQUIRED);privateCheck.run();}
        });
    }
    private <T>T detail(Native actor,Physical resource,UUID assignment,Function<StationDeliveryRelease.View,T> work) {
        id(assignment);Objects.requireNonNull(work);Snapshot captured=snapshot(actor,assignment);boolean[] live={true};
        Runnable privateCheck=()->{same(resource);if(!captured.equals(snapshot(actor,assignment)))throw fail(PRECONDITION_STALE);};
        retain(privateCheck);
        StationDeliveryRelease.View view=new StationDeliveryRelease.View(){
            public void requireCurrent(Object actual){if(!live[0]||actual!=resource.holder())throw fail(AUTHORITY_REQUIRED);same(resource);actor.current().accept(actual);privateCheck.run();}
            public Workspace workspace(){requireCurrent(resource.holder());return captured.workspace();}
        };
        try {T value=work.apply(view);view.requireCurrent(resource.holder());return value;}finally{live[0]=false;}
    }
    private <T>T recover(Native actor,Physical resource,UUID key,Command command,Function<StationDeliveryRelease.View,T> work) {
        id(key);Objects.requireNonNull(command);Objects.requireNonNull(work);Result original=replay(actor,key,command);
        if(original==null)throw fail(RESOURCE_NOT_FOUND);boolean[] live={true};
        Runnable privateCheck=()->{same(resource);if(!original.equals(replay(actor,key,command)))throw fail(IDEMPOTENCY_CONFLICT);};retain(privateCheck);
        StationDeliveryRelease.View view=new StationDeliveryRelease.View(){
            public void requireCurrent(Object actual){if(!live[0]||actual!=resource.holder())throw fail(AUTHORITY_REQUIRED);same(resource);actor.current().accept(actual);privateCheck.run();}
            public Workspace workspace(){requireCurrent(resource.holder());return original.workspace();}
        };
        try {T value=work.apply(view);view.requireCurrent(resource.holder());return value;}finally{live[0]=false;}
    }
    private <T>T command(Native actor,Physical resource,UUID key,Command command,Function<Pending,T> work) {
        id(key);Objects.requireNonNull(command);Objects.requireNonNull(work);Result original=replay(actor,key,command);
        boolean[] live={true},written={false};Snapshot[] expected={null};
        Runnable privateCheck=()->{
            same(resource);
            if(original!=null) {if(!original.equals(replay(actor,key,command)))throw fail(IDEMPOTENCY_CONFLICT);}
            else if(expected[0]==null||!expected[0].equals(snapshot(actor,command.reference().assignmentId())))throw fail(PRECONDITION_STALE);
        };
        Pending pending=new Pending(){
            public void requireCurrent(Object actual){
                if(!live[0]||actual!=resource.holder())throw fail(AUTHORITY_REQUIRED);same(resource);actor.current().accept(actual);
                if(original!=null||expected[0]!=null)privateCheck.run();
            }
            public Optional<Result> replay(){requireCurrent(resource.holder());return Optional.ofNullable(original);}
            public void stabilize(){
                requireCurrent(resource.holder());if(original!=null)throw fail(STATE_CONFLICT);
                if(expected[0]==null){expected[0]=snapshot(actor,command.reference().assignmentId());
                    if(!command.reference().equals(expected[0].load().reference()))throw fail(PRECONDITION_STALE);
                    if(expected[0].workspace().completed()!=null)throw fail(STATE_CONFLICT);
                }
            }
            public Load load(){requireCurrent(resource.holder());if(expected[0]==null)throw fail(RELEASE_UNAVAILABLE);return expected[0].load();}
            public void requireHeld(StationParcelReads.Binding binding){
                requireCurrent(resource.holder());if(expected[0]==null||expected[0].workspace().completed()!=null||!expected[0].load().bindings().contains(binding))throw fail(AUTHORITY_REQUIRED);
            }
            public DestinationDeliveryFacts.Page physicalPage(StationParcelReads.Binding binding){
                requireHeld(binding);return expected[0].physical().stream().filter(page->{var item=page.items().getFirst();return item.parcelId().equals(binding.parcelId())&&item.shipmentId().equals(binding.shipmentId());}).findFirst().orElseThrow(()->fail(RELEASE_UNAVAILABLE));
            }
            public Result commit(Validation validation){
                requireCurrent(resource.holder());if(original!=null||expected[0]==null||written[0])throw fail(STATE_CONFLICT);
                Objects.requireNonNull(validation).requireCurrent(resource.holder());expected[0].load().items().forEach(validation::requireItem);
                Load before=expected[0].load();Result result=write(actor,key,command);Snapshot after=snapshot(actor,command.reference().assignmentId());
                if(!before.equals(after.load())||!after.workspace().equals(result.workspace()))throw fail(PRECONDITION_STALE);
                expected[0]=after;written[0]=true;privateCheck.run();return result;
            }
        };
        retain(privateCheck);
        try {T value=work.apply(pending);pending.requireCurrent(resource.holder());if(original==null&&!written[0])throw fail(STATE_CONFLICT);return value;}
        finally{live[0]=false;}
    }
    @Override public <T>T withCurrent(ReleasedDeliveryAssignments.CourierAccess access,Reference reference,
        StationParcelReads.Binding binding,Function<ReleasedDeliveryAssignments.View,T> work){
        Objects.requireNonNull(reference);Objects.requireNonNull(binding);Objects.requireNonNull(work);
        id(binding.parcelId());id(binding.shipmentId());var resource=physical();
        if(access==null)throw fail(AUTHORITY_REQUIRED);access.requireCurrent(resource.holder());
        Native actor=admitted(new Native(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId(),null,Side.COURIER,access::requireCurrent));
        var input=new ReleasedInput(reference.assignmentId(),reference.assignmentVersion(),binding.parcelId(),binding.shipmentId());
        Supplier<ReleasedSnapshot> query=()->{
            ReleasedSnapshot result=decode(read(actor,"RELEASED",input),ReleasedSnapshot.class);
            var value=result.snapshot();
            if(value==null||!value.reference().equals(reference)||!value.courierId().equals(actor.actor())
                ||value.items().stream().noneMatch(item->item.binding().equals(binding))
                ||result.authorityFingerprint()==null||!result.authorityFingerprint().matches("[0-9a-f]{64}"))throw fail(RELEASE_UNAVAILABLE);
            return result;
        };
        ReleasedSnapshot captured=query.get();boolean[] live={true};
        Runnable privateCheck=()->{same(resource);if(!captured.equals(query.get()))throw fail(PRECONDITION_STALE);};
        retain(privateCheck);
        var view=new ReleasedDeliveryAssignments.CheckedView(){
            public void requireCurrent(Object actual){
                if(!live[0]||actual!=resource.holder())throw fail(AUTHORITY_REQUIRED);
                same(resource);actor.current().accept(actual);privateCheck.run();
            }
            public ReleasedDeliveryAssignments.Snapshot snapshot(){requireCurrent(resource.holder());return captured.snapshot();}
            public StationParcelReads.Binding binding(){requireCurrent(resource.holder());return binding;}
            public void requireReleased(StationParcelReads.Binding exact){
                currentSnapshot(resource.holder(), exact);
            }
            @Override public ReleasedDeliveryAssignments.Snapshot currentSnapshot(
                    Object actual, StationParcelReads.Binding exact) {
                // requireCurrent reloads the complete release and fingerprint on this connection.
                requireCurrent(actual);
                if (!binding.equals(exact)) throw fail(RESOURCE_NOT_FOUND);
                return captured.snapshot();
            }
        };
        try{T result=work.apply(view);view.requireCurrent(resource.holder());return result;}finally{live[0]=false;}
    }
    @Override public <T>T opsDetail(OpsAccess access,UUID site,UUID assignment,Function<StationDeliveryRelease.View,T> work){var resource=physical();return detail(nativeOps(access,site,resource),resource,assignment,work);}
    @Override public <T>T courierDetail(StationDeliveryRelease.CourierAccess access,UUID assignment,Function<StationDeliveryRelease.View,T> work){var resource=physical();return detail(nativeCourier(access,resource),resource,assignment,work);}
    @Override public <T>T opsRecover(OpsAccess access,UUID site,UUID key,Command command,Function<StationDeliveryRelease.View,T> work){var resource=physical();return recover(nativeOps(access,site,resource),resource,key,command,work);}
    @Override public <T>T courierRecover(StationDeliveryRelease.CourierAccess access,UUID key,Command command,Function<StationDeliveryRelease.View,T> work){var resource=physical();return recover(nativeCourier(access,resource),resource,key,command,work);}
    @Override public <T>T opsCommand(OpsAccess access,UUID site,UUID key,Command command,Function<Pending,T> work){var resource=physical();return command(nativeOps(access,site,resource),resource,key,command,work);}
    @Override public <T>T courierCommand(StationDeliveryRelease.CourierAccess access,UUID key,Command command,Function<Pending,T> work){var resource=physical();return command(nativeCourier(access,resource),resource,key,command,work);}
}
