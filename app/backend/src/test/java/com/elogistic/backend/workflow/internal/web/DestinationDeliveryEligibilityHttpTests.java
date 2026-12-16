package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.DestinationDeliveryEligibility;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.identity.api.staff.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Closed HTTP adapter units, not named-target/native/producer acceptance. */
class DestinationDeliveryEligibilityHttpTests {
    private final UUID site = UUID.randomUUID(), parcel = UUID.randomUUID();
    private final OperationalStaffAdmission.Context context = new OperationalStaffAdmission.Context(UUID.randomUUID(), UUID.randomUUID(),
            new OperationalStaffAdmission.Subject(UUID.randomUUID(), "Synthetic Ops", 7));
    private boolean active, denied;
    private final OperationalStaffAdmission admission = new OperationalStaffAdmission() {
        public <T>T execute(String token, UUID request, Function<Context,T> work) {
            if (denied) throw new DestinationDeliveryFacts.Failure(DestinationDeliveryFacts.Code.SESSION_INVALID);
            assertEquals("ops-test", token); assertEquals(context.requestId(), request); active = true;
            try { return work.apply(context); } finally { active = false; }
        }
        public void requireCurrent(Context value) { if (!active || value != context) throw new IllegalStateException("EXPIRED_NATIVE_ACCESS"); }
        public void requireCurrent(Context value, Object resource) { requireCurrent(value); assertNotNull(resource); }
    };
    private final DestinationDeliveryEligibility reads = mock(DestinationDeliveryEligibility.class);
    private DestinationDeliveryEligibilityHttp http() {
        return new DestinationDeliveryEligibilityHttp(admission,
                () -> new StaffRequestContext.Request(context.requestId(), "ops-test"), reads);
    }
    private MockHttpServletRequest request() { var request = new MockHttpServletRequest(); request.setMethod("GET"); return request; }
    private DestinationDeliveryEligibility.Page page() {
        return new DestinationDeliveryEligibility.Page(DestinationDeliveryEligibility.SCHEMA,
                new DestinationDeliveryFacts.Site(site, "DEST", "STATION", "A2", 1), List.of(), 0, null);
    }
    private static void status(int expected, Runnable action) { assertEquals(expected, assertThrows(CustomerProfileHttp.HttpProblem.class, action::run).status); }
    @Test void unknownDuplicateAndBodyAuthorityInputsNeverReachTheReader() {
        for (String field : List.of("actorId", "scope", "holder", "status", "routeId", "courierId")) {
            var request = request(); request.addParameter(field, "x"); status(400, () -> http().list(site.toString(), request));
        }
        var duplicate = request(); duplicate.addParameter("limit", "1", "2"); status(400, () -> http().list(site.toString(), duplicate));
        var body = request(); body.setContent("{}".getBytes(StandardCharsets.UTF_8)); status(400, () -> http().list(site.toString(), body));
        var encoded = request(); encoded.addHeader("Transfer-Encoding", "chunked"); status(400, () -> http().list(site.toString(), encoded));
        verifyNoInteractions(reads);
    }
    @Test void pageSizesCanonicalIdentifiersAndExactLookupCannotBeCombinedWithCursor() {
        for (String limit : List.of("0", "51", "01", "-1", "+1", "1.0", " 1")) {
            var request = request(); request.addParameter("limit", limit); status(400, () -> http().list(site.toString(), request));
        }
        for (String id : List.of("bad", new UUID(0, 0).toString(), site.toString().toUpperCase(Locale.ROOT)))
            if (!id.equals(site.toString())) status(400, () -> http().list(id, request()));
        var both = request(); both.addParameter("parcelId", parcel.toString()); both.addParameter("after", UUID.randomUUID().toString());
        status(400, () -> http().list(site.toString(), both)); verifyNoInteractions(reads);
    }
    @Test void nativeAdmissionOccursBeforeParameterOrResourceDisclosure() {
        denied = true; var request = request(); request.addParameter("actorId", "forged");
        status(401, () -> http().list("not-a-site", request)); verifyNoInteractions(reads);
    }
    @Test void currentIssuedNativeAccessAndExplicitPagingArePassedWithoutActorInput() {
        var escaped = new ArrayList<DestinationDeliveryFacts.Access>();
        when(reads.list(any(), eq(site), isNull(), isNull(), eq(25))).thenAnswer(call -> {
            DestinationDeliveryFacts.Access access = call.getArgument(0); escaped.add(access);
            assertEquals(context.actor().accountId(), access.accountId()); assertEquals(context.sessionId(), access.sessionId());
            assertEquals(context.requestId(), access.requestId()); assertEquals(7, access.securityVersion()); return page();
        });
        assertEquals(0, http().list(site.toString(), request()).totalHeld());
        assertThrows(IllegalStateException.class, () -> escaped.getFirst().accountId());
        var bounded = request(); bounded.addParameter("limit", "50");
        when(reads.list(any(), eq(site), isNull(), isNull(), eq(50))).thenReturn(page());
        http().list(site.toString(), bounded); verify(reads).list(any(), eq(site), isNull(), isNull(), eq(50));
    }
    @Test void detailHasNoQueryBodyOrClientAuthorityAndUsesExactNativeScope() {
        var query = request(); query.addParameter("limit", "1"); status(400, () -> http().detail(site.toString(), parcel.toString(), query));
        http().detail(site.toString(), parcel.toString(), request()); verify(reads).detail(any(), eq(site), eq(parcel));
    }
    @Test void finiteFailuresKeepUnavailableDistinctFromAValidEmptyResponse() {
        for (var code : DestinationDeliveryFacts.Code.values()) {
            when(reads.list(any(), eq(site), isNull(), isNull(), eq(25))).thenThrow(new DestinationDeliveryFacts.Failure(code));
            int status = switch (code) { case VALIDATION_FAILED -> 400; case SESSION_INVALID -> 401; case AUTHORITY_REQUIRED -> 403;
                case RESOURCE_NOT_FOUND -> 404; case ELIGIBILITY_UNAVAILABLE -> 503; };
            status(status, () -> http().list(site.toString(), request()));
        }
        when(reads.list(any(), eq(site), isNull(), isNull(), eq(25))).thenThrow(new IllegalStateException("private source details"));
        var problem = assertThrows(CustomerProfileHttp.HttpProblem.class, () -> http().list(site.toString(), request()));
        assertEquals(503, problem.status); assertEquals("ELIGIBILITY_UNAVAILABLE", problem.code);
    }
}
