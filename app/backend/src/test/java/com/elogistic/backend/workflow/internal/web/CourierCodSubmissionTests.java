package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import java.nio.charset.StandardCharsets;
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

    @Test void rejectsUnderpaymentOverpaymentAndInexactVnd() {
        for (String amount : List.of("1", "349999", "350001", "10000001"))
            reject(409, request(json.replace("350000", amount)));
        for (String amount : List.of("0", "-1", "350000.0", "35e4", "\"350000\"", "null", "9007199254740992"))
            reject(400, request(json.replace("350000", amount)));
    }
}
