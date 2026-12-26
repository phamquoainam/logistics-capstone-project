package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.workflow.internal.CourierHandbackDesignation;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.*;
import static com.elogistic.backend.workflow.internal.web.StationDeliveryReleaseHttp.*;

/** Resolve committed Orders failure and receiving Station; the caller supplies no history or destination. */
@RestController
@Profile("customer & identity & postgres & test & !prod & !production & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.courier-handback-enabled",havingValue="true")
@RequestMapping("/api/v1/courier/delivery-assignments/{assignmentId}/parcels/{parcelId}/handback-request")
public final class CourierHandbackRequestHttp {
    private final CourierAdmission courier;
    private final StaffRequestContext sessions;
    private final CourierHandbackDesignation commands;
    public CourierHandbackRequestHttp(CourierAdmission courier,
            @Qualifier("courierRequests") StaffRequestContext sessions,CourierHandbackDesignation commands) {
        this.courier=courier;this.sessions=sessions;this.commands=commands;
    }
    @PostMapping(consumes="application/json")
    public ResponseEntity<?> request(@PathVariable String assignmentId,@PathVariable String parcelId,HttpServletRequest http) {
        return execute(assignmentId,parcelId,http,false);
    }
    @PostMapping(value="/receipt",consumes="application/json")
    public ResponseEntity<?> receipt(@PathVariable String assignmentId,@PathVariable String parcelId,HttpServletRequest http) {
        return execute(assignmentId,parcelId,http,true);
    }
    private ResponseEntity<?> execute(String assignment,String parcel,HttpServletRequest http,boolean lookup) {
        try {
            if(!http.isSecure())throw problem(403,"HTTPS_REQUIRED");
            if(TransactionSynchronizationManager.isActualTransactionActive())throw problem(503,"SOURCE_UNAVAILABLE");
            var session=sessions.current();
            var result=courier.execute(session.encodedAccess(),session.requestId(),actor->{
                var input=body(http,Set.of("siteId","shipmentId"),"SOURCE_UNAVAILABLE");
                var saved=commands.execute(courierAccess(courier,actor),StationDeliveryReleaseHttp.uuid(input.get("siteId")),
                        new Binding(DeliveryAssignmentReadsHttp.uuid(parcel),StationDeliveryReleaseHttp.uuid(input.get("shipmentId"))),
                        new Revision(DeliveryAssignmentReadsHttp.uuid(assignment),expected(http)),key(http),lookup);
                if(lookup&&saved.created())throw new IllegalStateException("READ_ONLY_REQUIRED");
                if(saved.created())courier.meaningfulAction(actor);
                return saved.designation();
            });
            if(result.isEmpty())return ResponseEntity.noContent().header("Cache-Control","no-store").build();
            var saved=result.orElseThrow();
            return ResponseEntity.ok().header("Cache-Control","no-store").body(new CourierHandbacks.Selection(
                    saved.station().id(),saved.station().version(),saved.request().id(),saved.request().version(),
                    saved.items().stream().map(item->new CourierHandbacks.Parcel(item.release().binding().parcelId(),
                            item.release().assignment().id(),item.release().assignment().version())).toList()));
        }catch(IdentityCommandFailure failure){throw problem(401,"SESSION_INVALID");}
        catch(CourierSites.ScopeChanged failure){throw problem(403,"AUTHORITY_REQUIRED");}
        catch(DeliveryAssignments.Failure failure){throw problem(switch(failure.code()) {
            case VALIDATION_FAILED->400;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;
            case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT->409;case ASSIGNMENT_UNAVAILABLE->503;
        },failure.code().name());}
        catch(IllegalArgumentException failure){throw problem("IDEMPOTENCY_CONFLICT".equals(failure.getMessage())?409:400,
                "IDEMPOTENCY_CONFLICT".equals(failure.getMessage())?"IDEMPOTENCY_CONFLICT":"VALIDATION_FAILED");}
        catch(org.springframework.dao.DataAccessException|org.springframework.transaction.TransactionException|IllegalStateException failure) {
            throw problem("HANDBACK_NOT_AUTHORIZED".equals(failure.getMessage())?409:503,
                    "HANDBACK_NOT_AUTHORIZED".equals(failure.getMessage())?"HANDBACK_NOT_ELIGIBLE":"SOURCE_UNAVAILABLE");
        }
    }
}
