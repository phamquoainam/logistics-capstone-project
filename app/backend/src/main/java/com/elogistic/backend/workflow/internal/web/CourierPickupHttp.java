package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierPickupReads;
import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.PickupRequestReads.PickupAddress;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.*;

/** Requires a configured owning reader. No default flag or alternative source. */
@RestController
@Profile("customer & identity")
@ConditionalOnProperty(name = "shipping.pilot.courier-pickup-read-enabled", havingValue = "true")
public final class CourierPickupHttp {
    private final CourierAdmission courier;
    private final StaffRequestContext requests;
    private final CourierPickupReads tasks;

    public CourierPickupHttp(CourierAdmission courier, @Qualifier("courierRequests") StaffRequestContext requests,
                             CourierPickupReads tasks) {
        this.courier = courier;
        this.requests = requests;
        this.tasks = tasks;
    }

    public record Window(String start, String end, String zone) {}
    public record Detail(UUID assignmentId, long assignmentVersion, UUID stationId, Window slot,
                         int parcelCount, String state, UUID shipmentId,
                         List<CourierPickupReads.Parcel> parcels, PickupAddress pickupAddress) {
        @Override public String toString() { return "CourierPickupDetail[redacted]"; }
    }

    @GetMapping("/api/v1/courier/pickup-assignments/{assignmentId}")
    public ResponseEntity<Detail> detail(@PathVariable String assignmentId, HttpServletRequest http) {
        try {
            var request = requests.current();
            var detail = courier.execute(request.encodedAccess(), request.requestId(), context -> {
                closed(http, Set.of(), "PICKUP_UNAVAILABLE");
                var id = uuid(assignmentId);
                var access = courierAccess(courier, context);
                var task = tasks.detail(access, id);
                courier.requireCurrent(context);
                if (task == null || !id.equals(task.assignment().id())) throw problem(503, "PICKUP_UNAVAILABLE");
                var slot = task.slot();
                var window = new Window(slot.start().toString(), slot.end().toString(), slot.zone().getId());
                return new Detail(id, task.assignment().version(), task.stationId(), window, task.parcels().size(),
                        "OPEN", task.shipmentId(), task.parcels(), task.pickupAddress());
            });
            return ResponseEntity.ok().header("Cache-Control", "no-store")
                    .eTag("\"" + detail.assignmentVersion() + "\"").body(detail);
        } catch (IdentityCommandFailure denied) {
            throw problem(401, "SESSION_INVALID");
        } catch (CourierPickupReads.NotFound missing) {
            throw problem(404, "RESOURCE_NOT_FOUND");
        } catch (CourierSites.ScopeChanged changed) {
            throw problem(403, "AUTHORITY_REQUIRED");
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException
                 | IllegalStateException unavailable) {
            throw problem(503, "PICKUP_UNAVAILABLE");
        }
    }
}
