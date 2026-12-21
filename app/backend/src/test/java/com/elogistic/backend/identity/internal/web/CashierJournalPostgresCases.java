package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationReceivingScope;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess;
import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import com.elogistic.backend.workflow.internal.CashierOpeningWorkflow;
import com.elogistic.backend.workflow.internal.CashierClosingWorkflow;
import com.elogistic.backend.workflow.internal.CashierClosingConfiguration;
import com.elogistic.backend.workflow.internal.CashierOpeningConfiguration;
import com.elogistic.backend.workflow.internal.CashierCountWorkflow;
import com.elogistic.backend.workflow.internal.CashierCountConfiguration;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.identity.api.finance.CashierAdmission.HolderOperation;
import com.elogistic.backend.identity.api.finance.CashierAdmission.HolderRequest;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import java.time.Instant;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.Cookie;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Isolated servlet boundary + real PG admission. No controller, shift or Finance result is simulated. */
public final class CashierJournalPostgresCases {
    private static final String ORIGIN = "https://127.0.0.1";
    private static final String AUTH = "/api/v1/finance-auth/";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final FilterChain STOP = (q, r) -> fail("Unexpected controller access");
    private final Map<String,String> cookies = new HashMap<>();
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final AtomicBoolean preview = new AtomicBoolean();
    private final AtomicBoolean close = new AtomicBoolean();
    private final AtomicBoolean settlement = new AtomicBoolean();
    private final AtomicBoolean history = new AtomicBoolean();
    private final AtomicBoolean receipt = new AtomicBoolean();
    private final AtomicBoolean prepare = new AtomicBoolean();
    private final AtomicBoolean approve = new AtomicBoolean();
    private final AtomicBoolean payout = new AtomicBoolean();
    private final AtomicBoolean controls = new AtomicBoolean();
    private final AtomicBoolean review = new AtomicBoolean();
    private final AtomicBoolean freight = new AtomicBoolean();
    private final ProductionFinanceChargesComposition.Services services;
    private final RemittanceWorkflow workflow;
    private final DataSource source;
    private String access;

    private CashierJournalPostgresCases(DataSource source, InvitationProtection protection, boolean count) throws Exception {
        this(source, protection, count, false);
    }

    private CashierJournalPostgresCases(DataSource source, InvitationProtection protection,
                                        boolean count, boolean opening) throws Exception {
        this(source, protection, count, opening, false);
    }

    private CashierJournalPostgresCases(DataSource source, InvitationProtection protection,
                                        boolean count, boolean opening, boolean closing) throws Exception {
        this(source, protection, count, opening, closing, false);
    }

    private CashierJournalPostgresCases(DataSource source, InvitationProtection protection,
                                        boolean count, boolean opening, boolean closing, boolean holder) throws Exception {
        this(source, protection, count, opening, closing, holder, false);
    }

    private CashierJournalPostgresCases(DataSource source, InvitationProtection protection, boolean count,
            boolean opening, boolean closing, boolean holder, boolean reconciliation) throws Exception {
        this.source = source;
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        services = ProductionFinanceChargesComposition.create(source, RemittanceIssuerFixture.tokens("FINANCE"),
                protection, new JdbcIdentityRateLimiter(source, secret), mock(SmtpCustomerDelivery.class),
                ORIGIN, "TEST", Clock.systemUTC(), () -> true, () -> !count && !opening && !closing && !holder && !reconciliation && enabled.get(),
                () -> count && enabled.get(), () -> opening && enabled.get(), () -> closing && enabled.get(),
                () -> holder && enabled.get(), () -> reconciliation && enabled.get(),
                preview::get, close::get, settlement::get, history::get, receipt::get, prepare::get, approve::get, payout::get,
                controls::get, review::get, freight::get);
        workflow = count || opening || closing || holder || reconciliation ? null : new RemittanceWorkflow(mock(CourierAdmission.class), services.journal(),
                JdbcStationReceivingScope.remittanceStations(source, enabled::get));
    }

    public static void verify(DataSource source, InvitationProtection protection, UUID station, UUID cashier,
                              String email, String password) throws Exception {
        var session = new CashierJournalPostgresCases(source, protection, false);
        session.signIn("login", JSON.writeValueAsBytes(Map.of("email", email, "password", password)), cashier);
        try {
            session.read(station, cashier, false);
            session.signIn("refresh", null, cashier);
            session.read(station, cashier, false);
            session.read(station, cashier, true);
        } finally {
            session.enabled.set(true);
            session.exchange(session.post(AUTH + "logout"), STOP, 204);
        }
    }

    public static void verifyCount(DataSource source, InvitationProtection protection, UUID station, UUID cashier,
                                   UUID manager, String email, String password, Instant from, Instant until) throws Exception {
        var session = new CashierJournalPostgresCases(source, protection, true);
        assertNull(session.services.journal());
        var people = new IsolatedCashierShiftPeople(source);
        var person = UUID.randomUUID();
        var member = UUID.randomUUID();
        people.append(person, new IsolatedCashierShiftPeople.Membership(member, 1, cashier, station,
                IsolatedCashierShiftPeople.Role.R23, from, until, false));
        people.append(UUID.randomUUID(), new IsolatedCashierShiftPeople.Membership(UUID.randomUUID(), 1,
                manager, station, IsolatedCashierShiftPeople.Role.R19, from, until, false));
        people.bindSubmitter(UUID.randomUUID(), session.submitter);
        var count = new CashierCountConfiguration().cashierCountWorkflow(session.services.count(),
                JdbcStationReceivingScope.remittanceStations(source, session.enabled::get),
                people, mock(CourierAdmission.class));
        session.signIn("login", JSON.writeValueAsBytes(Map.of("email", email, "password", password)), cashier);
        try {
            session.countRoute(count, station, cashier, manager, "preview", null);
            session.signIn("refresh", null, cashier);
            session.countRoute(count, station, cashier, manager, "confirm", null);
            session.countRoute(count, station, cashier, manager, "confirm", () ->
                    people.append(person, new IsolatedCashierShiftPeople.Membership(member, 2, cashier,
                            station, IsolatedCashierShiftPeople.Role.R23, from, until, true)));
            session.countRoute(count, station, cashier, manager, "receipt", null);
        } finally {
            session.exchange(session.post(AUTH + "logout"), STOP, 204);
        }
    }

    private final UUID submitter = UUID.randomUUID();

    private void countRoute(CashierCountWorkflow count, UUID station, UUID cashier, UUID manager, String route,
                            Runnable withdraw) throws Exception {
        var http = post("/api/v1/finance-operations/sites/" + station + "/remittances/count/" + route);
        http.addHeader("Authorization", "Bearer " + access);
        http.setContent(JSON.writeValueAsBytes(Map.of()));
        UUID key = UUID.randomUUID();
        if (!route.equals("preview")) http.addHeader("Idempotency-Key", key.toString());
        var entered = new AtomicBoolean();
        var rolledBack = new AtomicBoolean();
        exchange(http, (q, r) -> {
            var request = services.requests().current();
            String token = request.encodedAccess();
            UUID id = request.requestId();
            CashierCountWorkflow.CountWork<Void> verify = (actor, access, staff) -> {
                assertEquals(cashier, actor);
                var tx = TransactionSynchronizationManager.getResource(source);
                Action.COUNT.requireScope(tx, access, actor, station);
                staff.requireDistinct(tx, CashierShiftAccess.Action.COUNT, actor, station, actor, List.of(manager));
                staff.requireDistinctSubmitter(tx, station, actor, submitter);
                entered.set(true);
                if (withdraw != null) TransactionSynchronizationManager.registerSynchronization(
                        new TransactionSynchronization() {
                            @Override public int getOrder() { return Integer.MIN_VALUE; }
                            @Override public void beforeCommit(boolean readOnly) { withdraw.run(); }
                            @Override public void afterCompletion(int status) {
                                rolledBack.set(status == STATUS_ROLLED_BACK);
                            }
                        });
                return null;
            };
            assertThrows(FinanceChargesAdmission.Failure.class, () ->
                    count.confirm(token, id, station, UUID.randomUUID(), verify));
            assertThrows(FinanceChargesAdmission.Failure.class, () ->
                    count.preview(token, id, UUID.randomUUID(), verify));
            assertFalse(entered.get());
            if (route.equals("receipt")) {
                assertThrows(FinanceChargesAdmission.Failure.class, () ->
                        count.confirm(token, id, station, key, verify));
                count.receipt(token, id, station, key, (actor, grant) -> {
                    assertEquals(cashier, actor);
                    Action.CASHIER_HISTORY.requireScope(TransactionSynchronizationManager.getResource(source),
                            grant, actor, station);
                    entered.set(true);
                    return null;
                });
            } else if (route.equals("preview")) {
                count.preview(token, id, station, verify);
            } else {
                assertThrows(FinanceChargesAdmission.Failure.class, () ->
                        count.receipt(token, id, station, key, (a, p) -> fail("Wrong operation")));
                count.confirm(token, id, station, key, verify);
            }
        }, withdraw == null ? 200 : 503);
        assertTrue(entered.get());
        assertEquals(withdraw != null, rolledBack.get());
    }

    public static void verifyOpening(DataSource source, InvitationProtection protection, UUID station, UUID cashier,
                                     UUID manager, String email, String password, Instant from, Instant until,
                                     boolean complete) throws Exception {
        var session = new CashierJournalPostgresCases(source, protection, false, true);
        assertNull(session.services.journal());
        assertNull(session.services.count());
        var people = new IsolatedCashierShiftPeople(source);
        people.append(UUID.randomUUID(), new IsolatedCashierShiftPeople.Membership(UUID.randomUUID(), 1, cashier,
                station, IsolatedCashierShiftPeople.Role.R23, from, until, false));
        people.append(UUID.randomUUID(), new IsolatedCashierShiftPeople.Membership(UUID.randomUUID(), 1,
                manager, station, IsolatedCashierShiftPeople.Role.R19, from, until, false));
        var opening = new CashierOpeningConfiguration().cashierOpeningWorkflow(session.services.opening(),
                JdbcStationReceivingScope.cashierShiftStations(source, session.enabled::get), people);
        session.signIn("login", JSON.writeValueAsBytes(Map.of("email", email, "password", password)), cashier);
        try {
            if (!complete) {
                session.openRoute(opening, station, cashier, manager, "current", "missing-grant");
                return;
            }
            session.openRoute(opening, station, cashier, manager, "current", "same-actor");
            session.openRoute(opening, station, cashier, manager, "current", "omitted-history");
            session.openRoute(opening, station, cashier, manager, "current", "accepted");
            session.signIn("refresh", null, cashier);
            session.openRoute(opening, station, cashier, manager, "confirm", "accepted");
            session.openRoute(opening, station, cashier, manager, "receipt", "accepted");
            session.openRoute(opening, station, cashier, manager, "confirm", "changed-key");
        } finally {
            session.exchange(session.post(AUTH + "logout"), STOP, 204);
        }
    }

    private void openRoute(CashierOpeningWorkflow opening, UUID station, UUID cashier, UUID manager,
                           String route, String scenario) throws Exception {
        var http = post("/api/v1/finance-operations/sites/" + station + "/remittances/opening/" + route);
        http.addHeader("Authorization", "Bearer " + access);
        http.setContent(JSON.writeValueAsBytes(Map.of()));
        var key = UUID.randomUUID();
        if (!route.equals("current")) http.addHeader("Idempotency-Key", key.toString());
        var entered = new AtomicBoolean();
        var rolledBack = new AtomicBoolean();
        var completed = new AtomicBoolean();
        exchange(http, (q, r) -> {
            var request = services.requests().current();
            String token = request.encodedAccess();
            UUID id = request.requestId();
            CashierOpeningWorkflow.Work<Void> verify = (actor, staff) -> {
                entered.set(true);
                assertEquals(cashier, actor);
                var tx = TransactionSynchronizationManager.getResource(source);
                var op = CashierShiftAccess.Action.OPEN;
                staff.requireCurrent(tx, op, actor, station, actor);
                if (!scenario.equals("omitted-history"))
                    staff.requireDistinct(tx, op, actor, station, actor,
                            List.of(scenario.equals("same-actor") ? cashier : manager));
                if (scenario.equals("changed-key")) TransactionSynchronizationManager.registerSynchronization(
                        new TransactionSynchronization() {
                            @Override public int getOrder() { return Integer.MIN_VALUE; }
                            @Override public void beforeCommit(boolean readOnly) {
                                http.removeHeader("Idempotency-Key");
                                http.addHeader("Idempotency-Key", UUID.randomUUID().toString());
                            }
                            @Override public void afterCompletion(int status) {
                                rolledBack.set(status == STATUS_ROLLED_BACK);
                            }
                        });
                return null;
            };
            assertThrows(FinanceChargesAdmission.Failure.class, () ->
                    opening.current(token, id, UUID.randomUUID(), verify));
            assertThrows(FinanceChargesAdmission.Failure.class, () ->
                    opening.confirm(token, id, station, UUID.randomUUID(), verify));
            if (route.equals("confirm"))
                assertThrows(FinanceChargesAdmission.Failure.class, () -> opening.receipt(token, id, station, key, verify));
            assertFalse(entered.get());
            switch (route) {
                case "current" -> opening.current(token, id, station, verify);
                case "confirm" -> opening.confirm(token, id, station, key, verify);
                case "receipt" -> opening.receipt(token, id, station, key, verify);
                default -> throw new AssertionError();
            }
            completed.set(true);
        }, scenario.equals("accepted") ? 200 : scenario.equals("changed-key") ? 403 : 503);
        assertEquals(!scenario.equals("missing-grant"), entered.get());
        assertEquals(scenario.equals("accepted"), completed.get());
        assertEquals(scenario.equals("changed-key"), rolledBack.get());
    }

    public static void verifyHolder(DataSource source, InvitationProtection protection, UUID station,
            UUID cashier, String email, String password, boolean canClose) throws Exception {
        var session = new CashierJournalPostgresCases(source, protection, false, false, false, true);
        assertNull(session.services.journal());
        assertNull(session.services.count());
        assertNull(session.services.closing());
        assertNull(session.services.opening());
        session.signIn("login", JSON.writeValueAsBytes(Map.of("email", email, "password", password)), cashier);
        try {
            for (var operation : HolderOperation.values()) {
                session.holderRoute(operation, station, cashier, canClose, false);
                if (canClose) session.holderRoute(operation, station, cashier, true, true);
            }
            if (canClose) session.rejectHolderAliases(station);
        } finally {
            session.exchange(session.post(AUTH + "logout"), STOP, 204);
        }
    }

    private void rejectHolderAliases(UUID station) throws Exception {
        var path = "/api/v1/finance-operations/sites/" + station + "/remittances/holder";
        var http = post(path);
        http.addHeader("Authorization", "Bearer " + access);
        exchange(http, STOP, 400);
        http.addHeader("Idempotency-Key", UUID.randomUUID().toString());
        for (String alias : List.of(path + "/", path + "/receipt/", path + "/%72eceipt",
                path + "/receipt;anything", path.replace("/holder", "//holder"))) {
            http.setRequestURI(alias);
            exchange(http, STOP, 403);
        }
        http.setRequestURI(path);
        http.setQueryString("extra=1");
        exchange(http, STOP, 400);
        http.setQueryString(null);
        http.addHeader("Idempotency-Key", UUID.randomUUID().toString());
        exchange(http, STOP, 400);
        http.removeHeader("Idempotency-Key");
        http.addHeader("Idempotency-Key", UUID.randomUUID().toString());
        http.setSecure(false);
        exchange(http, STOP, 401);
        http.setSecure(true);
        http.removeHeader("Origin");
        exchange(http, STOP, 401);
        http.addHeader("Origin", ORIGIN);
        http.removeHeader("X-CSRF-Token");
        exchange(http, STOP, 403);
    }

    private void holderRoute(HolderOperation operation, UUID station, UUID cashier,
                             boolean allowed, boolean changeKey) throws Exception {
        var http = post("/api/v1/finance-operations/sites/" + station + "/remittances/holder"
                + (operation == HolderOperation.RECEIPT ? "/receipt" : ""));
        var key = UUID.randomUUID();
        http.addHeader("Authorization", "Bearer " + access);
        http.addHeader("Idempotency-Key", key.toString());
        http.setContent(JSON.writeValueAsBytes(Map.of()));
        var reached = new AtomicBoolean();
        var rolledBack = new AtomicBoolean();
        exchange(http, (q, r) -> {
            var request = services.requests().current();
            var opposite = operation == HolderOperation.DECLARE ? HolderOperation.RECEIPT : HolderOperation.DECLARE;
            for (var wrong : List.of(new HolderRequest(opposite, station, key),
                    new HolderRequest(operation, UUID.randomUUID(), key),
                    new HolderRequest(operation, station, UUID.randomUUID()))) {
                assertThrows(FinanceChargesAdmission.Failure.class, () -> services.holder().bind(wrong)
                        .execute(request.encodedAccess(), request.requestId(), actor -> fail()));
            }
            var admission = services.holder().bind(new HolderRequest(operation, station, key));
            var bound = new RemittanceWorkflow(mock(CourierAdmission.class), admission,
                    JdbcStationReceivingScope.remittanceStations(source, enabled::get));
            bound.cashier(request.encodedAccess(), request.requestId(), station, Action.CLOSE, (actor, grant) -> {
                assertEquals(cashier, actor);
                Action.CLOSE.requireScope(TransactionSynchronizationManager.getResource(source), grant, actor, station);
                reached.set(true);
                if (changeKey) TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public int getOrder() { return Integer.MIN_VALUE; }
                    @Override public void beforeCommit(boolean readOnly) {
                        http.removeHeader("Idempotency-Key");
                        http.addHeader("Idempotency-Key", UUID.randomUUID().toString());
                    }
                    @Override public void afterCompletion(int status) {
                        rolledBack.set(status == STATUS_ROLLED_BACK);
                    }
                });
                return null;
            });
        }, changeKey ? 403 : allowed ? 200 : 503);
        assertEquals(allowed, reached.get());
        assertEquals(changeKey, rolledBack.get());
    }

    public static void verifyClosing(DataSource source, InvitationProtection protection, UUID station,
            UUID cashier, String email, String password, boolean canClose) throws Exception {
        var session = new CashierJournalPostgresCases(source, protection, false, false, true);
        assertNull(session.services.journal());
        assertNull(session.services.count());
        assertNull(session.services.opening());
        var closing = new CashierClosingConfiguration().cashierClosingWorkflow(session.services.closing(),
                JdbcStationReceivingScope.remittanceStations(source, session.enabled::get), mock(CourierAdmission.class));
        session.signIn("login", JSON.writeValueAsBytes(Map.of("email", email, "password", password)), cashier);
        try {
            session.closeRoute(closing, station, cashier, "review", canClose, false);
            session.closeRoute(closing, station, cashier, "confirm", canClose, false);
            session.closeRoute(closing, station, cashier, "receipt", true, false);
            if (canClose) session.closeRoute(closing, station, cashier, "confirm", true, true);
        } finally {
            session.exchange(session.post(AUTH + "logout"), STOP, 204);
        }
    }

    private void closeRoute(CashierClosingWorkflow closing, UUID station, UUID cashier, String route,
                            boolean allowed, boolean changeKey) throws Exception {
        var http = post("/api/v1/finance-operations/sites/" + station + "/remittances/closing/" + route);
        http.addHeader("Authorization", "Bearer " + access);
        http.setContent(JSON.writeValueAsBytes(Map.of()));
        var key = UUID.randomUUID();
        if (!route.equals("review")) http.addHeader("Idempotency-Key", key.toString());
        var reached = new AtomicBoolean();
        var rolledBack = new AtomicBoolean();
        exchange(http, (q, r) -> {
            var request = services.requests().current();
            var token = request.encodedAccess();
            var id = request.requestId();
            RemittanceWorkflow.Work<Void> check = (actor, grant) -> {
                assertEquals(cashier, actor);
                var action = route.equals("receipt") ? Action.CASHIER_HISTORY : Action.CLOSE;
                action.requireScope(TransactionSynchronizationManager.getResource(source), grant, actor, station);
                reached.set(true);
                if (changeKey) TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public int getOrder() { return Integer.MIN_VALUE; }
                    @Override public void beforeCommit(boolean readOnly) {
                        http.removeHeader("Idempotency-Key");
                        http.addHeader("Idempotency-Key", UUID.randomUUID().toString());
                    }
                    @Override public void afterCompletion(int status) {
                        rolledBack.set(status == STATUS_ROLLED_BACK);
                    }
                });
                return null;
            };
            assertThrows(FinanceChargesAdmission.Failure.class,
                    () -> closing.review(token, id, UUID.randomUUID(), check));
            assertThrows(FinanceChargesAdmission.Failure.class,
                    () -> closing.confirm(token, id, station, UUID.randomUUID(), check));
            if (route.equals("confirm")) assertThrows(FinanceChargesAdmission.Failure.class,
                    () -> closing.receipt(token, id, station, key, check));
            assertFalse(reached.get());
            switch (route) {
                case "review" -> closing.review(token, id, station, check);
                case "confirm" -> closing.confirm(token, id, station, key, check);
                case "receipt" -> closing.receipt(token, id, station, key, check);
                default -> throw new AssertionError();
            }
        }, changeKey ? 403 : allowed ? 200 : 503);
        assertEquals(allowed, reached.get());
        assertEquals(changeKey, rolledBack.get());
    }

    /** Real FINANCE login, CSRF, request filter and R24 issuer. Controller and business data belong to Finance. */
    public static void verifyReconciliation(DataSource source, InvitationProtection protection, UUID actor,
                                             String email, String password) throws Exception {
        var client = new CashierJournalPostgresCases(source, protection, false, false, false, false, true);
        var org = UUID.randomUUID();
        var realm = new org.springframework.jdbc.core.JdbcTemplate(source)
                .queryForObject("SELECT identity.workforce_realm('TEST')", UUID.class);
        var issuer = new IsolatedReconciliationIssuer(source, Map.of(actor, UUID.randomUUID()));
        var id = UUID.randomUUID();
        var from = Instant.now().minusSeconds(2);
        var permissions = Set.of(IsolatedReconciliationIssuer.Permission.COD_RECONCILIATION_READ);
        issuer.append(new IsolatedReconciliationIssuer.Duty(id, 1, realm, org, actor, from, from.plusSeconds(180), permissions, false));
        var revoke = new IsolatedReconciliationIssuer.Duty(id, 2, realm, org, actor, from, from.plusSeconds(180), permissions, true);
        var adapter = new IsolatedReconciliationRead(client.services.guard(), issuer);
        client.signIn("login", JSON.writeValueAsBytes(Map.of("email", email, "password", password)), actor);
        try {
            String prefix = "/api/v1/finance-operations/organizations/" + org + "/reconciliation/";
            for (var mode : List.of("history", "exceptions", "receipt", "close", "preview", "no_key", "extra_key",
                    "query", "no_csrf", "disabled", "route_drift", "key_drift", "disable_late", "revoke_late")) {
                boolean receipt = Set.of("receipt", "no_key", "key_drift").contains(mode);
                var suffix = receipt ? "receipt" : Set.of("exceptions", "close", "preview").contains(mode) ? mode : "history";
                var http = client.post(prefix + suffix);
                http.addHeader("Authorization", "Bearer " + client.access);
                if (receipt && !mode.equals("no_key") || mode.equals("extra_key"))
                    http.addHeader("Idempotency-Key", UUID.randomUUID().toString());
                if (mode.equals("query")) http.setQueryString("limit=2");
                if (mode.equals("no_csrf")) http.removeHeader("X-CSRF-Token");
                if (mode.equals("disabled")) client.enabled.set(false);
                int expected = switch (mode) {
                    case "close", "preview", "disabled", "disable_late", "no_csrf" -> 403;
                    case "query", "no_key", "extra_key" -> 400;
                    case "route_drift", "key_drift" -> 401;
                    default -> 200;
                };
                var rolledBack = new AtomicBoolean();
                FilterChain chain = (q,r) -> {
                    var request = client.services.requests().current();
                    assertThrows(SecurityException.class, () -> adapter.read(request, UUID.randomUUID(), p -> fail()));
                    assertThrows(SecurityException.class, () -> adapter.read(
                            new com.elogistic.backend.identity.api.staff.StaffRequestContext.Request(
                                    request.requestId(), request.encodedAccess()), org, p -> fail()));
                    Runnable read = () -> adapter.read(request, org, proof -> {
                        var binding = proof.requireCurrent(TransactionSynchronizationManager.getResource(source), org);
                        assertEquals(actor, binding.actorId());
                        assertEquals(com.elogistic.backend.finance.api.CodReconciliationAccess.Action.READ, binding.action());
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                            public int getOrder() { return Integer.MIN_VALUE; }
                            public void beforeCommit(boolean ignored) {
                                switch (mode) {
                                    case "route_drift" -> http.setRequestURI(prefix + "exceptions");
                                    case "key_drift" -> {
                                        http.removeHeader("Idempotency-Key");
                                        http.addHeader("Idempotency-Key", UUID.randomUUID().toString());
                                    }
                                    case "disable_late" -> client.enabled.set(false);
                                    case "revoke_late" -> issuer.append(revoke);
                                }
                            }
                            public void afterCompletion(int status) { rolledBack.set(status == STATUS_ROLLED_BACK); }
                        });
                        return true;
                    });
                    if (mode.equals("revoke_late")) assertThrows(SecurityException.class, read::run);
                    else read.run();
                };
                client.exchange(http, expected == 200 || mode.endsWith("_drift") || mode.equals("disable_late")
                        ? chain : STOP, expected);
                assertEquals(mode.endsWith("_drift") || mode.endsWith("_late"), rolledBack.get(), mode);
                client.enabled.set(true);
            }
            client.verifyOrganizationPosts(actor, realm, org);
            client.verifySettlementPosts(actor, realm, org);
            client.verifyControlPosts(actor, realm, org, false);
            client.verifyControlPosts(actor, realm, org, true);
            client.verifyFreightPosts(actor, realm, org);
        } finally {
            client.enabled.set(true);
            client.exchange(client.post(AUTH + "logout"), STOP, 204);
        }
    }

    private void verifyControlPosts(UUID actor, UUID realm, UUID org, boolean evidence) throws Exception {
        var enabledRoute = evidence ? review : controls;
        var participant = UUID.randomUUID();
        var prefix = "/api/v1/finance-operations/organizations/" + org + "/reconciliation/"
                + (evidence ? "review-evidence/" : "controls/");
        var action = CodCaseAccess.Action.COD_CONTROL_RECORD;
        var key = UUID.randomUUID();
        var caseId = UUID.randomUUID();
        for (var operation : List.of(CodCaseAccess.Operation.CONFIRM, CodCaseAccess.Operation.RECEIPT)) {
            boolean record = operation == CodCaseAccess.Operation.CONFIRM;
            var binding = new CodCaseAccess.Binding(action, operation, org, caseId, 1, key);
            var other = new CodCaseAccess.Binding(action, record ? CodCaseAccess.Operation.RECEIPT
                    : CodCaseAccess.Operation.CONFIRM, org, caseId, 1, key);
            for (String mode : List.of("off", "csrf", "missing_key", "ok", "no_read", "no_case",
                    "wrong_version", "missing_people", "revoke", "disable")) {
                enabledRoute.set(!mode.equals("off"));
                var http = post(prefix + (record ? "record" : "receipt"));
                http.addHeader("Authorization", "Bearer " + access);
                if (!mode.equals("missing_key")) http.addHeader("Idempotency-Key", key.toString());
                if (mode.equals("csrf")) http.removeHeader("X-CSRF-Token");
                if (Set.of("off", "csrf", "missing_key").contains(mode)) {
                    exchange(http, STOP, mode.equals("missing_key") ? 400 : 403);
                    continue;
                }
                var issuer = new IsolatedReconciliationIssuer(source,
                        Map.of(actor, UUID.randomUUID(), participant, UUID.randomUUID()));
                var from = Instant.now().minusSeconds(1);
                var until = from.plusSeconds(120);
                if (!mode.equals("no_read"))
                    issuer.append(new IsolatedReconciliationIssuer.Duty(UUID.randomUUID(), 1, realm, org, actor,
                            from, until, Set.of(IsolatedReconciliationIssuer.Permission.COD_RECONCILIATION_READ), false));
                var id = UUID.randomUUID();
                if (!mode.equals("no_case")) {
                    var assigned = mode.equals("wrong_version")
                            ? new CodCaseAccess.Binding(action, operation, org, caseId, 2, key) : binding;
                    issuer.assignCase(new IsolatedReconciliationIssuer.CaseDuty(realm,
                            new CodCaseAccess.Assignment(actor, id, 1, assigned), from, until, Set.of(participant)));
                }
                var rolledBack = new AtomicBoolean();
                exchange(http, (q, r) -> {
                    var request = services.requests().current();
                    var guard = services.guard();
                    assertThrows(SecurityException.class, () -> {
                        if (evidence) RemittanceIssuerFixture.browserControl(guard, issuer, request, binding, p -> fail());
                        else RemittanceIssuerFixture.browserReviewEvidence(guard, issuer, request, binding, p -> fail());
                    });
                    for (var wrong : List.of(other, new CodCaseAccess.Binding(action, operation, org, caseId, 1, UUID.randomUUID()),
                            new CodCaseAccess.Binding(action, operation, UUID.randomUUID(), caseId, 1, key)))
                        assertThrows(SecurityException.class, () -> {
                            if (evidence) RemittanceIssuerFixture.browserReviewEvidence(guard, issuer, request, wrong, p -> fail());
                            else RemittanceIssuerFixture.browserControl(guard, issuer, request, wrong, p -> fail());
                        });
                    java.util.function.Function<CodCaseAccess, Boolean> work = proof -> {
                        var resource = TransactionSynchronizationManager.getResource(source);
                        assertEquals(actor, proof.requireCurrent(resource, binding).actorId());
                        if (!mode.equals("missing_people")) proof.requireDistinct(resource, binding, List.of(participant));
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                            public int getOrder() { return Integer.MIN_VALUE; }
                            public void beforeCommit(boolean ignored) {
                                if (mode.equals("revoke")) issuer.revokeCase(id, 1);
                                if (mode.equals("disable")) enabledRoute.set(false);
                            }
                            public void afterCompletion(int status) { rolledBack.set(status == STATUS_ROLLED_BACK); }
                        });
                        return true;
                    };
                    if (evidence) RemittanceIssuerFixture.browserReviewEvidence(guard, issuer, request, binding, work);
                    else RemittanceIssuerFixture.browserControl(guard, issuer, request, binding, work);
                }, mode.equals("ok") ? 200 : 403);
                assertEquals(Set.of("revoke", "disable", "missing_people").contains(mode), rolledBack.get(), mode);
            }
        }
        enabledRoute.set(false);
    }

    private void verifyFreightPosts(UUID actor, UUID realm, UUID org) throws Exception {
        UUID obligation = UUID.randomUUID(), shipment = UUID.randomUUID(), key = UUID.randomUUID();
        String path = "/api/v1/finance-operations/freight/" + obligation;
        for (var action : List.of(FreightAdjustmentAccess.Action.APPROVE, FreightAdjustmentAccess.Action.RECEIPT)) {
            var approve = action == FreightAdjustmentAccess.Action.APPROVE;
            var binding = new FreightAdjustmentAccess.Binding(org, shipment, obligation, action, key);
            for (var mode : List.of("off", "no_key", "csrf", "ok", "read_only", "no_read", "wrong_key",
                    "wrong_obligation", "revoke", "disable", "change_key")) {
                freight.set(!mode.equals("off"));
                var http = post(path + (approve ? "/approve" : "/receipt"));
                http.addHeader("Authorization", "Bearer " + access);
                if (!mode.equals("no_key")) http.addHeader("Idempotency-Key", key.toString());
                if (mode.equals("csrf")) http.removeHeader("X-CSRF-Token");
                if (Set.of("off", "csrf", "no_key").contains(mode)) {
                    exchange(http, STOP, mode.equals("no_key") ? 400 : 403);
                    continue;
                }
                var issuer = new IsolatedReconciliationIssuer(source, Map.of(actor, UUID.randomUUID()));
                var id = UUID.randomUUID();
                var rights = EnumSet.allOf(IsolatedReconciliationIssuer.FreightPermission.class);
                if (mode.equals("read_only")) rights.remove(IsolatedReconciliationIssuer.FreightPermission.FREIGHT_ADJUSTMENT_APPROVE);
                if (mode.equals("no_read")) rights.remove(IsolatedReconciliationIssuer.FreightPermission.FREIGHT_ADJUSTMENT_READ);
                var assigned = new FreightAdjustmentAccess.Binding(org, shipment,
                        mode.equals("wrong_obligation") ? UUID.randomUUID() : obligation, action,
                        mode.equals("wrong_key") ? UUID.randomUUID() : key);
                var start = Instant.now().minusSeconds(1);
                issuer.assignFreight(new IsolatedReconciliationIssuer.FreightDuty(realm,
                        new FreightAdjustmentAccess.Assignment(actor, id, 1, assigned), start, start.plusSeconds(120), rights));
                var rollback = new AtomicBoolean();
                exchange(http, (q, r) -> {
                    var req = services.requests().current();
                    var guard = services.guard();
                    var opposite = approve ? FreightAdjustmentAccess.Action.RECEIPT : FreightAdjustmentAccess.Action.APPROVE;
                    assertThrows(SecurityException.class, () -> RemittanceIssuerFixture.browserFreight(
                            guard, issuer, req, obligation, opposite, key, (p, b) -> fail()));
                    assertThrows(SecurityException.class, () -> RemittanceIssuerFixture.browserFreight(
                            guard, issuer, req, org, action, key, (p, b) -> fail()));
                    RemittanceIssuerFixture.browserFreight(guard, issuer, req, obligation, action, key, (proof, bound) -> {
                        assertEquals(binding, bound);
                        assertEquals(actor, proof.requireCurrent(TransactionSynchronizationManager.getResource(source), bound).actorId());
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                            public int getOrder() { return Integer.MIN_VALUE; }
                            public void beforeCommit(boolean ignored) {
                                if (mode.equals("revoke")) issuer.revokeFreight(id, 1);
                                if (mode.equals("disable")) freight.set(false);
                                if (mode.equals("change_key")) {
                                    http.removeHeader("Idempotency-Key");
                                    http.addHeader("Idempotency-Key", UUID.randomUUID().toString());
                                }
                            }
                            public void afterCompletion(int status) { rollback.set(status == STATUS_ROLLED_BACK); }
                        });
                        return true;
                    });
                }, mode.equals("ok") || !approve && mode.equals("read_only") ? 200 : mode.equals("change_key") ? 401 : 403);
                assertEquals(Set.of("revoke", "disable", "change_key").contains(mode), rollback.get(), mode);
            }
        }
        freight.set(false);
    }

    private void verifyOrganizationPosts(UUID actor, UUID realm, UUID org) throws Exception {
        var participant = UUID.randomUUID();
        var operation = new CodSettlementAccess.Operation(org, CodSettlementAccess.Action.READ, null);
        var prefix = "/api/v1/finance-operations/organizations/" + org;
        for (String mode : List.of("preview", "close", "settlement", "disabled_settlement", "no_key", "extra_key",
                "no_close", "no_settlement", "settlement_alias", "query", "csrf", "disable_close",
                "revoke_close", "revoke_settlement", "change_key", "change_route",
                "history", "disabled_history", "history_alias", "history_key", "history_query", "history_csrf",
                "no_history", "disable_history", "revoke_history", "change_history")) {
            boolean historical = mode.contains("history");
            boolean read = mode.equals("preview");
            boolean period = historical || mode.contains("settlement") || Set.of("extra_key", "query", "csrf").contains(mode);
            boolean write = !read && !period;
            preview.set(read);
            close.set(write);
            settlement.set(historical ? mode.equals("disabled_history") : period && !mode.equals("disabled_settlement"));
            history.set(historical ? !mode.equals("disabled_history") : mode.equals("disabled_settlement"));
            var path = historical ? "/settlements/history" : period ? "/settlements/preview" : read ? "/reconciliation/preview" : "/reconciliation/close";
            var key = UUID.randomUUID();
            var http = post(prefix + path + (mode.endsWith("alias") ? "/" : ""));
            http.addHeader("Authorization", "Bearer " + access);
            if (write && !mode.equals("no_key") || mode.equals("extra_key") || mode.equals("history_key")) http.addHeader("Idempotency-Key", key.toString());
            if (mode.equals("query") || mode.equals("history_query")) http.setQueryString("day=1");
            if (mode.equals("csrf") || mode.equals("history_csrf")) http.removeHeader("X-CSRF-Token");
            if (Set.of("no_key", "extra_key", "query", "history_key", "history_query").contains(mode)) {
                exchange(http, STOP, 400);
                continue;
            }
            if (mode.endsWith("csrf") || mode.endsWith("alias") || mode.startsWith("disabled_")) {
                exchange(http, STOP, 403);
                continue;
            }
            var issuer = new IsolatedReconciliationIssuer(source, Map.of(actor, UUID.randomUUID(), participant, UUID.randomUUID()));
            var from = Instant.now().minusSeconds(1);
            var id = UUID.randomUUID();
            var rights = write && !mode.equals("no_close") ? Set.of(IsolatedReconciliationIssuer.Permission.COD_RECONCILIATION_READ,
                    IsolatedReconciliationIssuer.Permission.COD_RECONCILIATION_CLOSE)
                    : Set.of(IsolatedReconciliationIssuer.Permission.COD_RECONCILIATION_READ);
            issuer.append(new IsolatedReconciliationIssuer.Duty(id, 1, realm, org, actor, from, from.plusSeconds(120), rights, false));
            if (period && !mode.equals("no_settlement") && !mode.equals("no_history")) {
                issuer.assignSettlement(new IsolatedReconciliationIssuer.SettlementDuty(realm,
                        new CodSettlementAccess.Assignment(actor, id, 1, operation), from, from.plusSeconds(120),
                        Set.of(IsolatedReconciliationIssuer.SettlementPermission.COD_SETTLEMENT_READ)));
            }
            var adapter = new IsolatedReconciliationRead(services.guard(), issuer);
            var rollback = new AtomicBoolean();
            TransactionSynchronization hook = new TransactionSynchronization() {
                public int getOrder() { return Integer.MIN_VALUE; }
                public void beforeCommit(boolean ignored) {
                    switch (mode) {
                        case "disable_close" -> close.set(false);
                        case "disable_history" -> history.set(false);
                        case "change_history" -> http.setRequestURI(prefix + "/settlements/preview");
                        case "change_route" -> http.setRequestURI(prefix + "/reconciliation/preview");
                        case "change_key" -> {
                            http.removeHeader("Idempotency-Key");
                            http.addHeader("Idempotency-Key", UUID.randomUUID().toString());
                        }
                        case "revoke_settlement", "revoke_history" -> issuer.revokeSettlement(id, 1);
                        case "revoke_close" -> issuer.append(new IsolatedReconciliationIssuer.Duty(
                                id, 2, realm, org, actor, from, from.plusSeconds(120), rights, true));
                    }
                }
                public void afterCompletion(int status) { rollback.set(status == STATUS_ROLLED_BACK); }
            };
            exchange(http, (q,r) -> {
                var request = services.requests().current();
                assertThrows(SecurityException.class, () -> adapter.read(request, org, proof -> fail()));
                assertThrows(SecurityException.class, () -> adapter.close(request, org, UUID.randomUUID(), proof -> fail()));
                assertThrows(SecurityException.class, () -> adapter.settlement(request, UUID.randomUUID(), proof -> fail()));
                if (!period) assertThrows(SecurityException.class, () -> adapter.settlement(request, org, p -> fail()));
                if (!read) assertThrows(SecurityException.class, () -> adapter.preview(request, org, p -> fail()));
                Runnable execute = () -> {
                    if (period) {
                        adapter.settlement(request, org, proof -> {
                            assertEquals(actor, proof.requireCurrent(TransactionSynchronizationManager.getResource(source),
                                    operation).actorId());
                            TransactionSynchronizationManager.registerSynchronization(hook);
                            return true;
                        });
                    } else {
                        java.util.function.Function<CodReconciliationAccess, Boolean> work = proof -> {
                            var resource = TransactionSynchronizationManager.getResource(source);
                            var bound = proof.requireCurrent(resource, org);
                            assertEquals(actor, bound.actorId());
                            assertEquals(write ? CodReconciliationAccess.Action.CLOSE : CodReconciliationAccess.Action.READ, bound.action());
                            if (write) proof.requireDistinct(resource, org, List.of(participant));
                            TransactionSynchronizationManager.registerSynchronization(hook);
                            return true;
                        };
                        if (write) adapter.close(request, org, key, work);
                        else adapter.preview(request, org, work);
                    }
                };
                execute.run();
            }, switch (mode) {
                case "change_key", "change_route", "change_history" -> 401;
                case "disable_close", "no_close", "no_settlement", "revoke_close", "revoke_settlement",
                        "disable_history", "no_history", "revoke_history" -> 403;
                default -> 200;
            });
            assertEquals(mode.startsWith("revoke_") || mode.startsWith("change_") || mode.startsWith("disable_"),
                    rollback.get(), mode);
        }
    }

    private void verifySettlementPosts(UUID actor, UUID realm, UUID org) throws Exception {
        String prefix = "/api/v1/finance-operations/organizations/" + org + "/settlements/";
        var read = IsolatedReconciliationIssuer.SettlementPermission.COD_SETTLEMENT_READ;
        for (var action : CodSettlementAccess.Action.values()) {
            boolean command = action != CodSettlementAccess.Action.READ;
            boolean paying = action == CodSettlementAccess.Action.PAYOUT;
            var write = switch (action) {
                case READ, PREPARE -> IsolatedReconciliationIssuer.SettlementPermission.COD_SETTLEMENT_PREPARE;
                case APPROVE -> IsolatedReconciliationIssuer.SettlementPermission.COD_SETTLEMENT_APPROVE;
                case PAYOUT -> IsolatedReconciliationIssuer.SettlementPermission.COD_PAYOUT_EXECUTE;
            };
            var flag = switch (action) {
                case READ -> receipt;
                case PREPARE -> prepare;
                case APPROVE -> approve;
                case PAYOUT -> payout;
            };
            String path = prefix + (command ? action.name().toLowerCase(java.util.Locale.ROOT) : "receipt");
            var cases = new java.util.ArrayList<>(List.of("valid", "disabled", "no-key", "csrf", "query", "alias",
                    "no-read", "read-only", "change-key", "change-route", "disable", "revoke"));
            if (paying) cases.addAll(List.of("same-person", "unknown", "skip-distinct", "withdraw"));
            for (String mode : cases) {
                for (var other : List.of(receipt, prepare, approve, payout))
                    other.set((other == flag) != mode.equals("disabled"));
                var key = UUID.randomUUID();
                var http = post(path + (mode.equals("alias") ? "/" : ""));
                http.addHeader("Authorization", "Bearer " + access);
                if (!mode.equals("no-key")) http.addHeader("Idempotency-Key", key.toString());
                if (mode.equals("csrf")) http.removeHeader("X-CSRF-Token");
                if (mode.equals("query")) http.setQueryString("extra=1");
                if (Set.of("no-key", "query", "alias", "disabled", "csrf").contains(mode)) {
                    exchange(http, STOP, Set.of("no-key", "query").contains(mode) ? 400 : 403);
                    continue;
                }
                var approver = UUID.randomUUID();
                var person = UUID.randomUUID();
                var issuer = new IsolatedReconciliationIssuer(source, Map.of(actor, person,
                        approver, mode.equals("same-person") ? person : UUID.randomUUID()));
                var adapter = new IsolatedReconciliationRead(services.guard(), issuer);
                var id = UUID.randomUUID();
                var from = Instant.now().minusSeconds(1);
                var op = new CodSettlementAccess.Operation(org, action, command ? key : null);
                var permissions = mode.equals("no-read") ? Set.of(write)
                        : command && !mode.equals("read-only") ? Set.of(read, write) : Set.of(read);
                issuer.assignSettlement(new IsolatedReconciliationIssuer.SettlementDuty(realm,
                        new CodSettlementAccess.Assignment(actor, id, 1, op), from, from.plusSeconds(120), permissions));
                var rollback = new AtomicBoolean();
                exchange(http, (q, r) -> {
                    var request = services.requests().current();
                    var prepareOp = new CodSettlementAccess.Operation(org, CodSettlementAccess.Action.PREPARE, key);
                    if (action != CodSettlementAccess.Action.PREPARE)
                        assertThrows(SecurityException.class, () -> adapter.prepare(request, prepareOp, p -> fail()));
                    if (action != CodSettlementAccess.Action.APPROVE)
                        assertThrows(SecurityException.class, () -> adapter.approve(request,
                                new CodSettlementAccess.Operation(org, CodSettlementAccess.Action.APPROVE, key), p -> fail()));
                    if (!paying) assertThrows(SecurityException.class, () -> adapter.payout(request,
                            new CodSettlementAccess.Operation(org, CodSettlementAccess.Action.PAYOUT, key), p -> fail()));
                    if (command) {
                        assertThrows(SecurityException.class, () -> adapter.settlement(request, org, p -> fail()));
                        java.util.function.Consumer<CodSettlementAccess.Operation> rejected = wrong -> {
                            switch (action) {
                                case APPROVE -> adapter.approve(request, wrong, p -> fail());
                                case PAYOUT -> adapter.payout(request, wrong, p -> fail());
                                default -> adapter.prepare(request, wrong, p -> fail());
                            }
                        };
                        assertThrows(SecurityException.class, () -> rejected.accept(
                                new CodSettlementAccess.Operation(org, action, UUID.randomUUID())));
                        assertThrows(SecurityException.class, () -> rejected.accept(
                                new CodSettlementAccess.Operation(UUID.randomUUID(), action, key)));
                        assertThrows(SecurityException.class, () -> rejected.accept(
                                new CodSettlementAccess.Operation(org, CodSettlementAccess.Action.READ, null)));
                    }
                    java.util.function.Function<CodSettlementAccess, Boolean> work = proof -> {
                        var resource = TransactionSynchronizationManager.getResource(source);
                        assertEquals(actor, proof.requireCurrent(resource, op).actorId());
                        if (paying && !mode.equals("skip-distinct"))
                            proof.requireDistinct(resource, op, mode.equals("unknown") ? UUID.randomUUID() : approver);
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                            public int getOrder() { return Integer.MIN_VALUE; }
                            public void beforeCommit(boolean ignored) {
                                switch (mode) {
                                    case "disable" -> flag.set(false);
                                    case "withdraw" -> issuer.withdrawPerson(approver);
                                    case "revoke" -> issuer.revokeSettlement(id, 1);
                                    case "change-route" -> http.setRequestURI(prefix + "history");
                                    case "change-key" -> {
                                        http.removeHeader("Idempotency-Key");
                                        http.addHeader("Idempotency-Key", UUID.randomUUID().toString());
                                    }
                                }
                            }
                            public void afterCompletion(int status) { rollback.set(status == STATUS_ROLLED_BACK); }
                        });
                        return true;
                    };
                    switch (action) {
                        case READ -> adapter.settlement(request, org, work);
                        case PREPARE -> adapter.prepare(request, op, work);
                        case APPROVE -> adapter.approve(request, op, work);
                        case PAYOUT -> adapter.payout(request, op, work);
                    }
                }, switch (mode) {
                    case "change-key", "change-route" -> 401;
                    case "no-read", "revoke", "disable", "same-person", "unknown", "withdraw", "skip-distinct" -> 403;
                    case "read-only" -> command ? 403 : 200;
                    default -> 200;
                });
                assertEquals(Set.of("disable", "revoke", "change-key", "change-route", "withdraw", "skip-distinct")
                        .contains(mode), rollback.get(), action + " " + mode);
            }
        }
    }

    private void signIn(String endpoint, byte[] body, UUID actor) throws Exception {
        var request = post(AUTH + endpoint);
        if (body != null) request.setContent(body);
        var result = JSON.readTree(exchange(request, STOP, 200).getContentAsByteArray());
        assertEquals(actor.toString(), result.get("accountId").asString());
        access = result.get("accessToken").asString();
        for (var path : List.of(AUTH + "me", "/api/v1/finance-operations/charges")) {
            var get = request("GET", path);
            get.addHeader("Authorization", "Bearer " + access);
            exchange(get, STOP, 403);
        }
    }

    private void read(UUID station, UUID cashier, boolean withdraw) throws Exception {
        String path = "/api/v1/finance-operations/sites/" + station + "/remittances/journal";
        var http = post(path);
        http.addHeader("Authorization", "Bearer " + access);
        http.setContent(JSON.writeValueAsBytes(Map.of("filter", "ALL", "limit", 20)));
        var entered = new AtomicBoolean();
        var committed = new AtomicBoolean();
        var rolledBack = new AtomicBoolean();
        exchange(http, (q, r) -> {
            var request = services.requests().current();
            for (var action : List.of(Action.COUNT, Action.CLOSE))
                assertThrows(SecurityException.class, () -> workflow.cashier(request.encodedAccess(),
                        request.requestId(), station, action, (a, p) -> fail("Journal cannot mutate")));
            assertThrows(SecurityException.class, () -> workflow.cashier(request.encodedAccess(),
                    request.requestId(), UUID.randomUUID(), Action.CASHIER_HISTORY, (a, p) -> fail("Wrong site")));
            workflow.cashier(request.encodedAccess(), request.requestId(), station, Action.CASHIER_HISTORY,
                    (actor, proof) -> {
                        assertEquals(cashier, actor);
                        Action.CASHIER_HISTORY.requireScope(TransactionSynchronizationManager.getResource(source),
                                proof, actor, station);
                        entered.set(true);
                        if (withdraw) TransactionSynchronizationManager.registerSynchronization(
                                new TransactionSynchronization() {
                                    @Override public int getOrder() { return Integer.MIN_VALUE; }
                                    @Override public void beforeCommit(boolean readOnly) { enabled.set(false); }
                                    @Override public void afterCompletion(int status) {
                                        rolledBack.set(status == STATUS_ROLLED_BACK);
                                    }
                                });
                        return null;
                    });
            committed.set(true);
        }, withdraw ? 403 : 200);
        assertTrue(entered.get());
        assertEquals(withdraw, rolledBack.get());
        assertEquals(!withdraw, committed.get());
        if (withdraw) exchange(http, STOP, 403);
    }

    private MockHttpServletRequest request(String method, String path) {
        var request = new MockHttpServletRequest(method, path);
        request.setSecure(true);
        request.addHeader("Origin", ORIGIN);
        request.setCookies(cookies.entrySet().stream().map(e -> new Cookie(e.getKey(), e.getValue()))
                .toArray(Cookie[]::new));
        return request;
    }

    private MockHttpServletRequest post(String path) throws Exception {
        var challenge = exchange(request("GET", AUTH + "csrf"), STOP, 200);
        var post = request("POST", path);
        post.setContentType("application/json");
        post.addHeader("X-CSRF-Token", JSON.readTree(challenge.getContentAsByteArray()).get("csrfToken").asString());
        return post;
    }

    private MockHttpServletResponse exchange(MockHttpServletRequest request, FilterChain chain, int expected)
            throws Exception {
        var response = new MockHttpServletResponse();
        services.guard().doFilter(request, response, chain);
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertEquals(expected, response.getStatus(), request.getRequestURI());
        for (var header : response.getHeaders("Set-Cookie")) {
            var pair = header.split(";", 2)[0].split("=", 2);
            cookies.put(pair[0], pair[1]);
        }
        return response;
    }
}
