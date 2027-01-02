package com.elogistic.backend.workflow.internal.web;
import com.elogistic.backend.identity.api.customer.*;
import com.elogistic.backend.merchant.api.customer.PilotCoverage;
import com.elogistic.backend.workflow.internal.PickupManagement;
import com.elogistic.backend.orders.api.SenderPickupRequests.Receipt;
import com.elogistic.backend.workflow.internal.PickupBookingWorkflow;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.finance.api.PilotObligations;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.*;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.StreamReadFeature;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.pricing.api.PilotQuoteFailure.Code.*;

/** Same physical admission transaction for quote consumption, Orders snapshots and Finance UNPAID facts. */
@RestController @Profile("customer")
public final class PilotShippingHttp {
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.elogistic.backend.workflow.internal.PersonalCodBooking personalCod;
    private com.elogistic.backend.workflow.internal.PickupBookingWorkflow pickup;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void pickup(com.elogistic.backend.workflow.internal.PickupBookingWorkflow workflow) {
        this.pickup = workflow;
    }
    private com.elogistic.backend.workflow.internal.FreshDeliveryBaselineWorkflow deliveryBaselines;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void deliveryBaselines(com.elogistic.backend.workflow.internal.FreshDeliveryBaselineWorkflow workflow) {
        this.deliveryBaselines = workflow;
    }

    private com.elogistic.backend.workflow.internal.ShipmentJourney journey;

    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void journey(com.elogistic.backend.workflow.internal.ShipmentJourney source) {
        this.journey=source;
    }

    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private final CustomerAdmission admission;private final CustomerRequestContext requests;private final ShippingDrafts drafts;private final PilotCoverage coverage;private final PilotQuotes quotes;private final PilotShipments shipments;private final PersonalShipmentManagement management;private final PilotObligations obligations;private final Clock clock;
    public PilotShippingHttp(CustomerAdmission admission,CustomerRequestContext requests,ShippingDrafts drafts,PilotCoverage coverage,PilotQuotes quotes,PilotShipments shipments,PersonalShipmentManagement management,PilotObligations obligations,@Qualifier("identityHttpClock")Clock clock){this.admission=admission;this.requests=requests;this.drafts=drafts;this.coverage=coverage;this.quotes=quotes;this.shipments=shipments;this.management=management;this.obligations=obligations;this.clock=clock;}
    private final class Scope implements ShippingDrafts.Access,PilotQuotes.Access,PilotObligations.Access {
        private final CustomerAdmission.Context context;Scope(CustomerAdmission.Context context){this.context=context;}
        public UUID accountId(){requireCurrent();return context.actor().accountId();}public UUID requestId(){requireCurrent();return context.requestId();}public void requireCurrent(){admission.requireCurrent(context);}public void meaningfulAction(){admission.meaningfulAction(context);}
    }
    private <T>T execute(Function<Scope,T> work){var r=requests.current();return admission.execute(r.encodedAccess(),r.requestId(),Set.of(),c->work.apply(new Scope(c)));}
    private PilotQuotes.Route route(Scope s,String origin,String destination){var r=coverage.catalog(s.context).routes().stream().filter(v->v.originCode().equals(origin)&&v.destinationCode().equals(destination)).findFirst().orElseThrow(()->new PilotQuoteFailure(UNSUPPORTED_ROUTE));return new PilotQuotes.Route(r.datasetVersion(),r.originCode(),r.destinationCode(),r.classification(),r.dropOffCode());}
    @GetMapping("/api/v1/customer/shipping-catalog") public Map<String,Object> catalog() {
        return execute(s -> {
            var result = new LinkedHashMap<String,Object>(Map.of("simulation",true,"serviceCode","ROAD_STANDARD",
                    "quoteEnabled",quotes.enabled(),"bookingEnabled",quotes.enabled(),"coverage",coverage.catalog(s.context),
                    "tariff",quotes.rules(s),"paymentMethod","CASH_ON_HANDOVER","payer","SENDER",
                    "paymentCollectionEnabled",false));
            if (quotes.enabled() && personalCod != null) {
                result.put("codMaximumVnd",personalCod.maximumVnd());
                if (pickup != null) result.put("pickupCodEnabled",true);
            }
            if (quotes.enabled()) PickupShipping.offers(result,quotes.dropOffOffers(s),coverage,s.context);
            if (pickup != null && quotes.enabled()) result.put("pickupEnabled",true);
            if (pickup != null && pickup.roadOptions() && result.containsKey("dropOffOffers")) result.put("roadOptionsEnabled",true);
            return result;
        });
    }
    @GetMapping("/api/v1/customer/shipping-availability") public Map<String,Object> availability(){return execute(s->{boolean ready=false;if(quotes.enabled()){try{quotes.rules(s);coverage.catalog(s.context);ready=true;}catch(PilotQuoteFailure|IllegalStateException unavailable){s.requireCurrent();}}return Map.of("quoteEnabled",ready,"bookingEnabled",ready,"codEnabled",ready && personalCod != null,"paymentCollectionEnabled",false,"blockers",ready ? (pickup == null
                ? List.of("PAYMENT_COLLECTION_AUTHORITY_UNAVAILABLE","PICKUP_NOT_SUPPORTED","CARRIER_OPERATIONS_UNAVAILABLE")
                : List.of("PAYMENT_COLLECTION_AUTHORITY_UNAVAILABLE","CARRIER_OPERATIONS_UNAVAILABLE")) :List.of("PILOT_DISABLED_OR_NOT_EFFECTIVE"));});}
    @GetMapping("/api/v1/customer/shipment-drafts/{id}/pickup-slots")
    public ResponseEntity<PickupBookingWorkflow.Schedule> slots(@PathVariable String id, HttpServletRequest request) {
        var target = uuid(id);
        long expected = version(request);
        var query = PickupShipping.query(request);
        var result = execute(s -> {
            var d = drafts.get(s, target);
            if (d.version() != expected || !"DRAFT".equals(d.state())) throw new PilotQuoteFailure(PRECONDITION_STALE);
            var selected = PickupShipping.route(route(s, query.origin(), query.destination()));
            PickupShipping.requireRoadOptions(pickup,query.service(),selected);
            var rules = query.service() == null ? quotes.rules(s) : quotes.dropOffOffers(s).get(query.service());
            return PickupShipping.execute(() -> PickupShipping.require(pickup)
                    .schedule(s, d, selected, rules, query.page()));
        });
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(result);
    }

    @PostMapping("/api/v1/customer/shipment-drafts/{id}/quotes") public ResponseEntity<Map<String,Object>> quote(@PathVariable String id,HttpServletRequest request)throws IOException{
        UUID draft = uuid(id), key = key(request);
        long version = version(request);
        var body = body(request, PickupShipping.QUOTE);
        var choice = PickupShipping.choice(body);
        var amount = PickupShipping.codAmount(body);
        if (amount != null && (personalCod == null || amount > personalCod.maximumVnd()))
            throw problem(400,"VALIDATION_FAILED");
        var result = execute(s -> {
            quotes.rules(s);
            var d = drafts.get(s, draft);
            if (d.version() != version) throw new PilotQuoteFailure(PRECONDITION_STALE);
            var catalog = route(s, body.get("originCode").asString(), body.get("destinationCode").asString());
            var selected = choice == null ? catalog : PickupShipping.route(catalog);
            var facts = d.input().parcels().stream().map(p -> new PilotQuotes.Parcel(
                    p.weightGrams(), p.lengthMm(), p.widthMm(), p.heightMm())).toList();
            var service = PickupShipping.service(body);
            if (choice != null || amount != null) PickupShipping.requireRoadOptions(pickup,service,selected);
            var input = new PilotQuotes.Request(draft, version, selected, facts,
                    body.get("ordinaryGoodsConfirmed").asBoolean(), choice,service,amount);
            var priced = choice == null ? quotes.create(s, input, key) : PickupShipping.execute(() ->
                    quotes.create(PickupShipping.require(pickup).pricing(s,d,selected,choice,service), input, key));
            return quoteView(s, priced);
        });
        var priced = (PilotQuotes.Quote) result.get("quote");
        return ResponseEntity.created(URI.create("/api/v1/customer/shipping-quotes/" + priced.id()))
                .cacheControl(org.springframework.http.CacheControl.noStore()).body(result);
    }
    @GetMapping("/api/v1/customer/shipping-quotes/{id}") public Map<String,Object> getQuote(@PathVariable String id){return execute(s->quoteView(s,quotes.get(s,uuid(id))));}
    @GetMapping("/api/v1/customer/quote-receipts/{key}") public Map<String,Object> quoteReceipt(@PathVariable String key){return execute(s->Map.of("targetId",quotes.receipt(s,uuid(key)),"outcome","COMMITTED"));}
    private Map<String,Object> quoteView(Scope s, PilotQuotes.Quote q) {
        var now = clock.instant();
        boolean usable = q.consumedBy() == null && !now.isBefore(q.createdAt()) && now.isBefore(q.expiresAt());
        if (usable) {
            try {
                var draft = drafts.get(s, q.draftId());
                var catalog = route(s, q.route().originCode(), q.route().destinationCode());
                usable = draft.version() == q.draftVersion() && (q.pickupSelection() == null
                        ? catalog.equals(q.route()) && quotes.usable(s, q)
                        : pickup != null && PickupShipping.route(catalog).equals(q.route())
                        && PickupShipping.execute(() -> quotes.usable(pickup.pricing(
                                s, draft, q.route(), q.pickupSelection().choice(),
                                PickupShipping.quotedService(q.pickupSelection())), q)));
            } catch (ShippingDraftFailure missing) {
                if (missing.code() != ShippingDraftFailure.Code.RESOURCE_NOT_FOUND) throw missing;
                usable = false;
            } catch (PilotQuoteFailure invalid) {
                if (invalid.code() != UNSUPPORTED_ROUTE) throw invalid;
                usable = false;
            }
        }
        return PickupShipping.withCod(PickupShipping.quoteView(q, q.pickupSelection(), usable, now),
                q.codSelection()==null ? null : q.codSelection().amountVnd());
    }
    @PostMapping("/api/v1/customer/shipment-drafts/{id}/bookings") public ResponseEntity<Map<String,Object>> book(@PathVariable String id,HttpServletRequest request)throws IOException{
        UUID draft=uuid(id),key=key(request);long version=version(request);var v=body(request,Set.of("quoteId"));if(!v.get("quoteId").isString())throw problem(400,"VALIDATION_FAILED");UUID quote=uuid(v.get("quoteId").asString());
        var result = execute(s -> {
            var previous = shipments.replay(s, draft, version, quote, key);
            if (previous.isPresent()) return shipmentView(s, previous.get());
            var prepared = shipments.requireBookable(s, draft, version);
            var priced = quotes.get(s, quote);
            var catalog = route(s, priced.route().originCode(), priced.route().destinationCode());
            if (priced.pickupSelection() != null) {
                var selected = PickupShipping.route(catalog);
                if (!draft.equals(priced.draftId()) || version != priced.draftVersion()
                        || !selected.equals(priced.route())) throw new PilotQuoteFailure(PRECONDITION_STALE);
                return shipmentView(s, PickupShipping.execute(() -> PickupShipping.require(pickup)
                        .book(s, prepared, selected, priced, key, quotes, shipments, obligations)));
            }
            if (!catalog.equals(priced.route())) throw new PilotQuoteFailure(UNSUPPORTED_ROUTE);
            UUID target = UUID.randomUUID();
            var consumed = quotes.consume(s, quote, draft, version, target);
            var shipment = shipments.confirm(s, draft, version, quote, key, target, consumed);
            obligations.recordUnpaid(s, shipment.id(), quote, shipment.totalVnd());
            if (consumed.codSelection() != null) {
                if (personalCod == null) throw problem(503,"PILOT_DISABLED");
                personalCod.initialize(key,shipment,s);
            } else if (deliveryBaselines != null) deliveryBaselines.initializeFresh(shipment.id(),key);
            return shipmentView(s,shipment);
        });
        var shipment = (PilotShipments.Shipment) result.get("shipment");
        return ResponseEntity.created(URI.create("/api/v1/customer/shipments/" + shipment.id())).eTag("\"v1\"").body(result);
    }
    private PickupManagement pickupManagement(Scope a, UUID target) {
        return PickupShipping.require(pickup).manage(a, shipments.get(a,target));
    }

    @GetMapping("/api/v1/customer/shipments/{id}/pickup")
    public ResponseEntity<PickupManagement.Status> pickupStatus(@PathVariable String id, HttpServletRequest request) {
        PickupShipping.noQuery(request);
        var target = uuid(id);
        return PickupShipping.status(execute(a -> PickupShipping.execute(() -> pickupManagement(a,target).current())));
    }

    @GetMapping("/api/v1/customer/shipments/{id}/pickup/slots")
    public ResponseEntity<PickupBookingWorkflow.Schedule> alternatives(@PathVariable String id, HttpServletRequest request) {
        int page = PickupShipping.page(request);
        var target = uuid(id);
        long expected = version(request);
        return PickupShipping.response(execute(a -> PickupShipping.execute(() ->
                pickupManagement(a,target).alternatives(expected,page))));
    }

    @PostMapping("/api/v1/customer/shipments/{id}/pickup/cancel")
    public ResponseEntity<Receipt> cancelPickup(@PathVariable String id, HttpServletRequest request) throws IOException {
        PickupShipping.noQuery(request);
        var target = uuid(id);
        var command = PickupShipping.command(key(request),version(request),body(request,Set.of()));
        return PickupShipping.response(execute(a -> PickupShipping.execute(() ->
                pickupManagement(a,target).change(command))));
    }

    @PostMapping("/api/v1/customer/shipments/{id}/pickup/consent")
    public ResponseEntity<PickupManagement.ConsentReceipt> consentPickup(@PathVariable String id, HttpServletRequest request) throws IOException {
        PickupShipping.noQuery(request);
        var target = uuid(id);
        var command = PickupShipping.command(key(request),version(request),body(request,Set.of("slotId","slotVersion")));
        return PickupShipping.response(execute(a -> PickupShipping.execute(() ->
                pickupManagement(a,target).consent(command))));
    }

    @PostMapping("/api/v1/customer/shipments/{id}/pickup/reschedule")
    public ResponseEntity<Receipt> reschedulePickup(@PathVariable String id, HttpServletRequest request) throws IOException {
        PickupShipping.noQuery(request);
        var target = uuid(id);
        var command = PickupShipping.command(key(request),version(request),body(request,Set.of("slotId","slotVersion")));
        return PickupShipping.response(execute(a -> PickupShipping.execute(() ->
                pickupManagement(a,target).change(command))));
    }

    @GetMapping("/api/v1/customer/shipments/{id}") public ResponseEntity<Map<String,Object>> shipment(@PathVariable String id){return ResponseEntity.ok().eTag("\"v1\"").body(execute(s->shipmentView(s,shipments.get(s,uuid(id)))));}
    @GetMapping("/api/v1/customer/shipments") public Map<String,Object> list(HttpServletRequest r){
        var p=r.getParameterMap();if(p.values().stream().anyMatch(v->v.length!=1))throw problem(400,"VALIDATION_FAILED");
        if(p.containsKey("view")){
            Map<String,String> parameters=new HashMap<>();p.forEach((k,v)->parameters.put(k,v[0]));
            return execute(s->{
                var filter=CustomerJourneyFilter.extract(parameters,journey,s::requireCurrent);
                var result=filter==null?management.read(s,Map.copyOf(parameters)):management.read(s,Map.copyOf(parameters),filter);
                return Map.of("schemaVersion","PERSONAL_MANAGEMENT_1","generatedAt",result.generatedAt(),"timeZone","Asia/Ho_Chi_Minh","summary",result.summary(),"total",result.total(),"page",result.page(),"size",20,"hasNext",result.hasNext(),"items",result.items().stream().map(v->Map.of("record",shipmentView(s,v.shipment()),"status",v.status())).toList());});
        }
        if(!Set.of("page","size","search","status").containsAll(p.keySet()))throw problem(400,"VALIDATION_FAILED");int page=number(r.getParameter("page"),0);if(number(r.getParameter("size"),20)!=20)throw problem(400,"VALIDATION_FAILED");return execute(s->{var result=shipments.list(s,page,r.getParameter("search"),r.getParameter("status"));return Map.of("items",result.items().stream().map(v->shipmentView(s,v)).toList(),"page",page,"size",20,"hasNext",result.hasNext());});
    }
    @GetMapping("/api/v1/customer/booking-receipts/{key}") public PilotShipments.Receipt receipt(@PathVariable String key){return execute(s->shipments.receipt(s,uuid(key)));}
    private Map<String,Object> shipmentView(Scope s,PilotShipments.Shipment shipment){var obligation=obligations.get(s,shipment.id());if(!"UNPAID".equals(obligation.state())||!"VND".equals(obligation.currency())||obligation.amountVnd()!=shipment.totalVnd()||!obligation.quoteId().equals(shipment.quote().id()))throw new IllegalStateException("PILOT_OBLIGATION_BINDING_REQUIRED");
        var quote = shipment.quote();
        return PickupShipping.withCod(PickupShipping.shipmentView(shipment,obligation,quote.pickupSelection()),
                quote.codSelection()==null ? null : quote.codSelection().amountVnd());
    }
    private static JsonNode body(HttpServletRequest r,Set<String> fields)throws IOException{if(r.getContentType()==null||!r.getContentType().split(";",2)[0].equalsIgnoreCase("application/json"))throw problem(400,"VALIDATION_FAILED");byte[] bytes=r.getInputStream().readNBytes(4097);try{if(bytes.length>4096)throw problem(400,"VALIDATION_FAILED");var v=JSON.readTree(bytes);if(!PickupShipping.validShape(v,fields))throw problem(400,"VALIDATION_FAILED");return v;}catch(CustomerProfileHttp.HttpProblem invalid){throw invalid;}catch(Exception invalid){throw problem(400,"VALIDATION_FAILED");}finally{Arrays.fill(bytes,(byte)0);}}
    private static UUID uuid(String v){try{UUID id=UUID.fromString(v);if(!id.toString().equals(v))throw new IllegalArgumentException();return id;}catch(RuntimeException invalid){throw problem(400,"VALIDATION_FAILED");}}
    private static UUID key(HttpServletRequest r){var values=Collections.list(r.getHeaders("Idempotency-Key"));if(values.size()!=1)throw problem(400,"VALIDATION_FAILED");return uuid(values.getFirst());}
    private static long version(HttpServletRequest r){var values=Collections.list(r.getHeaders("If-Match"));if(values.isEmpty())throw problem(428,"PRECONDITION_REQUIRED");try{if(values.size()!=1||!values.getFirst().matches("\"v[1-9][0-9]*\""))throw new IllegalArgumentException();return Long.parseLong(values.getFirst().substring(2,values.getFirst().length()-1));}catch(RuntimeException invalid){throw problem(400,"VALIDATION_FAILED");}}
    private static int number(String v,int fallback){if(v==null)return fallback;try{if(!v.matches("0|[1-9][0-9]*"))throw new IllegalArgumentException();return Integer.parseInt(v);}catch(RuntimeException invalid){throw problem(400,"VALIDATION_FAILED");}}
}
