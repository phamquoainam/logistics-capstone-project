package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.LinehaulRerouteSources;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.dispatch.api.LinehaulReroutes.Code.*;

/** Genuine owned PG18/source integration, not Ops browser/installed Native acceptance. */
final class LinehaulRerouteApprovalPostgresCases {
    record Scope(AdminOnboardingPostgresFixture fixture,DataSource source,JdbcOperationalStaffAdmission ops,
        LinehaulRerouteSources workflow,LinehaulRerouteSources.Snapshot snapshot,List<LinehaulRerouteSources.Selection> selections,
        UUID driver,Instant until,UUID request,JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,
        JdbcWorkforceSiteAssignments assignments,List<WorkforceSiteAssignments.Grant> added){
        void grant(UUID site,String permission)throws Exception{
            if(!"0".equals(CourierNativeAuthOnlyFixture.read(fixture,"SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id='"+driver+"'::uuid AND site_id='"+site+"'::uuid AND permission='"+permission+"' AND state='ACTIVE'AND effective_from<=clock_timestamp()AND effective_to>clock_timestamp()")))return;
            added.add(LinehaulPlanningCommandPostgresCases.grant(source,request,driver,site,permission,until,administration,workforce,assignments));
        }
    }
    // Test-only transparent JDBC observation. It executes unchanged SQL on the
    // same real physical connection and records no parameters, payload or credential.
    private static final ThreadLocal<String> LAST_SQL=new ThreadLocal<>();
    static DataSource observedSource(DataSource delegate){
        LAST_SQL.remove();
        return new org.springframework.jdbc.datasource.AbstractDataSource(){
            public Connection getConnection()throws SQLException{return observed(delegate.getConnection());}
            public Connection getConnection(String name,String secret)throws SQLException{return observed(delegate.getConnection(name,secret));}
        };
    }
    private static Connection observed(Connection delegate){
        final Object[] owner={null};
        var proxy=(Connection)java.lang.reflect.Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(self,method,args)->{
            if(method.getName().equals("equals"))return self==args[0];
            if(method.getName().equals("hashCode"))return System.identityHashCode(self);
            try{
                Object value=method.invoke(delegate,args);
                if(value instanceof PreparedStatement statement){
                    Class<?> type=value instanceof CallableStatement?CallableStatement.class:PreparedStatement.class;
                    return java.lang.reflect.Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),new Class<?>[]{type},(object,call,parameters)->{
                        if(call.getName().equals("getConnection"))return owner[0];
                        try{return call.invoke(statement,parameters);}catch(java.lang.reflect.InvocationTargetException failed){
                            if(failed.getCause() instanceof SQLException sql)observeFailure(sql);throw failed.getCause();
                        }
                    });
                }
                return value;
            }catch(java.lang.reflect.InvocationTargetException failed){if(failed.getCause() instanceof SQLException sql)observeFailure(sql);throw failed.getCause();}
        });owner[0]=proxy;return proxy;
    }
    private static void observeFailure(SQLException sql){
        String code=Objects.toString(sql.getSQLState(),"UNKNOWN");
        if(!code.matches("[A-Z0-9]{5,7}"))code="UNKNOWN";
        var result=new StringBuilder("SQLSTATE=").append(code);
        String line=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");
        if(line.matches("ERROR: [A-Z_]+")||line.matches("ERROR: (column|relation|function|operator) [a-zA-Z0-9_.,() \"\\[\\]]+ (does not exist|is ambiguous)"))result.append(" ").append(line);
        if(sql instanceof org.postgresql.util.PSQLException pg&&pg.getServerErrorMessage()!=null){
            String where=Objects.toString(pg.getServerErrorMessage().getWhere(),"");
            for(String frame:where.lines().toList())if(frame.matches("PL/pgSQL function [a-zA-Z0-9_.,() \\[\\]]+ line [0-9]+ at [a-zA-Z ]+"))result.append(" | ").append(frame);
        }
        LAST_SQL.set(result.substring(0,Math.min(650,result.length())));
    }
    static String safeLastSql(){return Objects.toString(LAST_SQL.get(),"NO_NATIVE_SQL_ERROR");}
    private static final String CANDIDATE="ARGOP0ST_REROUTE_SQL_CANDIDATE";
    static void candidateCurrent()throws Exception{
        String value=System.getenv(CANDIDATE);if(value==null)return;
        Path file=Path.of(value);assertTrue(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS));assertFalse(Files.isSymbolicLink(file));assertTrue(Files.size(file)<250000);
        assertEquals(System.getenv(CANDIDATE+"_SHA256"),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))));
    }
    static void installCandidate(AdminOnboardingPostgresFixture fixture)throws Exception{installCandidate(fixture.database());}
    static void installCandidate(com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database db)throws Exception{
        String value=System.getenv(CANDIDATE);
        if(value!=null){
            candidateCurrent();assertTrue(db.runtime().matches("[a-z][a-z0-9_]*"));
            String sql=Files.readString(Path.of(value)).replace("${runtimeRole}",db.runtime());
            try(var c=db.migrationConnection();var statement=c.createStatement()){
                c.setAutoCommit(false);statement.execute("SET LOCAL argopost.operator_environment='TEST'");
                int index=0;
                for(var parsed:org.postgresql.core.Parser.parseJdbcSql(sql,true,false,true,false,false)){
                    index++;
                    try{statement.execute(parsed.nativeSql);}catch(SQLException failure){
                        var function=java.util.regex.Pattern.compile("FUNCTION (dispatch\\.[a-z_]+)").matcher(parsed.nativeSql);
                        String label=function.find()?function.group(1):"owner-or-constraint-statement";
                        throw new SQLException("REROUTE_CANDIDATE_STATEMENT_"+index+" "+label+" SQLSTATE="+failure.getSQLState(),failure.getSQLState(),failure);
                    }
                }
                c.commit();
            }
        }
        try(var c=db.runtimeConnection();var q=c.prepareStatement("SELECT to_regprocedure('dispatch.linehaul_reroute_command(uuid,uuid,bigint,text,uuid,uuid,text,jsonb)') IS NOT NULL");var rows=q.executeQuery()){
            assertTrue(rows.next());assertTrue(rows.getBoolean(1),"Canonical approval producer or explicitly source-bound private candidate required; absence never skips");
        }
    }
    private static LinehaulReroutes.OpsAccess access(JdbcOperationalStaffAdmission ops,OperationalStaffAdmission.Context c){return new LinehaulReroutes.OpsAccess(){
        public UUID accountId(){ops.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){ops.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){ops.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){ops.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){ops.requireCurrent(c,resource);}
    };}
    private static void denied(LinehaulReroutes.Code code,org.junit.jupiter.api.function.Executable action){assertEquals(code,assertThrows(LinehaulReroutes.Failure.class,action).code());}
    private static LinehaulReroutes.Command command(Scope s,String reason){
        var c=s.snapshot().context();var t=c.trip();var e=c.effectiveRoute();
        return new LinehaulReroutes.Command(t.id(),c.basis().reportId(),t.version(),t.assignment().id(),t.assignment().version(),t.manifestId(),t.manifestVersion(),t.seal().id(),e.routeVersion(),e.routeRevisionId(),c.cargoRevision(),reason,
            s.selections().stream().map(x->new LinehaulReroutes.Selection(x.shipmentId(),x.links())).toList());
    }
    void exercise(Scope s)throws Exception{
        var context=s.snapshot().context();var trip=context.trip();UUID origin=trip.route().originSiteId();UUID destination=s.selections().getFirst().links().getFirst().destinationSiteId();
        var jdbc=new JdbcTemplate(s.source());var nativeSource=new JdbcLinehaulReroutes(s.source(),true,"TEST");
        var routing=new JdbcLinehaulOccurrences(s.source(),false,"TEST",false,true);
        var original=command(s,"Approve genuine alternate Hub while preserving the Carrier-planned Final");UUID key=UUID.randomUUID();
        // The genuine minimum report Driver has no new-end phase authority.
        // Approval must deny it; the engine never supplies an IAM grant itself.
        denied(AUTHORITY_REQUIRED,()->s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->s.workflow().approve(c,origin,UUID.randomUUID(),original)));
        assertEquals(0,ownerCount(s,"dispatch.linehaul_reroute_revision"));
        s.grant(destination,"SITE_READ");s.grant(destination,"LINEHAUL_TRIP_READ");s.grant(origin,"LINEHAUL_HANDOVER");s.grant(destination,"LINEHAUL_HANDOVER");
        for(UUID endpoint:List.of(origin,trip.route().destinationSiteId(),destination))s.grant(endpoint,"LINEHAUL_TRANSPORT");
        var a=original;var stale=new LinehaulReroutes.Command(a.tripId(),a.reportId(),a.expectedVersion()+1,a.assignmentId(),a.assignmentVersion(),a.manifestId(),a.manifestVersion(),a.sealId(),a.routeVersion(),a.routeRevisionId(),a.cargoRevision(),a.reason(),a.selections());
        denied(PRECONDITION_STALE,()->s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->s.workflow().approve(c,origin,UUID.randomUUID(),stale)));
        assertEquals(0,ownerCount(s,"dispatch.linehaul_reroute_revision"));
        // A genuine result staged while policy is valid must still roll back if
        // the immutable approval policy expires before physical commit.
        Instant narrowed=Instant.now().plusSeconds(12);configurePolicy(s,1,narrowed);
        var staged=new AtomicReference<LinehaulReroutes.Result>();
        LAST_SQL.remove();
        RuntimeException expired=assertThrows(RuntimeException.class,()->s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->{
            var pending=s.workflow().approve(c,origin,key,original);staged.set(pending);
            assertEquals(2,pending.revision().policy().version());
            while(Instant.now().isBefore(narrowed.plusMillis(100))){
                try{Thread.sleep(50);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException("POLICY_EXPIRY_OBSERVATION_INTERRUPTED");}
            }
            return pending;
        }));
        assertNotNull(staged.get(),()->"REROUTE_APPROVAL_FAILED_BEFORE_EXPIRY_STAGE; "+safeExpiryFailure(expired));
        assertTrue(hasSqlFailure(expired,"TRANSFER_UNAVAILABLE"),
            ()->"The commit must fail specifically on current policy expiry; "+safeExpiryFailure(expired));
        assertEquals(0,ownerCount(s,"dispatch.linehaul_reroute_revision"));assertEquals(0,ownerCount(s,"dispatch.linehaul_reroute_item"));
        // Restore only the original cohort deadline; no actor/session/grant is renewed.
        configurePolicy(s,2,context.policy().expiresAt());
        var approved=s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->{
            var result=s.workflow().approve(c,origin,key,original);
            assertTrue(routing.readRouting(0,50).items().isEmpty(),"Uncommitted approval must never escape through the retained source");return result;
        });
        assertEquals(3,approved.revision().policy().version());assertEquals(context.policy().expiresAt(),approved.revision().policy().expiresAt());
        assertFalse(approved.receipt().replayed());assertEquals(trip.version()+1,approved.trip().version());assertEquals(trip.state(),approved.trip().state());
        assertEquals(trip.route(),approved.trip().route());assertEquals(trip.assignment(),approved.trip().assignment());assertEquals(trip.seal(),approved.trip().seal());
        assertEquals(destination,approved.effectiveRoute().effectiveLeg().destinationSiteId());assertEquals(1,approved.effectiveRoute().routeVersion());
        assertEquals(1,ownerCount(s,"dispatch.linehaul_reroute_revision"));assertEquals(1,ownerCount(s,"dispatch.linehaul_reroute_item"));
        var replay=s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->s.workflow().approve(c,origin,key,original));
        assertTrue(replay.receipt().replayed());assertEquals(approved.revision(),replay.revision());assertEquals(approved.trip(),replay.trip());
        var changed=command(s,"Different original intent must conflict");
        denied(IDEMPOTENCY_CONFLICT,()->s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->s.workflow().approve(c,origin,key,changed)));
        var escaped=new AtomicReference<LinehaulReroutes.RecordedView>();
        var recovered=s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->nativeSource.recover(access(s.ops(),c),origin,key,v->{
            escaped.set(v);for(var cargo:context.cargo())v.requireRecorded(cargo.parcelId(),cargo.shipmentId());
            denied(RESOURCE_NOT_FOUND,()->v.requireRecorded(UUID.randomUUID(),context.cargo().getFirst().shipmentId()));return v.result();
        }));
        assertEquals(replay,recovered);denied(AUTHORITY_REQUIRED,()->escaped.get().result());
        var history=s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->nativeSource.history(access(s.ops(),c),origin,trip.id(),0,1));
        assertEquals(List.of(approved),history.items());assertNull(history.nextRouteVersion());
        var feed=s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->routing.readRouting(0,50));
        assertEquals(1,feed.items().size());var event=feed.items().getFirst();assertEquals(LinehaulRoutingOccurrence.Type.LINEHAUL_REROUTE_APPROVED,event.type());
        assertEquals(approved.revision().id(),event.rerouteRevisionId());assertEquals(approved.revision().approvedAt(),event.occurredAt());assertEquals(trip.id(),event.tripId());
        assertEquals(new HashSet<>(context.cargo().stream().map(LinehaulReroutes.Cargo::parcelId).toList()),new HashSet<>(event.parcelIds()));
        assertEquals(Set.of("schemaVersion","id","position","shipmentId","parcelIds","type","occurredAt","siteCode","tripId","rerouteRevisionId","routeVersion"),JsonMapper.builder().build().valueToTree(event).propertyNames());
        assertEquals(event,s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->routing.findRouting(event.id()).orElseThrow()));
        assertEquals(List.of(event),s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->routing.forShipmentRouting(event.shipmentId(),0,50)).items());
        assertTrue(s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->routing.readRouting(event.position(),50)).items().isEmpty());
        // Recorded facts and original-key recovery outlive a stopped approval policy.
        configurePolicy(s,3,Instant.now().minusSeconds(1));
        assertEquals(replay,s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->s.workflow().approve(c,origin,key,original)));
        assertEquals(List.of(event),s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->routing.readRouting(0,50)).items());
        denied(TRANSFER_UNAVAILABLE,()->s.ops().execute("reroute-approval-component",UUID.randomUUID(),c->s.workflow().approve(c,origin,UUID.randomUUID(),original)));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch' AND p.proname LIKE 'linehaul_reroute_%' AND has_function_privilege(current_user,p.oid,'EXECUTE')",Integer.class));
        for(String table:List.of("linehaul_reroute_policy","linehaul_reroute_revision","linehaul_reroute_item"))
            assertFalse(jdbc.queryForObject("SELECT has_table_privilege(current_user,?,'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')",Boolean.class,"dispatch."+table));
        assertEquals(1,ownerCount(s,"dispatch.linehaul_reroute_revision"));
    }
    private static boolean hasSqlFailure(Throwable error,String expected){
        for(Throwable cause=error;cause!=null;cause=cause.getCause())if(cause instanceof SQLException sql&&("ERROR: "+expected).equals(Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("")))return true;
        return false;
    }
    private static String safeExpiryFailure(Throwable error){
        var causes=new ArrayList<String>();
        for(Throwable cause=error;cause!=null&&causes.size()<8;cause=cause.getCause()){
            String type=cause.getClass().getSimpleName();
            if(cause instanceof SQLException sql){
                for(SQLException linked=sql;linked!=null&&causes.size()<8;linked=linked.getNextException()){
                    String state=Objects.toString(linked.getSQLState(),"");
                    causes.add(linked.getClass().getSimpleName()+"[SQLSTATE="+(state.matches("[A-Z0-9]{5}")?state:"UNKNOWN")+"]");
                }
            }else if(cause instanceof IdentityCommandFailure identity){
                causes.add(type+"["+identity.code().name()+"]");
            }else if(cause instanceof LinehaulReroutes.Failure reroute){
                causes.add(type+"["+reroute.code().name()+"]");
            }else{
                causes.add(type);
            }
        }
        return "causes="+causes+", jdbcLast="+safeLastSql();
    }
    private static void configurePolicy(Scope s,long expected,Instant expires)throws Exception{
        try(var c=s.fixture().database().migrationConnection();var statement=c.createStatement()){
            c.setAutoCommit(false);statement.execute("SET LOCAL ROLE "+s.fixture().database().owner());statement.execute("SET LOCAL argopost.operator_environment='TEST'");
            try(var q=c.prepareStatement("SELECT dispatch.configure_local_reroute_policy('TEST',?,'NETWORK_REROUTE_LOCAL_V1',?)")){q.setLong(1,expected);q.setTimestamp(2,Timestamp.from(expires));assertTrue(q.executeQuery().next());}c.commit();
        }
    }
    private static int ownerCount(Scope s,String table)throws Exception{
        assertTrue(Set.of("dispatch.linehaul_reroute_revision","dispatch.linehaul_reroute_item").contains(table));
        try(var c=s.fixture().database().migrationConnection();var q=c.createStatement()){
            q.execute("SET ROLE "+s.fixture().database().owner());try(var rows=q.executeQuery("SELECT count(*) FROM "+table)){assertTrue(rows.next());return rows.getInt(1);}
        }
    }
}
