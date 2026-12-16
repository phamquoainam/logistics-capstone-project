package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierPickupReads;
import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.PickupRequestReads.PickupAddress;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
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

    public record Window(String start, String end, String zone) {
        static Window from(com.elogistic.backend.orders.api.PickupRequestReads.Slot slot) {
            return new Window(slot.start().toString(), slot.end().toString(), slot.zone().getId());
        }
    }
    public record Item(UUID assignmentId, long assignmentVersion, UUID stationId, Window slot,
                       int parcelCount, String state) {}
    public record Page(List<Item> items, UUID nextAfter) {}
    public record Detail(UUID assignmentId, long assignmentVersion, UUID stationId, Window slot,
                         int parcelCount, String state, UUID shipmentId,
                         List<CourierPickupReads.Parcel> parcels, PickupAddress pickupAddress) {
        @Override public String toString() { return "CourierPickupDetail[redacted]"; }
    }

    @GetMapping("/api/v1/courier/pickup-assignments")
    public ResponseEntity<Page> list(HttpServletRequest http) {
        var page = authorized(access -> {
            closed(http, Set.of("after", "limit"), "PICKUP_UNAVAILABLE");
            var after = optional(http.getParameter("after"));
            int size = limit(http.getParameter("limit"));
            var result = tasks.list(access, after, size);
            if (result == null) throw problem(503, "PICKUP_UNAVAILABLE");
            result.verify(after, size);
            var items = result.items().stream().map(item -> new Item(item.assignment().id(),
                    item.assignment().version(), item.stationId(), Window.from(item.slot()), item.parcelCount(), "OPEN")).toList();
            return new Page(items, result.nextAfter());
        });
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(page);
    }

    public record HandoverPage(UUID stationId, CourierPickupReads.HandoverState state,
                               List<CourierPickupReads.Handover> items, UUID nextAfter) {
        @Override public String toString() { return "PickupHandoverPage[redacted]"; }
    }

    @GetMapping("/api/v1/courier/pickup-assignments/handovers")
    public ResponseEntity<HandoverPage> handovers(HttpServletRequest http) {
        var page = authorized(access -> {
            closed(http, Set.of("stationId", "state", "after", "limit"), "PICKUP_UNAVAILABLE");
            if (http.getHeader("Idempotency-Key") != null || http.getHeader("If-Match") != null)
                throw problem(400, "VALIDATION_FAILED");
            var site = uuid(java.util.Objects.toString(http.getParameter("stationId"), ""));
            CourierPickupReads.HandoverState state;
            try { state = CourierPickupReads.HandoverState.valueOf(java.util.Objects.toString(http.getParameter("state"), "")); }
            catch (IllegalArgumentException invalid) { throw problem(400, "VALIDATION_FAILED"); }
            var after = optional(http.getParameter("after"));
            int size = limit(http.getParameter("limit"));
            var result = tasks.handovers(access, site, state, after, size);
            if (result == null) throw problem(503, "PICKUP_UNAVAILABLE");
            result.verify(site, state, after, size);
            return new HandoverPage(site, state, result.items(), result.nextAfter());
        });
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(page);
    }

    @GetMapping("/api/v1/courier/pickup-assignments/{assignmentId}")
    public ResponseEntity<Detail> detail(@PathVariable String assignmentId, HttpServletRequest http) {
        var detail = authorized(access -> {
            closed(http, Set.of(), "PICKUP_UNAVAILABLE");
            var id = uuid(assignmentId);
            var task = tasks.detail(access, id);
            if (task == null || !id.equals(task.assignment().id())) throw problem(503, "PICKUP_UNAVAILABLE");
            return new Detail(id, task.assignment().version(), task.stationId(), Window.from(task.slot()), task.parcels().size(),
                    "OPEN", task.shipmentId(), task.parcels(), task.pickupAddress());
        });
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .eTag("\"" + detail.assignmentVersion() + "\"").body(detail);
    }

    private <T> T authorized(Function<CourierAccess,T> read) {
        try {
            var request = requests.current();
            return courier.execute(request.encodedAccess(), request.requestId(), context -> {
                var result = read.apply(courierAccess(courier, context));
                courier.requireCurrent(context);
                return result;
            });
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
