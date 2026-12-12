package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.DestinationDeliveryEligibility;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Native Operations only. Exact-site permission/currentness is enforced by the owning read. */
@RestController @Profile("customer & identity")
public final class DestinationDeliveryEligibilityHttp {
    private final OperationalStaffAdmission admission;
    private final StaffRequestContext requests;
    private final DestinationDeliveryEligibility reads;
    public DestinationDeliveryEligibilityHttp(OperationalStaffAdmission admission,
            @Qualifier("operationsRequests") StaffRequestContext requests, DestinationDeliveryEligibility reads) {
        this.admission = admission; this.requests = requests; this.reads = reads;
    }
    private <T> T execute(Function<OperationalStaffAdmission.Context, T> work) {
        var request = requests.current();
        try { return admission.execute(request.encodedAccess(), request.requestId(), work); }
        catch (DestinationDeliveryFacts.Failure failure) {
            throw problem(switch (failure.code()) {
                case VALIDATION_FAILED -> 400;
                case SESSION_INVALID -> 401;
                case AUTHORITY_REQUIRED -> 403;
                case RESOURCE_NOT_FOUND -> 404;
                case ELIGIBILITY_UNAVAILABLE -> 503;
            }, failure.code().name());
        } catch (IdentityCommandFailure failure) { throw problem(401, "SESSION_INVALID"); }
        catch (org.springframework.dao.DataAccessException | IllegalStateException | IllegalArgumentException unavailable) {
            throw problem(503, "ELIGIBILITY_UNAVAILABLE");
        }
    }
    private DestinationDeliveryFacts.Access access(OperationalStaffAdmission.Context context) {
        return new DestinationDeliveryFacts.Access() {
            public UUID accountId() { admission.requireCurrent(context); return context.actor().accountId(); }
            public UUID sessionId() { admission.requireCurrent(context); return context.sessionId(); }
            public long securityVersion() { admission.requireCurrent(context); return context.actor().securityVersion(); }
            public UUID requestId() { admission.requireCurrent(context); return context.requestId(); }
            public void requireCurrent(Object resource) { admission.requireCurrent(context, resource); }
        };
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/delivery-eligibility")
    public DestinationDeliveryEligibility.Page list(@PathVariable String siteId, HttpServletRequest request) {
        return execute(context -> {
            closed(request, Set.of("parcelId", "after", "limit"));
            UUID site = uuid(siteId), parcel = optional(request.getParameter("parcelId")), after = optional(request.getParameter("after"));
            if (parcel != null && after != null) throw problem(400, "VALIDATION_FAILED");
            return reads.list(access(context), site, parcel, after, limit(request.getParameter("limit")));
        });
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/delivery-eligibility/{parcelId}")
    public DestinationDeliveryEligibility.Detail detail(@PathVariable String siteId, @PathVariable String parcelId,
            HttpServletRequest request) {
        return execute(context -> {
            closed(request, Set.of());
            return reads.detail(access(context), uuid(siteId), uuid(parcelId));
        });
    }
    private static void closed(HttpServletRequest request, Set<String> keys) {
        if (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null
                || !keys.containsAll(request.getParameterMap().keySet())
                || request.getParameterMap().values().stream().anyMatch(values -> values.length != 1))
            throw problem(400, "VALIDATION_FAILED");
    }
    private static UUID optional(String value) { return value == null ? null : uuid(value); }
    private static UUID uuid(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (!id.toString().equals(value) || id.equals(new UUID(0, 0))) throw new IllegalArgumentException();
            return id;
        } catch (IllegalArgumentException invalid) { throw problem(400, "VALIDATION_FAILED"); }
    }
    private static int limit(String value) {
        if (value == null) return 25;
        if (!value.matches("[1-9][0-9]?")) throw problem(400, "VALIDATION_FAILED");
        int limit = Integer.parseInt(value);
        if (limit > 50) throw problem(400, "VALIDATION_FAILED");
        return limit;
    }
}
