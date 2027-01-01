package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.api.MerchantStatementReads;
import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.workflow.internal.web.MerchantStatementHttp.Detail;
import com.elogistic.backend.workflow.internal.web.MerchantStatementHttp.Summary;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.elogistic.backend.workflow.internal.web.MerchantStatementHttp.missing;
import static com.elogistic.backend.workflow.internal.web.MerchantStatementHttp.response;

@RestController
@Profile("identity & customer & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = {"shipping.pilot.unified-cod-enabled", "finance.merchant-statements.enabled"}, havingValue = "true")
@RequestMapping(path = "/api/v1/customer/cod-statements", consumes = "application/json", produces = "application/json")
public final class PersonalStatementHttp {
    private final CustomerAdmission admission;
    private final CustomerRequestContext requests;
    private final MerchantStatementReads finance;
    private final MerchantStatementHttp input;

    public PersonalStatementHttp(CustomerAdmission admission, CustomerRequestContext requests,
                                 MerchantStatementReads finance, MerchantStatementHttp input) {
        this.admission = admission;
        this.requests = requests;
        this.finance = finance;
        this.input = input;
    }

    @PostMapping("/history")
    public ResponseEntity<MerchantStatementReads.History> history(HttpServletRequest request) {
        int page = input.page(request);
        return response(read(access -> {
            var result = finance.history(access, page);
            if (result.organization() != null || !access.requireAccount().equals(result.account()) || result.page() != page) throw missing();
            return result;
        }));
    }

    @PostMapping("/shipment")
    public ResponseEntity<MerchantStatementReads.Progress> shipment(HttpServletRequest request) {
        var reference = BusinessPreparationHttp.uuid(input.selector(request, "shipment"));
        return response(read(access -> finance.shipment(access, reference)
                .filter(row -> row.organization() == null && access.requireAccount().equals(row.account())
                        && reference.equals(row.shipment()))
                .orElseThrow(MerchantStatementHttp::missing)));
    }

    @PostMapping("/list")
    public ResponseEntity<List<Summary>> list(HttpServletRequest request) {
        var day = input.businessDate(request);
        var result = statement(access -> finance.onDate(access, day));
        if (result.isPresent() && !day.equals(result.get().businessDate())) throw missing();
        return response(result.map(row -> List.of(Summary.from(row))).orElseGet(List::of));
    }

    @PostMapping("/detail")
    public ResponseEntity<Detail> detail(HttpServletRequest request) {
        var id = BusinessPreparationHttp.uuid(input.selector(request, "settlementId"));
        return response(Detail.from(statement(access -> finance.detail(access, id))
                .filter(row -> id.equals(row.settlement())).orElseThrow(MerchantStatementHttp::missing)));
    }

    private Optional<MerchantCodStatement> statement(Function<MerchantStatementReads.Personal, Optional<MerchantCodStatement>> work) {
        return read(access -> {
            var result = work.apply(access);
            if (result.isPresent() && !access.requireAccount().equals(result.get().account())) throw missing();
            return result;
        });
    }

    private <T> T read(Function<MerchantStatementReads.Personal, T> work) {
        var current = requests.current();
        try {
            return admission.execute(current.encodedAccess(), current.requestId(), Set.of(), context -> {
                MerchantStatementReads.Personal access = () -> {
                    admission.requireCurrent(context);
                    var actor = context.actor();
                    if (!actor.eligible() || actor.verifiedEmail() == null || actor.verifiedEmail().isBlank()
                            || !actor.equals(context.subjects().get(actor.accountId()))) throw missing();
                    return actor.accountId();
                };
                UUID subject = access.requireAccount();
                var value = work.apply(access);
                if (!subject.equals(access.requireAccount())) throw missing();
                return value;
            });
        } catch (SecurityException denied) { throw missing(); }
    }
}
