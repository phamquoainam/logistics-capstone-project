package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import java.nio.charset.StandardCharsets;
import com.elogistic.backend.workflow.internal.CourierCodReceiptLookup;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import org.springframework.mock.env.MockEnvironment;
import static org.mockito.Mockito.*;
import com.elogistic.backend.workflow.internal.CourierCodPending;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CourierCodSubmissionTests {
    private final UUID key = randomUUID(), shipment = randomUUID(), courier = randomUUID(), movement = randomUUID();
    private final Reference assignment = new Reference(randomUUID(), 3), attempt = new Reference(randomUUID(), 1);
    private final UUID a = randomUUID(), b = randomUUID(), one = randomUUID(), two = randomUUID();
    private final Terms terms = new Terms(new Reference(randomUUID(), 1), shipment, new Money(350000, "VND"),
            "BUSINESS_COD_CASH_V1", List.of(a, b));
    private final Pending pending = new Pending(terms, new Delivery(shipment, assignment, randomUUID(), courier,
            List.of(new ReleasedParcel(a, movement, 2), new ReleasedParcel(b, movement, 5))), Method.SIMULATED_CASH);
    private final Evidence evidence = new Evidence(attempt, List.of(new ParcelPod(a, one, attempt, assignment, courier),
            new ParcelPod(b, two, attempt, assignment, courier)));
    private final String json = """
            {"assignmentVersion":3,"obligationId":"%s","attemptId":"%s","attemptVersion":1,
             "receivedVnd":350000,"delivered":true,"cashConfirmed":true,
             "pods":[{"parcelId":"%s","podId":"%s"},{"parcelId":"%s","podId":"%s"}]}
            """.formatted(terms.obligation().id(), attempt.id(), b, two, a, one);

    private MockHttpServletRequest request(String body) {
        var http = new MockHttpServletRequest();
        http.addHeader("Idempotency-Key", key.toString());
        http.addHeader("If-Match", "\"1\"");
        http.setContent(body.getBytes(StandardCharsets.UTF_8));
        return http;
    }

    private CourierCodSubmission parse(MockHttpServletRequest request) {
        return CourierCodSubmission.parse(assignment.id().toString(), shipment.toString(), request);
    }

    private void reject(int status, MockHttpServletRequest request) {
        var error = assertThrows(CustomerProfileHttp.HttpProblem.class, () -> parse(request).bind(pending.terms(), pending.delivery(), evidence));
        assertEquals(status, error.status);
    }

    @Test void bindsServerLoadAndAcceptedPodsWithIndependentAttestations() {
        var input = parse(request(json));
        assertEquals("CourierCodSubmission[redacted]", input.toString());
        var command = input.bind(pending.terms(), pending.delivery(), evidence);
        assertEquals(key, command.key());
        assertSame(terms, command.terms());
        assertSame(pending.delivery(), command.delivery());
        assertSame(evidence, command.evidence());
        assertTrue(command.cash().confirmed());
        assertEquals(terms.expected(), command.cash().received());
        for (String field : List.of("delivered", "cashConfirmed")) {
            reject(400, request(json.replace(field + "\":true", field + "\":false")));
            reject(400, request(json.replace(field + "\":true", field + "\":\"true\"")));
        }
    }

    @Test void refusesDuplicateFieldsExtraAuthorityAndAmbiguousHeaders() {
        for (String prefix : List.of("\"receivedVnd\":350000,", "\"courierId\":null,", "\"siteId\":null,",
                "\"method\":\"SIMULATED_CASH\",", "\"expected\":350000,"))
            reject(400, request("{" + prefix + json.substring(1)));
        reject(400, request(json.replace("\"podId\"", "\"clean\":true,\"podId\"")));
        reject(400, request(json + "{}"));
        var query = request(json);
        query.addParameter("siteId", randomUUID().toString());
        reject(400, query);
        var duplicate = request(json);
        duplicate.addHeader("Idempotency-Key", key.toString());
        reject(400, duplicate);
        var missing = request(json);
        missing.removeHeader("If-Match");
        reject(428, missing);
    }

    @Test void rejectsChangedVersionForeignOrRepeatedParcelAndPod() {
        var stale = request(json);
        stale.removeHeader("If-Match");
        stale.addHeader("If-Match", "\"2\"");
        reject(412, stale);
        for (UUID id : List.of(a, one, attempt.id(), terms.obligation().id()))
            reject(412, request(json.replace(id.toString(), randomUUID().toString())));
        reject(400, request(json.replace(a.toString(), b.toString())));
        reject(400, request(json.replace(one.toString(), two.toString())));
        reject(412, request(json.substring(0, json.indexOf("},")) + "}]}"));
        reject(412, request(json.replace("Version\":3", "Version\":4")));
    }

    @Test void lostResponseMatchesOriginalReceiptAndNeverRebindsAChangedRequest() {
        var input = parse(request(json));
        var original = input.bind(terms, pending.delivery(), evidence);
        var receipt = new Recorded(randomUUID(), original, java.time.Instant.now());
        assertSame(receipt, input.requireReplay(receipt));
        for (String changed : List.of(json.replace("350000", "350001"),
                json.replace(one.toString(), randomUUID().toString()),
                json.replace(attempt.id().toString(), randomUUID().toString()),
                json.replace(terms.obligation().id().toString(), randomUUID().toString()),
                json.replace("Version\":3", "Version\":4"))) {
            var error = assertThrows(CustomerProfileHttp.HttpProblem.class,
                    () -> parse(request(changed)).requireReplay(receipt));
            assertEquals(409, error.status);
            assertEquals("IDEMPOTENCY_CONFLICT", error.code);
        }
        var other = new Recorded(randomUUID(), new Confirmation(randomUUID(), terms, pending.delivery(),
                original.cash(), evidence), java.time.Instant.now());
        for (var missing : List.of(other, pending, Unavailable.SOURCE_UNAVAILABLE)) {
            var error = assertThrows(CustomerProfileHttp.HttpProblem.class, () -> input.requireReplay(missing));
            assertEquals(503, error.status);
        }
    }

    @Test void noStoreAmountOnlyOffersAttemptAfterAllPodsAndNeverDisclosesTheInternalLoad() {
        var jsonMapper = JsonMapper.builder().build();
        var before = CourierCodResponse.detail(new CourierCodPending.Detail(pending, Optional.empty()));
        assertEquals("no-store", before.getHeaders().getCacheControl());
        assertEquals("\"" + terms.obligation().version() + "\"", before.getHeaders().getETag());
        assertEquals(350000L, before.getBody().expectedVnd());
        assertNull(before.getBody().attemptId());
        assertNull(before.getBody().attemptVersion());
        var ready = CourierCodResponse.detail(new CourierCodPending.Detail(pending, Optional.of(attempt)));
        var body = jsonMapper.readTree(jsonMapper.writeValueAsString(ready.getBody()));
        assertEquals(Set.of("assignmentId", "assignmentVersion", "shipmentId", "parcelIds", "obligationId",
                "obligationVersion", "expectedVnd", "currency", "method", "policyVersion", "attemptId",
                "attemptVersion"), body.propertyNames());
        assertEquals(attempt.id().toString(), body.get("attemptId").asString());
        assertEquals(terms.bookedParcelIds(), ready.getBody().parcelIds());
        assertEquals("CodAmount[redacted]", ready.getBody().toString());
        for (var failure : Unavailable.values()) {
            var problem = assertThrows(CustomerProfileHttp.HttpProblem.class, () ->
                    CourierCodResponse.detail(new CourierCodPending.Detail(failure, Optional.empty())));
            assertEquals(failure == Unavailable.INCOMPLETE ? 409 : 503, problem.status);
        }
    }

    @Test void receiptUsesOnlyVerifiedServerFieldsAndCannotExposeKeyOrPrivateEvidence() {
        var input = parse(request(json));
        var instant = java.time.Instant.parse("2026-12-16T10:30:21.123456Z");
        var saved = new Recorded(randomUUID(), input.bind(terms, pending.delivery(), evidence), instant);
        var response = CourierCodResponse.receipt(input, saved);
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertEquals("CodReceipt[redacted]", response.getBody().toString());
        var mapper = JsonMapper.builder().build();
        var body = mapper.readTree(mapper.writeValueAsString(response.getBody()));
        assertEquals(Set.of("assignmentId", "assignmentVersion", "shipmentId", "obligationId", "obligationVersion",
                "collectionId", "collectedAt", "attemptId", "attemptVersion", "receivedVnd", "method", "currency"),
                body.propertyNames());
        assertEquals(saved.collectionId().toString(), body.get("collectionId").asString());
        assertEquals(instant.toString(), body.get("collectedAt").asString());
        assertEquals(350000L, body.get("receivedVnd").asLong());
        for (var hidden : List.of(courier, key, movement, pending.delivery().siteId(), one, two, a, b))
            assertFalse(body.toString().contains(hidden.toString()));
        var mismatch = parse(request(json.replace(one.toString(), randomUUID().toString())));
        assertEquals(409, assertThrows(CustomerProfileHttp.HttpProblem.class,
                () -> CourierCodResponse.receipt(mismatch, saved)).status);
        assertEquals(503, assertThrows(CustomerProfileHttp.HttpProblem.class,
                () -> CourierCodResponse.receipt(input, Unavailable.SOURCE_UNAVAILABLE)).status);
    }

    @Test void rejectsUnderpaymentOverpaymentAndInexactVnd() {
        for (String amount : List.of("1", "349999", "350001", "10000001"))
            reject(409, request(json.replace("350000", amount)));
        for (String amount : List.of("0", "-1", "350000.0", "35e4", "\"350000\"", "null", "9007199254740992"))
            reject(400, request(json.replace("350000", amount)));
    }

    @Test void nativeLookupRequiresExactOriginalSubmissionAndSuccessfulAdmissionCommit() {
        var context = new CourierAdmission.Context(randomUUID(), randomUUID(),
                new CourierAdmission.Subject(courier, "Courier", 2));
        boolean[] failCommit = {false};
        var admission = new CourierAdmission() {
            public <T> T execute(String credential, UUID request, java.util.function.Function<Context,T> work) {
                assertEquals(context.requestId(), request);
                T accepted = work.apply(context);
                if (failCommit[0]) throw new SecurityException("sensitive");
                return accepted;
            }
            public void requireCurrent(Context issued) { assertSame(context, issued); }
            public void meaningfulAction(Context issued) { fail("read only"); }
        };
        var lookup = mock(CourierCodReceiptLookup.class);
        var controller = new CourierCodReceiptHttp(admission, () -> new StaffRequestContext.Request(
                context.requestId(), "synthetic"), lookup,
                new MockEnvironment().withProperty("shipping.pilot.environment", "TEST"));
        var original = new Recorded(randomUUID(), parse(request(json)).bind(terms, pending.delivery(), evidence),
                java.time.Instant.now());
        when(lookup.find(any(), eq(assignment.id()), eq(shipment), eq(key))).thenAnswer(call -> {
            var access = call.<com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands.Access>getArgument(0);
            assertEquals(courier, access.accountId());
            assertEquals("TEST", access.environment());
            return original;
        });
        String path = assignment.id().toString(), id = shipment.toString();
        var ok = controller.lookup(path, id, request(json));
        assertEquals("no-store", ok.getHeaders().getCacheControl());
        assertEquals(original.collectionId(), ok.getBody().collectionId());
        var conflict = assertThrows(CustomerProfileHttp.HttpProblem.class,
                () -> controller.lookup(path, id, request(json.replace("350000", "350001"))));
        assertEquals(409, controller.denied(conflict).getStatusCode().value());
        var query = request(json);
        query.setQueryString("station=foreign");
        assertThrows(CustomerProfileHttp.HttpProblem.class, () -> controller.lookup(path, id, query));
        failCommit[0] = true;
        var late = assertThrows(SecurityException.class, () -> controller.lookup(path, id, request(json)));
        assertEquals(java.util.Map.of("code","AUTHORITY_REQUIRED"), controller.denied(late).getBody());
        assertEquals(503, controller.denied(new IllegalStateException("private")).getStatusCode().value());
        verify(lookup, times(3)).find(any(), eq(assignment.id()), eq(shipment), eq(key));
        verifyNoMoreInteractions(lookup);
    }

    @Test void nativeAmountAndCollectionRejectExtraFieldsAndNeverReturnBeforeCommit() {
        var context = new CourierAdmission.Context(randomUUID(), randomUUID(),
                new CourierAdmission.Subject(courier, "Courier", 2));
        int[] actions = {0};
        boolean[] revoked = {false};
        var admission = new CourierAdmission() {
            public <T> T execute(String credential, UUID id, java.util.function.Function<Context,T> operation) {
                assertEquals(context.requestId(), id);
                T result = operation.apply(context);
                if (revoked[0]) throw new SecurityException("private");
                return result;
            }
            public void requireCurrent(Context current) { assertSame(context, current); }
            public void meaningfulAction(Context current) { requireCurrent(current); actions[0]++; }
        };
        var ops = mock(com.elogistic.backend.workflow.internal.CourierCodOperations.class);
        var http = new CourierCodHttp(admission, () -> new StaffRequestContext.Request(
                context.requestId(), "synthetic"), ops, new MockEnvironment().withProperty("shipping.pilot.environment", "TEST"));
        var ref = new com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference(assignment.id(), 3);
        var recorded = new Recorded(randomUUID(), parse(request(json)).bind(terms, pending.delivery(), evidence),
                java.time.Instant.now());
        when(ops.read(any(), eq(ref), eq(shipment))).thenReturn(new CourierCodPending.Detail(pending, Optional.of(attempt)));
        when(ops.confirm(any(), eq(ref), eq(shipment), any())).thenReturn(recorded);
        String path = assignment.id().toString(), id = shipment.toString();
        var get = new MockHttpServletRequest();
        get.setParameter("assignmentVersion", "3");
        var detail = http.detail(path, id, get);
        assertEquals("no-store", detail.getHeaders().getCacheControl());
        assertEquals(350000L, detail.getBody().expectedVnd());
        assertEquals(attempt.id(), detail.getBody().attemptId());
        assertEquals(0, actions[0]);
        get.addParameter("assignmentVersion", "3");
        assertThrows(CustomerProfileHttp.HttpProblem.class, () -> http.detail(path, id, get));
        get.setParameter("assignmentVersion", "3");
        get.addParameter("site", "other");
        assertThrows(CustomerProfileHttp.HttpProblem.class, () -> http.detail(path, id, get));
        get.removeParameter("site");
        get.setContent(new byte[]{1});
        assertThrows(CustomerProfileHttp.HttpProblem.class, () -> http.detail(path, id, get));
        var post = request(json);
        post.setQueryString("amount=1");
        assertThrows(CustomerProfileHttp.HttpProblem.class, () -> http.collect(path, id, post));
        assertEquals(recorded.collectionId(), http.collect(path, id, request(json)).getBody().collectionId());
        assertEquals(1, actions[0]);
        var mismatch = assertThrows(CustomerProfileHttp.HttpProblem.class,
                () -> http.collect(path, id, request(json.replace("350000", "350001"))));
        assertEquals(409, http.denied(mismatch).getStatusCode().value());
        assertEquals(1, actions[0]);
        revoked[0] = true;
        var late = assertThrows(SecurityException.class, () -> http.collect(path, id, request(json)));
        assertEquals(403, http.denied(late).getStatusCode().value());
        verify(ops).read(any(), eq(ref), eq(shipment));
        verify(ops, times(3)).confirm(any(), eq(ref), eq(shipment), any());
        verifyNoMoreInteractions(ops);
    }

    @Test void merchantCanProposeOnlyAnIntegralAmountAtQuotation() throws Exception {
        String fields = "\"originCode\":\"A\",\"destinationCode\":\"B\",\"ordinaryGoodsConfirmed\":true";
        java.util.function.Function<String,MockHttpServletRequest> body = extra -> {
            var r = request("{" + fields + extra + "}");
            r.setContentType("application/json");
            return r;
        };
        assertFalse(BusinessShippingHttp.quoteBody(body.apply("")).has("codAmountVnd"));
        assertEquals(10000000L, BusinessShippingHttp.quoteBody(body.apply(",\"codAmountVnd\":10000000"))
                .get("codAmountVnd").longValue());
        for (String bad : List.of("null","0","-1","1.5","true","\"1\"","99999999999999999999999",
                "1,\"codAmountVnd\":2","1,\"currency\":\"VND\"","1,\"policyVersion\":1"))
            assertThrows(CustomerProfileHttp.HttpProblem.class,
                    () -> BusinessShippingHttp.quoteBody(body.apply(",\"codAmountVnd\":" + bad)));
    }

    @Test void modeIsScopedNoStoreAndDeniedOnAmbiguousInputOrLateRevocation() {
        var context = new CourierAdmission.Context(randomUUID(), randomUUID(),
                new CourierAdmission.Subject(courier, "Courier", 2));
        boolean[] revoked = {false};
        var admission = new CourierAdmission() {
            public <T> T execute(String credential, UUID id, java.util.function.Function<Context,T> operation) {
                assertEquals(context.requestId(), id);
                T result = operation.apply(context);
                if (revoked[0]) throw new SecurityException();
                return result;
            }
            public void requireCurrent(Context current) { assertSame(context, current); }
            public void meaningfulAction(Context current) { fail("read only"); }
        };
        var ops = mock(com.elogistic.backend.workflow.internal.CourierCodOperations.class);
        var http = new CourierCodHttp(admission, () -> new StaffRequestContext.Request(
                context.requestId(), "synthetic"), ops, new MockEnvironment().withProperty("shipping.pilot.environment", "TEST"));
        var ref = new com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference(assignment.id(), 3);
        var anchor = new com.elogistic.backend.orders.api.StationParcelReads.Binding(a, shipment);
        String path = assignment.id().toString(), id = shipment.toString();
        var query = new MockHttpServletRequest();
        query.setParameter("assignmentVersion", "3");
        assertThrows(CustomerProfileHttp.HttpProblem.class, () -> http.mode(path, id, query));
        query.setParameter("parcelId", a.toString(), b.toString());
        assertThrows(CustomerProfileHttp.HttpProblem.class, () -> http.mode(path, id, query));
        query.setParameter("parcelId", a.toString());
        query.setParameter("mode", "NON_COD");
        assertThrows(CustomerProfileHttp.HttpProblem.class, () -> http.mode(path, id, query));
        query.removeParameter("mode");
        verifyNoInteractions(ops);
        assertThrows(CustomerProfileHttp.HttpProblem.class, () -> http.mode(path, id, query));
        for (var mode : com.elogistic.backend.orders.api.PendingCodBookings.Mode.values()) {
            when(ops.mode(any(), eq(ref), eq(anchor))).thenReturn(mode);
            var result = http.mode(path, id, query);
            assertEquals("no-store", result.getHeaders().getCacheControl());
            assertEquals(new CourierCodHttp.CollectionMode(assignment.id(), 3, shipment, a, mode), result.getBody());
            assertEquals(Set.of("assignmentId","assignmentVersion","shipmentId","parcelId","mode"),
                    JsonMapper.builder().build().valueToTree(result.getBody()).propertyNames());
        }
        revoked[0] = true;
        assertThrows(SecurityException.class, () -> http.mode(path, id, query));
    }
}
