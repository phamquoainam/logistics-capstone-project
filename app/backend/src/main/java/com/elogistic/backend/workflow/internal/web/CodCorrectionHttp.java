package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.*;
import com.elogistic.backend.finance.api.CodCorrections;
import com.elogistic.backend.finance.api.CodCorrections.*;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Conflict;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.ReconciliationHttpGuard.response;

/** TEST-only. The route selects the channel and permission. No client-selected actor or adjustment. */
@RestController
@Profile("customer & identity & postgres & test & !production & !prod & !migration & !demo")
@ConditionalOnProperty(name="finance.reconciliation.corrections.enabled", havingValue="true")
@RequestMapping(consumes="application/json", produces="application/json")
public final class CodCorrectionHttp {
    private static final String MOBILE="/api/v1/courier/sites/{stationId}/remittances/corrections";
    private static final String WEB="/api/v1/finance-operations/sites/{stationId}/remittances/corrections";
    private static final Set<String> CASE=Set.of("caseId","caseRevision");
    private static final Set<String> ITEM=Set.of("caseId","caseRevision","collectionId","differenceVnd","step");
    private final ReconciliationHttpGuard web;
    private final StaffRequestContext couriers;
    private final Admission admission;
    private final CodCorrections provider;

    public interface Admission {
        <T> T issue(StaffRequestContext.Request current, Binding binding, Function<CodCaseAccess,T> work);

        /** Use the existing finite duty as a routing hint only. issue() must still verify it in full. */
        default Binding assignedPreview(StaffRequestContext.Request session, UUID station, UUID collection) {
            throw new Unavailable();
        }
    }

    public CodCorrectionHttp(@Qualifier("courierRequests") StaffRequestContext couriers,
                             @Qualifier("financeRequests") StaffRequestContext cashiers,
                             Admission admission, CodCorrections provider, Environment env) {
        this.web = new ReconciliationHttpGuard(cashiers,env);
        this.couriers = Objects.requireNonNull(couriers);
        this.admission = Objects.requireNonNull(admission);
        this.provider = Objects.requireNonNull(provider);
    }

    @PostMapping(MOBILE + "/preview")
    public ResponseEntity<?> courierPreview(@PathVariable String stationId, HttpServletRequest http) {
        return run(stationId,http,Action.COD_CORRECTION_COURIER,Operation.PREVIEW);
    }
    @PostMapping(MOBILE + "/confirm")
    public ResponseEntity<?> courierConfirm(@PathVariable String stationId, HttpServletRequest http) {
        return run(stationId,http,Action.COD_CORRECTION_COURIER,Operation.CONFIRM);
    }
    @PostMapping(MOBILE + "/receipt")
    public ResponseEntity<?> courierReceipt(@PathVariable String stationId, HttpServletRequest http) {
        return run(stationId,http,Action.COD_CORRECTION_COURIER,Operation.RECEIPT);
    }
    @PostMapping(WEB + "/preview")
    public ResponseEntity<?> cashierPreview(@PathVariable String stationId, HttpServletRequest http) {
        return run(stationId,http,Action.COD_CORRECTION_CASHIER,Operation.PREVIEW);
    }
    @PostMapping(WEB + "/confirm")
    public ResponseEntity<?> cashierConfirm(@PathVariable String stationId, HttpServletRequest http) {
        return run(stationId,http,Action.COD_CORRECTION_CASHIER,Operation.CONFIRM);
    }
    @PostMapping(WEB + "/receipt")
    public ResponseEntity<?> cashierReceipt(@PathVariable String stationId, HttpServletRequest http) {
        return run(stationId,http,Action.COD_CORRECTION_CASHIER,Operation.RECEIPT);
    }

    private ResponseEntity<?> run(String station, HttpServletRequest http, Action action, Operation op) {
        var session = action==Action.COD_CORRECTION_COURIER
                ? ReconciliationHttpGuard.bearer(couriers,http) : web.authenticate(http);
        var preview = op==Operation.PREVIEW;
        if (preview && http.getHeader("Idempotency-Key")!=null) throw NetworkInput.invalid();
        boolean byCollection = preview && action==Action.COD_CORRECTION_COURIER;
        var fields = byCollection ? Set.of("caseId","caseRevision","collectionId") : preview ? CASE : ITEM;
        var body = NetworkInput.body(http,fields);
        if (byCollection && body.propertyNames().equals(Set.of("collectionId"))) {
            var site = NetworkInput.id(station);
            var collection = NetworkInput.id(NetworkInput.string(body,"collectionId",36));
            var selected = admission.assignedPreview(session,site,collection);
            if (selected==null || selected.action()!=action || selected.operation()!=Operation.PREVIEW
                    || !site.equals(selected.scopeId()) || selected.revision()!=1) throw new Unavailable();
            Offer item = admission.issue(session,selected,access -> provider.previewCollection(access,selected,collection));
            if (item==null || !collection.equals(item.collectionId()) || !selected.caseId().equals(item.caseId())
                    || item.caseRevision()!=selected.revision() || item.step().permission!=action) throw new Unavailable();
            return response(200).body(item);
        }
        if (!body.propertyNames().equals(preview ? CASE : ITEM)) throw NetworkInput.invalid();
        var id = NetworkInput.id(NetworkInput.string(body,"caseId",36));
        var rev = ReconciliationHttpGuard.positive(body.get("caseRevision"));
        if (rev!=1) throw NetworkInput.invalid();
        var binding = new Binding(action,op,NetworkInput.id(station),id,rev,preview ? null : NetworkInput.key(http));
        if (preview) {
            Offer offer = admission.issue(session,binding,access -> provider.preview(access,binding));
            if (offer==null || !offer.caseId().equals(id) || offer.caseRevision()!=rev || offer.step().permission!=action)
                throw new Unavailable();
            return response(200).body(offer);
        }
        Step step;
        try { step = Step.valueOf(NetworkInput.string(body,"step",24)); }
        catch (IllegalArgumentException invalid) { throw NetworkInput.invalid(); }
        if (step.permission!=action) throw NetworkInput.invalid();
        var item = new Offer(id,rev,NetworkInput.id(NetworkInput.string(body,"collectionId",36)),
                ReconciliationHttpGuard.positive(body.get("differenceVnd")),step);
        var command = new Command(binding,item);
        Receipt result = admission.issue(session,binding,access -> op==Operation.RECEIPT
                ? provider.receipt(access,command) : provider.confirm(access,command));
        if (result==null || !item.equals(result.item())) throw new Unavailable();
        return response(200).body(result);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> failure(Exception failure) {
        if (failure instanceof Conflict)
            return response(409).body(Map.of("code","RECONCILIATION_ORIGINAL_CONFLICT"));
        return ReconciliationHttpGuard.failure(failure,"RECONCILIATION_CORRECTION_UNAVAILABLE");
    }
}
