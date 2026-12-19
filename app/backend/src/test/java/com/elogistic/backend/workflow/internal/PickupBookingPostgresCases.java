package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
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
import com.elogistic.backend.merchant.api.customer.MerchantFacilities;
import com.elogistic.backend.merchant.api.customer.PersonalAddresses;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcMerchantFacilities;
import com.elogistic.backend.merchant.internal.infrastructure.ProtectedMerchantFingerprints;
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
    private final BookedService service = new BookedService(route.datasetVersion(),"ROAD_STANDARD","SIM-A1","SIM-A2");
    private final AtomicReference<PickupAssignmentHistory.History> assignment = new AtomicReference<>();
    private final AtomicBoolean policyActive = new AtomicBoolean(true);
    private final AtomicBoolean interrupt = new AtomicBoolean();
    private final AtomicReference<Snapshot> issued = new AtomicReference<>();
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
        restrictions = new JdbcDeliveryRestrictionReads(source,true,() ->
                Optional.of(new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1")));
        var terminal = new JdbcTerminalDeliveryFacts(source,"TEST",() -> true);
        var baselines = new JdbcCurrentDeliveryFacts(source,new JdbcDestinationDeliveryFacts(source,true,"TEST"),
                terminal,"TEST",() -> true);
        store = new JdbcPilotQuoteStore(source,keys,"v1");
        var tariffVersion = tx.execute(s -> store.rules(clock.instant()).version());
        workflow = new PickupBookingWorkflow(source, new JdbcOperationsCoverageReads(source,true,"TEST"),
                new JdbcCarrierNetworkReads(source,clock),new JdbcFreshPickupBookings(source,"TEST",
                () -> Optional.of("PICKUP-TEST-1"),restrictions),new FreshDeliveryBaselineWorkflow(terminal,baselines),
                this::history, new PickupPolicy("TEST","PICKUP-TEST-1",service.serviceCode(),tariffVersion,
                        0,Instant.EPOCH,clock.instant().plus(Duration.ofDays(30))),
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

    private final class Business implements MerchantFacilityWork.Access, MerchantFacilities.Access, BusinessQuotes.Access {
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

    private PickupPricing policy() {
        var tariff = store.rules(clock.instant());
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
                new JdbcPilotCoverage(source,user,clock),quotes,personal,null,obligations,clock);
        http.pickup(workflow);
        return http;
    }

    private BusinessShippingHttp businessHttp(BusinessQuotes quotes) {
        var user = new Admission();
        var admission = new BusinessPreparationHttp(user, () -> new CustomerRequestContext.Request(randomUUID(),"fixture"),
                workspaces,preparations,null);
        var http = new BusinessShippingHttp(admission,preparations,quotes,business,commercial,
                new JdbcPilotCoverage(source,user,clock),clock,null);
        http.pickup(workflow);
        return http;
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
        return prepareBusiness(actor,null);
    }

    private Operation prepareBusiness(Business actor, UUID facility) {
        var draft = preparations.create(actor,new BusinessPreparations.Input(facility,"WEB",randomUUID().toString(),
                "Pickup",null,contact,contact,boxes),randomUUID());
        var ref = new Ref(draft.id(),draft.version());
        var quotes = new JdbcBusinessQuotes(source,store,clock,true,policy());
        var request = new BusinessQuotes.Request(draft.id(),draft.version(),facility,route,facts,true,choice);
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
        var http = businessHttp(new JdbcBusinessQuotes(source,store,clock,true,tx.execute(s -> policy())));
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

    // BC-176. The sender fixture is scoped to this isolated database. A Merchant
    // checklist is neither a Courier scan nor a Station receipt.
    private void verifyFacilityPickup() throws Exception {
        var facilities = new JdbcMerchantFacilities(source,new ProtectedMerchantFingerprints(keys,"v1"),clock,true);
        var location = new PersonalAddresses.Location("VN","Area","Locality","Synthetic pickup address");
        var input = new MerchantFacilities.Input("Pickup warehouse","WH-PICKUP","WAREHOUSE",
                new MerchantFacilities.Contact("Synthetic sender","0901234567",location),null,null,null);
        var facility = scoped(a -> facilities.create(a,input,randomUUID())).id();
        var operation = scoped(a -> prepareBusiness(a,facility));
        var shipment = bookBusiness(operation);
        assertEquals(facility,shipment.facilityId());
        assertEquals(facility,shipment.quote().facilityId());
        assertNotNull(shipment.quote().pickupSelection());
        verifyRoute(shipment.id());
        var expected = issued.get().parcels().stream().map(StationParcelReads.Binding::parcelId).toList();
        assertEquals(2,expected.size());
        assertEquals(Set.copyOf(expected),shipment.parcels().stream().map(PilotShipments.Parcel::id)
                .collect(java.util.stream.Collectors.toSet()));
        byte[] labels = scoped(a -> business.labels(a,shipment.id()));
        try (var pdf = org.apache.pdfbox.Loader.loadPDF(labels)) {
            assertEquals(2,pdf.getNumberOfPages());
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
            for (var parcel : expected) assertTrue(text.contains(PilotLabelRenderer.barcode(parcel)));
        }
        var work = new JdbcMerchantFacilityWork(source,business,new BusinessPreparationProtection(keys,"v1"),clock,true);
        var preparation = scoped(a -> work.create(a,shipment.id(),randomUUID())).id();
        assertThrows(BusinessPreparations.Failure.class,() -> scoped(a -> work.check(a,preparation,
                new MerchantFacilityWork.Check(randomUUID(),"OK",null),1,randomUUID())));
        for (int i=0;i<expected.size();i++) {
            long version = i+1;
            var check = new MerchantFacilityWork.Check(expected.get(i),"OK",null);
            scoped(a -> work.check(a,preparation,check,version,randomUUID()));
            if (i==0) assertEquals("WORK_PARCELS_INCOMPLETE",assertThrows(BusinessPreparations.Failure.class,
                    () -> scoped(a -> work.transition(a,preparation,"PACK",null,2,randomUUID()))).getMessage());
        }
        scoped(a -> work.transition(a,preparation,"PACK",null,3,randomUUID()));
        scoped(a -> work.transition(a,preparation,"READY",null,4,randomUUID()));
        var batch = scoped(a -> work.createBatch(a,facility,List.of(shipment.id()),randomUUID())).id();
        for (int i=0;i<expected.size();i++) {
            long version = i+1;
            var check = new MerchantFacilityWork.Check(expected.get(i),"PRESENT",null);
            scoped(a -> work.checkBatch(a,batch,check,version,randomUUID()));
        }
        var key = randomUUID();
        var ready = scoped(a -> work.transitionBatch(a,batch,"READY",null,3,key));
        assertEquals("READY",ready.state());
        assertEquals(4,ready.version());
        var receipt = scoped(a -> work.receipt(a,"HANDOVER_READY",key));
        assertEquals(batch,receipt.targetId());
        assertEquals(ready.version(),receipt.version());
        assertEquals(ready,scoped(a -> work.transitionBatch(a,batch,"READY",null,3,key)));
        assertEquals(ready,scoped(a -> work.batch(a,batch)));
        assertEquals(2,ready.checks().size());
        assertEquals(Set.copyOf(expected),ready.checks().stream().map(MerchantFacilityWork.Check::parcelId)
                .collect(java.util.stream.Collectors.toSet()));
        assertEquals("NOT_ACCEPTED",scoped(a -> business.get(a,shipment.id())).carrierState());
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?",
                Integer.class,shipment.id()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event WHERE shipment_id=?",
                Integer.class,shipment.id()));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation "
                +"WHERE shipment_id=? AND state='UNPAID'",Integer.class,shipment.id()));
        verifyRoute(shipment.id());
    }

    public static void verify(DataSource source, UUID customer, UUID org, UUID slot) throws Exception {
        var test = new PickupBookingPostgresCases(source,customer,org,slot);
        test.verify();
        test.verifyFacilityPickup();
    }
}
