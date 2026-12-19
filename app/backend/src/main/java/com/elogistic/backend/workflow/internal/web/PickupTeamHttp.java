package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.PickupTeamReads;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.*;

@RestController
@Profile("customer & identity")
@ConditionalOnProperty(name = "shipping.pilot.pickup-team-read-enabled", havingValue = "true")
public final class PickupTeamHttp {
    private final CourierAdmission courier;
    private final StaffRequestContext requests;
    private final PickupTeamReads teams;

    public PickupTeamHttp(CourierAdmission courier, @Qualifier("courierRequests") StaffRequestContext requests,
                          PickupTeamReads teams) {
        this.courier = courier;
        this.requests = requests;
        this.teams = teams;
    }

    public record Task(UUID assignmentId, CourierPickupHttp.Window slot, int parcelCount) {
        @Override public String toString() { return "TeamTask[redacted]"; }
    }
    public record Member(String displayName, int openCount, int overdueCount, List<Task> tasks) {
        @Override public String toString() { return "TeamMember[redacted]"; }
    }
    public record Team(String teamCode, int openCount, int overdueCount, List<Member> members) {
        @Override public String toString() { return "PickupTeam[redacted]"; }
    }

    @GetMapping("/api/v1/courier/pickup-team")
    public ResponseEntity<Team> team(HttpServletRequest http) {
        try {
            var request = requests.current();
            var result = courier.execute(request.encodedAccess(), request.requestId(), context -> {
                closed(http, Set.of("stationId"), "PICKUP_TEAM_UNAVAILABLE");
                if (http.getHeader("Idempotency-Key") != null || http.getHeader("If-Match") != null)
                    throw problem(400, "VALIDATION_FAILED");
                var station = uuid(java.util.Objects.toString(http.getParameter("stationId"), ""));
                var work = teams.current(courierAccess(courier, context), station);
                if (work == null) throw problem(503, "PICKUP_TEAM_UNAVAILABLE");
                var members = work.members().stream().map(member -> {
                    var tasks = member.tasks().stream().map(task -> new Task(task.assignmentId(),
                            new CourierPickupHttp.Window(task.start().toString(), task.end().toString(), task.zone()),
                            task.parcelCount())).toList();
                    int overdue = (int)member.tasks().stream().filter(t -> !work.asOf().isBefore(t.end())).count();
                    return new Member(member.displayName(), tasks.size(), overdue, tasks);
                }).toList();
                courier.requireCurrent(context);
                return new Team(work.teamCode(), members.stream().mapToInt(Member::openCount).sum(),
                        members.stream().mapToInt(Member::overdueCount).sum(), members);
            });
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(result);
        } catch (IdentityCommandFailure denied) {
            throw problem(401, "SESSION_INVALID");
        } catch (CourierSites.ScopeChanged denied) {
            throw problem(403, "AUTHORITY_REQUIRED");
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException
                 | IllegalStateException unavailable) {
            throw problem(503, "PICKUP_TEAM_UNAVAILABLE");
        }
    }
}
