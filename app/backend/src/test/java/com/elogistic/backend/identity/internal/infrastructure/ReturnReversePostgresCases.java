package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.IdentitySessionCommands;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.internal.infrastructure.*;
import com.elogistic.backend.workflow.internal.*;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;

/** Approved23e/7d10, disposable SOURCE PG only. No Native/Web acceptance claim. */
final class ReturnReversePostgresCases {
    record Publication(ReturnRoutingReads.BookedRoute booked,UUID station,String stationCode,
                       UUID linkKey,UUID coverageKey,UUID publishKey) {}
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final Runnable current;
    private final Path journal;
    private final UUID station;
    private final ReturnRoutingReads.Selection selected;
    private final List<StationParcelReads.Label> labels;
    private final JdbcBusinessReturnService services;
    private final JdbcStationInventory inventory;
    private final JdbcStationParcelReads parcels;
    private final JdbcStationSorting sorting;
    private final JdbcStationManifest manifests;
    private final JdbcLinehaulPlanning planning;
    private final Map<UUID,Long> initialCustody;

    private ReturnReversePostgresCases(DataSource source,Runnable current,Path journal,UUID station,
            List<StationParcelReads.Label> labels,ReturnApprovals.Receipt approved) {
        this.source=source;this.jdbc=new JdbcTemplate(source);this.current=current;this.journal=journal;
        this.station=station;this.labels=List.copyOf(labels);
        selected=new ReturnRoutingReads.Selection(approved.authorization(),labels.getFirst().shipmentId(),
                labels.stream().map(l->new StationParcelReads.Binding(l.parcelId(),l.shipmentId())).toList());
        services=new JdbcBusinessReturnService(source,"TEST",()->true,
                new com.elogistic.backend.pricing.internal.infrastructure.JdbcHistoricalTariffServices(source,true));
        inventory=new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST");
        parcels=new JdbcStationParcelReads(source,true);sorting=new JdbcStationSorting(source,true,"TEST");
        manifests=new JdbcStationManifest(source,true,"TEST");planning=new JdbcLinehaulPlanning(source,true,"TEST");
        initialCustody=jdbc.query("SELECT parcel_id,custody_version FROM dispatch.pilot_custody WHERE shipment_id=? ORDER BY parcel_id",
                (r,n)->Map.entry(r.getObject(1,UUID.class),r.getLong(2)),selected.shipmentId()).stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey,Map.Entry::getValue));
        assertEquals(2,initialCustody.size());
    }

    static boolean complete(AdminOnboardingPostgresFixture fixture,DataSource source,
            CurrentLegCommandPostgresCases.Scope scope,Runnable current,Instant until,Path journal,
            UUID clerk,String clerkLogin,UUID driver,String driverLogin,String password,UUID station,
            List<StationParcelReads.Label> labels,ReturnApprovals.Receipt approved,
            JdbcBusinessReturnEligibility eligibility,UUID organization,UUID facility,UUID recipient,
            Consumer<Publication> publish)throws Exception {
        var test=new ReturnReversePostgresCases(source,current,journal,station,labels,approved);
        current.run();
        UUID origin=test.jdbc.queryForObject("SELECT origin_ref FROM orders.shipment_action_revision WHERE action_id=? AND revision=2 AND decision='APPROVED' AND origin_kind='DROP_OFF'",
                UUID.class,selectedAction(approved));
        assertNotNull(origin);assertNotEquals(station,origin);
        record Binding(UUID actor,UUID site,String permission) {}
        var bindings=new ArrayList<Binding>();
        for(String permission:List.of("STATION_SORT_WRITE","STATION_MANIFEST_READ","STATION_MANIFEST_WRITE",
                "STATION_MANIFEST_SEAL","TRANSFER_READ","TRANSFER_PREPARE","TRANSFER_HANDOVER"))
            bindings.add(new Binding(clerk,station,permission));
        for(String permission:List.of("RECEIVING_READ","RECEIVING_CONFIRM","RETURN_HANDOVER_CONFIRM"))
            bindings.add(new Binding(clerk,origin,permission));
        bindings.add(new Binding(driver,station,"LINEHAUL_HANDOVER"));
        bindings.add(new Binding(driver,origin,"LINEHAUL_TRANSPORT"));
        assertEquals(12,bindings.size());
        var issuers=JdbcWorkforceCommands.forCashierRuntime(source,scope.administration(),fixture.protection(),
                ()->false,false,false,false,true,true);
        var assignments=JdbcWorkforceSiteAssignments.forReturnHandover(source);
        var added=new ArrayList<WorkforceSiteAssignments.Grant>();
        var baseline=test.jdbc.queryForList("SELECT parcel_id,custody_version,current_movement_id FROM dispatch.pilot_custody WHERE shipment_id=? ORDER BY parcel_id",test.selected.shipmentId());
        ReturnCompletionPostgresCases.journal(journal,Map.of("operation","REVERSE_PREPARED","approval","7d10e612",
                "until",until.toString(),"bindings",bindings,"action",approved.authorization(),"custody",baseline),false);
        boolean duty=false;UUID mandate=null;
        try {
            for(var binding:bindings) {
                current.run();
                int existing=test.jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id=? AND site_id=? AND permission=? AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp()",
                        Integer.class,binding.actor(),binding.site(),binding.permission());
                if(existing==1)continue;assertEquals(0,existing);
                ReturnCompletionPostgresCases.journal(journal,Map.of("operation","REVERSE_GRANT_PREPARED","binding",binding),false);
                var grant=LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),binding.actor(),binding.site(),
                        binding.permission(),until,scope.administration(),issuers,assignments);
                added.add(grant);
                ReturnCompletionPostgresCases.journal(journal,Map.of("operation","REVERSE_GRANTED","id",grant.id(),"binding",binding),false);
            }
            current.run();
            try(var connection=fixture.database().migrationConnection();var role=connection.createStatement()) {
                role.execute("SET ROLE "+fixture.database().owner());
                try(var q=connection.prepareStatement("INSERT INTO dispatch.return_planning_assignment(actor_id,station_id,action_id,action_revision,valid_from,valid_until) VALUES(?,?,?,2,clock_timestamp(),?)")) {
                    q.setObject(1,clerk);q.setObject(2,station);q.setObject(3,selectedAction(approved));
                    q.setTimestamp(4,java.sql.Timestamp.from(until));assertEquals(1,q.executeUpdate());duty=true;
                }
            }
            ReturnCompletionPostgresCases.journal(journal,Map.of("operation","PLANNING_DUTY_GRANTED","actor",clerk,"station",station,"action",approved.authorization()),false);
            var opsSessions=sessions(source,IdentitySessionStorage.OPS);
            var courierSessions=sessions(source,IdentitySessionStorage.COURIER);
            try(var opsLogin=opsSessions.loginIdentity(new IdentitySessionCommands.Login(clerkLogin,password,UUID.randomUUID()));
                var courierLogin=courierSessions.loginIdentity(new IdentitySessionCommands.Login(driverLogin,password,UUID.randomUUID()))) {
                try {
                    var ops=StationSortingCommandPostgresCases.admission(source,opsLogin.access());
                    var courier=DeliveryAssignmentNativePostgresCases.admission(source,courierLogin.access());
                    var booked=test.withPlan(ops,(b,a)->b);
                    assertEquals(origin,((ReturnHandoverReads.DropOff)booked.origin()).originalStation().id());
                    String code=test.jdbc.queryForObject("SELECT code FROM dispatch.carrier_site WHERE id=?",String.class,station);
                    var publication=new Publication(booked,station,code,UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID());
                    ReturnCompletionPostgresCases.journal(journal,Map.of("operation","REVERSE_NETWORK_PREPARED","publication",publication),false);
                    current.run();publish.accept(publication);
                    var trip=test.plan(fixture,ops,driver,code,eligibility);
                    test.transport(ops,courier,trip,origin,eligibility);
                    current.run();
                    mandate=test.mandate(fixture,organization,facility,recipient,until);
                    test.handover(fixture,ops,eligibility,organization,facility,recipient,origin);
                } finally {
                    ReturnCompletionPostgresCases.logout(opsSessions,opsLogin);
                    ReturnCompletionPostgresCases.logout(courierSessions,courierLogin);
                    test.noSession(opsLogin.access().sessionId());test.noSession(courierLogin.access().sessionId());
                }
            }
            return true;
        } finally {
            var checks=new ArrayList<org.junit.jupiter.api.function.Executable>();
            if(mandate!=null) {UUID issued=mandate;checks.add(()->test.revokeMandate(fixture,issued));}
            if(duty)checks.add(()->{
                try(var connection=fixture.database().migrationConnection();var role=connection.createStatement()) {
                    role.execute("SET ROLE "+fixture.database().owner());
                    try(var q=connection.prepareStatement("UPDATE dispatch.return_planning_assignment SET revoked_at=clock_timestamp() WHERE actor_id=? AND station_id=? AND action_id=? AND action_revision=2 AND revoked_at IS NULL")) {
                        q.setObject(1,clerk);q.setObject(2,station);q.setObject(3,selectedAction(approved));assertEquals(1,q.executeUpdate());
                    }
                    try(var q=connection.prepareStatement("SELECT count(*) FROM dispatch.return_planning_assignment WHERE actor_id=? AND action_id=? AND revoked_at IS NULL")) {
                        q.setObject(1,clerk);q.setObject(2,selectedAction(approved));try(var r=q.executeQuery()){assertTrue(r.next());assertEquals(0,r.getInt(1));}
                    }
                }
                ReturnCompletionPostgresCases.journal(journal,Map.of("operation","PLANNING_DUTY_REVOKED","actor",clerk),false);
            });
            for(var grant:added)checks.add(()->{
                scope.administration().execute(scope.request(),grant.accountId(),actor->{
                    var plan=issuers.prepareScope(actor,UUID.randomUUID(),new com.elogistic.backend.identity.api.WorkforceCommands.ScopeMutation(
                            grant.accountId(),grant.version(),"REVOKE_SITE",null,grant.id(),null,null,null,"Owned7d10 Return cleanup"));
                    return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(actor,plan),grant.version());
                });
                assertEquals("REVOKED",test.jdbc.queryForObject("SELECT state FROM dispatch.operational_site_assignment WHERE id=?",String.class,grant.id()));
                ReturnCompletionPostgresCases.journal(journal,Map.of("operation","REVERSE_REVOKED","id",grant.id()),false);
            });
            assertAll(checks);
        }
    }
    private static UUID selectedAction(ReturnApprovals.Receipt approved){return approved.authorization().id();}
    private static IdentitySessionCommands sessions(DataSource source,IdentitySessionStorage kind) {
        return IdentitySessions.staff(new JdbcIdentitySessionStore(source,kind),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
    }
    private void noSession(UUID id) {
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE id=? AND revoked_at IS NULL",Integer.class,id));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.refresh_token WHERE session_id=? AND revoked_at IS NULL",Integer.class,id));
    }
    private <T>T withPlan(JdbcOperationalStaffAdmission ops,BiFunction<ReturnRoutingReads.BookedRoute,CurrentReturnEvidence.PlanningAccess,T> work) {
        current.run();
        return ops.execute("scoped-issued-ops",UUID.randomUUID(),actor->inventory.read(new StationInventory.Access() {
            public UUID accountId(){ops.requireCurrent(actor);return actor.actor().accountId();}
            public void requireCurrent(Object resource){current.run();ops.requireCurrent(actor,resource);}
        },station,view->{
            Object resource=TransactionSynchronizationManager.getResource(source);
            var physical=new StationSorting.Access() {
                public UUID accountId(){ops.requireCurrent(actor);return actor.actor().accountId();}
                public UUID sessionId(){ops.requireCurrent(actor);return actor.sessionId();}
                public long securityVersion(){ops.requireCurrent(actor);return actor.actor().securityVersion();}
                public UUID requestId(){ops.requireCurrent(actor);return actor.requestId();}
                public void requireCurrent(Object actual){current.run();ops.requireCurrent(actor,actual);view.requireCurrent(actual);}
                public void requireHeld(UUID parcel,UUID shipment){view.requireHeld(parcel,shipment);}
            };
            var access=new ReturnRoutingReads.Access() {
                public void requireCurrent(Object actual,ReturnRoutingReads.Selection expected){assertSame(resource,actual);assertEquals(selected,expected);physical.requireCurrent(actual);}
                public UUID plannerId(Object actual,ReturnRoutingReads.Selection expected){requireCurrent(actual,expected);return physical.accountId();}
                public void requirePlanning(Object actual,ReturnRoutingReads.Route route,List<ReturnRoutingReads.Handback> rows){
                    requireCurrent(actual,route.selection());
                    JdbcStationHandbackRecovery.requireReturnPlanning(source,()->true,
                            LinehaulHandoverWorkflow.opsAccess(ops,actor),station,new StationSorting.ReturnPlan(selected,rows));
                }
            };
            return CurrentReturnEvidence.plan(resource,selected,access,physical,services,work);
        }));
    }
    private List<StationSorting.Facts> facts(CurrentReturnEvidence.PlanningAccess actor,ReturnRoutingReads.BookedRoute booked,String code) {
        Object resource=TransactionSynchronizationManager.getResource(source);
        var projection=new StationParcelReads.Access() {
            public void requireCurrent(Object actual){actor.requireCurrent(actual);}
            public void requireHeld(StationParcelReads.Binding binding){actor.requireHeld(binding.parcelId(),binding.shipmentId());}
        };
        return parcels.get(projection,selected.parcels()).stream().map(p->CurrentReturnEvidence.reverseLeg(resource,booked,actor,station,code,p,
                new com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads(source,true,"TEST"),
                new JdbcStationNetworkRoutes(source,Clock.systemUTC(),true,"TEST"))).toList();
    }
    private UUID key(String operation,Object input)throws Exception {
        current.run();UUID key=UUID.randomUUID();
        ReturnCompletionPostgresCases.journal(journal,Map.of("operation",operation,"key",key,"input",input),false);return key;
    }
    private static StationSorting.RouteReference reference(StationNetworkRoutes.Route route) {
        return new StationSorting.RouteReference(route.destinationSiteId(),route.linkId(),route.linkVersion(),route.originSiteVersion(),route.destinationSiteVersion());
    }
    private LinehaulPlanning.Trip plan(AdminOnboardingPostgresFixture fixture,JdbcOperationalStaffAdmission ops,UUID driver,String code,
            JdbcBusinessReturnEligibility eligibility)throws Exception {
        var workflow=new StationReturnPlanningWorkflow(source,ops,eligibility,services,inventory,parcels,
                new com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads(source,true,"TEST"),
                new JdbcStationNetworkRoutes(source,Clock.systemUTC(),true,"TEST"),sorting,manifests,planning,
                (actor,site)->JdbcStationHandbackRecovery.currentReturns(source,()->true,actor,site));
        var request=new com.elogistic.backend.identity.api.staff.StaffRequestContext.Request(UUID.randomUUID(),"scoped-issued-ops");
        var selection=new StationReturnPlanningWorkflow.Selection(selected.authorization(),selected.shipmentId());
        UUID noPlan=key("RETURN_REJECT_MISSING_PLAN_PREPARED",labels.getFirst().parcelId());
        var commandCount=StationReleaseNativePostgresCases.scalar(fixture,"SELECT count(*) FROM dispatch.station_command_receipt");
        assertThrows(StationSorting.Failure.class,()->withPlan(ops,(booked,actor)->{
            var fact=facts(actor,booked,code).getFirst();var state=sorting.currentLeg(actor,station,fact.parcelId());
            var plain=new StationSorting.Access() {
                public UUID accountId(){return actor.accountId();}public UUID sessionId(){return actor.sessionId();}
                public long securityVersion(){return actor.securityVersion();}public UUID requestId(){return actor.requestId();}
                public void requireCurrent(Object resource){actor.requireCurrent(resource);}
                public void requireHeld(UUID parcel,UUID shipment){actor.requireHeld(parcel,shipment);}
            };
            return sorting.confirm(plain,station,noPlan,new StationSorting.Command(fact.parcelId(),1,
                    reference(fact.route()),state.expectedDecisionVersion(),"Missing Return binding must fail"),()->fact);
        }));
        UUID wrongOrigin=key("RETURN_REJECT_WRONG_BOOKED_ORIGIN_PREPARED",labels.getFirst().parcelId());
        assertThrows(StationSorting.Failure.class,()->withPlan(ops,(booked,actor)->{
            var fact=facts(actor,booked,code).getFirst();var state=sorting.currentLeg(actor,station,fact.parcelId());
            var wrong=new StationSorting.Facts(fact.parcelId(),fact.shipmentId(),fact.handlingVersion(),fact.bookingDatasetVersion(),
                    "WRONG-ORIGINAL-DROP",fact.route(),fact.coverage());
            return sorting.confirm(actor,station,wrongOrigin,new StationSorting.Command(fact.parcelId(),1,
                    reference(fact.route()),state.expectedDecisionVersion(),"Original booked origin must match"),()->wrong);
        }));
        assertEquals(commandCount,StationReleaseNativePostgresCases.scalar(fixture,"SELECT count(*) FROM dispatch.station_command_receipt"));
        ReturnCompletionPostgresCases.journal(journal,Map.of("operation","RETURN_SORT_NEGATIVES_PASSED","receiptCountUnchanged",true),false);
        var decisions=new ArrayList<StationManifest.Selection>();
        for(var label:labels) {
            UUID key=key("RETURN_SORT_PREPARED",label.parcelId());
            var workspace=workflow.current(request,station,selection,null,null);
            int index=java.util.stream.IntStream.range(0,workspace.facts().size())
                    .filter(i->workspace.facts().get(i).parcelId().equals(label.parcelId())).findFirst().orElseThrow();
            var command=new StationSorting.Command(label.parcelId(),1,reference(workspace.facts().get(index).route()),
                    workspace.sorting().get(index).expectedDecisionVersion(),"Approved Return to original DropOff");
            var result=workflow.sort(request,station,selection,key,command);
            assertEquals(result.decision(),workflow.sortReceipt(request,station,selection,key,command).decision());
            assertThrows(RuntimeException.class,()->workflow.sortReceipt(request,station,selection,key,
                    new StationSorting.Command(command.parcelId(),1,command.route(),command.expectedDecisionVersion(),"Changed original content")));
            decisions.add(new StationManifest.Selection(label.parcelId(),result.decision().id(),result.decision().version(),1));
        }
        UUID create=key("RETURN_MANIFEST_PREPARED",decisions);
        var beforeCreate=workflow.current(request,station,selection,null,null);
        var createInput=new StationManifest.Command(null,0,reference(beforeCreate.facts().getFirst().route()),decisions);
        var created=workflow.manifest(request,station,selection,create,"CREATE",createInput);
        assertEquals(created.manifest(),workflow.manifestReceipt(request,station,selection,create,"CREATE",createInput).manifest());
        assertThrows(RuntimeException.class,()->workflow.manifestReceipt(request,station,selection,create,"SEAL",createInput));
        assertEquals(created.manifest().id(),workflow.current(request,station,selection,created.manifest().id(),null).manifest().manifest().id());
        UUID seal=key("RETURN_SEAL_PREPARED",created.manifest().id());
        var sealInput=new StationManifest.Command(created.manifest().id(),created.manifest().version(),createInput.route(),decisions);
        var sealed=workflow.manifest(request,station,selection,seal,"SEAL",sealInput);
        assertEquals(sealed.manifest(),workflow.manifestReceipt(request,station,selection,seal,"SEAL",sealInput).manifest());
        var ready=workflow.current(request,station,selection,sealed.manifest().id(),null);
        assertNull(ready.trip());assertTrue(ready.drivers().items().stream().anyMatch(d->d.accountId().equals(driver)));
        UUID tripKey=key("RETURN_TRIP_PREPARED",sealed.manifest().id());
        var tripInput=new LinehaulPlanning.Command(null,0,sealed.manifest().id(),sealed.manifest().version(),sealed.manifest().seal().id(),driver);
        var trip=workflow.trip(request,station,selection,tripKey,tripInput);
        assertEquals(trip.trip().id(),workflow.tripReceipt(request,station,selection,tripKey,tripInput).trip().id());
        assertEquals(trip.trip().id(),workflow.current(request,station,selection,sealed.manifest().id(),null).trip().id());
        assertEquals("ASSIGNED",trip.trip().state());assertEquals(2,trip.trip().items().size());
        ReturnCompletionPostgresCases.journal(journal,Map.of("operation","RETURN_ASSIGNED","trip",trip.trip().id(),"manifest",sealed.manifest().id(),"seal",sealed.manifest().seal().id()),false);
        return trip.trip();
    }

    private void transport(JdbcOperationalStaffAdmission ops,JdbcCourierAdmission courier,LinehaulPlanning.Trip trip,UUID origin,
            JdbcBusinessReturnEligibility eligibility)throws Exception {
        var coverage=new com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads(source,true,"TEST");
        // Match the current-leg provider injected on Compose, including its forward-route checks.
        var beans=new org.springframework.beans.factory.support.StaticListableBeanFactory();
        beans.addBean("manifestWorkflow",StationManifestCommandPostgresCases.workflow(source,ops));
        var tripReads=new LinehaulPlanningWorkflow(ops,courier,inventory,planning,parcels,coverage,true,
                beans.getBeanProvider(StationManifestWorkflow.class),Optional.of(eligibility));
        var handovers=new LinehaulHandoverWorkflow(ops,courier,new JdbcLinehaulHandover(source,true,"TEST"),parcels,tripReads);
        var scans=new ArrayList<LinehaulHandover.Scan>();scans.add(new LinehaulHandover.Scan(LinehaulHandover.ScanKind.SEAL,trip.seal().id().toString()));
        labels.forEach(l->scans.add(new LinehaulHandover.Scan(LinehaulHandover.ScanKind.PARCEL,l.barcode())));
        for(var scan:scans) {
            UUID opsKey=key("RETURN_OPS_SCAN_PREPARED",scan),courierKey=key("RETURN_COURIER_SCAN_PREPARED",scan);
            ops.execute("scoped-issued-ops",UUID.randomUUID(),c->handovers.command(c,station,opsKey,LinehaulHandover.Operation.SCAN,new LinehaulHandover.Command(trip.id(),trip.version(),scan,null)));
            courier.execute("assignment-courier",UUID.randomUUID(),c->handovers.courierCommand(c,courierKey,LinehaulHandover.Operation.SCAN,new LinehaulHandover.Command(trip.id(),trip.version(),scan,null)));
        }
        UUID acknowledge=key("RETURN_COURIER_ACK_PREPARED",trip.id());
        courier.execute("assignment-courier",UUID.randomUUID(),c->handovers.courierCommand(c,acknowledge,LinehaulHandover.Operation.CONFIRM,
                new LinehaulHandover.Command(trip.id(),trip.version(),null,new LinehaulHandover.Checklist(true,true))));
        UUID handover=key("RETURN_HANDOVER_PREPARED",trip.id());
        var reference=new LinehaulHandover.RouteReference(0,null);
        var handed=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->handovers.routedCommand(c,station,handover,LinehaulHandover.Operation.CONFIRM,
                new LinehaulHandover.RoutedCommand(trip.id(),trip.version(),null,null,reference)));
        assertEquals("HANDOVER_CONFIRMED",handed.workspace().trip().state());
        var receiving=new LinehaulReceivingWorkflow(ops,courier,new JdbcLinehaulTransport(source,true,"TEST"),new JdbcLinehaulReceiving(source,true,"TEST"),parcels);
        UUID depart=key("RETURN_DEPART_PREPARED",trip.id());
        var departed=courier.execute("assignment-courier",UUID.randomUUID(),c->receiving.transportCommand(c,depart,LinehaulTransport.Operation.DEPART,new LinehaulTransport.Command(trip.id(),handed.workspace().trip().version())));
        UUID arrive=key("RETURN_ARRIVE_PREPARED",trip.id());
        var arrived=courier.execute("assignment-courier",UUID.randomUUID(),c->receiving.transportCommand(c,arrive,LinehaulTransport.Operation.ARRIVE,new LinehaulTransport.Command(trip.id(),departed.workspace().trip().version())));
        long version=arrived.workspace().trip().version();
        for(var scan:scans) {
            UUID key=key("RETURN_RECEIVING_SCAN_PREPARED",scan);
            var input=new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.valueOf(scan.kind().name()),scan.value());
            ops.execute("scoped-issued-ops",UUID.randomUUID(),c->receiving.receivingCommand(c,origin,key,LinehaulReceiving.Operation.SCAN,
                    new LinehaulReceiving.Command(trip.id(),version,input,null,null)));
        }
        var observed=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->receiving.receivingDetail(c,origin,trip.id()));
        var ids=observed.scans().stream().map(LinehaulReceiving.ObservedScan::id).sorted().toList();
        UUID key=key("RETURN_RECEIVING_PREPARED",Map.of("trip",trip.id(),"version",version,"scans",ids));
        var received=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->receiving.receivingCommand(c,origin,key,LinehaulReceiving.Operation.CONFIRM,
                new LinehaulReceiving.Command(trip.id(),version,null,ids,null)));
        assertEquals("RECEIVED",received.workspace().trip().state());
        assertEquals(new HashSet<>(selected.parcels().stream().map(StationParcelReads.Binding::parcelId).toList()),new HashSet<>(received.workspace().destinationHeldParcelIds()));
        ReturnCompletionPostgresCases.journal(journal,Map.of("operation","RETURN_ORIGIN_RECEIVED","trip",trip.id(),"receipts",received.workspace().receivingReceipts()),false);
    }

    private UUID mandate(AdminOnboardingPostgresFixture fixture,UUID organization,UUID facility,UUID recipient,Instant until)throws Exception {
        current.run();UUID event=UUID.randomUUID();
        key("RETURN_MANDATE_PREPARED",Map.of("event",event,"recipient",recipient,"organization",organization,"facility",facility,"until",until.toString()));
        try(var c=fixture.database().migrationConnection();var role=c.createStatement()) {
            role.execute("SET ROLE "+fixture.database().owner());
            try(var q=c.prepareStatement("""
                    INSERT INTO merchant.return_recipient_mandate(action_id,action_revision,decision_ref,shipment_id,
                      organization_id,facility_id,account_id,membership_id,authority_version,valid_from,valid_until,event_id)
                    SELECT a.action_id,a.revision,a.revision_id,a.shipment_id,?,?,m.account_id,m.id,m.authority_version,clock_timestamp(),?,?
                    FROM orders.shipment_action_revision a JOIN merchant.membership m ON m.organization_id=? AND m.account_id=? AND m.state='ACTIVE'
                    WHERE a.action_id=? AND a.revision=2 AND a.decision='APPROVED'
                    """)) {
                q.setObject(1,organization);q.setObject(2,facility);q.setTimestamp(3,java.sql.Timestamp.from(until));q.setObject(4,event);
                q.setObject(5,organization);q.setObject(6,recipient);q.setObject(7,selected.authorization().id());assertEquals(1,q.executeUpdate());
            }
        }
        ReturnCompletionPostgresCases.journal(journal,Map.of("operation","RETURN_MANDATE_GRANTED","event",event),false);return event;
    }
    private void revokeMandate(AdminOnboardingPostgresFixture fixture,UUID event)throws Exception {
        try(var c=fixture.database().migrationConnection();var role=c.createStatement()) {
            role.execute("SET ROLE "+fixture.database().owner());
            try(var q=c.prepareStatement("""
                    INSERT INTO merchant.return_recipient_mandate(action_id,action_revision,decision_ref,shipment_id,
                      organization_id,facility_id,account_id,membership_id,authority_version,valid_from,valid_until,issued_event)
                    SELECT action_id,action_revision,decision_ref,shipment_id,organization_id,facility_id,account_id,membership_id,
                      authority_version,valid_from,valid_until,event_id FROM merchant.return_recipient_mandate WHERE event_id=? AND issued_event IS NULL
                    """)){q.setObject(1,event);assertEquals(1,q.executeUpdate());}
            try(var q=c.prepareStatement("SELECT count(*) FROM merchant.return_recipient_mandate m WHERE m.event_id=? AND NOT EXISTS(SELECT FROM merchant.return_recipient_mandate r WHERE r.issued_event=m.event_id)")) {
                q.setObject(1,event);try(var r=q.executeQuery()){assertTrue(r.next());assertEquals(0,r.getInt(1));}
            }
        }
        ReturnCompletionPostgresCases.journal(journal,Map.of("operation","RETURN_MANDATE_REVOKED","event",event),false);
    }
    private void handover(AdminOnboardingPostgresFixture fixture,JdbcOperationalStaffAdmission ops,JdbcBusinessReturnEligibility eligibility,
            UUID organization,UUID facility,UUID recipient,UUID origin)throws Exception {
        var store=new JdbcIdentitySessionStore(source,IdentitySessionStorage.CUSTOMER);
        var sessions=IdentitySessions.customer(store,new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        var credentials=S003CustomerBrowserRuntime.operationsCustomerControlCredentials();
        try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(credentials.login(),credentials.password(),UUID.randomUUID()))) {
            try {
                assertEquals(recipient,login.access().accountId());
                var customers=new com.elogistic.backend.identity.internal.application.CustomerAdmissions(store,token->{
                    assertEquals("return-recipient",token);var grant=login.access();
                    return new com.elogistic.backend.identity.internal.application.port.CustomerAccessVerifier.Claim(grant.sessionId(),grant.accountId(),grant.authVersion(),grant.issuedAt(),grant.expiresAt());
                },(request,session)->assertEquals(login.access().sessionId(),session),Clock.systemUTC());
                var workflow=new ReturnHandoverWorkflow(source,customers,ops,eligibility,new JdbcReturnHandovers(source,"TEST",()->true));
                var customer=new com.elogistic.backend.identity.api.customer.CustomerRequestContext.Request(UUID.randomUUID(),"return-recipient");
                var staff=new com.elogistic.backend.identity.api.staff.StaffRequestContext.Request(UUID.randomUUID(),"scoped-issued-ops");
                var before=workflow.recipientCurrent(customer,selected.authorization().id(),selected.shipmentId());
                assertEquals(origin,before.selected().station());assertEquals(ReturnHandovers.Stage.AVAILABLE,before.stage());
                var recipientCommand=new ReturnHandovers.Command(key("RETURN_RECIPIENT_PREPARED",before.selected()),before.selected(),before.sourceDigest(),true,null);
                var confirmation=workflow.confirmRecipient(customer,recipientCommand);
                assertEquals(confirmation,workflow.recipientReceipt(customer,recipientCommand).orElseThrow());
                ReturnCompletionPostgresCases.journal(journal,Map.of("operation","RETURN_RECIPIENT_CONFIRMED","confirmation",confirmation.confirmation()),false);
                assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=? AND current_holder_kind='SITE'",Integer.class,selected.shipmentId()));
                var stationView=workflow.stationCurrent(staff,before.selected());
                var command=new ReturnHandovers.Command(key("RETURN_FINAL_HANDOVER_PREPARED",before.selected()),before.selected(),stationView.sourceDigest(),true,confirmation.confirmation());
                var returned=workflow.completeHandover(staff,command);
                assertEquals(ReturnHandovers.Stage.RETURNED,returned.stage());
                assertEquals(returned,workflow.handoverReceipt(staff,command).orElseThrow());
                ReturnCompletionPostgresCases.journal(journal,Map.of("operation","RETURN_FINAL_RECEIPT_COMMITTED","receipt",returned.receipt()),false);
                assertEquals("2",StationReleaseNativePostgresCases.scalar(fixture,
                        "SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id='"+selected.shipmentId()
                        +"' AND current_holder_kind='RECIPIENT' AND current_recipient_id='"+recipient+"'"));
                for(var original:initialCustody.entrySet())assertEquals(original.getValue()+3,
                        jdbc.queryForObject("SELECT custody_version FROM dispatch.pilot_custody WHERE parcel_id=?",Long.class,original.getKey()));
                assertEquals("1",StationReleaseNativePostgresCases.scalar(fixture,
                        "SELECT count(*) FROM dispatch.return_handover_receipt WHERE shipment_id='"+selected.shipmentId()+"'"));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_evidence WHERE shipment_id=?",Integer.class,selected.shipmentId()));
                assertEquals("UNPAID",jdbc.queryForObject("SELECT state FROM finance.pilot_shipping_obligation WHERE shipment_id=?",String.class,selected.shipmentId()));
                ReturnCompletionPostgresCases.journal(journal,Map.of("operation","RETURNED","receipt",returned.receipt(),"confirmation",returned.confirmation(),"parcels",returned.selected().parcels()),false);
            } finally {
                ReturnCompletionPostgresCases.logout(sessions,login);
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.customer_auth_session WHERE id=? AND revoked_at IS NULL",Integer.class,login.access().sessionId()));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.customer_refresh_token WHERE session_id=? AND revoked_at IS NULL",Integer.class,login.access().sessionId()));
            }
        }
    }
}
