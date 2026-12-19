package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.finance.api.RemittanceHolders;
import com.elogistic.backend.finance.api.RemittanceHolders.Holder;
import com.elogistic.backend.finance.api.RemittanceHolders.Statement;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.elogistic.backend.workflow.internal.web.CourierDeliveryCompletionHttp.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Separate admissions for the two attestations. Never return another participant or the combined result. */
@RestController
@Profile("customer & identity & postgres & test & !production & !prod & !migration & !demo")
@ConditionalOnProperty(name = "shipping.pilot.remittance-holder-enabled", havingValue = "true")
public final class RemittanceHolderHttp {
    private static final String MOBILE = "/api/v1/courier/sites/{stationId}/remittances/holder";
    private static final String WEB = "/api/v1/finance-operations/sites/{stationId}/remittances/holder";
    private static final Set<String> FIELDS = Set.of("shiftId", "shiftVersion", "shiftAssignmentId",
            "shiftAssignmentVersion", "requestId", "collectionId", "holder");

    private final StaffRequestContext couriers;
    private final StaffRequestContext cashiers;
    private final RemittanceWorkflow workflow;
    private final RemittanceWorkflow.HolderAdmission holderAdmission;
    private final RemittanceHolders mobile;
    private final RemittanceHolders web;
    private final RemittanceHolders.Issuer issuer;
    private final String origin;

    public RemittanceHolderHttp(@Qualifier("courierRequests") StaffRequestContext couriers,
            @Qualifier("financeRequests") StaffRequestContext cashiers, RemittanceWorkflow workflow,
            RemittanceWorkflow.HolderAdmission holderAdmission,
            @Qualifier("courierHolderStatements") RemittanceHolders mobile,
            @Qualifier("cashierHolderStatements") RemittanceHolders web,
            RemittanceHolders.Issuer issuer, Environment env) {
        CourierRemittanceReceiptHttp.requireTest(env);
        origin = CashierJournalHttp.financeOrigin(env);
        this.couriers = couriers;
        this.cashiers = cashiers;
        this.workflow = workflow;
        this.holderAdmission = java.util.Objects.requireNonNull(holderAdmission);
        this.mobile = mobile;
        this.web = web;
        this.issuer = issuer;
    }

    record View(UUID receiptId, String holder, String recordedAt) {
        @Override public String toString() { return "HolderReceipt[redacted]"; }
    }

    @PostMapping(value = MOBILE, consumes = "application/json")
    public ResponseEntity<View> courier(@PathVariable String stationId, HttpServletRequest http) {
        return handle(stationId, http, Action.SUBMIT, true);
    }

    @PostMapping(value = MOBILE + "/receipt", consumes = "application/json")
    public ResponseEntity<View> courierReceipt(@PathVariable String stationId, HttpServletRequest http) {
        return handle(stationId, http, Action.SUBMIT, false);
    }

    @PostMapping(value = WEB, consumes = "application/json")
    public ResponseEntity<View> cashier(@PathVariable String stationId, HttpServletRequest http) {
        return handle(stationId, http, Action.CLOSE, true);
    }

    @PostMapping(value = WEB + "/receipt", consumes = "application/json")
    public ResponseEntity<View> cashierReceipt(@PathVariable String stationId, HttpServletRequest http) {
        return handle(stationId, http, Action.CLOSE, false);
    }

    private ResponseEntity<View> handle(String stationId, HttpServletRequest http, Action action, boolean write) {
        if (!http.isSecure()) throw new SecurityException();
        if (http.getQueryString() != null) throw problem(400, "VALIDATION_FAILED");
        boolean courier = action == Action.SUBMIT;
        var session = courier ? couriers.current() : CashierJournalHttp.admit(cashiers, origin, http);
        var station = uuid(stationId);
        var originalKey = key(http);
        var input = body(http, FIELDS);
        Holder holder;
        try {
            holder = Holder.valueOf(text(input.get("holder")));
        } catch (IllegalArgumentException malformed) {
            throw problem(400, "VALIDATION_FAILED");
        }
        var statement = new Statement(
                new Reference(uuid(text(input.get("shiftId"))), integer(input.get("shiftVersion"))),
                new Reference(uuid(text(input.get("shiftAssignmentId"))), integer(input.get("shiftAssignmentVersion"))),
                uuid(text(input.get("requestId"))), uuid(text(input.get("collectionId"))), holder);
        var provider = courier ? mobile : web;
        RemittanceWorkflow.Work<View> work = (actor, access) -> {
            var proof = issuer.bind(action, actor, station, access);
            if (proof == null) throw new SecurityException();
            var result = write ? provider.declare(access, proof, actor, station, originalKey, statement)
                    : provider.receipt(access, proof, actor, station, originalKey, statement);
            if (result == null || result.holder() != statement.holder())
                throw problem(503, "SOURCE_UNAVAILABLE");
            return new View(result.receiptId(), result.holder().name(), result.recordedAt().toString());
        };
        View result = courier ? workflow.courier(session.encodedAccess(), session.requestId(), station, action, work)
                : workflow.cashierHolder(holderAdmission, write ? RemittanceWorkflow.HolderOperation.DECLARE
                        : RemittanceWorkflow.HolderOperation.RECEIPT, session.encodedAccess(), session.requestId(),
                        station, originalKey, work);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(result);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> denied(Exception failure) {
        if (failure instanceof RemittanceHolders.Conflict)
            return ResponseEntity.status(409).header("Cache-Control", "no-store").body(Map.of("code","HOLDER_CONFLICT"));
        return CourierCodReceiptHttp.error(failure);
    }
}
