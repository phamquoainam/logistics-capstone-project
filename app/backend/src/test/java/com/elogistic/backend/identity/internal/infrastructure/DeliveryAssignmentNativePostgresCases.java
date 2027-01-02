package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.internal.infrastructure.*;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcHistoricalTariffServices;
import com.elogistic.backend.workflow.internal.*;
import java.sql.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Real owning commands/Identity/PG after genuine fresh Booking and two receiving legs.
 * Token verifier and scan observations remain component fixtures, never Mobile/UAT. */
final class DeliveryAssignmentNativePostgresCases {
    static void roadRelease(DataSource source, JdbcOperationalStaffAdmission issuer, JdbcCourierAdmission courier,
                            UUID site, UUID driver, List<StationParcelReads.Label> labels) throws Exception {
        var policy=new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1");
        var physical=new JdbcDestinationDeliveryFacts(source,true,"TEST");
        var parcels=new JdbcStationParcelReads(source,true);
        var terminal=new JdbcTerminalDeliveryFacts(source,"TEST",()->true);
        var assignments=new JdbcDeliveryAssignments(source,"TEST",()->true);
        var routing=new JdbcStationParcelRoutingReads(source,parcels,new JdbcHistoricalTariffServices(source,true),true);
        var restrictions=new JdbcDeliveryRestrictionReads(source,true,()->Optional.of(policy));
        var commands=new DeliveryAssignmentCommands(assignments,physical,routing,restrictions,policy,terminal);
        var items=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->physical.list(ops(issuer,c),site,null,null,50,v->
            v.page().items().stream().filter(i->labels.stream().anyMatch(l->l.parcelId().equals(i.parcelId())
                && l.shipmentId().equals(i.shipmentId())))
            .map(i->new DeliveryAssignments.Item(new StationParcelReads.Binding(i.parcelId(),i.shipmentId()),i.custodyVersion())).toList()));
        assertEquals(2,items.size());
        var create=new DeliveryAssignments.Create(driver,items);
        var created=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,UUID.randomUUID(),create));
        assertEquals(DeliveryAssignments.State.ASSIGNED,created.assignment().state());
        var ref=new StationDeliveryRelease.Reference(created.assignment().id(),created.assignment().version());
        var port=new JdbcStationDeliveryRelease(source,"TEST",()->true);
        var release=new StationDeliveryReleaseCommands(port,assignments,parcels,routing,restrictions,policy,terminal,null,Optional.empty());
        StationReleaseWorkflowPostgresCases.Call station=(key,command,ignored)->issuer.execute("scoped-issued-ops",UUID.randomUUID(),
            c->release.ops(releaseOps(issuer,c),site,key,command));
        StationReleaseWorkflowPostgresCases.Call mobile=(key,command,ignored)->courier.execute("assignment-courier",UUID.randomUUID(),
            c->release.courier(releaseCourier(courier,c),key,command));
        for (var label:labels) {
            var scan=StationReleaseWorkflowPostgresCases.scan(ref,label);
            station.run(UUID.randomUUID(),scan,null);
            mobile.run(UUID.randomUUID(),scan,null);
        }
        var confirm=new StationDeliveryRelease.Command(ref,StationDeliveryRelease.Operation.CONFIRM,null,true);
        var ready=mobile.run(UUID.randomUUID(),confirm,null).workspace();
        assertTrue(ready.courierConfirmed());
        assertNull(ready.completed());
        var key=UUID.randomUUID();
        var movement=station.run(key,confirm,null).workspace().completed();
        assertNotNull(movement);
        assertTrue(station.run(key,confirm,null).receipt().replayed());
        CourierCompletionWriterPostgresCases.roadPod(source,courier,port,ref,labels);
    }

    /** DSP-01-N03: two independently admitted dispatchers contend for the same physical load. */
    private static DeliveryAssignments.Assignment raceDispatchers(AdminOnboardingPostgresFixture fixture,
            DataSource source, CurrentLegCommandPostgresCases.Scope scope, IdentitySessions sessions,
            String password, UUID site, UUID staff, JdbcOperationalStaffAdmission issuer,
            DeliveryAssignmentCommands commands, JdbcDestinationDeliveryFacts physical,
            List<DeliveryAssignments.Item> items, UUID driver, UUID other) throws Exception {
        String email = "second-dispatcher-" + UUID.randomUUID() + "@example.invalid";
        UUID colleague = AssignmentPermissionCompatibilityPostgresCases.activate(source, fixture, scope.workforce(),
                scope.request(), email, password, WorkforceCommands.Purpose.OPERATIONS);
        assertNotEquals(staff, colleague);
        // V86 requires the inventory and receiving reads for the physical eligibility check.
        for (String permission : List.of("SITE_READ", "STATION_INVENTORY_READ", "RECEIVING_READ",
                "DELIVERY_ELIGIBILITY_READ", "DELIVERY_ASSIGNMENT_READ", "DELIVERY_ASSIGNMENT_WRITE")) {
            LinehaulPlanningCommandPostgresCases.grant(source, scope.request(), colleague, site, permission,
                    scope.until(), scope.administration(), scope.workforce(), scope.assignments());
        }
        try (var login = sessions.loginIdentity(new IdentitySessionCommands.Login(email, password, UUID.randomUUID()));
             var pool = Executors.newFixedThreadPool(2)) {
            var peer = StationSortingCommandPostgresCases.admission(source, login.access());
            record Dispatch(UUID actor, JdbcOperationalStaffAdmission admission, UUID target) {}
            var entrants = List.of(new Dispatch(staff, issuer, driver), new Dispatch(colleague, peer, other));
            var ready = new CyclicBarrier(2);
            var attempts = new ArrayList<Future<DeliveryAssignments.Result>>();
            for (var entrant : entrants) {
                attempts.add(pool.submit(() -> {
                    var admission = entrant.admission();
                    var eligible = admission.execute("scoped-issued-ops", UUID.randomUUID(), c -> {
                        var access = ops(admission, c);
                        assertEquals(entrant.actor(), access.accountId());
                        return physical.list(access, site, null, null, 50, view -> view.page().items().stream()
                                .map(i -> new DeliveryAssignments.Item(new StationParcelReads.Binding(i.parcelId(), i.shipmentId()),
                                        i.custodyVersion())).toList());
                    });
                    assertEquals(Set.copyOf(items), Set.copyOf(eligible));
                    ready.await(10, TimeUnit.SECONDS);
                    try {
                        return admission.execute("scoped-issued-ops", UUID.randomUUID(), c -> {
                            var access = ops(admission, c);
                            assertEquals(entrant.actor(), access.accountId());
                            return commands.execute(access, site, UUID.randomUUID(),
                                    new DeliveryAssignments.Create(entrant.target(), items));
                        });
                    } catch (DeliveryAssignments.Failure denied) {
                        assertEquals(DeliveryAssignments.Code.STATE_CONFLICT, denied.code());
                        return null;
                    }
                }));
            }
            var first = attempts.getFirst().get(30, TimeUnit.SECONDS);
            var second = attempts.getLast().get(30, TimeUnit.SECONDS);
            assertNotEquals(first == null, second == null, "Exactly one dispatcher must win");
            var winner = first != null ? first : second;
            assertFalse(winner.receipt().replayed());
            assertEquals(first != null ? driver : other, winner.assignment().courierId());
            assertEquals(site, winner.assignment().siteId());
            assertEquals(DeliveryAssignments.State.ASSIGNED, winner.assignment().state());
            assertEquals(1, winner.assignment().version());
            assertEquals(Set.copyOf(items), Set.copyOf(winner.assignment().items()));
            return winner.assignment();
        }
    }
    private static void assertOnlyTask(DeliveryAssignments.Page page, UUID id, UUID site, UUID courier, long version) {
        assertNull(page.nextAfter());
        assertEquals(1, page.items().size());
        var task = page.items().getFirst();
        assertEquals(id, task.id());
        assertEquals(site, task.siteId());
        assertEquals(courier, task.courierId());
        assertEquals(version, task.version());
        assertEquals(DeliveryAssignments.State.ASSIGNED, task.state());
        assertEquals(2, task.parcelCount());
    }
    static DeliveryAssignments.OpsAccess ops(JdbcOperationalStaffAdmission issuer,OperationalStaffAdmission.Context c){
        return new DeliveryAssignments.OpsAccess(){
            public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
            public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
            public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
            public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
            public void requireCurrent(Object actual){issuer.requireCurrent(c,actual);}
        };
    }
    private static DeliveryAssignments.CourierAccess courier(JdbcCourierAdmission issuer,CourierAdmission.Context c){
        return new DeliveryAssignments.CourierAccess(){
            public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
            public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
            public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
            public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
            public void requireCurrent(Object actual){issuer.requireCurrent(c,actual);}
        };
    }
    private static StationDeliveryRelease.OpsAccess releaseOps(JdbcOperationalStaffAdmission issuer,OperationalStaffAdmission.Context c){return new StationDeliveryRelease.OpsAccess(){
        public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){issuer.requireCurrent(c,resource);}
    };}
    private static StationDeliveryRelease.CourierAccess releaseCourier(JdbcCourierAdmission issuer,CourierAdmission.Context c){return new StationDeliveryRelease.CourierAccess(){
        public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){issuer.requireCurrent(c,resource);}
    };}
    static ReleasedDeliveryAssignments.CourierAccess releasedCourier(JdbcCourierAdmission issuer,CourierAdmission.Context c){
        return new ReleasedDeliveryAssignments.CourierAccess(){
            public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
            public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
            public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
            public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
            public void requireCurrent(Object resource){issuer.requireCurrent(c,resource);}
        };
    }
    static JdbcCourierAdmission admission(DataSource source,IdentitySessionCommands.AccessGrant grant){
        return admission(source,grant,Clock.systemUTC());
    }
    private static JdbcCourierAdmission admission(DataSource source,IdentitySessionCommands.AccessGrant grant,Clock clock){
        return new JdbcCourierAdmission(source,token->{
            assertEquals("assignment-courier",token);
            return new CustomerAccessVerifier.Claim(grant.sessionId(),grant.accountId(),grant.authVersion(),grant.issuedAt(),grant.expiresAt());
        },(id,session)->assertEquals(grant.sessionId(),session),clock);
    }

    // Recheck the same issued session on its PostgreSQL clock. The transport verifier accepts
    // only its own token, so do not widen it to accept the assignment token too.
    static JdbcCourierAdmission onwardCourier(DataSource source, UUID courier, IdentitySessionCommands.AccessGrant grant) {
        assertTrue(courier.equals(grant.accountId()),"E_COURIER_CHANGED");
        var admission=admission(source,grant,new CurrentLegCommandPostgresCases.NextLegClock(source,java.time.ZoneOffset.UTC));
        admission.execute("assignment-courier",UUID.randomUUID(),c->{
            assertTrue(grant.sessionId().equals(c.sessionId()) && courier.equals(c.actor().accountId()),
                    "E_COURIER_SESSION_CHANGED");
            return courier(admission,c).accountId();
        });
        return admission;
    }

    /** Single entry from a freshly received Hub pair. No grant issuance or fallback to a second CREATE. */
    static NativeCodCohortProof.Receipt deliverCodFromHub(AdminOnboardingPostgresFixture fixture, DataSource source,
            UUID hub, UUID site, List<StationParcelReads.Label> pair, NativeCodCohortProof.Original original,
            UUID staff, CourierNativeHttpsHost.Credentials dispatcher, UUID courier, CourierNativeHttpsHost.Credentials mobile,
            java.time.Instant deadline, CourierNativeHttpsPreparation prepared,
            CourierNativeHttpsHost.LoadConsumer observer, NativeCodCohortProof.CollectionDevice collection) throws Exception {
        try (prepared) {
            var labels=List.copyOf(pair);
            var until=NativeCodCohortProof.deadline(deadline,original);
            requireCodInputs(fixture,source,labels,original,staff,dispatcher,courier,mobile,until,prepared,observer,collection);
            return CurrentLegCommandPostgresCases.receiveCodLeg(fixture,source,hub,site,staff,dispatcher,courier,mobile,
                    labels,(trip,key,ops,grant)->deliverCodAfterReceiving(fixture,source,site,trip,key,labels,original,
                            staff,ops,dispatcher,courier,onwardCourier(source,courier,grant),mobile,until,prepared,observer,collection));
        }
    }

    /** Isolated E from the final receiving receipt. No new grant, second Courier or command fallback. */
    static NativeCodCohortProof.Receipt deliverCodAfterReceiving(AdminOnboardingPostgresFixture fixture,
            DataSource source, UUID site, UUID trip, UUID receivingConfirmationKey,
            List<StationParcelReads.Label> pair, NativeCodCohortProof.Original original,
            UUID staff, JdbcOperationalStaffAdmission ops, CourierNativeHttpsHost.Credentials dispatcher,
            UUID courier, JdbcCourierAdmission driver, CourierNativeHttpsHost.Credentials mobile,
            java.time.Instant deadline, CourierNativeHttpsPreparation prepared,
            CourierNativeHttpsHost.LoadConsumer observer, NativeCodCohortProof.CollectionDevice collection) throws Exception {
        // The caller owns the two existing sessions. Consume one prepared device handle, even on failure.
        try (prepared) {
            var labels=List.copyOf(pair);
            var until=NativeCodCohortProof.deadline(deadline,original);
            var jar=requireCodInputs(fixture,source,labels,original,staff,dispatcher,courier,mobile,
                    until,prepared,observer,collection);
            var proof=assignCodAfterReceiving(fixture,source,site,trip,receivingConfirmationKey,labels,
                    original,staff,ops,dispatcher,courier,driver,until);
            var station=proof.station();
            var assignment=proof.assignment();
            prepared.requirePreparedJar(jar,until);
            return completeCodDelivery(fixture,source,site,courier,ops,driver,
                    new JdbcStationDeliveryRelease(source,"TEST",()->true),station,assignment,labels,
                    dispatcher.login(),dispatcher.password(),mobile.login(),mobile.password(),until,prepared,
                    observer,collection);
        }
    }

    record AssignedCod(NativeCodStation station,LinehaulOnwardFinalPostgresCases.BrowserReceipt assignment) {}
    static AssignedCod assignCodAfterReceiving(AdminOnboardingPostgresFixture fixture,DataSource source,
            UUID site,UUID trip,UUID receivingConfirmationKey,List<StationParcelReads.Label> labels,
            NativeCodCohortProof.Original original,UUID staff,JdbcOperationalStaffAdmission ops,
            CourierNativeHttpsHost.Credentials dispatcher,UUID courier,JdbcCourierAdmission driver,
            java.time.Instant until)throws Exception {
        return assignCodAfterReceiving(fixture,source,site,trip,receivingConfirmationKey,labels,
                original,staff,ops,dispatcher,courier,driver,until,null);
    }
    static AssignedCod assignCodAfterReceiving(AdminOnboardingPostgresFixture fixture,DataSource source,
            UUID site,UUID trip,UUID receivingConfirmationKey,List<StationParcelReads.Label> labels,
            NativeCodCohortProof.Original original,UUID staff,JdbcOperationalStaffAdmission ops,
            CourierNativeHttpsHost.Credentials dispatcher,UUID courier,JdbcCourierAdmission driver,
            java.time.Instant until, NativeCodStation.Batch batch)throws Exception {
        if(batch!=null)batch.requireReceipt(trip,receivingConfirmationKey);
        NativeCodCohortProof.requireUnassigned(source,labels,original,CourierCompletionWriterPostgresCases.unrelated(fixture));
        var workflow=new LinehaulReceivingWorkflow(ops,driver,new JdbcLinehaulTransport(source,true,"TEST"),
                new JdbcLinehaulReceiving(source,true,"TEST"),new JdbcStationParcelReads(source,true));
        var receiving=NativeCodStation.recoverFinal(workflow,ops,staff,site,trip,receivingConfirmationKey,labels);
        var station=new NativeCodStation(source,ops,new JdbcDestinationDeliveryFacts(source,true,"TEST"),
                staff,site,trip,receiving,labels,original,batch);
        var create=NativeCodStation.originalCreate(receiving,labels,courier);
        driver.execute("assignment-courier",UUID.randomUUID(),c->{
            assertEquals(courier,c.actor().accountId());
            return courier(driver,c).accountId();
        });
        String before=custody(fixture);
        assertTrue(java.time.Instant.now().isBefore(until));
        var assignment=LinehaulOnwardFinalPostgresCases.createCodAssignmentInBrowser(fixture,site,
                dispatcher.login(),dispatcher.password(),until,courier,station);
        assertTrue(java.time.Instant.now().isBefore(until));
        var assignments=new JdbcDeliveryAssignments(source,"TEST",()->true);
        var current=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->{
            assertEquals(staff,c.actor().accountId());
            return assignments.command(ops(ops,c),site,assignment.operationKey(),create,
                    pending->NativeCodStation.recoverAssignment(pending,assignment,site,create));
        });
        var assigned=driver.execute("assignment-courier",UUID.randomUUID(),c->{
            assertEquals(courier,c.actor().accountId());
            return assignments.courierDetail(courier(driver,c),current.id(),DeliveryAssignments.View::assignment);
        });
        assertTrue(current.equals(assigned),"E_CURRENT_COURIER_ASSIGNMENT_REQUIRED");
        assertEquals(before,custody(fixture),"E_ASSIGNMENT_MUST_NOT_MOVE_PARCELS");
        return new AssignedCod(station,assignment);
    }

    static java.nio.file.Path requireCodInputs(AdminOnboardingPostgresFixture fixture, DataSource source,
            List<StationParcelReads.Label> labels, NativeCodCohortProof.Original original,
            UUID staff, CourierNativeHttpsHost.Credentials dispatcher, UUID courier, CourierNativeHttpsHost.Credentials mobile,
            java.time.Instant until, CourierNativeHttpsPreparation prepared, CourierNativeHttpsHost.LoadConsumer observer,
            NativeCodCohortProof.CollectionDevice collection) throws Exception {
        assertTrue(java.time.Instant.now().isBefore(until),"E_ORIGINAL_DEADLINE_REQUIRED");
        assertEquals(original.shipment(),NativeCodCohortProof.shipment(labels));
        assertTrue(labels.stream().allMatch(label->PilotLabelRenderer.barcode(label.parcelId()).equals(label.barcode())),
                "E_ORIGINAL_LABELS_REQUIRED");
        var scanner=System.getProperty("test.pod.real-av-port","");
        NativeCodCohortProof.requireDevice(collection,null,Boolean.getBoolean("test.pod.full-application"),scanner);
        assertTrue(scanner.matches("[1-9][0-9]{0,4}") && Integer.parseInt(scanner)<=65535);
        assertInstanceOf(NativeCodStation.FinalObserver.class,observer);
        assertFalse(observer instanceof NativeCodCohortProof.Device
                || observer instanceof CourierNativeHttpsHost.RevocationConsumer
                || observer instanceof NativeCodStation.LoadOnly);
        assertNotEquals(staff,courier);
        for (var credentials:List.of(dispatcher,mobile))
            assertTrue(!credentials.login().isBlank() && !credentials.password().isBlank());
        assertFalse(dispatcher.login().equalsIgnoreCase(mobile.login()));
        var jar=java.nio.file.Path.of(Objects.requireNonNull(System.getProperty("test.pod.full-application-jar")));
        prepared.requirePreparedJar(jar,until);
        NativeCodCohortProof.requireUnassigned(source,labels,original,
                CourierCompletionWriterPostgresCases.unrelated(fixture));
        return jar;
    }

    /** Component Courier commands, then genuine Station Web. No device, delivery or collection proof. */
    static UUID releaseBatchPair(AdminOnboardingPostgresFixture fixture,DataSource source,UUID site,UUID courier,
            JdbcOperationalStaffAdmission ops,JdbcCourierAdmission driver,CourierNativeHttpsHost.Credentials dispatcher,
            List<StationParcelReads.Label> labels,AssignedCod proof,java.time.Instant until)throws Exception {
        var station=proof.station().afterReleaseGrant(ops);
        var ref=new StationDeliveryRelease.Reference(proof.assignment().assignmentId(),1);
        var settings=new HashMap<String,Object>();
        settings.put("shipping.pilot.environment","TEST");
        settings.put("customer.rollout","SANDBOX");
        station.configure(settings);
        var keys=new CourierNativeHttpsHost.LoadReceipts(List.of(UUID.randomUUID(),UUID.randomUUID()),UUID.randomUUID());
        BusinessCodBrowserConfiguration.withRelease(source,settings,flow->{
            for(int index=0;index<=2;index++) {
                assertTrue(java.time.Instant.now().isBefore(station.bound(until)));
                var key=index==2?keys.confirmation():keys.scans().get(index);
                var command=index==2?new StationDeliveryRelease.Command(ref,StationDeliveryRelease.Operation.CONFIRM,null,true)
                        :StationReleaseWorkflowPostgresCases.scan(ref,labels.get(index));
                var result=driver.execute("assignment-courier",UUID.randomUUID(),
                        c->flow.courier(releaseCourier(driver,c),key,command));
                assertEquals(key,result.receipt().operationId());
                assertFalse(result.receipt().replayed());
                assertEquals(index==2,result.workspace().courierConfirmed());
                assertNull(result.workspace().completed());
            }
        });
        var port=new JdbcStationDeliveryRelease(source,"TEST",()->true);
        var id=ref.assignmentId();
        var receipt=LinehaulOnwardFinalPostgresCases.confirmCodReleaseInBrowser(fixture,site,
                dispatcher.login(),dispatcher.password(),until,courier,station,proof.assignment(),keys,
                (key,command)->driver.execute("assignment-courier",UUID.randomUUID(),
                        c->port.courierRecover(releaseCourier(driver,c),key,command,StationDeliveryRelease.View::workspace)),
                fn->ops.execute("scoped-issued-ops",UUID.randomUUID(),c->port.opsDetail(releaseOps(ops,c),site,id,fn)),
                fn->driver.execute("assignment-courier",UUID.randomUUID(),c->port.courierDetail(releaseCourier(driver,c),id,fn)),
                (key,command)->ops.execute("scoped-issued-ops",UUID.randomUUID(),
                        c->port.opsRecover(releaseOps(ops,c),site,key,command,StationDeliveryRelease.View::workspace)));
        assertTrue(java.time.Instant.now().isBefore(station.bound(until)));
        return Objects.requireNonNull(receipt.movementId());
    }

    private static NativeCodCohortProof.Receipt completeCodDelivery(AdminOnboardingPostgresFixture fixture, DataSource source, UUID site,
            UUID courier, JdbcOperationalStaffAdmission ops, JdbcCourierAdmission driver, JdbcStationDeliveryRelease port,
            NativeCodStation station, LinehaulOnwardFinalPostgresCases.BrowserReceipt assignment,
            List<StationParcelReads.Label> labels, String opsLogin, String opsPassword,
            String courierLogin, String courierPassword, java.time.Instant deadline,
            CourierNativeHttpsPreparation preparation, CourierNativeHttpsHost.LoadConsumer observer,
            NativeCodCohortProof.CollectionDevice collection) throws Exception {
        assertNotNull(assignment.operationKey());
        assertNull(assignment.movementId());
        var id=assignment.assignmentId();
        var ref=new StationDeliveryRelease.Reference(id,1);
        var load=new NativeCodStation.LoadOnly(station,courier,ref,observer,collection);
        StationReleaseWorkflowPostgresCases.Read opsRead=fn->ops.execute("scoped-issued-ops",UUID.randomUUID(),
                c->port.opsDetail(releaseOps(ops,c),site,id,fn));
        StationReleaseWorkflowPostgresCases.Read driverRead=fn->driver.execute("assignment-courier",UUID.randomUUID(),
                c->port.courierDetail(releaseCourier(driver,c),id,fn));
        StationReleaseWorkflowPostgresCases.Recover driverRecover=(key,command)->driver.execute(
                "assignment-courier",UUID.randomUUID(),
                c->port.courierRecover(releaseCourier(driver,c),key,command,StationDeliveryRelease.View::workspace));
        StationReleaseWorkflowPostgresCases.Recover opsRecover=(key,command)->ops.execute(
                "scoped-issued-ops",UUID.randomUUID(),
                c->port.opsRecover(releaseOps(ops,c),site,key,command,StationDeliveryRelease.View::workspace));

        var before=driverRead.run(StationDeliveryRelease.View::workspace);
        load.checkBeforeDevice(before,opsRead.run(StationDeliveryRelease.View::workspace));
        assertEquals(site,before.load().siteId());
        var until=station.bound(deadline);
        var result=new java.util.concurrent.atomic.AtomicReference<UUID>();
        var collected=CourierCompletionCustomerNativeHttpsRuntime.withHost(fixture,source,driver,port,ref,List.copyOf(labels),
                courierLogin,courierPassword,until,preparation,load,receipts->{
                    preparation.requireCurrent();
                    var receipt=LinehaulOnwardFinalPostgresCases.confirmCodReleaseInBrowser(fixture,site,opsLogin,
                            opsPassword,until,courier,station,assignment,receipts,driverRecover,opsRead,driverRead,opsRecover);
                    var committed=driverRead.run(StationDeliveryRelease.View::workspace);
                    assertEquals(before.load(),committed.load());
                    load.released(committed,receipt.codCompletion());
                    assertTrue(result.compareAndSet(null,receipt.movementId()));
                });
        load.requireReleased();
        Objects.requireNonNull(result.get());
        return Objects.requireNonNull(collected);
    }

    private static String custody(AdminOnboardingPostgresFixture fixture)throws Exception{
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+fixture.database().owner());
            try(var r=s.executeQuery("SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY parcel_id)::text) FROM dispatch.pilot_custody t")){
                assertTrue(r.next());return r.getString(1);
            }
        }
    }
    @FunctionalInterface
    interface AfterRelease {
        void verify() throws Exception;
    }

    static void verifyOnwardRelease(AdminOnboardingPostgresFixture fixture, DataSource source, String password,
            UUID staff, String staffName, UUID driver, String driverName, UUID site,
            CurrentLegCommandPostgresCases.Scope scope, List<StationParcelReads.Label> labels,
            ReleasedCompletionCohortConsumer.DeadlineAware completion, AfterRelease afterRelease,
            AfterRelease checkPool) throws Exception {
        AfterRelease flow = () -> verify(fixture,source,password,staff,staffName,driver,driverName,site,scope,labels,
            completion == null ? 2 : 3, completion, afterRelease);
        if (completion == null || completion instanceof ReleasedCompletionCohortConsumer.RevocationLoad) {
            // Post-delivery pool checks require a successful delivery. The negative run
            // instead compares all release facts and terminal revisions after host teardown.
            flow.verify();
            return;
        }
        verifyCompletionAndPool(flow, () -> {
            // A later Customer/Notice failure must not prevent the independent Ops read.
            // Never infer delivery from a Release, empty pool or a partial attempt.
            if (!java.time.Instant.now().isBefore(scope.until()) ||
                    org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive() ||
                    labels.size() != 2 || labels.getFirst().parcelId().equals(labels.getLast().parcelId())) return false;
            var jdbc = new JdbcTemplate(source);
            for (var label : labels) {
                if (!Integer.valueOf(1).equals(jdbc.queryForObject("""
                        SELECT count(*) FROM orders.terminal_delivery_revision
                        WHERE shipment_id=? AND parcel_id=? AND revision=2 AND observation='DELIVERED'
                          AND attempt_id IS NOT NULL AND event_id IS NOT NULL
                        """, Integer.class, label.shipmentId(), label.parcelId()))) return false;
            }
            return true;
        }, checkPool);
    }

    static void verifyCompletionAndPool(AfterRelease flow, java.util.function.BooleanSupplier canInspect,
            AfterRelease checkPool) throws Exception {
        try {
            flow.verify();
        } catch (Exception | AssertionError original) {
            try {
                if (canInspect.getAsBoolean()) {
                    checkPool.verify();
                }
            } catch (Exception | AssertionError diagnostic) {
                if (diagnostic != original) original.addSuppressed(diagnostic);
            }
            throw original;
        }
        checkPool.verify();
    }
    static void verify(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
            UUID driver,String driverName,UUID site,CurrentLegCommandPostgresCases.Scope scope,List<StationParcelReads.Label> labels)throws Exception{
        verify(fixture,source,password,staff,staffName,driver,driverName,site,scope,labels,false);
    }
    static void verify(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
            UUID driver,String driverName,UUID site,CurrentLegCommandPostgresCases.Scope scope,List<StationParcelReads.Label> labels,boolean release)throws Exception{
        verify(fixture,source,password,staff,staffName,driver,driverName,site,scope,labels,release?1:0);
    }
    static void verify(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
            UUID driver,String driverName,UUID site,CurrentLegCommandPostgresCases.Scope scope,List<StationParcelReads.Label> labels,int releaseVariant)throws Exception{
        verify(fixture,source,password,staff,staffName,driver,driverName,site,scope,labels,releaseVariant,ReleasedCompletionCohortConsumer.DEFAULT);
    }
    static void verify(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
            UUID driver,String driverName,UUID site,CurrentLegCommandPostgresCases.Scope scope,List<StationParcelReads.Label> labels,int releaseVariant,ReleasedCompletionCohortConsumer completionConsumer)throws Exception{
        verify(fixture,source,password,staff,staffName,driver,driverName,site,scope,labels,releaseVariant,completionConsumer,null);
    }
    private static void verify(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
            UUID driver,String driverName,UUID site,CurrentLegCommandPostgresCases.Scope scope,List<StationParcelReads.Label> labels,int releaseVariant,ReleasedCompletionCohortConsumer completionConsumer,AfterRelease afterRelease)throws Exception{
        boolean release=releaseVariant!=0;
        UUID other;String otherName;
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+fixture.database().owner());
            try(var q=c.prepareStatement("SELECT account_id,exact_email FROM identity.local_staff_principal WHERE purpose='COURIER' AND environment='TEST' AND state='ACTIVE' AND account_id<>? ORDER BY account_id")){
                q.setObject(1,driver);try(var r=q.executeQuery()){assertTrue(r.next());other=r.getObject(1,UUID.class);otherName=r.getString(2);}
            }
        }
        // Validate the installed schema without reapplying historical component fragments.
        CourierCompletionStoragePostgresCases.requireReviewedHistory(fixture.database());
        for(String permission:List.of("DELIVERY_ELIGIBILITY_READ","DELIVERY_ASSIGNMENT_READ","DELIVERY_ASSIGNMENT_WRITE","DELIVERY_RELEASE"))
            LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),staff,site,permission,scope.until(),scope.administration(),scope.workforce(),scope.assignments());
        for(UUID account:List.of(driver,other)){
            if(account.equals(other))LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),account,site,"SITE_READ",scope.until(),scope.administration(),scope.workforce(),scope.assignments());
            LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),account,site,"DELIVERY_ASSIGNMENT_READ",scope.until(),scope.administration(),scope.workforce(),scope.assignments());
            LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),account,site,"DELIVERY_LOAD_CONFIRM",scope.until(),scope.administration(),scope.workforce(),scope.assignments());
        }
        var policy=new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1");
        var physical=new JdbcDestinationDeliveryFacts(source,true,"TEST");var parcels=new JdbcStationParcelReads(source,true);
        var terminal=new JdbcTerminalDeliveryFacts(source,"TEST",()->true);
        var assignments=new JdbcDeliveryAssignments(source,"TEST",()->true);
        var commands=new DeliveryAssignmentCommands(assignments,physical,
            new JdbcStationParcelRoutingReads(source,parcels,new JdbcHistoricalTariffServices(source,true),true),
            new JdbcDeliveryRestrictionReads(source,true,()->Optional.of(policy)),policy,terminal);
        var loads=new DeliveryAssignmentLoadReads(assignments,parcels);
        var facts=new JdbcCurrentDeliveryFacts(source,physical,terminal,"TEST",()->true);
        var opsSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        var courierSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        var jdbc=new JdbcTemplate(source);String before=custody(fixture);
        var deliveryConfirmGrant=releaseVariant>=2?LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),driver,site,"DELIVERY_CONFIRM",scope.until(),scope.administration(),scope.workforce(),scope.assignments()):null;
        var browser = afterRelease != null && Boolean.getBoolean("test.onward.assignment-web-main")
            ? LinehaulOnwardFinalPostgresCases.createAssignmentInBrowser(fixture, site, staffName, password, scope.until(), driver, labels)
            : null;
        try(var login=opsSessions.loginIdentity(new IdentitySessionCommands.Login(staffName,password,UUID.randomUUID()));
            var firstLogin=courierSessions.loginIdentity(new IdentitySessionCommands.Login(driverName,password,UUID.randomUUID()));
            var otherLogin=courierSessions.loginIdentity(new IdentitySessionCommands.Login(otherName,password,UUID.randomUUID()))){
            var issuer=StationSortingCommandPostgresCases.admission(source,login.access());
            var first=admission(source,firstLogin.access());var second=admission(source,otherLogin.access());
            var candidateReader=new JdbcDeliveryAssignmentCandidates(source,"TEST",()->true);
            var escapedOps=new java.util.concurrent.atomic.AtomicReference<DeliveryAssignments.OpsAccess>();
            var candidates=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->{
                var access=ops(issuer,c);escapedOps.set(access);return candidateReader.list(access,site,null,1);
            });
            assertEquals(1,candidates.items().size());assertNotNull(candidates.nextAfter());
            assertThrows(RuntimeException.class,()->escapedOps.get().requireCurrent(new Object()));
            var remainder=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->candidateReader.list(ops(issuer,c),site,candidates.nextAfter(),1));
            assertEquals(1,remainder.items().size());assertNull(remainder.nextAfter());
            assertEquals(Set.of(driver,other),Set.of(candidates.items().getFirst().accountId(),remainder.items().getFirst().accountId()));
            assertFalse(candidates.items().getFirst().displayName().isBlank());
            assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.queryForObject(
                "SELECT dispatch.delivery_assignment_candidates(?,?,?,'TEST',?,NULL,1)::text",String.class,staff,UUID.randomUUID(),login.access().authVersion(),site));
            assertEquals(DeliveryAssignments.Code.AUTHORITY_REQUIRED,assertThrows(DeliveryAssignments.Failure.class,
                ()->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->candidateReader.list(ops(issuer,c),UUID.randomUUID(),null,25))).code());
            var items=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->physical.list(ops(issuer,c),site,null,null,50,v->v.page().items().stream()
                .map(i->new DeliveryAssignments.Item(new StationParcelReads.Binding(i.parcelId(),i.shipmentId()),i.custodyVersion())).toList()));
            assertEquals(2,items.size());UUID key=browser == null ? UUID.randomUUID() : browser.operationKey();var create=new DeliveryAssignments.Create(driver,items);
            var created=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,key,create));
            assertEquals(browser != null, created.receipt().replayed());
            assertEquals(1,created.assignment().version());assertEquals(DeliveryAssignments.State.ASSIGNED,created.assignment().state());
            if (browser == null) {
                var replay=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,key,create));
                assertTrue(replay.receipt().replayed());assertEquals(created.assignment(),replay.assignment());
            } else {
                assertEquals(browser.assignmentId(), created.assignment().id());
                assertEquals(before, custody(fixture), "Dispatcher assignment must leave physical custody unchanged");
            }
            assertEquals(DeliveryAssignments.Code.IDEMPOTENCY_CONFLICT,assertThrows(DeliveryAssignments.Failure.class,
                ()->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,key,new DeliveryAssignments.Create(other,items)))).code());
            UUID id=created.assignment().id();
            var kernel=tools.jackson.databind.json.JsonMapper.builder().build();
            String sourcePage=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->{
                issuer.requireCurrent(c);
                return jdbc.queryForObject("SELECT dispatch.delivery_release_ops_read(?,?,?,'TEST',?,'DETAIL',?::jsonb)::text",String.class,
                    c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),site,"{\"assignmentId\":\""+id+"\"}");
            });
            var snapshot=kernel.readTree(sourcePage);
            assertEquals(id.toString(),snapshot.get("load").get("reference").get("assignmentId").asString());
            assertEquals(1,snapshot.get("load").get("reference").get("assignmentVersion").asInt());
            assertEquals(driver.toString(),snapshot.get("load").get("courierId").asString());
            assertEquals(2,snapshot.get("load").get("items").size());assertEquals(2,snapshot.get("physical").size());
            assertNull(snapshot.get("authority"));
            assertTrue(snapshot.get("authorityFingerprint").asString().matches("[0-9a-f]{64}"));
            String courierPage=first.execute("assignment-courier",UUID.randomUUID(),c->{
                first.requireCurrent(c);
                return jdbc.queryForObject("SELECT dispatch.delivery_release_courier_read(?,?,?,'TEST','DETAIL',?::jsonb)::text",String.class,
                    c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),"{\"assignmentId\":\""+id+"\"}");
            });
            assertEquals(snapshot.get("load"),kernel.readTree(courierPage).get("load"));
            assertNull(kernel.readTree(courierPage).get("authority"));
            assertThrows(org.springframework.dao.DataAccessException.class,()->second.execute("assignment-courier",UUID.randomUUID(),c->jdbc.queryForObject(
                "SELECT dispatch.delivery_release_courier_read(?,?,?,'TEST','DETAIL',?::jsonb)::text",String.class,
                c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),"{\"assignmentId\":\""+id+"\"}")));
            assertThrows(org.springframework.dao.DataAccessException.class,()->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->jdbc.queryForObject(
                "SELECT dispatch.delivery_release_courier_read(?,?,?,'TEST','DETAIL',?::jsonb)::text",String.class,
                c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),"{\"assignmentId\":\""+id+"\"}")));
            assertThrows(org.springframework.dao.DataAccessException.class,()->first.execute("assignment-courier",UUID.randomUUID(),c->jdbc.queryForObject(
                "SELECT dispatch.delivery_release_courier_read(?,?,?,'TEST','DETAIL',?::jsonb)::text",String.class,
                c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),"{\"assignmentId\":\""+id+"\",\"siteId\":\""+site+"\"}")));
            for(var page:snapshot.get("physical")) {
                assertEquals(1,page.get("total").asInt());assertTrue(page.get("nextAfter").isNull());
                assertEquals(site.toString(),page.get("site").get("id").asString());
                assertEquals(5,page.get("items").get(0).get("custodyVersion").asInt());
                assertEquals(0,page.get("items").get(0).get("discrepancies").size());
            }
            assertFalse(jdbc.queryForObject("SELECT has_function_privilege(current_user,'dispatch.station_release_admit(uuid,uuid,bigint,text,uuid,text)','EXECUTE') OR has_function_privilege(current_user,'dispatch.station_release_pending_snapshot(uuid,uuid,bigint,text,uuid,text,uuid)','EXECUTE')",Boolean.class));
            assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.queryForObject("SELECT dispatch.delivery_release_ops_read(?,?,?,'TEST',?,'DETAIL',?::jsonb)::text",String.class,
                driver,firstLogin.access().sessionId(),firstLogin.access().authVersion(),site,"{\"assignmentId\":\""+id+"\"}"));
            assertThrows(org.springframework.dao.DataAccessException.class,()->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->jdbc.queryForObject(
                "SELECT dispatch.delivery_release_ops_read(?,?,?,'TEST',?,'DETAIL',?::jsonb)::text",String.class,c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),site,
                "{\"assignmentId\":\""+id+"\",\"actorId\":\""+driver+"\"}")));

            if(releaseVariant>=2) {
                var enabled=new java.util.concurrent.atomic.AtomicBoolean(true);var terminalEnabled=new java.util.concurrent.atomic.AtomicBoolean(true);
                var releasePort=new JdbcStationDeliveryRelease(source,"TEST",enabled::get);
                var failures=completionConsumer instanceof ReleaseFailureSourcePostgresCases cases
                    ? Optional.of(cases.install(fixture,source)) : Optional.<FailedDeliveryCommands>empty();
                var releaseFlow=new StationDeliveryReleaseCommands(releasePort,assignments,parcels,
                    new JdbcStationParcelRoutingReads(source,parcels,new JdbcHistoricalTariffServices(source,true),true),
                    new JdbcDeliveryRestrictionReads(source,true,()->Optional.of(policy)),policy,new JdbcTerminalDeliveryFacts(source,"TEST",terminalEnabled::get),null,failures);
                StationReleaseWorkflowPostgresCases.Call opsCall=(operationKey,command,afterWrite)->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->{
                    var result=releaseFlow.ops(releaseOps(issuer,c),site,operationKey,command);if(afterWrite!=null)afterWrite.run();return result;
                });
                StationReleaseWorkflowPostgresCases.Call courierCall=(operationKey,command,afterWrite)->first.execute("assignment-courier",UUID.randomUUID(),c->{
                    var result=releaseFlow.courier(releaseCourier(first,c),operationKey,command);if(afterWrite!=null)afterWrite.run();return result;
                });
                StationReleaseWorkflowPostgresCases.Read opsRead=projection->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->releasePort.opsDetail(releaseOps(issuer,c),site,id,projection));
                StationReleaseWorkflowPostgresCases.Read courierRead=projection->first.execute("assignment-courier",UUID.randomUUID(),c->releasePort.courierDetail(releaseCourier(first,c),id,projection));
                var confirmGrant=Objects.requireNonNull(deliveryConfirmGrant);
                var releaseReference=new StationDeliveryRelease.Reference(id,created.assignment().version());
                var selectedBinding=items.getFirst().binding();
                ReleasedDeliveryProofPostgresCases.Read released=projection->{
                    // IAM correctly revokes old sessions whenever finite scope changes.
                    // Reauthenticate genuinely; never reuse a now-revoked old token.
                    try(var freshLogin=courierSessions.loginIdentity(new IdentitySessionCommands.Login(driverName,password,UUID.randomUUID()))){
                        var current=admission(source,freshLogin.access());
                        return current.execute("assignment-courier",UUID.randomUUID(),c->releasePort.withCurrent(releasedCourier(current,c),releaseReference,selectedBinding,projection));
                    }
                };
                assertEquals(StationDeliveryRelease.Code.STATE_CONFLICT,assertThrows(StationDeliveryRelease.Failure.class,()->released.run(ReleasedDeliveryAssignments.View::snapshot)).code(),"Assignment and one-sided confirmation never prove release");
                StationReleaseWorkflowPostgresCases.StationBrowser station = null;
                if (afterRelease != null && Boolean.getBoolean("test.onward.release-write-web-main")) {
                    assertNotNull(browser, "Station Browser uses the original Dispatcher Browser assignment");
                    station = reference -> LinehaulOnwardFinalPostgresCases.confirmReleaseInBrowser(
                        fixture,site,staffName,password,scope.until(),driver,labels,reference);
                }
                java.util.function.Function<UUID, WorkforceSiteAssignments.Grant> revokeGrant = grant -> scope.administration().execute(scope.request(),driver,c->{
                    var plan=scope.workforce().prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(driver,1,"REVOKE_SITE",null,grant,null,null,null,"Owned released proof exact action test"));
                    return scope.assignments().revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),1);
                });
                if (releaseVariant == 3 && completionConsumer instanceof ReleasedCompletionCohortConsumer.NativeLoad nativeLoad) {
                    var stationAction = station;
                    assertNotNull(browser, "Native load must consume the original Dispatcher Browser assignment");
                    assertEquals(browser.assignmentId(), releaseReference.assignmentId());
                    String custodyBeforeDevice = custody(fixture);
                    ReleasedCompletionCohortConsumer.ReleaseStep load = receipts -> {
                        assertEquals(custodyBeforeDevice, custody(fixture), "Native load confirmation cannot move custody");
                        StationReleaseWorkflowPostgresCases.completeDeviceLoad(fixture, labels, releaseReference, receipts,
                            (operationKey, command) -> first.execute("assignment-courier", UUID.randomUUID(),
                                c -> releasePort.courierRecover(releaseCourier(first,c),operationKey,command,StationDeliveryRelease.View::workspace)),
                            opsCall, opsRead, courierRead, stationAction);
                        afterRelease.verify();
                    };
                    if (nativeLoad instanceof ReleasedCompletionCohortConsumer.RevocationLoad) {
                        assertTrue(Boolean.getBoolean("test.onward.revoke-delivery-confirm"));
                        assertEquals(driver, confirmGrant.accountId());
                        assertEquals(site, confirmGrant.siteId());
                        assertEquals("DELIVERY_CONFIRM", confirmGrant.permission());
                        var negative = new NativeDeliveryRevocation(load, fixture, jdbc, labels, () -> {
                            assertTrue(java.time.Instant.now().isBefore(scope.until()));
                            var result = revokeGrant.apply(confirmGrant.id());
                            assertEquals(confirmGrant.id(), result.id());
                            assertEquals(driver, result.accountId());
                            assertEquals(site, result.siteId());
                            assertEquals("DELIVERY_CONFIRM", result.permission());
                            assertEquals("REVOKED", result.state());
                            assertEquals(2, result.version());
                        });
                        nativeLoad.acceptWithLoad(fixture, source, first, releasePort, releaseReference,
                            List.copyOf(labels), driverName, password, scope.until(), negative);
                        negative.verifyAfterClose();
                        System.out.println("CUR04_CONFIRM_REVOKED_UNCHANGED_DATABASE_NOT_DELIVERED");
                        return;
                    }
                    nativeLoad.acceptWithLoad(fixture, source, first, releasePort, releaseReference,
                        List.copyOf(labels), driverName, password, scope.until(), load);
                    assertDeliveryFacts(jdbc, labels);
                    return;
                }
                if (station != null) {
                    StationReleaseWorkflowPostgresCases.verifyStationBrowser(fixture,labels,opsCall,courierCall,opsRead,courierRead,station);
                } else {
                    Runnable verifySources=completionConsumer instanceof ReleaseFailureSourcePostgresCases cases
                        ? ()->cases.accept(fixture,source,first,releasePort,releaseReference,List.copyOf(labels),driverName,password) : null;
                    StationReleaseWorkflowPostgresCases.verify(fixture,labels,enabled,terminalEnabled,opsCall,courierCall,opsRead,courierRead,verifySources);
                }
                if(completionConsumer instanceof ReleaseFailureSourcePostgresCases cases) {
                    cases.verifyRequestLookup(source,first,releasePort,releaseReference,labels.getFirst());
                    cases.verifyReattemptCompletion(source,first,releasePort,issuer,assignments,site,releaseReference,labels.get(1));
                }
                // A read of the completed workspace still needs the Courier's current load-confirm scope.
                if (afterRelease != null) afterRelease.verify();
                if(releaseVariant==3) {
                    assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive(),"Close native/released command transactions before consumer I/O");
                    Objects.requireNonNull(completionConsumer).accept(fixture,source,first,releasePort,releaseReference,List.copyOf(labels),driverName,password,scope.until());
                    if (completionConsumer instanceof ReleasedCompletionCohortConsumer.Handback)
                        assertHandbackFacts(fixture, jdbc, labels, releaseReference, driver, site);
                    else
                        assertDeliveryFacts(jdbc, labels);
                    return;
                }
                ReleasedDeliveryProofPostgresCases.Read foreign=projection->second.execute("assignment-courier",UUID.randomUUID(),c->releasePort.withCurrent(releasedCourier(second,c),releaseReference,selectedBinding,projection));
                UUID loadGrant=jdbc.queryForObject("SELECT id FROM dispatch.operational_site_assignment WHERE account_id=? AND site_id=? AND permission='DELIVERY_LOAD_CONFIRM' AND state='ACTIVE'",UUID.class,driver,site);
                ReleasedDeliveryProofPostgresCases.verify(fixture,source,releaseReference,selectedBinding,released,foreign,()->revokeGrant.apply(loadGrant),()->revokeGrant.apply(confirmGrant.id()),()->{
                    var ends=java.time.Instant.now().plusSeconds(8).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                    LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),driver,site,"DELIVERY_CONFIRM",ends,scope.administration(),scope.workforce(),scope.assignments());return ends;
                });
                assertEquals(StationDeliveryRelease.Code.AUTHORITY_REQUIRED, assertThrows(StationDeliveryRelease.Failure.class,
                    () -> opsRead.run(StationDeliveryRelease.View::workspace)).code());
                if(completionConsumer instanceof ReturnCompletionPostgresCases returns)
                    returns.completeStationHandbacks(fixture,scope,staff,staffName,driver,driverName,password,site,labels);
                return;
            }
            if(release) {
                StationReleaseNativePostgresCases.Call opsCall=(operationKey,operation,input,afterWrite)->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->{
                    issuer.requireCurrent(c);
                    String result=jdbc.queryForObject("SELECT dispatch.delivery_release_ops_command(?,?,?,?,'TEST',?,?,?,?::jsonb)::text",String.class,
                        c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),c.requestId(),site,operationKey,operation,input);
                    if(afterWrite!=null)afterWrite.run();return result;
                });
                StationReleaseNativePostgresCases.Call courierCall=(operationKey,operation,input,afterWrite)->first.execute("assignment-courier",UUID.randomUUID(),c->{
                    first.requireCurrent(c);
                    String result=jdbc.queryForObject("SELECT dispatch.delivery_release_courier_command(?,?,?,?,'TEST',?,?,?::jsonb)::text",String.class,
                        c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),c.requestId(),operationKey,operation,input);
                    if(afterWrite!=null)afterWrite.run();return result;
                });
                StationReleaseNativePostgresCases.Call foreignCall=(operationKey,operation,input,afterWrite)->second.execute("assignment-courier",UUID.randomUUID(),c->{
                    second.requireCurrent(c);
                    String result=jdbc.queryForObject("SELECT dispatch.delivery_release_courier_command(?,?,?,?,'TEST',?,?,?::jsonb)::text",String.class,
                        c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),c.requestId(),operationKey,operation,input);
                    if(afterWrite!=null)afterWrite.run();return result;
                });
                StationReleaseNativePostgresCases.verify(fixture,jdbc,id,driver,labels,opsCall,courierCall,foreignCall);
                String opsCompleted=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->jdbc.queryForObject(
                    "SELECT dispatch.delivery_release_ops_read(?,?,?,'TEST',?,'DETAIL',?::jsonb)::text",String.class,
                    c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),site,"{\"assignmentId\":\""+id+"\"}"));
                String courierCompleted=first.execute("assignment-courier",UUID.randomUUID(),c->jdbc.queryForObject(
                    "SELECT dispatch.delivery_release_courier_read(?,?,?,'TEST','DETAIL',?::jsonb)::text",String.class,
                    c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),"{\"assignmentId\":\""+id+"\"}"));
                var opsSnapshot=kernel.readTree(opsCompleted);var courierSnapshot=kernel.readTree(courierCompleted);
                assertEquals(opsSnapshot.get("load"),courierSnapshot.get("load"));
                assertEquals(opsSnapshot.get("workspace").get("completed"),courierSnapshot.get("workspace").get("completed"));
                for(var completed:List.of(opsSnapshot,courierSnapshot)) {
                    assertEquals(2,completed.get("load").get("items").size());
                    assertEquals(0,completed.get("physical").size());assertNull(completed.get("authority"));
                    assertTrue(completed.get("authorityFingerprint").asString().matches("[0-9a-f]{64}"));
                    assertTrue(completed.get("workspace").get("opsConfirmed").asBoolean());
                    assertFalse(completed.get("workspace").get("canConfirm").asBoolean());
                }
                return;
            }
            var own=first.execute("assignment-courier",UUID.randomUUID(),c->loads.courier(courier(first,c),id));
            assertEquals(created.assignment(),own.assignment());assertEquals(new HashSet<>(labels),new HashSet<>(own.labels()));
            // CUR-01: the task list must filter the current version, even for two Couriers at one Site.
            var emptyPage = new DeliveryAssignments.Page(List.of(), null);
            var firstPage = first.execute("assignment-courier", UUID.randomUUID(),
                    c -> assignments.courierList(courier(first, c), null, 25));
            assertOnlyTask(firstPage, id, site, driver, 1);
            assertEquals(emptyPage, second.execute("assignment-courier", UUID.randomUUID(),
                    c -> assignments.courierList(courier(second, c), null, 25)));
            assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND,assertThrows(DeliveryAssignments.Failure.class,
                ()->second.execute("assignment-courier",UUID.randomUUID(),c->loads.courier(courier(second,c),id))).code());
            var bindings=items.stream().map(DeliveryAssignments.Item::binding).toList();
            var active=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->facts.read(ops(issuer,c),site,bindings,CurrentDeliveryFacts.View::result));
            for(var fact:assertInstanceOf(CurrentDeliveryFacts.Available.class,active).snapshot().items())
                assertEquals(new CurrentDeliveryFacts.ActiveAssignment(id,driver,site,1),assertInstanceOf(CurrentDeliveryFacts.Present.class,fact.assignment()).value());
            long revisions=jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment_revision",Long.class);
            assertThrows(IllegalStateException.class,()->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->{
                commands.execute(ops(issuer,c),site,UUID.randomUUID(),new DeliveryAssignments.Reassign(id,1,other));
                throw new IllegalStateException("OWNED_AFTER_WRITE_ROLLBACK");
            }));
            assertEquals(revisions,jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment_revision",Long.class));
            assertEquals(1,first.execute("assignment-courier",UUID.randomUUID(),c->loads.courier(courier(first,c),id)).assignment().version());
            Runnable reassign = () -> {
                var reassigned = issuer.execute("scoped-issued-ops", UUID.randomUUID(), c -> commands.execute(
                    ops(issuer,c), site, UUID.randomUUID(), new DeliveryAssignments.Reassign(id,1,other)));
                assertEquals(2, reassigned.assignment().version());
                assertEquals(other, reassigned.assignment().courierId());
            };
            if (Boolean.getBoolean("test.onward.reassignment-web-main")) {
                LinehaulOnwardFinalPostgresCases.verifyReassignment(fixture, site, staffName, password, scope.until(),
                    id, driver, other, labels, reassign);
                assertEquals(before, custody(fixture));
                assertEquals("1", StationReleaseNativePostgresCases.scalar(fixture,
                    "SELECT count(*) FROM dispatch.delivery_release_scan WHERE assignment_id='" + id + "'"));
                assertEquals("1", StationReleaseNativePostgresCases.scalar(fixture,
                    "SELECT count(*) FROM dispatch.delivery_release_scan WHERE assignment_id='" + id
                    + "' AND assignment_version=1 AND side='OPS' AND actor_id='" + staff
                    + "' AND parcel_id='" + labels.getFirst().parcelId() + "'"));
            } else {
                reassign.run();
            }
            assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND,assertThrows(DeliveryAssignments.Failure.class,
                ()->first.execute("assignment-courier",UUID.randomUUID(),c->loads.courier(courier(first,c),id))).code());
            assertEquals(other,second.execute("assignment-courier",UUID.randomUUID(),c->loads.courier(courier(second,c),id)).assignment().courierId());
            assertEquals(emptyPage, first.execute("assignment-courier", UUID.randomUUID(),
                    c -> assignments.courierList(courier(first, c), null, 25)));
            var secondPage = second.execute("assignment-courier", UUID.randomUUID(),
                    c -> assignments.courierList(courier(second, c), null, 25));
            assertOnlyTask(secondPage, id, site, other, 2);
            assertEquals(DeliveryAssignments.Code.PRECONDITION_STALE,assertThrows(DeliveryAssignments.Failure.class,
                ()->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,UUID.randomUUID(),new DeliveryAssignments.Reassign(id,1,driver)))).code());
            var revoked=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,UUID.randomUUID(),new DeliveryAssignments.Revoke(id,2)));
            assertEquals(DeliveryAssignments.State.REVOKED,revoked.assignment().state());assertEquals(3,revoked.assignment().version());
            for (var viewer : List.of(first, second)) {
                assertEquals(emptyPage, viewer.execute("assignment-courier", UUID.randomUUID(),
                        c -> assignments.courierList(courier(viewer, c), null, 25)));
            }
            assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND,assertThrows(DeliveryAssignments.Failure.class,
                ()->second.execute("assignment-courier",UUID.randomUUID(),c->loads.courier(courier(second,c),id))).code());
            var absent=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->facts.read(ops(issuer,c),site,bindings,CurrentDeliveryFacts.View::result));
            for(var fact:assertInstanceOf(CurrentDeliveryFacts.Available.class,absent).snapshot().items())assertInstanceOf(CurrentDeliveryFacts.None.class,fact.assignment());
            var winner = raceDispatchers(fixture, source, scope, opsSessions, password, site, staff,
                    issuer, commands, physical, items, driver, other);
            var committed = issuer.execute("scoped-issued-ops", UUID.randomUUID(),
                    c -> facts.read(ops(issuer, c), site, bindings, CurrentDeliveryFacts.View::result));
            var currentItems = assertInstanceOf(CurrentDeliveryFacts.Available.class, committed).snapshot().items();
            assertEquals(items.size(), currentItems.size());
            for (var item : currentItems) {
                assertEquals(new CurrentDeliveryFacts.ActiveAssignment(winner.id(), winner.courierId(), site, winner.version()),
                        assertInstanceOf(CurrentDeliveryFacts.Present.class, item.assignment()).value());
            }
            assertEquals(before, custody(fixture));
            // Free the exact set through the owner before the original same-issuer race.
            issuer.execute("scoped-issued-ops", UUID.randomUUID(), c -> commands.execute(ops(issuer, c), site,
                    UUID.randomUUID(), new DeliveryAssignments.Revoke(winner.id(), winner.version())));
            // Independent original native transactions contend for the same exact
            // Parcel set. Only one new assignment may become current.
            try(var executor=Executors.newFixedThreadPool(2)){
                var go=new CountDownLatch(1);var tasks=new ArrayList<Future<Object>>();
                for(UUID target:List.of(driver,other))tasks.add(executor.submit(()->{
                    assertTrue(go.await(5,TimeUnit.SECONDS));
                    try{return issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,UUID.randomUUID(),new DeliveryAssignments.Create(target,items)));}
                    catch(DeliveryAssignments.Failure failure){return failure.code();}
                }));
                go.countDown();var outcomes=new ArrayList<Object>();for(var task:tasks)outcomes.add(task.get(30,TimeUnit.SECONDS));
                assertEquals(1,outcomes.stream().filter(DeliveryAssignments.Result.class::isInstance).count());
                assertEquals(1,outcomes.stream().filter(DeliveryAssignments.Code.STATE_CONFLICT::equals).count());
                var assigned = outcomes.stream().filter(DeliveryAssignments.Result.class::isInstance)
                        .map(DeliveryAssignments.Result.class::cast).findFirst().orElseThrow().assignment();
                issuer.execute("scoped-issued-ops", UUID.randomUUID(), c -> commands.execute(ops(issuer, c), site,
                        UUID.randomUUID(), new DeliveryAssignments.Revoke(assigned.id(), assigned.version())));
            }
            // Genuine scope revocation invalidates the candidate, without using
            // assignment writes as discovery or modifying private Identity rows.
            UUID grant=jdbc.queryForObject("SELECT id FROM dispatch.operational_site_assignment WHERE account_id=? AND site_id=? AND permission='DELIVERY_ASSIGNMENT_READ' AND state='ACTIVE'",UUID.class,other,site);
            scope.administration().execute(scope.request(),other,c->{
                var plan=scope.workforce().prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(other,1,"REVOKE_SITE",null,grant,null,null,null,"Owned candidate filtering verification"));
                return scope.assignments().revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),1);
            });
            var remaining=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->candidateReader.list(ops(issuer,c),site,null,1));
            assertEquals(List.of(driver),remaining.items().stream().map(DeliveryAssignmentCandidates.Candidate::accountId).toList());assertNull(remaining.nextAfter());
            // DSP-01-N02: a stale selection must fail even when both parcels are free.
            var headersBefore = jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment", Long.class);
            var revisionsBefore = jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment_revision", Long.class);
            var denied = assertThrows(DeliveryAssignments.Failure.class, () ->
                    issuer.execute("scoped-issued-ops", UUID.randomUUID(), c -> commands.execute(ops(issuer, c),
                            site, UUID.randomUUID(), new DeliveryAssignments.Create(other, items))));
            assertEquals(DeliveryAssignments.Code.AUTHORITY_REQUIRED, denied.code());
            assertEquals(headersBefore, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment", Long.class));
            assertEquals(revisionsBefore, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment_revision", Long.class));
            var afterDenial = issuer.execute("scoped-issued-ops", UUID.randomUUID(),
                    c -> facts.read(ops(issuer, c), site, bindings, CurrentDeliveryFacts.View::result));
            var unassigned = assertInstanceOf(CurrentDeliveryFacts.Available.class, afterDenial).snapshot().items();
            assertEquals(items.size(), unassigned.size());
            for (var item : unassigned) assertInstanceOf(CurrentDeliveryFacts.None.class, item.assignment());
            // Same Dispatcher and versions, with a Courier still authorized at this Site.
            var control = issuer.execute("scoped-issued-ops", UUID.randomUUID(),
                    c -> commands.execute(ops(issuer, c), site, UUID.randomUUID(), create));
            assertFalse(control.receipt().replayed());
            assertEquals(driver, control.assignment().courierId());
            assertEquals(DeliveryAssignments.State.ASSIGNED, control.assignment().state());
            assertEquals(Set.copyOf(items), Set.copyOf(control.assignment().items()));
            var ends=java.time.Instant.now().plusSeconds(8);
            LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),other,site,"DELIVERY_ASSIGNMENT_READ",ends,scope.administration(),scope.workforce(),scope.assignments());
            var expired=assertThrows(DeliveryAssignments.Failure.class,()->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->{
                var page=candidateReader.list(ops(issuer,c),site,null,50);
                assertEquals(2,page.items().size());
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                    @Override public int getOrder(){return Integer.MIN_VALUE;}
                    @Override public void beforeCommit(boolean readOnly){
                        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
                        while(java.time.Instant.now().isBefore(ends.plusMillis(100))){
                            assertTrue(System.nanoTime()<deadline,"CANDIDATE_REAL_EXPIRY_DEADLINE");
                            try{Thread.sleep(20);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                        }
                    }
                });return page;
            }));assertEquals(DeliveryAssignments.Code.AUTHORITY_REQUIRED,expired.code());
        }
        assertEquals(before,custody(fixture));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.terminal_delivery_revision WHERE observation<>'NONE'",Integer.class));
    }

    record Terminal(UUID shipment, UUID parcel, long revision, String observation) {}

    static void assertHandbackHistory(List<StationParcelReads.Label> labels, List<Terminal> history) {
        assertEquals(2, labels.size());
        var first = labels.getFirst();
        var second = labels.getLast();
        assertEquals(first.shipmentId(), second.shipmentId());
        assertNotEquals(first.parcelId(), second.parcelId());
        assertEquals(2, history.size());
        assertEquals(Set.of(new Terminal(first.shipmentId(), first.parcelId(), 1, "NONE"),
                new Terminal(second.shipmentId(), second.parcelId(), 1, "NONE")), Set.copyOf(history));
    }

    private static void assertHandbackFacts(AdminOnboardingPostgresFixture fixture, JdbcTemplate jdbc,
            List<StationParcelReads.Label> labels, StationDeliveryRelease.Reference release,
            UUID courier, UUID site) throws Exception {
        UUID shipment = labels.getFirst().shipmentId();
        assertHandbackHistory(labels, jdbc.query("""
                SELECT shipment_id,parcel_id,revision,observation FROM orders.terminal_delivery_revision
                WHERE shipment_id=? OR parcel_id IN (?,?)
                """, (r,n) -> new Terminal(r.getObject(1,UUID.class),r.getObject(2,UUID.class),
                        r.getLong(3),r.getString(4)), shipment, labels.getFirst().parcelId(), labels.getLast().parcelId()));
        for (String table : List.of("orders.delivery_attempt", "orders.delivery_pod_evidence",
                "orders.delivery_pod_reservation", "finance.cod_obligation"))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE shipment_id=?",
                    Integer.class, shipment), table);
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt WHERE shipment_id=?",
                Integer.class, shipment));
        UUID refused = jdbc.queryForObject("""
                SELECT f.parcel_id FROM orders.failed_delivery_attempt f
                JOIN orders.handback_request_item i ON i.attempt_id=f.id
                WHERE f.shipment_id=? AND f.courier_id=? AND f.assignment_id=? AND f.assignment_version=?
                  AND f.reason='REFUSED' AND f.contact_outcome='RECIPIENT_REFUSED'
                """, UUID.class, shipment, courier, release.assignmentId(), release.assignmentVersion());
        UUID other = labels.getFirst().parcelId().equals(refused) ? labels.getLast().parcelId() : labels.getFirst().parcelId();
        assertTrue(labels.stream().anyMatch(label -> label.parcelId().equals(refused)));
        // The runtime role cannot read private station receipts. Use the fixture's read-only observer.
        assertEquals("1", StationReleaseNativePostgresCases.scalar(fixture, """
                SELECT count(*) FROM dispatch.station_handback_receipt r
                JOIN dispatch.station_handback_item i ON i.receipt_id=r.id
                JOIN dispatch.carrier_site s ON s.id=r.site_id
                JOIN dispatch.pilot_custody h ON h.current_movement_id=r.movement_id AND h.parcel_id=i.parcel_id
                WHERE r.shipment_id='%1$s' AND r.site_id='%2$s' AND r.courier_id='%3$s' AND i.parcel_id='%4$s'
                  AND h.current_holder_kind='SITE' AND h.current_site_code=s.code AND h.current_courier_id IS NULL
                  AND (SELECT count(*) FROM dispatch.station_handback_receipt WHERE shipment_id='%1$s')=1
                  AND (SELECT count(*) FROM dispatch.custody_movement_item x
                       JOIN dispatch.custody_movement m ON m.id=x.movement_id
                       WHERE x.shipment_id='%1$s' AND m.movement_kind='STATION_HANDBACK')=1
                """.formatted(shipment, site, courier, refused)), "Expected one station receipt and one handback movement");
        assertEquals("1", StationReleaseNativePostgresCases.scalar(fixture, """
                SELECT count(*) FROM dispatch.pilot_custody h
                JOIN dispatch.custody_movement m ON m.id=h.current_movement_id
                WHERE h.shipment_id='%s' AND h.parcel_id='%s' AND h.current_holder_kind='COURIER' AND h.current_courier_id='%s'
                  AND m.movement_kind='STATION_DELIVERY_RELEASE' AND m.delivery_assignment_id='%s'
                  AND m.delivery_assignment_version=%d
                """.formatted(shipment, other, courier, release.assignmentId(), release.assignmentVersion())),
                "The other parcel must stay on the original Courier");
    }

    private static void assertDeliveryFacts(JdbcTemplate jdbc, List<StationParcelReads.Label> labels) {
        for (var label : labels) {
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders.terminal_delivery_revision WHERE parcel_id=? AND revision=2",
                Integer.class, label.parcelId()));
        }
    }
}
