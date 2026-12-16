package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.finance.internal.infrastructure.*;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.BookedService;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads;
import com.elogistic.backend.orders.api.*;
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
        workflow = new PickupBookingWorkflow(source, new JdbcOperationsCoverageReads(source,true,"TEST"),
                new JdbcCarrierNetworkReads(source,clock),new JdbcFreshPickupBookings(source,"TEST",
                () -> Optional.of("PICKUP-TEST-1"),restrictions),new FreshDeliveryBaselineWorkflow(terminal,baselines),
                this::history);
        drafts = new JdbcShippingDraftStore(source);
        store = new JdbcPilotQuoteStore(source,keys,"v1");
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
            public Observation read(Access a, Snapshot locked) { return fail("No history read at Booking"); }
        };
    }

    private class Sender implements PickupBookingWorkflow.Sender {
        final UUID request = randomUUID();
        public void requireCurrent(Object resource) {
            assertNotNull(resource);
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
        }
        public void requireNetworkFacts() { assertTrue(TransactionSynchronizationManager.hasResource(source)); }
        public void requireSlot(Object resource, BookedService current, UUID slot, long version) {
            requireCurrent(resource);
            assertEquals(service,current);
            assertEquals(choice,new PickupSelection.Choice(slot,version));
        }
        public BookedService requireRoute(Object resource, Ref draft, PilotQuotes.Route selected) {
            requireCurrent(resource);
            assertEquals(route,selected);
            assertNotNull(draft);
            return service;
        }
        public UUID requestId() { return request; }
        public void requireCurrent() { requireNetworkFacts(); }
        public void meaningfulAction() { requireCurrent(); }
    }

    private final class Personal extends Sender implements PickupBookingWorkflow.Personal, BusinessWorkspaces.Access {
        public UUID accountId() { return customer; }
        public boolean eligibleAccount(UUID account) { return customer.equals(account); }
    }

    private final class Business extends Sender implements PickupBookingWorkflow.Business, BusinessPreparations.Access {
        final BusinessWorkspaces.Scope scope;
        Business(BusinessWorkspaces.Scope scope) { this.scope = scope; }
        public BusinessWorkspaces.Scope scope() { return scope; }
        public UUID actorAccountId() { return customer; }
        public UUID organizationId() { return organization; }
        public BusinessPreparations.Access preparation() { return this; }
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

    private Operation preparePersonal() {
        var actor = new Personal();
        var draft = new ShippingDraftApplication(drafts,new ProtectedShippingDraftFingerprints(keys,"v1"),clock)
                .create(actor,new ShippingDrafts.Input("Pickup",null,contact,contact,boxes),randomUUID());
        var ref = new Ref(draft.id(),draft.version());
        var quotes = new PilotQuoteApplication(store,clock,true,policy());
        var request = new PilotQuotes.Request(draft.id(),draft.version(),route,facts,true,choice);
        var key = randomUUID();
        var access = workflow.pricing(actor,ref);
        var quote = quotes.create(access,request,key);
        assertEquals(quote,quotes.create(access,request,key));
        assertEquals(PilotQuoteFailure.Code.IDEMPOTENCY_CONFLICT,assertThrows(PilotQuoteFailure.class,() ->
                quotes.create(access,new PilotQuotes.Request(draft.id(),draft.version(),route,facts,true,
                        new PickupSelection.Choice(choice.slotId(),2)),key)).code());
        return new Operation(ref,quote.id(),randomUUID());
    }

    private PilotShipments.Shipment bookPersonal(Operation op) {
        return tx.execute(s -> workflow.personal(new Personal(),op.draft(),op.quote(),op.key(),
                new PilotQuoteApplication(store,clock,true,policy()),personal,obligations));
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
        var access = workflow.pricing(actor,ref);
        var key = randomUUID();
        var quote = quotes.create(access,request,key);
        assertEquals(quote,quotes.create(access,request,key));
        return new Operation(ref,quote.id(),randomUUID());
    }

    private BusinessShipments.Shipment bookBusiness(Operation op) {
        return scoped(actor -> workflow.business(actor,op.draft(),op.quote(),op.key(),
                new JdbcBusinessQuotes(source,store,clock,true,policy()),business,commercial));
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

    private void verify() throws Exception {
        var personalOp = tx.execute(s -> preparePersonal());
        interrupt.set(true);
        assertEquals("HISTORY_INTERRUPTED",assertThrows(IllegalStateException.class,() -> bookPersonal(personalOp)).getMessage());
        verifyCount(0);
        interrupt.set(false);
        var first = bookPersonal(personalOp);
        verifyCount(1);
        verifyRoute(first.id());
        var left = scoped(this::prepareBusiness);
        var right = scoped(this::prepareBusiness);
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var outcomes = List.of(left,right).stream().map(op -> pool.submit(() -> {
                ready.countDown();
                assertTrue(go.await(10,TimeUnit.SECONDS));
                try { return bookBusiness(op); }
                catch (IllegalStateException denied) {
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
            verifyRoute(winner.id());
            assertEquals(winner,bookBusiness(a==null ? right : left));
        }
        verifyCount(2);
        assertEquals(first,bookPersonal(personalOp));
        assertEquals("PICKUP_SLOT_UNAVAILABLE",assertThrows(IllegalStateException.class,
                () -> tx.execute(s -> preparePersonal())).getMessage());
        verifyCount(2);
    }

    public static void verify(DataSource source, UUID customer, UUID org, UUID slot) throws Exception {
        new PickupBookingPostgresCases(source,customer,org,slot).verify();
    }
}
