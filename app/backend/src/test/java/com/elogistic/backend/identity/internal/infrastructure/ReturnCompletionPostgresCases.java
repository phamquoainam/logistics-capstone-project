package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CarrierNetworkCommands.SiteConfiguration;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDeliveryAssignments;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationDeliveryRelease;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcBusinessReturnEligibility;
import com.elogistic.backend.workflow.internal.BusinessReturnRequester;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import static org.junit.jupiter.api.Assertions.*;

/** One fresh Business Return basis through the existing real Booking/physical Release fixture.
 * Facility and Booking use genuine Web commands; no Return decision, attempt, receipt or movement is seeded. */
final class ReturnCompletionPostgresCases extends ReleaseFailureSourcePostgresCases implements AutoCloseable {
    private UUID facility;
    private final AtomicBoolean ownedV38=new AtomicBoolean(true);
    private DataSource source;
    private UUID organization,owner,originalKey;
    private JdbcBusinessReturnEligibility eligibility;
    private final String priorMode=System.getProperty("test.return-source");
    private boolean completedBasis;
    private record HandbackInput(com.elogistic.backend.dispatch.api.CourierHandbacks.Selection selected,
                                  UUID confirmationKey,UUID stationScanKey,UUID stationReceiptKey) {}
    private List<HandbackInput> handbacks=List.of();
    private boolean completedHandbacks;
    private com.elogistic.backend.orders.api.CustomerReturnRequests.Receipt requested;
    private com.elogistic.backend.orders.api.ReturnApprovals.Receipt approved;
    private java.util.function.Consumer<ReturnReversePostgresCases.Publication> publishReverse;
    private boolean returned;

    ReturnCompletionPostgresCases(){System.setProperty("test.return-source","true");}
    void bindNetwork(com.elogistic.backend.identity.api.admin.AdminCommandAdmission authority,
            com.elogistic.backend.dispatch.api.CarrierNetworkCommands registry,
            com.elogistic.backend.merchant.api.CoverageAdministration coverage,UUID request) {
        assertNull(publishReverse);
        publishReverse=p->{
            var booked=p.booked();
            var original=(com.elogistic.backend.orders.api.ReturnHandoverReads.DropOff)booked.origin();
            var start=java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS).plusSeconds(1);
            var link=authority.executeNetwork(request,c->registry.createLink(c,p.linkKey(),
                    new com.elogistic.backend.dispatch.api.CarrierNetworkCommands.LinkInput(p.station(),
                            original.originalStation().id(),booked.serviceCode(),booked.datasetVersion(),
                            booked.destinationCode(),p.stationCode(),start,null),"Owned separately published Return leg"));
            var input=new com.elogistic.backend.merchant.api.CoverageAdministration.Configuration(booked.datasetVersion(),
                    booked.serviceCode(),booked.destinationCode(),booked.originCode(),p.station(),
                    original.originalStation().id(),link.targetId(),start,null);
            var draft=authority.executeNetwork(request,c->coverage.create(c,p.coverageKey(),input,"Owned reverse service coverage"));
            authority.executeNetwork(request,c->coverage.publish(c,p.publishKey(),draft.targetId(),1,"Owned reverse coverage publication"));
            long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
            while(java.time.Instant.now().isBefore(start)) {
                assertTrue(System.nanoTime()<end,"RETURN_NETWORK_EFFECTIVE_DEADLINE");
                java.util.concurrent.locks.LockSupport.parkNanos(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(25));
            }
        };
    }
    static SiteConfiguration origin(SiteConfiguration current) {
        var capabilities=new ArrayList<>(current.capabilities());
        if(!capabilities.contains("LINEHAUL_RECEIVING"))capabilities.add("LINEHAUL_RECEIVING");
        return new SiteConfiguration(current.name(),current.locationText(),current.areaCode(),current.latitude(),
                current.longitude(),current.timezone(),current.operatingHours(),capabilities,current.state(),
                current.effectiveFrom(),current.effectiveTo());
    }
    void prepare(AdminOnboardingPostgresFixture fixture,DataSource source,UUID organization)throws Exception {
        if(this.source!=null || organization==null)throw new IllegalStateException("RETURN_FIXTURE_BINDING_REQUIRED");
        this.source=source;this.organization=organization;
        owner=new JdbcTemplate(source).queryForObject("SELECT account_id FROM identity.customer_identifier WHERE exact_email='customer@example.invalid' AND status='ACTIVE'",UUID.class);
        fixture.database().ownerExecute("BEGIN; SET LOCAL argopost.operator_environment='TEST'; SELECT merchant.configure_local_workspace('"+
                UUID.randomUUID()+"','GRANT','"+organization+"','Owned Return basis','"+owner+
                "','OWNER',ARRAY['dashboard.read','shipment.draft.read','shipment.draft.write','shipment.quote','shipment.book','shipment.label.read','shipment.actions.manage'],'Return source fixture'); "
                +"SELECT merchant.configure_local_facility_grants('"+UUID.randomUUID()+"','GRANT','"+organization+"','"+owner+
                "',NULL,ARRAY['facility.read','facility.manage']::text[],'Return reference fixture'); COMMIT;");
    }
    void capture(ConfigurableApplicationContext host) {
        host.getBeanFactory().registerSingleton("returnSourceBeforeBooking",new WebMvcConfigurer() {
            @Override public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(new HandlerInterceptor() {
                    @Override public boolean preHandle(jakarta.servlet.http.HttpServletRequest request,
                            jakarta.servlet.http.HttpServletResponse response,Object handler) {
                        String prefix="/api/v1/merchant-organizations/"+organization+"/shipment-preparations/";
                        String path=request.getRequestURI();
                        if(!"POST".equals(request.getMethod()) || !path.startsWith(prefix) || !path.endsWith("/bookings"))return true;
                        synchronized(ReturnCompletionPostgresCases.this) {
                            if(eligibility!=null)return true;
                            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
                            var preparation=UUID.fromString(path.substring(prefix.length(),path.length()-"/bookings".length()));
                            facility=new JdbcTemplate(source).queryForObject("""
                                    SELECT p.facility_id FROM orders.organization_preparation p
                                    JOIN merchant.facility f ON f.id=p.facility_id AND f.organization_id=p.organization_id
                                    WHERE p.id=? AND p.organization_id=? AND p.state='DRAFT'
                                      AND f.code='RETURN-SOURCE' AND f.state='ACTIVE'
                                      AND EXISTS(SELECT FROM merchant.facility_command_receipt r WHERE r.target_id=f.id
                                          AND r.organization_id=f.organization_id AND r.operation='CREATE' AND r.actor_account_id=?)
                                    """,UUID.class,preparation,organization,owner);
                            assertNotNull(facility);
                            originalKey=UUID.fromString(request.getHeader("Idempotency-Key"));
                            var merchants=new com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces(source,true,"TEST");
                            var owners=new com.elogistic.backend.merchant.internal.infrastructure.JdbcShipmentNoticeRecipients(source,merchants,true,"TEST");
                            var requester=new BusinessReturnRequester(source,new JdbcCustomerRecipientEligibility(source),merchants,owners);
                            eligibility=new JdbcBusinessReturnEligibility(source,requester,organization,facility,originalKey,ownedV38::get);
                        }
                        return true;
                    }
                });
            }
        });
    }
    @Override void verifyReattemptCompletion(DataSource source,JdbcCourierAdmission courier,JdbcStationDeliveryRelease released,
            OperationalStaffAdmission ops,JdbcDeliveryAssignments assignments,UUID site,
            StationDeliveryRelease.Reference original,StationParcelReads.Label second) {
        // Return both exact members; the inherited ordinary case still exercises reattempt/POD.
        verifyRequestLookup(source,courier,released,original,second);
        assertSame(this.source,source);assertNotNull(eligibility);assertNotNull(originalKey);
        var jdbc=new JdbcTemplate(source);
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.organization_booking_receipt WHERE operation_key=? AND organization_id=? AND facility_id=? AND target_id=?",
                Integer.class,originalKey,organization,facility,second.shipmentId()));
        com.elogistic.backend.orders.internal.infrastructure.ReturnClaimPostgresCases.requireFresh(
                source,eligibility,second.shipmentId(),owner);
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt WHERE shipment_id=?",Integer.class,second.shipmentId()));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.handback_request_item WHERE shipment_id=?",Integer.class,second.shipmentId()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt WHERE shipment_id=?",Integer.class,second.shipmentId()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_evidence WHERE shipment_id=?",Integer.class,second.shipmentId()));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=? AND current_holder_kind='COURIER'",Integer.class,second.shipmentId()));
        prepareHandbacks(source,courier,released,site,original,second.shipmentId());
        completedBasis=true;
    }
    /** Read-only preparation before any new physical-operation grants or clock. */
    private void prepareHandbacks(DataSource source,JdbcCourierAdmission courier,JdbcStationDeliveryRelease released,
            UUID station,StationDeliveryRelease.Reference original,UUID shipment) {
        var jdbc=new JdbcTemplate(source);
        record Locator(UUID request,long revision,UUID parcel) {}
        var locators=jdbc.query("""
                SELECT h.id,h.revision,i.parcel_id FROM orders.handback_request h
                JOIN orders.handback_request_item i ON i.request_id=h.id
                WHERE i.shipment_id=? ORDER BY h.id,i.parcel_id
                """,(r,n)->new Locator(r.getObject(1,UUID.class),r.getLong(2),r.getObject(3,UUID.class)),shipment);
        assertEquals(2,locators.size());
        var requests=new com.elogistic.backend.orders.internal.infrastructure.JdbcFailedDelivery(source,"TEST",ownedV38::get);
        var prepared=new ArrayList<HandbackInput>();
        for(var locator:locators) {
            var selected=courier.execute("assignment-courier",UUID.randomUUID(),actor->released.withCurrent(
                    DeliveryAssignmentNativePostgresCases.releasedCourier(courier,actor),original,
                    new StationParcelReads.Binding(locator.parcel(),shipment),physical->{
                var resource=org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source);
                var revision=new com.elogistic.backend.orders.api.FailedDeliveryReads.Revision(locator.request(),locator.revision());
                var access=new com.elogistic.backend.orders.api.HandbackRequestReads.Access() {
                    public void requireCurrent(Object actual,com.elogistic.backend.orders.api.FailedDeliveryReads.Revision expected) {
                        assertSame(resource,actual);assertEquals(revision,expected);
                        courier.requireCurrent(actor,actual);physical.requireCurrent(actual);
                        physical.requireReleased(new StationParcelReads.Binding(locator.parcel(),shipment));
                    }
                    public void requireDesignation(Object actual,com.elogistic.backend.orders.api.HandbackRequestReads.Designation designated) {
                        requireCurrent(actual,designated.request());
                        assertEquals(station,designated.station().id());assertEquals(shipment,designated.shipmentId());
                        assertEquals(actor.actor().accountId(),designated.courierId());assertEquals(1,designated.items().size());
                        var item=designated.items().getFirst();assertEquals(locator.parcel(),item.release().binding().parcelId());
                        assertEquals(original.assignmentId(),item.release().assignment().id());
                        assertEquals(original.assignmentVersion(),item.release().assignment().version());
                    }
                };
                return requests.read(access,revision,view->{
                    view.requireCurrent(resource);
                    var current=assertInstanceOf(com.elogistic.backend.orders.api.HandbackRequestReads.Current.class,view.result());
                    var designated=current.designation();
                    assertEquals(revision,designated.request());assertEquals(station,designated.station().id());
                    assertEquals(shipment,designated.shipmentId());assertEquals(actor.actor().accountId(),designated.courierId());
                    assertEquals(1,designated.items().size());
                    var item=designated.items().getFirst();assertEquals(locator.parcel(),item.release().binding().parcelId());
                    assertEquals(original.assignmentId(),item.release().assignment().id());
                    assertEquals(original.assignmentVersion(),item.release().assignment().version());
                    assertEquals(3,item.history().version());
                    return new com.elogistic.backend.dispatch.api.CourierHandbacks.Selection(station,designated.station().version(),
                            revision.id(),revision.version(),List.of(new com.elogistic.backend.dispatch.api.CourierHandbacks.Parcel(
                            locator.parcel(),original.assignmentId(),original.assignmentVersion())));
                });
            }));
            prepared.add(new HandbackInput(selected,UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID()));
        }
        handbacks=List.copyOf(prepared);
        assertEquals(2,handbacks.stream().map(h->h.selected().requestId()).distinct().count());
        assertEquals(6,handbacks.stream().flatMap(h->java.util.stream.Stream.of(h.confirmationKey(),h.stationScanKey(),h.stationReceiptKey())).distinct().count());
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=? AND current_holder_kind='COURIER'",Integer.class,shipment));
        // This preparation creates no Courier confirmation, Station receipt, grant or physical movement.
    }
    /** Owner23e966b7: only existing actors, three exact-Station additions, original deadline.
     * Reuse production Spring composition; this still does not claim a final Return receipt. */
    void completeStationHandbacks(AdminOnboardingPostgresFixture fixture,CurrentLegCommandPostgresCases.Scope scope,
            UUID clerk,String clerkLogin,UUID driver,String driverLogin,String password,UUID station,
            List<StationParcelReads.Label> labels)throws Exception {
        assertTrue(completedBasis);assertEquals(2,handbacks.size());
        var until=scope.until().isBefore(java.time.Instant.now().plusSeconds(900))
                ?scope.until():java.time.Instant.now().plusSeconds(900);
        Runnable current=()->assertTrue(java.time.Instant.now().isBefore(until),"RETURN_ORIGINAL_REAL_DEADLINE");
        current.run();
        migrateReturn(fixture);
        current.run();
        var jdbc=new JdbcTemplate(source);
        var beforeVersions=jdbc.query("SELECT parcel_id,custody_version FROM dispatch.pilot_custody WHERE shipment_id=? AND current_holder_kind='COURIER'",
                (r,n)->Map.entry(r.getObject(1,UUID.class),r.getLong(2)),labels.getFirst().shipmentId()).stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey,Map.Entry::getValue));
        assertEquals(2,beforeVersions.size());
        var workforce=JdbcWorkforceCommands.forHandback(source,scope.administration(),fixture.protection());
        var assignments=com.elogistic.backend.dispatch.internal.infrastructure.JdbcWorkforceSiteAssignments.forHandback(source);
        var journal=java.nio.file.Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY")))
                .toAbsolutePath().normalize().resolve("return-handback-original.jsonl");
        assertTrue(java.nio.file.Files.isDirectory(journal.getParent()));
        assertFalse(java.nio.file.Files.isSymbolicLink(journal.getParent()));
        assertFalse(java.nio.file.Files.exists(journal));
        var inventory=jdbc.queryForList("SELECT id,account_id,site_id,permission,state,version FROM dispatch.operational_site_assignment WHERE account_id IN (?,?) ORDER BY id",clerk,driver);
        journal(journal,Map.of("operation","PREPARED","approval","23e966b7","deadline",until.toString(),
                "clerk",clerk,"courier",driver,"station",station,"existingGrants",inventory,"custodyVersions",beforeVersions,
                "commands",handbacks.stream().map(h->Map.of("station",h.selected().stationId(),
                        "stationVersion",h.selected().stationVersion(),"request",h.selected().requestId(),
                        "requestVersion",h.selected().requestVersion(),"parcels",h.selected().parcels(),
                        "courierConfirmationKey",h.confirmationKey(),"scanKey",h.stationScanKey(),
                        "stationReceiptKey",h.stationReceiptKey())).toList()),true);
        var added=new ArrayList<com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant>();
        try {
            for(var entry:List.of(Map.entry(driver,"DELIVERY_HANDBACK_CONFIRM"),
                    Map.entry(clerk,"STATION_HANDBACK_READ"),Map.entry(clerk,"STATION_HANDBACK_CONFIRM"))) {
                current.run();
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id=? AND site_id=? AND permission=? AND state='ACTIVE'",Integer.class,entry.getKey(),station,entry.getValue()));
                journal(journal,Map.of("operation","GRANT","actor",entry.getKey(),"site",station,"permission",entry.getValue(),"until",until.toString()),false);
                var grant=LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),entry.getKey(),station,
                        entry.getValue(),until,scope.administration(),workforce,assignments);
                added.add(grant);
                journal(journal,Map.of("operation","GRANTED","id",grant.id(),"version",grant.version()),false);
            }
            var enabled=new AtomicBoolean(true);
            var requests=new com.elogistic.backend.orders.internal.infrastructure.JdbcFailedDelivery(source,"TEST",enabled::get);
            var modes=new com.elogistic.backend.orders.internal.infrastructure.JdbcDeliveryRestrictionReads(source,true,
                    ()->Optional.of(new com.elogistic.backend.orders.api.DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1")));
            var booking=new com.elogistic.backend.workflow.internal.CourierHandbackRequests("TEST",
                    new com.elogistic.backend.dispatch.internal.infrastructure.JdbcHandbackStations(source,"TEST",enabled::get),
                    requests,(actor,binding,reject,verify)->modes.verifyMode(actor,binding,reject,verify)
                            ==com.elogistic.backend.orders.api.PendingCodBookings.Mode.NON_COD);
            try(var host=new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
                host.getEnvironment().setActiveProfiles("customer","identity","postgres","test");
                host.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("owned-return",Map.of(
                        "shipping.pilot.environment","TEST","customer.rollout","SANDBOX",
                        "identity.operations.environment","TEST","identity.operations.enabled","true",
                        "shipping.pilot.courier-failure-enabled","true","shipping.pilot.courier-handback-enabled","true",
                        "shipping.pilot.station-handback-enabled","true")));
                host.registerBean(DataSource.class,()->source);
                host.registerBean(com.elogistic.backend.orders.api.HandbackRequestReads.class,()->requests);
                host.registerBean(com.elogistic.backend.dispatch.api.CourierHandbacks.Booking.class,()->booking::requireNonCod);
                host.register(com.elogistic.backend.dispatch.internal.CourierHandbackConfiguration.class,
                        com.elogistic.backend.dispatch.internal.StationHandbackConfiguration.class);
                host.refresh();
                var courierCommands=host.getBean(com.elogistic.backend.dispatch.api.CourierHandbacks.class);
                var stationCommands=host.getBean(com.elogistic.backend.dispatch.api.StationHandbackInbox.class);
                var opsSessions=com.elogistic.backend.identity.internal.application.IdentitySessions.staff(
                        new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),
                        new ProtectedSessionCredentials(),(o,r,s,p)->{},java.time.Clock.systemUTC());
                var courierSessions=com.elogistic.backend.identity.internal.application.IdentitySessions.staff(
                        new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),
                        new ProtectedSessionCredentials(),(o,r,s,p)->{},java.time.Clock.systemUTC());
                try(var ops=opsSessions.loginIdentity(new com.elogistic.backend.identity.api.IdentitySessionCommands.Login(clerkLogin,password,UUID.randomUUID()));
                    var courier=courierSessions.loginIdentity(new com.elogistic.backend.identity.api.IdentitySessionCommands.Login(driverLogin,password,UUID.randomUUID()))) {
                    var opsAdmission=StationSortingCommandPostgresCases.admission(source,ops.access());
                    var courierAdmission=DeliveryAssignmentNativePostgresCases.admission(source,courier.access());
                    try {
                        for(var h:handbacks) {
                            current.run();
                            journal(journal,Map.of("operation","COURIER_CONFIRM","key",h.confirmationKey(),"request",h.selected().requestId()),false);
                            var confirmation=courierAdmission.execute("assignment-courier",UUID.randomUUID(),actor->courierCommands.confirm(
                                    DeliveryAssignmentNativePostgresCases.releasedCourier(courierAdmission,actor),h.selected(),h.confirmationKey()));
                            assertEquals(confirmation,courierAdmission.execute("assignment-courier",UUID.randomUUID(),actor->courierCommands.recover(
                                    DeliveryAssignmentNativePostgresCases.releasedCourier(courierAdmission,actor),h.selected(),h.confirmationKey())));
                            var selected=h.selected().parcels().getFirst();
                            assertEquals("COURIER",jdbc.queryForObject("SELECT current_holder_kind FROM dispatch.pilot_custody WHERE parcel_id=?",String.class,selected.parcelId()));
                            var label=labels.stream().filter(l->l.parcelId().equals(selected.parcelId())).findFirst().orElseThrow();
                            var scan=new com.elogistic.backend.dispatch.api.StationHandbackInbox.ScanLookup(h.selected().stationVersion(),
                                    confirmation.confirmationId(),label.shipmentId(),label.parcelId(),h.stationScanKey(),label.barcode());
                            current.run();journal(journal,Map.of("operation","STATION_SCAN","key",h.stationScanKey(),"confirmation",confirmation.confirmationId()),false);
                            var scanId=opsAdmission.execute("scoped-issued-ops",UUID.randomUUID(),actor->stationCommands.scan(
                                    DeliveryAssignmentNativePostgresCases.ops(opsAdmission,actor),station,scan));
                            assertEquals(scanId,opsAdmission.execute("scoped-issued-ops",UUID.randomUUID(),actor->stationCommands.recoverScan(
                                    DeliveryAssignmentNativePostgresCases.ops(opsAdmission,actor),station,scan)));
                            var input=new com.elogistic.backend.dispatch.api.StationHandbackInbox.ConfirmationLookup(
                                    h.selected().stationVersion(),confirmation.confirmationId(),label.shipmentId(),h.stationReceiptKey(),List.of(scanId),true);
                            current.run();journal(journal,Map.of("operation","STATION_CONFIRM","key",h.stationReceiptKey(),"confirmation",confirmation.confirmationId(),"scans",List.of(scanId)),false);
                            var receipt=opsAdmission.execute("scoped-issued-ops",UUID.randomUUID(),actor->stationCommands.confirm(
                                    DeliveryAssignmentNativePostgresCases.ops(opsAdmission,actor),station,input));
                            assertEquals(1,receipt.count());
                            assertEquals(receipt,opsAdmission.execute("scoped-issued-ops",UUID.randomUUID(),actor->stationCommands.recoverConfirmation(
                                    DeliveryAssignmentNativePostgresCases.ops(opsAdmission,actor),station,input)));
                            assertEquals("SITE",jdbc.queryForObject("SELECT current_holder_kind FROM dispatch.pilot_custody WHERE parcel_id=?",String.class,label.parcelId()));
                            assertEquals(beforeVersions.get(label.parcelId())+1,jdbc.queryForObject("SELECT custody_version FROM dispatch.pilot_custody WHERE parcel_id=?",Long.class,label.parcelId()));
                            journal(journal,Map.of("operation","STATION_RECEIPT","receipt",receipt.receipt(),"parcel",label.parcelId()),false);
                        }
                        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=? AND current_holder_kind='SITE'",Integer.class,labels.getFirst().shipmentId()));
                        var physical=new com.elogistic.backend.dispatch.internal.infrastructure.JdbcDestinationDeliveryFacts(source,true,"TEST");
                        var held=opsAdmission.execute("scoped-issued-ops",UUID.randomUUID(),actor->physical.list(
                                DeliveryAssignmentNativePostgresCases.ops(opsAdmission,actor),station,null,null,50,
                                view->view.page().items()));
                        for(var label:labels) {
                            var row=held.stream().filter(item->item.parcelId().equals(label.parcelId())).findFirst().orElseThrow();
                            assertTrue(row.nonDeliveryReceipt());assertNull(row.receiving());
                            assertEquals(beforeVersions.get(label.parcelId())+1,row.custodyVersion());
                        }
                        completedHandbacks=true;
                        requestReturn(journal,current,labels);
                        approveReturn(fixture,journal,current,until,clerk,station,labels);
                    } finally {
                        assertAll(()->logout(opsSessions,ops),()->logout(courierSessions,courier));
                        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE id IN (?,?) AND revoked_at IS NULL",Integer.class,ops.access().sessionId(),courier.access().sessionId()));
                        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.refresh_token WHERE session_id IN (?,?) AND revoked_at IS NULL",Integer.class,ops.access().sessionId(),courier.access().sessionId()));
                    }
                } finally {enabled.set(false);}
            }
            returned=ReturnReversePostgresCases.complete(fixture,source,scope,current,until,journal,
                    clerk,clerkLogin,driver,driverLogin,password,station,labels,approved,eligibility,
                    organization,facility,owner,Objects.requireNonNull(publishReverse));
        } finally {
            var checks=new ArrayList<org.junit.jupiter.api.function.Executable>();
            for(var grant:added) checks.add(()->{
                scope.administration().execute(scope.request(),grant.accountId(),actor->{
                    var plan=workforce.prepareScope(actor,UUID.randomUUID(),new com.elogistic.backend.identity.api.WorkforceCommands.ScopeMutation(
                            grant.accountId(),grant.version(),"REVOKE_SITE",null,grant.id(),null,null,null,"Owned Return cleanup23e966b7"));
                    return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(actor,plan),grant.version());
                });
                assertEquals("REVOKED",jdbc.queryForObject("SELECT state FROM dispatch.operational_site_assignment WHERE id=?",String.class,grant.id()));
                journal(journal,Map.of("operation","REVOKED","id",grant.id()),false);
            });
            assertAll(checks);
        }
    }
    private void migrateReturn(AdminOnboardingPostgresFixture fixture) throws Exception {
        var db=fixture.database();
        var base=db.flyway("latest").getConfiguration();
        var placeholders=new HashMap<>(base.getPlaceholders());placeholders.put("persistentTestDatabase",db.name());
        var schema=org.flywaydb.core.Flyway.configure().configuration(base).placeholders(placeholders)
                .locations("classpath:db/migration","classpath:remittance-workforce","classpath:cod-remittance-migration",
                        "classpath:persistent-admin-compatibility","classpath:persistent-exception-compatibility",
                        "classpath:persistent-reattempt-pod-compatibility","classpath:return-recipient-migration",
                        "classpath:return-reverse-compatibility","classpath:return-handover-compatibility")
                .target("103").load();
        assertEquals(3,schema.migrate().migrationsExecuted);schema.validate();
        ReturnRecipientSchemaPostgresCases.originCall(db,schema);
        assertTrue(Boolean.TRUE.equals(new JdbcTemplate(source).queryForObject("""
                SELECT has_function_privilege(pg_get_userbyid(nspowner),
                  'merchant.application_origin_admitted(uuid)','EXECUTE')
                FROM pg_namespace WHERE nspname='dispatch'
                """,Boolean.class)),"RETURN_MERCHANT_ORIGIN_PREDICATE_ACL_REQUIRED");
    }
    private void approveReturn(AdminOnboardingPostgresFixture fixture,java.nio.file.Path journal,Runnable current,
            java.time.Instant until,UUID planner,UUID station,List<StationParcelReads.Label> labels)throws Exception {
        current.run();assertNotNull(requested);assertNull(approved);
        var credentials=S003CustomerBrowserRuntime.operationsStaffControlCredentials();
        UUID decider;
        try(var connection=fixture.database().migrationConnection();var role=connection.createStatement()) {
            role.execute("SET ROLE "+fixture.database().owner());
            try(var query=connection.prepareStatement("SELECT account_id FROM identity.local_staff_principal WHERE exact_email=? AND purpose='OPERATIONS' AND environment='TEST' AND state='ACTIVE'")) {
                query.setString(1,credentials.login());try(var rows=query.executeQuery()) {
                    assertTrue(rows.next());decider=rows.getObject(1,UUID.class);assertFalse(rows.next());
                }
            }
        }
        assertNotEquals(owner,decider);assertNotEquals(planner,decider);
        var sessions=com.elogistic.backend.identity.internal.application.IdentitySessions.staff(
                new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),
                (o,r,s,p)->{},java.time.Clock.systemUTC());
        UUID duty=UUID.randomUUID();boolean assigned=false;
        var command=new com.elogistic.backend.orders.api.ReturnApprovals.Command(requested.request(),UUID.randomUUID());
        try(var login=sessions.loginIdentity(new com.elogistic.backend.identity.api.IdentitySessionCommands.Login(
                credentials.login(),credentials.password(),UUID.randomUUID()))) {
            try {
                assertEquals(decider,login.access().accountId());
                var identity=StationSortingCommandPostgresCases.admission(source,login.access());
                var commands=new com.elogistic.backend.orders.internal.infrastructure.JdbcReturnApprovals(source,"TEST",ownedV38::get);
                var workflow=new com.elogistic.backend.workflow.internal.StationReturnApprovalWorkflow(source,identity,
                        new com.elogistic.backend.orders.internal.infrastructure.JdbcRequestedReturns(source,"TEST",ownedV38::get),
                        commands,eligibility,(actor,site)->com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationHandbackRecovery
                                .currentReturns(source,ownedV38::get,actor,site));
                var session=new com.elogistic.backend.identity.api.staff.StaffRequestContext.Request(UUID.randomUUID(),"scoped-issued-ops");
                assertThrows(RuntimeException.class,()->workflow.receipt(session,station,command));
                assertThrows(RuntimeException.class,()->workflow.current(session,station,command.request()));
                journal(journal,Map.of("operation","RETURN_DUTY_PREPARED","id",duty,"decider",decider,
                        "planner",planner,"request",requested.request().id(),"version",1,"until",until.toString()),false);
                current.run();
                try(var connection=fixture.database().migrationConnection();var role=connection.createStatement()) {
                    role.execute("SET ROLE "+fixture.database().owner());
                    try(var insert=connection.prepareStatement("""
                            INSERT INTO identity.return_decision_assignment(id,version,realm_id,actor_id,action_id,
                              action_revision,permission,valid_from,valid_until)
                            SELECT ?,1,e.realm_id,?,?,1,'ORDER_RETURN_DECIDE',clock_timestamp(),?
                            FROM identity.local_admin_environment e WHERE e.singleton AND e.state='ACTIVE'
                            """)) {
                        insert.setObject(1,duty);insert.setObject(2,decider);insert.setObject(3,requested.request().id());
                        insert.setTimestamp(4,java.sql.Timestamp.from(until));assertEquals(1,insert.executeUpdate());assigned=true;
                    }
                }
                journal(journal,Map.of("operation","RETURN_APPROVAL_PREPARED","key",command.originalKey(),"request",requested.request().id(),"version",1),false);
                assertTrue(workflow.current(session,station,command.request()).isEmpty());
                current.run();approved=workflow.approve(session,station,command);
                assertEquals(2,approved.authorization().version());
                assertEquals(approved,workflow.receipt(session,station,command).orElseThrow());
                assertEquals(approved,workflow.current(session,station,command.request()).orElseThrow());
                assertThrows(RuntimeException.class,()->workflow.current(session,UUID.randomUUID(),command.request()));
                assertThrows(RuntimeException.class,()->workflow.receipt(session,UUID.randomUUID(),command));
                var jdbc=new JdbcTemplate(source);
                assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_item i JOIN orders.shipment_action_revision a ON a.revision_id=i.revision_id WHERE a.action_id=? AND a.revision=2 AND a.decision='APPROVED'",Integer.class,requested.request().id()));
                assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=? AND current_holder_kind='SITE'",Integer.class,labels.getFirst().shipmentId()));
                journal(journal,Map.of("operation","RETURN_APPROVED","action",approved.authorization().id(),
                        "version",approved.authorization().version(),"receipt",approved.receiptId()),false);
            } finally {
                try {if(assigned)try(var connection=fixture.database().migrationConnection();var role=connection.createStatement()) {
                    role.execute("SET ROLE "+fixture.database().owner());
                    try(var revoke=connection.prepareStatement("UPDATE identity.return_decision_assignment SET revoked_at=clock_timestamp() WHERE id=? AND revoked_at IS NULL")) {
                        revoke.setObject(1,duty);assertEquals(1,revoke.executeUpdate());
                    }
                    try(var verify=connection.prepareStatement("SELECT count(*) FROM identity.return_decision_assignment WHERE id=? AND revoked_at IS NULL")) {
                        verify.setObject(1,duty);try(var rows=verify.executeQuery()){assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
                    }
                    journal(journal,Map.of("operation","RETURN_DUTY_REVOKED","id",duty),false);
                }} finally {
                    logout(sessions,login);
                    var jdbc=new JdbcTemplate(source);
                    assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE id=? AND revoked_at IS NULL",Integer.class,login.access().sessionId()));
                    assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.refresh_token WHERE session_id=? AND revoked_at IS NULL",Integer.class,login.access().sessionId()));
                }
            }
        }
    }
    private void requestReturn(java.nio.file.Path journal,Runnable current,List<StationParcelReads.Label> labels)throws Exception {
        current.run();assertTrue(completedHandbacks);assertNull(requested);
        var jdbc=new JdbcTemplate(source);
        var store=new JdbcIdentitySessionStore(source,IdentitySessionStorage.CUSTOMER);
        var sessions=com.elogistic.backend.identity.internal.application.IdentitySessions.customer(store,
                new ProtectedSessionCredentials(),(o,r,s,p)->{},java.time.Clock.systemUTC());
        var credentials=S003CustomerBrowserRuntime.operationsCustomerControlCredentials();
        try(var login=sessions.loginIdentity(new com.elogistic.backend.identity.api.IdentitySessionCommands.Login(
                credentials.login(),credentials.password(),UUID.randomUUID()))) {
            try {
                assertEquals(owner,login.access().accountId());
                var admitted=new com.elogistic.backend.identity.internal.application.CustomerAdmissions(store,token->{
                    assertEquals("return-source-customer",token);
                    var grant=login.access();return new com.elogistic.backend.identity.internal.application.port.CustomerAccessVerifier.Claim(
                            grant.sessionId(),grant.accountId(),grant.authVersion(),grant.issuedAt(),grant.expiresAt());
                },(request,session)->assertEquals(login.access().sessionId(),session),java.time.Clock.systemUTC());
                var commands=new com.elogistic.backend.orders.internal.infrastructure.JdbcCustomerReturnRequests(source,"TEST",ownedV38::get,
                        new com.elogistic.backend.dispatch.internal.infrastructure.JdbcReturnDropOffOrigins(source,ownedV38::get));
                var workflow=new com.elogistic.backend.workflow.internal.CustomerReturnWorkflow(source,admitted,
                        new com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces(source,true,"TEST"),commands);
                var session=new com.elogistic.backend.identity.api.customer.CustomerRequestContext.Request(UUID.randomUUID(),"return-source-customer");
                var selected=new com.elogistic.backend.orders.api.CustomerReturnRequests.Selection(labels.getFirst().shipmentId(),
                        labels.stream().map(StationParcelReads.Label::parcelId).toList());
                assertThrows(IllegalStateException.class,()->workflow.preview(session,organization,facility,
                        new com.elogistic.backend.orders.api.CustomerReturnRequests.Selection(selected.shipment(),List.of(selected.parcels().getFirst(),UUID.randomUUID()))));
                assertEquals(selected,workflow.preview(session,organization,facility,selected));
                var command=new com.elogistic.backend.orders.api.CustomerReturnRequests.Command(selected.shipment(),selected.parcels(),UUID.randomUUID());
                journal(journal,Map.of("operation","RETURN_REQUEST_PREPARED","key",command.originalKey(),
                        "shipment",command.shipment(),"parcels",command.parcels(),"organization",organization,"facility",facility),false);
                current.run();
                requested=workflow.request(session,organization,facility,command);
                assertEquals(requested,workflow.receipt(session,organization,facility,command).orElseThrow());
                assertEquals(1,requested.request().version());
                assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_item i JOIN orders.shipment_action_revision a ON a.revision_id=i.revision_id WHERE a.action_id=? AND a.kind='RETURN' AND a.decision='REQUESTED' AND a.revision=1",Integer.class,requested.request().id()));
                journal(journal,Map.of("operation","RETURN_REQUESTED","action",requested.request().id(),
                        "version",requested.request().version(),"receipt",requested.receiptId()),false);
            } finally {
                logout(sessions,login);
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.customer_auth_session WHERE id=? AND revoked_at IS NULL",Integer.class,login.access().sessionId()));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.customer_refresh_token WHERE session_id=? AND revoked_at IS NULL",Integer.class,login.access().sessionId()));
            }
        }
    }
    static void logout(com.elogistic.backend.identity.api.IdentitySessionCommands sessions,
            com.elogistic.backend.identity.api.IdentitySessionCommands.Result login) {
        byte[] refresh=login.refreshToken();
        try(var token=new com.elogistic.backend.identity.api.IdentitySessionCommands.Token(refresh,UUID.randomUUID())) {
            sessions.logoutIdentity(token);
        } finally {Arrays.fill(refresh,(byte)0);}
    }
    static void journal(java.nio.file.Path path,Map<String,?> record,boolean create)throws Exception {
        var options=create?new java.nio.file.StandardOpenOption[]{java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE}
                :new java.nio.file.StandardOpenOption[]{java.nio.file.StandardOpenOption.APPEND,java.nio.file.StandardOpenOption.WRITE};
        byte[] bytes=(tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(record)+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try(var file=java.nio.channels.FileChannel.open(path,options)) {
            var buffer=java.nio.ByteBuffer.wrap(bytes);while(buffer.hasRemaining())file.write(buffer);file.force(true);
        }
    }
    void requireCompletedBasis(){assertTrue(completedBasis,"Genuine pre-Booking coverage, Release and both independent failures/Handback Requests are required");assertTrue(completedHandbacks,"Genuine Courier confirmation and Station receipts required");assertNotNull(requested,"Current authorized Customer must request Return; no seeded decision");assertNotNull(approved,"Independent current case duty and genuine approval required");assertTrue(returned,"Genuine reverse transport and two-party Return receipt required");}
    @Override public void close(){ownedV38.set(false);if(priorMode==null)System.clearProperty("test.return-source");else System.setProperty("test.return-source",priorMode);}
}
