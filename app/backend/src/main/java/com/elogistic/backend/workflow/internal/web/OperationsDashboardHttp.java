package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.OperationsDashboard;
import com.elogistic.backend.workflow.internal.OperationsSiteRead;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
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

@RestController
@Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.environment", havingValue = "TEST")
public final class OperationsDashboardHttp {
    private final StaffRequestContext requests;
    private final OperationsSiteRead sites;
    private final OperationsDashboard dashboard;

    public OperationsDashboardHttp(@Qualifier("operationsRequests") StaffRequestContext requests,
                                   OperationsSiteRead sites, OperationsDashboard dashboard) {
        this.requests = requests;
        this.sites = sites;
        this.dashboard = dashboard;
    }

    public record Snapshot(UUID siteId, Map<String,Long> metrics) {}

    @GetMapping("/api/v1/ops/sites/{siteId}/dashboard")
    public ResponseEntity<Snapshot> read(@PathVariable String siteId, HttpServletRequest request) {
        StationSortingHttp.closed(request, Set.of());
        var id = StationSortingHttp.uuid(siteId);
        try {
            var metrics = sites.execute(requests.current(), id, dashboard::metrics);
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(new Snapshot(id, metrics));
        } catch (IdentityCommandFailure expired) {
            throw problem(401, "SESSION_INVALID");
        } catch (SecurityException | CourierSites.ScopeChanged denied) {
            throw problem(403, "AUTHORITY_REQUIRED");
        } catch (RuntimeException unavailable) {
            throw problem(503, "DASHBOARD_UNAVAILABLE");
        }
    }
}
