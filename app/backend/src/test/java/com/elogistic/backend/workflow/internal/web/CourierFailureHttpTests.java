package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Receipt;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.workflow.internal.CourierFailureReporting;
import com.elogistic.backend.workflow.internal.CourierFailureReporting.Observation;
import com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.HttpProblem;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierFailureHttpTests {
    private final UUID assignment = randomUUID(), shipment = randomUUID(), parcel = randomUUID(), site = randomUUID();
    private final UUID key = randomUUID(), attempt = randomUUID(), account = randomUUID();
    private final Instant now = Instant.parse("2026-12-17T06:00:00Z");
    private final Observation observation = new Observation(key, new Binding(parcel, shipment),
            new Revision(assignment, 3), 1, Reason.REFUSED, ContactOutcome.RECIPIENT_REFUSED,
            SiteVerification.NOT_VERIFIED, true);
    private final Receipt result = new Receipt(randomUUID(), new Revision(attempt, 1), new Revision(randomUUID(), 2), now);
    private final CourierFailureReporting service = mock(CourierFailureReporting.class);
    private final CourierAdmission.Context context = new CourierAdmission.Context(randomUUID(), randomUUID(),
            new CourierAdmission.Subject(account, "Synthetic", 5));
    private boolean live, revoked, rollback;
    private int admissions, actions;
    private final CourierAdmission courier = new CourierAdmission() {
        public <T> T execute(String token, UUID id, Function<Context, T> work) {
            assertEquals(context.requestId(), id);
            assertEquals("native", token);
            admissions++;
            if (revoked) throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
            live = true;
            try {
                T pending = work.apply(context);
                if (rollback) throw new TransactionSystemException("private");
                return pending;
            } finally {
                live = false;
            }
        }
        public void requireCurrent(Context c) { assertTrue(live); assertSame(context, c); }
        public void requireCurrent(Context c, Object holder) { requireCurrent(c); }
        public void meaningfulAction(Context c) { requireCurrent(c); actions++; }
    };
    private final CourierFailureHttp http = new CourierFailureHttp(courier,
            () -> new StaffRequestContext.Request(context.requestId(), "native"), service);
    private final String body = """
            {"siteId":"%s","shipmentId":"%s","completionVersion":1,"reason":"REFUSED",
             "contactOutcome":"RECIPIENT_REFUSED","siteVerification":"NOT_VERIFIED","confirmed":true}
            """.formatted(site, shipment);

    private MockHttpServletRequest request(String json) {
        var request = new MockHttpServletRequest();
        request.setContentType("application/json");
        request.addHeader("Idempotency-Key", key.toString());
        request.addHeader("If-Match", "\"3\"");
        request.setContent(json.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    @Test void onlyTheAttemptAndServerTimeLeaveTheCommittedCommand() {
        when(service.confirm(any(), eq(site), eq(observation))).thenAnswer(call -> {
            assertEquals(account, call.<CourierAccess>getArgument(0).accountId());
            return result;
        });
        var response = http.report(assignment.toString(), parcel.toString(), request(body));
        assertFalse(live);
        assertEquals(1, actions);
        assertEquals("no-store", response.getHeaders().getCacheControl());
        var json = JsonMapper.builder().build().valueToTree(response.getBody());
        assertEquals(2, json.size());
        assertEquals(attempt.toString(), json.get("attemptId").asString());
        assertEquals(now.toString(), json.get("recordedAt").asString());
        assertEquals("FailureResult[redacted]", response.getBody().toString());
        verify(service, never()).recover(any(), any(), any());
    }

    @Test void recoveryAlwaysUsesTheSameObservationAndCannotFallBackToSubmission() {
        when(service.recover(any(), eq(site), eq(observation))).thenReturn(result)
                .thenThrow(new IllegalStateException("FAILED_DELIVERY_NOT_CURRENT"))
                .thenThrow(new IllegalArgumentException("IDEMPOTENCY_CONFLICT")).thenThrow(new ScopeChanged());
        assertEquals(attempt, http.receipt(assignment.toString(), parcel.toString(), request(body)).getBody().attemptId());
        for (int status : List.of(503, 409, 403)) {
            var error = assertThrows(HttpProblem.class,
                    () -> http.receipt(assignment.toString(), parcel.toString(), request(body)));
            assertEquals(status, error.status);
        }
        assertEquals(0, actions);
        assertEquals(4, admissions);
        verify(service, never()).confirm(any(), any(), any());
    }

    @Test void onlyTheOriginalPayloadCanRecoverAnObservationWithNote() {
        var withNote = new Observation(key, new Binding(parcel, shipment), new Revision(assignment, 3), 1,
                Reason.REFUSED, ContactOutcome.RECIPIENT_REFUSED, SiteVerification.NOT_VERIFIED, true, "Confirmed on site", null);
        when(service.recover(any(), eq(site), eq(withNote))).thenReturn(result);
        var payload=body.replace("}", ",\"note\":\"Confirmed on site\"}");
        assertEquals(attempt,http.receipt(assignment.toString(),parcel.toString(),request(payload)).getBody().attemptId());
        verify(service).recover(any(),eq(site),eq(withNote));
        assertFalse(withNote.toString().contains("Confirmed on site"));
    }

    @Test void rejectsClientHistoryMalformedNoteAndAmbiguousOrMissingEvidence() {
        for (String json : List.of(body + "{}", body.replace("true", "\"true\""), body.replace("true", "false"),
                body.replace(":1,", ":1.0,"), body.replace(":1,", ":2,"), body.replace("REFUSED", "refused"),
                body.replace("}", ",\"historyId\":1}"), body.replace("}", ",\"note\":false}"),
                body.replace("}", ",\"proposedAt\":\"invalid\"}"),
                body.replace("}", ",\"confirmed\":true}"), body.replace("\"reason\":\"REFUSED\",", ""))) {
            assertEquals(400, assertThrows(HttpProblem.class,
                    () -> http.report(assignment.toString(), parcel.toString(), request(json))).status);
        }
        verifyNoInteractions(service);
    }

    @Test void bothRoutesRejectDuplicateHeadersQueryAndMissingPreconditions() {
        for (String header : List.of("If-Match", "Idempotency-Key", "query", "missing")) {
            var r = request(body);
            if ("query".equals(header)) r.addParameter("siteId", site.toString());
            else if ("missing".equals(header)) r.removeHeader("If-Match");
            else r.addHeader(header, r.getHeader(header));
            int status = "missing".equals(header) ? 428 : 400;
            assertEquals(status, assertThrows(HttpProblem.class,
                    () -> http.report(assignment.toString(), parcel.toString(), r)).status);
            assertEquals(status, assertThrows(HttpProblem.class,
                    () -> http.receipt(assignment.toString(), parcel.toString(), r)).status);
        }
        verifyNoInteractions(service);
    }

    @Test void invalidSessionAndAmbientTransactionNeverReachEitherCommand() {
        revoked = true;
        assertEquals(401, assertThrows(HttpProblem.class,
                () -> http.report(assignment.toString(), parcel.toString(), request(body))).status);
        revoked = false;
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertEquals(503, assertThrows(HttpProblem.class,
                    () -> http.receipt(assignment.toString(), parcel.toString(), request(body))).status);
            assertEquals(503, assertThrows(HttpProblem.class,
                    () -> http.report(assignment.toString(), parcel.toString(), request(body))).status);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verifyNoInteractions(service);
    }

    @Test void commitFailureSuppressesBothProvisionalResults() {
        when(service.confirm(any(), eq(site), eq(observation))).thenReturn(result);
        when(service.recover(any(), eq(site), eq(observation))).thenReturn(result);
        rollback = true;
        assertEquals("SOURCE_UNAVAILABLE", assertThrows(HttpProblem.class,
                () -> http.report(assignment.toString(), parcel.toString(), request(body))).code);
        assertEquals("SOURCE_UNAVAILABLE", assertThrows(HttpProblem.class,
                () -> http.receipt(assignment.toString(), parcel.toString(), request(body))).code);
        assertEquals(2, admissions);
    }
}
