package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.admin.AdminCommandAdmission;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.workflow.internal.LinehaulReceivingWorkflow;
import com.elogistic.backend.workflow.internal.StationInventoryQueries;
import com.elogistic.backend.orders.internal.infrastructure.JdbcStationParcelReads;
import java.sql.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Existing genuine browser/Booking/Intake/Seal/handover cohort. Native verifier
 * and physical observations below are component fixtures, never Mobile acceptance. */
final class LinehaulReceivingCommandPostgresCases {
    private final ReleasedCompletionCohortConsumer completionConsumer;
    private final CourierNativeHttpsPreparation finalDevice;
    private final CurrentLegCommandPostgresCases.FinanceReady financeReady;
    private final boolean incidentReports;
    LinehaulReceivingCommandPostgresCases(){this(ReleasedCompletionCohortConsumer.DEFAULT);}
    LinehaulReceivingCommandPostgresCases(ReleasedCompletionCohortConsumer completionConsumer){this(completionConsumer,false);}
    private final NativeCodCohortProof.Original cod;
    LinehaulReceivingCommandPostgresCases(ReleasedCompletionCohortConsumer completionConsumer,boolean incidentReports){this(completionConsumer,incidentReports,null);}
    LinehaulReceivingCommandPostgresCases(ReleasedCompletionCohortConsumer completionConsumer,boolean incidentReports,NativeCodCohortProof.Original cod){
        this(completionConsumer,incidentReports,cod,null);
    }
    LinehaulReceivingCommandPostgresCases(ReleasedCompletionCohortConsumer completionConsumer,boolean incidentReports,
            NativeCodCohortProof.Original cod,CourierNativeHttpsPreparation finalDevice){
        this(completionConsumer,incidentReports,cod,finalDevice,null);
    }
    LinehaulReceivingCommandPostgresCases(ReleasedCompletionCohortConsumer completionConsumer,boolean incidentReports,
            NativeCodCohortProof.Original cod,CourierNativeHttpsPreparation finalDevice,
            CurrentLegCommandPostgresCases.FinanceReady financeReady){
        if(finalDevice!=null && (cod==null || incidentReports) || financeReady!=null && finalDevice==null)
            throw new IllegalStateException("E_ONLY");
        this.finalDevice=finalDevice;
        this.financeReady=financeReady;
        this.cod=cod;
        this.completionConsumer=Objects.requireNonNull(completionConsumer);this.incidentReports=incidentReports;
    }
    private static LinehaulTransport.Access courier(JdbcCourierAdmission issuer,CourierAdmission.Context c){return new LinehaulTransport.Access(){
        public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){issuer.requireCurrent(c,resource);}
    };}
    private static LinehaulReceiving.Access ops(JdbcOperationalStaffAdmission issuer,OperationalStaffAdmission.Context c){return new LinehaulReceiving.Access(){
        public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){issuer.requireCurrent(c,resource);}
    };}
    private static LinehaulTransport.Result transport(LinehaulTransport.View v){return new LinehaulTransport.Result(v.workspace(),v.receipt());}
    private static LinehaulReceiving.Result receiving(LinehaulReceiving.View v){return new LinehaulReceiving.Result(v.workspace(),v.receipt());}
    private static String username(AdminOnboardingPostgresFixture fixture,UUID account)throws Exception{
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+fixture.database().owner());
            try(var q=c.prepareStatement("SELECT coalesce(p.exact_email,a.username) FROM identity.user_account a LEFT JOIN identity.local_staff_principal p ON p.account_id=a.id WHERE a.id=?")){
                q.setObject(1,account);try(var r=q.executeQuery()){assertTrue(r.next());return r.getString(1);}
            }
        }
    }
    private static String scalar(AdminOnboardingPostgresFixture fixture,String sql)throws Exception{
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+fixture.database().owner());try(var r=s.executeQuery(sql)){assertTrue(r.next());return r.getString(1);}
        }
    }
    private static Map<String,String> immutable(AdminOnboardingPostgresFixture fixture)throws Exception{
        var values=new TreeMap<String,String>();
        for(String table:List.of("pricing.pilot_quote","orders.pilot_shipment","orders.pilot_parcel","orders.pilot_tracking_event","orders.pilot_parcel_event",
            "finance.pilot_shipping_obligation","dispatch.station_manifest","dispatch.station_manifest_revision","dispatch.station_manifest_item","dispatch.station_manifest_seal",
            "dispatch.linehaul_trip_assignment","dispatch.linehaul_manifest_allocation"))
            values.put(table,scalar(fixture,"SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+table+" t"));
        values.put("originalIntake",scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t)-ARRAY['current_holder_kind','current_site_code','current_courier_id','custody_version','current_movement_id'] ORDER BY t.parcel_id)::text) FROM dispatch.pilot_custody t"));
        return values;
    }
    private static String holders(AdminOnboardingPostgresFixture fixture)throws Exception{
        return scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY t.parcel_id)::text) FROM dispatch.pilot_custody t");
    }
    /** Read-only observer under the existing NOLOGIN owner of Network evidence;
     * the application Runtime and schema owner receive no table privileges. */
    private static String networkEvidence(AdminOnboardingPostgresFixture fixture)throws Exception{
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE dispatch_network_writer");
            try(var r=s.executeQuery("SELECT md5(jsonb_build_object('receipts',(SELECT jsonb_agg(to_jsonb(t) ORDER BY t.actor_id,t.operation_key) FROM dispatch.network_command_receipt t),'audit',(SELECT jsonb_agg(to_jsonb(t) ORDER BY t.id) FROM dispatch.network_command_audit t))::text)")){
                assertTrue(r.next());return r.getString(1);
            }
        }
    }
    // Test-owner read-only SQL guard probe. These copied identifiers are metadata,
    // never an escaped admission or authority for an application command.
    private record NetworkFacts(UUID actor,UUID session,long auth,UUID realm,String environment){}
    private static boolean openNetworkWork(AdminOnboardingPostgresFixture fixture,NetworkFacts facts,UUID site)throws Exception{
        try(var connection=fixture.database().migrationConnection();var role=connection.createStatement()){
            role.execute("SET ROLE "+fixture.database().owner());
            try(var q=connection.prepareStatement("SELECT dispatch.network_site_has_open_custody(?,?,?,?,?,(SELECT code FROM dispatch.carrier_site WHERE id=?))")){
                q.setObject(1,facts.actor());q.setObject(2,facts.session());q.setLong(3,facts.auth());q.setObject(4,facts.realm());q.setString(5,facts.environment());q.setObject(6,site);
                try(var r=q.executeQuery()){assertTrue(r.next());return r.getBoolean(1);}
            }
        }
    }
    private static <T>List<T> concurrently(java.util.concurrent.Callable<T> action)throws Exception{
        try(var executor=java.util.concurrent.Executors.newFixedThreadPool(2)){
            var start=new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<T> run=()->{assertTrue(start.await(10,java.util.concurrent.TimeUnit.SECONDS));return action.call();};
            var first=executor.submit(run);var second=executor.submit(run);start.countDown();
            return List.of(first.get(30,java.util.concurrent.TimeUnit.SECONDS),second.get(30,java.util.concurrent.TimeUnit.SECONDS));
        }
    }
    void exercise(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID origin,UUID destination,
                  AdminCommandAdmission network,CarrierNetworkCommands registry,UUID networkRequest)throws Exception{
        exercise(fixture,source,password,origin,destination,network,registry,networkRequest,false);
    }
    void exercise(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID origin,UUID destination,
                  AdminCommandAdmission network,CarrierNetworkCommands registry,UUID networkRequest,boolean negatives)throws Exception{
        exercise(fixture,source,password,origin,destination,network,registry,networkRequest,negatives,false);
    }
    void exercise(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID origin,UUID destination,
                  AdminCommandAdmission network,CarrierNetworkCommands registry,UUID networkRequest,boolean negatives,boolean nextLeg)throws Exception{
        exercise(fixture,source,password,origin,destination,network,registry,networkRequest,negatives,nextLeg,false);
    }
    void exercise(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID origin,UUID destination,
                  AdminCommandAdmission network,CarrierNetworkCommands registry,UUID networkRequest,boolean negatives,boolean nextLeg,boolean freshRestrictions)throws Exception{
        exercise(fixture,source,password,origin,destination,network,registry,networkRequest,negatives,nextLeg,freshRestrictions,false);
    }
    void exercise(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID origin,UUID destination,
                  AdminCommandAdmission network,CarrierNetworkCommands registry,UUID networkRequest,boolean negatives,boolean nextLeg,boolean freshRestrictions,boolean cleanAssignment)throws Exception{
        exercise(fixture,source,password,origin,destination,network,registry,networkRequest,negatives,nextLeg,freshRestrictions,cleanAssignment,false);
    }
    void exercise(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID origin,UUID destination,
                  AdminCommandAdmission network,CarrierNetworkCommands registry,UUID networkRequest,boolean negatives,boolean nextLeg,boolean freshRestrictions,boolean cleanAssignment,boolean release)throws Exception{
        exercise(fixture,source,password,origin,destination,network,registry,networkRequest,negatives,nextLeg,freshRestrictions,cleanAssignment,release?1:0);
    }
    void exercise(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID origin,UUID destination,
                  AdminCommandAdmission network,CarrierNetworkCommands registry,UUID networkRequest,boolean negatives,boolean nextLeg,boolean freshRestrictions,boolean cleanAssignment,int releaseVariant)throws Exception{
        UUID trip,driver,staff;long initialVersion;
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+fixture.database().owner());
            try(var q=c.prepareStatement("SELECT t.id,t.version,a.driver_id FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_assignment a ON a.id=t.assignment_id WHERE t.origin_site_id=? AND t.destination_site_id=? AND t.state='HANDOVER_CONFIRMED'")){
                q.setObject(1,origin);q.setObject(2,destination);try(var r=q.executeQuery()){assertTrue(r.next());trip=r.getObject(1,UUID.class);initialVersion=r.getLong(2);driver=r.getObject(3,UUID.class);assertFalse(r.next());}
            }
            try(var q=c.prepareStatement("SELECT g.account_id FROM dispatch.operational_site_assignment g JOIN identity.local_staff_principal p ON p.account_id=g.account_id WHERE g.site_id=? AND g.permission='TRANSFER_PREPARE' AND g.state='ACTIVE' AND p.purpose='OPERATIONS'")){
                q.setObject(1,origin);try(var r=q.executeQuery()){assertTrue(r.next());staff=r.getObject(1,UUID.class);assertFalse(r.next());}
            }
        }
        var original=immutable(fixture);Instant starts=Instant.now().plusSeconds(2);
        var base=NetworkRegistryPostgresCases.site("Genuine destination receiving Hub","SIM-A2","ACTIVE",starts,false);
        var config=new CarrierNetworkCommands.SiteConfiguration(base.name(),base.locationText(),base.areaCode(),base.latitude(),base.longitude(),base.timezone(),base.operatingHours(),List.of("SITE_READ","LINEHAUL_RECEIVING"),base.state(),base.effectiveFrom(),base.effectiveTo());
        var configured=network.executeNetwork(networkRequest,c->registry.reviseSite(c,UUID.randomUUID(),destination,1,config,"Owned component receiving capability"));assertEquals(2,configured.committedVersion());
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        while(Instant.now().isBefore(starts)){assertTrue(System.nanoTime()<deadline,"RECEIVING_SITE_EFFECTIVE_DEADLINE");Thread.sleep(25);}
        var system=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        try(var root=system.loginIdentity(new IdentitySessionCommands.Login(username(fixture,fixture.rootAccount()),password,UUID.randomUUID()))){
            var claim=root.access();UUID request=UUID.randomUUID();
            CurrentSessionAdmission requests=(operation,id)->{if(operation!=CurrentSessionAdmission.Operation.CURRENT_SESSION||!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return new CurrentSessionAdmission.Context(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt());};
            var administration=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");var workforce=new JdbcWorkforceCommands(source,administration,fixture.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
            Instant until=Instant.now().plusSeconds(900);
            var receivingGrants=new HashMap<String,WorkforceSiteAssignments.Grant>();
            for(String permission:List.of("SITE_READ","RECEIVING_READ","RECEIVING_CONFIRM","STATION_INVENTORY_READ"))
                receivingGrants.put(permission,LinehaulPlanningCommandPostgresCases.grant(source,request,staff,destination,permission,until,administration,workforce,assignments));
            var transportGrants=new HashMap<UUID,WorkforceSiteAssignments.Grant>();
            for(UUID site:List.of(origin,destination))transportGrants.put(site,LinehaulPlanningCommandPostgresCases.grant(source,request,driver,site,"LINEHAUL_TRANSPORT",until,administration,workforce,assignments));
            LinehaulIncidentReportPostgresCases incident=incidentReports?new LinehaulIncidentReportPostgresCases(fixture,source,password,trip,driver,staff,origin,destination):null;
            if(incident!=null)incident.grant(request,until,administration,workforce,assignments);
            var driverClock = new CurrentLegCommandPostgresCases.NextLegClock(source, ZoneOffset.UTC);
            assertThrows(IllegalStateException.class, driverClock::instant);
            var driverSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(o,r,s,p)->{},driverClock);
            var opsSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            try(var driverLogin=driverSessions.loginIdentity(new IdentitySessionCommands.Login(username(fixture,driver),password,UUID.randomUUID()));
                var opsLogin=opsSessions.loginIdentity(new IdentitySessionCommands.Login(username(fixture,staff),password,UUID.randomUUID()))){
                var currentGrant=new java.util.concurrent.atomic.AtomicReference<>(driverLogin.access());
                var ca=new JdbcCourierAdmission(source,token->{var grant=currentGrant.get();assertEquals("scoped-transport-courier",token);return new CustomerAccessVerifier.Claim(grant.sessionId(),grant.accountId(),grant.authVersion(),grant.issuedAt(),grant.expiresAt());},(id,session)->assertEquals(currentGrant.get().sessionId(),session),driverClock);
                if(incident!=null)incident.minimumRoles(request,administration,workforce,assignments,driverSessions,currentGrant,ca,transportGrants);
                var oa=StationSortingCommandPostgresCases.admission(source,opsLogin.access());var transports=new JdbcLinehaulTransport(source,true,"TEST");var receipts=new JdbcLinehaulReceiving(source,true,"TEST");var flow=new LinehaulReceivingWorkflow(oa,ca,transports,receipts,new JdbcStationParcelReads(source,true));
                var inventory=new StationInventoryQueries(oa,new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),new JdbcStationParcelReads(source,true));
                var labels=ca.execute("scoped-transport-courier",UUID.randomUUID(),c->transports.detail(courier(ca,c),trip,v->{
                    var bindings=v.workspace().trip().items().stream().map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
                    return new JdbcStationParcelReads(source,true).labels(new StationParcelReads.Access(){
                        public void requireCurrent(Object resource){v.requireCurrent(resource);}
                        public void requireHeld(StationParcelReads.Binding b){v.requireHeld(b.parcelId(),b.shipmentId());}
                    },bindings);
                }));assertEquals(2,labels.size());
                assertEquals(LinehaulPlanning.Code.STATE_CONFLICT,assertThrows(LinehaulPlanning.Failure.class,()->oa.execute("scoped-issued-ops",UUID.randomUUID(),c->receipts.detail(ops(oa,c),destination,trip,LinehaulReceiving.View::workspace))).code());
                var networkFacts=network.executeNetwork(networkRequest,c->{c.requireCurrent();return new NetworkFacts(c.accountId(),c.sessionId(),c.authVersion(),c.realmId(),c.environment());});
                String initialHolders=holders(fixture);UUID departKey=UUID.randomUUID();
                if(incident!=null)incident.beforeDepart(ca,oa,initialVersion);
                assertEquals(LinehaulPlanning.Code.STATE_CONFLICT,assertThrows(LinehaulPlanning.Failure.class,()->ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.transportCommand(c,UUID.randomUUID(),LinehaulTransport.Operation.ARRIVE,new LinehaulTransport.Command(trip,initialVersion)))).code());
                assertEquals(initialHolders,holders(fixture));
                var departed=ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.transportCommand(c,departKey,LinehaulTransport.Operation.DEPART,new LinehaulTransport.Command(trip,initialVersion)));
                CurrentLegCommandPostgresCases.assertNextLegActivity(source, currentGrant.get());
                assertEquals("IN_TRANSIT",departed.workspace().trip().state());assertEquals(initialHolders,holders(fixture));
                if(incident!=null)incident.afterDepart(ca,oa,departed.workspace().trip().version(),departed.workspace().departure().id());
                assertEquals("IN_TRANSIT",ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.transportList(c,null,25)).items().stream().filter(t->t.id().equals(trip)).findFirst().orElseThrow().state());
                var incoming=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.incoming(c,destination,null,25));
                assertEquals("IN_TRANSIT",incoming.items().stream().filter(t->t.id().equals(trip)).findFirst().orElseThrow().state());
                assertTrue(departed.workspace().trip().items().stream().allMatch(i->i.barcode()!=null));
                assertEquals("0",scalar(fixture,"SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='SITE'"));
                assertTrue(openNetworkWork(fixture,networkFacts,origin));assertTrue(openNetworkWork(fixture,networkFacts,destination));
                assertTrue(ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.transportRecover(c,departKey)).receipt().replayed());
                var arrived=ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.transportCommand(c,UUID.randomUUID(),LinehaulTransport.Operation.ARRIVE,new LinehaulTransport.Command(trip,departed.workspace().trip().version())));
                CurrentLegCommandPostgresCases.assertNextLegActivity(source, currentGrant.get());
                assertEquals("ARRIVED",arrived.workspace().trip().state());assertEquals(initialHolders,holders(fixture));assertEquals(departed.workspace().departure().id(),arrived.workspace().arrival().departureEventId());
                if(incident!=null)incident.afterArrive(ca,oa,arrived.workspace().trip().version(),arrived.workspace().arrival().id());
                assertEquals("ARRIVED",ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.transportList(c,null,25)).items().stream().filter(t->t.id().equals(trip)).findFirst().orElseThrow().state());
                var beforeInventory=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->inventory.list(c,destination,null,null,25));assertTrue(beforeInventory.items().isEmpty());
                assertEquals(initialHolders,holders(fixture));
                long version=arrived.workspace().trip().version();
                var expectedLabels=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->receipts.detail(ops(oa,c),destination,trip,v->{
                    assertTrue(v.workspace().destinationHeldParcelIds().isEmpty());
                    var bindings=v.workspace().trip().items().stream().map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
                    return new JdbcStationParcelReads(source,true).expectedTransferLabels(new StationParcelReads.ExpectedTransferAccess(){
                        public void requireCurrent(Object resource){v.requireCurrent(resource);}
                        public void requireExpectedBinding(StationParcelReads.Binding b){v.requireExpected(b.parcelId(),b.shipmentId());}
                    },bindings);
                }));assertEquals(labels,expectedLabels);
                assertEquals(LinehaulPlanning.Code.AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->oa.execute("scoped-issued-ops",UUID.randomUUID(),c->receipts.detail(ops(oa,c),origin,trip,LinehaulReceiving.View::workspace))).code());
                if(cleanAssignment){
                    // Separate genuine clean journey. Existing cases below keep
                    // every retained OPEN discrepancy and all denial assertions.
                    var seal=new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,arrived.workspace().trip().seal().id().toString());
                    oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,version,seal,null,null)));
                    for(var label:labels)oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,version,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,label.barcode()),null,null)));
                    var observed=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingDetail(c,destination,trip));
                    var references=observed.scans().stream().map(LinehaulReceiving.ObservedScan::id).sorted().toList();
                    var confirmed=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.CONFIRM,new LinehaulReceiving.Command(trip,version,null,references,null)));
                    assertEquals("RECEIVED",confirmed.workspace().trip().state());assertTrue(confirmed.workspace().reconciliation().discrepancies().isEmpty());
                    var leg=physicalNextLegRegistry(fixture,destination,network,registry,networkRequest,true);
                    long routeDeadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
                    while(Instant.now().isBefore(leg.effectiveFrom())){assertTrue(System.nanoTime()<routeDeadline);Thread.sleep(25);}
                    for(String permission:List.of("STATION_SORT_WRITE","DELIVERY_ELIGIBILITY_READ"))
                        LinehaulPlanningCommandPostgresCases.grant(source,request,staff,destination,permission,until,administration,workforce,assignments);
                    if(cod!=null)NativeCodCohortProof.requireUnassigned(source,labels,cod,CourierCompletionWriterPostgresCases.unrelated(fixture));
                    CurrentLegCommandPostgresCases.complete(fixture,source,password,staff,username(fixture,staff),driver,username(fixture,driver),destination,leg.destination(),
                        new CurrentLegCommandPostgresCases.Scope(administration,workforce,assignments,request,until,finalDevice,financeReady),transportGrants.get(origin),labels,true,true,releaseVariant,completionConsumer,cod);
                    return;
                }
                if(negatives){
                    var sealScan=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,version,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,arrived.workspace().trip().seal().id().toString()),null,null)));
                    assertTrue(sealScan.workspace().reconciliation().sealVerified());
                    for(var label:labels)oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,version,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,label.barcode()),null,null)));
                    var observed=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingDetail(c,destination,trip));
                    var refs=observed.scans().stream().map(LinehaulReceiving.ObservedScan::id).sorted().toList();
                    UUID damaged=labels.getFirst().parcelId(),valid=labels.get(1).parcelId();
                    var reconciledDamage=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.RECONCILE,new LinehaulReceiving.Command(trip,version,null,refs,List.of(damaged))));
                    assertEquals(List.of(damaged),reconciledDamage.workspace().reconciliation().damagedParcelIds());
                    assertEquals(List.of(valid),reconciledDamage.workspace().reconciliation().validScannedParcelIds());assertEquals(initialHolders,holders(fixture));
                    assertTrue(reconciledDamage.workspace().reconciliation().discrepancies().stream().anyMatch(d->d.kind()==LinehaulReceiving.DiscrepancyKind.DAMAGED&&damaged.equals(d.parcelId())&&"OPEN".equals(d.state())));
                    var keys=List.of(UUID.randomUUID(),UUID.randomUUID());var index=new java.util.concurrent.atomic.AtomicInteger();
                    var outcomes=LinehaulReceivingCommandPostgresCases.<Object>concurrently(()->{
                        UUID key=keys.get(index.getAndIncrement());
                        try{return oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,key,LinehaulReceiving.Operation.CONFIRM,new LinehaulReceiving.Command(trip,version,null,refs,null)));}
                        catch(LinehaulPlanning.Failure failure){return failure.code();}
                    });
                    var successes=outcomes.stream().filter(LinehaulReceiving.Result.class::isInstance).map(LinehaulReceiving.Result.class::cast).toList();
                    assertEquals(1,successes.size());assertEquals(1,outcomes.stream().filter(LinehaulPlanning.Code.PRECONDITION_STALE::equals).count());
                    var partial=successes.getFirst();assertFalse(partial.receipt().replayed());assertEquals("RECEIVING",partial.workspace().trip().state());
                    assertEquals(List.of(valid),partial.workspace().destinationHeldParcelIds());assertEquals(List.of(damaged),partial.workspace().reconciliation().remainingParcelIds());assertFalse(partial.workspace().canConfirm());
                    assertEquals(1,partial.workspace().receivingReceipts().size());assertEquals(List.of(valid),partial.workspace().receivingReceipts().getFirst().items().stream().map(LinehaulReceiving.AcceptedItem::parcelId).toList());
                    assertEquals("1",scalar(fixture,"SELECT count(*) FROM dispatch.station_command_receipt WHERE operation_key IN('"+keys.getFirst()+"'::uuid,'"+keys.get(1)+"'::uuid)"));
                    assertEquals("1",scalar(fixture,"SELECT count(*) FROM dispatch.linehaul_receiving_receipt"));
                    assertEquals("COURIER",scalar(fixture,"SELECT current_holder_kind FROM dispatch.pilot_custody WHERE parcel_id='"+damaged+"'::uuid"));
                    var held=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->inventory.list(c,destination,null,null,25));assertEquals(List.of(valid),held.items().stream().map(StationInventoryQueries.Item::parcelId).toList());
                    long current=partial.workspace().trip().version();String afterPartial=holders(fixture);
                    var damagedRefs=observed.scans().stream().filter(s->s.kind()==LinehaulReceiving.ScanKind.SEAL||damaged.equals(s.parcelId())).map(LinehaulReceiving.ObservedScan::id).toList();
                    assertEquals(LinehaulPlanning.Code.STATE_CONFLICT,assertThrows(LinehaulPlanning.Failure.class,()->oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.CONFIRM,new LinehaulReceiving.Command(trip,current,null,damagedRefs,null)))).code());assertEquals(afterPartial,holders(fixture));
                    var writeGrant=receivingGrants.get("RECEIVING_CONFIRM");
                    administration.execute(request,staff,c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(staff,writeGrant.version(),"REVOKE_SITE",null,writeGrant.id(),null,null,null,"Owned Receiving revoke verification"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),writeGrant.version());});
                    assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingDetail(c,destination,trip))).code());
                    try(var fresh=opsSessions.loginIdentity(new IdentitySessionCommands.Login(username(fixture,staff),password,UUID.randomUUID()))){
                        var denied=StationSortingCommandPostgresCases.admission(source,fresh.access());var deniedFlow=new LinehaulReceivingWorkflow(denied,ca,transports,receipts,new JdbcStationParcelReads(source,true));
                        assertEquals(LinehaulPlanning.Code.AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->denied.execute("scoped-issued-ops",UUID.randomUUID(),c->deniedFlow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,current,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,arrived.workspace().trip().seal().id().toString()),null,null)))).code());
                        assertEquals(List.of(valid),denied.execute("scoped-issued-ops",UUID.randomUUID(),c->deniedFlow.receivingDetail(c,destination,trip)).destinationHeldParcelIds());
                    }
                    Instant expires=Instant.now().plusSeconds(8);
                    LinehaulPlanningCommandPostgresCases.grant(source,request,staff,destination,"RECEIVING_CONFIRM",expires,administration,workforce,assignments);
                    try(var fresh=opsSessions.loginIdentity(new IdentitySessionCommands.Login(username(fixture,staff),password,UUID.randomUUID()))){
                        var leased=StationSortingCommandPostgresCases.admission(source,fresh.access());var leasedFlow=new LinehaulReceivingWorkflow(leased,ca,transports,receipts,new JdbcStationParcelReads(source,true));
                        leased.execute("scoped-issued-ops",UUID.randomUUID(),c->leasedFlow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,current,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,arrived.workspace().trip().seal().id().toString()),null,null)));
                        long expiryDeadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
                        while(!Instant.now().isAfter(expires)){assertTrue(System.nanoTime()<expiryDeadline,"RECEIVING_FINITE_LEASE_DEADLINE");Thread.sleep(25);}
                        String scansBefore=scalar(fixture,"SELECT count(*) FROM dispatch.linehaul_receiving_scan");
                        assertEquals(LinehaulPlanning.Code.AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->leased.execute("scoped-issued-ops",UUID.randomUUID(),c->leasedFlow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,current,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,"EXPIRED-OBSERVATION"),null,null)))).code());
                        assertEquals(scansBefore,scalar(fixture,"SELECT count(*) FROM dispatch.linehaul_receiving_scan"));
                        var retained=leased.execute("scoped-issued-ops",UUID.randomUUID(),c->leasedFlow.receivingDetail(c,destination,trip));assertFalse(retained.canConfirm());assertEquals(List.of(damaged),retained.reconciliation().damagedParcelIds());
                    }
                    assertEquals(afterPartial,holders(fixture));assertEquals(original,immutable(fixture));
                    var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
                    var events=tx.execute(s->new JdbcLinehaulOccurrences(source,true,"TEST",true).readLifecycle(0,50));assertEquals(4,events.items().size());
                    assertEquals(List.of(valid),events.items().getLast().parcelIds());assertEquals(LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,events.items().getLast().type());
                    return;
                }
                var wrongSeal=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,version,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,UUID.randomUUID().toString()),null,null)));
                assertTrue(wrongSeal.workspace().reconciliation().discrepancies().stream().anyMatch(d->d.kind()==LinehaulReceiving.DiscrepancyKind.SEAL_MISMATCH));
                assertFalse(wrongSeal.workspace().canConfirm());assertEquals(initialHolders,holders(fixture));
                var seal=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,version,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,arrived.workspace().trip().seal().id().toString()),null,null)));
                var first=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,version,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,labels.getFirst().barcode()),null,null)));
                var extra=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,version,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,"OWNED-EXTRA-OBSERVATION"),null,null)));
                assertEquals(initialHolders,holders(fixture));
                var scanIds=extra.workspace().scans().stream().map(LinehaulReceiving.ObservedScan::id).sorted().toList();
                var reconciled=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.RECONCILE,new LinehaulReceiving.Command(trip,version,null,scanIds,List.of())));
                assertEquals(List.of(labels.get(1).parcelId()),reconciled.workspace().reconciliation().missingParcelIds());
                assertEquals(LinehaulPlanning.Code.STATE_CONFLICT,assertThrows(LinehaulPlanning.Failure.class,()->oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.CONFIRM,new LinehaulReceiving.Command(trip,version,null,List.of(wrongSeal.workspace().scans().getFirst().id()),null)))).code());
                UUID firstKey=UUID.randomUUID();var firstCommand=new LinehaulReceiving.Command(trip,version,null,scanIds,null);
                fixture.database().ownerExecute("ALTER TABLE dispatch.station_command_audit ADD CONSTRAINT ops08_injected_audit CHECK(operation<>'RECEIVING_CONFIRM')");
                try {
                    assertEquals(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,assertThrows(LinehaulPlanning.Failure.class,()->oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,firstKey,LinehaulReceiving.Operation.CONFIRM,firstCommand))).code());
                }finally{fixture.database().ownerExecute("ALTER TABLE dispatch.station_command_audit DROP CONSTRAINT ops08_injected_audit");}
                assertEquals(initialHolders,holders(fixture));assertEquals("0",scalar(fixture,"SELECT count(*) FROM dispatch.linehaul_receiving_receipt"));
                assertEquals("0",scalar(fixture,"SELECT count(*) FROM dispatch.station_command_receipt WHERE operation_key='"+firstKey+"'::uuid"));
                var partials=concurrently(()->oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,firstKey,LinehaulReceiving.Operation.CONFIRM,firstCommand)));
                assertEquals(1,partials.stream().filter(r->r.receipt().replayed()).count());
                assertEquals(partials.getFirst().workspace(),partials.get(1).workspace());var partial=partials.getFirst();
                assertEquals("1",scalar(fixture,"SELECT count(*) FROM dispatch.linehaul_receiving_receipt"));
                assertEquals("RECEIVING",partial.workspace().trip().state());assertEquals(List.of(labels.getFirst().parcelId()),partial.workspace().destinationHeldParcelIds());
                assertEquals(List.of(labels.get(1).parcelId()),partial.workspace().reconciliation().remainingParcelIds());
                var heldAtHub=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->inventory.list(c,destination,null,null,25));
                assertEquals(1,heldAtHub.total());assertEquals(labels.getFirst().parcelId(),heldAtHub.items().getFirst().parcelId());
                assertEquals(destination,heldAtHub.items().getFirst().holder().siteId());assertEquals(labels.getFirst().barcode(),heldAtHub.items().getFirst().barcode());
                var heldDetail=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->inventory.detail(c,destination,labels.getFirst().parcelId()));assertEquals(heldAtHub.items().getFirst(),heldDetail);
                assertEquals(StationInventory.Code.RESOURCE_NOT_FOUND,assertThrows(StationInventory.Failure.class,()->oa.execute("scoped-issued-ops",UUID.randomUUID(),c->inventory.detail(c,destination,labels.get(1).parcelId()))).code());
                assertTrue(partial.workspace().reconciliation().discrepancies().stream().anyMatch(d->d.kind()==LinehaulReceiving.DiscrepancyKind.MISSING));
                assertTrue(partial.workspace().reconciliation().discrepancies().stream().anyMatch(d->d.kind()==LinehaulReceiving.DiscrepancyKind.EXTRA));
                if(incident!=null)incident.duringReceiving(ca,partial.workspace().trip().version());
                assertTrue(openNetworkWork(fixture,networkFacts,origin));
                String partialHolders=holders(fixture);
                assertTrue(oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingRecover(c,destination,firstKey)).receipt().replayed());
                assertEquals(partialHolders,holders(fixture));
                var remainingScan=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,partial.workspace().trip().version(),new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,labels.get(1).barcode()),null,null)));
                var finalIds=remainingScan.workspace().scans().stream().filter(s->s.kind()==LinehaulReceiving.ScanKind.SEAL&&s.classification()==LinehaulReceiving.Classification.MATCHED||labels.get(1).parcelId().equals(s.parcelId())).map(LinehaulReceiving.ObservedScan::id).sorted().toList();
                var completed=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.CONFIRM,new LinehaulReceiving.Command(trip,partial.workspace().trip().version(),null,finalIds,null)));
                assertEquals("RECEIVED",completed.workspace().trip().state());assertEquals(2,completed.workspace().receivingReceipts().size());assertEquals(2,completed.workspace().destinationHeldParcelIds().size());
                if(incident!=null)incident.afterReceived(ca,oa,completed.workspace().trip().version());
                if(!freshRestrictions)LinehaulReceivingSchemaPostgresCases.installOriginRead66(fixture.database(),networkFacts.realm());
                LinehaulHandover originalHandover=new JdbcLinehaulHandover(source,true,"TEST");
                var originalEvidence=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->originalHandover.detailLifecycle(ops(oa,c),origin,trip,v->{
                    var w=v.workspace();assertEquals("RECEIVED",w.trip().state());assertEquals(initialVersion,w.handover().tripVersion());assertNull(v.receipt());
                    var firstBinding=labels.getFirst();assertEquals(LinehaulPlanning.Code.RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->v.requireHeld(firstBinding.parcelId(),firstBinding.shipmentId())).code());
                    return new JdbcStationParcelReads(source,true).originTransferLabels(new StationParcelReads.OriginTransferAccess(){
                        public void requireCurrent(Object resource){v.requireCurrent(resource);}
                        public void requireCommittedBinding(StationParcelReads.Binding b){v.requireCommittedOrigin(b.parcelId(),b.shipmentId());}
                    },labels.stream().map(l->new StationParcelReads.Binding(l.parcelId(),l.shipmentId())).toList());
                }));assertEquals(labels,originalEvidence);
                assertEquals("RECEIVED",ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.transportList(c,null,25)).items().stream().filter(t->t.id().equals(trip)).findFirst().orElseThrow().state());
                var allInventory=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->inventory.list(c,destination,null,null,25));assertEquals(2,allInventory.total());
                assertEquals(labels.stream().map(StationParcelReads.Label::parcelId).toList(),allInventory.items().stream().map(StationInventoryQueries.Item::parcelId).toList());
                assertEquals(heldDetail.lastCustody(),allInventory.items().getFirst().lastCustody());
                assertFalse(openNetworkWork(fixture,networkFacts,origin));assertTrue(openNetworkWork(fixture,networkFacts,destination));
                assertTrue(completed.workspace().reconciliation().remainingParcelIds().isEmpty());assertTrue(completed.workspace().reconciliation().discrepancies().stream().allMatch(d->d.state().equals("OPEN")));
                var current=ca.execute("scoped-transport-courier",UUID.randomUUID(),c->transports.detail(courier(ca,c),trip,LinehaulTransport.View::workspace));assertEquals("RECEIVED",current.trip().state());assertTrue(current.courierHeldParcelIds().isEmpty());
                var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
                assertEquals(1,tx.execute(status->new JdbcLinehaulOccurrences(source,true,"TEST").read(0,50)).items().size());
                var lifecycle=new JdbcLinehaulOccurrences(source,true,"TEST",true);
                var lifecyclePage=tx.execute(status->lifecycle.readLifecycle(0,50));assertEquals(5,lifecyclePage.items().size());
                var firstEvent=lifecyclePage.items().getFirst();
                assertEquals(lifecyclePage,tx.execute(status->lifecycle.forShipmentLifecycle(firstEvent.shipmentId(),0,50)));
                for(var event:lifecyclePage.items()){
                    assertEquals(event,tx.execute(status->lifecycle.findLifecycle(event.id())).orElseThrow());
                    var json=JsonMapper.builder().build().readTree(JsonMapper.builder().build().writeValueAsString(event));assertEquals(11,json.size());assertFalse(json.has("actorId"));assertFalse(json.has("sessionId"));
                }
                assertEquals(List.of(LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED,LinehaulOccurrences.LifecycleType.DEPARTED,LinehaulOccurrences.LifecycleType.ARRIVED,LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED,LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED),lifecyclePage.items().stream().map(LinehaulOccurrences.LifecycleOccurrence::type).toList());
                assertEquals(departed.workspace().departure().id(),lifecyclePage.items().get(1).causeId());assertEquals(arrived.workspace().arrival().id(),lifecyclePage.items().get(2).causeId());
                assertTrue(tx.execute(status->new JdbcLinehaulOccurrences(source,true,"TEST").find(lifecyclePage.items().get(1).id())).isEmpty());
                var bounded=tx.execute(status->lifecycle.readLifecycle(0,2));assertEquals(2,bounded.items().size());assertEquals(bounded.items().getLast().position(),bounded.nextPosition());
                assertEquals(lifecyclePage.items().subList(2,5),tx.execute(status->lifecycle.readLifecycle(bounded.nextPosition(),50)).items());
                assertEquals("RECEIVED",scalar(fixture,"SELECT dispatch.linehaul_trip_json('"+trip+"'::uuid,"+completed.workspace().trip().version()+")->>'state'"));
                assertEquals("HANDOVER_CONFIRMED",scalar(fixture,"SELECT dispatch.linehaul_trip_json('"+trip+"'::uuid,"+initialVersion+")->>'state'"));
                // Consume the actual retained SQL facts produced above, never
                // Java-invented source events or a constructed human identity.
                var bindings=new com.elogistic.backend.orders.internal.infrastructure.JdbcShipmentNoticeBindings(source,true);
                var recipients=new com.elogistic.backend.merchant.internal.infrastructure.JdbcShipmentNoticeRecipients(source,
                    new com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces(source,true,"TEST"),true,"TEST");
                var notices=new com.elogistic.backend.notifications.internal.infrastructure.JdbcShipmentNotices(source,Clock.systemUTC());
                var composition=new com.elogistic.backend.workflow.internal.RetainedShipmentNotices(source,lifecycle,bindings,recipients,
                    new JdbcCustomerRecipientEligibility(source),notices,true);
                var worker=new com.elogistic.backend.workflow.internal.ShipmentNoticeReconciliation(
                    new DataSourceTransactionManager(source),lifecycle,composition,Clock.systemUTC(),true);
                // This path also exercises Business Booking. Run the first real
                // retained source transaction directly in that case so a provider
                // exception is visible instead of swallowed by the scheduler wrapper.
                if(new JdbcTemplate(source).queryForObject("SELECT count(*) FROM orders.pilot_shipment WHERE owner_type='BUSINESS'",Integer.class)>0){
                    var firstNotice=new TransactionTemplate(new DataSourceTransactionManager(source));
                    firstNotice.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);firstNotice.setTimeout(10);
                    firstNotice.execute(status->composition.process(lifecyclePage.items().getFirst().id()));
                }
                worker.reconcile();
                var inbox=new JdbcTemplate(source);
                for(var event:lifecyclePage.items()){
                    boolean notifiable=event.type()==LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED
                        ||event.type()==LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED;
                    assertEquals(notifiable?1:0,inbox.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE source_event_id=?",Integer.class,event.id()));
                    if(notifiable)assertEquals(1,inbox.queryForObject("SELECT count(*) FROM notification.shipment_notice n JOIN orders.pilot_shipment s ON s.id=n.shipment_id WHERE n.source_event_id=? AND n.owner_kind=s.owner_type AND n.organization_id IS NOT DISTINCT FROM s.organization_id AND n.facility_id IS NOT DISTINCT FROM s.facility_id AND ((s.owner_type='PERSONAL' AND n.recipient_account_id=s.owner_id) OR (s.owner_type='BUSINESS' AND n.recipient_account_id=(SELECT m.account_id FROM merchant.organization o JOIN merchant.membership m ON m.id=o.initial_owner_membership_id AND m.organization_id=o.id WHERE o.id=s.organization_id AND m.role='OWNER'))) AND n.source_kind='TRANSFER' AND n.notice_type=? AND n.state='PUBLISHED' AND n.attempts=1",Integer.class,event.id(),event.type()==LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED?"HANDOVER":"RECEIVING"));
                }
                // Poll-to-end and retained replay keep the original notice IDs,
                // one committed publication attempt and immutable source facts.
                worker.reconcile();worker.reconcile();
                assertEquals(3,inbox.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE state='PUBLISHED' AND attempts=1",Integer.class));
                var publicTracking=new com.elogistic.backend.orders.internal.infrastructure.JdbcPublicShipmentTracking(source,
                    new com.elogistic.backend.orders.internal.infrastructure.JdbcPilotHandling(source,true,"TEST"),true);
                var readManager=new DataSourceTransactionManager(source);readManager.setEnforceReadOnly(true);
                var publicRead=new TransactionTemplate(readManager);publicRead.setReadOnly(true);publicRead.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
                String publicReference=inbox.queryForObject("SELECT public_tracking_reference FROM orders.pilot_shipment WHERE id=?",String.class,lifecyclePage.items().getFirst().shipmentId());
                var publicView=publicRead.execute(status->publicTracking.lookupLifecycle(publicReference,new com.elogistic.backend.workflow.internal.PublicLinehaulMilestones(source,lifecycle,true)));
                assertEquals("PUBLIC_TRACKING_3",publicView.schemaVersion());assertEquals(com.elogistic.backend.orders.api.PublicShipmentTracking.Progress.MOVEMENT_RECORDED,publicView.progress());
                assertEquals(6,publicView.milestones().size());assertEquals(lifecyclePage.items().getLast().occurredAt(),publicView.milestones().getLast().occurredAt());
                String publicJson=JsonMapper.builder().build().writeValueAsString(publicView);
                for(var fact:lifecyclePage.items())for(String secret:List.of(fact.id().toString(),fact.shipmentId().toString(),fact.tripId().toString(),fact.movementId().toString(),fact.causeId().toString(),fact.siteCode()))assertFalse(publicJson.contains(secret));
                for(UUID parcel:lifecyclePage.items().getFirst().parcelIds())assertFalse(publicJson.contains(parcel.toString()));
                for(String forbidden:List.of("parcelIds","siteCode","position","causeId","tripId","IN_TRANSIT","DELIVERED","POD","amountVnd"))assertFalse(publicJson.contains(forbidden));
                assertEquals("PUBLIC_TRACKING_2",publicRead.execute(status->publicTracking.lookup(publicReference,new com.elogistic.backend.workflow.internal.PublicLinehaulMilestones(source,lifecycle))).schemaVersion());
                assertEquals(original,immutable(fixture));
                if(nextLeg){
                    var leg=physicalNextLegRegistry(fixture,destination,network,registry,networkRequest,freshRestrictions);
                    long routeDeadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
                    while(Instant.now().isBefore(leg.effectiveFrom())){assertTrue(System.nanoTime()<routeDeadline,"PHYSICAL_LEG_EFFECTIVE_DEADLINE");Thread.sleep(25);}
                    if(!freshRestrictions)LinehaulReceivingSchemaPostgresCases.installCurrentLeg68(fixture.database(),networkFacts.realm());
                    LinehaulPlanningCommandPostgresCases.grant(source,request,staff,destination,"STATION_SORT_WRITE",until,administration,workforce,assignments);
                    try(var currentLogin=opsSessions.loginIdentity(new IdentitySessionCommands.Login(username(fixture,staff),password,UUID.randomUUID()))){
                        var currentOps=StationSortingCommandPostgresCases.admission(source,currentLogin.access());
                        var sorter=StationSortingCommandPostgresCases.workflow(source,currentOps);
                        long baseline=Long.parseLong(scalar(fixture,"SELECT version FROM dispatch.station_sort_current WHERE parcel_id='"+labels.getFirst().parcelId()+"'"));
                        var detail=currentOps.execute("scoped-issued-ops",UUID.randomUUID(),c->sorter.detailLeg(c,destination,labels.getFirst().parcelId()));
                        assertEquals(baseline,detail.expectedDecisionVersion());assertTrue(baseline>0);var item=detail.item();
                        assertEquals(destination,item.proposedRoute().originSiteId());assertEquals(leg.destination(),item.proposedRoute().destinationSiteId());
                        assertEquals(leg.link(),item.proposedRoute().linkId());assertNull(item.currentDecision());assertEquals("UNSORTED",item.readiness());
                        assertEquals("SIM-A2",item.proposedRoute().originAreaCode());assertEquals("SIM-A2",item.proposedRoute().destinationAreaCode());
                        var r=item.proposedRoute();var command=new StationSorting.Command(item.parcelId(),item.handlingVersion(),
                            new StationSorting.RouteReference(r.destinationSiteId(),r.linkId(),r.linkVersion(),r.originSiteVersion(),r.destinationSiteVersion()),baseline,"Genuine next leg after Receiving");
                        UUID sortingKey=UUID.randomUUID();var sorted=currentOps.execute("scoped-issued-ops",UUID.randomUUID(),c->sorter.confirmLeg(c,destination,sortingKey,command));
                        assertEquals(baseline+1,sorted.decision().version());assertEquals(destination,sorted.decision().siteId());assertEquals("SIM-DROP-A1",sorted.decision().dropOffCode());
                        assertTrue(currentOps.execute("scoped-issued-ops",UUID.randomUUID(),c->sorter.confirmLeg(c,destination,sortingKey,command)).receipt().replayed());
                        var fresh=currentOps.execute("scoped-issued-ops",UUID.randomUUID(),c->sorter.detailLeg(c,destination,item.parcelId()));
                        assertEquals("READY",fresh.item().readiness());assertEquals(sorted.decision(),fresh.item().currentDecision());assertEquals(baseline+1,fresh.expectedDecisionVersion());
                        String oldManifests=scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY t.id)::text) FROM dispatch.station_manifest t WHERE t.site_id<>'"+destination+"'");
                        String oldTrip=scalar(fixture,"SELECT md5(to_jsonb(t)::text) FROM dispatch.linehaul_trip t WHERE t.id='"+trip+"'");
                        CurrentLegCommandPostgresCases.complete(fixture,source,password,staff,username(fixture,staff),driver,username(fixture,driver),destination,leg.destination(),
                            new CurrentLegCommandPostgresCases.Scope(administration,workforce,assignments,request,until),transportGrants.get(origin),labels,freshRestrictions);
                        assertEquals(oldManifests,scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY t.id)::text) FROM dispatch.station_manifest t WHERE t.site_id<>'"+destination+"'"));
                        assertEquals(oldTrip,scalar(fixture,"SELECT md5(to_jsonb(t)::text) FROM dispatch.linehaul_trip t WHERE t.id='"+trip+"'"));
                        var unchangedCommercial=immutable(fixture);for(var old:original.entrySet())if(old.getKey().startsWith("orders.")||old.getKey().startsWith("pricing.")||old.getKey().startsWith("finance.")||old.getKey().equals("originalIntake"))assertEquals(old.getValue(),unchangedCommercial.get(old.getKey()),old.getKey());
                        var advanced=tx.execute(status->lifecycle.readLifecycle(0,50));assertEquals(lifecyclePage.items().size()+4,advanced.items().size());
                        assertEquals(lifecyclePage.items(),advanced.items().subList(0,lifecyclePage.items().size()));
                        // Nam consumer verification spans both genuine physical legs.
                        // Reuse current Identity-backed recipient admission and retained
                        // typed causes; transport itself never creates a notice.
                        worker.reconcile();worker.reconcile();worker.reconcile();
                        long expectedNotices=advanced.items().stream().filter(e->e.type()==LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED
                            ||e.type()==LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED).count();
                        assertEquals(5,expectedNotices);
                        assertEquals(expectedNotices,inbox.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE state='PUBLISHED' AND attempts=1",Long.class));
                        for(var event:advanced.items()){
                            boolean notifiable=event.type()==LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED
                                ||event.type()==LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED;
                            assertEquals(notifiable?1:0,inbox.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE source_event_id=?",Integer.class,event.id()));
                            if(notifiable)assertEquals(1,inbox.queryForObject("SELECT count(*) FROM notification.shipment_notice n JOIN orders.pilot_shipment s ON s.id=n.shipment_id WHERE n.source_event_id=? AND n.owner_kind=s.owner_type AND n.organization_id IS NOT DISTINCT FROM s.organization_id AND n.facility_id IS NOT DISTINCT FROM s.facility_id AND ((s.owner_type='PERSONAL' AND n.recipient_account_id=s.owner_id) OR (s.owner_type='BUSINESS' AND n.recipient_account_id=(SELECT m.account_id FROM merchant.organization o JOIN merchant.membership m ON m.id=o.initial_owner_membership_id AND m.organization_id=o.id WHERE o.id=s.organization_id AND m.role='OWNER'))) AND n.source_kind='TRANSFER' AND n.notice_type=? AND n.state='PUBLISHED' AND n.attempts=1",Integer.class,event.id(),event.type()==LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED?"HANDOVER":"RECEIVING"));
                            assertEquals(event,tx.execute(status->lifecycle.findLifecycle(event.id()).orElseThrow()));
                        }
                        var finalPublic=publicRead.execute(status->publicTracking.lookupLifecycle(publicReference,new com.elogistic.backend.workflow.internal.PublicLinehaulMilestones(source,lifecycle,true)));
                        assertEquals("PUBLIC_TRACKING_3",finalPublic.schemaVersion());
                        assertEquals(com.elogistic.backend.orders.api.PublicShipmentTracking.Progress.MOVEMENT_RECORDED,finalPublic.progress());
                        assertEquals(6,finalPublic.milestones().size());
                        assertEquals(advanced.items().getLast().occurredAt(),finalPublic.milestones().getLast().occurredAt());
                        String finalPublicJson=JsonMapper.builder().build().writeValueAsString(finalPublic);
                        for(var event:advanced.items()){
                            for(String secret:List.of(event.id().toString(),event.shipmentId().toString(),event.tripId().toString(),event.movementId().toString(),event.causeId().toString(),event.siteCode()))assertFalse(finalPublicJson.contains(secret));
                            for(UUID parcel:event.parcelIds())assertFalse(finalPublicJson.contains(parcel.toString()));
                        }
                        for(String forbidden:List.of("parcelIds","siteCode","position","causeId","tripId","IN_TRANSIT","DELIVERED","POD","amountVnd"))assertFalse(finalPublicJson.contains(forbidden));
                        assertEquals("PUBLIC_TRACKING_2",publicRead.execute(status->publicTracking.lookup(publicReference,new com.elogistic.backend.workflow.internal.PublicLinehaulMilestones(source,lifecycle))).schemaVersion());
                        var afterConsumer=immutable(fixture);
                        for(var fact:unchangedCommercial.entrySet())assertEquals(fact.getValue(),afterConsumer.get(fact.getKey()),fact.getKey());

                    }
                }
            }
        }
    }
    /** Registry commands only, after actual component Receiving; no fabricated
     * customer coverage, handling version, custody or another physical event. */
    // Three Android collections can outlast the admin access token. Rotate once, outside the
    // command transaction, only when the replacement can cover the remaining fixture time.
    static CurrentSessionAdmission batchAdmin(IdentitySessionCommands system,IdentitySessionCommands.Result root,
                                               UUID request,Instant until,Clock clock) {
        return new CurrentSessionAdmission() {
            private IdentitySessionCommands.AccessGrant claim=root.access();
            private boolean used;
            @Override public synchronized Context admit(Operation operation,UUID id) {
                if(operation!=Operation.CURRENT_SESSION || !request.equals(id))
                    throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
                Instant now=clock.instant();
                if(!used && claim.expiresAt().isBefore(until) && now.isBefore(until)
                        && !now.plus(com.elogistic.backend.identity.internal.domain.IdentitySession.ACCESS).isBefore(until)
                        && !org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()){
                    used=true;
                    byte[] token=root.refreshToken();
                    try(var command=new IdentitySessionCommands.Token(token,UUID.randomUUID());
                        var next=system.refreshIdentity(command)){
                        assertEquals(claim.sessionId(),next.access().sessionId());
                        assertEquals(claim.accountId(),next.access().accountId());
                        assertEquals(claim.authVersion(),next.access().authVersion());
                        assertEquals(root.absoluteExpiresAt(),next.absoluteExpiresAt());
                        claim=next.access();
                    } finally { Arrays.fill(token,(byte)0); }
                }
                return new Context(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt());
            }
        };
    }

    // BL-501 isolated fixture only. Same Ops and Courier as the single-order setup, no release grants.
    void assignBatch(AdminOnboardingPostgresFixture fixture,DataSource source,String password,
            UUID origin,UUID hub,AdminCommandAdmission network,CarrierNetworkCommands registry,UUID networkRequest,
            com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage coverage,
            Instant effective,Instant until,CourierNativeHttpsPreparation android)throws Exception {
        if(android!=null)android.requirePreparedJar(java.nio.file.Path.of(System.getProperty("test.pod.full-application-jar")),until);
        assertTrue(coverage.batchConfigured() && Instant.now().isBefore(until));
        CourierCompletionStoragePostgresCases.requireReviewedHistory(fixture.database());
        var pairs=NetworkRegistryPostgresCases.requireIntakePairs(fixture,source,
                new TransactionTemplate(new DataSourceTransactionManager(source)).execute(t->coverage.originalBatch()));
        var leg=physicalNextLegRegistry(fixture,hub,network,registry,networkRequest,true);
        UUID destination=leg.destination();
        long routeDeadline=System.nanoTime()+Duration.ofSeconds(10).toNanos();
        while(Instant.now().isBefore(effective)||Instant.now().isBefore(leg.effectiveFrom())) {
            assertTrue(System.nanoTime()<routeDeadline && Instant.now().isBefore(until));
            Thread.sleep(25);
        }
        var system=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        try(var root=system.loginIdentity(new IdentitySessionCommands.Login(username(fixture,fixture.rootAccount()),password,UUID.randomUUID()))){
            UUID request=UUID.randomUUID();
            var requests=batchAdmin(system,root,request,until,Clock.systemUTC());
            var administration=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");
            var workforce=new JdbcWorkforceCommands(source,administration,fixture.protection());
            var assignments=new JdbcWorkforceSiteAssignments(source);
            String staffName="sorting-"+UUID.randomUUID()+"@example.invalid";
            String driverName="driver-"+UUID.randomUUID()+"@example.invalid";
            UUID staff=AssignmentPermissionCompatibilityPostgresCases.activate(source,fixture,workforce,request,
                    staffName,password,WorkforceCommands.Purpose.OPERATIONS);
            UUID driver=LinehaulPlanningCommandPostgresCases.invite(fixture,source,password,driverName,request,workforce);
            var dispatcher=new CourierNativeHttpsHost.Credentials(staffName,password);
            var mobile=new CourierNativeHttpsHost.Credentials(driverName,password);
            for(UUID site:List.of(origin,hub)) {
                for(String permission:List.of("SITE_READ","STATION_INVENTORY_READ","STATION_SORT_WRITE","STATION_MANIFEST_READ",
                        "STATION_MANIFEST_WRITE","STATION_MANIFEST_SEAL","TRANSFER_READ","TRANSFER_PREPARE","TRANSFER_HANDOVER"))
                    LinehaulPlanningCommandPostgresCases.grant(source,request,staff,site,permission,until,administration,workforce,assignments);
                for(String permission:List.of("SITE_READ","LINEHAUL_TRIP_READ","LINEHAUL_HANDOVER"))
                    LinehaulPlanningCommandPostgresCases.grant(source,request,driver,site,permission,until,administration,workforce,assignments);
            }
            for(String permission:List.of("RECEIVING_READ","RECEIVING_CONFIRM","DELIVERY_ELIGIBILITY_READ"))
                LinehaulPlanningCommandPostgresCases.grant(source,request,staff,hub,permission,until,administration,workforce,assignments);
            var previous=LinehaulPlanningCommandPostgresCases.grant(source,request,driver,origin,"LINEHAUL_TRANSPORT",until,administration,workforce,assignments);
            LinehaulPlanningCommandPostgresCases.grant(source,request,driver,hub,"LINEHAUL_TRANSPORT",until,administration,workforce,assignments);
            var ready=CurrentLegCommandPostgresCases.transportBatch(fixture,source,origin,hub,destination,staff,dispatcher,
                    driver,mobile,until,coverage,()->{
                // Retire the origin transport lease before moving the same driver to the third site.
                administration.execute(request,driver,c->{
                    var input=new WorkforceCommands.ScopeMutation(driver,previous.version(),"REVOKE_SITE",null,
                            previous.id(),null,null,null,"Completed origin transport lease");
                    var plan=workforce.prepareScope(c,UUID.randomUUID(),input);
                    return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),previous.version());
                });
                for(String permission:List.of("SITE_READ","STATION_INVENTORY_READ","RECEIVING_READ","RECEIVING_CONFIRM",
                        "DELIVERY_ELIGIBILITY_READ","DELIVERY_ASSIGNMENT_READ","DELIVERY_ASSIGNMENT_WRITE"))
                    LinehaulPlanningCommandPostgresCases.grant(source,request,staff,destination,permission,until,administration,workforce,assignments);
                for(String permission:List.of("SITE_READ","LINEHAUL_TRIP_READ","LINEHAUL_TRANSPORT","DELIVERY_ASSIGNMENT_READ"))
                    LinehaulPlanningCommandPostgresCases.grant(source,request,driver,destination,permission,until,administration,workforce,assignments);
            });
            var batch=new NativeCodStation.Batch(coverage,ready);
            var assigned=new HashSet<UUID>();
            var loads=new LinkedHashMap<List<StationParcelReads.Label>,DeliveryAssignmentNativePostgresCases.AssignedCod>();
            var clock=new CurrentLegCommandPostgresCases.NextLegClock(source,ZoneOffset.UTC);
            for(var proof:ready) {
                var shipment=proof.create().items().getFirst().binding().shipmentId();
                var labels=pairs.stream().filter(pair->shipment.equals(NativeCodCohortProof.shipment(pair))).findFirst().orElseThrow();
                var original=NativeCodCohortProof.readOriginal(source,shipment);
                var deadline=NativeCodCohortProof.deadline(until,original);
                assertTrue(Instant.now().isBefore(deadline));
                try(var login=CurrentLegCommandPostgresCases.deliveryLogin(source,IdentitySessionStorage.OPS,dispatcher,clock);
                    var driverLogin=CurrentLegCommandPostgresCases.deliveryLogin(source,IdentitySessionStorage.COURIER,mobile,clock)){
                    var ops=StationSortingCommandPostgresCases.admission(source,login.access(),clock);
                    var courier=DeliveryAssignmentNativePostgresCases.onwardCourier(source,driver,driverLogin.access());
                    var result=DeliveryAssignmentNativePostgresCases.assignCodAfterReceiving(fixture,source,destination,
                            proof.trip(),proof.confirmKey(),labels,original,staff,ops,dispatcher,driver,courier,deadline,batch);
                    assertTrue(assigned.add(Objects.requireNonNull(result.assignment().assignmentId())));
                    assertNull(result.assignment().movementId());
                    assertNull(loads.put(labels,result));
                }
            }
            assertEquals(3,assigned.size());
            assertTrue(Instant.now().isBefore(until));
            assertEquals(0,new JdbcTemplate(source).queryForObject("SELECT count(*) FROM finance.cod_collection",Integer.class));
            System.out.println("BL501_THREE_WEB_ASSIGNMENTS_VERIFIED");
            if(!Boolean.getBoolean("test.bl501.release-web"))return;
            var end=until;
            for(var proof:loads.values())end=proof.station().bound(end);
            var scope=new CurrentLegCommandPostgresCases.Scope(administration,workforce,assignments,request,end,android);
            var lease=NativeCodFinalLease.forFixture(fixture,source,scope);
            boolean checkCourier=Boolean.getBoolean("test.bl501.courier-reads");
            var movements=new HashSet<UUID>();
            try(lease;
                var priorOps=CurrentLegCommandPostgresCases.deliveryLogin(source,IdentitySessionStorage.OPS,dispatcher,clock);
                var priorDriver=CurrentLegCommandPostgresCases.deliveryLogin(source,IdentitySessionStorage.COURIER,mobile,clock)){
                var limit=Instant.now().plusSeconds(900);
                if(checkCourier)lease.open(staff,driver,destination,limit.isBefore(end)?limit:end);
                else lease.openReleaseOnly(staff,driver,destination,end);
                try(var login=CurrentLegCommandPostgresCases.deliveryLogin(source,IdentitySessionStorage.OPS,dispatcher,clock);
                    var driverLogin=CurrentLegCommandPostgresCases.deliveryLogin(source,IdentitySessionStorage.COURIER,mobile,clock)){
                    lease.requireRotated(staff,priorOps.access().sessionId(),priorOps.access().authVersion(),login.access());
                    lease.requireRotated(driver,priorDriver.access().sessionId(),priorDriver.access().authVersion(),driverLogin.access());
                    var ops=StationSortingCommandPostgresCases.admission(source,login.access(),clock);
                    var courier=DeliveryAssignmentNativePostgresCases.onwardCourier(source,driver,driverLogin.access());
                    for(var load:loads.entrySet())
                        assertTrue(movements.add(DeliveryAssignmentNativePostgresCases.releaseBatchPair(fixture,source,
                                destination,driver,ops,courier,dispatcher,load.getKey(),load.getValue(),end)));
                }
                if(checkCourier){
                    var checks=new LinkedHashMap<StationDeliveryRelease.Reference,List<StationParcelReads.Label>>();
                    loads.forEach((labels,proof)->assertNull(checks.put(
                            new StationDeliveryRelease.Reference(proof.assignment().assignmentId(),1),labels)));
                    var desk=Boolean.getBoolean("test.bl501.counter")
                            ?new NativeCounterDesk(fixture,source,scope,lease,staff,driver,destination,dispatcher,mobile):null;
                    CourierCompletionCustomerNativeHttpsRuntime.checkReleasedBatch(fixture,source,mobile,end,checks,
                            new NativeCodCohortProof.Batch(source,coverage,desk),android);
                    System.out.println("BL501_THREE_COURIER_HTTPS_READS_VERIFIED");
                }
            } finally {
                if(lease.closedAndVerified())System.out.println(checkCourier
                        ?"BL501_FIN02_FIVE_REVOKED_VERIFIED":"BL501_RELEASE_TWO_REVOKED_VERIFIED");
            }
            assertTrue(lease.closedAndVerified());
            assertEquals(3,movements.size());
            assertEquals(android==null?0:3,new JdbcTemplate(source).queryForObject("SELECT count(*) FROM finance.cod_collection",Integer.class));
            System.out.println("BL501_THREE_COMPONENT_COURIER_WEB_STATION_RELEASES_VERIFIED");
        }
    }

    private record PhysicalLeg(UUID destination,UUID link,Instant effectiveFrom){}
    private PhysicalLeg physicalNextLegRegistry(AdminOnboardingPostgresFixture fixture,UUID hub,
        AdminCommandAdmission network,CarrierNetworkCommands registry,UUID request,boolean freshRestrictions)throws Exception{
        var realm=network.executeNetwork(request,c->{c.requireCurrent();return c.realmId();});
        if(!freshRestrictions)LinehaulReceivingSchemaPostgresCases.installNextLeg67(fixture.database(),realm);
        var before=immutable(fixture);var held=holders(fixture);Instant starts=Instant.now().plusSeconds(2);
        var config=new CarrierNetworkCommands.SiteConfiguration("Destination Station","Synthetic destination","SIM-A2",
            new java.math.BigDecimal("10.8"),new java.math.BigDecimal("106.7"),"Asia/Ho_Chi_Minh",Map.of(),
            completionConsumer instanceof ReturnCompletionPostgresCases
                    ?List.of("SITE_READ","LINEHAUL_RECEIVING","STATION_INTAKE")
                    :List.of("SITE_READ","LINEHAUL_RECEIVING"),"ACTIVE",starts,null);
        var site=network.executeNetwork(request,c->registry.createSite(c,UUID.randomUUID(),
            new CarrierNetworkCommands.SiteInput(completionConsumer instanceof ReturnCompletionPostgresCases
                    ?"SIM-DROP-A2":"DEST-STATION-A2","STATION",config),"Owned physical final-Station prerequisite"));
        UUID key=UUID.randomUUID();var input=new CarrierNetworkCommands.LinkInput(hub,site.targetId(),
            "ROAD_STANDARD","ARGO-SIM-COVERAGE-1","SIM-A1","SIM-DROP-A1",starts.plusSeconds(1),null);
        var link=network.executeNetwork(request,c->registry.createLink(c,key,input,"Owned physical Hub to final-Station leg"));
        assertEquals(1,link.committedVersion());assertFalse(link.replayed());
        assertTrue(network.executeNetwork(request,c->registry.createLink(c,key,input,"Owned physical Hub to final-Station leg")).replayed());
        String links=scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY t.id)::text) FROM dispatch.carrier_site_link t");
        String receipts=networkEvidence(fixture);Instant invalidStarts=Instant.now().plusSeconds(30);
        for(var invalid:List.of(
            new CarrierNetworkCommands.LinkInput(hub,site.targetId(),"ROAD_STANDARD","WRONG-DATASET","SIM-A1","SIM-DROP-A1",invalidStarts,null),
            new CarrierNetworkCommands.LinkInput(hub,site.targetId(),"ROAD_STANDARD","ARGO-SIM-COVERAGE-1","SIM-A2","SIM-DROP-A1",invalidStarts,null),
            new CarrierNetworkCommands.LinkInput(hub,site.targetId(),"ROAD_STANDARD","ARGO-SIM-COVERAGE-1","SIM-A1","WRONG-DROP",invalidStarts,null)))
            assertEquals(CarrierNetworkCommands.Code.VALIDATION_FAILED,assertThrows(CarrierNetworkCommands.Failure.class,
                ()->network.executeNetwork(request,c->registry.createLink(c,UUID.randomUUID(),invalid,"Owned invalid original service binding"))).code());
        assertEquals(CarrierNetworkCommands.Code.IDEMPOTENCY_CONFLICT,assertThrows(CarrierNetworkCommands.Failure.class,
            ()->network.executeNetwork(request,c->registry.createLink(c,key,input,"Changed original reason"))).code());
        assertEquals(links,scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY t.id)::text) FROM dispatch.carrier_site_link t"));
        assertEquals(receipts,networkEvidence(fixture));
        assertEquals(before,immutable(fixture));assertEquals(held,holders(fixture));
        return new PhysicalLeg(site.targetId(),link.targetId(),input.effectiveFrom());
    }
}
