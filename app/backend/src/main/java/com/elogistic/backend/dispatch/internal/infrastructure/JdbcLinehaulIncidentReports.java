package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import java.sql.Connection;
import java.sql.SQLException;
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

/** Three closed owning functions on the original Native physical transaction. */
public final class JdbcLinehaulIncidentReports implements LinehaulIncidentReports {
    private static final long MAX=9007199254740991L;
    private static final Set<String> PHASES=Set.of("ASSIGNED","HANDOVER_CONFIRMED","IN_TRANSIT","ARRIVED","RECEIVING","RECEIVED");
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;
    private final BooleanSupplier handling;
    private final String environment;
    private record Physical(Object holder,Connection connection) {}
    private record Native(UUID actor,UUID session,long security,UUID request,boolean courier,Consumer<Object> current) {}
    private record HistoryInput(UUID tripId,Long afterSequence,int limit) {}
    private record ContextInput(UUID after,int limit) {}
    private record ContextRead(String fingerprint,ContextPage page) {}
    private record InboxInput(UUID tripId,UUID after,int limit) {}
    private record KeyInput(UUID key) {}
    private record ReportInput(UUID reportId) {}

    public JdbcLinehaulIncidentReports(DataSource source,BooleanSupplier enabled,String environment){this(source,enabled,()->false,environment);}
    public JdbcLinehaulIncidentReports(DataSource source,BooleanSupplier enabled,BooleanSupplier handling,String environment){
        this.source=Objects.requireNonNull(source);this.enabled=Objects.requireNonNull(enabled);this.handling=Objects.requireNonNull(handling);this.environment=environment;
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
    }
    private static LinehaulPlanning.Failure fail(LinehaulPlanning.Code code){return new LinehaulPlanning.Failure(code);}
    private static boolean id(UUID value){return value!=null&&!value.equals(new UUID(0,0));}
    private static boolean version(long value){return value>0&&value<=MAX;}
    private Physical physical(){
        try{if(!Set.of("LOCAL","TEST").contains(Objects.toString(environment,""))||!enabled.getAsBoolean())throw fail(TRANSFER_UNAVAILABLE);}
        catch(LinehaulPlanning.Failure failure){throw failure;}catch(RuntimeException unavailable){throw fail(TRANSFER_UNAVAILABLE);}
        Object holder=TransactionSynchronizationManager.getResource(source);
        if(!(holder instanceof ConnectionHolder connection)||!TransactionSynchronizationManager.isActualTransactionActive()
            ||!TransactionSynchronizationManager.isSynchronizationActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))throw fail(TRANSFER_UNAVAILABLE);
        try{var c=connection.getConnection();if(c.getAutoCommit()||c.isReadOnly()||c.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw fail(TRANSFER_UNAVAILABLE);return new Physical(holder,c);}
        catch(SQLException unavailable){throw fail(TRANSFER_UNAVAILABLE);}
    }
    private void same(Physical expected){var current=physical();if(current.holder()!=expected.holder()||current.connection()!=expected.connection())throw fail(AUTHORITY_REQUIRED);}
    private Native courier(CourierAccess access){
        var p=physical();if(access==null)throw fail(AUTHORITY_REQUIRED);access.requireCurrent(p.holder());
        return admitted(new Native(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId(),true,access::requireCurrent));
    }
    private Native ops(OpsAccess access){
        var p=physical();if(access==null)throw fail(AUTHORITY_REQUIRED);access.requireCurrent(p.holder());
        return admitted(new Native(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId(),false,access::requireCurrent));
    }
    private static Native admitted(Native actor){if(!id(actor.actor())||!id(actor.session())||!id(actor.request())||actor.security()<1)throw fail(AUTHORITY_REQUIRED);return actor;}
    private String owner(Native actor,UUID site,String mode,Object input){
        try{
            String json=JSON.writeValueAsString(input);
            return actor.courier()?jdbc.queryForObject("SELECT CAST(dispatch.linehaul_incident_courier_read(?,?,?,?,?,?::jsonb) AS TEXT)",String.class,actor.actor(),actor.session(),actor.security(),environment,mode,json)
                :jdbc.queryForObject("SELECT CAST(dispatch.linehaul_incident_ops_read(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,actor.actor(),actor.session(),actor.security(),environment,site,mode,json);
        }catch(DataAccessException failure){throw JdbcLinehaulPlanning.translate(failure);}
    }
    private String read(Native actor,UUID site,String mode,Object input){var p=physical();actor.current().accept(p.holder());String raw=owner(actor,site,mode,input);same(p);actor.current().accept(p.holder());return raw;}
    private static <T>T parse(String raw,Class<T> type){try{return Objects.requireNonNull(JSON.readValue(Objects.requireNonNull(raw),type));}catch(RuntimeException unavailable){throw fail(TRANSFER_UNAVAILABLE);}}
    private <V,T>T issued(Native actor,Supplier<String> current,Supplier<String> committed,String raw,V value,Function<View<V>,T> work){
        if(work==null)throw fail(VALIDATION_FAILED);var resource=physical();Thread thread=Thread.currentThread();boolean[] live={true};
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            // Public Native context ends with its callback. Its own admission
            // synchronization retains the private current-session verification;
            // re-read the owning SQL under the same physical resource through
            // commit without reviving or escaping the closed public context.
            @Override public void beforeCommit(boolean readOnly){same(resource);if(!Objects.equals(raw,committed.get()))throw fail(AUTHORITY_REQUIRED);}
        });
        var view=new View<V>(){
            public void requireCurrent(Object supplied){
                if(!live[0]||Thread.currentThread()!=thread||supplied!=resource.holder())throw fail(AUTHORITY_REQUIRED);
                same(resource);actor.current().accept(supplied);if(!Objects.equals(raw,current.get()))throw fail(AUTHORITY_REQUIRED);
            }
            public V snapshot(){requireCurrent(resource.holder());return value;}
        };
        try{T result=work.apply(view);view.requireCurrent(resource.holder());return result;}finally{live[0]=false;}
    }
    static boolean reasonValid(String value){
        if(value==null||value.isEmpty()||value.codePointCount(0,value.length())>1000)return false;
        if(value.codePoints().anyMatch(c->c<=31||c>=127&&c<=159))return false;
        int first=value.codePointAt(0),last=value.codePointBefore(value.length());
        return !space(first)&&!space(last);
    }
    private static boolean space(int c){return Character.isWhitespace(c)||Character.isSpaceChar(c)||c==0xFEFF;}
    private static void reportValid(Report r){
        if(r==null||!"LINEHAUL_INCIDENT_REPORT_1".equals(r.schemaVersion())||!id(r.reportId())||!id(r.tripId())||!version(r.tripVersionAtReport())
            ||!id(r.assignmentId())||!version(r.assignmentVersion())||r.assignmentVersion()>r.tripVersionAtReport()||!version(r.reportSequence())
            ||r.type()==null||!reasonValid(r.reason())||r.declarationKind()!=DeclarationKind.DRIVER_REPORTED||!id(r.reporterAccountId())
            ||r.reportedAt()==null||r.handlingPolicyStatus()!=HandlingPolicyStatus.NOT_CONFIGURED)throw fail(TRANSFER_UNAVAILABLE);
        var e=r.evidence();if(e==null||!id(e.manifestId())||!version(e.manifestVersion())||!id(e.sealId())||!PHASES.contains(Objects.toString(e.lifecycleState(),"")))throw fail(TRANSFER_UNAVAILABLE);
        boolean assigned=e.lifecycleState().equals("ASSIGNED"),handover=e.lifecycleState().equals("HANDOVER_CONFIRMED"),transit=e.lifecycleState().equals("IN_TRANSIT");
        if(assigned?(e.handoverId()!=null||e.departureEventId()!=null||e.arrivalEventId()!=null):!id(e.handoverId()))throw fail(TRANSFER_UNAVAILABLE);
        if(handover&&(e.departureEventId()!=null||e.arrivalEventId()!=null)||!assigned&&!handover&&!id(e.departureEventId()))throw fail(TRANSFER_UNAVAILABLE);
        if(transit&&e.arrivalEventId()!=null||!assigned&&!handover&&!transit&&!id(e.arrivalEventId()))throw fail(TRANSFER_UNAVAILABLE);
    }
    private static void resultValid(Result result,Native actor,UUID originalKey){
        if(result==null)throw fail(TRANSFER_UNAVAILABLE);reportValid(result.report());var r=result.receipt();
        if(!actor.actor().equals(result.report().reporterAccountId())||r==null||!id(r.operationId())||!result.report().reportId().equals(r.targetId())
            ||r.operationId().equals(r.targetId())||r.operationId().equals(originalKey)||r.targetId().equals(originalKey)
            ||!"LINEHAUL_INCIDENT_REPORT".equals(r.operation())||r.committedVersion()!=1||!"COMMITTED".equals(r.outcome()))throw fail(TRANSFER_UNAVAILABLE);
    }
    private static Result replayShape(Result value){var r=value.receipt();return new Result(value.report(),new LinehaulPlanning.Receipt(r.operationId(),r.targetId(),r.operation(),r.committedVersion(),r.outcome(),true));}
    // Reuse the accepted all-state Handover LIST read projection, NOT its writes,
    // DETAIL possession proof, activation flag or Transport's stronger action.
    // No new SQL mode, function, grant or private-table access is introduced.
    private ContextRead contextOwner(Native actor,ContextInput input){
        String raw;
        try{raw=jdbc.queryForObject("SELECT CAST(dispatch.courier_linehaul_handover_read(?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
            actor.actor(),actor.session(),actor.security(),environment,"LIST",JSON.writeValueAsString(input));}
        catch(DataAccessException failure){throw JdbcLinehaulPlanning.translate(failure);}
        var page=parse(raw,LinehaulPlanning.CourierPage.class);
        if(page.items().size()>input.limit()||page.total()<page.items().size()||page.total()>MAX)throw fail(TRANSFER_UNAVAILABLE);
        var items=new ArrayList<TripContext>();var historyFingerprints=new ArrayList<String>();UUID previous=input.after();
        for(var t:page.items()){
            if(t==null||!id(t.id())||previous!=null&&t.id().toString().compareTo(previous.toString())<=0
                ||t.code()==null||t.code().isBlank()||t.code().length()>80||!version(t.version())||!PHASES.contains(Objects.toString(t.state(),""))
                ||!id(t.manifestId())||!version(t.manifestVersion())||!id(t.sealId())||t.route()==null
                ||!id(t.route().originSiteId())||!id(t.route().destinationSiteId())||t.route().originSiteId().equals(t.route().destinationSiteId())
                ||t.assignment()==null||!id(t.assignment().id())||!version(t.assignment().version())||t.assignment().version()>t.version()
                ||!actor.actor().equals(t.assignment().driverId()))throw fail(TRANSFER_UNAVAILABLE);
            // Owning V75 TRIP validates the current assignment and REPORT at BOTH
            // ends even when there has never been a report. Never infer authority
            // or a live Trip version from history contents. A denied candidate
            // fails the page; it must not become a falsely verified empty page.
            String history;
            if(handling.getAsBoolean()){
                history=owner(actor,null,"TRIP_V2",new HistoryInput(t.id(),null,1));
                var h=parse(history,com.elogistic.backend.dispatch.api.LinehaulIncidentHandling.History.class);
                if(!"LINEHAUL_INCIDENT_HISTORY_2".equals(h.schemaVersion())||!t.id().equals(h.tripId())||h.items().size()>1||h.total()<h.items().size()||h.total()>MAX)throw fail(TRANSFER_UNAVAILABLE);
                for(var r:h.items()){
                    JdbcLinehaulIncidentHandling.reportValid(r);
                    if(!t.id().equals(r.tripId())||!actor.actor().equals(r.reporterAccountId())||!t.assignment().id().equals(r.assignmentId())||t.assignment().version()!=r.assignmentVersion())throw fail(TRANSFER_UNAVAILABLE);
                }
            }else{
                history=owner(actor,null,"TRIP",new HistoryInput(t.id(),null,1));
            var h=parse(history,History.class);
            if(!"LINEHAUL_INCIDENT_HISTORY_1".equals(h.schemaVersion())||!t.id().equals(h.tripId())
                ||h.items().size()>1||h.total()<h.items().size()||h.total()>MAX)throw fail(TRANSFER_UNAVAILABLE);
            for(var r:h.items()){
                reportValid(r);
                if(!t.id().equals(r.tripId())||!actor.actor().equals(r.reporterAccountId())
                    ||!t.assignment().id().equals(r.assignmentId())||t.assignment().version()!=r.assignmentVersion())throw fail(TRANSFER_UNAVAILABLE);
            }
            }
            historyFingerprints.add(history);
            items.add(new TripContext("LINEHAUL_INCIDENT_CONTEXT_1",t.id(),t.code(),t.version(),t.state(),t.assignment().driverId(),
                t.assignment().id(),t.assignment().version(),t.route().originSiteId(),t.route().destinationSiteId(),t.manifestId(),t.manifestVersion(),t.sealId()));
            previous=t.id();
        }
        if(page.nextAfter()!=null&&(items.size()!=input.limit()||!page.nextAfter().equals(previous)))throw fail(TRANSFER_UNAVAILABLE);
        String fingerprint=JSON.writeValueAsString(List.of(raw,historyFingerprints));
        return new ContextRead(fingerprint,new ContextPage("LINEHAUL_INCIDENT_CONTEXT_PAGE_1","AVAILABLE",items,page.nextAfter()));
    }
    private ContextRead contextRead(Native actor,ContextInput input){
        var p=physical();actor.current().accept(p.holder());var result=contextOwner(actor,input);same(p);actor.current().accept(p.holder());return result;
    }
    @Override public <T>T courierContexts(CourierAccess access,UUID after,int limit,Function<View<ContextPage>,T> work){
        var actor=courier(access);if(after!=null&&!id(after)||limit<1||limit>50||work==null)throw fail(VALIDATION_FAILED);
        var input=new ContextInput(after,limit);var result=contextRead(actor,input);
        return issued(actor,()->contextRead(actor,input).fingerprint(),()->contextOwner(actor,input).fingerprint(),result.fingerprint(),result.page(),work);
    }
    @Override public <T>T courierHistory(CourierAccess access,UUID trip,Long after,int limit,Function<View<History>,T> work){
        var actor=courier(access);if(!id(trip)||after!=null&&!version(after)||limit<1||limit>50||work==null)throw fail(VALIDATION_FAILED);
        var input=new HistoryInput(trip,after,limit);Supplier<String> current=()->read(actor,null,"TRIP",input);String raw=current.get();var h=parse(raw,History.class);
        if(!"LINEHAUL_INCIDENT_HISTORY_1".equals(h.schemaVersion())||!trip.equals(h.tripId())||h.items().size()>limit||h.total()<h.items().size()||h.total()>MAX)throw fail(TRANSFER_UNAVAILABLE);
        var ids=new HashSet<UUID>();UUID assignment=null;long previous=after==null?0:after;
        for(var r:h.items()){reportValid(r);if(!trip.equals(r.tripId())||!actor.actor().equals(r.reporterAccountId())||!ids.add(r.reportId())||r.reportSequence()<=previous||assignment!=null&&!assignment.equals(r.assignmentId()))throw fail(TRANSFER_UNAVAILABLE);previous=r.reportSequence();assignment=r.assignmentId();}
        if(h.nextAfterSequence()!=null&&(h.items().isEmpty()||!version(h.nextAfterSequence())||h.nextAfterSequence()!=previous))throw fail(TRANSFER_UNAVAILABLE);
        return issued(actor,current,()->owner(actor,null,"TRIP",input),raw,h,work);
    }
    @Override public <T>T recover(CourierAccess access,UUID key,Function<View<Result>,T> work){
        var actor=courier(access);if(!id(key)||work==null)throw fail(VALIDATION_FAILED);var input=new KeyInput(key);Supplier<String> current=()->read(actor,null,"COMMAND",input);
        String raw=current.get();var result=parse(raw,Result.class);resultValid(result,actor,key);if(!result.receipt().replayed())throw fail(TRANSFER_UNAVAILABLE);return issued(actor,current,()->owner(actor,null,"COMMAND",input),raw,result,work);
    }
    @Override public <T>T report(CourierAccess access,UUID key,Command command,Function<View<Result>,T> work){
        var actor=courier(access);if(!id(key)||command==null||!id(command.tripId())||!version(command.expectedVersion())||!id(command.assignmentId())||!version(command.assignmentVersion())||command.type()==null||!reasonValid(command.reason())||work==null)throw fail(VALIDATION_FAILED);
        Result result;var resource=physical();actor.current().accept(resource.holder());
        try{result=parse(jdbc.queryForObject("SELECT CAST(dispatch.linehaul_incident_courier_report(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,actor.actor(),actor.session(),actor.security(),environment,key,actor.request(),JSON.writeValueAsString(command)),Result.class);}
        catch(DataAccessException failure){throw JdbcLinehaulPlanning.translate(failure);}
        same(resource);actor.current().accept(resource.holder());resultValid(result,actor,key);
        var r=result.report();if(!command.tripId().equals(r.tripId())||r.tripVersionAtReport()!=command.expectedVersion()||!command.assignmentId().equals(r.assignmentId())||r.assignmentVersion()!=command.assignmentVersion()||r.type()!=command.type()||!command.reason().equals(r.reason()))throw fail(TRANSFER_UNAVAILABLE);
        var input=new KeyInput(key);Supplier<String> current=()->read(actor,null,"COMMAND",input);String raw=current.get();var stored=parse(raw,Result.class);resultValid(stored,actor,key);
        if(!stored.receipt().replayed()||!replayShape(result).equals(stored))throw fail(TRANSFER_UNAVAILABLE);
        return issued(actor,current,()->owner(actor,null,"COMMAND",input),raw,result,work);
    }
    @Override public <T>T opsHistory(OpsAccess access,UUID site,UUID trip,UUID after,int limit,Function<View<Inbox>,T> work){
        var actor=ops(access);if(!id(site)||trip!=null&&!id(trip)||after!=null&&!id(after)||limit<1||limit>50||work==null)throw fail(VALIDATION_FAILED);
        String mode=trip==null?"SITE":"TRIP";var input=new InboxInput(trip,after,limit);Supplier<String> current=()->read(actor,site,mode,input);String raw=current.get();var page=parse(raw,Inbox.class);
        if(!"LINEHAUL_INCIDENT_INBOX_1".equals(page.schemaVersion())||!site.equals(page.siteId())||page.items().size()>limit||page.total()<page.items().size()||page.total()>MAX)throw fail(TRANSFER_UNAVAILABLE);
        var ids=new HashSet<UUID>();UUID previous=after;for(var r:page.items()){
            reportValid(r);if(!ids.add(r.reportId())||trip!=null&&!trip.equals(r.tripId())||previous!=null&&r.reportId().toString().compareTo(previous.toString())<=0)throw fail(TRANSFER_UNAVAILABLE);previous=r.reportId();
        }
        if(page.nextAfter()!=null&&(page.items().isEmpty()||!page.nextAfter().equals(previous)))throw fail(TRANSFER_UNAVAILABLE);
        return issued(actor,current,()->owner(actor,site,mode,input),raw,page,work);
    }
    @Override public <T>T opsDetail(OpsAccess access,UUID site,UUID reportId,Function<View<Report>,T> work){
        var actor=ops(access);if(!id(site)||!id(reportId)||work==null)throw fail(VALIDATION_FAILED);var input=new ReportInput(reportId);Supplier<String> current=()->read(actor,site,"REPORT",input);
        String raw=current.get();var report=parse(raw,Report.class);reportValid(report);if(!reportId.equals(report.reportId()))throw fail(TRANSFER_UNAVAILABLE);return issued(actor,current,()->owner(actor,site,"REPORT",input),raw,report,work);
    }
}
