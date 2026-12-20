package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference;
import com.elogistic.backend.orders.api.PendingCodBookings.Mode;
import com.elogistic.backend.orders.api.PendingCodBookings.Modes;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;

import static com.elogistic.backend.workflow.internal.web.CourierDeliveryCompletionHttp.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Explicit isolated B/C host only. No amount reader, collection writer or receipt lookup. */
@RestController
@Profile("bc-non-cod-test & customer & identity & postgres & !prod & !production & !migration & !demo")
final class NonCodCollectionModeTestHost {
    private final CourierAdmission admission;
    private final StaffRequestContext requests;
    private final CourierDeliveryCompletionCommands commands;
    private final Modes modes;
    private final Environment settings;

    NonCodCollectionModeTestHost(CourierAdmission admission,
            @Qualifier("courierRequests") StaffRequestContext requests,
            CourierDeliveryCompletionCommands commands,
            @Qualifier("deliveryRestrictionReads") Modes modes, Environment settings) {
        this.admission = admission;
        this.requests = requests;
        this.commands = commands;
        this.modes = modes;
        this.settings = settings;
        requireIsolated();
    }

    private void requireIsolated() {
        if (!settings.acceptsProfiles(Profiles.of(
                "bc-non-cod-test & customer & identity & postgres & !prod & !production & !migration & !demo"))
                || !"TEST".equals(settings.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(settings.getProperty("customer.rollout")))
            throw new IllegalStateException("BC_TEST_REQUIRED");
        for (String capability : Set.of("dispatch", "recovery", "collection"))
            if (!"false".equalsIgnoreCase(settings.getProperty("shipping.pilot.cod-" + capability + "-enabled", "false")))
                throw new IllegalStateException("BC_COD_DISABLED_REQUIRED");
    }

    record Result(UUID assignmentId, long assignmentVersion, UUID shipmentId, UUID parcelId, Mode mode) {
        @Override public String toString() { return "CollectionMode[redacted]"; }
    }

    @GetMapping("/api/v1/courier/delivery-assignments/{assignmentId}/shipments/{shipmentId}/collection-mode")
    ResponseEntity<Result> mode(@PathVariable String assignmentId, @PathVariable String shipmentId,
                                HttpServletRequest http) {
        requireIsolated();
        var request = requests.current();
        noBody(http);
        if (!"GET".equals(http.getMethod()) ||
                !http.getParameterMap().keySet().equals(Set.of("assignmentVersion", "parcelId")))
            throw problem(400, "VALIDATION_FAILED");
        var ref = new Reference(uuid(assignmentId), number(parameter(http, "assignmentVersion")));
        var anchor = new Binding(uuid(parameter(http, "parcelId")), uuid(shipmentId));
        var verified = safe(() -> admission.execute(request.encodedAccess(), request.requestId(), context -> {
            if (!TransactionSynchronizationManager.isActualTransactionActive()
                    || !TransactionSynchronizationManager.isSynchronizationActive()
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
                throw problem(503, "SOURCE_UNAVAILABLE");
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw problem(503, "SOURCE_UNAVAILABLE");
                    requireIsolated();
                }
            });
            var actor = access(admission, context, "TEST");
            boolean[] released = {false};
            var result = modes.verifyMode(actor, anchor, () -> { throw problem(403, "AUTHORITY_REQUIRED"); }, () -> {
                var detail = commands.detail(actor, ref, anchor);
                if (detail == null || !ref.assignmentId().equals(detail.assignmentId())
                        || ref.assignmentVersion() != detail.assignmentVersion()
                        || !anchor.shipmentId().equals(detail.shipmentId()) || !anchor.parcelId().equals(detail.parcelId())
                        || detail.completionVersion() != 1 || detail.state() != TerminalDeliveryFacts.State.NONE
                        || detail.deliveredAt() != null)
                    throw problem(412, "PRECONDITION_STALE");
                // The accepted id alone belongs to a parcel. Verify its V74 reservation
                // under the same actor and transaction, after the locked Release read.
                if (detail.acceptedPodId() != null) {
                    var pod = commands.reservationBinding(actor, ref.assignmentId(),
                            anchor.parcelId(), detail.acceptedPodId());
                    if (pod == null || !ref.equals(pod.reference()) || !anchor.equals(pod.binding())
                            || !detail.acceptedPodId().equals(pod.podId())
                            || pod.originalCompletionVersion() != detail.completionVersion())
                        throw problem(412, "PRECONDITION_STALE");
                }
                released[0] = true;
            });
            if (!released[0] || result != Mode.NON_COD) throw problem(503, "SOURCE_UNAVAILABLE");
            admission.requireCurrent(context);
            return result;
        }));
        if (verified != Mode.NON_COD) throw problem(503, "SOURCE_UNAVAILABLE");
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(new Result(ref.assignmentId(), ref.assignmentVersion(), anchor.shipmentId(), anchor.parcelId(), verified));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> denied(Exception ex) {
        if (ex instanceof CustomerProfileHttp.HttpProblem p)
            return reject(p.status, p.code);
        if (ex instanceof com.elogistic.backend.identity.api.IdentityCommandFailure)
            return reject(401, "SESSION_INVALID");
        if (ex instanceof SecurityException || ex instanceof com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged)
            return reject(403, "AUTHORITY_REQUIRED");
        return reject(503, "SOURCE_UNAVAILABLE");
    }

    private ResponseEntity<Map<String, String>> reject(int status, String code) {
        return ResponseEntity.status(status).header("Cache-Control", "no-store").body(Map.of("code", code));
    }
}
