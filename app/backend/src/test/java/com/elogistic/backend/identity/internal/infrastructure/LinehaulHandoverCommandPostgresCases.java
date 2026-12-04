package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcStationParcelReads;
import com.elogistic.backend.workflow.internal.LinehaulHandoverWorkflow;
import com.elogistic.backend.workflow.internal.LinehaulPlanningWorkflow;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.*;
import org.springframework.transaction.TransactionDefinition;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;
import static org.junit.jupiter.api.Assertions.*;

/** Continues genuine upstream browser/Booking/Intake/Seal records. Native token
 * verifier/checklist inputs are component fixtures, not real Mobile acceptance. */
final class LinehaulHandoverCommandPostgresCases {
    private static LinehaulHandover.OpsAccess ops(JdbcOperationalStaffAdmission admission,OperationalStaffAdmission.Context c){return new LinehaulHandover.OpsAccess(){
        public UUID accountId(){admission.requireCurrent(c);return c.actor().accountId();}public UUID sessionId(){admission.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){admission.requireCurrent(c);return c.actor().securityVersion();}public UUID requestId(){admission.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){admission.requireCurrent(c,resource);}
    };}
    private static LinehaulHandover.CourierAccess courier(JdbcCourierAdmission admission,CourierAdmission.Context c){return new LinehaulHandover.CourierAccess(){
        public UUID accountId(){admission.requireCurrent(c);return c.actor().accountId();}public UUID sessionId(){admission.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){admission.requireCurrent(c);return c.actor().securityVersion();}public UUID requestId(){admission.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){admission.requireCurrent(c,resource);}
    };}
    private static LinehaulHandover.Result result(LinehaulHandover.View view){return new LinehaulHandover.Result(view.workspace(),view.receipt());}
    private static String fixtureName(AdminOnboardingPostgresFixture fixture,UUID account)throws Exception{
        try(var connection=fixture.database().migrationConnection();var statement=connection.createStatement()){
            statement.execute("SET ROLE "+fixture.database().owner());
            try(var q=connection.prepareStatement("SELECT coalesce(s.exact_email,a.username) FROM identity.user_account a LEFT JOIN identity.local_staff_principal s ON s.account_id=a.id WHERE a.id=?")){
                q.setObject(1,account);try(var r=q.executeQuery()){assertTrue(r.next());return r.getString(1);}
            }
        }
    }
    private static Map<String,String> immutable(AdminOnboardingPostgresFixture fixture)throws Exception{
        var hashes=new TreeMap<String,String>();try(var connection=fixture.database().migrationConnection();var q=connection.createStatement()){
            q.execute("SET ROLE "+fixture.database().owner());
            for(String table:List.of("orders.pilot_shipment","orders.pilot_parcel","orders.pilot_tracking_event","orders.pilot_parcel_event","pricing.pilot_quote","finance.pilot_shipping_obligation","dispatch.station_manifest","dispatch.station_manifest_revision","dispatch.station_manifest_item","dispatch.station_manifest_seal"))
                try(var r=q.executeQuery("SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+table+" t")){assertTrue(r.next());hashes.put(table,r.getString(1));}
        }return hashes;
    }
    void exercise(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID site)throws Exception{
        var before=immutable(fixture);var jdbc=new JdbcTemplate(source);UUID staff;
        var edge=Instant.parse("2026-12-04T00:00:00.123456500Z");
        var precision=jdbc.queryForMap("SELECT (?::timestamptz)::text AS jdbc_value,(?::timestamptz)::text AS text_value",Timestamp.from(edge),edge.toString());
        java.nio.file.Files.writeString(java.nio.file.Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")).resolve("linehaul-timestamp-precision-safe.txt"),precision.toString());
        try(var connection=fixture.database().migrationConnection();var statement=connection.createStatement()){
            statement.execute("SET ROLE "+fixture.database().owner());
            try(var q=connection.prepareStatement("SELECT g.account_id FROM dispatch.operational_site_assignment g JOIN identity.local_staff_principal p ON p.account_id=g.account_id WHERE g.site_id=? AND g.permission='TRANSFER_PREPARE' AND g.state='ACTIVE' AND p.purpose='OPERATIONS'")){
                q.setObject(1,site);try(var r=q.executeQuery()){assertTrue(r.next());staff=r.getObject(1,UUID.class);assertFalse(r.next());}
            }
        }
        var system=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        try(var root=system.loginIdentity(new IdentitySessionCommands.Login(fixtureName(fixture,fixture.rootAccount()),password,UUID.randomUUID()))){
            var claim=root.access();UUID request=UUID.randomUUID();
            CurrentSessionAdmission requests=(operation,id)->{if(operation!=CurrentSessionAdmission.Operation.CURRENT_SESSION || !request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
                return new CurrentSessionAdmission.Context(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt());};
            var administration=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");
            var workforce=new JdbcWorkforceCommands(source,administration,fixture.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
            Instant until=Instant.now().plusSeconds(900);
            LinehaulPlanningCommandPostgresCases.grant(source,request,staff,site,"TRANSFER_HANDOVER",until,administration,workforce,assignments);
            var opsSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            UUID driver,trip;
            try(var firstOps=opsSessions.loginIdentity(new IdentitySessionCommands.Login(fixtureName(fixture,staff),password,UUID.randomUUID()))){
                var admission=StationSortingCommandPostgresCases.admission(source,firstOps.access());
                var summary=admission.execute("scoped-issued-ops",UUID.randomUUID(),c->new JdbcLinehaulHandover(source,true,"TEST").list(ops(admission,c),site,null,25)).items().getFirst();
                driver=summary.assignment().driverId();trip=summary.id();assertEquals(2,summary.version());
            }
            LinehaulPlanningCommandPostgresCases.grant(source,request,driver,site,"LINEHAUL_HANDOVER",until,administration,workforce,assignments);
            var courierSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            try(var opsLogin=opsSessions.loginIdentity(new IdentitySessionCommands.Login(fixtureName(fixture,staff),password,UUID.randomUUID()));
                var driverLogin=courierSessions.loginIdentity(new IdentitySessionCommands.Login(fixtureName(fixture,driver),password,UUID.randomUUID()))){
                var oa=StationSortingCommandPostgresCases.admission(source,opsLogin.access());var grant=driverLogin.access();
                var ca=new JdbcCourierAdmission(source,token->{assertEquals("scoped-handover-courier",token);return new CustomerAccessVerifier.Claim(grant.sessionId(),grant.accountId(),grant.authVersion(),grant.issuedAt(),grant.expiresAt());},(id,session)->assertEquals(grant.sessionId(),session),Clock.systemUTC());
                var handover=new JdbcLinehaulHandover(source,true,"TEST");
                var flow=new LinehaulHandoverWorkflow(oa,ca,handover,new JdbcStationParcelReads(source,true),
                    new LinehaulPlanningWorkflow(oa,ca,new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),new JdbcLinehaulPlanning(source,true,"TEST"),new JdbcStationParcelReads(source,true),new JdbcOperationsCoverageReads(source,true,"TEST"),true));
                var planningFlow=new LinehaulPlanningWorkflow(oa,ca,new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),new JdbcLinehaulPlanning(source,true,"TEST"),new JdbcStationParcelReads(source,true),new JdbcOperationsCoverageReads(source,true,"TEST"),true);
                UUID planningKey;
                try(var connection=fixture.database().migrationConnection();var q=connection.createStatement()){
                    q.execute("SET ROLE "+fixture.database().owner());
                    try(var p=connection.prepareStatement("SELECT operation_key FROM dispatch.station_command_receipt WHERE actor_id=? AND site_id=? AND target_id=? AND operation='TRIP_REASSIGN'")){
                        p.setObject(1,staff);p.setObject(2,site);p.setObject(3,trip);try(var r=p.executeQuery()){assertTrue(r.next());planningKey=r.getObject(1,UUID.class);assertFalse(r.next());}
                    }
                }
                var originalPlan=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->planningFlow.recover(c,site,planningKey));
                Function<Function<OperationalStaffAdmission.Context,LinehaulHandover.Result>,LinehaulHandover.Result> asOps=work->oa.execute("scoped-issued-ops",UUID.randomUUID(),work);
                var workspace=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->handover.detail(ops(oa,c),site,trip,LinehaulHandover.View::workspace));
                assertEquals("ASSIGNED",workspace.trip().state());assertNull(workspace.handover());assertEquals(2,workspace.trip().items().size());
                oa.execute("scoped-issued-ops",UUID.randomUUID(),c->handover.detail(ops(oa,c),site,trip,v->{var b=v.workspace().trip().items().getFirst();assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->v.requireCommittedOrigin(b.parcelId(),b.shipmentId())).code());return null;}));
                var confirm=new LinehaulHandover.Command(trip,2,null,new LinehaulHandover.Checklist(true,true));
                assertEquals(STATE_CONFLICT,assertThrows(LinehaulPlanning.Failure.class,()->ca.execute("scoped-handover-courier",UUID.randomUUID(),c->flow.courierCommand(c,UUID.randomUUID(),LinehaulHandover.Operation.SCAN,new LinehaulHandover.Command(trip,2,new LinehaulHandover.Scan(LinehaulHandover.ScanKind.SEAL,UUID.randomUUID().toString()),null)))).code());
                assertTrue(ca.execute("scoped-handover-courier",UUID.randomUUID(),c->flow.courierDetail(c,trip)).trip().items().stream().allMatch(i->i.barcode()!=null));
                assertEquals(STATE_CONFLICT,assertThrows(LinehaulPlanning.Failure.class,()->ca.execute("scoped-handover-courier",UUID.randomUUID(),c->handover.courierCommand(courier(ca,c),UUID.randomUUID(),LinehaulHandover.Operation.CONFIRM,confirm,LinehaulHandoverCommandPostgresCases::result))).code());
                var scans=new ArrayList<LinehaulHandover.Scan>();scans.add(new LinehaulHandover.Scan(LinehaulHandover.ScanKind.SEAL,workspace.trip().seal().id().toString()));
                var bindings=workspace.trip().items().stream().map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
                var labels=ca.execute("scoped-handover-courier",UUID.randomUUID(),c->handover.courierDetail(courier(ca,c),trip,v->new JdbcStationParcelReads(source,true).labels(new StationParcelReads.Access(){
                    public void requireCurrent(Object resource){v.requireCurrent(resource);}public void requireHeld(StationParcelReads.Binding b){v.requireHeld(b.parcelId(),b.shipmentId());}},bindings)));
                for(var label:labels)scans.add(new LinehaulHandover.Scan(LinehaulHandover.ScanKind.PARCEL,label.barcode()));
                UUID scanKey=UUID.randomUUID();LinehaulHandover.Result original=null;
                for(var scan:scans){var command=new LinehaulHandover.Command(trip,2,scan,null);UUID key=original==null?scanKey:UUID.randomUUID();
                    var response=ca.execute("scoped-handover-courier",UUID.randomUUID(),c->handover.courierCommand(courier(ca,c),key,LinehaulHandover.Operation.SCAN,command,LinehaulHandoverCommandPostgresCases::result));if(original==null)original=response;
                    var opsResult=asOps.apply(c->handover.command(ops(oa,c),site,UUID.randomUUID(),LinehaulHandover.Operation.SCAN,command,null,LinehaulHandoverCommandPostgresCases::result));assertEquals(2,opsResult.workspace().trip().version());
                }
                var driverConfirmed=ca.execute("scoped-handover-courier",UUID.randomUUID(),c->handover.courierCommand(courier(ca,c),UUID.randomUUID(),LinehaulHandover.Operation.CONFIRM,confirm,LinehaulHandoverCommandPostgresCases::result));
                assertTrue(driverConfirmed.workspace().driverConfirmed());assertNull(driverConfirmed.workspace().handover());assertEquals(before,immutable(fixture));
                assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='SITE'",Integer.class));
                var finalCommand=new LinehaulHandover.Command(trip,2,null,null);UUID finalKey=UUID.randomUUID();
                // A late owning audit failure must undo physical holders, movement,
                // immutable occurrence, Trip revision and original-key receipt together.
                UUID faultKey=UUID.randomUUID();
                fixture.database().ownerExecute("CREATE FUNCTION dispatch.reject_handover_commit_test() RETURNS TRIGGER LANGUAGE plpgsql AS $$ BEGIN IF NEW.operation='HANDOVER_OPS_CONFIRM' THEN RAISE EXCEPTION 'SYNTHETIC_HANDOVER_COMMIT_FAILURE';END IF;RETURN NULL;END $$;CREATE CONSTRAINT TRIGGER reject_handover_commit_test AFTER INSERT ON dispatch.station_command_audit DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.reject_handover_commit_test()");
                try{assertThrows(RuntimeException.class,()->asOps.apply(c->flow.command(c,site,faultKey,LinehaulHandover.Operation.CONFIRM,finalCommand)));}
                finally{fixture.database().ownerExecute("DROP TRIGGER reject_handover_commit_test ON dispatch.station_command_audit;DROP FUNCTION dispatch.reject_handover_commit_test()");}
                assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='SITE' AND custody_version=1",Integer.class));
                assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->asOps.apply(c->flow.recover(c,site,faultKey))).code());
                try(var connection=fixture.database().migrationConnection();var q=connection.createStatement()){
                    q.execute("SET ROLE "+fixture.database().owner());
                    for(String table:List.of("custody_movement","custody_movement_item","linehaul_shipment_occurrence"))try(var r=q.executeQuery("SELECT count(*) FROM dispatch."+table)){assertTrue(r.next());assertEquals(0,r.getInt(1));}
                }
                LinehaulHandover.Result completed;
                try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
                    var ready=new java.util.concurrent.CountDownLatch(2);var go=new java.util.concurrent.CountDownLatch(1);var calls=new ArrayList<java.util.concurrent.Future<LinehaulHandover.Result>>();
                    for(int n=0;n<2;n++)calls.add(pool.submit(()->{ready.countDown();assertTrue(go.await(5,java.util.concurrent.TimeUnit.SECONDS));return asOps.apply(c->flow.command(c,site,finalKey,LinehaulHandover.Operation.CONFIRM,finalCommand));}));
                    assertTrue(ready.await(5,java.util.concurrent.TimeUnit.SECONDS));go.countDown();completed=calls.getFirst().get(20,java.util.concurrent.TimeUnit.SECONDS);var duplicate=calls.get(1).get(20,java.util.concurrent.TimeUnit.SECONDS);
                    assertEquals(completed.workspace(),duplicate.workspace());assertNotEquals(completed.receipt().replayed(),duplicate.receipt().replayed());
                }
                assertEquals("HANDOVER_CONFIRMED",completed.workspace().trip().state());assertEquals(3,completed.workspace().trip().version());assertEquals(2,completed.workspace().trip().assignment().version());assertNotNull(completed.workspace().handover());assertFalse(completed.workspace().canHandover());
                var replay=asOps.apply(c->flow.command(c,site,finalKey,LinehaulHandover.Operation.CONFIRM,finalCommand));assertTrue(replay.receipt().replayed());assertEquals(completed.workspace(),replay.workspace());
                assertEquals(labels,ca.execute("scoped-handover-courier",UUID.randomUUID(),c->flow.courierDetail(c,trip)).trip().items().stream().map(i->new StationParcelReads.Label(i.parcelId(),i.shipmentId(),i.barcode())).toList());
                assertEquals(before,immutable(fixture));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='SITE'",Integer.class));
                assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='COURIER' AND current_courier_id=? AND custody_version=2",Integer.class,driver));
                var recorded=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->handover.recover(ops(oa,c),site,finalKey,v->new JdbcStationParcelReads(source,true).recordedLabels(new StationParcelReads.RecordedAccess(){
                    public void requireCurrent(Object resource){v.requireCurrent(resource);}public void requireRecorded(StationParcelReads.Binding b){v.requireRecorded(b.parcelId(),b.shipmentId());}},bindings)));
                assertEquals(labels,recorded);
                assertEquals(originalPlan,oa.execute("scoped-issued-ops",UUID.randomUUID(),c->planningFlow.recover(c,site,planningKey)),"Planning receipt labels remain recoverable after physical custody changes");
                assertEquals(labels,oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.detail(c,site,trip)).trip().items().stream().map(i->new StationParcelReads.Label(i.parcelId(),i.shipmentId(),i.barcode())).toList(),"Fresh origin detail uses committed membership, never present origin custody");
                LinehaulHandover.View[] escaped={null};
                oa.execute("scoped-issued-ops",UUID.randomUUID(),c->handover.detail(ops(oa,c),site,trip,v->{
                    escaped[0]=v;var binding=bindings.getFirst();v.requireCommittedOrigin(binding.parcelId(),binding.shipmentId());
                    assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->v.requireHeld(binding.parcelId(),binding.shipmentId())).code());
                    assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->v.requireRecorded(binding.parcelId(),binding.shipmentId())).code());
                    assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->v.requireCommittedOrigin(binding.parcelId(),UUID.randomUUID())).code());return null;
                }));
                assertEquals(AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->escaped[0].requireCommittedOrigin(bindings.getFirst().parcelId(),bindings.getFirst().shipmentId())).code());
                ca.execute("scoped-handover-courier",UUID.randomUUID(),c->handover.courierDetail(courier(ca,c),trip,v->{var b=bindings.getFirst();assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->v.requireCommittedOrigin(b.parcelId(),b.shipmentId())).code());return null;}));
                // A separately activated native Ops component-test principal:
                // do not guess credentials of the upstream browser's own actor.
                // This disposable fixture never provisions original5743 accounts.
                String otherName="origin-reader-"+UUID.randomUUID()+"@example.invalid";
                UUID other=workforce.invite(request,UUID.randomUUID(),new WorkforceCommands.Invitation("Synthetic origin detail reader",otherName,WorkforceCommands.Purpose.OPERATIONS,"Owned origin detail component fixture")).targetId();
                var outbox=JdbcInvitationOutbox.operations(source,fixture.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2)),Clock.systemUTC());
                var lease=outbox.claim().orElseThrow();byte[] token;try(var delivery=outbox.open(lease)){token=delivery.token().clone();}outbox.complete(lease,JdbcInvitationOutbox.Outcome.SENT);
                try{new JdbcStaffInvitationActivation(source,fixture.protection(),Clock.systemUTC(),true).accept(jdbc.queryForObject("SELECT proof_id FROM identity.invitation_outbox WHERE account_id=?",UUID.class,other),token,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(token,(byte)0);}
                LinehaulPlanningCommandPostgresCases.grant(source,request,other,site,"SITE_READ",until,administration,workforce,assignments);
                var readGrant=LinehaulPlanningCommandPostgresCases.grant(source,request,other,site,"TRANSFER_READ",until,administration,workforce,assignments);
                // Preserve the existing linehaul four-read prerequisite rather
                // than weakening it to SITE_READ/TRANSFER_READ alone.
                try(var login=opsSessions.loginIdentity(new IdentitySessionCommands.Login(otherName,password,UUID.randomUUID()))){
                    var reader=StationSortingCommandPostgresCases.admission(source,login.access());
                    assertEquals(AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->reader.execute("scoped-issued-ops",UUID.randomUUID(),c->handover.detail(ops(reader,c),site,trip,LinehaulHandover.View::workspace))).code());
                }
                for(String permission:List.of("STATION_INVENTORY_READ","STATION_MANIFEST_READ"))LinehaulPlanningCommandPostgresCases.grant(source,request,other,site,permission,until,administration,workforce,assignments);
                try(var login=opsSessions.loginIdentity(new IdentitySessionCommands.Login(fixtureName(fixture,other),password,UUID.randomUUID()))){
                    var reader=StationSortingCommandPostgresCases.admission(source,login.access());
                    var readerFlow=new LinehaulHandoverWorkflow(reader,ca,handover,new JdbcStationParcelReads(source,true),planningFlow);
                    var detail=reader.execute("scoped-issued-ops",UUID.randomUUID(),c->readerFlow.detail(c,site,trip));
                    assertEquals(labels,detail.trip().items().stream().map(i->new StationParcelReads.Label(i.parcelId(),i.shipmentId(),i.barcode())).toList());assertFalse(detail.canHandover());
                    assertThrows(LinehaulPlanning.Failure.class,()->reader.execute("scoped-issued-ops",UUID.randomUUID(),c->readerFlow.recover(c,site,finalKey)),"Origin detail never discloses another actor's own receipt");
                    administration.execute(request,other,c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(other,readGrant.version(),"REVOKE_SITE",null,readGrant.id(),null,null,null,"Owned origin detail revoke verification"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),readGrant.version());});
                    assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->reader.execute("scoped-issued-ops",UUID.randomUUID(),c->readerFlow.detail(c,site,trip))).code(),"Revocation invalidates the old native session");
                    try(var fresh=opsSessions.loginIdentity(new IdentitySessionCommands.Login(otherName,password,UUID.randomUUID()))){
                        var current=StationSortingCommandPostgresCases.admission(source,fresh.access());
                        var currentFlow=new LinehaulHandoverWorkflow(current,ca,handover,new JdbcStationParcelReads(source,true),planningFlow);
                        assertEquals(AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->current.execute("scoped-issued-ops",UUID.randomUUID(),c->currentFlow.detail(c,site,trip))).code(),"A fresh native session cannot restore a revoked exact-site read grant");
                    }
                }
                assertEquals(before,immutable(fixture));
                var transaction=new TransactionTemplate(new DataSourceTransactionManager(source));transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
                var events=transaction.execute(status->new JdbcLinehaulOccurrences(source,true,"TEST").read(0,50));assertNotNull(events);assertEquals(1,events.items().size());assertEquals(new HashSet<>(bindings.stream().map(StationParcelReads.Binding::parcelId).toList()),new HashSet<>(events.items().getFirst().parcelIds()));
                var again=transaction.execute(status->new JdbcLinehaulOccurrences(source,true,"TEST").read(0,50));assertEquals(events,again);
                var event=events.items().getFirst();
                var byShipment=transaction.execute(status->new JdbcLinehaulOccurrences(source,true,"TEST").forShipment(event.shipmentId(),0,50));assertEquals(events,byShipment);
                var byId=transaction.execute(status->new JdbcLinehaulOccurrences(source,true,"TEST").find(event.id()));assertEquals(Optional.of(event),byId);
                assertTrue(transaction.execute(status->new JdbcLinehaulOccurrences(source,true,"TEST").forShipment(UUID.randomUUID(),0,50)).items().isEmpty());
                assertTrue(transaction.execute(status->new JdbcLinehaulOccurrences(source,true,"TEST").find(UUID.randomUUID())).isEmpty());
                var lostResult=ca.execute("scoped-handover-courier",UUID.randomUUID(),c->handover.courierRecover(courier(ca,c),scanKey,LinehaulHandoverCommandPostgresCases::result));
                assertEquals(Objects.requireNonNull(original).workspace(),lostResult.workspace());assertTrue(lostResult.receipt().replayed());
            }
        }
    }
}
