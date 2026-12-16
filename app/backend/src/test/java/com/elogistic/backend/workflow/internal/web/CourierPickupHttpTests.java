package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierPickupReads;
import com.elogistic.backend.dispatch.api.CourierPickupReads.*;
import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/** Transport fixtures only. Real grant, source and transaction coverage is separate. */
class CourierPickupHttpTests {
    private final UUID id = UUID.randomUUID(), site = UUID.randomUUID();
    private final Object tx = new Object();
    private boolean active, denied, lateDenial;
    private final CourierAdmission.Context context = new CourierAdmission.Context(UUID.randomUUID(), UUID.randomUUID(),
            new CourierAdmission.Subject(UUID.randomUUID(), "Synthetic", 1));
    private final CourierAdmission admission = new CourierAdmission() {
        public <T> T execute(String credential, UUID requestId, Function<Context,T> work) {
            assertEquals("test", credential);
            assertEquals(context.requestId(), requestId);
            if (denied) throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
            active = true;
            try {
                T value = work.apply(context);
                if (lateDenial) throw new org.springframework.transaction.UnexpectedRollbackException("test");
                return value;
            } finally { active = false; }
        }
        public void requireCurrent(Context observed) {
            if (observed != context || !active) throw new IllegalStateException();
        }
        public void requireCurrent(Context observed, Object resource) {
            requireCurrent(observed);
            assertSame(tx, resource);
        }
    };

    private CourierPickupHttp http(CourierPickupReads source) {
        return new CourierPickupHttp(admission, () -> new StaffRequestContext.Request(context.requestId(), "test"), source);
    }

    private Detail task(UUID assignmentId) {
        var start = Instant.parse("2026-12-16T01:00:00Z");
        return new Detail(new Ref(assignmentId, 1), site, UUID.randomUUID(),
                new Slot(new Ref(UUID.randomUUID(), 5), start, start.plusSeconds(3600), ZoneId.of("Asia/Ho_Chi_Minh")),
                List.of(new Parcel(UUID.randomUUID(), UUID.randomUUID()), new Parcel(UUID.randomUUID(), null)),
                new PickupAddress("Synthetic", "Ward", "Province"));
    }

    @Test void detailUsesLiveNativeIdentityAndOnlyReturnsApprovedFieldsAfterCommit() {
        var escaped = new ArrayList<DeliveryAssignments.CourierAccess>();
        var reply = http((access, selected) -> {
            escaped.add(access);
            access.requireCurrent(tx);
            assertEquals(context.actor().accountId(), access.accountId());
            assertEquals(context.sessionId(), access.sessionId());
            assertEquals(context.actor().securityVersion(), access.securityVersion());
            assertEquals(context.requestId(), access.requestId());
            assertEquals(id, selected);
            return task(selected);
        }).detail(id.toString(), new MockHttpServletRequest());
        assertFalse(active);
        assertThrows(IllegalStateException.class, () -> escaped.getFirst().accountId());
        assertEquals("no-store", reply.getHeaders().getCacheControl());
        assertEquals("\"1\"", reply.getHeaders().getETag());
        var mapper = JsonMapper.builder().build();
        var body = mapper.readTree(mapper.writeValueAsBytes(reply.getBody()));
        assertEquals(Set.of("assignmentId", "assignmentVersion", "stationId", "slot", "state",
                "parcelCount", "shipmentId", "parcels", "pickupAddress"), body.propertyNames());
        assertEquals("OPEN", body.get("state").asString());
        assertEquals(2, body.get("parcelCount").asInt());
        assertEquals(Set.of("start", "end", "zone"), body.get("slot").propertyNames());
        assertEquals(Set.of("addressLine", "locality", "administrativeArea"), body.get("pickupAddress").propertyNames());
        assertEquals(Set.of("parcelId", "scanId"), body.get("parcels").get(0).propertyNames());
        assertTrue(body.get("parcels").get(1).get("scanId").isNull());
        assertEquals("CourierPickupDetail[redacted]", reply.getBody().toString());
    }

    @Test void detailRejectsBodyQueryAndInvalidLocatorAfterSessionAdmission() {
        var handler = http((access, selected) -> fail("unexpected detail read"));
        var query = new MockHttpServletRequest();
        query.addParameter("actor", UUID.randomUUID().toString());
        var body = new MockHttpServletRequest();
        body.setContent(new byte[]{1});
        var transfer = new MockHttpServletRequest();
        transfer.addHeader("Transfer-Encoding", "chunked");
        for (var request : List.of(query, body, transfer))
            assertEquals(400, assertThrows(CustomerProfileHttp.HttpProblem.class,
                    () -> handler.detail(id.toString(), request)).status);
        assertEquals(400, assertThrows(CustomerProfileHttp.HttpProblem.class,
                () -> handler.detail("bad", new MockHttpServletRequest())).status);
        denied = true;
        assertEquals(401, assertThrows(CustomerProfileHttp.HttpProblem.class, () -> handler.detail("bad", query)).status);
    }

    private void rejected(int status, CourierPickupReads source) {
        var failure = assertThrows(CustomerProfileHttp.HttpProblem.class,
                () -> http(source).detail(id.toString(), new MockHttpServletRequest()));
        assertEquals(status, failure.status);
        assertFalse(failure.getMessage().contains("Synthetic"));
    }

    @Test void foreignMissingAndRevokedTasksCannotDiscloseAnAddress() {
        rejected(404, (access, selected) -> { throw new NotFound(); });
        rejected(403, (access, selected) -> { throw new CourierSites.ScopeChanged(); });
        rejected(503, (access, selected) -> null);
        rejected(503, (access, selected) -> task(UUID.randomUUID()));
        rejected(503, (access, selected) -> { throw new IllegalStateException("Synthetic"); });
    }

    @Test void rollbackAfterProjectionCannotReturnPrivateDetail() {
        lateDenial = true;
        rejected(503, (access, selected) -> task(selected));
    }
}
