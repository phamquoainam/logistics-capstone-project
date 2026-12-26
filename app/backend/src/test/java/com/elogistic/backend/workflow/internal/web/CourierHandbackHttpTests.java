package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierHandbacks;
import com.elogistic.backend.dispatch.api.CourierHandbacks.*;
import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.HttpProblem;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.mockito.Mockito.*;

class CourierHandbackHttpTests {
    private final UUID site = randomUUID(), key = randomUUID(), account = randomUUID();
    private final UUID ref = randomUUID(), confirmation = randomUUID();
    private final Parcel item = new Parcel(randomUUID(), randomUUID(), 3);
    private final Selection original = new Selection(site, 2, ref, 1, List.of(item));
    private final Receipt result = new Receipt(original, confirmation, Instant.parse("2026-12-18T01:00:00Z"));
    private final CourierHandbacks source = mock(CourierHandbacks.class);
    private final CourierAdmission.Context context = new CourierAdmission.Context(randomUUID(), randomUUID(),
            new CourierAdmission.Subject(account, "Synthetic", 5));
    private boolean revoked, rollback, live, missingTransaction, readOnly;
    private Runnable beforeCommit = () -> {};
    private int actions;
    private final CourierAdmission courier = new CourierAdmission() {
        public <T> T execute(String token, UUID id, Function<Context,T> work) {
            assertEquals(context.requestId(), id);
            assertEquals("native", token);
            live = true;
            TransactionSynchronizationManager.initSynchronization();
            try {
                TransactionSynchronizationManager.setActualTransactionActive(!missingTransaction);
                TransactionSynchronizationManager.setCurrentTransactionReadOnly(readOnly);
                T value = work.apply(context);
                if (rollback) throw new TransactionSystemException("private");
                beforeCommit.run();
                org.springframework.transaction.support.TransactionSynchronizationUtils.triggerBeforeCommit(readOnly);
                return value;
            } finally {
                TransactionSynchronizationManager.clear();
                live = false;
            }
        }
        public void requireCurrent(Context c) {
            assertTrue(live);
            assertSame(context, c);
            if (revoked) throw new ScopeChanged();
        }
        public void requireCurrent(Context c, Object holder) { requireCurrent(c); }
        public void meaningfulAction(Context c) { requireCurrent(c); actions++; }
    };
    private final StaffRequestContext requests = () -> new StaffRequestContext.Request(context.requestId(), "native");
    private final MockEnvironment environment = pilot();
    private final CourierHandbackHttp http = new CourierHandbackHttp(courier, requests, source, environment);

    private static MockEnvironment pilot() {
        var env = new MockEnvironment().withProperty("shipping.pilot.environment", "TEST")
                .withProperty("customer.rollout", "SANDBOX")
                .withProperty("identity.courier-native.enabled", "true")
                .withProperty("identity.courier-native.environment", "TEST")
                .withProperty("shipping.pilot.courier-handback-enabled", "true");
        env.setActiveProfiles("customer", "identity", "postgres", "test");
        return env;
    }
    private final String body = """
            {"stationVersion":2,"parcels":[{"parcelId":"%s","assignmentId":"%s","assignmentVersion":3}],"confirmed":true}
            """.formatted(item.parcelId(), item.assignmentId());

    private MockHttpServletRequest input(String json) {
        var request = new MockHttpServletRequest();
        request.setContentType("application/json");
        request.setContent(json.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private MockHttpServletRequest action(String json) {
        var request = input(json);
        request.addHeader("Idempotency-Key", key.toString());
        request.addHeader("If-Match", "\"1\"");
        return request;
    }

    private void status(int expected, Runnable run) {
        assertEquals(expected, assertThrows(HttpProblem.class, run::run).status);
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @org.springframework.web.servlet.config.annotation.EnableWebMvc
    static class NativeTestWeb {}

    private org.springframework.web.context.support.AnnotationConfigWebApplicationContext host(
            String extra, boolean enabled) {
        var app = new org.springframework.web.context.support.AnnotationConfigWebApplicationContext();
        app.setServletContext(new org.springframework.mock.web.MockServletContext());
        app.getEnvironment().setActiveProfiles("customer", "identity", "postgres", "test");
        if (extra != null) app.getEnvironment().addActiveProfile(extra);
        var properties = new java.util.HashMap<String, Object>();
        properties.put("shipping.pilot.environment", "TEST");
        properties.put("identity.courier-native.environment", "TEST");
        properties.put("identity.courier-native.enabled", "true");
        properties.put("customer.rollout", "SANDBOX");
        if (enabled) properties.put("shipping.pilot.courier-handback-enabled", "true");
        app.getEnvironment().getPropertySources().addFirst(
                new org.springframework.core.env.MapPropertySource("isolated", properties));
        app.addBeanFactoryPostProcessor(factory -> {
            factory.registerSingleton("courier", courier);
            factory.registerSingleton("courierRequests", requests);
            factory.registerSingleton("handbackSource", source);
        });
        app.register(NativeTestWeb.class, CourierHandbackHttp.class);
        app.refresh();
        return app;
    }

    @Test void defaultOffAndMixedProfilesDoNotRegisterHandbackRoutes() {
        try (var disabled = host(null, false)) {
            assertTrue(disabled.getBeansOfType(CourierHandbackHttp.class).isEmpty());
        }
        for (var profile : List.of("production", "prod", "demo", "migration")) {
            try (var app = host(profile, true)) {
                assertTrue(app.getBeansOfType(CourierHandbackHttp.class).isEmpty());
            }
        }
        verifyNoInteractions(source);
    }

    @Test void mvcSerializesExactMobileSelectionAndReceiptWithNoStore() throws Exception {
        when(source.pending(any(), eq(site), isNull())).thenReturn(new Page(List.of(original), null));
        when(source.confirm(any(), eq(original), eq(key))).thenReturn(result);
        when(source.recover(any(), eq(original), eq(key))).thenReturn(result);
        try (var app = host(null, true)) {
            var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(app).build();
            var json = JsonMapper.builder().build();
            var base = "/api/v1/courier/sites/" + site + "/handbacks";
            var listing = mvc.perform(post(base + "/pending").contentType("application/json")
                    .content("{\"after\":null}")).andReturn().getResponse();
            assertEquals(200, listing.getStatus());
            assertEquals("no-store", listing.getHeader("Cache-Control"));
            var page = json.readTree(listing.getContentAsByteArray());
            assertEquals(2, page.size());
            assertTrue(page.required("nextAfter").isNull());
            var row = page.required("items").required(0);
            assertEquals(5, row.size());
            assertEquals(site.toString(), row.required("stationId").asString());
            assertEquals(2, row.required("stationVersion").asInt());
            assertEquals(1, row.required("requestVersion").asInt());
            assertEquals(ref.toString(), row.required("requestId").asString());
            assertEquals(json.readTree(body).required("parcels"), row.required("parcels"));
            for (var suffix : List.of("", "/receipt")) {
                var answer = mvc.perform(post(base + "/" + ref + "/confirmation" + suffix)
                        .header("Idempotency-Key", key.toString()).header("If-Match", "\"1\"")
                        .contentType("application/json").content(body)).andReturn().getResponse();
                assertEquals(200, answer.getStatus());
                assertEquals("no-store", answer.getHeader("Cache-Control"));
                var receipt = json.readTree(answer.getContentAsByteArray());
                assertEquals(2, receipt.size());
                assertEquals(confirmation.toString(), receipt.required("confirmationId").asString());
                assertEquals(result.confirmedAt().toString(), receipt.required("confirmedAt").asString());
            }
            verify(source).confirm(any(), eq(original), eq(key));
            verify(source).recover(any(), eq(original), eq(key));
            assertEquals(1, actions);
        }
    }

    @Test void oneParcelCannotBelongToTwoPendingRequestsOnTheSamePage() {
        var first = new Selection(site, 2, new UUID(0, 1), 1, List.of(item));
        var conflicting = new Selection(site, 2, new UUID(0, 2), 1,
                List.of(new Parcel(item.parcelId(), randomUUID(), 4)));
        var separate = new Selection(site, 2, new UUID(0, 2), 1,
                List.of(new Parcel(randomUUID(), item.assignmentId(), item.assignmentVersion())));
        var valid = new Page(List.of(first, separate), null);
        when(source.pending(any(), eq(site), isNull()))
                .thenReturn(new Page(List.of(first, conflicting), null), valid);
        status(503, () -> http.pending(site.toString(), input("{\"after\":null}")));
        assertEquals(valid, http.pending(site.toString(), input("{\"after\":null}")).getBody());
        assertEquals(0, actions);
    }

    @Test void listingIsPrivateAndDoesNotExtendTheSession() {
        var page = new Page(List.of(original), null);
        when(source.pending(any(), eq(site), isNull())).thenAnswer(call -> {
            assertEquals(account, call.<CourierAccess>getArgument(0).accountId());
            return page;
        });
        var response = http.pending(site.toString(), input("{\"after\":null}"));
        assertFalse(live);
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertEquals(page, response.getBody());
        assertEquals(0, actions);
        assertThrows(IllegalArgumentException.class, () -> new Page(List.of(original), ref));
        assertThrows(IllegalArgumentException.class, () -> new Page(List.of(original), randomUUID()));
        assertThrows(IllegalArgumentException.class, () -> new Selection(site, 2, ref, 1, List.of(item, item)));
    }

    @Test void noForeignOrRepeatedSelectionCanEscape() {
        var other = new Selection(randomUUID(), 2, ref, 1, List.of(item));
        when(source.pending(any(), eq(site), eq(ref))).thenReturn(new Page(List.of(other), null))
                .thenReturn(new Page(List.of(original), null));
        for (int i = 0; i < 2; i++)
            status(503, () -> http.pending(site.toString(), input("{\"after\":\"" + ref + "\"}")));
        when(source.recover(any(), eq(original), eq(key))).thenReturn(new Receipt(other, confirmation, result.confirmedAt()));
        status(503, () -> http.receipt(site.toString(), ref.toString(), action(body)));
        assertEquals(0, actions);
    }

    @Test void commandAndReceiptUseTheExactSelectionButOnlyCommandIsMeaningful() {
        when(source.confirm(any(), eq(original), eq(key))).thenReturn(result);
        when(source.recover(any(), eq(original), eq(key))).thenReturn(result);
        var response = http.confirm(site.toString(), ref.toString(), action(body));
        assertFalse(live);
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertEquals(response, http.receipt(site.toString(), ref.toString(), action(body)));
        assertEquals(1, actions);
        var json = JsonMapper.builder().build().valueToTree(response.getBody());
        assertEquals(2, json.size());
        assertEquals(confirmation.toString(), json.get("confirmationId").asString());
        assertEquals(result.confirmedAt().toString(), json.get("confirmedAt").asString());
        verify(source).confirm(any(), eq(original), eq(key));
        verify(source).recover(any(), eq(original), eq(key));
    }

    @Test void unusedKeyDoesNotReportRevocationOrConfirmAgain() {
        when(source.recover(any(), eq(original), eq(key)))
                .thenThrow(new DeliveryAssignments.Failure(DeliveryAssignments.Code.RESOURCE_NOT_FOUND));
        status(404, () -> http.receipt(site.toString(), ref.toString(), action(body)));
        verify(source, never()).confirm(any(), any(), any());
        assertEquals(0, actions);
    }

    @Test void unknownRevokedOrRolledBackRecoveryCannotFallBackToAWrite() {
        when(source.recover(any(), eq(original), eq(key))).thenReturn(null).thenReturn(result)
                .thenAnswer(call -> { revoked = true; return result; });
        status(503, () -> http.receipt(site.toString(), ref.toString(), action(body)));
        rollback = true;
        status(503, () -> http.receipt(site.toString(), ref.toString(), action(body)));
        rollback = false;
        status(403, () -> http.receipt(site.toString(), ref.toString(), action(body)));
        verify(source, never()).confirm(any(), any(), any());
        assertEquals(0, actions);
    }

    @Test void denyMalformedOrAmbiguousOriginalBeforeThePort() {
        for (var json : List.of(body.replace("true","false"), body.replace("true","1"),
                body.replace(":3}",":3.0}"), body.replace(":2,",":0,"), body.replace(":2,",":2,\"extra\":1,"),
                body.replace(":2,",":2,\"stationVersion\":2,"), body.replace(":3}",":3,\"private\":true}"), body+"{}"))
            status(400, () -> http.confirm(site.toString(), ref.toString(), action(json)));
        var duplicate = action(body);
        duplicate.addHeader("Idempotency-Key", key.toString());
        status(400, () -> http.receipt(site.toString(), ref.toString(), duplicate));
        status(400, () -> http.pending(site.toString(), action("{\"after\":null}")));
        verifyNoInteractions(source);
    }

    @Test void rejectsConfigurationDriftAfterStartupBeforeAnySourceAccess() {
        for (String key : List.of("shipping.pilot.courier-handback-enabled", "shipping.pilot.environment",
                "identity.courier-native.environment", "identity.courier-native.enabled", "customer.rollout")) {
            var env = pilot();
            var route = new CourierHandbackHttp(courier, requests, source, env);
            env.setProperty(key, "DISABLED");
            status(503, () -> route.pending(site.toString(), input("{\"after\":null}")));
            status(503, () -> route.confirm(site.toString(), ref.toString(), action(body)));
            status(503, () -> route.receipt(site.toString(), ref.toString(), action(body)));
        }
        environment.addActiveProfile("Production");
        status(503, () -> http.confirm(site.toString(), ref.toString(), action(body)));
        verifyNoInteractions(source);
        assertEquals(0, actions);
    }

    @Test void stopsIfCourierEnvironmentChangesDuringConfirmation() {
        when(source.confirm(any(), eq(original), eq(key))).thenAnswer(call -> {
            environment.setProperty("identity.courier-native.environment", "LOCAL");
            return result;
        });
        status(503, () -> http.confirm(site.toString(), ref.toString(), action(body)));
        assertEquals(0, actions);
    }

    @Test void rechecksHandbackSwitchAtCommit() {
        when(source.recover(any(), eq(original), eq(key))).thenReturn(result);
        beforeCommit = () -> environment.setProperty("shipping.pilot.courier-handback-enabled", "false");
        status(503, () -> http.receipt(site.toString(), ref.toString(), action(body)));
        verify(source).recover(any(), eq(original), eq(key));
        verify(source, never()).confirm(any(), any(), any());
    }

    @Test void requiresWritableAdmissionTransactionEvenWhenLookingUpReceipt() {
        missingTransaction = true;
        status(503, () -> http.confirm(site.toString(), ref.toString(), action(body)));
        missingTransaction = false;
        readOnly = true;
        status(503, () -> http.receipt(site.toString(), ref.toString(), action(body)));
        verifyNoInteractions(source);
    }

    @Test void refusesNonTestEnvironmentsAndProvisionalTransactions() {
        for (var name : List.of("LOCAL", "PRODUCTION", ""))
            assertThrows(IllegalStateException.class, () -> new CourierHandbackHttp(courier, requests, source,
                    new MockEnvironment().withProperty("shipping.pilot.environment", name)));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try { status(503, () -> http.confirm(site.toString(), ref.toString(), action(body))); }
        finally { TransactionSynchronizationManager.clear(); }
        verifyNoInteractions(source);
    }
}
