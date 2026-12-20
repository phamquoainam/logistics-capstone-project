package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.workflow.internal.DispatcherFirstFailure;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.uuid;

/** Only original assignment and parcel locators cross the wire. Resolve the evidence under Ops admission. */
@RestController
@Profile("customer & identity & postgres & !production & !prod & !migration & !demo")
@ConditionalOnProperty(name = "shipping.pilot.dispatcher-reattempt-enabled", havingValue = "true")
@RequestMapping("/api/v1/ops/sites/{siteId}/delivery-assignments/{assignmentId}/reattempt")
public final class DispatcherReattemptHttp {
    private final OperationalStaffAdmission identity;
    private final StaffRequestContext requests;
    private final DispatcherFirstFailure commands;

    public DispatcherReattemptHttp(OperationalStaffAdmission identity,
            @Qualifier("operationsRequests") StaffRequestContext requests, DispatcherFirstFailure commands) {
        this.identity = identity;
        this.requests = requests;
        this.commands = commands;
    }

    public record Receipt(UUID assignmentId, long assignmentVersion, UUID receiptId, String committedAt) {
        @Override public String toString() { return "ReattemptReceipt[redacted]"; }
    }

    @PostMapping(consumes = "application/json")
    public ResponseEntity<Receipt> submit(@PathVariable String siteId, @PathVariable String assignmentId,
                                          HttpServletRequest request) {
        return execute(siteId, assignmentId, request, false);
    }

    @PostMapping(value = "/receipt", consumes = "application/json")
    public ResponseEntity<Receipt> receipt(@PathVariable String siteId, @PathVariable String assignmentId,
                                           HttpServletRequest request) {
        return execute(siteId, assignmentId, request, true);
    }

    private ResponseEntity<Receipt> execute(String siteId, String assignmentId, HttpServletRequest http,
                                             boolean lookup) {
        try {
            if (TransactionSynchronizationManager.isActualTransactionActive())
                throw problem(503, "ASSIGNMENT_UNAVAILABLE");
            var request = requests.current();
            var receipt = identity.execute(request.encodedAccess(), request.requestId(), actor -> {
                var site = uuid(siteId);
                var original = new Revision(uuid(assignmentId), StationDeliveryReleaseHttp.expected(http));
                var key = StationDeliveryReleaseHttp.key(http);
                var input = StationDeliveryReleaseHttp.body(http, Set.of("parcelId", "shipmentId"), "ASSIGNMENT_UNAVAILABLE");
                var parcel = new Binding(StationDeliveryReleaseHttp.uuid(input.get("parcelId")),
                        StationDeliveryReleaseHttp.uuid(input.get("shipmentId")));
                var result = lookup ? commands.recover(actor, site, parcel, original, key)
                                    : commands.submit(actor, site, parcel, original, key);
                var saved = result.receipt();
                if (lookup && !saved.replayed()) throw new IllegalStateException("RECEIPT_REQUIRED");
                if (!saved.replayed()) identity.meaningfulAction(actor);
                return new Receipt(saved.assignmentId(), saved.committedVersion(), saved.id(), saved.committedAt().toString());
            });
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(receipt);
        } catch (IdentityCommandFailure failure) {
            throw problem(401, "SESSION_INVALID");
        } catch (CourierSites.ScopeChanged failure) {
            throw problem(403, "AUTHORITY_REQUIRED");
        } catch (DeliveryAssignments.Failure failure) {
            throw problem(switch (failure.code()) {
                case VALIDATION_FAILED -> 400;
                case AUTHORITY_REQUIRED -> 403;
                case RESOURCE_NOT_FOUND -> 404;
                case PRECONDITION_STALE -> 412;
                case IDEMPOTENCY_CONFLICT, STATE_CONFLICT -> 409;
                case ASSIGNMENT_UNAVAILABLE -> 503;
            }, failure.code().name());
        } catch (IllegalArgumentException failure) {
            if ("IDEMPOTENCY_CONFLICT".equals(failure.getMessage())) throw problem(409, "IDEMPOTENCY_CONFLICT");
            throw problem(400, "VALIDATION_FAILED");
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException
                 | IllegalStateException failure) {
            throw problem(503, "ASSIGNMENT_UNAVAILABLE");
        }
    }
}
