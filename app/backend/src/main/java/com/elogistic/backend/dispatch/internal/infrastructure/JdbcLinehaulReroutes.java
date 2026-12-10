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
    private record Native(UUID actor,UUID session,long security,UUID request) {}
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
    private String read(Native actor,Physical physical,UUID site,Input input){return readMode(actor,physical,site,"CONTEXT",input);}
    private String readMode(Native actor,Physical physical,UUID site,String mode,Object input){
        same(physical);
        try{
            String raw=jdbc.queryForObject("SELECT CAST(dispatch.linehaul_reroute_read(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
                actor.actor(),actor.session(),actor.security(),environment,site,mode,JSON.writeValueAsString(input));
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
        Native actor=new Native(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId());Input input=new Input(trip,report,List.of());
        String captured=read(actor,physical,site,input);Context snapshot=parse(captured,trip,report);var checkedSites=new LinkedHashSet<UUID>();boolean[] live={true};
        var view=new TripView(){
            private void live(){if(!live[0])throw fail(AUTHORITY_REQUIRED);same(physical);access.requireCurrent(physical.resource());same(physical);
                if(!actor.actor().equals(access.accountId())||!actor.session().equals(access.sessionId())||actor.security()!=access.securityVersion()||!actor.request().equals(access.requestId()))throw fail(AUTHORITY_REQUIRED);}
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
    private record Key(UUID key) {}
    private record PageInput(UUID tripId,long afterRouteVersion,int limit) {}
    private record Envelope(UUID requestId,Command command,Preparation preparation) {}
    private Native actor(OpsAccess access,Physical physical,UUID site){
        if(!enabled)throw fail(TRANSFER_UNAVAILABLE);
        if(access==null||!id(site)||!id(access.accountId())||!id(access.sessionId())||!version(access.securityVersion())||!id(access.requestId()))throw fail(VALIDATION_FAILED);
        access.requireCurrent(physical.resource());same(physical);return new Native(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId());
    }
    private void actorCurrent(OpsAccess access,Native actor,Physical physical){
        same(physical);access.requireCurrent(physical.resource());same(physical);
        if(!actor.actor().equals(access.accountId())||!actor.session().equals(access.sessionId())||actor.security()!=access.securityVersion()||!actor.request().equals(access.requestId()))throw fail(AUTHORITY_REQUIRED);
    }
    private static void command(Command c){
        if(c==null||!id(c.tripId())||!id(c.reportId())||!version(c.expectedVersion())||c.expectedVersion()>=MAX
            ||!id(c.assignmentId())||!version(c.assignmentVersion())||!id(c.manifestId())||!version(c.manifestVersion())||!id(c.sealId())
            ||c.routeVersion()<0||c.routeVersion()>=MAX||(c.routeVersion()==0?c.routeRevisionId()!=null:!id(c.routeRevisionId()))
            ||c.cargoRevision()==null||!c.cargoRevision().matches("[a-f0-9]{64}")||!JdbcLinehaulIncidentReports.reasonValid(c.reason())
            ||c.selections().isEmpty()||c.selections().size()>200)throw fail(VALIDATION_FAILED);
        var shipments=new HashSet<UUID>();
        for(var selection:c.selections()){
            if(selection==null||!id(selection.shipmentId())||!shipments.add(selection.shipmentId())||selection.links().isEmpty()||selection.links().size()>5)throw fail(VALIDATION_FAILED);
            var links=new HashSet<UUID>();for(var link:selection.links())if(link==null||!id(link.linkId())||!links.add(link.linkId())||!version(link.linkVersion())
                ||!id(link.originSiteId())||!version(link.originSiteVersion())||!id(link.destinationSiteId())||!version(link.destinationSiteVersion()))throw fail(VALIDATION_FAILED);
        }
    }
    private static void expected(Command c,Context source){
        var t=source.trip();var e=source.effectiveRoute();
        if(t.version()!=c.expectedVersion()||!t.assignment().id().equals(c.assignmentId())||t.assignment().version()!=c.assignmentVersion()
            ||!t.manifestId().equals(c.manifestId())||t.manifestVersion()!=c.manifestVersion()||!t.seal().id().equals(c.sealId())
            ||e.routeVersion()!=c.routeVersion()||!Objects.equals(e.routeRevisionId(),c.routeRevisionId())||!source.cargoRevision().equals(c.cargoRevision()))throw fail(PRECONDITION_STALE);
    }
    private static Result result(String raw,UUID key){
        try{
            Result x=JSON.readValue(raw,Result.class);command(x.command());var c=x.command();var t=x.trip();var e=x.effectiveRoute();var v=x.revision();var receipt=x.receipt();
            if(t==null||e==null||v==null||receipt==null||!c.tripId().equals(t.id())||t.version()!=c.expectedVersion()+1||!Set.of("ASSIGNED","HANDOVER_CONFIRMED","IN_TRANSIT").contains(t.state())
                ||!id(v.id())||!c.tripId().equals(v.tripId())||v.tripVersion()!=t.version()||v.routeVersion()!=c.routeVersion()+1||!Objects.equals(v.previousRevisionId(),c.routeRevisionId())
                ||!c.reportId().equals(v.basisReportId())||v.approvedAt()==null||!v.approvedAt().equals(t.updatedAt())
                ||v.policy()==null||!version(v.policy().version())||!"NETWORK_REROUTE_LOCAL_V1".equals(v.policy().profile())
                ||v.policy().maxContinuationLinks()!=4||v.policy().maxParcels()!=200||v.policy().expiresAt()==null||!v.policy().expiresAt().isAfter(v.approvedAt())
                ||!key.equals(receipt.operationId())||!t.id().equals(receipt.targetId())||receipt.committedVersion()!=t.version()
                ||!"LINEHAUL_REROUTE_APPROVE".equals(receipt.operation())||!"APPROVED".equals(receipt.outcome())
                ||!"LINEHAUL_EFFECTIVE_ROUTE_2".equals(e.schemaVersion())||e.routeKind()!=LinehaulEffectiveRoute.RouteKind.REROUTED||e.continuationStatus()!=LinehaulEffectiveRoute.ContinuationStatus.APPROVED
                ||!t.id().equals(e.tripId())||t.version()!=e.tripVersion()||!v.id().equals(e.routeRevisionId())||e.routeVersion()!=v.routeVersion()||e.effectiveLeg()==null||t.route()==null||t.assignment()==null||t.seal()==null
                ||!c.assignmentId().equals(t.assignment().id())||c.assignmentVersion()!=t.assignment().version()||!c.assignmentId().equals(e.assignmentId())||c.assignmentVersion()!=e.assignmentVersion()
                ||!c.manifestId().equals(t.manifestId())||c.manifestVersion()!=t.manifestVersion()||!c.manifestId().equals(e.manifestId())||c.manifestVersion()!=e.manifestVersion()
                ||!c.sealId().equals(t.seal().id())||!c.sealId().equals(e.sealId())||!t.route().destinationSiteId().equals(e.originalDestinationSiteId())
                ||!t.route().originSiteId().equals(e.effectiveLeg().originSiteId())||t.items().isEmpty()||t.items().size()>200||e.continuations().size()!=c.selections().size())throw fail(TRANSFER_UNAVAILABLE);
            var parcels=new HashSet<UUID>();var shipments=new HashSet<UUID>();
            for(var item:t.items())if(item==null||!id(item.parcelId())||!id(item.shipmentId())||!parcels.add(item.parcelId()))throw fail(TRANSFER_UNAVAILABLE);else shipments.add(item.shipmentId());
            if(!shipments.equals(c.selections().stream().map(Selection::shipmentId).collect(java.util.stream.Collectors.toSet())))throw fail(TRANSFER_UNAVAILABLE);
            return x;
        }catch(RuntimeException invalid){throw fail(TRANSFER_UNAVAILABLE);}
    }
    private static Result replayed(Result x){var a=x.receipt();return new Result(x.command(),x.trip(),x.effectiveRoute(),x.revision(),new com.elogistic.backend.dispatch.api.LinehaulPlanning.Receipt(a.operationId(),a.targetId(),a.operation(),a.committedVersion(),a.outcome(),true));}
    private <T>T recorded(OpsAccess access,Native actor,Physical physical,UUID site,UUID key,Result result,Function<RecordedView,T> work){
        actorCurrent(access,actor,physical);Key input=new Key(key);String captured=readMode(actor,physical,site,"COMMAND",input);Result stored=result(captured,key);
        if(!replayed(result).equals(stored))throw fail(TRANSFER_UNAVAILABLE);boolean[] live={true};
        var view=new RecordedView(){
            public Result result(){requireCurrent(physical.resource());return result;}
            public void requireCurrent(Object resource){if(!live[0]||resource!=physical.resource()||Thread.currentThread()!=physical.thread())throw fail(AUTHORITY_REQUIRED);actorCurrent(access,actor,physical);
                if(!captured.equals(readMode(actor,physical,site,"COMMAND",input)))throw fail(PRECONDITION_STALE);}
            public void requireRecorded(UUID parcel,UUID shipment){requireCurrent(physical.resource());if(!id(parcel)||!id(shipment)||result.trip().items().stream().noneMatch(i->parcel.equals(i.parcelId())&&shipment.equals(i.shipmentId())))throw fail(RESOURCE_NOT_FOUND);}
        };
        try{T value=work.apply(view);view.requireCurrent(physical.resource());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){
                if(readOnly)throw fail(TRANSFER_UNAVAILABLE);same(physical);if(!captured.equals(readMode(actor,physical,site,"COMMAND",input)))throw fail(PRECONDITION_STALE);
            }});return value;
        }finally{live[0]=false;}
    }
    @Override public <T>T recover(OpsAccess access,UUID site,UUID key,Function<RecordedView,T> work){
        if(!enabled)throw fail(TRANSFER_UNAVAILABLE);if(!id(key)||work==null)throw fail(VALIDATION_FAILED);
        Physical physical=joined();Native actor=actor(access,physical,site);Result x=result(readMode(actor,physical,site,"COMMAND",new Key(key)),key);
        return recorded(access,actor,physical,site,key,x,work);
    }
    /** A missing immutable receipt is an expected probe, but SQL RAISE aborts
     * PostgreSQL's transaction. Roll back only this native read before continuing;
     * authorization failures and malformed receipts never become absence. */
    private Result originalKey(Native actor,Physical physical,UUID site,UUID key){
        final java.sql.Savepoint probe;
        try{same(physical);probe=physical.connection().setSavepoint();if(probe==null)throw fail(TRANSFER_UNAVAILABLE);}
        catch(SQLException unavailable){throw fail(TRANSFER_UNAVAILABLE);}
        try{
            Result found=result(readMode(actor,physical,site,"COMMAND",new Key(key)),key);
            physical.connection().releaseSavepoint(probe);return found;
        }catch(Failure failure){
            try{physical.connection().rollback(probe);physical.connection().releaseSavepoint(probe);}
            catch(SQLException unavailable){throw fail(TRANSFER_UNAVAILABLE);}
            if(failure.code()==RESOURCE_NOT_FOUND)return null;throw failure;
        }catch(SQLException unavailable){throw fail(TRANSFER_UNAVAILABLE);}
    }
    @Override public <T>T approve(OpsAccess access,UUID site,UUID key,Command input,Function<TripView,Preparation> source,Function<RecordedView,T> work){
        if(!enabled)throw fail(TRANSFER_UNAVAILABLE);command(input);if(!id(key)||source==null||work==null)throw fail(VALIDATION_FAILED);
        Physical physical=joined();Native actor=actor(access,physical,site);Result old=originalKey(actor,physical,site,key);
        if(old!=null){if(!input.equals(old.command()))throw fail(IDEMPOTENCY_CONFLICT);return recorded(access,actor,physical,site,key,old,work);}
        Preparation preparation=issue(access,site,input.tripId(),input.reportId(),view->{
            Context before=view.context();expected(input,before);Preparation prepared=source.apply(view);
            if(prepared==null||prepared.policyVersion()!=before.policy().version()||!before.cargoRevision().equals(prepared.cargoRevision())||prepared.effectiveLeg()==null
                ||prepared.parcels().size()!=before.cargo().size()||prepared.shipments().size()!=input.selections().size())throw fail(TRANSFER_UNAVAILABLE);
            return prepared;
        },false);
        // The public pre-write view is now CLOSED. Never carry its old Trip
        // version into post-write checks; native receipt/deferred guards own completion.
        actorCurrent(access,actor,physical);final String raw;
        try{raw=jdbc.queryForObject("SELECT CAST(dispatch.linehaul_reroute_command(?,?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
            actor.actor(),actor.session(),actor.security(),environment,site,key,"APPROVE",JSON.writeValueAsString(new Envelope(actor.request(),input,preparation)));
        }catch(DataAccessException failure){throw translate(failure);}
        actorCurrent(access,actor,physical);Result x=result(raw,key);if(!input.equals(x.command()))throw fail(TRANSFER_UNAVAILABLE);
        return recorded(access,actor,physical,site,key,x,work);
    }
    @Override public History history(OpsAccess access,UUID site,UUID trip,long after,int limit){
        if(!enabled)throw fail(TRANSFER_UNAVAILABLE);if(!id(trip)||after<0||after>MAX||limit<1||limit>50)throw fail(VALIDATION_FAILED);
        Physical physical=joined();Native actor=actor(access,physical,site);var input=new PageInput(trip,after,limit);String captured=readMode(actor,physical,site,"HISTORY",input);final History page;
        try{page=JSON.readValue(captured,History.class);}catch(RuntimeException invalid){throw fail(TRANSFER_UNAVAILABLE);}
        long previous=after;for(Result x:page.items()){
            Result checked=result(JSON.writeValueAsString(x),x.receipt().operationId());if(!trip.equals(checked.trip().id())||checked.revision().routeVersion()<=previous)throw fail(TRANSFER_UNAVAILABLE);previous=checked.revision().routeVersion();
        }
        if(page.items().size()>limit||page.nextRouteVersion()!=null&&(page.items().size()!=limit||page.nextRouteVersion()!=previous))throw fail(TRANSFER_UNAVAILABLE);
        actorCurrent(access,actor,physical);TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){
            if(readOnly)throw fail(TRANSFER_UNAVAILABLE);same(physical);if(!captured.equals(readMode(actor,physical,site,"HISTORY",input)))throw fail(PRECONDITION_STALE);
        }});return page;
    }
    private static Failure translate(DataAccessException failure){
        for(Throwable cause=failure;cause!=null;cause=cause.getCause())if(cause instanceof SQLException sql){
            String line=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");
            for(Code code:Code.values())if(line.equals("ERROR: "+code.name()))return fail(code);
            if(Set.of("22P02","22003","22007","22008").contains(Objects.toString(sql.getSQLState(),"")))return fail(VALIDATION_FAILED);
        }return fail(TRANSFER_UNAVAILABLE);
    }
}
