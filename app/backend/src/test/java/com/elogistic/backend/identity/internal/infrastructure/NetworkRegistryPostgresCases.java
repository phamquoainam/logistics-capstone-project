package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.ReviewedMigrationBaseline;
import com.elogistic.backend.dispatch.api.CarrierNetworkCommands;
import com.elogistic.backend.merchant.api.CoverageAdministration;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcCoverageAdministration;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCarrierNetworkCommands;
import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCarrierNetworkReads;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.CurrentSessionAdmission;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Genuine protected Admin and canonical registry mutations, with no seed/fake business facts. */
final class NetworkRegistryPostgresCases {
    private final PostgreSQLContainer container;
    private final ReleasedCompletionCohortConsumer completionConsumer;
    private final CourierNativeHttpsPreparation finalDevice;
    @FunctionalInterface interface FinanceContinuation {
        void accept(FinanceContext original) throws Exception;
    }
    record FinanceContext(AdminOnboardingPostgresFixture fixture,javax.sql.DataSource source,
            com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage coverage,
            NativeCodCohortProof.Original booking,CourierNativeHttpsPreparation prepared,
            Instant realEnd,
            com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.CommittedRemittance remittance,
            CurrentLegCommandPostgresCases.Scope workforce,
            com.elogistic.backend.finance.internal.infrastructure.EFinanceBusinessClockPostgresCases.Basis clock) {
        @Override public String toString(){return "FinanceContext[redacted]";}
    }
    private final FinanceContinuation financeContinuation;

    NetworkRegistryPostgresCases(PostgreSQLContainer container){this(container,ReleasedCompletionCohortConsumer.DEFAULT);}
    NetworkRegistryPostgresCases(PostgreSQLContainer container,ReleasedCompletionCohortConsumer completionConsumer){
        this(container,completionConsumer,null);
    }
    NetworkRegistryPostgresCases(PostgreSQLContainer container,ReleasedCompletionCohortConsumer completionConsumer,
                                 CourierNativeHttpsPreparation finalDevice){
        this(container,completionConsumer,finalDevice,null);
    }
    NetworkRegistryPostgresCases(PostgreSQLContainer container,ReleasedCompletionCohortConsumer completionConsumer,
            CourierNativeHttpsPreparation finalDevice,FinanceContinuation financeContinuation){
        this.financeContinuation=financeContinuation;
        this.finalDevice=finalDevice;
        this.container=container;this.completionConsumer=Objects.requireNonNull(completionConsumer);
    }
    /** Only the versioned slot is test configuration. Network and Booking use owning commands. */
    void pickupBookings() throws Exception { pickupBookings(false); }

    void pickupBookingBrowser() throws Exception { pickupBookings(true); }

    private void pickupBookings(boolean browser) throws Exception { bookings(browser,false); }
    void roadBookings() throws Exception { bookings(false,true); }
    void pickupRevocation() throws Exception { bookings(false,true,true); }

    private void bookings(boolean browser,boolean road) throws Exception {
        bookings(browser,road,false);
    }

    private void bookings(boolean browser,boolean road,boolean revocation) throws Exception {
        boolean recovery=road && (revocation || "true".equals(System.getenv("ARGOPOST_PICKUP_RECOVERY_TEST")));
        if (revocation) assertTrue(recovery);
        boolean physical=road && ("true".equals(System.getenv("ARGOPOST_ROAD_FLOW_TEST")) || recovery);
        var realm = UUID.randomUUID();
        var password = PostgresTestcontainersSupport.password();
        try (var fixture = new AdminOnboardingPostgresFixture(container,realm,!physical)) {
            var db = fixture.database();
            db.flyway("latest",realm).migrate();
            fixture.staffOperator();
            org.flywaydb.core.Flyway continuous = null;
            if (road) {
                var calendar = ReturnRecipientSchemaPostgresCases.roadServices(db,db.flyway("latest",realm));
                var integration = org.flywaydb.core.Flyway.configure().configuration(calendar.getConfiguration())
                        .target("121").load();
                assertEquals(2, integration.migrate().migrationsExecuted);
                integration.validate();
                assertEquals(0, integration.migrate().migrationsExecuted);
                if (revocation) {
                    var forward=org.flywaydb.core.Flyway.configure().configuration(integration.getConfiguration())
                            .target("127").load();
                    assertEquals(1,forward.migrate().migrationsExecuted);
                    forward.validate();
                    assertEquals(0,forward.migrate().migrationsExecuted);
                }
                if (!physical) {
                    var config=integration.getConfiguration();
                    var locations=new ArrayList<>(Arrays.asList(config.getLocations()));
                    locations.add(new org.flywaydb.core.api.Location("classpath:continuous-operations-test"));
                    continuous=org.flywaydb.core.Flyway.configure().configuration(config)
                            .locations(locations.toArray(org.flywaydb.core.api.Location[]::new)).target("122").load();
                }
            }
            var source = new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
            var jdbc = new JdbcTemplate(source);
            if (road) {
                assertTrue(jdbc.queryForObject("""
                        SELECT has_function_privilege('dispatch.shipment_movements(uuid[])','EXECUTE')
                         AND NOT has_table_privilege('dispatch.station_handback_receipt','SELECT')
                         AND NOT has_table_privilege('dispatch.return_handover_receipt','SELECT')
                         AND NOT EXISTS (SELECT FROM pg_proc p, aclexplode(p.proacl) e
                              WHERE p.oid='dispatch.shipment_movements(uuid[])'::regprocedure AND e.grantee=0)
                        """, Boolean.class));
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM dispatch.shipment_movements(ARRAY[gen_random_uuid()])", Integer.class));
                assertThrows(org.springframework.dao.DataAccessException.class, () ->
                        jdbc.queryForList("SELECT * FROM dispatch.shipment_movements(array_fill(gen_random_uuid(),ARRAY[101]))"));
            }
            if (physical) {
                try(var pending=fixture.pendingToken(fixture.rootAccount())) {
                    byte[] raw=pending.token();
                    try { new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true)
                        .accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID()); }
                    finally { java.util.Arrays.fill(raw,(byte)0); }
                }
                fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Isolated road flow test"));
            }
            var operator = fixture.admin(Set.of(AdminReadContext.ENTRY, AdminReadContext.NETWORK,
                    AdminReadContext.NETWORK_WRITE),password);
            var policy = new AdminSessionPolicy(source,true,"TEST");
            var sessions = new IdentitySessions(new JdbcIdentitySessionStore(source,policy),
                    new ProtectedSessionCredentials(),(op,id,session,present) -> {},Clock.systemUTC());
            var username = jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,operator);
            var slot = UUID.randomUUID();
            try (var login = sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))) {
                var access = login.access();
                var request = UUID.randomUUID();
                var claim = new CurrentSessionAdmission.Context(access.sessionId(),access.accountId(),
                        access.authVersion(),access.issuedAt(),access.expiresAt());
                CurrentSessionAdmission admission = (op,id) -> {
                    if (op!=CurrentSessionAdmission.Operation.CURRENT_SESSION || !request.equals(id))
                        throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
                    return claim;
                };
                var authority = new JdbcAdminCommandAdmission(source,admission,policy,Clock.systemUTC(),true);
                var registry = new JdbcCarrierNetworkCommands(source,authority,true);
                var from = Instant.now().plusSeconds(5).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                if (road) {
                    var hours=new LinkedHashMap<String,List<String>>();
                    for (String day:List.of("MON","TUE","WED","THU","FRI","SAT","SUN"))
                        hours.put(day,List.of(recovery ? "00:00-23:59" : "08:00-18:00"));
                    var sites=new LinkedHashMap<String,UUID>();
                    for (String area:List.of("A1","A2","A3")) {
                        var name=area.equals("A1")?"Ben Nam - An Phu":area.equals("A3")?"Cho Moi - An Phu":"Dong Cang - Binh Hai";
                        var config=new CarrierNetworkCommands.SiteConfiguration(name,"Synthetic counter "+name,
                                "SIM-"+area,null,null,"Asia/Ho_Chi_Minh",hours,
                                List.of("SITE_READ","STATION_INTAKE","LINEHAUL_RECEIVING"),"ACTIVE",from,null);
                        var created=authority.executeNetwork(request,c->registry.createSite(c,UUID.randomUUID(),
                                new CarrierNetworkCommands.SiteInput("SIM-DROP-"+area,"STATION",config),"Isolated service counter"));
                        sites.put(area,created.targetId());
                    }
                    var coverage=new JdbcCoverageAdministration(source,authority,true);
                    var active=from.plusSeconds(2);
                    for (String service:List.of("ROAD_STANDARD","ROAD_ECO","ROAD_EXPRESS")) {
                        for (String target:List.of("A2","A3")) for(String origin:List.of("A1",target)) {
                            var destination=origin.equals("A1")?target:"A1";
                            var link=authority.executeNetwork(request,c->registry.createLink(c,UUID.randomUUID(),
                                    new CarrierNetworkCommands.LinkInput(sites.get(origin),sites.get(destination),service,
                                            "ARGO-SIM-COVERAGE-1","SIM-"+origin,"SIM-DROP-"+origin,from.plusSeconds(1),null),
                                    "Directed counter link for isolated service test"));
                            var config=new CoverageAdministration.Configuration("ARGO-SIM-COVERAGE-1",service,
                                    "SIM-"+origin,"SIM-"+destination,sites.get(origin),sites.get(destination),link.targetId(),active,null);
                            var draft=authority.executeNetwork(request,c->coverage.create(c,UUID.randomUUID(),config,"Isolated service coverage"));
                            authority.executeNetwork(request,c->coverage.publish(c,UUID.randomUUID(),draft.targetId(),1,"Verified service route"));
                        }
                    }
                    var day=active.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate().plusDays(2);
                    var deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
                    while(networkTime(jdbc).isBefore(active)) {
                        assertTrue(System.nanoTime()<deadline,"Service routes not effective");
                        Thread.sleep(50);
                    }
                    com.elogistic.backend.workflow.internal.PickupCalendarPostgresCases.openRoadSlots(
                            source,authority,request,sites.get("A1"),day,physical ? 9 : 8);
                    if (!physical) com.elogistic.backend.workflow.internal.PickupCalendarPostgresCases.verify(
                            source,authority,request,sites.get("A1"));
                    if (!physical && Boolean.getBoolean("test.pickup.calendar.https")) {
                        var reader=fixture.admin(Set.of(AdminReadContext.ENTRY,AdminReadContext.NETWORK),password);
                        NetworkHttpsRuntime.run(source,fixture,password,operator,reader,null,sites.get("A1"));
                    }
                    if (continuous!=null) com.elogistic.backend.workflow.internal.PickupCalendarPostgresCases
                            .continuousDay(source,authority,request,sites.get("A1"),day.plusDays(4),continuous);
                } else {
                    var station = authority.executeNetwork(request,c -> registry.createSite(c,UUID.randomUUID(),
                            new CarrierNetworkCommands.SiteInput("SIM-DROP-A1","STATION",
                            site("Pickup Station","SIM-A1","ACTIVE",from,true)),"Pickup origin station"));
                    var hub = authority.executeNetwork(request,c -> registry.createSite(c,UUID.randomUUID(),
                            new CarrierNetworkCommands.SiteInput("PICKUP-HUB-A2","HUB",
                            site("Pickup Hub","SIM-A2","ACTIVE",from,false)),"Pickup destination hub"));
                    var link = authority.executeNetwork(request,c -> registry.createLink(c,UUID.randomUUID(),
                            new CarrierNetworkCommands.LinkInput(station.targetId(),hub.targetId(),"ROAD_STANDARD",
                                    "ARGO-SIM-COVERAGE-1","SIM-A1","SIM-DROP-A1",from.plusSeconds(1),null),
                            "Pickup coverage link"));
                    var coverage = new JdbcCoverageAdministration(source,authority,true);
                    var active = from.plusSeconds(2);
                    var draft = authority.executeNetwork(request,c -> coverage.create(c,UUID.randomUUID(),
                            new CoverageAdministration.Configuration("ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A1",
                                    "SIM-A2",station.targetId(),hub.targetId(),link.targetId(),active,null),
                            "Pickup service coverage"));
                    authority.executeNetwork(request,c -> coverage.publish(c,UUID.randomUUID(),draft.targetId(),1,
                            "Published pickup coverage"));
                    var zone = ZoneId.of("Asia/Ho_Chi_Minh");
                    var monday = active.atZone(zone).toLocalDate()
                            .with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.MONDAY));
                    // Keep the two-slot capacity boundary fixture separate from the Web schedule.
                    int[] hours = browser ? new int[]{8,10,13,15} : new int[]{9,10};
                    for (int hour : hours) {
                        var start = monday.atTime(hour,0).atZone(zone).toInstant();
                        var end = start.plusSeconds(browser ? 7200 : 3600);
                        var id = hour == hours[0] ? slot : UUID.randomUUID();
                        db.ownerExecute("INSERT INTO merchant.pickup_slot_revision VALUES ('"+id+"',1,'TEST',"
                                +"'ARGO-SIM-COVERAGE-1','SIM-A1','ROAD_STANDARD','"+station.targetId()+"',1,"
                                +"'Asia/Ho_Chi_Minh','"+start+"','"+end+"','"+active+"',NULL,"+(browser ? 10 : 2)+")");
                    }
                    // A superseded offer must disappear even when its replacement moved to a different area.
                    var retired = UUID.randomUUID();
                    db.ownerExecute("INSERT INTO merchant.pickup_slot_revision SELECT '"+retired+"',1,environment,"
                            +"dataset_version,area_code,service_code,station_id,station_version,zone_id,starts_at,ends_at,"
                            +"effective_from,effective_to,capacity FROM merchant.pickup_slot_revision WHERE slot_id='"+slot+"';"
                            +"INSERT INTO merchant.pickup_slot_revision SELECT '"+retired+"',2,environment,dataset_version,"
                            +"'SIM-A2',service_code,station_id,station_version,zone_id,starts_at,ends_at,effective_from,"
                            +"effective_to,capacity FROM merchant.pickup_slot_revision WHERE slot_id='"+slot+"'");
                    var deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
                    while (networkTime(jdbc).isBefore(active)) {
                        assertTrue(System.nanoTime()<deadline,"Coverage not effective");
                        Thread.sleep(50);
                    }
                }
            }
            var staff = physical && !recovery
                    ? LinehaulSourceOrderingPostgresCases.staffRoad(fixture,source,password,password,false) : null;
            S003CustomerBrowserRuntime.registerVerifiedOperationsCustomer(source);
            var customer = jdbc.queryForObject("SELECT account_id FROM identity.customer_identifier "
                    +"WHERE exact_email='customer@example.invalid' AND status='ACTIVE'",UUID.class);
            if (browser) {
                S003CustomerBrowserRuntime.runPickupBooking(source, slot);
                return;
            }
            var trackingChecks=new java.util.ArrayList<Runnable>();
            var roadOrgs=new java.util.ArrayList<UUID>();
            for(String code:road?List.of("ROAD_ECO","ROAD_EXPRESS"):List.of("ROAD_STANDARD")) {
                var org = UUID.randomUUID();
                if(road) roadOrgs.add(org);
                var name=road ? (code.equals("ROAD_ECO")?"An Phu Trading TEST":"Binh Hai Goods TEST") : "Synthetic Pickup organization";
                db.ownerExecute("SET argopost.operator_environment='TEST';SELECT merchant.configure_local_workspace('"
                        +UUID.randomUUID()+"','PROVISION','"+org+"','"+name+"','"+customer
                        +"','OWNER',ARRAY['dashboard.read','shipment.draft.read','shipment.draft.write','shipment.quote',"
                        +"'shipment.book','shipment.finance.read'],'Isolated Booking regression');"
                        +"SELECT pricing.configure_local_business_contract('"+UUID.randomUUID()+"','"+org
                        +"','ACTIVATE',0,'Isolated Pickup contract')");
                if (road) {
                    trackingChecks.add(com.elogistic.backend.workflow.internal.PickupBookingPostgresCases.verifyRoad(source,customer,org,slot,code,()->
                        db.ownerExecute("INSERT INTO pricing.organization_contract_service SELECT c.id,c.version,c.organization_id,t.service_code,t.version,"
                            +"transaction_timestamp(),transaction_timestamp()+interval '1 day' FROM pricing.organization_pilot_contract c "
                            +"CROSS JOIN pricing.pilot_tariff_version t WHERE c.organization_id='"+org+"' AND c.state='ACTIVE' "
                            +"AND t.service_code IN ('ROAD_ECO','ROAD_EXPRESS')")));
                } else com.elogistic.backend.workflow.internal.PickupBookingPostgresCases.verify(source,customer,org,slot);
            }
            if (recovery) {
                LinehaulSourceOrderingPostgresCases.pickupRecovery(fixture,source,password,customer,roadOrgs.getFirst(),revocation);
            } else if (physical && LinehaulSourceOrderingPostgresCases.roadFlow(fixture,source,password,staff)==4) {
                trackingChecks.forEach(Runnable::run);
                System.out.println("ROAD_FLOW_POD=8 TRACKING=4 NOTICE=4");
            }
            if(road && !recovery) com.elogistic.backend.workflow.internal.PickupBookingPostgresCases.roadPickup(source,customer,roadOrgs);
            if (continuous != null) {
                UnifiedCodPostgresCases.migrate(db,continuous);
                com.elogistic.backend.workflow.internal.PickupBookingPostgresCases.unifiedCod(source,customer,roadOrgs);
                UnifiedCodPostgresCases.cancelDropOff(source,customer,db.name());
            }
        }
    }

    void mutationsAreVersionedAtomicAndReplaySafe()throws Exception{
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var f=new AdminOnboardingPostgresFixture(container,realm)){
            var db=f.database();db.flyway("latest",realm).migrate();f.staffOperator();
            var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);
            UUID actor=f.admin(Set.of(AdminReadContext.ENTRY,AdminReadContext.NETWORK,AdminReadContext.NETWORK_WRITE),password);
            var policy=new AdminSessionPolicy(source,true,"TEST");var sessions=new IdentitySessions(new JdbcIdentitySessionStore(source,policy),new ProtectedSessionCredentials(),(op,request,session,present)->{},Clock.systemUTC());
            String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,actor);
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                var a=login.access();UUID request=UUID.randomUUID();var claim=new CurrentSessionAdmission.Context(a.sessionId(),a.accountId(),a.authVersion(),a.issuedAt(),a.expiresAt());
                CurrentSessionAdmission requests=(operation,id)->{if(operation!=CurrentSessionAdmission.Operation.CURRENT_SESSION||!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return claim;};
                var authority=new JdbcAdminCommandAdmission(source,requests,policy,Clock.systemUTC(),true);var registry=new JdbcCarrierNetworkCommands(source,authority,true);
                Instant start=Instant.now().plusSeconds(60);UUID key=UUID.randomUUID();var station=new CarrierNetworkCommands.SiteInput("SIM-DROP-A1","STATION",site("Station A1","SIM-A1","ACTIVE",start,true));
                var created=authority.executeNetwork(request,c->registry.createSite(c,key,station,"Owned runtime registry station"));assertEquals(1,created.committedVersion());assertFalse(created.replayed());
                assertTrue(authority.executeNetwork(request,c->registry.createSite(c,key,station,"Owned runtime registry station")).replayed());
                // Reject out-of-range values before the DB numeric scale can round them onto a valid boundary.
                for(var coordinates:List.of(new String[]{"90.0000001","0"},new String[]{"0","180.0000001"},new String[]{"-90.0000001","0"})){
                    var base=station.configuration();var invalid=new CarrierNetworkCommands.SiteConfiguration(base.name(),base.locationText(),base.areaCode(),new java.math.BigDecimal(coordinates[0]),new java.math.BigDecimal(coordinates[1]),base.timezone(),base.operatingHours(),base.capabilities(),base.state(),base.effectiveFrom(),base.effectiveTo());
                    assertEquals(CarrierNetworkCommands.Code.VALIDATION_FAILED,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.createSite(c,UUID.randomUUID(),new CarrierNetworkCommands.SiteInput("OUT-OF-RANGE","STATION",invalid),"Owned exact coordinate boundary denial"))).code());
                }
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.carrier_site WHERE code='OUT-OF-RANGE'",Integer.class));

                assertEquals(CarrierNetworkCommands.Code.IDEMPOTENCY_CONFLICT,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.createSite(c,key,station,"Different canonical payload"))).code());
                assertEquals(CarrierNetworkCommands.Code.STATE_CONFLICT,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.createSite(c,UUID.randomUUID(),station,"Owned duplicate code denied"))).code());
                var inactive=site("Station A1","SIM-A1","INACTIVE",start.plusSeconds(30),true);
                assertEquals(CarrierNetworkCommands.Code.PRECONDITION_STALE,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.reviseSite(c,UUID.randomUUID(),created.targetId(),2,inactive,"Owned stale version denied"))).code());
                assertEquals(2,authority.executeNetwork(request,c->registry.reviseSite(c,UUID.randomUUID(),created.targetId(),1,inactive,"Owned scheduled site inactive")).committedVersion());
                var hub=authority.executeNetwork(request,c->registry.createSite(c,UUID.randomUUID(),new CarrierNetworkCommands.SiteInput("TEST-HUB-B1","HUB",site("Hub B1","SIM-B1","ACTIVE",start,false)),"Owned runtime registry Hub"));
                var link=new CarrierNetworkCommands.LinkInput(created.targetId(),hub.targetId(),"ROAD_STANDARD","ARGO-SIM-COVERAGE-1","SIM-A1","SIM-DROP-A1",start.plusSeconds(60),null);
                assertEquals(CarrierNetworkCommands.Code.STATE_CONFLICT,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.createLink(c,UUID.randomUUID(),link,"Owned inactive endpoint denied"))).code());
                assertEquals(3,authority.executeNetwork(request,c->registry.reviseSite(c,UUID.randomUUID(),created.targetId(),2,site("Station A1","SIM-A1","ACTIVE",start.plusSeconds(90),true),"Owned effective reactivation")).committedVersion());
                UUID linkKey=UUID.randomUUID();var activeLink=new CarrierNetworkCommands.LinkInput(created.targetId(),hub.targetId(),"ROAD_STANDARD","ARGO-SIM-COVERAGE-1","SIM-A1","SIM-DROP-A1",start.plusSeconds(120),null);
                var linked=authority.executeNetwork(request,c->registry.createLink(c,linkKey,activeLink,"Owned directed Station to Hub"));assertFalse(linked.replayed());
                assertTrue(authority.executeNetwork(request,c->registry.createLink(c,linkKey,activeLink,"Owned directed Station to Hub")).replayed());
                var adminReads = new JdbcAdminAdmission(source, requests, () -> request, policy, Clock.systemUTC());
                verifyNetworkEffectiveTime(source, adminReads, created.targetId(), linked.targetId(), start);
                stationNetworkProjection(source,created.targetId(),hub.targetId(),linked.targetId(),start.plusSeconds(180));
                var reverse=new CarrierNetworkCommands.LinkInput(hub.targetId(),created.targetId(),"ROAD_STANDARD","ARGO-SIM-COVERAGE-1","SIM-B1","SIM-DROP-B1",start.plusSeconds(150),null);
                assertEquals(1,authority.executeNetwork(request,c->registry.createLink(c,UUID.randomUUID(),reverse,"Owned mapped Hub origin")).committedVersion());
                assertEquals(CarrierNetworkCommands.Code.STATE_CONFLICT,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.reviseLink(c,UUID.randomUUID(),linked.targetId(),1,reverse,"Cannot change link identity"))).code());
                assertEquals(created.targetId(),authority.executeNetwork(request,c->registry.receipt(c,key)).targetId());
                assertEquals(1,authority.executeNetwork(request,c->registry.createSite(c,key,station,"Owned runtime registry station")).committedVersion());
                assertEquals(3,jdbc.queryForObject("SELECT count(*) FROM dispatch.carrier_site_version WHERE site_id=?",Integer.class,created.targetId()));
                assertThrows(DataAccessException.class,()->jdbc.queryForObject("SELECT count(*) FROM dispatch.network_command_receipt",Integer.class));
                UUID racedKey=UUID.randomUUID();var raced=new CarrierNetworkCommands.SiteInput("RACE-A2","STATION",site("Race A2","SIM-A2","ACTIVE",start,true));
                try(var pool=Executors.newFixedThreadPool(2)){var ready=new CountDownLatch(2);var go=new CountDownLatch(1);var futures=new ArrayList<Future<CarrierNetworkCommands.Receipt>>();for(int i=0;i<2;i++)futures.add(pool.submit(()->{ready.countDown();assertTrue(go.await(5,TimeUnit.SECONDS));return authority.executeNetwork(request,c->registry.createSite(c,racedKey,raced,"Owned concurrent exact retry"));}));assertTrue(ready.await(5,TimeUnit.SECONDS));go.countDown();var first=futures.get(0).get(15,TimeUnit.SECONDS);var second=futures.get(1).get(15,TimeUnit.SECONDS);assertEquals(first.targetId(),second.targetId());assertNotEquals(first.replayed(),second.replayed());}
                assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.carrier_site WHERE code='RACE-A2'",Integer.class));
                var coverage=new JdbcCoverageAdministration(source,authority,true);
                UUID draftKey=UUID.randomUUID();var configuration=new CoverageAdministration.Configuration("ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A1","SIM-B1",created.targetId(),hub.targetId(),linked.targetId(),start.plusSeconds(180),start.plusSeconds(600));
                assertEquals(CoverageAdministration.Code.IDEMPOTENCY_CONFLICT,assertThrows(CoverageAdministration.Failure.class,()->authority.executeNetwork(request,c->coverage.create(c,key,configuration,"Cannot reuse registry key"))).code());
                var draft=authority.executeNetwork(request,c->coverage.create(c,draftKey,configuration,"Owned coverage draft"));assertEquals(1,draft.committedVersion());assertFalse(draft.replayed());
                assertTrue(authority.executeNetwork(request,c->coverage.create(c,draftKey,configuration,"Owned coverage draft")).replayed());
                assertEquals(CarrierNetworkCommands.Code.IDEMPOTENCY_CONFLICT,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.createSite(c,draftKey,new CarrierNetworkCommands.SiteInput("KEY-COLLISION-A2","STATION",site("Collision A2","SIM-A2","ACTIVE",start,true)),"Cannot reuse coverage key"))).code());
                assertEquals(draft.targetId(),authority.executeNetwork(request,c->{assertEquals(CarrierNetworkCommands.Code.RESOURCE_NOT_FOUND,assertThrows(CarrierNetworkCommands.Failure.class,()->registry.receipt(c,draftKey)).code());return coverage.findReceipt(c,draftKey).orElseThrow();}).targetId());
                assertThrows(DataAccessException.class,()->jdbc.queryForObject("SELECT count(*) FROM merchant.network_coverage_version",Integer.class));
                assertFalse(jdbc.queryForObject("SELECT has_function_privilege(current_user,'dispatch.coverage_link_reference(jsonb,text,timestamptz)','EXECUTE') OR has_function_privilege(current_user,'merchant.network_coverage_key_used(uuid,uuid,bigint,uuid,text,uuid)','EXECUTE')",Boolean.class));
                assertEquals(CoverageAdministration.Code.SERVICE_UNAVAILABLE,assertThrows(CoverageAdministration.Failure.class,()->authority.executeNetwork(request,c->new JdbcCoverageAdministration(source,authority,false).create(c,UUID.randomUUID(),configuration,"Disabled coverage gate"))).code());
                assertEquals(CoverageAdministration.Code.PRECONDITION_STALE,assertThrows(CoverageAdministration.Failure.class,()->authority.executeNetwork(request,c->coverage.publish(c,UUID.randomUUID(),draft.targetId(),9,"Owned stale coverage publication"))).code());
                UUID publishKey=UUID.randomUUID();var published=authority.executeNetwork(request,c->coverage.publish(c,publishKey,draft.targetId(),1,"Owned coverage publication"));assertEquals(2,published.committedVersion());
                assertTrue(authority.executeNetwork(request,c->coverage.publish(c,publishKey,draft.targetId(),1,"Owned coverage publication")).replayed());
                assertEquals(CoverageAdministration.Code.IDEMPOTENCY_CONFLICT,assertThrows(CoverageAdministration.Failure.class,()->authority.executeNetwork(request,c->coverage.publish(c,publishKey,draft.targetId(),1,"Changed publication reason"))).code());
                var overlap=authority.executeNetwork(request,c->coverage.create(c,UUID.randomUUID(),configuration,"Owned overlapping draft allowed"));
                assertEquals(CoverageAdministration.Code.STATE_CONFLICT,assertThrows(CoverageAdministration.Failure.class,()->authority.executeNetwork(request,c->coverage.publish(c,UUID.randomUUID(),overlap.targetId(),1,"Overlapping publication denied"))).code());
                var mismatched=new CoverageAdministration.Configuration("ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A2","SIM-A1",created.targetId(),hub.targetId(),linked.targetId(),start.plusSeconds(180),null);
                assertEquals(CoverageAdministration.Code.STATE_CONFLICT,assertThrows(CoverageAdministration.Failure.class,()->authority.executeNetwork(request,c->coverage.create(c,UUID.randomUUID(),mismatched,"Directed reference mismatch denied"))).code());
                UUID coverageFault=UUID.randomUUID();
                db.ownerExecute("CREATE FUNCTION merchant.reject_coverage_commit_test() RETURNS TRIGGER LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'SYNTHETIC_COVERAGE_COMMIT_FAILURE';END $$;SET ROLE merchant_coverage_reader;CREATE CONSTRAINT TRIGGER reject_coverage_commit_test AFTER INSERT ON merchant.network_coverage_audit DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION merchant.reject_coverage_commit_test()");
                try{assertEquals("SERVICE_UNAVAILABLE",assertThrows(AdminFailure.class,()->authority.executeNetwork(request,c->coverage.create(c,coverageFault,configuration,"Owned coverage deferred rollback"))).code());}
                finally{db.ownerExecute("SET ROLE merchant_coverage_reader;DROP TRIGGER reject_coverage_commit_test ON merchant.network_coverage_audit;SET ROLE "+db.owner()+";DROP FUNCTION merchant.reject_coverage_commit_test()");}
                assertTrue(authority.executeNetwork(request,c->coverage.findReceipt(c,coverageFault)).isEmpty());
                var adjacentConfig=new CoverageAdministration.Configuration("ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A1","SIM-B1",created.targetId(),hub.targetId(),linked.targetId(),start.plusSeconds(600),start.plusSeconds(900));
                var adjacent=authority.executeNetwork(request,c->coverage.create(c,UUID.randomUUID(),adjacentConfig,"Owned adjacent interval"));UUID concurrentPublish=UUID.randomUUID();
                try(var pool=Executors.newFixedThreadPool(2)){var ready=new CountDownLatch(2);var go=new CountDownLatch(1);var futures=new ArrayList<Future<CoverageAdministration.Receipt>>();for(int i=0;i<2;i++)futures.add(pool.submit(()->{ready.countDown();assertTrue(go.await(5,TimeUnit.SECONDS));return authority.executeNetwork(request,c->coverage.publish(c,concurrentPublish,adjacent.targetId(),1,"Owned concurrent coverage publication"));}));assertTrue(ready.await(5,TimeUnit.SECONDS));go.countDown();var first=futures.get(0).get(15,TimeUnit.SECONDS);var second=futures.get(1).get(15,TimeUnit.SECONDS);assertEquals(first.targetId(),second.targetId());assertNotEquals(first.replayed(),second.replayed());}
                try(var owner=db.migrationConnection();var check=owner.createStatement()){check.execute("SET ROLE merchant_coverage_reader");try(var rows=check.executeQuery("SELECT count(*) FILTER(WHERE state='PUBLISHED'),count(*) FILTER(WHERE state='DRAFT') FROM merchant.network_coverage_version")){assertTrue(rows.next());assertEquals(2,rows.getInt(1));assertEquals(3,rows.getInt(2));}}
                UUID failedKey=UUID.randomUUID();
                db.ownerExecute("CREATE FUNCTION dispatch.reject_network_commit_test() RETURNS TRIGGER LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'SYNTHETIC_NETWORK_COMMIT_FAILURE';END $$;SET ROLE dispatch_network_writer;CREATE CONSTRAINT TRIGGER reject_network_commit_test AFTER INSERT ON dispatch.network_command_audit DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.reject_network_commit_test()");
                try{assertEquals("SERVICE_UNAVAILABLE",assertThrows(AdminFailure.class,()->authority.executeNetwork(request,c->registry.createSite(c,failedKey,new CarrierNetworkCommands.SiteInput("ROLLBACK-A2","STATION",site("Rollback A2","SIM-A2","ACTIVE",start,true)),"Owned deferred rollback probe"))).code());}
                finally{db.ownerExecute("SET ROLE dispatch_network_writer;DROP TRIGGER reject_network_commit_test ON dispatch.network_command_audit;SET ROLE "+db.owner()+";DROP FUNCTION dispatch.reject_network_commit_test()");}
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.carrier_site WHERE code='ROLLBACK-A2'",Integer.class));
                assertEquals(CarrierNetworkCommands.Code.RESOURCE_NOT_FOUND,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.receipt(c,failedKey))).code());
            }
        }
    }
    /** Actual Customer Booking + SMTP-activated Operations intake, then guarded registry changes. */
    void genuineOpenBookingAndCustodyRejectNetworkChanges()throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(false);
    }
    void genuineOpenBookingAndCustodyRejectNetworkChanges(boolean handover)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(handover,false);
    }
    void genuineOpenBookingAndCustodyRejectNetworkChanges(boolean handover,boolean sourceOrdering)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(handover,sourceOrdering,false);
    }
    void genuineOpenBookingAndCustodyRejectNetworkChanges(boolean handover,boolean sourceOrdering,boolean receiving)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(handover,sourceOrdering,receiving,false);
    }
    void genuineOpenBookingAndCustodyRejectNetworkChanges(boolean handover,boolean sourceOrdering,boolean receiving,boolean historicalReceiving)throws Exception{
        if(historicalReceiving&&!receiving)throw new IllegalArgumentException("HISTORICAL_RECEIVING_REQUIRED");
        genuineOpenBookingAndCustodyRejectNetworkChanges(handover,sourceOrdering,historicalReceiving?ReceivingCase.HISTORICAL:receiving?ReceivingCase.CURRENT:ReceivingCase.NONE);
    }
    void genuineReceivingDamagedRaceRevokeAndExpiry()throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,ReceivingCase.NEGATIVE);
    }
    void genuineManifestCurrentCustodyEligibility()throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,ReceivingCase.MANIFEST_CUSTODY);
    }
    void genuineFreshRestrictionSourceThroughReceiving()throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,ReceivingCase.FRESH_SOURCE);
    }
    void genuineFreshBusinessRestrictionSourceThroughReceiving()throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,ReceivingCase.FRESH_BUSINESS_SOURCE);
    }
    void genuineDeliveryAssignmentFromFreshCleanReceiving()throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,ReceivingCase.ASSIGNMENT);
    }
    void genuineStationReleaseFromFreshCleanReceiving()throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,ReceivingCase.RELEASE);
    }
    void genuineStationReleaseWorkflowFromFreshCleanReceiving()throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,ReceivingCase.RELEASE_WORKFLOW);
    }
    void genuineBusinessStationReleaseWorkflowFromFreshCleanReceiving()throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,ReceivingCase.RELEASE_WORKFLOW_BUSINESS);
    }
    void genuineCourierCompletionFromFreshCleanReceiving(boolean business)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,business?ReceivingCase.COMPLETION_BUSINESS:ReceivingCase.COMPLETION);
    }
    void genuineLinehaulIncidentReportsThroughReceiving()throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,ReceivingCase.INCIDENT);
    }
    void genuineLinehaulIncidentAssignmentCurrentness()throws Exception{genuineOpenBookingAndCustodyRejectNetworkChanges(false,false,ReceivingCase.INCIDENT_ASSIGNMENT);}
    void businessCodThroughIntake() throws Exception {
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,ReceivingCase.COD_INTAKE);
    }
    void businessCodThroughIntakeWithReviewCoverage() throws Exception {
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,ReceivingCase.COD_INTAKE_REVIEW);
    }
    /** BL-501 owns one Browser, original issuer and database through the continuation.
     * No single-E credential, clock or prepared marker can opt into this path. */
    @FunctionalInterface interface BatchContinuation {
        void accept(AdminOnboardingPostgresFixture fixture,javax.sql.DataSource source,UUID organization,
                    UUID station,UUID hub,com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage coverage,
                    Map<UUID,UUID> originals) throws Exception;
    }
    static List<List<com.elogistic.backend.orders.api.StationParcelReads.Label>> requireIntakePairs(
            AdminOnboardingPostgresFixture fixture,javax.sql.DataSource source,Map<UUID,UUID> originals) throws Exception {
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);
        assertEquals(3,originals.size());
        var pairs=new ArrayList<List<com.elogistic.backend.orders.api.StationParcelReads.Label>>();
        var baseline=CourierCompletionWriterPostgresCases.unrelated(fixture);
        for(var order:new TreeMap<>(originals).entrySet()) {
            var original=NativeCodCohortProof.readOriginal(source,order.getKey());
            assertEquals(order.getValue(),original.obligation());
            var labels=jdbc.queryForList("SELECT id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",
                    UUID.class,order.getKey()).stream().map(id->
                    new com.elogistic.backend.orders.api.StationParcelReads.Label(id,order.getKey(),
                    com.elogistic.backend.orders.internal.infrastructure.PilotLabelRenderer.barcode(id))).toList();
            NativeCodCohortProof.requireUnassigned(source,labels,original,baseline);
            pairs.add(labels);
        }
        return List.copyOf(pairs);
    }
    void businessCodBatchThroughIntake(BatchContinuation next)throws Exception {
        batchHost(ReceivingCase.COD_INTAKE_REVIEW,Objects.requireNonNull(next));
    }
    private void batchHost(ReceivingCase mode,BatchContinuation next)throws Exception {
        if(finalDevice!=null || financeContinuation!=null || completionConsumer!=ReleasedCompletionCohortConsumer.DEFAULT
                || Boolean.getBoolean("test.e.business-clock") || !System.getProperty("test.pod.final-mode","").isEmpty()
                || Boolean.getBoolean("test.return-source"))
            throw new IllegalStateException("BL501_FRESH_ORIGINAL_HOST_REQUIRED");
        genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,mode,null,
                LinehaulIncidentReportPostgresCases.ReceivingProof.NONE,null,next);
    }
    void businessCodThroughAssignment() throws Exception {
        assertTrue(Boolean.getBoolean("test.pod.full-application"));
        if(Boolean.getBoolean("test.bl501.counter"))
            NativeCodFinalAcceptance.requireCounterBatch(Boolean.getBoolean("test.bl501.assignments"),
                    System.getProperty("test.bl501.device"),Boolean.getBoolean("test.e.business-clock"));
        if(Boolean.getBoolean("test.bl501.assignments"))batchHost(ReceivingCase.COD_BATCH_ASSIGNMENT,null);
        else genuineOpenBookingAndCustodyRejectNetworkChanges(true,false,ReceivingCase.COD_ASSIGNMENT);
    }
    private enum ReceivingCase { COD_BATCH_ASSIGNMENT,COD_ASSIGNMENT,COD_INTAKE,COD_INTAKE_REVIEW,REROUTE_APPROVAL,REROUTE_CONTEXT,INCIDENT_ASSIGNMENT,INCIDENT,NONE,CURRENT,HISTORICAL,NEGATIVE,FRESH_SOURCE,FRESH_BUSINESS_SOURCE,ASSIGNMENT,RELEASE,RELEASE_WORKFLOW,RELEASE_WORKFLOW_BUSINESS,COMPLETION,COMPLETION_BUSINESS,MANIFEST_CUSTODY }
    void genuineLinehaulIncidentNativeHost(LinehaulIncidentReportPostgresCases.NativeConsumer consumer)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(false,false,ReceivingCase.INCIDENT_ASSIGNMENT,Objects.requireNonNull(consumer));
    }
    void genuineLinehaulRerouteContext(LinehaulIncidentReportPostgresCases.NativeConsumer consumer)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(false,false,ReceivingCase.REROUTE_CONTEXT,Objects.requireNonNull(consumer));
    }
    void genuineLinehaulRerouteApproval(LinehaulIncidentReportPostgresCases.NativeConsumer consumer)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(false,false,ReceivingCase.REROUTE_APPROVAL,Objects.requireNonNull(consumer));
    }
    private void genuineOpenBookingAndCustodyRejectNetworkChanges(boolean handover,boolean sourceOrdering,ReceivingCase mode)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(handover,sourceOrdering,mode,null);
    }
    void genuineLinehaulReroutePartialReceiving(LinehaulIncidentReportPostgresCases.NativeConsumer consumer)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(false,false,ReceivingCase.REROUTE_APPROVAL,Objects.requireNonNull(consumer),true);
    }
    private void genuineOpenBookingAndCustodyRejectNetworkChanges(boolean handover,boolean sourceOrdering,ReceivingCase mode,LinehaulIncidentReportPostgresCases.NativeConsumer nativeConsumer)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(handover,sourceOrdering,mode,nativeConsumer,false);
    }
    void genuineLinehaulRerouteThroughFinal(ReleasedCompletionCohortConsumer.DeadlineAware completion,
            LinehaulIncidentReportPostgresCases.NativeConsumer consumer) throws Exception {
        genuineOpenBookingAndCustodyRejectNetworkChanges(false, false, ReceivingCase.REROUTE_APPROVAL,
            Objects.requireNonNull(consumer), LinehaulIncidentReportPostgresCases.ReceivingProof.ONWARD_FINAL, completion);
    }
    void genuineLinehaulRerouteCompleteReceiving(LinehaulIncidentReportPostgresCases.NativeConsumer consumer)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(false,false,ReceivingCase.REROUTE_APPROVAL,Objects.requireNonNull(consumer),LinehaulIncidentReportPostgresCases.ReceivingProof.COMPLETE);
    }
    private void genuineOpenBookingAndCustodyRejectNetworkChanges(boolean handover,boolean sourceOrdering,ReceivingCase mode,LinehaulIncidentReportPostgresCases.NativeConsumer nativeConsumer,boolean partialReceiving)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(handover,sourceOrdering,mode,nativeConsumer,partialReceiving?LinehaulIncidentReportPostgresCases.ReceivingProof.PARTIAL:LinehaulIncidentReportPostgresCases.ReceivingProof.NONE);
    }
    private void genuineOpenBookingAndCustodyRejectNetworkChanges(boolean handover,boolean sourceOrdering,ReceivingCase mode,LinehaulIncidentReportPostgresCases.NativeConsumer nativeConsumer,LinehaulIncidentReportPostgresCases.ReceivingProof receivingProof)throws Exception{
        genuineOpenBookingAndCustodyRejectNetworkChanges(handover,sourceOrdering,mode,nativeConsumer,receivingProof,null);
    }
    private void genuineOpenBookingAndCustodyRejectNetworkChanges(boolean handover,boolean sourceOrdering,ReceivingCase mode,
            LinehaulIncidentReportPostgresCases.NativeConsumer nativeConsumer,
            LinehaulIncidentReportPostgresCases.ReceivingProof receivingProof,
            ReleasedCompletionCohortConsumer.DeadlineAware completion) throws Exception {
        genuineOpenBookingAndCustodyRejectNetworkChanges(handover,sourceOrdering,mode,nativeConsumer,receivingProof,completion,null);
    }
    private void genuineOpenBookingAndCustodyRejectNetworkChanges(boolean handover,boolean sourceOrdering,ReceivingCase mode,
            LinehaulIncidentReportPostgresCases.NativeConsumer nativeConsumer,
            LinehaulIncidentReportPostgresCases.ReceivingProof receivingProof,
            ReleasedCompletionCohortConsumer.DeadlineAware completion,BatchContinuation batch) throws Exception {
        if(receivingProof!=LinehaulIncidentReportPostgresCases.ReceivingProof.NONE)assertEquals(ReceivingCase.REROUTE_APPROVAL,mode);

        boolean codAssignment=mode==ReceivingCase.COD_ASSIGNMENT;
        boolean batchAssignment=mode==ReceivingCase.COD_BATCH_ASSIGNMENT;
        Instant batchUntil=batchAssignment?NativeCodFinalAcceptance.batchDeadline(Instant.now()):null;
        if(batchAssignment && Boolean.getBoolean("test.bl501.one-pass"))
            com.elogistic.backend.workflow.internal.BusinessCodBrowserConfiguration.startIndependentTestCase(batchUntil);
        boolean codCoverage=mode==ReceivingCase.COD_INTAKE_REVIEW||codAssignment||batchAssignment;
        if(finalDevice!=null && !codAssignment)throw new IllegalStateException("E_ONLY");
        boolean reroute=mode==ReceivingCase.REROUTE_CONTEXT||mode==ReceivingCase.REROUTE_APPROVAL;
        boolean receiving=mode!=ReceivingCase.NONE&&mode!=ReceivingCase.INCIDENT_ASSIGNMENT&&!reroute,historicalReceiving=mode==ReceivingCase.HISTORICAL,freshRestrictions=reroute||codAssignment||codCoverage||mode==ReceivingCase.COD_INTAKE||mode==ReceivingCase.FRESH_SOURCE||mode==ReceivingCase.FRESH_BUSINESS_SOURCE||mode==ReceivingCase.ASSIGNMENT||mode==ReceivingCase.RELEASE||mode==ReceivingCase.RELEASE_WORKFLOW||mode==ReceivingCase.RELEASE_WORKFLOW_BUSINESS||mode==ReceivingCase.COMPLETION||mode==ReceivingCase.COMPLETION_BUSINESS||mode==ReceivingCase.MANIFEST_CUSTODY;
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var android=batchAssignment && System.getProperty("test.bl501.device")!=null
                    ?NativeCodFinalAcceptance.prepareBatch():null;
            var fixture=new AdminOnboardingPostgresFixture(container,realm,false)){
            var database=fixture.database();database.flyway(mode==ReceivingCase.REROUTE_APPROVAL?"79":mode==ReceivingCase.COMPLETION?"73":freshRestrictions?"latest":handover?"63":"latest",realm).migrate();fixture.staffOperator();
            if(codCoverage)com.elogistic.backend.finance.internal.infrastructure.CodReviewEvidencePostgresCases.migrate(database,realm,false);
            if(Boolean.getBoolean("test.e.business-clock")){
                if(!codAssignment)throw new IllegalStateException("E_CLOCK_ASSIGNMENT_ONLY");
                var clockSchema=com.elogistic.backend.finance.internal.infrastructure.EFinanceBusinessClockPostgresCases.schema(database,realm);
                assertEquals(1,clockSchema.migrate().migrationsExecuted);
                clockSchema.validate();
            }
            var direct=new DriverManagerDataSource(database.url(),database.runtime(),database.runtimePassword());
            var lifetime=codCoverage?runtimePool(direct,"owned-e-finance-lifetime"):null;
            try(lifetime){
            javax.sql.DataSource source=lifetime==null?direct:lifetime;var jdbc=new JdbcTemplate(source);
            try(var pending=fixture.pendingToken(fixture.rootAccount())){byte[] token=pending.token();try{new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),token,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(token,(byte)0);}}
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned Sorting scope fixture"));
            UUID actor=fixture.admin(Set.of(AdminReadContext.ENTRY,AdminReadContext.NETWORK,AdminReadContext.NETWORK_WRITE),password);
            var policy=new AdminSessionPolicy(source,true,"TEST");var sessions=new IdentitySessions(new JdbcIdentitySessionStore(source,policy),new ProtectedSessionCredentials(),(operation,request,session,present)->{},Clock.systemUTC());
            String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,actor);
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                var access=login.access();UUID request=UUID.randomUUID();var claim=new CurrentSessionAdmission.Context(access.sessionId(),access.accountId(),access.authVersion(),access.issuedAt(),access.expiresAt());
                CurrentSessionAdmission requests=(operation,id)->{if(operation!=CurrentSessionAdmission.Operation.CURRENT_SESSION||!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return claim;};
                var authority=new JdbcAdminCommandAdmission(source,requests,policy,Clock.systemUTC(),true);var registry=new JdbcCarrierNetworkCommands(source,authority,true);
                Instant starts=Instant.now().plusSeconds(4);UUID createKey=UUID.randomUUID();var config=new CarrierNetworkCommands.SiteInput("SIM-DROP-A1","STATION",site("Genuine intake Station","SIM-A1","ACTIVE",starts,true));
                if(completionConsumer instanceof ReturnCompletionPostgresCases)
                    config=new CarrierNetworkCommands.SiteInput(config.code(),config.type(),ReturnCompletionPostgresCases.origin(config.configuration()));
                var originConfig=config;
                var station=authority.executeNetwork(request,c->registry.createSite(c,createKey,originConfig,"Owned genuine intake prerequisite"));
                var hubBase=site("Genuine intake Hub","SIM-A2","ACTIVE",starts,false);
                // This scenario genuinely needs destination Ops TRANSFER_READ.
                // Configure the registered receiving capability before any work;
                // never weaken Workforce capability rules or inject a Site row.
                var hubConfig=(reroute||batchAssignment)?new CarrierNetworkCommands.SiteConfiguration(hubBase.name(),hubBase.locationText(),hubBase.areaCode(),hubBase.latitude(),hubBase.longitude(),hubBase.timezone(),hubBase.operatingHours(),List.of("SITE_READ","LINEHAUL_RECEIVING"),hubBase.state(),hubBase.effectiveFrom(),hubBase.effectiveTo()):hubBase;
                var hub=authority.executeNetwork(request,c->registry.createSite(c,UUID.randomUUID(),new CarrierNetworkCommands.SiteInput("OPEN-WORK-HUB-A2","HUB",hubConfig),"Owned genuine intake Hub prerequisite"));
                var input=new CarrierNetworkCommands.LinkInput(station.targetId(),hub.targetId(),"ROAD_STANDARD","ARGO-SIM-COVERAGE-1","SIM-A1","SIM-DROP-A1",starts.plusSeconds(2),null);
                var link=authority.executeNetwork(request,c->registry.createLink(c,UUID.randomUUID(),input,"Owned genuine intake link prerequisite"));
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);while(Instant.now().isBefore(starts.plusSeconds(3))){assertTrue(System.nanoTime()<deadline,"OPEN_WORK_SITE_EFFECTIVE_DEADLINE");Thread.sleep(50);}
                // Reuse the real existing Customer/Operations browser producer; no SQL-created Shipment, grant, scan or custody.
                S003CustomerBrowserRuntime.registerVerifiedOperationsCustomer(source);
                UUID organization=null;
                boolean businessOnward = receivingProof == LinehaulIncidentReportPostgresCases.ReceivingProof.ONWARD_FINAL
                    && Boolean.getBoolean("test.onward.business-booking");
                boolean codIntake=codAssignment||codCoverage||mode==ReceivingCase.COD_INTAKE;
                if(codIntake||businessOnward||mode==ReceivingCase.FRESH_BUSINESS_SOURCE||mode==ReceivingCase.RELEASE_WORKFLOW_BUSINESS||mode==ReceivingCase.COMPLETION_BUSINESS){
                    // Explicit isolated Organization/policy setup, not Merchant approval UAT.
                    organization=UUID.randomUUID();UUID customer=jdbc.queryForObject("SELECT account_id FROM identity.customer_identifier WHERE exact_email='customer@example.invalid' AND status='ACTIVE'",UUID.class);
                    database.ownerExecute("BEGIN; SET LOCAL argopost.operator_environment='TEST'; SELECT merchant.configure_local_workspace('"+UUID.randomUUID()+"','PROVISION','"+organization+"','Owned Business physical composition','"+customer+"','OWNER',ARRAY['dashboard.read','shipment.draft.read','shipment.draft.write','shipment.quote','shipment.book','shipment.label.read'"+(codIntake?",'shipment.finance.read'":"")+"],'Synthetic Business physical composition'); SELECT pricing.configure_local_business_contract('"+UUID.randomUUID()+"','"+organization+"','ACTIVATE',0,'Synthetic Business physical composition'); COMMIT;");
                }
                // CSRF rechecks borrow a separate runtime connection while the Ops transaction is open.
                // Coverage keeps one pool/store for the owning fixture lifetime.
                // Other cases retain their existing Browser-local pool.
                var financeCoverage=codCoverage?new com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage(
                        source,organization,batch==null&&!batchAssignment?1:3):null;
                if(completionConsumer instanceof ReturnCompletionPostgresCases returns) {
                    returns.prepare(fixture,source,organization);
                    S003CustomerBrowserRuntime.runOperations(source,fixture.operationsTestOperator(),station.targetId(),freshRestrictions,organization,false,null,returns,null);
                }else if(codCoverage){
                    if(batchAssignment && NativeCodFinalAcceptance.financeRequested())
                        financeCoverage.openRegister(NativeCounterWeb.validated("BL501_OPENING_REGISTER"));
                    S003CustomerBrowserRuntime.runOperations(source,fixture.operationsTestOperator(),station.targetId(),freshRestrictions,organization,codIntake,financeCoverage,null,batchUntil);
                    assertFalse(lifetime.isClosed(),"BOOKING_HOST_MUST_NOT_CLOSE_FINANCE_DATASOURCE");
                    try(var next=new org.springframework.context.support.GenericApplicationContext()){
                        next.getBeanFactory().registerSingleton("dataSource",source);
                        financeCoverage.install(next);
                        next.refresh();
                        assertEquals(1,next.getBeanFactory().getBeanNamesForType(
                            Class.forName("com.elogistic.backend.finance.internal.infrastructure.JdbcCodReviewEvidence")).length);
                    }
                    assertFalse(lifetime.isClosed(),"NEXT_HOST_MUST_NOT_CLOSE_FINANCE_DATASOURCE");
                    if(batch!=null||batchAssignment){
                        var tx=new org.springframework.transaction.support.TransactionTemplate(
                                new org.springframework.jdbc.support.JdbcTransactionManager(source));
                        var originals=Objects.requireNonNull(tx.execute(t->financeCoverage.originalBatch()));
                        requireIntakePairs(fixture,source,originals);
                        assertEquals(0,jdbc.queryForObject(
                                "SELECT count(*) FROM finance.cod_review_evidence WHERE kind<>'COVERAGE'",Integer.class));
                        if(batchAssignment) {
                            var publishing=new JdbcCoverageAdministration(source,authority,true);
                            var effective=Instant.now().plusSeconds(4).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                            var route=new CoverageAdministration.Configuration("ARGO-SIM-COVERAGE-1","ROAD_STANDARD",
                                    "SIM-A1","SIM-A2",station.targetId(),hub.targetId(),link.targetId(),effective,batchUntil);
                            var draft=authority.executeNetwork(request,c->publishing.create(c,UUID.randomUUID(),route,"Owned batch Sorting route"));
                            authority.executeNetwork(request,c->publishing.publish(c,UUID.randomUUID(),draft.targetId(),1,"Owned batch route publication"));
                            new LinehaulReceivingCommandPostgresCases().assignBatch(fixture,source,password,
                                    station.targetId(),hub.targetId(),authority,registry,request,financeCoverage,effective,batchUntil,android);
                        } else batch.accept(fixture,source,organization,station.targetId(),hub.targetId(),financeCoverage,originals);
                        assertFalse(lifetime.isClosed(),"BL501_ISSUER_LIFETIME");
                        assertEquals(originals,tx.execute(t->financeCoverage.originalBatch()));
                        return;
                    }
                }else try(var pool=runtimePool(source,"owned-s003-operations-browser")){
                    S003CustomerBrowserRuntime.runOperations(pool,fixture.operationsTestOperator(),station.targetId(),freshRestrictions,organization,codIntake);
                }
                if(mode==ReceivingCase.COMPLETION){
                    // Upgrade genuine populated V73 Booking/Intake/V69/V71 history,
                    // then continue the same records to release/completion on V74.
                    CourierCompletionStoragePostgresCases.upgrade(database);
                    // Retain the populated V73 -> V74 regression, then exercise the
                    // same physical cohort on the current V75 composition.
                    var v74History=Arrays.stream(database.flyway("74",realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
                    assertEquals(2,database.flyway("75",realm).migrate().migrationsExecuted);
                    assertEquals(v74History,Arrays.stream(database.flyway("75",realm).info().applied()).limit(v74History.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
                    // Preserve the populated historical upgrades, then reach the
                    // reviewed current stream before latest-schema validation.
                    var v75History=Arrays.stream(database.flyway("75",realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
                    var current=database.flyway("latest",realm);
                    assertEquals(ReviewedMigrationBaseline.pendingVersionsAfter("75"),Arrays.stream(current.info().pending()).map(m->m.getVersion().toString()).toList());
                    assertEquals(ReviewedMigrationBaseline.pendingAfter("75"),current.migrate().migrationsExecuted);
                    assertEquals(v75History,Arrays.stream(current.info().applied()).limit(v75History.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
                    assertTrue(current.validateWithResult().validationSuccessful);
                }
                if(organization!=null)assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.organization_booking_receipt WHERE organization_id=?",Integer.class,organization));
                if(freshRestrictions)assertEquals(4,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_restriction_revision WHERE source_kind='BOOKING_BASELINE' AND revision=1",Integer.class));
                // Operations runtime books an untouched comparison Shipment for wrong-Parcel rejection.
                assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_shipment WHERE booking_state='CONFIRMED'",Integer.class));
                assertEquals(4,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel",Integer.class));
                assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE station_code='SIM-DROP-A1'",Integer.class));
                assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation WHERE state='UNPAID'",Integer.class));
                NativeCodCohortProof.Original cod=null;
                com.elogistic.backend.finance.internal.infrastructure.EFinanceBusinessClockPostgresCases.Basis businessClock=null;
                if(codIntake){
                    // One COD Shipment only. The existing foreign-scan control stays non-COD.
                    var shipment=jdbc.queryForObject("""
                        SELECT f.shipment_id FROM finance.pilot_shipping_obligation f
                        JOIN finance.cod_obligation o ON o.shipment_id=f.shipment_id
                            AND o.organization_id=f.organization_id AND o.quote_id=f.quote_id
                        JOIN dispatch.pilot_intake_acceptance a ON a.shipment_id=f.shipment_id
                        WHERE f.organization_id=? AND f.owner_type='BUSINESS' AND f.state='UNPAID'
                          AND f.amount_vnd=53000 AND o.amount_vnd=345678
                        """,UUID.class,organization);
                    assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM finance.cod_obligation",Integer.class));
                    if(codCoverage){
                        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM finance.cod_review_evidence WHERE shipment_id=? AND kind='COVERAGE' AND revision=1",Integer.class,shipment));
                        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_review_evidence WHERE kind<>'COVERAGE'",Integer.class));
                    }
                    var original=NativeCodCohortProof.readOriginal(source,shipment);
                    assertEquals(345678L,original.amountVnd());
                    if(finalDevice!=null && Boolean.getBoolean("test.e.business-clock")) {
                        finalDevice.requireCurrent();
                        businessClock=com.elogistic.backend.finance.internal.infrastructure.EFinanceBusinessClockPostgresCases
                            .begin(database,source,financeCoverage,shipment,original.obligation(),
                                NativeCodCohortProof.deadline(finalDevice.authorityEnd(),original)
                                    .truncatedTo(java.time.temporal.ChronoUnit.MICROS));
                    }
                    var pair=jdbc.queryForList("SELECT id FROM orders.pilot_parcel WHERE shipment_id=?",UUID.class,shipment)
                            .stream().map(id->new com.elogistic.backend.orders.api.StationParcelReads.Label(id,shipment,
                            com.elogistic.backend.orders.internal.infrastructure.PilotLabelRenderer.barcode(id))).toList();
                    NativeCodCohortProof.requireUnassigned(source,pair,original,CourierCompletionWriterPostgresCases.unrelated(fixture));
                    assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE parcel_id IN (?,?) AND station_code='SIM-DROP-A1'",
                            Integer.class,pair.getFirst().parcelId(),pair.getLast().parcelId()));
                    assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_collection",Integer.class));
                    if(!codAssignment)return;
                    cod=original;
                }
                if(handover&&!freshRestrictions){
                    String originalCustody=jdbc.queryForObject("SELECT md5(jsonb_agg(to_jsonb(c) ORDER BY c.parcel_id)::text) FROM dispatch.pilot_custody c",String.class);
                    var history=Arrays.stream(database.flyway("63",realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
                    assertEquals(1,database.flyway("64",realm).migrate().migrationsExecuted);
                    assertEquals(history,Arrays.stream(database.flyway("64",realm).info().applied()).limit(60).map(m->m.getVersion()+":"+m.getChecksum()).toList());
                    assertEquals(originalCustody,jdbc.queryForObject("SELECT md5(jsonb_agg(to_jsonb(c)-ARRAY['current_holder_kind','current_site_code','current_courier_id','custody_version','current_movement_id'] ORDER BY c.parcel_id)::text) FROM dispatch.pilot_custody c",String.class));
                    assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='SITE' AND current_site_code=station_code AND current_courier_id IS NULL AND current_movement_id IS NULL AND custody_version=1",Integer.class));
                }
                if(receiving&&!historicalReceiving&&!freshRestrictions)LinehaulReceivingSchemaPostgresCases.install(database,realm);
                // V90 keeps Pickup proofs private. Compare every custody field through the existing
                // isolated test observer, never by widening what the application can read.
                String custodyDigest="SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text) FROM dispatch.pilot_custody t";
                var custodyBefore=StationReleaseNativePostgresCases.scalar(fixture,custodyDigest);
                var before=new LinkedHashMap<String,String>();
                for(String table:List.of("pricing.pilot_quote","orders.pilot_shipment","orders.pilot_parcel","orders.pilot_tracking_event","orders.pilot_parcel_event","finance.pilot_shipping_obligation"))before.put(table,jdbc.queryForObject("SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text) FROM "+table+" t",String.class));
                if(freshRestrictions)for(String table:List.of("dispatch.delivery_assignment_source","dispatch.delivery_assignment_revision","orders.terminal_delivery_source","orders.terminal_delivery_revision"))before.put(table,jdbc.queryForObject("SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text) FROM "+table+" t",String.class));
                UUID deniedKey=UUID.randomUUID();Instant revisionAt=Instant.now().plusSeconds(60);
                assertEquals(CarrierNetworkCommands.Code.RESOURCE_IN_USE,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.reviseSite(c,deniedKey,station.targetId(),1,site("Genuine intake Station","SIM-A1","INACTIVE",revisionAt,true),"Owned open-work deactivation denied"))).code());
                assertEquals(CarrierNetworkCommands.Code.RESOURCE_IN_USE,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.reviseSite(c,UUID.randomUUID(),station.targetId(),1,site("Genuine intake Station","SIM-A1","ACTIVE",revisionAt,false),"Owned open-work capability removal denied"))).code());
                var nextLink=new CarrierNetworkCommands.LinkInput(station.targetId(),hub.targetId(),"ROAD_STANDARD","ARGO-SIM-COVERAGE-1","SIM-A1","SIM-DROP-A1",revisionAt,null);
                assertEquals(CarrierNetworkCommands.Code.RESOURCE_IN_USE,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.reviseLink(c,UUID.randomUUID(),link.targetId(),1,nextLink,"Owned open-work link revision denied"))).code());
                assertEquals(CarrierNetworkCommands.Code.RESOURCE_NOT_FOUND,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.receipt(c,deniedKey))).code());
                assertTrue(authority.executeNetwork(request,c->registry.createSite(c,createKey,originConfig,"Owned genuine intake prerequisite")).replayed());
                assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.carrier_site_version WHERE site_id=?",Integer.class,station.targetId()));
                assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.carrier_site_link WHERE link_id=?",Integer.class,link.targetId()));
                var coverage=new JdbcCoverageAdministration(source,authority,true);
                if(completionConsumer instanceof ReturnCompletionPostgresCases returns)
                    returns.bindNetwork(authority,registry,coverage,request);
                Instant coverageStarts=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS).plusSeconds(4),coverageEnds=coverageStarts.plusSeconds(60);
                var coverageInput=new CoverageAdministration.Configuration("ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A1","SIM-A2",station.targetId(),hub.targetId(),link.targetId(),coverageStarts,coverageEnds);
                var coverageDraft=authority.executeNetwork(request,c->coverage.create(c,UUID.randomUUID(),coverageInput,"Owned Sorting current route prerequisite"));
                authority.executeNetwork(request,c->coverage.publish(c,UUID.randomUUID(),coverageDraft.targetId(),1,"Owned Sorting current route publication"));
                Instant draftCoverageEnds=coverageEnds.plusSeconds(45),sealCoverageEnds=draftCoverageEnds.plusSeconds(30);
                var adjacentInput=new CoverageAdministration.Configuration("ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A1","SIM-A2",station.targetId(),hub.targetId(),link.targetId(),coverageEnds,draftCoverageEnds);
                var adjacent=authority.executeNetwork(request,c->coverage.create(c,UUID.randomUUID(),adjacentInput,"Owned adjacent current Coverage prerequisite"));
                authority.executeNetwork(request,c->coverage.publish(c,UUID.randomUUID(),adjacent.targetId(),1,"Owned adjacent current Coverage publication"));
                var sealWindow=new CoverageAdministration.Configuration("ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A1","SIM-A2",station.targetId(),hub.targetId(),link.targetId(),draftCoverageEnds,sealCoverageEnds);
                var sealCoverage=authority.executeNetwork(request,c->coverage.create(c,UUID.randomUUID(),sealWindow,"Owned finite Seal Coverage prerequisite"));
                authority.executeNetwork(request,c->coverage.publish(c,UUID.randomUUID(),sealCoverage.targetId(),1,"Owned finite Seal Coverage publication"));
                var continuingWindow=new CoverageAdministration.Configuration("ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A1","SIM-A2",station.targetId(),hub.targetId(),link.targetId(),sealCoverageEnds,null);
                var continuingCoverage=authority.executeNetwork(request,c->coverage.create(c,UUID.randomUUID(),continuingWindow,"Owned post-expiry Coverage prerequisite"));
                authority.executeNetwork(request,c->coverage.publish(c,UUID.randomUUID(),continuingCoverage.targetId(),1,"Owned post-expiry Coverage publication"));
                long coverageDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);while(Instant.now().isBefore(coverageStarts)){assertTrue(System.nanoTime()<coverageDeadline,"SORTING_COVERAGE_EFFECTIVE_DEADLINE");Thread.sleep(50);}
                new StationSortingCommandPostgresCases().exercise(fixture,source,password,station.targetId(),coverageEnds,draftCoverageEnds,sealCoverageEnds);
                assertEquals(custodyBefore,StationReleaseNativePostgresCases.scalar(fixture,custodyDigest));
                for(var entry:before.entrySet())assertEquals(entry.getValue(),jdbc.queryForObject("SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text) FROM "+entry.getKey()+" t",String.class));
                if (Boolean.getBoolean("test.reroute.wait-native-device-preflight")) {
                    assertEquals(LinehaulIncidentReportPostgresCases.ReceivingProof.ONWARD_FINAL, receivingProof);
                    assertInstanceOf(ReleasedCompletionCohortConsumer.NativeLoad.class, completion);
                    assertNotNull(nativeConsumer);
                    awaitOwnedDevicePreflight();
                }
                if(handover){if(sourceOrdering)new LinehaulSourceOrderingPostgresCases().exercise(fixture,source,password,station.targetId());else new LinehaulHandoverCommandPostgresCases().exercise(fixture,source,password,station.targetId());}
                if(historicalReceiving)LinehaulReceivingSchemaPostgresCases.installAfterPhysicalHandover(database,realm,source);
                if(mode==ReceivingCase.INCIDENT){database.flyway("latest",realm).migrate();database.flyway("latest",realm).validate();}
                if(mode==ReceivingCase.INCIDENT_ASSIGNMENT||reroute){
                    if(nativeConsumer==null)LinehaulIncidentReportPostgresCases.assignedAndReassigned(fixture,source,password,station.targetId(),hub.targetId());
                    else if(reroute)LinehaulIncidentReportPostgresCases.nativeAssigned(fixture,source,password,station.targetId(),hub.targetId(),mode==ReceivingCase.REROUTE_APPROVAL,receivingProof,completion,(f,t,d,l,p,u,a,s,ol,sc,identity)->{
                        // Genuine Network commands AFTER the original Trip exists: adding
                        // an alternative never changes the original Sorting/Seal/Trip route.
                        // V56 compares effectiveFrom against the individual admission transaction.
                        // Never spend the next command's lead time creating a previous Site or Link.
                        var finalSite=authority.executeNetwork(request,c->registry.createSite(c,UUID.randomUUID(),
                            new CarrierNetworkCommands.SiteInput("REROUTE-FINAL-A2","STATION",rerouteSite("ACTIVE",networkTime(jdbc).plusSeconds(2))),
                            "Owned original Carrier-planned Final"));
                        var alternate=authority.executeNetwork(request,c->registry.createSite(c,UUID.randomUUID(),
                            new CarrierNetworkCommands.SiteInput("REROUTE-ALT-HUB-A2","HUB",rerouteSite("ACTIVE",networkTime(jdbc).plusSeconds(2))),
                            "Owned alternate receiving Hub"));
                        Instant effective=Instant.MIN;
                        for(UUID[] ends:List.of(new UUID[]{hub.targetId(),finalSite.targetId()},new UUID[]{station.targetId(),alternate.targetId()},new UUID[]{alternate.targetId(),finalSite.targetId()})){
                            Instant startsAt=authority.executeNetwork(request,c->{
                                Instant linkAt=networkTime(jdbc).plusSeconds(3);
                                var candidate=new CarrierNetworkCommands.LinkInput(ends[0],ends[1],"ROAD_STANDARD","ARGO-SIM-COVERAGE-1","SIM-A1","SIM-DROP-A1",linkAt,null);
                                registry.createLink(c,UUID.randomUUID(),candidate,"Owned actual reroute source link");
                                return linkAt;
                            });
                            if(startsAt.isAfter(effective))effective=startsAt;
                        }
                        long ready=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                        while(networkTime(jdbc).isBefore(effective)){
                            assertTrue(System.nanoTime()<ready,"REROUTE_NETWORK_SOURCE_EFFECTIVE_DEADLINE");
                            Thread.sleep(100);
                        }
                        if(mode==ReceivingCase.REROUTE_APPROVAL)LinehaulRoutedReadPostgresCases.upgrade(f.database(),realm);
                        nativeConsumer.accept(f,t,d,l,p,u,a,s,ol,sc,identity);
                        if(mode==ReceivingCase.REROUTE_APPROVAL){
                            var stop=rerouteSite("INACTIVE",Instant.now().plusSeconds(30));
                            for(UUID protectedSite:List.of(alternate.targetId(),finalSite.targetId()))assertEquals(CarrierNetworkCommands.Code.RESOURCE_IN_USE,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.reviseSite(c,UUID.randomUUID(),protectedSite,1,stop,"Approved route remains open work after policy shutdown"))).code());
                            var future=jdbc.queryForObject("SELECT link_id FROM dispatch.carrier_site_link WHERE from_site_id=? AND to_site_id=?",UUID.class,alternate.targetId(),finalSite.targetId());
                            var changedLink=new CarrierNetworkCommands.LinkInput(alternate.targetId(),finalSite.targetId(),"ROAD_STANDARD","ARGO-SIM-COVERAGE-1","SIM-A1","SIM-DROP-A1",Instant.now().plusSeconds(30),null);
                            assertEquals(CarrierNetworkCommands.Code.RESOURCE_IN_USE,assertThrows(CarrierNetworkCommands.Failure.class,()->authority.executeNetwork(request,c->registry.reviseLink(c,UUID.randomUUID(),future,1,changedLink,"Approved future leg remains open work"))).code());
                        }
                    });
                    else LinehaulIncidentReportPostgresCases.nativeAssigned(fixture,source,password,station.targetId(),hub.targetId(),nativeConsumer);
                }
                var financeStarted=new java.util.concurrent.atomic.AtomicBoolean();
                var financeSnapshot=new java.util.concurrent.atomic.AtomicReference<String>();
                String financeDigest="SELECT coalesce(md5(jsonb_agg(to_jsonb(e) ORDER BY e.id)::text),'EMPTY') FROM finance.cod_review_evidence e WHERE e.kind<>'COVERAGE'";
                CurrentLegCommandPostgresCases.FinanceReady financeReady=null;
                if(financeContinuation!=null){
                    if(finalDevice==null || !codAssignment || !Boolean.getBoolean("test.e.business-clock"))
                        throw new IllegalStateException("E_FINANCE_ORIGINAL_CONTEXT_REQUIRED");
                    assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_review_evidence WHERE kind<>'COVERAGE'",Integer.class));
                    var originalCoverage=financeCoverage;var originalBooking=cod;
                    var originalObligation=cod.obligation();var originalShipment=cod.shipment();
                    var originalClock=Objects.requireNonNull(businessClock);
                    financeReady=workforceScope->{
                        finalDevice.requireCurrent();
                        if(!financeStarted.compareAndSet(false,true))throw new IllegalStateException("E_FINANCE_SINGLE_CONTINUATION");
                        var realEnd=NativeCodCohortProof.deadline(finalDevice.authorityEnd(),originalBooking);
                        var view=new org.springframework.transaction.support.TransactionTemplate(
                                new org.springframework.jdbc.support.JdbcTransactionManager(source))
                            .execute(t->originalCoverage.committedRemittance(originalShipment,originalObligation));
                        if(view==null || !view.organization().equals(jdbc.queryForObject(
                                "SELECT organization_id FROM finance.cod_obligation WHERE id=?",UUID.class,originalObligation)))
                            throw NativeCodRemittance.denied();
                        if(!NativeCodRemittance.settledAtCounter(jdbc,view.manager(),view.courier(),view.cashier(),
                                view.station(),view.collection(),originalBooking.amountVnd(),realEnd)
                                || !NativeCodRemittance.clean(jdbc,view.manager(),view.courier(),
                                        view.station(),realEnd))throw NativeCodRemittance.denied();
                        financeContinuation.accept(new FinanceContext(fixture,source,originalCoverage,
                                originalBooking,finalDevice,realEnd,view,workforceScope,originalClock));
                        finalDevice.requireCurrent();
                        financeSnapshot.set(jdbc.queryForObject(financeDigest,String.class));
                    };
                }
                if(receiving)new LinehaulReceivingCommandPostgresCases(completionConsumer,mode==ReceivingCase.INCIDENT,cod,finalDevice,financeReady).exercise(fixture,source,password,station.targetId(),hub.targetId(),authority,registry,request,mode==ReceivingCase.NEGATIVE,historicalReceiving||freshRestrictions,freshRestrictions||mode==ReceivingCase.INCIDENT,codAssignment||mode==ReceivingCase.ASSIGNMENT||mode==ReceivingCase.RELEASE||mode==ReceivingCase.RELEASE_WORKFLOW||mode==ReceivingCase.RELEASE_WORKFLOW_BUSINESS||mode==ReceivingCase.COMPLETION||mode==ReceivingCase.COMPLETION_BUSINESS||mode==ReceivingCase.MANIFEST_CUSTODY,mode==ReceivingCase.MANIFEST_CUSTODY?4:(mode==ReceivingCase.COMPLETION||mode==ReceivingCase.COMPLETION_BUSINESS)?3:(mode==ReceivingCase.RELEASE_WORKFLOW||mode==ReceivingCase.RELEASE_WORKFLOW_BUSINESS)?2:mode==ReceivingCase.RELEASE?1:0);
                if(codAssignment){
                    if(finalDevice==null)assertEquals(cod,NativeCodCohortProof.readOriginal(source,cod.shipment()));
                    else {
                        assertEquals(cod,NativeCodCohortProof.readCollected(source,cod.shipment()));
                        var shipmentId=cod.shipment();
                        assertThrows(org.springframework.dao.EmptyResultDataAccessException.class,
                                ()->NativeCodCohortProof.readOriginal(source,shipmentId));
                    }
                    assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment",Integer.class));
                    assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment_item WHERE shipment_id=?",Integer.class,cod.shipment()));
                    assertEquals(finalDevice==null?0:1,jdbc.queryForObject("SELECT count(*) FROM finance.cod_collection",Integer.class));
                    assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation WHERE shipment_id=? AND state='UNPAID' AND amount_vnd=53000",Integer.class,cod.shipment()));
                    assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM finance.cod_review_evidence WHERE shipment_id=? AND kind='COVERAGE'",Integer.class,cod.shipment()));
                    if(financeContinuation==null)
                        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_review_evidence WHERE kind<>'COVERAGE'",Integer.class));
                    else {
                        assertTrue(financeStarted.get(),"FINANCE_CONTINUATION_REQUIRED");
                        assertEquals(financeSnapshot.get(),jdbc.queryForObject(financeDigest,String.class),
                                "PHYSICAL_CALLER_MUST_PRESERVE_COMPLETED_FINANCE_STATE");
                    }
                    assertFalse(lifetime.isClosed(),"ASSIGNMENT_MUST_KEEP_ORIGINAL_FINANCE_DATASOURCE");


                }
                java.nio.file.Files.writeString(java.nio.file.Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")).resolve("network-open-work-safe.txt"),"PASS genuine Customer Booking/Operations SMTP/intake; two custody Parcels; site/capability/link changes denied; original receipts and immutable snapshots preserved; UNPAID unchanged\n");
            }
            }finally{if(lifetime!=null)assertTrue(lifetime.isClosed(),"FINANCE_POOL_CLEANUP_REQUIRED");}
        }
    }
    private static com.zaxxer.hikari.HikariDataSource runtimePool(javax.sql.DataSource source,String name){
        var settings=new com.zaxxer.hikari.HikariConfig();
        settings.setDataSource(source);settings.setMaximumPoolSize(4);settings.setMinimumIdle(0);settings.setPoolName(name);
        return new com.zaxxer.hikari.HikariDataSource(settings);
    }
    private static Instant networkTime(JdbcTemplate jdbc) {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT transaction_timestamp()", OffsetDateTime.class)).toInstant();
    }

    private static CarrierNetworkCommands.SiteConfiguration rerouteSite(String state, Instant from) {
        return new CarrierNetworkCommands.SiteConfiguration("Reroute receiving Site","Owned synthetic location","SIM-A2",
            null,null,"Asia/Ho_Chi_Minh",Map.of(),List.of("SITE_READ","LINEHAUL_RECEIVING"),state,from,null);
    }

    /** Coordinate device scheduling after the timed PG cases and before issuing native authority. */
    private static void awaitOwnedDevicePreflight() throws Exception {
        assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
        Path directory = Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toRealPath();
        String execution = UUID.fromString(Objects.requireNonNull(System.getenv("TASK_C_EXECUTION_ID"))).toString();
        assertEquals("native-run-" + execution, directory.getFileName().toString());
        String source = CourierNativeHttpsPreparation.sourceSha();
        var json = JsonMapper.builder().build();
        Files.writeString(directory.resolve("native-device-preflight-request-safe.json"),
            json.writeValueAsString(Map.of("source", source, "executionId", execution)),
            StandardOpenOption.CREATE_NEW, LinkOption.NOFOLLOW_LINKS);
        Path ready = directory.resolve("native-device-preflight-complete-safe.json");
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(8);
        while (!Files.isRegularFile(ready, LinkOption.NOFOLLOW_LINKS)) {
            assertTrue(System.nanoTime() < deadline, "OWNED_DEVICE_PREFLIGHT_TIMEOUT_BEFORE_NATIVE_AUTHORITY");
            Thread.sleep(250);
        }
        var proof = json.readTree(Files.readString(ready));
        assertEquals(execution, proof.required("executionId").asString());
        assertEquals(source, proof.required("source").asString());
        assertEquals("OPERATIONS_BROWSER_PASSED", proof.required("reason").asString());
        assertTrue(proof.required("originalReadOnlyBase").asBoolean());
    }
    /** SQL/ACL component test on genuine registry outputs. The held pair/clock are scoped
     * fixtures here; this does not claim issued OPS/Inventory or Sorting runtime acceptance. */
    private static void verifyNetworkEffectiveTime(javax.sql.DataSource source, AdminAdmission admission,
            UUID station, UUID link, Instant start) {
        // Station v2 is inactive at +60s. It reopens at +90s, then the first link starts at +120s.
        // Advance the business clock between projection queries, keeping the real session clock.
        for (boolean list : List.of(false, true)) {
            Clock clock = new Clock() {
                private Instant now = start.plusSeconds(60);
                public ZoneId getZone() { return ZoneOffset.UTC; }
                public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
                public Instant instant() {
                    Instant current = now;
                    now = start.plusSeconds(120);
                    return current;
                }
            };
            var network = new JdbcCarrierNetworkReads(source, clock);
            for (long version : List.of(2L, 3L)) {
                var snapshot = admission.execute(context -> {
                    CarrierNetworkReads.Access access = () -> {
                        admission.requireCurrent(context);
                        context.require(AdminReadContext.ENTRY);
                        context.require(AdminReadContext.NETWORK);
                    };
                    if (!list) return network.site(access, station);
                    var page = network.sites(access, new CarrierNetworkReads.SiteQuery(null, "STATION", "SIM-A1", 0, 10));
                    assertEquals(1, page.total());
                    assertEquals(1, page.items().size());
                    return page.items().getFirst();
                });
                assertEquals(station, snapshot.id());
                assertEquals(version, snapshot.version());
                assertEquals(version == 2 ? "INACTIVE" : "ACTIVE", snapshot.state());
                assertEquals(version == 2 ? List.of() : List.of(link),
                    snapshot.outgoing().stream().map(CarrierNetworkReads.SiteLink::id).toList(),
                    "Site and links must share one effective instant per " + (list ? "list" : "detail"));
            }
        }
    }

    private static void stationNetworkProjection(javax.sql.DataSource source,UUID origin,UUID destination,UUID link,Instant at){
        var jdbc=new JdbcTemplate(source);
        var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
        UUID parcel=UUID.randomUUID(),shipment=UUID.randomUUID();
        var routes=new com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationNetworkRoutes(source,Clock.fixed(at,ZoneOffset.UTC),true,"TEST");
        var candidate=new com.elogistic.backend.dispatch.api.StationNetworkRoutes.Candidate(parcel,shipment,origin,destination,link,1,"ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A1","SIM-B1","SIM-DROP-A1");
        var access=new com.elogistic.backend.dispatch.api.StationNetworkRoutes.Access(){
            public void requireCurrent(Object resource){assertInstanceOf(org.springframework.jdbc.datasource.ConnectionHolder.class,resource);assertSame(org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source),resource);}
            public void requireHeld(UUID p,UUID s,UUID site){assertEquals(parcel,p);assertEquals(shipment,s);assertEquals(origin,site);}
        };
        String before=jdbc.queryForObject("SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text) FROM dispatch.carrier_site_link t",String.class);
        var result=tx.execute(status->{jdbc.execute("SELECT pg_advisory_xact_lock(730021,1)");return routes.validate(access,candidate);});
        assertNotNull(result);assertEquals(3,result.originSiteVersion());assertEquals(1,result.destinationSiteVersion());assertEquals(1,result.linkVersion());
        var stale=new com.elogistic.backend.dispatch.api.StationNetworkRoutes.Candidate(parcel,shipment,origin,destination,link,2,"ARGO-SIM-COVERAGE-1","ROAD_STANDARD","SIM-A1","SIM-B1","SIM-DROP-A1");
        assertEquals(com.elogistic.backend.dispatch.api.StationNetworkRoutes.Code.ROUTE_STALE,
            assertThrows(com.elogistic.backend.dispatch.api.StationNetworkRoutes.Failure.class,()->tx.execute(status->{jdbc.execute("SELECT pg_advisory_xact_lock(730021,1)");return routes.validate(access,stale);})).code());
        assertEquals(before,jdbc.queryForObject("SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text) FROM dispatch.carrier_site_link t",String.class));
    }
    static CarrierNetworkCommands.SiteConfiguration site(String name,String area,String state,Instant starts,boolean intake){return new CarrierNetworkCommands.SiteConfiguration(name,"Owned synthetic location",area,null,null,"Asia/Ho_Chi_Minh",Map.of("MON",List.of("08:00-17:00")),intake?List.of("SITE_READ","STATION_INTAKE"):List.of("SITE_READ"),state,starts,null);}
}
