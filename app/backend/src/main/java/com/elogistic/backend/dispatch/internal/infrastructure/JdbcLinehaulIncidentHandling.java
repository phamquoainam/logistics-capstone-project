package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulIncidentHandling;
import com.elogistic.backend.dispatch.api.LinehaulIncidentReports;
import com.elogistic.backend.dispatch.api.LinehaulPlanning;
import com.elogistic.backend.dispatch.api.LinehaulIncidentReports.CourierAccess;
import com.elogistic.backend.dispatch.api.LinehaulIncidentReports.OpsAccess;
import com.elogistic.backend.dispatch.api.LinehaulIncidentReports.View;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;

/** Only approved owning RPCs; physical admission/currentness remains live through commit. */
public final class JdbcLinehaulIncidentHandling implements LinehaulIncidentHandling {
    private static final long MAX=9007199254740991L;
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private final DataSource source;private final JdbcTemplate jdbc;private final BooleanSupplier enabled;private final String environment;
    private record Physical(Object holder,Connection connection){}
    private record Actor(UUID account,UUID session,long security,UUID request,boolean courier,Consumer<Object> current){}
    private record TripInput(UUID tripId,Long afterSequence,int limit){}
    private record KeyInput(UUID key){}
    private record ReportInput(UUID reportId){}
    private record OwnInput(UUID tripId,UUID reportId){}
    private record ReportPage(UUID tripId,UUID after,int limit){}
    private record Page(UUID after,int limit){}
    private record EventPage(UUID reportId,Long afterVersion,int limit){}
    private record SqlReport(String protocol,UUID tripId,long expectedVersion,UUID assignmentId,long assignmentVersion,LinehaulIncidentReports.Type type,String reason){}
    private record SqlCommand(UUID reportId,long expectedVersion,String reason,UUID requestId){}
    public JdbcLinehaulIncidentHandling(DataSource source,BooleanSupplier enabled,String environment){
        this.source=Objects.requireNonNull(source);this.enabled=Objects.requireNonNull(enabled);this.environment=environment;jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
    }
    private static LinehaulPlanning.Failure fail(LinehaulPlanning.Code code){return new LinehaulPlanning.Failure(code);}
    private static boolean id(UUID v){return v!=null&&!v.equals(new UUID(0,0));}
    private static boolean version(long v){return v>0&&v<=MAX;}
    private Physical physical(){
        try{if(!Set.of("LOCAL","TEST").contains(Objects.toString(environment,""))||!enabled.getAsBoolean())throw fail(TRANSFER_UNAVAILABLE);}
        catch(LinehaulPlanning.Failure f){throw f;}catch(RuntimeException f){throw fail(TRANSFER_UNAVAILABLE);}
        Object holder=TransactionSynchronizationManager.getResource(source);
        if(!(holder instanceof ConnectionHolder h)||!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.isSynchronizationActive()
            ||TransactionSynchronizationManager.isCurrentTransactionReadOnly()||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))throw fail(TRANSFER_UNAVAILABLE);
        try{Connection c=h.getConnection();if(c.getAutoCommit()||c.isReadOnly()||c.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw fail(TRANSFER_UNAVAILABLE);return new Physical(holder,c);}
        catch(SQLException f){throw fail(TRANSFER_UNAVAILABLE);}
    }
    private void same(Physical p){Physical n=physical();if(n.holder()!=p.holder()||n.connection()!=p.connection())throw fail(AUTHORITY_REQUIRED);}
    private Actor actor(CourierAccess a){var p=physical();if(a==null)throw fail(AUTHORITY_REQUIRED);a.requireCurrent(p.holder());return check(new Actor(a.accountId(),a.sessionId(),a.securityVersion(),a.requestId(),true,a::requireCurrent));}
    private Actor actor(OpsAccess a){var p=physical();if(a==null)throw fail(AUTHORITY_REQUIRED);a.requireCurrent(p.holder());return check(new Actor(a.accountId(),a.sessionId(),a.securityVersion(),a.requestId(),false,a::requireCurrent));}
    private static Actor check(Actor a){if(!id(a.account())||!id(a.session())||!id(a.request())||a.security()<1)throw fail(AUTHORITY_REQUIRED);return a;}
    private String rpc(Actor a,UUID site,String mode,Object input){
        try{String json=JSON.writeValueAsString(input);
            if(a.courier())return jdbc.queryForObject("SELECT CAST(dispatch.linehaul_incident_courier_read(?,?,?,?,?,?::jsonb) AS TEXT)",String.class,a.account(),a.session(),a.security(),environment,mode,json);
            if(Set.of("SITE_V2","TRIP_V2","REPORT_V2").contains(mode))return jdbc.queryForObject("SELECT CAST(dispatch.linehaul_incident_ops_read(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,a.account(),a.session(),a.security(),environment,site,mode,json);
            return jdbc.queryForObject("SELECT CAST(dispatch.linehaul_incident_case_read(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,a.account(),a.session(),a.security(),environment,site,mode,json);
        }catch(DataAccessException f){throw JdbcLinehaulPlanning.translate(f);}
    }
    private String read(Actor a,UUID site,String mode,Object input){Physical p=physical();a.current().accept(p.holder());String raw=rpc(a,site,mode,input);same(p);a.current().accept(p.holder());return raw;}
    private static <V>V parse(String raw,Class<V> type){try{return Objects.requireNonNull(JSON.readValue(Objects.requireNonNull(raw),type));}catch(RuntimeException f){throw fail(TRANSFER_UNAVAILABLE);}}
    private <V,T>T issued(Actor a,UUID site,String mode,Object input,String raw,V value,Function<View<V>,T> work){
        if(work==null)throw fail(VALIDATION_FAILED);Physical p=physical();Thread thread=Thread.currentThread();boolean[] live={true};
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean ro){same(p);if(!Objects.equals(raw,rpc(a,site,mode,input)))throw fail(AUTHORITY_REQUIRED);}});
        View<V> view=new View<>(){
            public void requireCurrent(Object supplied){if(!live[0]||Thread.currentThread()!=thread||supplied!=p.holder())throw fail(AUTHORITY_REQUIRED);same(p);a.current().accept(supplied);if(!Objects.equals(raw,read(a,site,mode,input)))throw fail(AUTHORITY_REQUIRED);}
            public V snapshot(){requireCurrent(p.holder());return value;}
        };
        try{T result=work.apply(view);view.requireCurrent(p.holder());return result;}finally{live[0]=false;}
    }
    private <V,T>T query(Actor a,UUID site,String mode,Object input,Class<V> type,Consumer<V> validate,Function<View<V>,T> work){
        if(work==null)throw fail(VALIDATION_FAILED);String raw=read(a,site,mode,input);V value=parse(raw,type);validate.accept(value);return issued(a,site,mode,input,raw,value,work);
    }
    private static void validSite(UUID site){if(!id(site))throw fail(VALIDATION_FAILED);}
    private static void page(UUID after,int limit){if(after!=null&&!id(after)||limit<1||limit>50)throw fail(VALIDATION_FAILED);}
    private static void deadlines(Profile profile,java.time.Instant created,java.time.Instant ack,java.time.Instant resolution){
        if(profile==null||created==null||ack==null||resolution==null||!ack.isAfter(created)||!resolution.isAfter(ack))throw fail(TRANSFER_UNAVAILABLE);
        long a=profile==Profile.CUR06_LOCAL_V1?900:2,r=profile==Profile.CUR06_LOCAL_V1?7200:5;
        if(!Duration.between(created,ack).equals(Duration.ofSeconds(a))||!Duration.between(created,resolution).equals(Duration.ofSeconds(r)))throw fail(TRANSFER_UNAVAILABLE);
    }
    static void reportValid(Report r){
        if(r==null||!"LINEHAUL_INCIDENT_REPORT_2".equals(r.schemaVersion())||!id(r.reportId())||!id(r.tripId())||!version(r.tripVersionAtReport())
            ||!id(r.assignmentId())||!version(r.assignmentVersion())||r.assignmentVersion()>r.tripVersionAtReport()||!version(r.reportSequence())
            ||r.type()==null||!JdbcLinehaulIncidentReports.reasonValid(r.reason())||r.declarationKind()!=LinehaulIncidentReports.DeclarationKind.DRIVER_REPORTED
            ||!id(r.reporterAccountId())||r.reportedAt()==null||r.handlingPolicyStatus()==null)throw fail(TRANSFER_UNAVAILABLE);
        var e=r.evidence();if(e==null||!id(e.manifestId())||!version(e.manifestVersion())||!id(e.sealId())||!Set.of("ASSIGNED","HANDOVER_CONFIRMED","IN_TRANSIT","ARRIVED","RECEIVING","RECEIVED").contains(Objects.toString(e.lifecycleState(),"")))throw fail(TRANSFER_UNAVAILABLE);
        boolean assigned=e.lifecycleState().equals("ASSIGNED"),handover=e.lifecycleState().equals("HANDOVER_CONFIRMED"),transit=e.lifecycleState().equals("IN_TRANSIT");
        if(assigned?(e.handoverId()!=null||e.departureEventId()!=null||e.arrivalEventId()!=null):!id(e.handoverId()))throw fail(TRANSFER_UNAVAILABLE);
        if(handover&&(e.departureEventId()!=null||e.arrivalEventId()!=null)||!assigned&&!handover&&!id(e.departureEventId())||transit&&e.arrivalEventId()!=null||!assigned&&!handover&&!transit&&!id(e.arrivalEventId()))throw fail(TRANSFER_UNAVAILABLE);
        AtReport h=r.handlingAtReport();if(r.handlingPolicyStatus()==PolicyStatus.NOT_CONFIGURED){if(h!=null)throw fail(TRANSFER_UNAVAILABLE);return;}
        if(h==null||!id(h.caseId())||!id(h.initialQueueSiteId())||!version(h.policyVersion()))throw fail(TRANSFER_UNAVAILABLE);deadlines(h.policyProfile(),r.reportedAt(),h.ackDueAt(),h.resolutionDueAt());
    }
    private static void snapshot(CaseSnapshot c){
        if(c==null||!"LINEHAUL_INCIDENT_CASE_2".equals(c.schemaVersion())||!id(c.caseId())||!id(c.reportId())||!version(c.policyVersion())||!id(c.queueSiteId())
            ||c.state()==null||!version(c.version())||c.createdAt()==null||c.updatedAt()==null||c.updatedAt().isBefore(c.createdAt()))throw fail(TRANSFER_UNAVAILABLE);
        deadlines(c.policyProfile(),c.createdAt(),c.ackDueAt(),c.resolutionDueAt());
        if(c.firstAcknowledgedAt()!=null&&(c.firstAcknowledgedAt().isBefore(c.createdAt())||c.firstAcknowledgedAt().isAfter(c.updatedAt())))throw fail(TRANSFER_UNAVAILABLE);
        if(c.state()==State.NEW&&(c.firstAcknowledgedAt()!=null||c.queueAcknowledgedAt()!=null)||c.state()==State.ESCALATED&&c.queueAcknowledgedAt()!=null
            ||Set.of(State.ACKNOWLEDGED,State.RESOLVED).contains(c.state())&&(c.firstAcknowledgedAt()==null||c.queueAcknowledgedAt()==null))throw fail(TRANSFER_UNAVAILABLE);
        if(c.queueAcknowledgedAt()!=null&&(c.firstAcknowledgedAt()==null||c.queueAcknowledgedAt().isBefore(c.firstAcknowledgedAt())||c.queueAcknowledgedAt().isAfter(c.updatedAt())))throw fail(TRANSFER_UNAVAILABLE);
    }
    private static void event(Event e){
        if(e==null||!"LINEHAUL_INCIDENT_CASE_EVENT_2".equals(e.schemaVersion())||!id(e.eventId())||!id(e.caseId())||!version(e.version())||e.action()==null
            ||!JdbcLinehaulIncidentReports.reasonValid(e.reason())||!id(e.actorId())||!id(e.siteId())||e.occurredAt()==null)throw fail(TRANSFER_UNAVAILABLE);
        snapshot(e.incidentCase());if(!e.caseId().equals(e.incidentCase().caseId())||e.version()!=e.incidentCase().version()||!e.occurredAt().equals(e.incidentCase().updatedAt()))throw fail(TRANSFER_UNAVAILABLE);
        if(e.action()==EventAction.REPORTED?(e.version()!=1||e.fromState()!=null||e.fromSiteId()!=null||e.incidentCase().state()!=State.NEW):e.version()<2||e.fromState()==null||!id(e.fromSiteId()))throw fail(TRANSFER_UNAVAILABLE);
    }
    private static void result(Result r,Actor a,UUID key){
        if(r==null)throw fail(TRANSFER_UNAVAILABLE);reportValid(r.report());var v=r.receipt();
        if(!a.account().equals(r.report().reporterAccountId())||v==null||!id(v.operationId())||!r.report().reportId().equals(v.targetId())||v.operationId().equals(v.targetId())
            ||v.operationId().equals(key)||v.targetId().equals(key)||!"LINEHAUL_INCIDENT_REPORT".equals(v.operation())||v.committedVersion()!=1||!"COMMITTED".equals(v.outcome()))throw fail(TRANSFER_UNAVAILABLE);
    }
    private static void caseResult(CaseResult r,UUID key){
        if(r==null||!"LINEHAUL_INCIDENT_CASE_RESULT_2".equals(r.schemaVersion()))throw fail(TRANSFER_UNAVAILABLE);snapshot(r.incidentCase());event(r.event());var v=r.receipt();
        if(!r.incidentCase().equals(r.event().incidentCase())||v==null||!key.equals(v.operationId())||!r.incidentCase().caseId().equals(v.targetId())
            ||v.committedVersion()!=r.incidentCase().version()||!"LINEHAUL_INCIDENT_HANDLE".equals(v.operation())||!"COMMITTED".equals(v.outcome()))throw fail(TRANSFER_UNAVAILABLE);
    }
    private static Result replay(Result r){var v=r.receipt();return new Result(r.report(),new LinehaulPlanning.Receipt(v.operationId(),v.targetId(),v.operation(),v.committedVersion(),v.outcome(),true));}
    private static CaseResult replay(CaseResult r){var v=r.receipt();return new CaseResult(r.schemaVersion(),r.incidentCase(),r.event(),new LinehaulPlanning.Receipt(v.operationId(),v.targetId(),v.operation(),v.committedVersion(),v.outcome(),true));}
    @Override public <T>T courierHistory(CourierAccess access,UUID trip,Long after,int limit,Function<View<History>,T> work){
        Actor a=actor(access);validSite(trip);if(after!=null&&!version(after))throw fail(VALIDATION_FAILED);page(null,limit);
        return query(a,null,"TRIP_V2",new TripInput(trip,after,limit),History.class,h->{
            if(!"LINEHAUL_INCIDENT_HISTORY_2".equals(h.schemaVersion())||!trip.equals(h.tripId())||h.items().size()>limit||h.total()<h.items().size()||h.total()>MAX)throw fail(TRANSFER_UNAVAILABLE);
            long previous=after==null?0:after;var ids=new HashSet<UUID>();UUID assignment=null;
            for(var r:h.items()){reportValid(r);if(!trip.equals(r.tripId())||!a.account().equals(r.reporterAccountId())||!ids.add(r.reportId())||r.reportSequence()<=previous||assignment!=null&&!assignment.equals(r.assignmentId()))throw fail(TRANSFER_UNAVAILABLE);previous=r.reportSequence();assignment=r.assignmentId();}
            if(h.nextAfterSequence()!=null&&(h.items().isEmpty()||h.nextAfterSequence()!=previous))throw fail(TRANSFER_UNAVAILABLE);
        },work);
    }
    @Override public <T>T recover(CourierAccess access,UUID key,Function<View<Result>,T> work){Actor a=actor(access);validSite(key);return query(a,null,"COMMAND_V2",new KeyInput(key),Result.class,r->{result(r,a,key);if(!r.receipt().replayed())throw fail(TRANSFER_UNAVAILABLE);},work);}
    @Override public <T>T report(CourierAccess access,UUID key,LinehaulIncidentReports.Command c,Function<View<Result>,T> work){
        Actor a=actor(access);validSite(key);if(c==null||!id(c.tripId())||!id(c.assignmentId())||!version(c.expectedVersion())||!version(c.assignmentVersion())||c.type()==null||!JdbcLinehaulIncidentReports.reasonValid(c.reason())||work==null)throw fail(VALIDATION_FAILED);
        var p=physical();a.current().accept(p.holder());Result value;
        try{var input=new SqlReport("INCIDENT_HANDLING_2",c.tripId(),c.expectedVersion(),c.assignmentId(),c.assignmentVersion(),c.type(),c.reason());value=parse(jdbc.queryForObject("SELECT CAST(dispatch.linehaul_incident_courier_report(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,a.account(),a.session(),a.security(),environment,key,a.request(),JSON.writeValueAsString(input)),Result.class);}
        catch(DataAccessException f){throw JdbcLinehaulPlanning.translate(f);}same(p);a.current().accept(p.holder());result(value,a,key);
        var r=value.report();if(!c.tripId().equals(r.tripId())||r.tripVersionAtReport()!=c.expectedVersion()||!c.assignmentId().equals(r.assignmentId())||r.assignmentVersion()!=c.assignmentVersion()||r.type()!=c.type()||!c.reason().equals(r.reason()))throw fail(TRANSFER_UNAVAILABLE);
        String raw=read(a,null,"COMMAND_V2",new KeyInput(key));Result stored=parse(raw,Result.class);result(stored,a,key);if(!stored.equals(replay(value)))throw fail(TRANSFER_UNAVAILABLE);
        return issued(a,null,"COMMAND_V2",new KeyInput(key),raw,value,work);
    }
    @Override public <T>T ownStatus(CourierAccess access,UUID trip,UUID report,Function<View<OwnStatus>,T> work){
        Actor a=actor(access);validSite(trip);validSite(report);return query(a,null,"HANDLING_V2",new OwnInput(trip,report),OwnStatus.class,s->{
            if(!"LINEHAUL_INCIDENT_OWN_HANDLING_2".equals(s.schemaVersion())||!report.equals(s.reportId())||!id(s.caseId())||!version(s.policyVersion())||s.state()==null||!version(s.version())||s.ackDueAt()==null||s.resolutionDueAt()==null||!s.resolutionDueAt().isAfter(s.ackDueAt())||s.updatedAt()==null)throw fail(TRANSFER_UNAVAILABLE);
        },work);
    }
    @Override public <T>T opsReports(OpsAccess access,UUID site,UUID trip,UUID after,int limit,Function<View<Inbox>,T> work){
        Actor a=actor(access);validSite(site);page(after,limit);if(trip!=null&&!id(trip))throw fail(VALIDATION_FAILED);
        return query(a,site,trip==null?"SITE_V2":"TRIP_V2",new ReportPage(trip,after,limit),Inbox.class,h->{
            if(!"LINEHAUL_INCIDENT_INBOX_2".equals(h.schemaVersion())||!site.equals(h.siteId())||h.items().size()>limit||h.total()<h.items().size()||h.total()>MAX)throw fail(TRANSFER_UNAVAILABLE);
            UUID previous=after;for(var r:h.items()){reportValid(r);if(trip!=null&&!trip.equals(r.tripId())||previous!=null&&r.reportId().toString().compareTo(previous.toString())<=0)throw fail(TRANSFER_UNAVAILABLE);previous=r.reportId();}if(h.nextAfter()!=null&&(h.items().isEmpty()||!h.nextAfter().equals(previous)))throw fail(TRANSFER_UNAVAILABLE);
        },work);
    }
    @Override public <T>T opsReport(OpsAccess access,UUID site,UUID report,Function<View<Report>,T> work){Actor a=actor(access);validSite(site);validSite(report);return query(a,site,"REPORT_V2",new ReportInput(report),Report.class,r->{reportValid(r);if(!report.equals(r.reportId()))throw fail(TRANSFER_UNAVAILABLE);},work);}
    @Override public <T>T inbox(OpsAccess access,UUID site,UUID after,int limit,Function<View<CaseInbox>,T> work){
        Actor a=actor(access);validSite(site);page(after,limit);return query(a,site,"INBOX",new Page(after,limit),CaseInbox.class,h->{
            if(!"LINEHAUL_INCIDENT_CASE_INBOX_2".equals(h.schemaVersion())||!site.equals(h.siteId())||h.observedAt()==null||h.total()<h.items().size()||h.total()>MAX||h.items().size()>limit)throw fail(TRANSFER_UNAVAILABLE);
            UUID previous=after;for(var e:h.items()){snapshot(e.incidentCase());var c=e.incidentCase();if(!site.equals(c.queueSiteId())||previous!=null&&c.caseId().toString().compareTo(previous.toString())<=0||e.ackOverdue()!=(c.firstAcknowledgedAt()==null&&c.ackDueAt().isBefore(h.observedAt()))||e.resolutionOverdue()!=(c.state()!=State.RESOLVED&&c.resolutionDueAt().isBefore(h.observedAt())))throw fail(TRANSFER_UNAVAILABLE);previous=c.caseId();}
            if(h.nextAfter()!=null&&(h.items().isEmpty()||!h.nextAfter().equals(previous)))throw fail(TRANSFER_UNAVAILABLE);
        },work);
    }
    @Override public <T>T detail(OpsAccess access,UUID site,UUID report,Function<View<Detail>,T> work){
        Actor a=actor(access);validSite(site);validSite(report);return query(a,site,"DETAIL",new ReportInput(report),Detail.class,d->{
            snapshot(d.incidentCase());var c=d.incidentCase();
            if(new HashSet<>(d.allowedActions()).size()!=d.allowedActions().size()||!d.allowedActions().isEmpty()&&!site.equals(c.queueSiteId()))throw fail(TRANSFER_UNAVAILABLE);
            for(var action:d.allowedActions())if(action==Action.ACKNOWLEDGE&&!Set.of(State.NEW,State.ESCALATED).contains(c.state())||action==Action.ESCALATE&&!Set.of(State.NEW,State.ACKNOWLEDGED).contains(c.state())||action==Action.RESOLVE&&c.state()!=State.ACKNOWLEDGED)throw fail(TRANSFER_UNAVAILABLE);
            if(!"LINEHAUL_INCIDENT_CASE_DETAIL_2".equals(d.schemaVersion())||!report.equals(c.reportId())||d.observedAt()==null||d.ackOverdue()!=(c.firstAcknowledgedAt()==null&&c.ackDueAt().isBefore(d.observedAt()))||d.resolutionOverdue()!=(c.state()!=State.RESOLVED&&c.resolutionDueAt().isBefore(d.observedAt())))throw fail(TRANSFER_UNAVAILABLE);
        },work);
    }
    @Override public <T>T history(OpsAccess access,UUID site,UUID report,Long after,int limit,Function<View<CaseHistory>,T> work){
        Actor a=actor(access);validSite(site);validSite(report);page(null,limit);if(after!=null&&!version(after))throw fail(VALIDATION_FAILED);
        return query(a,site,"HISTORY",new EventPage(report,after,limit),CaseHistory.class,h->{
            if(!"LINEHAUL_INCIDENT_CASE_HISTORY_2".equals(h.schemaVersion())||!report.equals(h.reportId())||!id(h.caseId())||h.total()<h.items().size()||h.total()>MAX||h.items().size()>limit)throw fail(TRANSFER_UNAVAILABLE);
            long previous=after==null?0:after;for(var e:h.items()){event(e);if(!h.caseId().equals(e.caseId())||!report.equals(e.incidentCase().reportId())||e.version()!=previous+1)throw fail(TRANSFER_UNAVAILABLE);previous=e.version();}if(h.nextAfterVersion()!=null&&(h.items().isEmpty()||h.nextAfterVersion()!=previous))throw fail(TRANSFER_UNAVAILABLE);
        },work);
    }
    @Override public <T>T recoverCommand(OpsAccess access,UUID site,UUID key,Function<View<CaseResult>,T> work){Actor a=actor(access);validSite(site);validSite(key);return query(a,site,"COMMAND",new KeyInput(key),CaseResult.class,r->{caseResult(r,key);if(!r.receipt().replayed())throw fail(TRANSFER_UNAVAILABLE);},work);}
    @Override public <T>T command(OpsAccess access,UUID site,UUID key,Command c,Function<View<CaseResult>,T> work){
        Actor a=actor(access);validSite(site);validSite(key);if(c==null||!id(c.reportId())||!version(c.expectedVersion())||c.expectedVersion()==MAX||c.action()==null||!JdbcLinehaulIncidentReports.reasonValid(c.reason())||work==null)throw fail(VALIDATION_FAILED);
        var p=physical();a.current().accept(p.holder());CaseResult value;
        try{value=parse(jdbc.queryForObject("SELECT CAST(dispatch.linehaul_incident_case_command(?,?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,a.account(),a.session(),a.security(),environment,site,key,c.action().name(),JSON.writeValueAsString(new SqlCommand(c.reportId(),c.expectedVersion(),c.reason(),a.request()))),CaseResult.class);}
        catch(DataAccessException f){throw JdbcLinehaulPlanning.translate(f);}same(p);a.current().accept(p.holder());caseResult(value,key);
        if(!c.reportId().equals(value.incidentCase().reportId())||value.incidentCase().version()!=c.expectedVersion()+1||!c.action().name().equals(value.event().action().name())||!c.reason().equals(value.event().reason())||!a.account().equals(value.event().actorId())||!site.equals(value.event().siteId()))throw fail(TRANSFER_UNAVAILABLE);
        String raw=read(a,site,"COMMAND",new KeyInput(key));CaseResult stored=parse(raw,CaseResult.class);caseResult(stored,key);if(!stored.equals(replay(value)))throw fail(TRANSFER_UNAVAILABLE);return issued(a,site,"COMMAND",new KeyInput(key),raw,value,work);
    }
}
