package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.internal.application.port.IdentityBrowserState;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CashierJournalGuardTests {
    private static final UUID SITE = UUID.fromString("a753cd6e-63c0-4ea6-8a43-8f7bf217b139");
    private static final String ORIGIN = "https://127.0.0.1";
    private static final String ROUTE = "/api/v1/finance-operations/sites/" + SITE + "/remittances/journal";

    @Test void onlyCanonicalStationJournalPostIsRecognized() {
        assertEquals(SITE, ProductionStaffRequestAdmission.journalStation(request()));
        for (String method : List.of("GET", "PATCH", "DELETE", "PUT", "HEAD"))
            assertNull(ProductionStaffRequestAdmission.journalStation(new MockHttpServletRequest(method, ROUTE)));
        for (String path : List.of(ROUTE + "/", ROUTE + "/count", ROUTE.replace("journal", "close"),
                ROUTE.replace(SITE.toString(), new UUID(0, 0).toString()),
                ROUTE.replace(SITE.toString(), SITE.toString().toUpperCase(java.util.Locale.ROOT)),
                ROUTE.replace(SITE.toString(), "1-2-3-4-5"), ROUTE.replace("/sites/", "/sites//"),
                ROUTE.replace("journal", "%6aournal"), ROUTE.replace("63c0", "zzzz")))
            assertNull(ProductionStaffRequestAdmission.journalStation(new MockHttpServletRequest("POST", path)));
    }

    @Test void rejectsMetadataOutsideReadContractAndNonFinanceContexts() throws Exception {
        var browser = mock(IdentityBrowserState.class);
        var finance = ProductionStaffRequestAdmission.finance(browser, ORIGIN);
        assertThrows(IdentityCommandFailure.class, finance::requestedJournalStation);
        for (var change : List.<Consumer<MockHttpServletRequest>>of(
                r -> r.setQueryString(""), r -> r.addParameter("after", "1"),
                r -> r.addHeader("Idempotency-Key", "unused"), r -> r.addHeader("If-Match", "*"),
                r -> r.setContentType("text/plain"), r -> r.setContentType(null))) {
            var http = request();
            change.accept(http);
            try (var ignored = finance.enter(UUID.randomUUID(), "access", UUID.randomUUID(), http)) {
                var failure = assertThrows(IdentityCommandFailure.class, finance::requestedJournalStation);
                assertEquals(IdentityCommandFailure.Code.VALIDATION_FAILED, failure.code());
            }
        }
        var staff = new ProductionStaffRequestAdmission(browser, ORIGIN);
        try (var ignored = staff.enter(UUID.randomUUID(), "access", UUID.randomUUID(), request())) {
            assertThrows(IdentityCommandFailure.class, staff::requestedJournalStation);
        }
    }

    @Test void financeRequiresSecureOriginBearerAndSessionBoundCsrf() throws Exception {
        var browser = mock(IdentityBrowserState.class);
        var finance = ProductionStaffRequestAdmission.finance(browser, ORIGIN);
        var id = UUID.randomUUID();
        var session = UUID.randomUUID();
        for (var change : List.<Consumer<MockHttpServletRequest>>of(
                r -> r.setSecure(false), r -> r.removeHeader("Origin"), r -> r.addHeader("Origin", ORIGIN),
                r -> r.removeHeader("Authorization"), r -> r.addHeader("Authorization", "Bearer other"),
                r -> r.removeHeader("X-CSRF-Token"), r -> r.addHeader("X-CSRF-Token", "other"))) {
            var http = request();
            change.accept(http);
            try (var ignored = finance.enter(id, "access", session, http)) {
                assertThrows(IdentityCommandFailure.class, () -> finance.authorizeCashier(id, session));
            }
        }
        verifyNoInteractions(browser);
        try (var ignored = finance.enter(id, "access", session, request())) {
            assertEquals(SITE, finance.requestedJournalStation());
            finance.authorizeCashier(id, session);
            verify(browser).verify("cookie", "challenge", session, false);
        }
        assertThrows(IdentityCommandFailure.class, finance::requestedJournalStation);
    }

    @Test void countRequiresCanonicalPostStationOperationAndExactKey() throws Exception {
        var finance = ProductionStaffRequestAdmission.finance(mock(IdentityBrowserState.class), ORIGIN);
        var key = UUID.randomUUID();
        for (var op : List.of("preview", "confirm", "receipt")) {
            String path = ROUTE.replace("journal", "count/" + op);
            for (String method : List.of("GET", "PATCH", "DELETE", "PUT", "HEAD"))
                assertNull(ProductionStaffRequestAdmission.countOperation(new MockHttpServletRequest(method, path)));
            for (String other : List.of(path + "/", path.replace(op, "close"), path.replace(op, "journal"),
                    path.replace(SITE.toString(), new UUID(0,0).toString()), path.replace("/sites/", "/sites//")))
                assertNull(ProductionStaffRequestAdmission.countOperation(new MockHttpServletRequest("POST", other)));
            var http = request();
            http.setRequestURI(path);
            assertNull(ProductionStaffRequestAdmission.journalStation(http));
            boolean preview = op.equals("preview");
            try (var ignored = finance.enter(UUID.randomUUID(), "access", UUID.randomUUID(), http)) {
                if (!preview) {
                    assertThrows(IdentityCommandFailure.class, finance::requestedCount);
                    http.addHeader("Idempotency-Key", key.toString());
                }
                var bound = finance.requestedCount();
                assertEquals(SITE, bound.station());
                assertEquals(op, bound.operation().name().toLowerCase(java.util.Locale.ROOT));
                assertEquals(preview ? null : key, bound.key());
                assertFalse(bound.toString().contains(key.toString()));
                http.addHeader("Idempotency-Key", key.toString());
                assertThrows(IdentityCommandFailure.class, finance::requestedCount);
            }
            var duplicate = request();
            duplicate.setRequestURI(path);
            if (!preview) duplicate.addHeader("Idempotency-Key", key.toString());
            // MockHttpServletRequest replaces Content-Type on addHeader, so supply both values explicitly.
            var headers = new jakarta.servlet.http.HttpServletRequestWrapper(duplicate) {
                @Override public java.util.Enumeration<String> getHeaders(String name) {
                    return "Content-Type".equalsIgnoreCase(name)
                            ? java.util.Collections.enumeration(List.of("application/json", "text/plain"))
                            : super.getHeaders(name);
                }
            };
            try (var ignored = finance.enter(UUID.randomUUID(), "access", UUID.randomUUID(), headers)) {
                assertThrows(IdentityCommandFailure.class, finance::requestedCount);
            }
            for (var change : List.<Consumer<MockHttpServletRequest>>of(r -> r.setQueryString(""),
                    r -> r.addParameter("action", "COUNT"), r -> r.addHeader("If-Match", "*"),
                    r -> r.setContentType("text/plain"), r -> r.setContentType(null))) {
                var invalid = request();
                invalid.setRequestURI(path);
                if (!preview) invalid.addHeader("Idempotency-Key", key.toString());
                change.accept(invalid);
                try (var ignored = finance.enter(UUID.randomUUID(), "access", UUID.randomUUID(), invalid)) {
                    assertThrows(IdentityCommandFailure.class, finance::requestedCount);
                }
            }
        }
    }

    @Test void openingOnlyBindsTheOriginalPostStationAndSingleKey() throws Exception {
        var finance = ProductionStaffRequestAdmission.finance(mock(IdentityBrowserState.class), ORIGIN);
        var key = UUID.randomUUID();
        for (var op : List.of("current", "confirm", "receipt")) {
            var path = ROUTE.replace("journal", "opening/" + op);
            var http = request();
            http.setRequestURI(path);
            assertNull(ProductionStaffRequestAdmission.journalStation(http));
            assertNull(ProductionStaffRequestAdmission.countOperation(http));
            try (var ignored = finance.enter(UUID.randomUUID(), "access", UUID.randomUUID(), http)) {
                if (!op.equals("current")) {
                    assertThrows(IdentityCommandFailure.class, finance::requestedOpening);
                    for (var malformed : List.of("1-2-3-4-5", new UUID(0,0).toString(), key + ", " + key)) {
                        http.addHeader("Idempotency-Key", malformed);
                        assertThrows(IdentityCommandFailure.class, finance::requestedOpening);
                        http.removeHeader("Idempotency-Key");
                    }
                    http.addHeader("Idempotency-Key", key.toString());
                }
                var binding = finance.requestedOpening();
                assertEquals(op, binding.operation().name().toLowerCase(java.util.Locale.ROOT));
                assertEquals(SITE, binding.station());
                assertEquals(op.equals("current") ? null : key, binding.key());
                assertFalse(binding.toString().contains(key.toString()));
                assertThrows(IdentityCommandFailure.class, finance::requestedCount);
                http.setQueryString("other=1");
                assertThrows(IdentityCommandFailure.class, finance::requestedOpening);
                http.setQueryString(null);
                http.addHeader("Idempotency-Key", key.toString());
                assertThrows(IdentityCommandFailure.class, finance::requestedOpening);
            }
            for (var wrong : List.of(path + "/", path.replace(op, "close"), path.replace(op, "assign"),
                    path.replace(op, "preview"), path.replace("/sites/", "/sites//")))
                assertNull(ProductionStaffRequestAdmission.openingOperation(new MockHttpServletRequest("POST", wrong)));
            assertNull(ProductionStaffRequestAdmission.openingOperation(new MockHttpServletRequest("GET", path)));
        }
    }

    @Test void closingOnlyBindsTheOriginalPostStationAndSingleKey() throws Exception {
        var finance = ProductionStaffRequestAdmission.finance(mock(IdentityBrowserState.class), ORIGIN);
        var key = UUID.randomUUID();
        for (var op : List.of("review", "confirm", "receipt")) {
            var path = ROUTE.replace("journal", "closing/" + op);
            var http = request();
            http.setRequestURI(path);
            assertNull(ProductionStaffRequestAdmission.journalStation(http));
            assertNull(ProductionStaffRequestAdmission.countOperation(http));
            assertNull(ProductionStaffRequestAdmission.openingOperation(http));
            try (var ignored = finance.enter(UUID.randomUUID(), "access", UUID.randomUUID(), http)) {
                if (!op.equals("review")) {
                    assertThrows(IdentityCommandFailure.class, finance::requestedClosing);
                    for (var malformed : List.of("1-2-3-4-5", new UUID(0,0).toString(), key + ", " + key)) {
                        http.addHeader("Idempotency-Key", malformed);
                        assertThrows(IdentityCommandFailure.class, finance::requestedClosing);
                        http.removeHeader("Idempotency-Key");
                    }
                    http.addHeader("Idempotency-Key", key.toString());
                }
                var binding = finance.requestedClosing();
                assertEquals(op, binding.operation().name().toLowerCase(java.util.Locale.ROOT));
                assertEquals(SITE, binding.station());
                assertEquals(op.equals("review") ? null : key, binding.key());
                assertFalse(binding.toString().contains(key.toString()));
                assertThrows(IdentityCommandFailure.class, finance::requestedCount);
                http.setQueryString("other=1");
                assertThrows(IdentityCommandFailure.class, finance::requestedClosing);
                http.setQueryString(null);
                http.addHeader("Idempotency-Key", key.toString());
                assertThrows(IdentityCommandFailure.class, finance::requestedClosing);
            }
            for (var wrong : List.of(path + "/", path.replace(op, "close"), path.replace(op, "assign"),
                    path.replace(op, "preview"), path.replace("/sites/", "/sites//")))
                assertNull(ProductionStaffRequestAdmission.closingOperation(new MockHttpServletRequest("POST", wrong)));
            assertNull(ProductionStaffRequestAdmission.closingOperation(new MockHttpServletRequest("GET", path)));
        }
    }

    @Test void bothHolderPostsRequireAnExactStationAndOriginalKey() throws Exception {
        var finance = ProductionStaffRequestAdmission.finance(mock(IdentityBrowserState.class), ORIGIN);
        var key = UUID.fromString("fac6556d-5011-4b58-b268-251bc01d296e");
        for (String suffix : List.of("holder", "holder/receipt")) {
            String path = ROUTE.replace("journal", suffix);
            var http = request();
            http.setRequestURI(path);
            assertNull(ProductionStaffRequestAdmission.closingOperation(http));
            assertNull(ProductionStaffRequestAdmission.journalStation(http));
            assertNull(ProductionStaffRequestAdmission.countOperation(http));
            assertNull(ProductionStaffRequestAdmission.openingOperation(http));
            try (var ignored = finance.enter(UUID.randomUUID(), "access", UUID.randomUUID(), http)) {
                assertThrows(IdentityCommandFailure.class, finance::requestedHolder);
                for (var bad : List.of("1-2-3-4-5", new UUID(0,0).toString(), key + "," + key,
                        key.toString().toUpperCase(java.util.Locale.ROOT))) {
                    http.addHeader("Idempotency-Key", bad);
                    assertThrows(IdentityCommandFailure.class, finance::requestedHolder);
                    http.removeHeader("Idempotency-Key");
                }
                http.addHeader("Idempotency-Key", key.toString());
                var bound = finance.requestedHolder();
                assertEquals(suffix.equals("holder") ? "DECLARE" : "RECEIPT", bound.operation().name());
                assertEquals(SITE, bound.station());
                assertEquals(key, bound.key());
                assertFalse(bound.toString().contains(key.toString()));
                assertThrows(IdentityCommandFailure.class, finance::requestedClosing);
                http.setQueryString("");
                assertThrows(IdentityCommandFailure.class, finance::requestedHolder);
                http.setQueryString(null);
                http.addHeader("Idempotency-Key", key.toString());
                assertThrows(IdentityCommandFailure.class, finance::requestedHolder);
            }
            for (String wrong : List.of(path + "/", path.replace("holder", "%68older"),
                    path.replace(SITE.toString(), SITE.toString().toUpperCase(java.util.Locale.ROOT)),
                    path.replace(SITE.toString(), new UUID(0,0).toString()), path.replace("/sites/", "/sites//")))
                assertNull(ProductionStaffRequestAdmission.holderOperation(new MockHttpServletRequest("POST", wrong)));
            assertNull(ProductionStaffRequestAdmission.holderOperation(new MockHttpServletRequest("GET", path)));
        }
    }


    private MockHttpServletRequest request() {
        var http = new MockHttpServletRequest("POST", ROUTE);
        http.setSecure(true);
        http.setContentType("application/json;charset=UTF-8");
        http.addHeader("Authorization", "Bearer access");
        http.addHeader("Origin", ORIGIN);
        http.addHeader("X-CSRF-Token", "challenge");
        http.setCookies(new Cookie("__Host-argopost.finance.csrf", "cookie"));
        return http;
    }
}
