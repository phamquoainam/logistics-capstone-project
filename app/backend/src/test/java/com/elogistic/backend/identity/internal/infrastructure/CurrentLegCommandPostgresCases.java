package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcStationParcelReads;
import com.elogistic.backend.workflow.internal.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;

/** Native-component observations/checklist inputs are fixtures, not Mobile UAT.
 * Reuse the same received Parcels, Staff and Driver through genuine owner commands. */
final class CurrentLegCommandPostgresCases {
    @FunctionalInterface interface FinanceReady { void accept(Scope original) throws Exception; }
    record Scope(JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,
                 JdbcWorkforceSiteAssignments assignments,UUID request,Instant until,
                 CourierNativeHttpsPreparation finalDevice,FinanceReady financeReady){
        Scope(JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,
              JdbcWorkforceSiteAssignments assignments,UUID request,Instant until,CourierNativeHttpsPreparation finalDevice){
            this(administration,workforce,assignments,request,until,finalDevice,null);
        }
        Scope(JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,
              JdbcWorkforceSiteAssignments assignments,UUID request,Instant until){
            this(administration,workforce,assignments,request,until,null,null);
        }
    }
    static void complete(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
        UUID driver,String driverName,UUID hub,UUID destination,Scope scope,WorkforceSiteAssignments.Grant originalTransport,
        List<StationParcelReads.Label> labels)throws Exception{
        complete(fixture,source,password,staff,staffName,driver,driverName,hub,destination,scope,originalTransport,labels,false);
    }
    static void complete(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
        UUID driver,String driverName,UUID hub,UUID destination,Scope scope,WorkforceSiteAssignments.Grant originalTransport,
        List<StationParcelReads.Label> labels,boolean freshRestrictions)throws Exception{
        complete(fixture,source,password,staff,staffName,driver,driverName,hub,destination,scope,originalTransport,labels,freshRestrictions,false);
    }
    static void complete(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
        UUID driver,String driverName,UUID hub,UUID destination,Scope scope,WorkforceSiteAssignments.Grant originalTransport,
        List<StationParcelReads.Label> labels,boolean freshRestrictions,boolean cleanAssignment)throws Exception{
        complete(fixture,source,password,staff,staffName,driver,driverName,hub,destination,scope,originalTransport,labels,freshRestrictions,cleanAssignment,false);
    }
    static void complete(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
        UUID driver,String driverName,UUID hub,UUID destination,Scope scope,WorkforceSiteAssignments.Grant originalTransport,
        List<StationParcelReads.Label> labels,boolean freshRestrictions,boolean cleanAssignment,boolean release)throws Exception{
        complete(fixture,source,password,staff,staffName,driver,driverName,hub,destination,scope,originalTransport,labels,freshRestrictions,cleanAssignment,release?1:0);
    }
    static void complete(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
        UUID driver,String driverName,UUID hub,UUID destination,Scope scope,WorkforceSiteAssignments.Grant originalTransport,
        List<StationParcelReads.Label> labels,boolean freshRestrictions,boolean cleanAssignment,int releaseVariant)throws Exception{
        complete(fixture,source,password,staff,staffName,driver,driverName,hub,destination,scope,originalTransport,labels,freshRestrictions,cleanAssignment,releaseVariant,ReleasedCompletionCohortConsumer.DEFAULT);
    }
    static void complete(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
        UUID driver,String driverName,UUID hub,UUID destination,Scope scope,WorkforceSiteAssignments.Grant originalTransport,
        List<StationParcelReads.Label> labels,boolean freshRestrictions,boolean cleanAssignment,int releaseVariant,ReleasedCompletionCohortConsumer completionConsumer)throws Exception{
        complete(fixture,source,password,staff,staffName,driver,driverName,hub,destination,scope,originalTransport,
                labels,freshRestrictions,cleanAssignment,releaseVariant,completionConsumer,null);
    }
    static void complete(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
        UUID driver,String driverName,UUID hub,UUID destination,Scope scope,WorkforceSiteAssignments.Grant originalTransport,
        List<StationParcelReads.Label> labels,boolean freshRestrictions,boolean cleanAssignment,int releaseVariant,
        ReleasedCompletionCohortConsumer completionConsumer, NativeCodCohortProof.Original cod)throws Exception{
        if(cod!=null)assertTrue(cleanAssignment && freshRestrictions && releaseVariant==0);
        // Retire the completed first-leg origin action before adding the third
        // endpoint: same Driver, at most11 current scopes, never a new principal.
        scope.administration().execute(scope.request(),driver,c->{
            var input=new WorkforceCommands.ScopeMutation(driver,originalTransport.version(),"REVOKE_SITE",null,originalTransport.id(),null,null,null,"Completed origin transport lease");
            var plan=scope.workforce().prepareScope(c,UUID.randomUUID(),input);
            return scope.assignments().revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),originalTransport.version());
        });
        if(!cleanAssignment)DestinationDeliveryPhysicalPostgresCases.atHub(fixture,source,password,staff,staffName,hub,scope,labels,freshRestrictions);
        for(String permission:List.of("STATION_MANIFEST_READ","STATION_MANIFEST_WRITE","STATION_MANIFEST_SEAL","TRANSFER_READ","TRANSFER_PREPARE","TRANSFER_HANDOVER"))
            LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),staff,hub,permission,scope.until(),scope.administration(),scope.workforce(),scope.assignments());
        for(String permission:List.of("SITE_READ","STATION_INVENTORY_READ","RECEIVING_READ","RECEIVING_CONFIRM"))
            LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),staff,destination,permission,scope.until(),scope.administration(),scope.workforce(),scope.assignments());
        LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),driver,hub,"LINEHAUL_HANDOVER",scope.until(),scope.administration(),scope.workforce(),scope.assignments());
        for(String permission:List.of("SITE_READ","LINEHAUL_TRIP_READ","LINEHAUL_TRANSPORT"))
            LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),driver,destination,permission,scope.until(),scope.administration(),scope.workforce(),scope.assignments());
        if(cod!=null) {
            // The existing assignment-only case never receives final delivery permissions.
            CourierCompletionStoragePostgresCases.requireReviewedHistory(fixture.database());
            for(String permission:List.of("DELIVERY_ELIGIBILITY_READ","DELIVERY_ASSIGNMENT_READ","DELIVERY_ASSIGNMENT_WRITE"))
                LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),staff,destination,permission,scope.until(),scope.administration(),scope.workforce(),scope.assignments());
            LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),driver,destination,"DELIVERY_ASSIGNMENT_READ",
                    scope.until(),scope.administration(),scope.workforce(),scope.assignments());
            var dispatcher=new CourierNativeHttpsHost.Credentials(staffName,password);
            var mobile=new CourierNativeHttpsHost.Credentials(driverName,password);
            if(scope.finalDevice()!=null){
                var prepared=scope.finalDevice();
                var observer=new NativeLoadOnly();
                var collection=new NativeCollectionOnly();
                var until=NativeCodCohortProof.deadline(scope.until(),cod);
                var jar=DeliveryAssignmentNativePostgresCases.requireCodInputs(fixture,source,labels,cod,staff,
                        dispatcher,driver,mobile,until,prepared,observer,collection);
                var receipt=receiveCodLeg(fixture,source,hub,destination,staff,dispatcher,driver,mobile,labels,
                    (trip,key,ops,grant)->{
                        DeliveryAssignmentNativePostgresCases.onwardCourier(source,driver,grant);
                        var prior=ops.execute("scoped-issued-ops",UUID.randomUUID(),ctx->{
                            assertEquals(staff,ctx.actor().accountId());
                            return new PriorOps(ctx.sessionId(),ctx.actor().securityVersion());
                        });
                        prepared.requirePreparedJar(jar,until);
                        NativeCodCohortProof.requireUnassigned(source,labels,cod,CourierCompletionWriterPostgresCases.unrelated(fixture));
                        var lease=NativeCodFinalLease.forFixture(fixture,source,scope);
                        try(lease){
                            lease.open(staff,driver,destination,until);
                            // V91 revokes both receiving sessions. Authenticate once after the last grant,
                            // before the first recovery read, retaining the trip, original key and deadline.
                            var clock=new NextLegClock(source,ZoneOffset.UTC);
                            try(var staffLogin=deliveryLogin(source,IdentitySessionStorage.OPS,dispatcher,clock);
                                var driverLogin=deliveryLogin(source,IdentitySessionStorage.COURIER,mobile,clock)) {
                                lease.requireRotated(staff,prior.session(),prior.version(),staffLogin.access());
                                lease.requireRotated(driver,grant.sessionId(),grant.authVersion(),driverLogin.access());
                                var finalOps=StationSortingCommandPostgresCases.admission(source,staffLogin.access(),clock);
                                var courier=DeliveryAssignmentNativePostgresCases.onwardCourier(source,driver,driverLogin.access());
                                collection.bind(new NativeCounterDesk(fixture,source,scope,lease,staff,driver,destination,dispatcher,mobile));
                                return DeliveryAssignmentNativePostgresCases.deliverCodAfterReceiving(fixture,source,
                                        destination,trip,key,labels,cod,staff,finalOps,dispatcher,driver,courier,mobile,
                                        until,prepared,observer,collection);
                            }
                        } finally {
                            if(lease.closedAndVerified()) System.out.println("TEST_E_FIN02_FIVE_REVOKED_VERIFIED");
                        }
                    });
                assertEquals(1,new JdbcTemplate(source).queryForObject("""
                    SELECT count(*) FROM finance.cod_collection
                    WHERE id=? AND obligation_id=? AND courier_id=? AND collected_at=?
                    """,Integer.class,receipt.collectionId(),cod.obligation(),driver,OffsetDateTime.ofInstant(receipt.collectedAt(),ZoneOffset.UTC)));
                return;
            }
            var result=receiveCodLeg(fixture,source,hub,destination,staff,dispatcher,driver,mobile,labels,
                    (trip,key,ops,grant)->DeliveryAssignmentNativePostgresCases.assignCodAfterReceiving(
                        fixture,source,destination,trip,key,labels,cod,staff,ops,dispatcher,driver,
                        DeliveryAssignmentNativePostgresCases.onwardCourier(source,driver,grant),
                        NativeCodCohortProof.deadline(scope.until(),cod)));
            assertNotNull(result.assignment().assignmentId());
            assertNull(result.assignment().movementId());
            return;
        }
        receiveNextLeg(fixture, source, password, staff, staffName, driver, driverName, hub, destination, scope, labels, releaseVariant);
        if (releaseVariant == 4) return; // The mixed-custody case ends at Manifest selection.
        if(cleanAssignment)DeliveryAssignmentNativePostgresCases.verify(fixture,source,password,staff,staffName,driver,driverName,destination,scope,labels,releaseVariant,completionConsumer);
        else DestinationDeliveryPhysicalPostgresCases.atDestination(fixture,source,password,staff,staffName,hub,destination,scope,labels,freshRestrictions);
    }

    record PriorOps(UUID session,long version) {}

    static IdentitySessionCommands.Result deliveryLogin(DataSource source,IdentitySessionStorage storage,
            CourierNativeHttpsHost.Credentials credentials,NextLegClock clock) {
        var sessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,storage),
                new ProtectedSessionCredentials(),(o,r,s,p)->{},clock);
        return sessions.loginIdentity(new IdentitySessionCommands.Login(
                credentials.login(),credentials.password(),UUID.randomUUID()));
    }

    // Both receiving fixtures issue separate Courier sessions. Match the
    // live PostgreSQL wall clock used by V61 during admission and the pre-commit replay.
    // Transaction start time would hide expiry while an operation is in progress.
    static final class NextLegClock extends Clock {
        private final DataSource source;
        private final JdbcTemplate jdbc;
        private final ZoneId zone;

        NextLegClock(DataSource source, ZoneId zone) {
            this.source = source;
            this.zone = Objects.requireNonNull(zone);
            this.jdbc = new JdbcTemplate(source);
            jdbc.setQueryTimeout(3);
        }

        @Override public ZoneId getZone() { return zone; }
        @Override public Clock withZone(ZoneId zone) { return new NextLegClock(source, zone); }

        @Override public Instant instant() {
            if (!TransactionSynchronizationManager.isActualTransactionActive()
                    || !TransactionSynchronizationManager.hasResource(source)) {
                throw new IllegalStateException("NEXT_LEG_SESSION_TRANSACTION_REQUIRED");
            }
            return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT clock_timestamp()", java.sql.Timestamp.class)).toInstant();
        }
    }

    static void assertNextLegActivity(DataSource source, IdentitySessionCommands.AccessGrant grant) {
        assertEquals(Boolean.TRUE, new JdbcTemplate(source).queryForObject("""
            SELECT EXISTS(
                SELECT 1 FROM identity.auth_session
                WHERE id = ? AND account_id = ? AND audience = 'COURIER' AND auth_version = ?
                  AND created_at = ? AND revoked_at IS NULL
                  AND last_activity_at > created_at AND last_activity_at <= clock_timestamp()
                  AND idle_expires_at > clock_timestamp() AND absolute_expires_at > clock_timestamp()
                  AND idle_expires_at <= absolute_expires_at
            )
            """, Boolean.class, grant.sessionId(), grant.accountId(), grant.authVersion(),
            java.sql.Timestamp.from(grant.issuedAt())), "Expected current activity on the original driver session");
    }

    static void receiveNextLeg(AdminOnboardingPostgresFixture fixture, DataSource source, String password,
            UUID staff, String staffName, UUID driver, String driverName, UUID hub, UUID destination,
            Scope scope, List<StationParcelReads.Label> labels, int releaseVariant) throws Exception {
        receiveNextLeg(fixture,source,password,staff,staffName,driver,driverName,hub,destination,scope,
                labels,releaseVariant,password,null,null);
    }

    @FunctionalInterface interface AfterReceiving<T> {
        T proceed(UUID trip, UUID confirmKey, JdbcOperationalStaffAdmission ops,
                IdentitySessionCommands.AccessGrant courier) throws Exception;
    }

    // E uses only already authorized participants. It never enters complete(), which provisions
    // non-COD fixture grants and invokes the legacy assignment writer after receiving.
    static <T> T receiveCodLeg(AdminOnboardingPostgresFixture fixture,
            DataSource source, UUID hub, UUID destination, UUID staff, CourierNativeHttpsHost.Credentials dispatcher,
            UUID driver, CourierNativeHttpsHost.Credentials mobile, List<StationParcelReads.Label> labels,
            AfterReceiving<T> continuation) throws Exception {
        Objects.requireNonNull(continuation);
        if (Objects.requireNonNull(hub).equals(Objects.requireNonNull(destination))
                || Boolean.getBoolean("test.onward.transfer-create-recovery-web-main")
                || Boolean.getBoolean("test.onward.transfer-driver-outage-web-main"))
            throw new IllegalStateException("E_ISOLATED_ONWARD_LEG_REQUIRED");
        return Objects.requireNonNull(receiveNextLeg(fixture,source,dispatcher.password(),staff,dispatcher.login(),
                driver,mobile.login(),hub,destination,null,labels,0,mobile.password(),continuation,null));
    }

    // One immutable shipment per manifest. The other pairs must stay on their expected side of the leg.
    record BatchLeg(boolean fromOrigin,Instant until,List<StationParcelReads.Label> remaining,
                    List<StationParcelReads.Label> arrived) {
        void requireLive() {
            if(!Instant.now().isBefore(until))throw new IllegalStateException("BL501_EXPIRED");
        }
        static void check(StationInventoryQueries.Page page,UUID site,List<StationParcelReads.Label> expected) {
            assertEquals(site,page.siteId());
            assertNull(page.nextAfter());
            assertEquals(expected.size(),page.total());
            assertEquals(expected.size(),page.items().size());
            var actual=page.items().stream().map(i->new StationParcelReads.Label(
                    i.parcelId(),i.shipmentId(),i.barcode())).toList();
            assertEquals(Set.copyOf(expected),Set.copyOf(actual));
        }
    }

    record ReadyForAssignment(UUID trip,UUID confirmKey,DeliveryAssignments.Create create) {}

    static List<ReadyForAssignment> transportBatch(AdminOnboardingPostgresFixture fixture,DataSource source,
            UUID station,UUID hub,UUID destination,UUID staff,CourierNativeHttpsHost.Credentials dispatcher,
            UUID driver,CourierNativeHttpsHost.Credentials mobile,Instant until,
            com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage coverage,
            Runnable switchToFinal) throws Exception {
        Objects.requireNonNull(switchToFinal);
        if(station.equals(hub) || hub.equals(destination) || station.equals(destination) || staff.equals(driver)
                || Boolean.getBoolean("test.onward.transfer-create-recovery-web-main")
                || Boolean.getBoolean("test.onward.transfer-driver-outage-web-main")
                || TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("BL501_ISOLATED_TRANSPORT_REQUIRED");
        var tx=new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.support.JdbcTransactionManager(source));
        var originals=Objects.requireNonNull(tx.execute(t->coverage.originalBatch()));
        var pairs=NetworkRegistryPostgresCases.requireIntakePairs(fixture,source,originals);
        var all=pairs.stream().flatMap(List::stream).toList();
        var ready=new ArrayList<ReadyForAssignment>();
        for(boolean first:List.of(true,false)) {
            if(!first) {
                if(!Instant.now().isBefore(until))throw new IllegalStateException("BL501_EXPIRED");
                switchToFinal.run();
            }
            UUID from=first?station:hub,to=first?hub:destination;
            int offset=0;
            for(var labels:pairs) {
                offset+=labels.size();
                var original=NativeCodCohortProof.readOriginal(source,NativeCodCohortProof.shipment(labels));
                var batch=new BatchLeg(first,NativeCodCohortProof.deadline(until,original),
                        all.subList(offset,all.size()),all.subList(0,offset));
                var result=receiveNextLeg(fixture,source,dispatcher.password(),staff,dispatcher.login(),driver,
                        mobile.login(),from,to,null,labels,0,mobile.password(),(trip,key,ops,grant)->{
                            batch.requireLive();
                            var flow=new LinehaulReceivingWorkflow(ops,
                                    DeliveryAssignmentNativePostgresCases.onwardCourier(source,driver,grant),
                                    new JdbcLinehaulTransport(source,true,"TEST"),new JdbcLinehaulReceiving(source,true,"TEST"),
                                    new JdbcStationParcelReads(source,true));
                            var receipt=NativeCodStation.recoverFinal(flow,ops,staff,to,trip,key,labels);
                            return first?null:new ReadyForAssignment(trip,key,NativeCodStation.originalCreate(receipt,labels,driver));
                        },batch);
                if(!first)ready.add(Objects.requireNonNull(result));
            }
        }
        assertEquals(originals,tx.execute(t->coverage.originalBatch()));
        return List.copyOf(ready);
    }

    private static <T> T receiveNextLeg(AdminOnboardingPostgresFixture fixture,
            DataSource source, String password, UUID staff, String staffName, UUID driver, String driverName,
            UUID hub, UUID destination, Scope scope, List<StationParcelReads.Label> labels,
            int releaseVariant, String driverPassword, AfterReceiving<T> continuation, BatchLeg batch) throws Exception {
        if(batch!=null) batch.requireLive();
        var opsSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        var driverClock = new NextLegClock(source, ZoneOffset.UTC);
        assertThrows(IllegalStateException.class, driverClock::instant);
        var driverSessions = IdentitySessions.staff(new JdbcIdentitySessionStore(source, IdentitySessionStorage.COURIER),
            new ProtectedSessionCredentials(), (o,r,s,p) -> {}, driverClock);
        try(var login=opsSessions.loginIdentity(new IdentitySessionCommands.Login(staffName,password,UUID.randomUUID()));
            var driverLogin=driverSessions.loginIdentity(new IdentitySessionCommands.Login(driverName,driverPassword,UUID.randomUUID()))){
            assertEquals(staff,login.access().accountId());
            assertEquals(driver,driverLogin.access().accountId());
            var ops=StationSortingCommandPostgresCases.admission(source,login.access());var grant=driverLogin.access();
            var ca=new JdbcCourierAdmission(source,token->{assertEquals("scoped-next-leg-courier",token);return new CustomerAccessVerifier.Claim(grant.sessionId(),grant.accountId(),grant.authVersion(),grant.issuedAt(),grant.expiresAt());},(id,s)->assertEquals(grant.sessionId(),s),driverClock);
            var sorting=StationSortingCommandPostgresCases.workflow(source,ops);var parcels=new JdbcStationParcelReads(source,true);
            var inventory=new StationInventoryQueries(ops,new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),parcels);
            if(batch!=null) {
                var before=new ArrayList<>(batch.remaining());
                before.addAll(labels);
                BatchLeg.check(ops.execute("scoped-issued-ops",UUID.randomUUID(),c->inventory.list(c,hub,null,null,25)),hub,before);
                BatchLeg.check(ops.execute("scoped-issued-ops",UUID.randomUUID(),c->inventory.list(c,destination,null,null,25)),
                        destination,batch.arrived().subList(0,batch.arrived().size()-labels.size()));
                batch.requireLive();
            }
            for(var label:labels){var item=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->sorting.detailLeg(c,hub,label.parcelId()));
                if(item.item().currentDecision()==null){var r=item.item().proposedRoute();
                    if(batch!=null)assertEquals(destination,r.destinationSiteId());
                    var command=new StationSorting.Command(label.parcelId(),1,new StationSorting.RouteReference(r.destinationSiteId(),r.linkId(),r.linkVersion(),r.originSiteVersion(),r.destinationSiteVersion()),item.expectedDecisionVersion(),"Received physical next leg");
                    ops.execute("scoped-issued-ops",UUID.randomUUID(),c->sorting.confirmLeg(c,hub,UUID.randomUUID(),command));}
            }
            var manifests=new StationManifestWorkflow(ops,new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),new JdbcStationManifest(source,true,"TEST"),sorting,parcels,new JdbcOperationsCoverageReads(source,true,"TEST"));
            var route=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.routesLeg(c,hub,null,25)).items().stream().filter(r->r.destinationSiteId().equals(destination)).findFirst().orElseThrow();
            assertEquals(batch!=null && batch.fromOrigin()?"SIM-A1":"SIM-A2",route.originAreaCode());assertEquals("SIM-A2",route.destinationAreaCode());
            var reference=new StationSorting.RouteReference(destination,route.linkId(),route.linkVersion(),route.originSiteVersion(),route.destinationSiteVersion());
            if(releaseVariant==4){ManifestCurrentCustodyPostgresCases.mixed(fixture,source,staffName,password,driver,hub,destination,scope,labels,ops,ca,manifests,reference,parcels);return null;}
            var eligible=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.eligibleLeg(c,hub,reference,null,null,null,25));assertEquals(labels.size(),eligible.total());
            if(batch!=null) {
                batch.requireLive();
                NativeCodCohortProof.requirePair(labels,eligible.items().stream().map(i->i.reference().parcelId()).toList());
            }
            var selections=eligible.items().stream().map(i->new StationManifest.Selection(i.reference().parcelId(),i.reference().decisionId(),i.reference().decisionVersion(),i.reference().handlingVersion())).toList();
            var empty=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.commandLeg(c,hub,UUID.randomUUID(),"CREATE",new StationManifest.Command(null,0,reference,List.of())));assertTrue(empty.manifest().items().isEmpty());
            var filled=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.commandLeg(c,hub,UUID.randomUUID(),"REPLACE",new StationManifest.Command(empty.manifest().id(),empty.manifest().version(),reference,selections)));
            var sealed=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.commandLeg(c,hub,UUID.randomUUID(),"SEAL",new StationManifest.Command(filled.manifest().id(),filled.manifest().version(),reference,selections)));
            assertEquals("SEALED",sealed.manifest().state());assertEquals(labels.size(),sealed.manifest().items().size());
            var beans=new StaticListableBeanFactory();beans.addBean("manifestWorkflow",manifests);
            var planning=new LinehaulPlanningWorkflow(ops,ca,new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),new JdbcLinehaulPlanning(source,true,"TEST"),parcels,new JdbcOperationsCoverageReads(source,true,"TEST"),true,beans.getBeanProvider(StationManifestWorkflow.class));
            boolean browserCreate = continuation==null && Boolean.getBoolean("test.onward.transfer-create-recovery-web-main");
            LinehaulPlanning.Result trip;
            if (browserCreate) {
                assertTrue(Boolean.getBoolean("test.onward.transfer-driver-outage-web-main"));
                upgradeTripPlanningFromV86(fixture);
                var key = LinehaulOnwardFinalPostgresCases.createTripWithLostResponse(fixture, hub, staffName,
                    password, scope.until(), sealed.manifest().id(), sealed.manifest().seal().id(), driver, labels);
                trip = ops.execute("scoped-issued-ops", UUID.randomUUID(), c -> planning.recover(c, hub, key));
                assertFalse(trip.receipt().replayed(), "COMMAND returns the original create result");
                assertEquals(key, trip.receipt().operationId());
                assertEquals(trip.trip().id(), trip.receipt().targetId());
                assertEquals(driver, trip.trip().assignment().driverId());
                assertEquals(sealed.manifest().id(), trip.trip().manifestId());
                assertEquals(sealed.manifest().seal().id(), trip.trip().seal().id());
            } else {
                trip=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->planning.command(c,hub,UUID.randomUUID(),"CREATE",new LinehaulPlanning.Command(null,0,sealed.manifest().id(),sealed.manifest().version(),sealed.manifest().seal().id(),driver)));
            }
            assertEquals(hub,trip.trip().route().originSiteId());assertEquals(destination,trip.trip().route().destinationSiteId());
            if(batch!=null) NativeCodCohortProof.requirePair(labels,trip.trip().items().stream().map(LinehaulPlanning.Item::parcelId).toList());
            else assertEquals(labels.stream().map(StationParcelReads.Label::parcelId).toList(),trip.trip().items().stream().map(LinehaulPlanning.Item::parcelId).toList());
            if (continuation==null && Boolean.getBoolean("test.onward.transfer-driver-outage-web-main")) {
                if (!browserCreate) upgradeTripPlanningFromV86(fixture);
                var readback = ops.execute("scoped-issued-ops", UUID.randomUUID(),
                    context -> planning.list(context, hub, null, null, null, 25));
                assertTrue(readback.canPrepare());
                assertTrue(readback.items().stream().anyMatch(item ->
                    item.id().equals(trip.trip().id()) && item.version() == trip.trip().version()));
                System.out.println("OPS07_V86_TO_V87_UPGRADE_BOUNDARY_AND_ONWARD_PLANNING_PASS");
                LinehaulOnwardFinalPostgresCases.verifyDriverOutage(fixture, hub, staffName, password, scope.until(), trip.trip());
            }
            if(batch!=null)batch.requireLive();
            var handovers=new LinehaulHandoverWorkflow(ops,ca,new JdbcLinehaulHandover(source,true,"TEST"),parcels,planning);
            UUID tripId=trip.trip().id();long assigned=trip.trip().version();var sealScan=new LinehaulHandover.Scan(LinehaulHandover.ScanKind.SEAL,sealed.manifest().seal().id().toString());
            ops.execute("scoped-issued-ops",UUID.randomUUID(),c->handovers.command(c,hub,UUID.randomUUID(),LinehaulHandover.Operation.SCAN,new LinehaulHandover.Command(tripId,assigned,sealScan,null)));
            ca.execute("scoped-next-leg-courier",UUID.randomUUID(),c->handovers.courierCommand(c,UUID.randomUUID(),LinehaulHandover.Operation.SCAN,new LinehaulHandover.Command(tripId,assigned,sealScan,null)));
            for(var label:labels){var scan=new LinehaulHandover.Scan(LinehaulHandover.ScanKind.PARCEL,label.barcode());
                ops.execute("scoped-issued-ops",UUID.randomUUID(),c->handovers.command(c,hub,UUID.randomUUID(),LinehaulHandover.Operation.SCAN,new LinehaulHandover.Command(tripId,assigned,scan,null)));
                ca.execute("scoped-next-leg-courier",UUID.randomUUID(),c->handovers.courierCommand(c,UUID.randomUUID(),LinehaulHandover.Operation.SCAN,new LinehaulHandover.Command(tripId,assigned,scan,null)));
            }
            var driverConfirm=ca.execute("scoped-next-leg-courier",UUID.randomUUID(),c->handovers.courierCommand(c,UUID.randomUUID(),LinehaulHandover.Operation.CONFIRM,new LinehaulHandover.Command(tripId,assigned,null,new LinehaulHandover.Checklist(true,true))));assertEquals("ASSIGNED",driverConfirm.workspace().trip().state());
            UUID handoverKey=UUID.randomUUID();var handoverCommand=new LinehaulHandover.Command(tripId,assigned,null,null);
            var handed=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->handovers.command(c,hub,handoverKey,LinehaulHandover.Operation.CONFIRM,handoverCommand));assertEquals("HANDOVER_CONFIRMED",handed.workspace().trip().state());
            var replay=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->handovers.command(c,hub,handoverKey,LinehaulHandover.Operation.CONFIRM,handoverCommand));
            assertTrue(replay.receipt().replayed());assertEquals(handed.workspace().handover(),replay.workspace().handover());
            var receiving=new LinehaulReceivingWorkflow(ops,ca,new JdbcLinehaulTransport(source,true,"TEST"),new JdbcLinehaulReceiving(source,true,"TEST"),parcels);
            if(batch!=null)batch.requireLive();
            var departed=ca.execute("scoped-next-leg-courier",UUID.randomUUID(),c->receiving.transportCommand(c,UUID.randomUUID(),LinehaulTransport.Operation.DEPART,new LinehaulTransport.Command(tripId,handed.workspace().trip().version())));
            assertNextLegActivity(source, grant);
            var arrived=ca.execute("scoped-next-leg-courier",UUID.randomUUID(),c->receiving.transportCommand(c,UUID.randomUUID(),LinehaulTransport.Operation.ARRIVE,new LinehaulTransport.Command(tripId,departed.workspace().trip().version())));
            assertNextLegActivity(source, grant);
            long arrivalVersion=arrived.workspace().trip().version();
            UUID sealKey=UUID.randomUUID();
            ops.execute("scoped-issued-ops",UUID.randomUUID(),c->receiving.receivingCommand(c,destination,sealKey,LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(tripId,arrivalVersion,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,sealed.manifest().seal().id().toString()),null,null)));
            for(var label:labels)ops.execute("scoped-issued-ops",UUID.randomUUID(),c->receiving.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(tripId,arrivalVersion,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,label.barcode()),null,null)));
            var observed=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->receiving.receivingDetail(c,destination,tripId));
            var scanIds=observed.scans().stream().map(LinehaulReceiving.ObservedScan::id).sorted().toList();
            UUID confirmKey=UUID.randomUUID();
            if(batch!=null)batch.requireLive();
            var received=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->receiving.receivingCommand(c,destination,confirmKey,LinehaulReceiving.Operation.CONFIRM,new LinehaulReceiving.Command(tripId,arrivalVersion,null,scanIds,null)));
            assertEquals("RECEIVED",received.workspace().trip().state());
            if(batch!=null) NativeCodCohortProof.requirePair(labels,received.workspace().destinationHeldParcelIds());
            else assertEquals(labels.stream().map(StationParcelReads.Label::parcelId).toList(),received.workspace().destinationHeldParcelIds());
            if(releaseVariant==2) {
                var onward=DeliveryAssignmentNativePostgresCases.onwardCourier(source,driver,grant);
                assertThrows(AssertionError.class,()->DeliveryAssignmentNativePostgresCases.onwardCourier(source,staff,grant));
                assertThrows(AssertionError.class,()->onward.execute("scoped-next-leg-courier",UUID.randomUUID(),c->c.sessionId()));
                // Exercise the new read on a genuine two-parcel leg before the existing release regression.
                var before=StationReleaseNativePostgresCases.scalar(fixture,"SELECT count(*) FROM dispatch.station_command_receipt");
                var recovered=NativeCodStation.recoverFinal(receiving,ops,staff,destination,tripId,confirmKey,labels);
                assertEquals(received.workspace().receivingReceipts().getFirst(),recovered);
                var wrongLabel=new StationParcelReads.Label(labels.getFirst().parcelId(),
                        labels.getFirst().shipmentId(),labels.getLast().barcode());
                var wrongPair=List.of(new StationParcelReads.Label(labels.getLast().parcelId(),
                        labels.getLast().shipmentId(),labels.getFirst().barcode()),wrongLabel);
                for(var invalid:List.<org.junit.jupiter.api.function.Executable>of(
                    ()->NativeCodStation.recoverFinal(receiving,ops,staff,destination,tripId,sealKey,labels),
                    ()->NativeCodStation.recoverFinal(receiving,ops,staff,destination,UUID.randomUUID(),confirmKey,labels),
                    ()->NativeCodStation.recoverFinal(receiving,ops,driver,destination,tripId,confirmKey,labels),
                    ()->NativeCodStation.recoverFinal(receiving,ops,staff,destination,tripId,confirmKey,wrongPair)))
                    assertEquals("E_CURRENT_RECEIVING_PAIR_REQUIRED",assertThrows(IllegalStateException.class,invalid).getMessage());
                assertEquals(recovered,NativeCodStation.recoverFinal(
                        receiving,ops,staff,destination,tripId,confirmKey,labels.reversed()));
                assertEquals(before,StationReleaseNativePostgresCases.scalar(fixture,
                        "SELECT count(*) FROM dispatch.station_command_receipt"));
            }
            var left=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->inventory.list(c,hub,null,null,25));
            var right=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->inventory.list(c,destination,null,null,25));
            if(batch==null) {
                assertEquals(0,left.total());
                assertEquals(labels.size(),right.total());
            } else {
                BatchLeg.check(left,hub,batch.remaining());
                BatchLeg.check(right,destination,batch.arrived());
            }
            var original=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->handovers.detailLifecycle(c,hub,tripId));
            assertEquals("RECEIVED",original.trip().state());assertEquals(assigned+1,original.handover().tripVersion());
            if (continuation!=null) return continuation.proceed(tripId,confirmKey,ops,grant);
            return null;
        }

    }

    static void upgradeTripPlanningFromV86(AdminOnboardingPostgresFixture fixture) throws Exception {
        var next = fixture.database().flyway("87", fixture.realm());
        assertEquals("86", next.info().current().getVersion().toString());
        assertEquals(List.of("87"), java.util.Arrays.stream(next.info().pending())
            .map(migration -> migration.getVersion().toString()).toList());
        String functionBoundary = """
            SELECT concat(p.prosecdef, '|', p.proowner, '|', p.proacl::text)
            FROM pg_proc p
            WHERE p.oid='dispatch.linehaul_trip_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure
            """;
        String boundary = CourierNativeAuthOnlyFixture.read(fixture, functionBoundary);
        assertEquals(1, next.migrate().migrationsExecuted);
        next.validate();
        assertEquals(0, next.migrate().migrationsExecuted);
        assertEquals(boundary, CourierNativeAuthOnlyFixture.read(fixture, functionBoundary));
    }
}
