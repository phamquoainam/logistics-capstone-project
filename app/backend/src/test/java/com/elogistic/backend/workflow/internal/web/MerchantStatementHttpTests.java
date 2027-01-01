package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.api.MerchantStatementReads;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.orders.api.BusinessPreparations;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Set;
import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Controller transport only. The real customer filter, CSRF and locked Finance source need separate verification. */
class MerchantStatementHttpTests {
    private static final String ORIGIN = "https://customer.invalid";
    private static final String DATE = "{\"businessDate\":\"2026-12-01\"}";
    private final UUID org = randomUUID(), id = randomUUID();
    private final String path = "/api/v1/customer/organizations/" + org + "/cod-statements/";
    private final String detail = "{\"settlementId\":\"" + id + "\"}";
    private final BusinessPreparationHttp admission = mock(BusinessPreparationHttp.class);
    private final BusinessWorkspaces.Scope scope = mock(BusinessWorkspaces.Scope.class);
    private final MerchantStatementReads finance = mock(MerchantStatementReads.class);
    private final MerchantCodStatement row = new MerchantCodStatement(org, id, LocalDate.of(2026, 12, 1),
            List.of(new MerchantCodStatement.Shipment(randomUUID(), 53_000)),
            List.of(new MerchantCodStatement.Deduction(randomUUID(), 3_000)),
            53_000, 3_000, 50_000, MerchantCodStatement.Payment.AWAITING_RESULT);

    private MockMvc servlet() {
        var session = mock(BusinessPreparations.Access.class);
        when(session.scope()).thenReturn(scope);
        when(scope.context()).thenReturn(new BusinessWorkspaces.Context(org, "Test", randomUUID(), "OWNER",
                List.of("cod.statement.read"), 1));
        when(scope.permits("cod.statement.read", null)).thenReturn(true);
        when(admission.execute(eq(org.toString()), any())).thenAnswer(invocation ->
                invocation.<Function<BusinessPreparations.Access, ?>>getArgument(1).apply(session));
        return MockMvcBuilders.standaloneSetup(new MerchantStatementHttp(admission, finance, ORIGIN, "TEST", "SANDBOX"))
                .setControllerAdvice(new OnboardingHttpErrors()).build();
    }

    private MockHttpServletRequestBuilder request(String action, String body) {
        return post(path + action).contentType("application/json").secure(true).header("Origin", ORIGIN).content(body);
    }

    @Test void shipmentRequiresBothCurrentScopesAndExactDocument() throws Exception {
        var http = servlet();
        var body = "{\"shipment\":\"" + id + "\"}";
        http.perform(request("shipment", body)).andExpect(status().isNotFound());
        verifyNoInteractions(finance);
        when(scope.permits("shipment.draft.read", null)).thenReturn(true);
        http.perform(request("shipment", body)).andExpect(status().isNotFound());
        verifyNoInteractions(finance);
        when(scope.permits("shipment.finance.read", null)).thenReturn(true);
        var held = new MerchantStatementReads.Progress(org, id, "345678", true, true,
                MerchantStatementReads.Reconciliation.HOLD, null, null, null);
        when(finance.shipment(any(), any())).thenReturn(Optional.of(held));
        http.perform(request("shipment", body)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.reconciliation").value("HOLD"))
                .andExpect(jsonPath("$.amountVnd").value("345678"))
                .andExpect(jsonPath("$.settlement").doesNotExist())
                .andExpect(jsonPath("$.sourceDigest").doesNotExist());
        http.perform(request("shipment", body.replace(id.toString(),randomUUID().toString())))
                .andExpect(status().isNotFound());
        when(scope.permits("shipment.finance.read", null)).thenReturn(true,false);
        http.perform(request("shipment", body)).andExpect(status().isNotFound());
        when(scope.permits("shipment.finance.read", null)).thenReturn(true);
        when(scope.permits("cod.statement.read", null)).thenReturn(false);
        http.perform(request("shipment", body)).andExpect(status().isNotFound());
    }

    @Test void limitsRegistrationToExplicitTestAndSandbox() {
        var property = MerchantStatementHttp.class.getAnnotation(ConditionalOnProperty.class);
        assertArrayEquals(new String[]{"finance.merchant-statements.enabled"}, property.name());
        assertEquals("true", property.havingValue());
        assertFalse(property.matchIfMissing());
        assertThrows(IllegalStateException.class, () ->
                new MerchantStatementHttp(admission, finance, ORIGIN, "LOCAL", "SANDBOX"));
        assertThrows(IllegalStateException.class, () ->
                new MerchantStatementHttp(admission, finance, ORIGIN, "TEST", "DISABLED"));
    }

    @Test void omitsFinancialLinesOnListAndReturnsOnlyExactReferencesOnDetail() throws Exception {
        var http = servlet();
        when(finance.onDate(any(), eq(row.businessDate()))).thenReturn(Optional.of(row));
        when(finance.detail(any(), eq(id))).thenReturn(Optional.of(row));
        http.perform(request("list", DATE)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$[0].netVnd").value("50000"))
                .andExpect(jsonPath("$[0].shipments").doesNotExist())
                .andExpect(jsonPath("$..sourceDigest").doesNotExist())
                .andExpect(jsonPath("$[0].settlement").value(id.toString()));
        http.perform(request("detail", detail)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.summary.payment").value("AWAITING_RESULT"))
                .andExpect(jsonPath("$..sourceDigest").doesNotExist())
                .andExpect(jsonPath("$.shipments[0].amountVnd").value("53000"))
                .andExpect(jsonPath("$.deductions[0].reference").value(row.deductions().getFirst().charge().toString()))
                .andExpect(jsonPath("$.summary.actor").doesNotExist());
    }

    @Test void rejectsQueryWrongOriginDuplicateAndTrailingInputBeforeAdmission() throws Exception {
        var http = servlet();
        for (String bad : List.of("{}", DATE + "{}", DATE.replace("12-01", "02-30"), DATE.replace("}", ",\"businessDate\":\"2026-12-01\"}"),
                DATE.replace("}", ",\"role\":\"OWNER\"}"), " ".repeat(513) + DATE)) {
            http.perform(request("list", bad)).andExpect(status().isBadRequest());
        }
        http.perform(request("detail", detail).queryParam("role", "OWNER")).andExpect(status().isBadRequest());
        http.perform(request("detail", detail).secure(false)).andExpect(status().isForbidden());
        http.perform(request("list", DATE).header("Origin", "https://another.invalid")).andExpect(status().isForbidden());
        verifyNoInteractions(admission, finance);
    }

    @Test void hidesSubstitutedDocumentAndDoesNotLeakFailureDetails() throws Exception {
        var http = servlet();
        when(finance.detail(any(), any())).thenReturn(Optional.of(row));
        http.perform(request("detail", detail.replace(id.toString(), randomUUID().toString())))
                .andExpect(status().isNotFound()).andExpect(header().string("Cache-Control", "no-store"));
        when(finance.onDate(any(), any())).thenReturn(Optional.of(row));
        http.perform(request("list", DATE.replace("12-01", "12-02"))).andExpect(status().isNotFound());
        when(finance.detail(any(), any())).thenThrow(new IllegalStateException(id.toString()));
        var result = http.perform(request("detail", detail)).andExpect(status().isServiceUnavailable()).andReturn();
        assertFalse(result.getResponse().getContentAsString().contains(id.toString()));
    }

    @Test void distinguishesAbsenceFromUnavailableAndExpiresScopedReader() throws Exception {
        var http = servlet();
        when(finance.onDate(any(), any())).thenReturn(Optional.empty());
        http.perform(request("list", DATE)).andExpect(status().isOk()).andExpect(content().json("[]"));
        when(finance.onDate(any(), any())).thenThrow(new IllegalStateException("private lookup " + id));
        var unavailable = http.perform(request("list", DATE)).andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE")).andReturn();
        assertFalse(unavailable.getResponse().getContentAsString().contains(id.toString()));
        var escaped = new java.util.concurrent.atomic.AtomicReference<MerchantStatementReads.Access>();
        when(finance.detail(any(), eq(id))).thenAnswer(call -> {
            MerchantStatementReads.Access access = call.getArgument(0);
            assertEquals(org, access.requireOrganization());
            escaped.set(access);
            CompletableFuture.runAsync(() -> assertThrows(SecurityException.class, access::requireOrganization)).join();
            return Optional.of(row);
        });
        http.perform(request("detail", detail)).andExpect(status().isOk());
        assertThrows(SecurityException.class, escaped.get()::requireOrganization);
        when(scope.permits("cod.statement.read", null)).thenReturn(false);
        http.perform(request("detail", detail)).andExpect(status().isNotFound());
        verify(finance, times(1)).detail(any(), any());
    }

    @Test void historyRequiresAllThreeOrganizationWideScopesAndRejectsSubstitution() throws Exception {
        var http = servlet();
        String page = "{\"page\":\"0\"}";
        http.perform(request("history", page)).andExpect(status().isNotFound());
        when(scope.permits("shipment.draft.read", null)).thenReturn(true);
        http.perform(request("history", page)).andExpect(status().isNotFound());
        verifyNoInteractions(finance);
        when(scope.permits("shipment.finance.read", null)).thenReturn(true);
        var totals = new MerchantStatementReads.Totals("0","0","0","0","0","0","0");
        when(finance.history(any(), eq(0))).thenReturn(new MerchantStatementReads.History(org, totals, 0, 0, List.of(), null),
                new MerchantStatementReads.History(randomUUID(), totals, 0, 0, List.of(), null));
        http.perform(request("history", page)).andExpect(status().isOk()).andExpect(jsonPath("$.totals.heldVnd").value("0"));
        http.perform(request("history", page)).andExpect(status().isNotFound());
    }

    @Test void personalAdmitsVerifiedSubjectOnlyAndRejectsOrganizationOrAnotherAccount() throws Exception {
        var requests = mock(CustomerRequestContext.class);
        var customer = mock(CustomerAdmission.class);
        var account = randomUUID();
        var requestId = randomUUID();
        var subject = new CustomerAdmission.Subject(account,"Test","test@example.invalid",1,true);
        var context = new CustomerAdmission.Context(requestId, randomUUID(), subject, Map.of(account, subject));
        when(requests.current()).thenReturn(new CustomerRequestContext.Request(requestId,"test-access"));
        when(customer.execute(eq("test-access"),eq(requestId),eq(Set.of()),any())).thenAnswer(call ->
                call.<Function<CustomerAdmission.Context, ?>>getArgument(3).apply(context));
        var input = new MerchantStatementHttp(admission, finance, ORIGIN, "TEST", "SANDBOX");
        var http = MockMvcBuilders.standaloneSetup(new PersonalStatementHttp(customer, requests, finance, input))
                .setControllerAdvice(new OnboardingHttpErrors()).build();
        String path = "/api/v1/customer/cod-statements/";
        Function<String, MockHttpServletRequestBuilder> lookup = body -> post(path + "detail")
                .contentType("application/json").secure(true).header("Origin", ORIGIN).content(body);
        http.perform(lookup.apply(detail.replace("}", ",\"account\":\"" + account + "\"}"))).andExpect(status().isBadRequest());
        http.perform(lookup.apply(detail).queryParam("organization", org.toString())).andExpect(status().isBadRequest());
        http.perform(lookup.apply(detail).secure(false)).andExpect(status().isForbidden());
        verifyNoInteractions(admission, customer, finance);
        when(finance.detail(any(),eq(id))).thenAnswer(call -> {
            var access = call.<MerchantStatementReads.Personal>getArgument(0);
            assertEquals(account, access.requireAccount());
            assertThrows(SecurityException.class, access::requireOrganization);
            return Optional.of(row.forAccount(account));
        }).thenReturn(Optional.of(row), Optional.of(row.forAccount(randomUUID())));
        var success = http.perform(lookup.apply(detail)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.summary.netVnd").value("50000"))
                .andExpect(jsonPath("$.summary.organization").doesNotExist()).andReturn();
        assertFalse(success.getResponse().getContentAsString().contains(account.toString()));
        http.perform(lookup.apply(detail)).andExpect(status().isNotFound());
        http.perform(lookup.apply(detail)).andExpect(status().isNotFound());
        var totals = new MerchantStatementReads.Totals("0","0","0","0","0","0","0");
        when(finance.history(any(), eq(0))).thenReturn(new MerchantStatementReads.History(null, totals, 0, 0, List.of(), account),
                new MerchantStatementReads.History(null, totals, 0, 0, List.of(), randomUUID()));
        var history = post(path + "history").contentType("application/json").secure(true)
                .header("Origin", ORIGIN).content("{\"page\":\"0\"}");
        http.perform(history).andExpect(status().isOk()).andExpect(jsonPath("$.account").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.organization").hasJsonPath());
        http.perform(history).andExpect(status().isNotFound());
        when(finance.shipment(any(), eq(id))).thenReturn(Optional.of(new MerchantStatementReads.Progress(null, id,
                "1000", false, false, MerchantStatementReads.Reconciliation.CANCELLED, null, null, null, account)),
                Optional.of(new MerchantStatementReads.Progress(null, id, "1000", false, false, null, null, null, null, randomUUID())));
        var shipment = post(path + "shipment").contentType("application/json").secure(true)
                .header("Origin", ORIGIN).content("{\"shipment\":\"" + id + "\"}");
        http.perform(shipment).andExpect(status().isOk()).andExpect(jsonPath("$.account").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.reconciliation").value("CANCELLED"));
        http.perform(shipment).andExpect(status().isNotFound());
        var unverified = new CustomerAdmission.Subject(account,"Test",null,1,false);
        var revoked = new CustomerAdmission.Context(requestId,randomUUID(),unverified,Map.of(account,unverified));
        doAnswer(call -> call.<Function<CustomerAdmission.Context, ?>>getArgument(3).apply(revoked))
                .when(customer).execute(eq("test-access"),eq(requestId),eq(Set.of()),any());
        http.perform(lookup.apply(detail)).andExpect(status().isNotFound());
        verify(finance,times(3)).detail(any(),eq(id));
        verify(customer,never()).meaningfulAction(any());
        verifyNoInteractions(admission);
    }
}
