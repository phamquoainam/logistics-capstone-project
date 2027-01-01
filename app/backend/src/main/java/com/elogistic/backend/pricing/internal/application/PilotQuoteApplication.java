package com.elogistic.backend.pricing.internal.application;
import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.internal.application.port.PilotQuoteStore;
import com.elogistic.backend.pricing.internal.domain.RoadTariffCalculation;
import com.elogistic.backend.pricing.internal.domain.PickupPricing;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.security.MessageDigest;
import java.util.*;
import static com.elogistic.backend.pricing.api.PilotQuoteFailure.Code.*;
public final class PilotQuoteApplication implements PilotQuotes {
    private final PilotQuoteStore store;private final Clock clock;private final boolean enabled;
    private final PickupPricing pickup;
    private final CodPolicy cod;

    public PilotQuoteApplication(PilotQuoteStore store,Clock clock,boolean enabled) {
        this(store,clock,enabled,PickupPricing.disabled());
    }

    public PilotQuoteApplication(PilotQuoteStore store,Clock clock,boolean enabled,PickupPricing pickup) {
        this(store,clock,enabled,pickup,null);
    }

    public PilotQuoteApplication(PilotQuoteStore store,Clock clock,boolean enabled,PickupPricing pickup,CodPolicy cod) {
        this.cod=cod;
        this.store=store;this.clock=clock;this.enabled=enabled;
        this.pickup=Objects.requireNonNull(pickup);
    }
    private static PilotQuoteFailure fail(PilotQuoteFailure.Code code){return new PilotQuoteFailure(code);}
    private void current(Access a){a.requireCurrent();if(!enabled)throw fail(PILOT_DISABLED);}
    @Override public boolean enabled(){return enabled;}
    @Override public Rules rules(Access a){current(a);return store.rules(clock.instant());}
    @Override public Map<RoadService,Rules> dropOffOffers(Access a) {
        current(a);
        return store.dropOffOffers(clock.instant());
    }
    private BusinessQuotes.CodSelection selection(Long amount, Route route, Instant now) {
        if (amount == null) return null;
        if (cod == null) throw fail(PILOT_DISABLED);
        if ("LOCAL".equals(route.classification())) throw fail(UNSUPPORTED_ROUTE);
        if (amount < 1 || amount > cod.maximumVnd()) throw fail(VALIDATION_FAILED);
        return cod.issue(amount,now);
    }
    @Override public Quote create(Access a,Request request,UUID key){
        current(a);if(key==null||request==null||request.draftId()==null||request.draftVersion()<1||request.route()==null)throw fail(VALIDATION_FAILED);if(!request.ordinaryGoodsConfirmed())throw fail(ORDINARY_GOODS_REQUIRED);
        var r=request.route();if(!"ARGO-SIM-COVERAGE-1".equals(r.datasetVersion())||!Set.of("INTRA","INTER","LOCAL").contains(r.classification())||r.originCode()==null||r.destinationCode()==null)throw fail(UNSUPPORTED_ROUTE);
        PickupPricing.requireMethod(r, request.pickup());
        store.lockOwner(a.accountId());String input=store.canonical(request);var previous=store.byKey(a.accountId(),key);
        if(previous.isPresent()){var prior=previous.get();byte[] actual=store.fingerprint(prior.keyId(),a.accountId(),input),stored=prior.hash();try{if(!MessageDigest.isEqual(actual,stored))throw fail(IDEMPOTENCY_CONFLICT);}finally{Arrays.fill(actual,(byte)0);Arrays.fill(stored,(byte)0);}a.requireCurrent();return prior.quote();}
        if (request.serviceCode()!=null || "LOCAL".equals(r.classification()))
            Objects.requireNonNullElse(request.serviceCode(),RoadService.ROAD_STANDARD).requireOutbound(r,request.pickup()!=null);
        Instant now=clock.instant().truncatedTo(ChronoUnit.MICROS);
        Rules rules=request.serviceCode()==null ? store.rules(now) : store.dropOffOffers(now).get(request.serviceCode());
        if(rules==null) throw fail(UNSUPPORTED_ROUTE);
        List<Line> lines;try{lines=RoadTariffCalculation.calculate(rules,r.classification(),request.parcels());}catch(IllegalArgumentException invalid){throw fail(PARCEL_NOT_ELIGIBLE);}long total=0;for(var line:lines)total=Math.addExact(total,line.feeVnd());
        var selected = pickup.issue(a, r, request.pickup(), rules, now);
        if (selected != null) total = Math.addExact(total, selected.surchargeVnd());
        Quote quote=new Quote(UUID.randomUUID(),a.accountId(),request.draftId(),request.draftVersion(),rules.version(),r,request.parcels(),lines,total,rules.taxTreatment(),now,now.plusSeconds(rules.ttlSeconds()),null,selected,selection(request.codAmountVnd(),r,now));String kid=store.activeKey();byte[] hash=store.fingerprint(kid,a.accountId(),input);try{store.insert(quote,key,kid,hash);}finally{Arrays.fill(hash,(byte)0);}a.requireCurrent();a.meaningfulAction();return quote;
    }
    @Override public Quote get(Access a,UUID id){current(a);if(id==null)throw fail(VALIDATION_FAILED);Quote q=store.find(a.accountId(),id,false).orElseThrow(()->fail(RESOURCE_NOT_FOUND));a.requireCurrent();return q;}
    @Override public boolean usable(Access a,Quote q){
        current(a);
        if(q==null||!a.accountId().equals(q.accountId()))throw fail(RESOURCE_NOT_FOUND);
        Instant now=clock.instant();
        boolean valid=q.consumedBy()==null&&!now.isBefore(q.createdAt())&&now.isBefore(q.expiresAt())
            &&store.issuedRules(q.tariffVersion(),q.createdAt()).filter(r->pickup.valid(a,q.route(),q.pickupSelection(),r,now,q.createdAt(),q.expiresAt(),q.parcels(),q.feeLines(),q.totalVnd(),q.taxTreatment())).isPresent();
        if (valid && q.codSelection() != null)
            valid = q.codSelection().equals(selection(q.codSelection().amountVnd(),q.route(),now));
        a.requireCurrent();return valid;
    }
    @Override public UUID receipt(Access a,UUID key){current(a);if(key==null)throw fail(VALIDATION_FAILED);var q=store.byKey(a.accountId(),key).orElseThrow(()->fail(RESOURCE_NOT_FOUND)).quote();a.requireCurrent();return q.id();}
    @Override public Quote consume(Access a,UUID id,UUID draft,long version,UUID shipment){current(a);if(id==null||draft==null||version<1||shipment==null)throw fail(VALIDATION_FAILED);Quote q=store.find(a.accountId(),id,true).orElseThrow(()->fail(RESOURCE_NOT_FOUND));if(!q.draftId().equals(draft)||q.draftVersion()!=version)throw fail(PRECONDITION_STALE);if(q.consumedBy()!=null)throw fail(QUOTE_CONSUMED);Instant now=clock.instant().truncatedTo(ChronoUnit.MICROS);if(now.isBefore(q.createdAt())||!now.isBefore(q.expiresAt()))throw fail(QUOTE_EXPIRED);if(!usable(a,q))throw fail(QUOTE_EXPIRED);store.consume(a.accountId(),id,shipment,now);a.requireCurrent();return new Quote(q.id(),q.accountId(),q.draftId(),q.draftVersion(),q.tariffVersion(),q.route(),q.parcels(),q.feeLines(),q.totalVnd(),q.taxTreatment(),q.createdAt(),q.expiresAt(),shipment,q.pickupSelection(),q.codSelection());}
}
