package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierHandbacks;
import com.elogistic.backend.dispatch.api.CourierHandbacks.*;
import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.courierAccess;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.uuid;
import static com.elogistic.backend.workflow.internal.web.StationDeliveryReleaseHttp.body;
import static com.elogistic.backend.workflow.internal.web.StationDeliveryReleaseHttp.expected;
import static com.elogistic.backend.workflow.internal.web.StationDeliveryReleaseHttp.key;

/** BC-077 native TEST. No request creation or Station acceptance on this surface. */
@RestController
@Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.courier-handback-enabled", havingValue = "true")
@RequestMapping("/api/v1/courier/sites/{stationId}/handbacks")
public final class CourierHandbackHttp {
    private final CourierAdmission courier;
    private final StaffRequestContext requests;
    private final CourierHandbacks source;
    private final Environment environment;

    public CourierHandbackHttp(CourierAdmission courier, @Qualifier("courierRequests") StaffRequestContext requests,
                               CourierHandbacks source, Environment environment) {
        this.environment = environment;
        requireEnabled();
        this.courier = courier;
        this.requests = requests;
        this.source = source;
    }

    private void requireEnabled() {
        var profiles = Set.of(environment.getActiveProfiles());
        if (!profiles.containsAll(Set.of("customer", "identity", "postgres"))
                || profiles.stream().anyMatch(name -> Set.of("prod", "production", "demo", "migration")
                        .contains(name.toLowerCase(Locale.ROOT)))
                || !"TEST".equals(environment.getProperty("shipping.pilot.environment"))
                || !"TEST".equals(environment.getProperty("identity.courier-native.environment"))
                || !"SANDBOX".equals(environment.getProperty("customer.rollout"))
                || !"true".equals(environment.getProperty("identity.courier-native.enabled"))
                || !"true".equals(environment.getProperty("shipping.pilot.courier-handback-enabled")))
            throw new IllegalStateException("TEST_HANDBACK_ONLY");
    }

    @PostMapping(value = "/pending", consumes = "application/json")
    public ResponseEntity<Page> pending(@PathVariable String stationId, HttpServletRequest http) {
        return admitted(stationId, false, (actor, site) -> {
            if (http.getHeader("Idempotency-Key") != null || http.getHeader("If-Match") != null) throw invalid();
            var value = body(http, Set.of("after"), "SOURCE_UNAVAILABLE").get("after");
            UUID after = value.isNull() ? null : StationDeliveryReleaseHttp.uuid(value);
            var page = source.pending(actor, site, after);
            if (page == null) throw unavailable();
            var prior = after;
            var parcelIds = new HashSet<UUID>();
            for (var row : page.items()) {
                if (!site.equals(row.stationId()) || (prior != null &&
                        row.requestId().toString().compareTo(prior.toString()) <= 0)) throw unavailable();
                for (var parcel : row.parcels()) {
                    if (!parcelIds.add(parcel.parcelId())) throw unavailable();
                }
                prior = row.requestId();
            }
            return page;
        });
    }

    public record Result(UUID confirmationId, String confirmedAt) {
        @Override public String toString() { return "CourierAcknowledgement[redacted]"; }
    }

    @PostMapping(value = "/{requestId}/confirmation", consumes = "application/json")
    public ResponseEntity<Result> confirm(@PathVariable String stationId, @PathVariable String requestId,
                                          HttpServletRequest http) {
        return handle(stationId, requestId, http, false);
    }

    @PostMapping(value = "/{requestId}/confirmation/receipt", consumes = "application/json")
    public ResponseEntity<Result> receipt(@PathVariable String stationId, @PathVariable String requestId,
                                          HttpServletRequest http) {
        return handle(stationId, requestId, http, true);
    }

    private ResponseEntity<Result> handle(String station, String request, HttpServletRequest http, boolean recovery) {
        return admitted(station, !recovery, (actor, site) -> {
            var operation = key(http);
            var version = expected(http);
            var value = body(http, Set.of("stationVersion", "parcels", "confirmed"), "SOURCE_UNAVAILABLE");
            if (!value.get("confirmed").isBoolean() || !value.get("confirmed").asBoolean()
                    || !value.get("parcels").isArray()) throw invalid();
            var parcels = new ArrayList<Parcel>();
            for (var line : value.get("parcels")) {
                if (!line.isObject() || !line.propertyNames().equals(Set.of("parcelId", "assignmentId", "assignmentVersion")))
                    throw invalid();
                parcels.add(new Parcel(StationDeliveryReleaseHttp.uuid(line.get("parcelId")),
                        StationDeliveryReleaseHttp.uuid(line.get("assignmentId")), number(line.get("assignmentVersion"))));
            }
            var input = new Selection(site, number(value.get("stationVersion")), uuid(request), version, parcels);
            var result = recovery ? source.recover(actor, input, operation) : source.confirm(actor, input, operation);
            if (result == null || !input.equals(result.original()) || operation.equals(result.confirmationId()))
                throw unavailable();
            return new Result(result.confirmationId(), result.confirmedAt().toString());
        });
    }

    private <T> ResponseEntity<T> admitted(String station, boolean command,
            BiFunction<DeliveryAssignments.CourierAccess, UUID, T> callback) {
        try {
            if (TransactionSynchronizationManager.isActualTransactionActive()
                    || TransactionSynchronizationManager.isSynchronizationActive()) throw unavailable();
            requireEnabled();
            var request = requests.current();
            var result = courier.execute(request.encodedAccess(), request.requestId(), context -> {
                requireEnabled();
                if (!TransactionSynchronizationManager.isActualTransactionActive()
                        || !TransactionSynchronizationManager.isSynchronizationActive()
                        || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw unavailable();
                var value = callback.apply(courierAccess(courier, context), uuid(station));
                courier.requireCurrent(context);
                requireEnabled();
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) { requireEnabled(); }
                });
                if (command) courier.meaningfulAction(context);
                return value;
            });
            if (result == null) throw unavailable();
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(result);
        } catch (IdentityCommandFailure denied) {
            throw problem(401, "SESSION_INVALID");
        } catch (CourierSites.ScopeChanged denied) {
            throw problem(403, "AUTHORITY_REQUIRED");
        } catch (DeliveryAssignments.Failure failure) {
            throw problem(switch (failure.code()) {
                case VALIDATION_FAILED -> 400;
                case AUTHORITY_REQUIRED -> 403;
                case RESOURCE_NOT_FOUND -> 404;
                case PRECONDITION_STALE -> 412;
                case STATE_CONFLICT, IDEMPOTENCY_CONFLICT -> 409;
                case ASSIGNMENT_UNAVAILABLE -> 503;
            }, failure.code().name());
        } catch (IllegalArgumentException error) {
            if ("IDEMPOTENCY_CONFLICT".equals(error.getMessage())) throw problem(409, "IDEMPOTENCY_CONFLICT");
            throw invalid();
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException
                 | IllegalStateException error) {
            throw unavailable();
        }
    }

    private static long number(JsonNode value) {
        if (!value.isIntegralNumber() || !value.toString().matches("[1-9][0-9]{0,15}")) throw invalid();
        return Long.parseLong(value.toString());
    }

    private static RuntimeException invalid() { return problem(400, "VALIDATION_FAILED"); }
    private static RuntimeException unavailable() { return problem(503, "SOURCE_UNAVAILABLE"); }
}
