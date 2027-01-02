package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands.*;
import com.elogistic.backend.dispatch.internal.CourierPickupConfiguration;
import com.elogistic.backend.dispatch.internal.PickupAssignmentConfiguration;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupStationCommands;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.workflow.internal.CourierPickupWorkflowConfiguration;
import com.elogistic.backend.workflow.internal.PickupAssignmentWorkflow;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PickupAssignmentHttpTests {
    private final Selection target = new Selection(new Ref(randomUUID(), 3), new Ref(randomUUID(), 4), randomUUID(), randomUUID());
    private final String site = target.station().id().toString(), request = target.request().id().toString();
    private final String key = target.operationKey().toString(), courier = target.courierId().toString();
    private final Receipt saved = new Receipt(target, new Ref(randomUUID(), 1), 2, Instant.parse("2026-12-16T01:00:00Z"));
    private final Object resource = new Object();
    private boolean denied, rollback, active;
    private int writes, reads, actions, checked;
    private RuntimeException failure;
    private Receipt result = saved;
    private Selection expected = target;
    private final OperationalStaffAdmission.Context context = new OperationalStaffAdmission.Context(randomUUID(), randomUUID(),
            new OperationalStaffAdmission.Subject(randomUUID(), "Synthetic", 4));
    private final OperationalStaffAdmission admission = new OperationalStaffAdmission() {
        public <T> T execute(String token, UUID id, Function<Context,T> work) {
            assertEquals("scoped", token);
            assertEquals(context.requestId(), id);
            if (denied) throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
            active = true;
            try {
                var value = work.apply(context);
                if (rollback) throw new org.springframework.transaction.UnexpectedRollbackException("test");
                return value;
            } finally { active = false; }
        }
        public void requireCurrent(Context actual) { assertTrue(active); assertSame(context, actual); }
        public void requireCurrent(Context actual, Object tx) { requireCurrent(actual); assertSame(resource, tx); }
        public void requirePickupCourier(Context actual, Object tx, UUID id) {
            requireCurrent(actual, tx);
            assertEquals(target.courierId(), id);
            checked++;
        }
        public void meaningfulAction(Context actual) { requireCurrent(actual); actions++; }
    };
    private final StaffRequestContext requests = () -> new StaffRequestContext.Request(context.requestId(), "scoped");
    private final PickupAssignmentHttp handler = new PickupAssignmentHttp(new PickupAssignmentWorkflow(admission,
            new PickupAssignmentCommands() {
                public Receipt assign(PickupDispatcher dispatcher, Selection input) {
                    writes++;
                    dispatcher.requirePickupCourier(resource, input.courierId());
                    return resolve(dispatcher, input);
                }
                public Receipt lookup(PickupDispatcher dispatcher, Selection input) {
                    reads++;
                    return resolve(dispatcher, input);
                }
                private Receipt resolve(PickupDispatcher dispatcher, Selection input) {
                    dispatcher.requireCurrent(resource);
                    assertEquals(context.actor().accountId(), dispatcher.accountId());
                    assertEquals(context.actor().securityVersion(), dispatcher.securityVersion());
                    assertEquals(context.sessionId(), dispatcher.sessionId());
                    assertEquals(context.requestId(), dispatcher.requestId());
                    assertEquals(expected, input);
                    if (failure != null) throw failure;
                    return result;
                }
            }), requests);

    private MockHttpServletRequest post() {
        var http = new MockHttpServletRequest();
        http.addHeader("If-Match", "\"4\"");
        http.addHeader("Idempotency-Key", key);
        http.setContent(("{\"stationVersion\":3,\"courierId\":\"" + courier + "\"}").getBytes(StandardCharsets.UTF_8));
        return http;
    }
    private MockHttpServletRequest get() {
        var http = new MockHttpServletRequest();
        http.addHeader("If-Match", "\"4\"");
        http.addParameter("stationVersion", "3");
        http.addParameter("courierId", courier);
        return http;
    }
    private void status(int expected, Runnable work) {
        assertEquals(expected, assertThrows(CustomerProfileHttp.HttpProblem.class, work::run).status);
    }

    @Test void assignAndRecoverUseIdenticalSelectionAndOnlySubmitRecordsAction() {
        var response = handler.assign(site, request, post());
        assertFalse(active);
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertEquals("\"4\"", response.getHeaders().getETag());
        assertEquals(saved.assignment().id(), response.getBody().assignmentId());
        assertEquals(2, response.getBody().parcelCount());
        assertEquals(Set.of("operationKey", "requestId", "requestVersion", "stationId", "stationVersion",
                "courierId", "assignmentId", "assignmentVersion", "parcelCount", "assignedAt"),
                JsonMapper.builder().build().valueToTree(response.getBody()).propertyNames());
        assertEquals(response, handler.lookup(site, request, key, get()));
        assertEquals(1, writes);
        assertEquals(1, reads);
        assertEquals(1, actions);
        assertEquals(1, checked);
    }

    private MockHttpServletRequest change(String reason) {
        var http = post();
        http.setContent(JsonMapper.builder().build().writeValueAsBytes(java.util.Map.of(
                "stationVersion", 3, "courierId", courier, "previousAssignmentId", saved.assignment().id(),
                "previousAssignmentVersion", 1, "reason", reason)));
        return http;
    }

    @Test void reassignmentLookupChecksTheSameBodyWithoutWritingOrReturningTheReason() {
        var http = new PickupReassignmentHttp(handler);
        String reason = "Schedule changed";
        expected = new Selection(target.station(), target.request(), target.courierId(), target.operationKey(),
                new Replacement(saved.assignment(), reason));
        result = new Receipt(expected, new Ref(randomUUID(), 2), 2, saved.assignedAt());
        var response = http.reassign(site, request, change(reason));
        assertEquals(2, response.getBody().assignmentVersion());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertEquals(response, http.lookup(site, request, change(reason)));
        assertFalse(JsonMapper.builder().build().writeValueAsString(response.getBody()).contains(reason));
        failure = new Rejected(Code.RESOURCE_NOT_FOUND);
        status(404, () -> http.lookup(site, request, change(reason)));
        assertEquals(1, writes);
        assertEquals(1, actions);
        assertEquals(2, reads);
    }

    @Test void revocationRequiresItsOriginalProofAndKeepsTheReasonPrivate() {
        var http = new PickupReassignmentHttp(handler);
        status(400, () -> http.revoke(site, request, post()));
        status(400, () -> http.recoverRevocation(site, request, change(" ")));
        String reason = "Shift ended";
        expected = new Selection(target.station(), target.request(), target.courierId(), target.operationKey(),
                new Replacement(saved.assignment(), reason, true));
        result = new Receipt(expected, new Ref(saved.assignment().id(), 2), 2, saved.assignedAt());
        var response = http.revoke(site, request, change(reason));
        assertEquals(2, response.getBody().assignmentVersion());
        assertEquals(saved.assignment().id(), response.getBody().assignmentId());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertEquals(response, http.recoverRevocation(site, request, change(reason)));
        var json = JsonMapper.builder().build().valueToTree(response.getBody());
        assertTrue(json.has("revokedAt"));
        assertFalse(json.has("assignedAt"));
        assertFalse(json.toString().contains(reason));
        assertEquals(1, writes);
        assertEquals(1, reads);
        assertEquals(1, actions);
    }

    @Test void rejectsMissingAmbiguousOrUnadmittedReassignmentsBeforeDispatch() {
        var http = new PickupReassignmentHttp(handler);
        status(400, () -> http.reassign(site, request, post()));
        status(400, () -> handler.assign(site, request, change("Shift")));
        for (var reason : new String[]{"", " ", "Shift\nchange", "x".repeat(251)})
            status(400, () -> http.reassign(site, request, change(reason)));
        var ambiguous = change("Shift");
        ambiguous.addParameter("reason", "other");
        status(400, () -> http.lookup(site, request, ambiguous));
        var missing = change("Shift");
        missing.removeHeader("If-Match");
        status(428, () -> http.reassign(site, request, missing));
        denied = true;
        status(401, () -> http.lookup("bad", request, post()));
        assertEquals(0, writes + reads + actions);
    }

    @Test void admissionPrecedesInputAndLateRollbackSuppressesReceipt() {
        denied = true;
        status(401, () -> handler.assign("bad", request, new MockHttpServletRequest()));
        assertEquals(0, writes);
        denied = false;
        rollback = true;
        status(503, () -> handler.assign(site, request, post()));
        status(503, () -> handler.lookup(site, request, key, get()));
    }

    @Test void rejectsExtraFieldsAndMalformedVersionsBeforeDispatch() {
        for (var version : new String[]{"3.0", "0", "9007199254740992", "\"3\"", "3,\"stationVersion\":3",
                "3,\"actorId\":null", "3,\"locality\":\"district\""}) {
            var http = post();
            http.setContent(("{\"stationVersion\":" + version + ",\"courierId\":\"" + courier + "\"}").getBytes(StandardCharsets.UTF_8));
            status(400, () -> handler.assign(site, request, http));
        }
        var missing = post();
        missing.removeHeader("If-Match");
        status(428, () -> handler.assign(site, request, missing));
        var repeated = post();
        repeated.addHeader("Idempotency-Key", key);
        status(400, () -> handler.assign(site, request, repeated));
        assertEquals(0, writes);
    }

    @Test void lookupCannotSupplyBodyExtraFlagsOrAmbiguousIdentifiers() {
        for (var field : new String[]{"stationVersion", "courierId", "actorId", "force", "addressLine"}) {
            var http = get();
            http.addParameter(field, "3");
            status(400, () -> handler.lookup(site, request, key, http));
        }
        var body = get();
        body.setContent(new byte[]{1});
        status(400, () -> handler.lookup(site, request, key, body));
        var extra = get();
        extra.addHeader("Idempotency-Key", key);
        status(400, () -> handler.lookup(site, request, key, extra));
        assertEquals(0, reads);
    }

    @Test void conflictScopeAndUnverifiedSourceRemainDistinct() {
        failure = new CourierSites.ScopeChanged();
        status(403, () -> handler.assign(site, request, post()));
        failure = new Rejected(Code.IDEMPOTENCY_CONFLICT);
        status(409, () -> handler.assign(site, request, post()));
        failure = new Rejected(Code.PRECONDITION_STALE);
        status(412, () -> handler.assign(site, request, post()));
        failure = new Rejected(Code.RESOURCE_NOT_FOUND);
        status(404, () -> handler.lookup(site, request, key, get()));
        failure = null;
        result = null;
        status(503, () -> handler.lookup(site, request, key, get()));
        result = new Receipt(new Selection(target.station(), target.request(), randomUUID(), target.operationKey()),
                saved.assignment(), 2, saved.assignedAt());
        status(503, () -> handler.assign(site, request, post()));
        assertEquals(0, actions);
    }

    @Test void bothPickupAudiencesCanStartWithoutSharingEligibilityOrPublishingStationCommands() {
        for (boolean dispatch : new boolean[]{false,true}) for (boolean change : new boolean[]{false,true}) {
            var source = mock(DataSource.class);
            var env = new MockEnvironment().withProperty("shipping.pilot.environment","TEST")
                    .withProperty("identity.admin-dashboard.environment","TEST")
                    .withProperty("identity.operations.environment","TEST").withProperty("identity.operations.enabled","true")
                    .withProperty("identity.courier-native.environment","TEST").withProperty("identity.courier-native.enabled","true")
                    .withProperty("shipping.pilot.pickup-enabled","true").withProperty("customer.rollout","SANDBOX")
                    .withProperty("shipping.pilot.pickup-policy-version","v1")
                    .withProperty("shipping.pilot.courier-pickup-command-enabled","true");
            if (dispatch) env.setProperty("shipping.pilot.pickup-assignment-enabled","true");
            if (change) env.setProperty("shipping.pilot.pickup-reassignment-enabled","true");
            env.setActiveProfiles("customer","identity","postgres");
            try (var ctx = new AnnotationConfigApplicationContext()) {
                ctx.setEnvironment(env);
                ctx.registerBean(DataSource.class, () -> source);
                ctx.registerBean(OperationalStaffAdmission.class, () -> admission);
                ctx.registerBean("operationsRequests", StaffRequestContext.class, () -> requests);
                ctx.registerBean(PickupRequestReads.class, () -> mock(PickupRequestReads.class));
                ctx.registerBean(CarrierNetworkReads.class, () -> mock(CarrierNetworkReads.class));
                ctx.registerBean(OperationsCoverageReads.class, () -> mock(OperationsCoverageReads.class));
                ctx.register(PickupAssignmentConfiguration.class, PickupAssignmentWorkflow.class, PickupAssignmentHttp.class,
                        PickupReassignmentHttp.class, CourierPickupConfiguration.class, CourierPickupWorkflowConfiguration.class);
                ctx.refresh();
                assertEquals(dispatch ? 1 : 0, ctx.getBeansOfType(PickupAssignmentCommands.class).size());
                assertEquals(dispatch ? 1 : 0, ctx.getBeansOfType(PickupAssignmentHttp.class).size());
                assertEquals(dispatch && change ? 1 : 0, ctx.getBeansOfType(PickupReassignmentHttp.class).size());
                assertEquals(1, ctx.getBeansOfType(CourierPickupCommands.class).size());
                assertTrue(ctx.getBeansOfType(JdbcPickupStationCommands.class).isEmpty());
                if (dispatch) {
                    assertNotSame(ctx.getBean("dispatcherPickupEligibility"), ctx.getBean("courierPickupEligibility"));
                    assertTrue(ctx.getBean("dispatcherPickupEligibility", PickupEligibility.class).currentRoster().isEmpty());
                }
            }
            verifyNoInteractions(source);
        }
    }
}
