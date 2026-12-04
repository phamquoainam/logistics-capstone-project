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
            for(String permission:List.of("SITE_READ","RECEIVING_READ","RECEIVING_CONFIRM","STATION_INVENTORY_READ"))
                LinehaulPlanningCommandPostgresCases.grant(source,request,staff,destination,permission,until,administration,workforce,assignments);
            for(UUID site:List.of(origin,destination))LinehaulPlanningCommandPostgresCases.grant(source,request,driver,site,"LINEHAUL_TRANSPORT",until,administration,workforce,assignments);
            var driverSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            var opsSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            try(var driverLogin=driverSessions.loginIdentity(new IdentitySessionCommands.Login(username(fixture,driver),password,UUID.randomUUID()));
                var opsLogin=opsSessions.loginIdentity(new IdentitySessionCommands.Login(username(fixture,staff),password,UUID.randomUUID()))){
                var grant=driverLogin.access();var ca=new JdbcCourierAdmission(source,token->{assertEquals("scoped-transport-courier",token);return new CustomerAccessVerifier.Claim(grant.sessionId(),grant.accountId(),grant.authVersion(),grant.issuedAt(),grant.expiresAt());},(id,session)->assertEquals(grant.sessionId(),session),Clock.systemUTC());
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
                assertEquals(LinehaulPlanning.Code.STATE_CONFLICT,assertThrows(LinehaulPlanning.Failure.class,()->ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.transportCommand(c,UUID.randomUUID(),LinehaulTransport.Operation.ARRIVE,new LinehaulTransport.Command(trip,initialVersion)))).code());
                assertEquals(initialHolders,holders(fixture));
                var departed=ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.transportCommand(c,departKey,LinehaulTransport.Operation.DEPART,new LinehaulTransport.Command(trip,initialVersion)));
                assertEquals("IN_TRANSIT",departed.workspace().trip().state());assertEquals(initialHolders,holders(fixture));
                var incoming=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.incoming(c,destination,null,25));
                assertEquals("IN_TRANSIT",incoming.items().stream().filter(t->t.id().equals(trip)).findFirst().orElseThrow().state());
                assertTrue(departed.workspace().trip().items().stream().allMatch(i->i.barcode()!=null));
                assertEquals("0",scalar(fixture,"SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='SITE'"));
                assertTrue(openNetworkWork(fixture,networkFacts,origin));assertTrue(openNetworkWork(fixture,networkFacts,destination));
                assertTrue(ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.transportRecover(c,departKey)).receipt().replayed());
                var arrived=ca.execute("scoped-transport-courier",UUID.randomUUID(),c->flow.transportCommand(c,UUID.randomUUID(),LinehaulTransport.Operation.ARRIVE,new LinehaulTransport.Command(trip,departed.workspace().trip().version())));
                assertEquals("ARRIVED",arrived.workspace().trip().state());assertEquals(initialHolders,holders(fixture));assertEquals(departed.workspace().departure().id(),arrived.workspace().arrival().departureEventId());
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
                assertTrue(openNetworkWork(fixture,networkFacts,origin));
                String partialHolders=holders(fixture);
                assertTrue(oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingRecover(c,destination,firstKey)).receipt().replayed());
                assertEquals(partialHolders,holders(fixture));
                var remainingScan=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(trip,partial.workspace().trip().version(),new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,labels.get(1).barcode()),null,null)));
                var finalIds=remainingScan.workspace().scans().stream().filter(s->s.kind()==LinehaulReceiving.ScanKind.SEAL&&s.classification()==LinehaulReceiving.Classification.MATCHED||labels.get(1).parcelId().equals(s.parcelId())).map(LinehaulReceiving.ObservedScan::id).sorted().toList();
                var completed=oa.execute("scoped-issued-ops",UUID.randomUUID(),c->flow.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.CONFIRM,new LinehaulReceiving.Command(trip,partial.workspace().trip().version(),null,finalIds,null)));
                assertEquals("RECEIVED",completed.workspace().trip().state());assertEquals(2,completed.workspace().receivingReceipts().size());assertEquals(2,completed.workspace().destinationHeldParcelIds().size());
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
                worker.reconcile();
                var inbox=new JdbcTemplate(source);
                for(var event:lifecyclePage.items()){
                    boolean notifiable=event.type()==LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED
                        ||event.type()==LinehaulOccurrences.LifecycleType.RECEIVING_CONFIRMED;
                    assertEquals(notifiable?1:0,inbox.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE source_event_id=?",Integer.class,event.id()));
                    if(notifiable)assertEquals(1,inbox.queryForObject("SELECT count(*) FROM notification.shipment_notice n JOIN orders.pilot_shipment s ON s.id=n.shipment_id WHERE n.source_event_id=? AND n.recipient_account_id=s.owner_id AND n.owner_kind='PERSONAL' AND n.source_kind='TRANSFER' AND n.notice_type=? AND n.state='PUBLISHED' AND n.attempts=1",Integer.class,event.id(),event.type()==LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED?"HANDOVER":"RECEIVING"));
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
            }
        }
    }
}
