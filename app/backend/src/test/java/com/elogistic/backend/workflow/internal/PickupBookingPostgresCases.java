package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.dispatch.api.PickupCourierSchedule;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands.Selection;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands.Replacement;
import com.elogistic.backend.dispatch.api.PickupPoolReads;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.web.CourierPickupCommandsHttp;
import com.elogistic.backend.workflow.internal.web.CourierPickupHttp;
import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcPilotCoverage;
import com.elogistic.backend.workflow.internal.web.BusinessPreparationHttp;
import com.elogistic.backend.workflow.internal.web.BusinessShippingHttp;
import com.elogistic.backend.workflow.internal.web.PilotShippingHttp;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.finance.internal.infrastructure.*;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.BookedService;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.internal.PilotBookingConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.internal.application.*;
import com.elogistic.backend.orders.internal.infrastructure.*;
import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.internal.application.PilotQuoteApplication;
import com.elogistic.backend.pricing.internal.domain.PickupPricing;
import com.elogistic.backend.pricing.internal.domain.QuoteSnapshotPolicy.*;
import com.elogistic.backend.pricing.internal.infrastructure.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** V88 integration. The scoped sender and Dispatch history callback are test boundaries.
 * No INSERT of Orders, Pricing, Finance, Assignment or Delivery facts in test code. */
public final class PickupBookingPostgresCases {
    private final DataSource source;
    private final TransactionTemplate tx;
    private final JdbcTemplate jdbc;
    private final Clock clock = Clock.systemUTC();
    private final UUID customer, organization;
    private final PickupSelection.Choice choice;
    private final PilotQuotes.Route route = new PilotQuotes.Route("ARGO-SIM-COVERAGE-1","SIM-A1","SIM-A2","INTRA",null);
    private final BookedService service;
    private final AtomicReference<PickupAssignmentHistory.History> assignment = new AtomicReference<>();
    private final AtomicBoolean policyActive = new AtomicBoolean(true);
    private final AtomicBoolean interrupt = new AtomicBoolean();
    private final AtomicReference<Snapshot> issued = new AtomicReference<>();
    private final FreshDeliveryBaselineWorkflow baselines;
    private final CodDispatchConfiguration unifiedConfig;
    private final PickupBookingWorkflow workflow;
    private final JdbcDeliveryRestrictionReads restrictions;
    private final Map<String,byte[]> keys;
    private final JdbcPilotQuoteStore store;
    private final JdbcShippingDraftStore drafts;
    private final PilotShipments personal;
    private final JdbcBusinessPreparations preparations;
    private final JdbcBusinessShipments business;
    private final JdbcBusinessWorkspaces workspaces;
    private final JdbcPilotObligations obligations;
    private final JdbcBusinessObligations commercial;
    private final ShippingDrafts.Contact contact = new ShippingDrafts.Contact("Synthetic test","0901234567",
            new ShippingDrafts.Address("VN","Area","Locality","Synthetic pickup address"));
    private final List<ShippingDrafts.Parcel> boxes = List.of(
            new ShippingDrafts.Parcel("Test one",1,500,100,100,100,0),
            new ShippingDrafts.Parcel("Test two",1,600,100,100,100,0));
    private final List<PilotQuotes.Parcel> facts = boxes.stream().map(b -> new PilotQuotes.Parcel(
            b.weightGrams(), b.lengthMm(), b.widthMm(), b.heightMm())).toList();

    private PickupBookingPostgresCases(DataSource source, UUID customer, UUID org, UUID slot) {
        this(source,customer,org,slot,null);
    }
    private PickupBookingPostgresCases(DataSource source, UUID customer, UUID org, UUID slot,RoadService selected) {
        this(source,customer,org,slot,selected,false);
    }
    private PickupBookingPostgresCases(DataSource source, UUID customer, UUID org, UUID slot,RoadService selected,boolean unified) {
        service=new BookedService(route.datasetVersion(),selected==null?"ROAD_STANDARD":selected.name(),"SIM-A1","SIM-A2");
        this.source = source;
        this.customer = customer;
        organization = org;
        choice = new PickupSelection.Choice(slot,1);
        tx = new TransactionTemplate(new JdbcTransactionManager(source));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        jdbc = new JdbcTemplate(source);
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        keys = Map.of("v1",key);
        unifiedConfig = unified ? unifiedPolicy() : null;
        restrictions = new JdbcDeliveryRestrictionReads(source,true,() ->
                Optional.of(new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1")),5,
                unifiedConfig == null ? terms -> Optional.empty() : unifiedConfig.codRestrictionPolicy());
        var terminal = new JdbcTerminalDeliveryFacts(source,"TEST",() -> true);
        var baselines = new JdbcCurrentDeliveryFacts(source,new JdbcDestinationDeliveryFacts(source,true,"TEST"),
                terminal,"TEST",() -> true);
        this.baselines = new FreshDeliveryBaselineWorkflow(terminal,baselines);
        store = new JdbcPilotQuoteStore(source,keys,"v1",selected!=null);
        var tariffVersion = tx.execute(s -> store.rules(clock.instant()).version());
        workflow = new PickupBookingWorkflow(source, new JdbcOperationsCoverageReads(source,true,"TEST"),
                new JdbcCarrierNetworkReads(source,clock),new JdbcFreshPickupBookings(source,"TEST",
                () -> Optional.of("PICKUP-TEST-1"),restrictions),this.baselines,
                selected==null ? this::history : new JdbcPickupAssignmentHistory(source,"TEST",
                        () -> Optional.of("PICKUP-TEST-1"),true),
                new PickupPolicy("TEST","PICKUP-TEST-1","ROAD_STANDARD",tariffVersion,
                        0,Instant.EPOCH,clock.instant().plus(Duration.ofDays(30)),selected!=null),
                new JdbcSenderPickupRequests(source, new JdbcPickupRequestReads(source,"TEST",
                        () -> policyActive.get() ? Optional.of("PICKUP-TEST-1") : Optional.empty())));
        drafts = new JdbcShippingDraftStore(source);
        personal = new PilotBookingApplication(drafts,new JdbcPilotShipmentStore(source,restrictions),clock,true);
        var protection = new BusinessPreparationProtection(keys,"v1");
        preparations = new JdbcBusinessPreparations(source,clock,protection);
        business = new JdbcBusinessShipments(source,preparations,protection,clock,true,restrictions);
        workspaces = new JdbcBusinessWorkspaces(source,true,"TEST");
        obligations = new JdbcPilotObligations(source,clock,true);
        commercial = new JdbcBusinessObligations(source,clock,true);
    }

    private PickupAssignmentHistory history(Current original, PickupAssignmentHistory.Exclusive exclusive) {
        return new PickupAssignmentHistory() {
            public void initializeFresh(FreshBooking access, Snapshot booked) {
                assertEquals(original.snapshot(),booked);
                var resource = exclusive.requireLocked(booked.request().id());
                access.requireNewBooking(resource,booked);
                assertEquals(2,booked.parcels().size());
                if (interrupt.get()) throw new IllegalStateException("HISTORY_INTERRUPTED");
                issued.set(booked);
            }
            public Observation read(Access a, Snapshot locked) {
                assertEquals(1,original.snapshot().request().version());
                assertEquals(original.snapshot().booking(),locked.booking());
                a.requireCurrent(exclusive.requireLocked(locked.request().id()),locked);
                return new Observation(locked,Objects.requireNonNull(assignment.get()));
            }
        };
    }

    private final class Personal implements ShippingDrafts.Access, BusinessWorkspaces.Access, PilotQuotes.Access {
        final UUID request = randomUUID();
        public UUID requestId() { return request; }
        public void requireCurrent() { assertTrue(TransactionSynchronizationManager.hasResource(source)); }
        public void meaningfulAction() { requireCurrent(); }
        public UUID accountId() { return customer; }
        public boolean eligibleAccount(UUID account) { return customer.equals(account); }
    }

    private final class Business implements BusinessPreparations.Access, BusinessQuotes.Access, com.elogistic.backend.finance.api.BusinessObligations.Access {
        final UUID request = randomUUID();
        final BusinessWorkspaces.Scope scope;
        Business(BusinessWorkspaces.Scope scope) { this.scope = scope; }
        public UUID requestId() { return request; }
        public BusinessWorkspaces.Scope scope() { return scope; }
        public UUID actorAccountId() { return customer; }
        public UUID organizationId() { return organization; }
        public void meaningfulAction() { requireCurrent(); }
        public void requireCurrent() { scope.requireCurrent(); }
        public void requirePermission(String permission, UUID facility) {
            requireCurrent();
            assertTrue(scope.permits(permission,facility));
        }
    }

    private PilotQuotes.Rules pickupRules() {
        var code=RoadService.valueOf(service.serviceCode());
        return code==RoadService.ROAD_STANDARD ? store.rules(clock.instant()) : store.dropOffOffers(clock.instant()).get(code);
    }

    private PickupPricing policy() {
        var tariff = pickupRules();
        return new PickupPricing("TEST",List.of(new PickupRate(service.serviceCode(),tariff.version(),
                new PickupFee("PICKUP-TEST-1",0),Instant.EPOCH,null)));
    }

    private record Operation(Ref draft, UUID quote, UUID key) {}

    // Controller integration with an isolated authenticated-subject fixture. Not an HTTPS or IAM acceptance.
    private final class Admission implements CustomerAdmission {
        private Context active;
        public <T> T execute(String ignored, UUID request, Set<UUID> references, Function<Context,T> work) {
            assertNull(active);
            assertTrue(Set.of(customer).containsAll(references));
            return tx.execute(status -> {
                var subject = new Subject(customer,"Sender","sender@example.invalid",1,true);
                active = new Context(request,randomUUID(),subject,Map.of(customer,subject));
                try { return work.apply(active); }
                finally { active = null; }
            });
        }
        public void requireCurrent(Context context) {
            assertNotNull(active);
            assertSame(active,context);
            assertTrue(TransactionSynchronizationManager.hasResource(source));
        }
        public void meaningfulAction(Context context) { requireCurrent(context); }
    }

    private static <T> T invoke(java.util.concurrent.Callable<T> operation) {
        try { return operation.call(); }
        catch (RuntimeException failure) { throw failure; }
        catch (Exception failure) { throw new AssertionError(failure); }
    }

    private final JsonMapper mapper = JsonMapper.builder().build();

    private MockHttpServletRequest command(UUID key, Ref draft, Object payload) {
        var request = new MockHttpServletRequest("POST","/");
        request.addHeader("Idempotency-Key",key.toString());
        request.addHeader("If-Match","\"v"+draft.version()+"\"");
        request.setContentType("application/json");
        request.setContent(mapper.writeValueAsBytes(payload));
        return request;
    }

    private MockHttpServletRequest scheduleRequest(Ref draft) {
        var request = new MockHttpServletRequest("GET","/");
        request.addHeader("If-Match","\"v"+draft.version()+"\"");
        request.addParameter("originCode",route.originCode());
        request.addParameter("destinationCode",route.destinationCode());
        return request;
    }

    private void checkSchedule(org.springframework.http.ResponseEntity<PickupBookingWorkflow.Schedule> response,
                               boolean full) {
        assertEquals("no-store",response.getHeaders().getCacheControl());
        var schedule = response.getBody();
        assertEquals(0,schedule.page());
        assertFalse(schedule.hasMore());
        assertEquals(full ? 1 : 2,schedule.items().size());
        if (full) return;
        var slot = schedule.items().getFirst();
        assertEquals(choice.slotId(),slot.slotId());
        assertEquals(choice.slotVersion(),slot.slotVersion());
        assertEquals("Asia/Ho_Chi_Minh",slot.zoneId());
        assertTrue(slot.endsAt().isAfter(slot.startsAt()));
        assertEquals(Set.of("slotId","slotVersion","startsAt","endsAt","zoneId"),
                mapper.readTree(mapper.writeValueAsBytes(slot)).propertyNames());
    }

    private MockHttpServletRequest quoteRequest(UUID key, Ref draft) {
        return command(key,draft,Map.of("originCode",route.originCode(),"destinationCode",route.destinationCode(),
                "ordinaryGoodsConfirmed",true,"pickup",choice));
    }

    private void assertProjection(Map<String,Object> body) {
        assertEquals(Set.of("startsAt","endsAt","zoneId","surchargeVnd"),((Map<?,?>)body.get("pickup")).keySet());
        String serialized = mapper.writeValueAsString(body);
        for (String forbidden : List.of("pickupSelection","slotId","stationId","coverageId","stationVersion","slotVersion"))
            assertFalse(serialized.contains(forbidden),forbidden);
    }

    private PilotShippingHttp personalHttp(PilotQuotes quotes) {
        var user = new Admission();
        var http = new PilotShippingHttp(user, () -> new CustomerRequestContext.Request(randomUUID(),"fixture"),
                new ShippingDraftApplication(drafts,new ProtectedShippingDraftFingerprints(keys,"v1"),clock),
                new JdbcPilotCoverage(source,user,clock,null,"TEST"),quotes,personal,null,obligations,clock);
        http.pickup(workflow);
        http.deliveryBaselines(baselines);
        return http;
    }

    private BusinessShippingHttp businessHttp(BusinessQuotes quotes) {
        var user = new Admission();
        var admission = new BusinessPreparationHttp(user, () -> new CustomerRequestContext.Request(randomUUID(),"fixture"),
                workspaces,preparations,null);
        var http = new BusinessShippingHttp(admission,preparations,quotes,business,commercial,
                new JdbcPilotCoverage(source,user,clock,null,"TEST"),clock,null);
        http.pickup(workflow);
        http.deliveryBaselines(baselines);
        return http;
    }

    public interface SenderConsent {
        void submit(UUID shipment, UUID slot) throws Exception;
    }
    @FunctionalInterface
    public interface DispatcherConfirmation {
        UUID confirm(PickupCourierSchedule.Roster roster, com.elogistic.backend.dispatch.api.PickupPoolReads.Recovery pending) throws Exception;
    }

    public record RevocationChecks(CourierAdmission alternate, Callable<Void> cleanup) {}

    /** Disposable V118 or V127 only. Each write goes through the issuing domain on its own transaction. */
    public static void recoverPickup(DataSource source, UUID customer, UUID organization, UUID slot,
            UUID stationId, UUID driver, UUID alternate, OperationalStaffAdmission ops, CourierAdmission courier,
            RevocationChecks checks, SenderConsent sender, DispatcherConfirmation dispatcher) throws Exception {
        var pilot = new PickupBookingPostgresCases(source,customer,organization,slot,RoadService.ROAD_ECO);
        var jdbc = pilot.jdbc;
        var op = pilot.tx.execute(s -> pilot.roadPersonal(RoadService.ROAD_ECO));
        var shipment = pilot.bookPersonal(op).id();
        var station = new Ref(stationId,1);
        var request = new Ref(jdbc.queryForObject(
                "SELECT request_id FROM orders.pickup_request_revision WHERE shipment_id=?",UUID.class,shipment),1);
        var slots = jdbc.query("""
                SELECT slot_id,revision,starts_at,ends_at,zone_id FROM merchant.pickup_slot_revision
                WHERE station_id=? AND service_code='ROAD_ECO' ORDER BY starts_at
                """,(r,n) -> new Slot(new Ref(r.getObject(1,UUID.class),r.getLong(2)),
                r.getTimestamp(3).toInstant(),r.getTimestamp(4).toInstant(),ZoneId.of(r.getString(5))),stationId);
        assertEquals(slot,slots.getFirst().ref().id());
        var schedule = new PickupCourierSchedule.Roster("TEST",1,slots.stream()
                .flatMap(s -> (s.equals(slots.getFirst()) ? List.of(driver,alternate) : List.of(driver)).stream()
                        .map(person -> new PickupCourierSchedule.Shift(person,station,s,10,List.of()))).toList());
        var network = new JdbcCarrierNetworkReads(source,Clock.systemUTC());
        var eligibility = new PickupDispatchContext(new JdbcOperationsCoverageReads(source,true,"TEST"),
                network,()->Optional.of(schedule));
        var orders = new JdbcPickupRequestReads(source,"TEST",()->Optional.of("PICKUP-TEST-1"));
        var commands = new JdbcPickupStationCommands(source,"TEST",()->Optional.of("PICKUP-TEST-1"),
                PickupRequestLock.change(source),orders,network,eligibility);
        var pool = new JdbcPickupPool(source,"TEST",()->true,orders,eligibility,network,()->false,true);
        var operator = new PickupPoolWorkflow(ops,pool);
        String events="SELECT kind FROM dispatch.pickup_assignment WHERE request_id=? ORDER BY kind";
        assertEquals(List.of("BOOK"),jdbc.queryForList(events,String.class,request.id()));
        var choices = operator.candidates(new StaffRequestContext.Request(randomUUID(),"scoped-issued-ops"),
                () -> new com.elogistic.backend.dispatch.api.PickupPoolReads.Candidates(station,request,null,25));
        assertNull(choices.nextAfter());
        assertEquals(2,choices.items().size());
        assertEquals(choices.items().getFirst().id(),choices.recommendedCourierId());
        assertEquals(List.of("BOOK"),jdbc.queryForList(events,String.class,request.id()));
        System.out.println("PICKUP_CANDIDATE_READ_TWO_ELIGIBLE_NO_WRITE=PASS");
        var first = ops.execute("scoped-issued-ops",randomUUID(),c->commands.assign(
                PickupDispatchContext.dispatcher(ops,c),station,request,alternate,randomUUID())).assignment();
        var replace = new PickupAssignmentCommands.Selection(station,request,driver,randomUUID(),
                new PickupAssignmentCommands.Replacement(first,"Change of shift before first scan"));
        class AbortChange extends RuntimeException {}
        assertThrows(AbortChange.class,()->ops.execute("scoped-issued-ops",randomUUID(),c->{
            commands.resolve(PickupDispatchContext.dispatcher(ops,c),replace,true);
            throw new AbortChange();
        }));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.pickup_assignment WHERE request_id=? AND kind='ASSIGN'",Integer.class,request.id()));
        var changed = ops.execute("scoped-issued-ops",randomUUID(),c->commands.resolve(
                PickupDispatchContext.dispatcher(ops,c),replace,true));
        var assignment = assertInstanceOf(com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Receipt.class,changed).assignment();
        assertEquals(2,assignment.version());
        assertNotEquals(first.id(),assignment.id());
        for (boolean submit:List.of(false,true)) assertEquals(changed,ops.execute("scoped-issued-ops",randomUUID(),
                c->commands.resolve(PickupDispatchContext.dispatcher(ops,c),replace,submit)));
        // Direct adapter call, before PickupAssignmentConfiguration maps this to PRECONDITION_STALE.
        var staleSelection = assertThrows(IllegalStateException.class,()->ops.execute("scoped-issued-ops",randomUUID(),
                c->commands.resolve(PickupDispatchContext.dispatcher(ops,c),new PickupAssignmentCommands.Selection(
                        station,request,driver,randomUUID(),replace.replacement()),true)));
        assertEquals("PICKUP_STALE_SELECTION", staleSelection.getMessage());
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pickup_assignment WHERE request_id=? AND kind='ASSIGN'",Integer.class,request.id()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?",Integer.class,shipment));
        if (checks!=null) {
            pilot.revokePickup(ops,courier,checks,commands,pool,replace,assignment,alternate,shipment,slots.getFirst());
            return;
        }
        var http=pilot.personalHttp(new PilotQuoteApplication(pilot.store,pilot.clock,true,pilot.tx.execute(s->pilot.policy())));
        var id=shipment.toString();
        assertNull(http.pickupStatus(id,pilot.version(1)).getBody().recovery());
        assertEquals(3,slots.size());
        var target=slots.get(1).ref();
        var payload=Map.of("slotId",target.id(),"slotVersion",target.version());
        assertThrows(RuntimeException.class,()->http.consentPickup(id,pilot.command(randomUUID(),request,payload)));
        pilot.awaitDatabaseTime(slots.getFirst().start());
        var failure=new CourierPickupCommandsHttp(courier,
                ()->new StaffRequestContext.Request(randomUUID(),"scoped-source-driver"),commands);
        pilot.goodsNotReady(failure,assignment);
        var staff = new StaffRequestContext.Request(randomUUID(),"scoped-issued-ops");
        assertTrue(operator.recoveries(staff,station).isEmpty());
        assertEquals(PickupAssignmentHistory.Recovery.AVAILABLE,http.pickupStatus(id,pilot.version(1)).getBody().recovery());
        var key=randomUUID();
        var receipt=http.consentPickup(id,pilot.command(key,request,payload)).getBody();
        assertEquals(receipt,http.consentPickup(id,pilot.command(key,request,payload)).getBody());
        var status=http.pickupStatus(id,pilot.version(1)).getBody();
        assertEquals(1,status.version());
        assertFalse(status.changeAllowed());
        assertEquals(PickupAssignmentHistory.Recovery.PENDING,status.recovery());
        var consent=operator.recoveries(staff,station).getFirst();
        assertEquals(request.id(),consent.requestId());
        var action=randomUUID();
        assertThrows(PickupAssignmentCommands.Rejected.class,()->operator.confirm(staff,station,randomUUID(),action));
        class Rollback extends RuntimeException {}
        assertThrows(Rollback.class,()->ops.execute("scoped-issued-ops",randomUUID(),c->{
            assertEquals(consent,pool.confirm(PickupDispatchContext.dispatcher(ops,c),station,consent.consentId(),action));
            throw new Rollback();
        }));
        assertEquals(1,http.pickupStatus(id,pilot.version(1)).getBody().version());
        assertEquals(consent,operator.confirm(staff,station,consent.consentId(),action));
        assertEquals(consent,operator.confirm(staff,station,consent.consentId(),action));
        assertThrows(PickupAssignmentCommands.Rejected.class,()->operator.confirm(staff,station,consent.consentId(),randomUUID()));
        assertTrue(operator.recoveries(staff,station).isEmpty());
        var next=http.pickupStatus(id,pilot.version(2)).getBody();
        assertEquals(2,next.version());
        assertEquals(slots.get(1).start(),next.startsAt());
        assertFalse(next.changeAllowed());
        assertNull(next.recovery());
        var revised=new Ref(request.id(),2);
        var second=ops.execute("scoped-issued-ops",randomUUID(),c->commands.assign(
                PickupDispatchContext.dispatcher(ops,c),station,revised,driver,randomUUID())).assignment();
        assertNotEquals(assignment,second);
        assertEquals(List.of("ASSIGN","ASSIGN","ASSIGN","BOOK","CLOSE","CONSENT"),jdbc.queryForList(
                "SELECT kind FROM dispatch.pickup_assignment WHERE request_id=? ORDER BY kind",String.class,request.id()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?",Integer.class,shipment));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.pickup_attempt WHERE shipment_id=? AND kind='FAIL'",Integer.class,shipment));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pickup_attempt WHERE shipment_id=? AND received",Integer.class,shipment));
        System.out.println("PICKUP_FAILURE_CONSENT_CLOSE_REASSIGN=PASS");

        // The original FAIL must never make the next assignment eligible while still open.
        var remaining=slots.getLast().ref();
        var proposed=Map.of("slotId",remaining.id(),"slotVersion",remaining.version());
        pilot.awaitDatabaseTime(slots.get(1).start());
        assertNull(http.pickupStatus(id,pilot.version(2)).getBody().recovery());
        assertThrows(RuntimeException.class,()->http.consentPickup(id,pilot.command(randomUUID(),revised,proposed)));
        var outcome=System.getProperty("test.pickup.recovery.outcome","MISSED");
        if ("GOODS_NOT_READY".equals(outcome)) {
            pilot.goodsNotReady(failure,second);
            assertEquals(1,jdbc.queryForObject("""
                    SELECT count(*) FROM dispatch.pickup_attempt
                    WHERE assignment_id=? AND shipment_id=? AND courier_id=? AND kind='FAIL'
                      AND reason='GOODS_NOT_READY' AND NOT received AND recorded_at>=? AND recorded_at<?
                    """,Integer.class,second.id(),shipment,driver,java.sql.Timestamp.from(slots.get(1).start()),
                    java.sql.Timestamp.from(slots.get(1).end())));
        } else {
            assertEquals("MISSED",outcome);
            pilot.awaitDatabaseTime(slots.get(1).end());
        }
        assertEquals(PickupAssignmentHistory.Recovery.AVAILABLE,http.pickupStatus(id,pilot.version(2)).getBody().recovery());
        assertTrue(operator.recoveries(staff,station).isEmpty());
        assertThrows(PickupAssignmentCommands.Rejected.class,()->operator.confirm(staff,station,consent.consentId(),randomUUID()));
        assertThrows(RuntimeException.class,()->http.consentPickup(id,pilot.command(key,revised,proposed)));
        sender.submit(shipment,remaining.id());
        var pending=http.pickupStatus(id,pilot.version(2)).getBody();
        assertEquals(2,pending.version());
        assertEquals(slots.get(1).start(),pending.startsAt());
        assertEquals(PickupAssignmentHistory.Recovery.PENDING,pending.recovery());
        var proposal=operator.recoveries(staff,station).getFirst();
        assertEquals(revised.id(),proposal.requestId());
        assertEquals(revised.version(),proposal.requestVersion());
        assertNotEquals(consent.consentId(),proposal.consentId());
        var closeKey=dispatcher.confirm(schedule,proposal);
        var latest=http.pickupStatus(id,pilot.version(3)).getBody();
        assertEquals(3,latest.version());
        assertEquals(slots.getLast().start(),latest.startsAt());
        assertFalse(latest.changeAllowed());
        assertEquals(proposal,operator.confirm(staff,station,proposal.consentId(),closeKey));
        var third=jdbc.queryForObject("""
                SELECT assignment_id FROM dispatch.pickup_assignment
                WHERE kind='ASSIGN' AND request_id=? AND request_revision=3 AND shipment_id=?
                  AND station_id=? AND courier_id=?
                """,UUID.class,request.id(),shipment,stationId,driver);
        assertNotNull(third);
        assertNotEquals(second.id(),third);
        assertEquals("MISSED".equals(outcome)?0:1,jdbc.queryForObject(
                "SELECT count(*) FROM dispatch.pickup_attempt WHERE assignment_id=?",Integer.class,second.id()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?",Integer.class,shipment));
        assertEquals(List.of("ASSIGN","ASSIGN","ASSIGN","ASSIGN","BOOK","CLOSE","CLOSE","CONSENT","CONSENT"),jdbc.queryForList(
                "SELECT kind FROM dispatch.pickup_assignment WHERE request_id=? ORDER BY kind",String.class,request.id()));
        System.out.println("PICKUP_"+outcome+"_CONSENT_CLOSE_REASSIGN=PASS");
    }

    private void revokePickup(OperationalStaffAdmission ops, CourierAdmission courier, RevocationChecks checks,
            JdbcPickupStationCommands commands, JdbcPickupPool pool, Selection replace, Ref assignment,
            UUID alternate, UUID shipment, Slot slot) throws Exception {
        var station=replace.station();
        var request=replace.request();
        var revoke=new Selection(station,request,replace.courierId(),randomUUID(),
                new Replacement(assignment,"Driver unavailable before pickup",true));
        var staff=new StaffRequestContext.Request(randomUUID(),"scoped-issued-ops");
        var operator=new PickupPoolWorkflow(ops,pool);
        StaffRequestContext driver=()->new StaffRequestContext.Request(randomUUID(),"scoped-source-driver");
        var reads=new CourierPickupHttp(courier,driver,commands);
        var attempts=new CourierPickupCommandsHttp(courier,driver,commands);
        var other=new CourierPickupHttp(checks.alternate(),
                ()->new StaffRequestContext.Request(randomUUID(),"scoped-alternate-driver"),commands);
        var previous=assignment.id().toString();
        var detail=reads.detail(previous,new MockHttpServletRequest()).getBody();
        assertEquals(shipment,detail.shipmentId());
        assertTrue(other.list(new MockHttpServletRequest()).getBody().items().isEmpty());
        class Dispatch {
            FirstPickupAssignment.Lookup resolve(Selection selection,boolean submit) {
                return ops.execute(staff.encodedAccess(),randomUUID(),c->commands.resolve(
                        PickupDispatchContext.dispatcher(ops,c),selection,submit));
            }
            long open() {
                return ops.execute(staff.encodedAccess(),randomUUID(),c->pool.summary(
                        PickupDispatchContext.dispatcher(ops,c),station).open());
            }
        }
        var dispatch=new Dispatch();
        long before=dispatch.open();
        var wrong=new Selection(station,request,alternate,randomUUID(),revoke.replacement());
        assertEquals(PickupAssignmentCommands.Code.PRECONDITION_STALE,
                assertThrows(PickupAssignmentCommands.Rejected.class,()->dispatch.resolve(wrong,true)).code());
        class Abort extends RuntimeException {}
        assertThrows(Abort.class,()->ops.execute(staff.encodedAccess(),randomUUID(),c->{
            commands.resolve(PickupDispatchContext.dispatcher(ops,c),revoke,true);
            throw new Abort();
        }));
        assertEquals(FirstPickupAssignment.Missing.VERIFIED_UNUSED,dispatch.resolve(revoke,false));
        var start=new CyclicBarrier(2);
        Callable<FirstPickupAssignment.Lookup> submit=()->{
            start.await(10,TimeUnit.SECONDS);
            return dispatch.resolve(revoke,true);
        };
        FirstPickupAssignment.Receipt saved;
        try (var workers=Executors.newFixedThreadPool(2)) {
            var a=workers.submit(submit);
            var b=workers.submit(submit);
            saved=assertInstanceOf(FirstPickupAssignment.Receipt.class,a.get(30,TimeUnit.SECONDS));
            assertEquals(saved,b.get(30,TimeUnit.SECONDS));
        }
        assertEquals(new Ref(assignment.id(),assignment.version()+1),saved.assignment());
        assertEquals(saved,dispatch.resolve(revoke,false));
        var changedReason=new Selection(station,request,replace.courierId(),revoke.operationKey(),
                new Replacement(assignment,"Different reason",true));
        assertEquals("PICKUP_IDEMPOTENCY_CONFLICT",assertThrows(IllegalStateException.class,
                ()->dispatch.resolve(changedReason,true)).getMessage());
        assertEquals(before+1,dispatch.open());
        var row=operator.list(staff,()->new PickupPoolReads.Query(station,null,null,1,request.id())).items().getFirst();
        assertEquals(slot,row.slot());
        assertEquals(request,row.request());
        assertEquals(detail.parcelCount(),row.parcelCount());
        assertEquals(2,operator.candidates(staff,()->new PickupPoolReads.Candidates(station,request,null,25)).items().size());
        assertTrue(reads.list(new MockHttpServletRequest()).getBody().items().isEmpty());
        assertEquals("RESOURCE_NOT_FOUND",assertThrows(RuntimeException.class,
                ()->reads.detail(previous,new MockHttpServletRequest())).getMessage());
        assertEquals("RESOURCE_NOT_FOUND",assertThrows(RuntimeException.class,
                ()->goodsNotReady(attempts,assignment)).getMessage());
        assertEquals("STATE_CONFLICT",assertThrows(RuntimeException.class,
                ()->attempts.recover(previous,randomUUID().toString(),new MockHttpServletRequest())).getMessage());
        var next=assertInstanceOf(FirstPickupAssignment.Receipt.class,dispatch.resolve(
                new Selection(station,request,alternate,randomUUID()),true)).assignment();
        assertEquals(1,next.version());
        assertNotEquals(replace.replacement().previous().id(),next.id());
        assertEquals(next.id(),other.list(new MockHttpServletRequest()).getBody().items().getFirst().assignmentId());
        assertEquals(before,dispatch.open());
        assertEquals(saved,dispatch.resolve(revoke,true));
        assertEquals(assignment,assertInstanceOf(FirstPickupAssignment.Receipt.class,dispatch.resolve(replace,false)).assignment());
        assertEquals("PICKUP_STALE_SELECTION",assertThrows(IllegalStateException.class,()->dispatch.resolve(
                new Selection(station,request,replace.courierId(),randomUUID(),revoke.replacement()),true)).getMessage());
        awaitDatabaseTime(slot.start());
        var second=new CourierPickupCommandsHttp(checks.alternate(),
                ()->new StaffRequestContext.Request(randomUUID(),"scoped-alternate-driver"),commands);
        goodsNotReady(second,next);
        var tooLate=new Selection(station,request,alternate,randomUUID(),new Replacement(next,"After execution",true));
        assertEquals(PickupAssignmentCommands.Code.PRECONDITION_STALE,
                assertThrows(PickupAssignmentCommands.Rejected.class,()->dispatch.resolve(tooLate,true)).code());
        assertEquals(List.of("ASSIGN","ASSIGN","BOOK","REVOKE","ASSIGN"),jdbc.queryForList("""
                SELECT kind FROM dispatch.pickup_assignment WHERE request_id=?
                ORDER BY assignment_cycle,kind='REVOKE',kind,assignment_version
                """,String.class,request.id()));
        assertEquals(detail.parcelCount(),jdbc.queryForObject("""
                SELECT count(*) FROM dispatch.pickup_assignment a JOIN dispatch.pickup_assignment_item USING (entry_id,shipment_id)
                WHERE a.kind='REVOKE' AND a.request_id=? AND shipment_id=? AND a.previous_assignment_id=?
                  AND a.dispatcher_id=? AND a.courier_id=? AND a.operation_key=? AND a.reassignment_reason=?
                """,Integer.class,request.id(),shipment,assignment.id(),saved.original().dispatcher(),
                replace.courierId(),revoke.operationKey(),revoke.replacement().reason()));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.pickup_request_revision WHERE request_id=?",Integer.class,request.id()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pickup_attempt WHERE assignment_id=?",Integer.class,assignment.id()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?",Integer.class,shipment));
        checks.cleanup().call();
        for (boolean write:List.of(false,true)) {
            var denied=assertThrows(RuntimeException.class,()->dispatch.resolve(revoke,write));
            assertTrue(denied instanceof com.elogistic.backend.identity.api.IdentityCommandFailure
                    || denied instanceof com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged);
        }
    }

    private void goodsNotReady(CourierPickupCommandsHttp failure, Ref assignment) {
        var input=new MockHttpServletRequest();
        input.addHeader("Idempotency-Key",randomUUID().toString());
        input.addHeader("If-Match","\""+assignment.version()+"\"");
        input.setContent(mapper.writeValueAsBytes(Map.of("reason","GOODS_NOT_READY")));
        var result=failure.failure(assignment.id().toString(),input).getBody();
        assertEquals("FAIL",result.get("kind"));
        assertEquals("GOODS_NOT_READY",result.get("reason"));
    }

    private void awaitDatabaseTime(Instant boundary) throws InterruptedException {
        var deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while (jdbc.queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant().isBefore(boundary)) {
            assertTrue(System.nanoTime()<deadline,"Pickup slot boundary not reached");
            Thread.sleep(150);
        }
    }

    private CodDispatchConfiguration unifiedPolicy() {
        var now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var env = new MockEnvironment().withProperty("shipping.pilot.environment","TEST")
                .withProperty("customer.rollout","SANDBOX")
                .withProperty("shipping.pilot.cod-dispatch-enabled","true")
                .withProperty("shipping.pilot.cod-booking-enabled","true")
                .withProperty("shipping.pilot.unified-cod-enabled","true")
                .withProperty("shipping.pilot.cod-policy-reference","BUSINESS_COD_CASH_V1")
                .withProperty("shipping.pilot.cod-policy-from",now.minusSeconds(120).toString())
                .withProperty("shipping.pilot.cod-policy-until",now.plusSeconds(3600).toString());
        env.setActiveProfiles("test","postgres","customer","identity");
        Map.of("delivery-restrictions","M3-OPS09A-LOCAL-20261204","current-delivery-facts","M4-CURRENT-DELIVERY-FACTS-20261206")
                .forEach((key,reference) -> {
                    env.setProperty("shipping.pilot."+key+"-enabled","true");
                    env.setProperty("shipping.pilot."+key+"-policy-reference",reference);
                    env.setProperty("shipping.pilot."+key+"-policy-version","1");
                });
        return new CodDispatchConfiguration(env,clock);
    }

    public static void unifiedCod(DataSource source, UUID customer, List<UUID> orgs) throws Exception {
        var jdbc = new JdbcTemplate(source);
        for (var product : RoadService.values()) {
            var slot = jdbc.queryForObject("""
                SELECT slot_id FROM merchant.pickup_slot_revision WHERE service_code=? AND revision=1
                  AND (starts_at AT TIME ZONE zone_id)::date=(statement_timestamp() AT TIME ZONE zone_id)::date+6
                  AND extract(hour from starts_at AT TIME ZONE zone_id)=8
                """,UUID.class,product.name());
            var fixture = new PickupBookingPostgresCases(source,customer,orgs.getFirst(),slot,product,true);
            fixture.verifyUnified(product);
        }
        System.out.println("UNIFIED_COD_BOOKINGS=12 PARCELS=24 COVERAGE=12");
    }

    private void verifyUnified(RoadService product) throws Exception {
        var config = unifiedConfig;
        var writer = UnifiedBookingCoverage.bookings(source);
        var personalCod = config.personalCodBooking(baselines,writer);
        var merchantPolicy = config.businessCodQuotePolicy();
        var merchantCod = config.businessCodBooking(baselines,writer,merchantPolicy);
        var rates = tx.execute(s -> policy());
        var personalHttp = personalHttp(new PilotQuoteApplication(store,clock,true,rates,personalCod));
        var businessHttp = businessHttp(new JdbcBusinessQuotes(source,store,clock,true,rates,merchantPolicy));
        businessHttp.codBooking(merchantCod);
        org.springframework.test.util.ReflectionTestUtils.setField(personalHttp,"personalCod",personalCod);
        org.springframework.test.util.ReflectionTestUtils.setField(businessHttp,"unifiedCod",personalCod);
        org.springframework.test.util.ReflectionTestUtils.setField(workflow,"personalCod",personalCod);
        org.springframework.test.util.ReflectionTestUtils.setField(workflow,"merchantCod",merchantCod);
        for (boolean pickup : List.of(false,true)) {
            for (boolean merchant : List.of(false,true)) {
                long amount = merchant ? 10_000_000L : 5_000_000L;
                var body = new HashMap<String,Object>();
                body.put("originCode","SIM-A1");
                body.put("destinationCode","SIM-A2");
                body.put("ordinaryGoodsConfirmed",true);
                body.put("codAmountVnd",amount);
                if (pickup) body.put("pickup",choice);
                if (product != RoadService.ROAD_STANDARD) body.put("serviceCode",product.name());
                Ref draft;
                if (merchant) {
                    var ready = scoped(a -> preparations.create(a,new BusinessPreparations.Input(null,"WEB",
                            randomUUID().toString(),"Unified",null,contact,contact,boxes),randomUUID()));
                    draft = new Ref(ready.id(),ready.version());
                } else {
                    var ready = tx.execute(s -> new ShippingDraftApplication(drafts,
                            new ProtectedShippingDraftFingerprints(keys,"v1"),clock).create(new Personal(),
                            new ShippingDrafts.Input("Unified",null,contact,contact,boxes),randomUUID()));
                    draft = new Ref(ready.id(),ready.version());
                }
                var id = draft.id().toString();
                var quoteKey = randomUUID();
                var request = command(quoteKey,draft,body);
                var view = merchant ? businessHttp.quote(organization.toString(),id,request).getBody()
                        : personalHttp.quote(id,request).getBody();
                assertEquals(amount,view.get("codAmountVnd"));
                assertEquals(pickup,view.containsKey("pickup"));
                assertEquals(true,view.get("usable"));
                var quote = merchant ? ((BusinessQuotes.Quote)view.get("quote")).id() : ((PilotQuotes.Quote)view.get("quote")).id();
                var operation = randomUUID();
                UUID shipment = null;
                for (int attempt=0;attempt<2;attempt++) {
                    var submit = command(operation,draft,Map.of("quoteId",quote));
                    var booked = merchant ? businessHttp.book(organization.toString(),id,submit).getBody()
                            : personalHttp.book(id,submit).getBody();
                    assertEquals(amount,booked.get("codAmountVnd"));
                    assertEquals(pickup,booked.containsKey("pickup"));
                    UUID target = merchant ? ((BusinessShipments.Shipment)booked.get("shipment")).id()
                            : ((PilotShipments.Shipment)booked.get("shipment")).id();
                    if (shipment != null) assertEquals(shipment,target);
                    shipment = target;
                }
                assertEquals(1,jdbc.queryForObject("""
                    SELECT count(*) FROM finance.cod_obligation o
                      JOIN finance.cod_beneficiary b ON b.id=o.organization_id
                      JOIN finance.cod_review_evidence e ON e.obligation_id=o.id AND e.kind='COVERAGE' AND e.revision=1
                      JOIN orders.pilot_shipment s ON s.id=o.shipment_id AND s.quote_id=o.quote_id
                      JOIN pricing.pilot_quote q ON q.id=o.quote_id AND q.consumed_by=s.id
                      JOIN finance.pilot_shipping_obligation f ON f.shipment_id=s.id AND f.quote_id=q.id
                     WHERE s.id=? AND o.booking_operation_key=? AND o.amount_vnd=? AND o.policy_version=?
                       AND b.kind=? AND coalesce(b.organization_id,b.account_id)=?
                       AND o.amount_vnd=(q.cod_selection->>'amountVnd')::bigint
                       AND q.cod_selection=s.quote_snapshot->'codSelection'
                       AND q.pickup_selection IS NOT DISTINCT FROM s.quote_snapshot->'pickupSelection'
                       AND s.total_vnd=q.total_vnd AND q.total_vnd=f.amount_vnd AND f.state='UNPAID'
                       AND (SELECT count(*) FROM orders.pilot_parcel p WHERE p.shipment_id=s.id)=2
                       AND (SELECT count(*) FROM orders.delivery_restriction_revision r WHERE r.shipment_id=s.id
                              AND r.policy_reference=o.policy_version AND r.revision=1)=2
                       AND (SELECT count(*) FROM orders.pickup_request_revision r WHERE r.shipment_id=s.id)=?
                       AND NOT EXISTS (SELECT FROM finance.cod_collection c WHERE c.obligation_id=o.id)
                    """,Integer.class,shipment,operation,amount,merchant?"BUSINESS_COD_CASH_V1":"PERSONAL_COD_CASH_V1",
                        merchant?"MERCHANT":"PERSONAL",merchant?organization:customer,pickup?1:0));
                if (pickup) verifyPickupCodCancellation(personalHttp,businessHttp,merchant,shipment,amount);
            }
        }
    }

    private void verifyPickupCodCancellation(PilotShippingHttp personalHttp, BusinessShippingHttp merchantHttp,
                                             boolean merchant, UUID shipment, long amount) throws Exception {
        var org = organization.toString();
        var id = shipment.toString();
        var original = new Ref(shipment,1);
        var key = randomUUID();
        var before = merchant ? merchantHttp.pickupStatus(org,id,version(1)).getBody()
                : personalHttp.pickupStatus(id,version(1)).getBody();
        assertTrue(before.changeAllowed());
        assertFalse(before.cancelled());
        var code = jdbc.queryForObject("SELECT code FROM orders.pilot_shipment WHERE id=?",String.class,shipment);
        var occupied = """
                SELECT count(*) FROM orders.pickup_request_revision r
                JOIN merchant.pickup_slot_revision occupied ON occupied.slot_id=r.slot_id AND occupied.revision=r.slot_version
                JOIN merchant.pickup_slot_revision target ON target.slot_id=? AND target.revision=?
                 AND occupied.station_id=target.station_id AND occupied.starts_at=target.starts_at AND occupied.ends_at=target.ends_at
                WHERE r.operation<>'CANCEL' AND NOT EXISTS (SELECT FROM orders.pickup_request_revision later
                    WHERE later.request_id=r.request_id AND later.revision>r.revision)
                """;
        int seats = jdbc.queryForObject(occupied,Integer.class,choice.slotId(),choice.slotVersion());
        assertTrue(seats>0 && seats<=10);
        var cancel = command(key,original,Map.of());
        var receipt = merchant ? merchantHttp.cancelPickup(org,id,cancel).getBody()
                : personalHttp.cancelPickup(id,cancel).getBody();
        assertEquals(2,receipt.version());
        assertEquals(SenderPickupRequests.Operation.CANCEL,receipt.operation());
        var retry = command(key,original,Map.of());
        assertEquals(receipt,merchant ? merchantHttp.cancelPickup(org,id,retry).getBody()
                : personalHttp.cancelPickup(id,retry).getBody());
        assertEquals("PRECONDITION_STALE",assertThrows(RuntimeException.class,() -> {
            var stale = command(randomUUID(),original,Map.of());
            if (merchant) merchantHttp.cancelPickup(org,id,stale);
            else personalHttp.cancelPickup(id,stale);
        }).getMessage());
        var after = merchant ? merchantHttp.pickupStatus(org,id,version(2)).getBody()
                : personalHttp.pickupStatus(id,version(2)).getBody();
        assertTrue(after.cancelled());
        assertFalse(after.changeAllowed());
        assertEquals(seats-1,jdbc.queryForObject(occupied,Integer.class,choice.slotId(),choice.slotVersion()));
        assertEquals(1,jdbc.queryForObject("""
                SELECT count(*) FROM finance.cod_cancellation c
                JOIN finance.cod_obligation o ON o.id=c.obligation_id AND o.shipment_id=c.shipment_id
                JOIN orders.pilot_shipment s ON s.id=c.shipment_id
                JOIN orders.pickup_request_revision r ON r.shipment_id=s.id AND r.operation_key=c.revision_id
                WHERE s.id=? AND s.code=? AND o.amount_vnd=? AND o.revision=1 AND r.operation_key=?
                  AND r.operation='CANCEL' AND r.revision=2 AND r.recorded_at=c.recorded_at
                  AND (SELECT count(*) FROM orders.pickup_request_revision p WHERE p.shipment_id=s.id)=2
                  AND NOT EXISTS (SELECT FROM finance.cod_collection x WHERE x.obligation_id=o.id)
                """,Integer.class,shipment,code,amount,key));
    }

    public static void roadPickup(DataSource source,UUID customer,List<UUID> orgs) throws Exception {
        var jdbc=new JdbcTemplate(source);
        var counters=new ArrayList<PickupBookingPostgresCases>();
        for(var product:RoadService.values()){
            var slot=jdbc.queryForObject("""
                    SELECT slot_id FROM merchant.pickup_slot_revision WHERE service_code=?
                      AND (starts_at AT TIME ZONE zone_id)::date=(statement_timestamp() AT TIME ZONE zone_id)::date+2
                    """,UUID.class,product.name());
            counters.add(new PickupBookingPostgresCases(source,customer,orgs.get(product==RoadService.ROAD_EXPRESS?1:0),slot,product));
        }
        for(int i=0;i<9;i++){
            var owner=counters.get(i%counters.size());
            var code=RoadService.valueOf(owner.service.serviceCode());
            boolean personal=i%2==0;
            var op=personal ? owner.tx.execute(s->owner.roadPersonal(code)) : owner.scoped(a->owner.roadBusiness(a,code));
            var rates=owner.tx.execute(s->owner.policy());
            var view=personal
                    ? owner.personalHttp(new PilotQuoteApplication(owner.store,owner.clock,true,rates))
                            .getQuote(op.quote().toString())
                    : owner.businessHttp(new JdbcBusinessQuotes(source,owner.store,owner.clock,true,rates,null))
                            .getQuote(owner.organization.toString(),op.quote().toString(),new MockHttpServletRequest("GET","/"));
            assertEquals(true,view.get("usable"),code.name());
            var shipment=personal ? owner.bookPersonal(op).id() : owner.bookBusiness(op).id();
            if (personal) {
                var http=owner.personalHttp(new PilotQuoteApplication(owner.store,owner.clock,true,rates));
                var status=http.pickupStatus(shipment.toString(),owner.version(1)).getBody();
                assertTrue(status.changeAllowed());
                assertNull(status.recovery());
                var input=owner.command(randomUUID(),new Ref(shipment,1),Map.of("slotId",randomUUID(),"slotVersion",1));
                assertEquals("PRECONDITION_STALE",assertThrows(RuntimeException.class,
                        () -> http.consentPickup(shipment.toString(),input)).getMessage());
            }
            assertEquals(code.name(),jdbc.queryForObject("""
                SELECT t.service_code FROM orders.pickup_request_revision r
                JOIN orders.pilot_shipment s ON s.id=r.shipment_id JOIN pricing.pilot_quote q ON q.id=s.quote_id
                JOIN pricing.pilot_tariff_version t ON t.version=q.tariff_version
                WHERE s.id=? AND r.revision=1 AND q.pickup_selection->>'serviceCode'=t.service_code
                AND q.pickup_selection->>'surchargeVnd'='0' AND q.cod_selection IS NULL
                """,String.class,shipment));
        }
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var last = counters.stream().filter(c->!c.service.serviceCode().equals("ROAD_STANDARD")).map(owner->{
                var op=owner.scoped(a->owner.roadBusiness(a,RoadService.valueOf(owner.service.serviceCode())));
                return pool.submit(()->{
                    ready.countDown();
                    assertTrue(go.await(10,TimeUnit.SECONDS));
                    try { return owner.bookBusiness(op); }
                    catch(RuntimeException denied) {
                        assertEquals("PICKUP_SLOT_UNAVAILABLE",denied.getMessage());
                        return null;
                    }
                });
            }).toList();
            assertTrue(ready.await(10,TimeUnit.SECONDS));
            go.countDown();
            assertNotEquals(last.getFirst().get(20,TimeUnit.SECONDS)==null,last.getLast().get(20,TimeUnit.SECONDS)==null);
        }
        for(var owner:counters) {
            RoadService product=RoadService.valueOf(owner.service.serviceCode());
            assertEquals("PICKUP_SLOT_UNAVAILABLE",assertThrows(RuntimeException.class,()->owner.tx.execute(s->
                    owner.roadPersonal(product))).getMessage());
            if(product!=RoadService.ROAD_STANDARD) owner.scoped(actor->owner.roadCod(actor,product));
        }
        assertEquals(10,jdbc.queryForObject("SELECT count(*) FROM orders.pickup_request_revision",Integer.class));
        assertEquals(10,jdbc.queryForObject("SELECT count(*) FROM dispatch.pickup_assignment WHERE kind='BOOK'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pickup_assignment WHERE kind IN ('CONSENT','CLOSE')",Integer.class));
        System.out.println("SHARED_PICKUP_10_OF_10");
    }

    private UUID roadCod(Business actor,RoadService product) {
        var draft=preparations.create(actor,new BusinessPreparations.Input(null,"WEB",randomUUID().toString(),
            "COD",null,contact,contact,boxes),randomUUID());
        return CodQuotePostgresProbe.book(source,keys.get("v1"),clock,actor,preparations,
            new BusinessPreparationProtection(keys,"v1"),draft.id(),draft.version(),randomUUID(),false,Optional.empty(),product);
    }

    private Operation roadPersonal(RoadService code){
        var actor=new Personal();
        var draft=new ShippingDraftApplication(drafts,new ProtectedShippingDraftFingerprints(keys,"v1"),clock)
            .create(actor,new ShippingDrafts.Input("Pickup",null,contact,contact,boxes),randomUUID());
        var quotes=new PilotQuoteApplication(store,clock,true,policy());
        var q=quotes.create(workflow.pricing(actor,draft,route,choice,code),
            new PilotQuotes.Request(draft.id(),draft.version(),route,facts,true,choice,code),randomUUID());
        return new Operation(new Ref(draft.id(),draft.version()),q.id(),randomUUID());
    }

    private Operation roadBusiness(Business actor,RoadService code){
        var draft=preparations.create(actor,new BusinessPreparations.Input(null,"WEB",randomUUID().toString(),
            "Pickup",null,contact,contact,boxes),randomUUID());
        var quotes=new JdbcBusinessQuotes(source,store,clock,true,policy());
        var q=quotes.create(workflow.pricing(actor,draft,route,choice,code),
            new BusinessQuotes.Request(draft.id(),draft.version(),null,route,facts,true,null,choice,code),randomUUID());
        return new Operation(new Ref(draft.id(),draft.version()),q.id(),randomUUID());
    }

    private void assertRoadFreight(int expected) {
        assertEquals(expected,jdbc.queryForObject("""
            SELECT count(*) FROM orders.pilot_shipment s
            JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.consumed_by=s.id
            JOIN finance.pilot_shipping_obligation f ON f.shipment_id=s.id AND f.quote_id=q.id
            WHERE s.total_vnd=q.total_vnd AND q.total_vnd=f.amount_vnd
              AND f.currency='VND' AND f.state='UNPAID' AND f.payer='SENDER'
              AND q.pickup_selection IS NULL AND q.cod_selection IS NULL
            """,Integer.class));
    }

    public static Runnable verifyRoad(DataSource source,UUID customer,UUID org,UUID slot,String code,
                                  org.junit.jupiter.api.function.Executable supplement) throws Exception {
        var fixture=new PickupBookingPostgresCases(source,customer,org,slot);
        return fixture.roadBookings(code,supplement);
    }

    private Runnable roadBookings(String code,org.junit.jupiter.api.function.Executable supplement) throws Exception {
        var cards=new JdbcPilotQuoteStore(source,keys,"v1",true);
        var personalHttp=personalHttp(new PilotQuoteApplication(cards,clock,true));
        var merchant=new JdbcBusinessQuotes(source,cards,clock,true);
        var businessHttp=businessHttp(merchant);
        assertTrue(scoped(merchant::dropOffOffers).isEmpty());
        var catalog=personalHttp.catalog();
        var offers=(Map<?,?>)catalog.get("dropOffOffers");
        assertEquals(2,offers.size());
        assertNotNull(((PilotQuotes.Rules)catalog.get("tariff")).local());
        assertTrue(offers.values().stream().allMatch(value->((PilotQuotes.Rules)value).local()!=null));
        assertTrue(tx.execute(s->store.dropOffOffers(clock.instant())).isEmpty());
        assertDoesNotThrow(supplement);
        assertEquals(2,scoped(merchant::dropOffOffers).size());
        long total=code.equals("ROAD_ECO")?42500:70000;
        var payload=Map.of("originCode","SIM-A1","destinationCode","SIM-A2","ordinaryGoodsConfirmed",true,"serviceCode",code);
        var draft=tx.execute(s->new ShippingDraftApplication(drafts,new ProtectedShippingDraftFingerprints(keys,"v1"),clock)
                .create(new Personal(),new ShippingDrafts.Input("Road",null,contact,contact,boxes),randomUUID()));
        var ref=new Ref(draft.id(),draft.version());
        var key=randomUUID();
        var result=personalHttp.quote(draft.id().toString(),command(key,ref,payload)).getBody();
        assertEquals(true,result.get("usable"));
        var quote=(PilotQuotes.Quote)result.get("quote");
        assertEquals(total,quote.totalVnd());
        assertEquals(quote,personalHttp.quote(draft.id().toString(),command(key,ref,payload)).getBody().get("quote"));
        var changed=Map.of("originCode","SIM-A1","destinationCode","SIM-A2","ordinaryGoodsConfirmed",true,
                "serviceCode",code.equals("ROAD_ECO")?"ROAD_EXPRESS":"ROAD_ECO");
        assertEquals(PilotQuoteFailure.Code.IDEMPOTENCY_CONFLICT,assertThrows(PilotQuoteFailure.class,()->
                personalHttp.quote(draft.id().toString(),command(key,ref,changed))).code());
        var reverse=Map.of("originCode","SIM-A2","destinationCode","SIM-A1","ordinaryGoodsConfirmed",true,"serviceCode",code);
        assertEquals(PilotQuoteFailure.Code.UNSUPPORTED_ROUTE,assertThrows(PilotQuoteFailure.class,()->
                personalHttp.quote(draft.id().toString(),command(randomUUID(),ref,reverse))).code());
        var localReturn=Map.of("originCode","SIM-A3","destinationCode","SIM-A1","ordinaryGoodsConfirmed",true,"serviceCode",code);
        assertEquals(PilotQuoteFailure.Code.UNSUPPORTED_ROUTE,assertThrows(PilotQuoteFailure.class,()->
                personalHttp.quote(draft.id().toString(),command(randomUUID(),ref,localReturn))).code());
        var booking=randomUUID();
        var body=Map.of("quoteId",quote.id());
        var shipment=(PilotShipments.Shipment)personalHttp.book(draft.id().toString(),command(booking,ref,body)).getBody().get("shipment");
        assertEquals(total,shipment.totalVnd());
        assertEquals(shipment.id(),((PilotShipments.Shipment)personalHttp.book(draft.id().toString(),
                command(booking,ref,body)).getBody().get("shipment")).id());
        var prep=scoped(a->preparations.create(a,new BusinessPreparations.Input(null,"WEB",randomUUID().toString(),
                "Road",null,contact,contact,boxes),randomUUID()));
        var b=new Ref(prep.id(),prep.version());
        var priced=businessHttp.quote(organization.toString(),b.id().toString(),command(randomUUID(),b,payload)).getBody();
        assertEquals(true,priced.get("usable"));
        var q=(BusinessQuotes.Quote)priced.get("quote");
        assertEquals(total,q.totalVnd());
        assertEquals(quote.tariffVersion(),q.tariffVersion());
        var confirmed=(BusinessShipments.Shipment)businessHttp.book(organization.toString(),b.id().toString(),
                command(randomUUID(),b,Map.of("quoteId",q.id()))).getBody().get("shipment");
        assertEquals(total,confirmed.totalVnd());
        var renderer=new JdbcPilotHandling(source,null,true,"TEST",true,new JdbcHistoricalTariffServices(source,true));
        verifyLabel(code,tx.execute(s->renderer.label(new Personal(),shipment.id())));
        var counter=new PilotHandling.CarrierAccess() {
            final UUID actor=randomUUID(),request=randomUUID();
            public UUID actorId(){return actor;}
            public UUID requestId(){return request;}
            public String stationCode(){return "SIM-DROP-A1";}
            public void requireCurrent(){assertTrue(TransactionSynchronizationManager.hasResource(source));}
        };
        verifyLabel(code,tx.execute(s->renderer.carrierLabel(counter,confirmed.id())));
        assertEquals(code,tx.execute(s->renderer.carrierService(counter,confirmed.id())).name());
        for(var entry:Map.of("ROAD_ECO",32000L,"ROAD_EXPRESS",55500L,"ROAD_STANDARD",40500L).entrySet()){
            var local=new java.util.HashMap<String,Object>();
            local.put("originCode","SIM-A1");local.put("destinationCode","SIM-A3");local.put("ordinaryGoodsConfirmed",true);
            if(!entry.getKey().equals("ROAD_STANDARD"))local.put("serviceCode",entry.getKey());
            var localPrep=scoped(a->preparations.create(a,new BusinessPreparations.Input(null,"WEB",randomUUID().toString(),
                    "Local",null,contact,contact,boxes),randomUUID()));
            var br=new Ref(localPrep.id(),localPrep.version());
            var bq=(BusinessQuotes.Quote)businessHttp.quote(organization.toString(),br.id().toString(),
                    command(randomUUID(),br,local)).getBody().get("quote");
            assertEquals("LOCAL",bq.route().classification());
            assertEquals(entry.getValue().longValue(),bq.totalVnd());
            var bs=(BusinessShipments.Shipment)businessHttp.book(organization.toString(),br.id().toString(),
                    command(randomUUID(),br,Map.of("quoteId",bq.id()))).getBody().get("shipment");
            assertEquals(bq.totalVnd(),bs.totalVnd());
            if(code.equals("ROAD_ECO")){
                var localDraft=tx.execute(s->new ShippingDraftApplication(drafts,new ProtectedShippingDraftFingerprints(keys,"v1"),clock)
                    .create(new Personal(),new ShippingDrafts.Input("Local",null,contact,contact,boxes),randomUUID()));
                var pr=new Ref(localDraft.id(),localDraft.version());
                var pq=(PilotQuotes.Quote)personalHttp.quote(pr.id().toString(),command(randomUUID(),pr,local)).getBody().get("quote");
                assertEquals(bq.tariffVersion(),pq.tariffVersion());
                var ps=(PilotShipments.Shipment)personalHttp.book(pr.id().toString(),command(randomUUID(),pr,Map.of("quoteId",pq.id()))).getBody().get("shipment");
                assertEquals(bq.totalVnd(),ps.totalVnd());
            }
        }
        int count=code.equals("ROAD_ECO")?8:13;
        for(String table:List.of("orders.pilot_shipment","finance.pilot_shipping_obligation","pricing.pilot_quote"))
            assertEquals(count,jdbc.queryForObject("SELECT count(*) FROM "+table,Integer.class),table);
        assertEquals(2*count,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel",Integer.class));
        assertRoadFreight(count);
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody",Integer.class));
        var tracking=new CustomerDeliveryTracking(source,renderer,
                new com.elogistic.backend.orders.internal.infrastructure.JdbcCompletedDeliveryOccurrences(source,"TEST",()->true),true);
        return ()->{
            assertRoadFreight(13);
            var personal=tx.execute(s->tracking.personalAfter(new Personal(),shipment.id(),null,2));
            var business=scoped(a->tracking.businessAfter(a,confirmed.id(),null,2));
            for(var page:List.of(personal,business)){
                assertTrue(page.completion().complete());
                assertEquals(2,page.events().size());
                assertEquals(page.events().getLast().id(),page.completion().anchorEventId());
                assertTrue(page.events().stream().allMatch(e->"DELIVERED".equals(e.type())));
            }
        };
    }

    private static void verifyLabel(String service,byte[] pdf) throws Exception {
        try(var doc=org.apache.pdfbox.Loader.loadPDF(pdf)) {
            assertEquals(2,doc.getNumberOfPages());
            var text=new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
            assertEquals(2,text.split(service,-1).length-1);
            assertFalse(text.contains("ROAD_STANDARD"));
        }
    }

    private Operation preparePersonal(boolean full) {
        var actor = new Personal();
        var draft = new ShippingDraftApplication(drafts,new ProtectedShippingDraftFingerprints(keys,"v1"),clock)
                .create(actor,new ShippingDrafts.Input("Pickup",null,contact,contact,boxes),randomUUID());
        var ref = new Ref(draft.id(),draft.version());
        var quotes = new PilotQuoteApplication(store,clock,true,policy());
        var request = new PilotQuotes.Request(draft.id(),draft.version(),route,facts,true,choice);
        var key = randomUUID();
        var access = workflow.pricing(actor,draft,route,choice);
        var other = new PickupSelection.Choice(randomUUID(),choice.slotVersion());
        assertEquals(PilotQuoteFailure.Code.RESOURCE_NOT_FOUND,assertThrows(PilotQuoteFailure.class,() ->
                access.requirePickup(route,other)).code());
        var http = personalHttp(quotes);
        assertEquals(true,http.catalog().get("pickupEnabled"));
        checkSchedule(http.slots(draft.id().toString(),scheduleRequest(ref)),full);
        var second = scheduleRequest(ref);
        second.addParameter("page","1");
        assertTrue(http.slots(draft.id().toString(),second).getBody().items().isEmpty());
        var result = invoke(() -> http.quote(draft.id().toString(),quoteRequest(key,ref))).getBody();
        assertProjection(result);
        assertEquals(true,result.get("usable"));
        var quote = (PilotQuotes.Quote)result.get("quote");
        assertEquals(quote,quotes.create(access,request,key));
        assertEquals(PilotQuoteFailure.Code.IDEMPOTENCY_CONFLICT,assertThrows(PilotQuoteFailure.class,() ->
                quotes.create(access,new PilotQuotes.Request(draft.id(),draft.version(),route,facts,true,
                        new PickupSelection.Choice(choice.slotId(),2)),key)).code());
        return new Operation(ref,quote.id(),randomUUID());
    }

    private PilotShipments.Shipment bookPersonal(Operation op) throws Exception {
        var http = personalHttp(new PilotQuoteApplication(store,clock,true,tx.execute(s -> policy())));
        var response = http.book(op.draft().id().toString(),command(op.key(),op.draft(),Map.of("quoteId",op.quote())));
        assertEquals(201,response.getStatusCode().value());
        assertProjection(response.getBody());
        return (PilotShipments.Shipment) response.getBody().get("shipment");
    }

    private <T> T scoped(Function<Business,T> work) {
        return tx.execute(s -> workspaces.inOrganization(new Personal(),organization,scope -> work.apply(new Business(scope))));
    }

    private Operation prepareBusiness(Business actor) {
        var draft = preparations.create(actor,new BusinessPreparations.Input(null,"WEB",randomUUID().toString(),
                "Pickup",null,contact,contact,boxes),randomUUID());
        var ref = new Ref(draft.id(),draft.version());
        var quotes = new JdbcBusinessQuotes(source,store,clock,true,policy());
        var request = new BusinessQuotes.Request(draft.id(),draft.version(),null,route,facts,true,choice);
        var access = workflow.pricing(actor,draft,route,choice);
        assertEquals(PilotQuoteFailure.Code.RESOURCE_NOT_FOUND,assertThrows(PilotQuoteFailure.class,() ->
                access.requirePermission("shipment.quote",randomUUID())).code());
        var key = randomUUID();
        var http = businessHttp(quotes);
        checkSchedule(http.slots(organization.toString(),draft.id().toString(),scheduleRequest(ref)),false);
        var result = invoke(() -> http.quote(organization.toString(),draft.id().toString(),quoteRequest(key,ref))).getBody();
        assertProjection(result);
        assertEquals(true,result.get("usable"));
        var quote = (BusinessQuotes.Quote)result.get("quote");
        assertEquals(quote,quotes.create(access,request,key));
        return new Operation(ref,quote.id(),randomUUID());
    }

    private BusinessShipments.Shipment bookBusiness(Operation op) throws Exception {
        var http = businessHttp(new JdbcBusinessQuotes(source,store,clock,true,tx.execute(s -> policy()),null));
        var response = http.book(organization.toString(),op.draft().id().toString(),
                command(op.key(),op.draft(),Map.of("quoteId",op.quote())));
        assertEquals(201,response.getStatusCode().value());
        assertProjection(response.getBody());
        return (BusinessShipments.Shipment) response.getBody().get("shipment");
    }

    private void verifyCount(int count) {
        for (String table : List.of("orders.pickup_request_revision","orders.pilot_shipment","finance.pilot_shipping_obligation"))
            assertEquals(count,jdbc.queryForObject("SELECT count(*) FROM "+table,Integer.class),table);
        for (String table : List.of("orders.pilot_parcel","orders.delivery_restriction_revision",
                "orders.terminal_delivery_revision","dispatch.delivery_assignment_revision"))
            assertEquals(2*count,jdbc.queryForObject("SELECT count(*) FROM "+table,Integer.class),table);
        assertEquals(count,jdbc.queryForObject("SELECT count(*) FROM pricing.pilot_quote WHERE consumed_by IS NOT NULL",Integer.class));
        assertEquals(count,jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation WHERE state='UNPAID'",Integer.class));
    }

    private void verifyRoute(UUID shipment) {
        var expected = issued.get();
        assertEquals(shipment, expected.booking().shipmentId());
        var reads = new JdbcPickupRequestReads(source,"TEST",() -> Optional.of("PICKUP-TEST-1"));
        tx.executeWithoutResult(s -> reads.currentForAssignment((resource,purpose,request,station) -> {
            assertEquals(Purpose.ASSIGNMENT,purpose);
            assertEquals(expected.request(),request);
            assertEquals(expected.station().id(),station);
        },expected.request(),view -> {
            assertEquals(expected,assertInstanceOf(Current.class,view.result()).snapshot());
            var booked = view.bookedRoute(TransactionSynchronizationManager.getResource(source));
            assertEquals(expected.booking(),booked.booking());
            assertEquals(service,new BookedService(booked.datasetVersion(),booked.serviceCode(),
                    booked.originAreaCode(),booked.destinationAreaCode()));
            return null;
        }));
    }

    // Exercise the actual Orders bean and stop at receipt validation. No Dispatch
    // receipt exists in this fixture, so no Station event may be appended.
    private void verifyStationPolicy(Snapshot selected) {
        var actor = randomUUID();
        var denied = new PilotHandling.PickupStationEvent(selected.request(),selected.station(),
                randomUUID(),selected.booking().shipmentId(),"OTHER",actor,"TEST",Instant.now(clock)
                .truncatedTo(java.time.temporal.ChronoUnit.MICROS),selected.parcels());
        var guard = new PilotHandling.PickupConfirmation() {
            public UUID actorId() { return actor; }
            public UUID requestId() { return denied.eventId(); }
            public String stationCode() { return "ADMITTED"; }
            public void requireCurrent() { assertTrue(TransactionSynchronizationManager.hasResource(source)); }
            public void requireCurrent(Object physical,Purpose purpose,Ref request,UUID station) {
                assertSame(TransactionSynchronizationManager.getResource(source),physical);
                assertEquals(Purpose.RECEIVING,purpose);
                assertEquals(selected.request(),request);
                assertEquals(selected.station().id(),station);
            }
        };
        for (boolean enabled : List.of(false,true)) {
            var env = new MockEnvironment().withProperty("customer.rollout","SANDBOX")
                    .withProperty("shipping.pilot.environment","TEST")
                    .withProperty("shipping.pilot.pickup-policy-version","PICKUP-TEST-1");
            env.setActiveProfiles("customer","identity");
            if (enabled) env.setProperty("shipping.pilot.pickup-enabled","true");
            try (var context = new AnnotationConfigApplicationContext()) {
                context.setEnvironment(env);
                context.getBeanFactory().registerSingleton("dataSource",source);
                context.getBeanFactory().registerSingleton("identityHttpClock",clock);
                if (enabled) context.getBeanFactory().registerSingleton("pickupPolicy",
                        new PickupPolicy("TEST","PICKUP-TEST-1",service.serviceCode(),
                                tx.execute(s -> store.rules(clock.instant()).version()),0,
                                Instant.EPOCH,clock.instant().plus(Duration.ofDays(30))));
                context.register(PilotBookingConfiguration.class);
                context.refresh();
                var handling = context.getBean(PilotHandling.class);
                Runnable confirm = () -> tx.executeWithoutResult(s -> handling.acceptPickup(
                        TransactionSynchronizationManager.getResource(source),guard,denied));
                assertEquals(enabled ? "PICKUP_RECEIPT_MISMATCH" : "PICKUP_TRACKING_UNAVAILABLE",
                        assertThrows(IllegalStateException.class,confirm::run).getMessage());
                if (enabled) {
                    env.setProperty("shipping.pilot.pickup-policy-version","incompatible");
                    assertEquals("PICKUP_REQUEST_UNAVAILABLE",
                            assertThrows(IllegalStateException.class,confirm::run).getMessage());
                }
            }
        }
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event WHERE shipment_id=?",
                Integer.class,selected.booking().shipmentId()));
    }

    private void verify() throws Exception {
        var personalOp = tx.execute(s -> preparePersonal(false));
        interrupt.set(true);
        assertEquals("HISTORY_INTERRUPTED",assertThrows(IllegalStateException.class,() -> bookPersonal(personalOp)).getMessage());
        verifyCount(0);
        interrupt.set(false);
        var first = bookPersonal(personalOp);
        verifyCount(1);
        verifyRoute(first.id());
        verifyStationPolicy(issued.get());
        var personalRequest = issued.get().request();
        var left = scoped(this::prepareBusiness);
        var right = scoped(this::prepareBusiness);
        UUID merchantShipment;
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var outcomes = List.of(left,right).stream().map(op -> pool.submit(() -> {
                ready.countDown();
                assertTrue(go.await(10,TimeUnit.SECONDS));
                try { return bookBusiness(op); }
                catch (RuntimeException denied) {
                    assertEquals("PICKUP_SLOT_UNAVAILABLE",denied.getMessage());
                    return null;
                }
            })).toList();
            assertTrue(ready.await(10,TimeUnit.SECONDS));
            go.countDown();
            var a = outcomes.getFirst().get(20,TimeUnit.SECONDS);
            var b = outcomes.getLast().get(20,TimeUnit.SECONDS);
            assertNotEquals(a==null,b==null);
            var winner = a==null ? b : a;
            merchantShipment = winner.id();
            verifyRoute(winner.id());
            assertEquals(winner,bookBusiness(a==null ? right : left));
        }
        verifyCount(2);
        assertEquals(first,bookPersonal(personalOp));
        assertEquals("PICKUP_SLOT_UNAVAILABLE",assertThrows(RuntimeException.class,
                () -> tx.execute(s -> preparePersonal(true))).getMessage());
        verifyCount(2);
        verifyChanges(first.id(),merchantShipment,personalRequest);
        assertEquals(first,bookPersonal(personalOp));
    }

    private MockHttpServletRequest version(long expected) {
        var request = new MockHttpServletRequest("GET","/");
        request.addHeader("If-Match","\"v"+expected+"\"");
        return request;
    }

    private PoolBatch candidates(UUID station, PoolCursor cursor, int limit) {
        var reads = new JdbcPickupRequestReads(source,"TEST",() ->
                policyActive.get() ? Optional.of("PICKUP-TEST-1") : Optional.empty());
        return tx.execute(s -> reads.poolCandidates((resource,site) -> {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            assertEquals(station,site);
        },station,cursor,limit));
    }

    private PoolBatch exact(UUID station, UUID requestId) {
        var reads = new JdbcPickupRequestReads(source,"TEST",() ->
                policyActive.get() ? Optional.of("PICKUP-TEST-1") : Optional.empty());
        return tx.execute(s -> reads.poolCandidates((resource, site) -> {
            assertSame(TransactionSynchronizationManager.getResource(source), resource);
            assertEquals(station, site);
        }, station, null, 1, requestId));
    }

    // Scoped Orders test. The issuer stands in for Dispatch, not real workforce acceptance.
    private PoolArea area(UUID station, Ref expected, int denyAt) {
        var reads = new JdbcPickupRequestReads(source,"TEST",() ->
                policyActive.get() ? Optional.of("PICKUP-TEST-1") : Optional.empty());
        var checks = new AtomicInteger();
        var proof = new PoolAreaAccess() {
            public void requireCurrent(Object resource, Purpose purpose, Ref request, UUID site) {
                assertSame(TransactionSynchronizationManager.getResource(source),resource);
                assertEquals(Purpose.ASSIGNMENT,purpose);
                assertEquals(expected,request);
                if (!station.equals(site)) throw new SecurityException();
            }
            public void requireOpenUnassigned(Object resource, Snapshot locked) {
                requireCurrent(resource,Purpose.ASSIGNMENT,locked.request(),locked.station().id());
                assertEquals(2,locked.parcels().size());
                if (checks.incrementAndGet()==denyAt) throw new SecurityException();
            }
        };
        var result = tx.execute(s -> reads.currentPoolArea(proof,expected));
        assertEquals(2,checks.get());
        return result;
    }

    private void verifyPool(UUID station) {
        var reads = new JdbcPickupRequestReads(source,"TEST",() ->
                policyActive.get() ? Optional.of("PICKUP-TEST-1") : Optional.empty());
        var other = randomUUID();
        assertThrows(SecurityException.class,() -> tx.execute(s -> reads.poolCandidates((resource,site) -> {
            if (!station.equals(site)) throw new SecurityException();
        },other,null,10)));
        assertEquals(new PoolBatch(List.of(),false),candidates(other,null,1));
        assertThrows(IllegalArgumentException.class,() -> candidates(station,null,0));
        assertThrows(IllegalArgumentException.class,() -> candidates(station,null,26));
        assertThrows(IllegalArgumentException.class,() -> new PoolCursor(Instant.ofEpochSecond(1,1),other));
        var first = candidates(station,null,1);
        assertTrue(first.hasMore());
        var row = first.items().getFirst();
        assertEquals(2,row.parcelCount());
        assertEquals("SIM-A1",row.originAreaCode());
        assertEquals(choice.slotId(),row.slot().ref().id());
        assertEquals(station,row.station().id());
        assertEquals(Set.of("request","station","slot","parcelCount","originAreaCode","cursor"),
                mapper.readTree(mapper.writeValueAsBytes(row)).propertyNames());
        var second = candidates(station,row.cursor(),1);
        assertFalse(second.hasMore());
        var next = second.items().getFirst();
        assertNotEquals(row.request().id(),next.request().id());
        // Even when page one is full, an exact search must reach page two.
        assertEquals(second, exact(station, next.request().id()));
        assertEquals(first, exact(station, null));
        var empty = new PoolBatch(List.of(), false);
        assertEquals(empty, exact(other, next.request().id()));
        assertEquals(empty, exact(station, randomUUID()));
        assertThrows(IllegalArgumentException.class, () -> exact(station, new UUID(0,0)));
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s -> reads.poolCandidates(
                (resource, site) -> fail(), station, row.cursor(), 1, next.request().id())));
        for (UUID requested : List.of(next.request().id(), randomUUID())) {
            var checks = new AtomicInteger();
            assertThrows(SecurityException.class, () -> tx.execute(s -> reads.poolCandidates((resource, site) -> {
                if (checks.incrementAndGet() == 2) throw new SecurityException();
            }, station, null, 1, requested)));
        }
        for (var candidate : List.of(row,next)) {
            var district = area(station,candidate.request(),0);
            assertEquals(new PoolArea("Locality","Area"),district);
            assertEquals("PoolArea[redacted]",district.toString());
            assertEquals(Set.of("locality","administrativeArea"),
                    mapper.readTree(mapper.writeValueAsBytes(district)).propertyNames());
            assertThrows(SecurityException.class,() -> area(other,candidate.request(),0));
            assertThrows(SecurityException.class,() -> area(station,candidate.request(),1));
            assertThrows(SecurityException.class,() -> area(station,candidate.request(),2));
        }
        assertThrows(IllegalStateException.class,() -> new PoolArea(null,"Area"));
        assertThrows(IllegalStateException.class,() -> new PoolArea("Locality"," "));
        assertEquals(List.of(row,next),candidates(station,null,25).items());
        assertEquals(new PoolBatch(List.of(),false),candidates(station,next.cursor(),1));
        var checks = new AtomicInteger();
        assertThrows(SecurityException.class,() -> tx.execute(s -> reads.poolCandidates((resource,site) -> {
            if (checks.incrementAndGet()>1) throw new SecurityException();
        },station,null,2)));
        try {
            assertThrows(IllegalStateException.class,() -> tx.executeWithoutResult(s -> {
                assertTrue(candidates(other,null,1).items().isEmpty());
                policyActive.set(false);
            }));
            assertThrows(IllegalStateException.class,() -> area(station,row.request(),0));
            assertThrows(IllegalStateException.class,() -> candidates(station,null,1));
        } finally { policyActive.set(true); }
    }

    private void verifyChanges(UUID shipment, UUID merchantShipment, Ref personalRequest) throws Exception {
        var policy = tx.execute(s -> policy());
        var http = personalHttp(new PilotQuoteApplication(store,clock,true,policy));
        var merchant = businessHttp(new JdbcBusinessQuotes(source,store,clock,true,policy));
        var id = shipment.toString();
        var org = organization.toString();
        var other = merchantShipment.toString();
        var station = issued.get().station().id();
        verifyPool(station);
        var initial = new Ref(shipment,1);
        for (var history : List.of(PickupAssignmentHistory.History.UNAVAILABLE,PickupAssignmentHistory.History.ASSIGNED)) {
            assignment.set(history);
            assertFalse(http.pickupStatus(id,version(1)).getBody().changeAllowed());
            assertEquals("PRECONDITION_STALE",assertThrows(RuntimeException.class,
                    () -> http.cancelPickup(id,command(randomUUID(),initial,Map.of()))).getMessage());
        }
        assignment.set(PickupAssignmentHistory.History.NEVER_ASSIGNED);
        var current = http.pickupStatus(id,version(1));
        assertTrue(current.getBody().changeAllowed());
        assertEquals("\"v1\"",current.getHeaders().getETag());
        assertEquals("no-store",current.getHeaders().getCacheControl());
        assertThrows(RuntimeException.class,() -> http.pickupStatus(other,version(1)));
        assertThrows(RuntimeException.class,() -> merchant.pickupStatus(org,id,version(1)));
        assertEquals("VALIDATION_FAILED",assertThrows(RuntimeException.class,
                () -> http.reschedulePickup(id,command(randomUUID(),initial,Map.of()))).getMessage());
        var slots = http.alternatives(id,version(1)).getBody().items();
        assertEquals(1,slots.size());
        var next = slots.getFirst();
        assertNotEquals(choice.slotId(),next.slotId());
        var payload = Map.of("slotId",next.slotId(),"slotVersion",next.slotVersion());
        var key = randomUUID();
        // Losing the Orders policy after the INSERT but before commit must roll back
        // the revision, its receipt and the occupied seat. Reuse the same key below.
        try {
            assertEquals("PICKUP_REQUEST_UNAVAILABLE",assertThrows(IllegalStateException.class,
                    () -> tx.executeWithoutResult(txStatus -> {
                        var changed = invoke(() -> http.reschedulePickup(id,command(key,initial,payload)));
                        assertEquals(2,changed.getBody().version());
                        assertEquals(3,jdbc.queryForObject("SELECT count(*) FROM orders.pickup_request_revision",Integer.class));
                        policyActive.set(false);
                    })).getMessage());
        } finally { policyActive.set(true); }
        verifyCount(2);
        assertEquals(current.getBody(),http.pickupStatus(id,version(1)).getBody());
        var receipt = http.reschedulePickup(id,command(key,initial,payload)).getBody();
        assertEquals(2,receipt.version());
        assertThrows(IllegalStateException.class,() -> area(station,initial,0)); // Shipment ID is not a request ID.
        assertThrows(IllegalStateException.class,() -> area(station,personalRequest,0));
        assertEquals(new PoolArea("Locality","Area"),area(station,new Ref(personalRequest.id(),2),0));
        var changed = candidates(station,null,25).items();
        assertEquals(2,changed.size());
        assertEquals(1,changed.stream().filter(candidate -> candidate.request().version()==2
                && next.slotId().equals(candidate.slot().ref().id())).count());
        assertEquals(next.startsAt(),http.pickupStatus(id,version(2)).getBody().startsAt());
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(RuntimeException.class,
                () -> http.cancelPickup(id,command(key,initial,Map.of()))).getMessage());
        assertEquals("PRECONDITION_STALE",assertThrows(RuntimeException.class,
                () -> http.cancelPickup(id,command(randomUUID(),initial,Map.of()))).getMessage());
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = List.of(randomUUID(),randomUUID()).stream().map(k -> pool.submit(() -> {
                var client = personalHttp(new PilotQuoteApplication(store,clock,true,policy));
                ready.countDown();
                assertTrue(go.await(10,TimeUnit.SECONDS));
                try { return client.cancelPickup(id,command(k,new Ref(shipment,2),Map.of())).getBody().version(); }
                catch (RuntimeException denied) {
                    assertEquals("PRECONDITION_STALE",denied.getMessage());
                    return 0L;
                }
            })).toList();
            assertTrue(ready.await(10,TimeUnit.SECONDS));
            go.countDown();
            assertEquals(Set.of(0L,3L),Set.of(results.getFirst().get(20,TimeUnit.SECONDS),
                    results.getLast().get(20,TimeUnit.SECONDS)));
        }
        assertEquals(List.of(issued.get().request()),candidates(station,null,25).items().stream()
                .map(PoolCandidate::request).toList());
        assertThrows(IllegalStateException.class,() -> area(station,new Ref(personalRequest.id(),3),0));
        assertTrue(http.pickupStatus(id,version(3)).getBody().cancelled());
        assertEquals(receipt,http.reschedulePickup(id,command(key,initial,payload)).getBody());
        assertTrue(merchant.pickupStatus(org,other,version(1)).getBody().changeAllowed());
        assertTrue(merchant.alternatives(org,other,version(1)).getBody().items().contains(next));
        var merchantRequestId = issued.get().request().id();
        var booking = new Ref(merchantShipment,1);
        assertEquals(2,merchant.reschedulePickup(org,other,command(randomUUID(),booking,payload)).getBody().version());
        var cancel = randomUUID();
        var updated = new Ref(merchantShipment,2);
        var expected = new Ref(merchantRequestId,2);
        assertEquals(List.of(expected),exact(station,merchantRequestId).items().stream()
                .map(PoolCandidate::request).toList());
        assertEquals(new PoolBatch(List.of(),false),exact(station,merchantShipment));
        var committed = merchant.cancelPickup(org,other,command(cancel,updated,Map.of())).getBody();
        assertEquals(committed,merchant.cancelPickup(org,other,command(cancel,updated,Map.of())).getBody());
        assertTrue(merchant.pickupStatus(org,other,version(3)).getBody().cancelled());
        assertEquals(new PoolBatch(List.of(),false),exact(station,merchantRequestId));
        assertEquals(new PoolBatch(List.of(),false),candidates(station,null,25));
        assertEquals(6,jdbc.queryForObject("SELECT count(*) FROM orders.pickup_request_revision",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_shipment",Integer.class));
        assertEquals(4,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation WHERE state='UNPAID'",Integer.class));
    }

    public static void verify(DataSource source, UUID customer, UUID org, UUID slot) throws Exception {
        new PickupBookingPostgresCases(source,customer,org,slot).verify();
    }
}
