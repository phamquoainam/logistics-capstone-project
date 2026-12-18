package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementPreview;
import com.elogistic.backend.finance.api.CodSettlementPreview.Summary;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Controller contract only. No Identity filter, committed receipts or payout. */
class SettlementPreviewHttpTests {
    private final UUID org = randomUUID(), period = randomUUID();
    private final LocalDate day = LocalDate.of(2026,12,17);
    private final String digest = "ab".repeat(32);
    private final String origin = "https://localhost";
    private final String path = "/api/v1/finance-operations/organizations/" + org + "/settlements/preview";
    private final StaffRequestContext.Request session = new StaffRequestContext.Request(randomUUID(), "test-session");
    private final CodSettlementAccess access = mock(CodSettlementAccess.class);
    private final CodSettlementPreview source = mock(CodSettlementPreview.class);
    private final MockEnvironment env = new MockEnvironment()
            .withProperty("identity.finance-charges.environment", "TEST")
            .withProperty("identity.finance-charges.enabled", "true")
            .withProperty("shipping.pilot.environment", "TEST")
            .withProperty("customer.rollout", "SANDBOX")
            .withProperty("customer.security.origin",origin);
    private boolean revoke;

    private MockMvc servlet() {
        var admission = new SettlementPreviewHttp.ReadAdmission() {
            public <T> T read(StaffRequestContext.Request request, CodSettlementAccess.Operation operation,
                              Function<CodSettlementAccess,T> work) {
                assertSame(session, request);
                assertEquals(new CodSettlementAccess.Operation(org, CodSettlementAccess.Action.READ, null),operation);
                T result = work.apply(access);
                if (revoke) throw new SecurityException("private actor");
                return result;
            }
        };
        return MockMvcBuilders.standaloneSetup(new SettlementPreviewHttp(() -> session, admission, source, env)).build();
    }

    private MockHttpServletRequestBuilder request() {
        return post(path).secure(true).contentType("application/json").header("Origin",origin)
                .header("X-CSRF-Token","test").header("Authorization","Bearer test-session")
                .content("{\"businessDate\":\"2026-12-17\"}");
    }

    @Test void disabledUnlessExplicitlyConfiguredInSandboxTest() {
        var gate = SettlementPreviewHttp.class.getAnnotation(ConditionalOnProperty.class);
        assertArrayEquals(new String[]{"finance.settlement.preview.enabled"}, gate.name());
        assertEquals("true",gate.havingValue());
        assertFalse(gate.matchIfMissing());
        env.setProperty("shipping.pilot.environment","OTHER");
        assertThrows(IllegalStateException.class,this::servlet);
        env.setProperty("shipping.pilot.environment","TEST");
        env.setProperty("customer.rollout","OTHER");
        assertThrows(IllegalStateException.class,this::servlet);
        verifyNoInteractions(source);
    }

    @Test void returnsOnlyServerTotalsAndExactStringsEvenForNegativeNet() throws Exception {
        var mvc = servlet();
        for (long deduction : new long[]{0,53000,Long.MAX_VALUE}) {
            int count = deduction == 0 ? 0 : 1;
            var value = new Summary(org,period,day,2,count,53000,deduction,digest);
            assertFalse(value.toString().contains(digest));
            when(source.summarize(access,org,day)).thenReturn(value);
            mvc.perform(request()).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                    .andExpect(content().json("""
                      {"periodId":"%s","businessDate":"2026-12-17","shipmentCount":2,"deductionCount":%d,
                       "grossVnd":"53000","deductionsVnd":"%d","netVnd":"%d","sourceDigest":"%s"}
                      """.formatted(period,count,deduction,53000-deduction,digest), JsonCompareMode.STRICT));
        }
        verify(source,times(3)).summarize(access,org,day);
    }

    @Test void rejectsClientMoneyKeysInvalidDaysAndDuplicateInputBeforeLookup() throws Exception {
        var mvc = servlet();
        for (String bad : new String[]{"{}", "{\"businessDate\":\"2026-02-29\"}",
                "{\"businessDate\":\"2026-12-17\",\"grossVnd\":1}",
                "{\"businessDate\":\"2026-12-17\",\"businessDate\":\"2026-12-18\"}"})
            mvc.perform(request().content(bad)).andExpect(status().isBadRequest());
        mvc.perform(request().queryParam("amount","1")).andExpect(status().isBadRequest());
        mvc.perform(request().header("Idempotency-Key",randomUUID())).andExpect(status().isBadRequest());
        verifyNoInteractions(source);
    }

    @Test void requiresOriginalSessionAndWithholdsAllTotalsOnLateDenial() throws Exception {
        var mvc = servlet();
        mvc.perform(request().secure(false)).andExpect(status().isForbidden());
        mvc.perform(request().header("Authorization","Bearer other")).andExpect(status().isForbidden());
        mvc.perform(request().header("Origin","https://other")).andExpect(status().isForbidden());
        mvc.perform(request().header("X-CSRF-Token","other")).andExpect(status().isForbidden());
        verifyNoInteractions(source);
        when(source.summarize(access,org,day)).thenReturn(new Summary(org,period,day,1,0,1,0,digest));
        revoke = true;
        mvc.perform(request()).andExpect(status().isForbidden()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().json("{\"code\":\"ACCESS_DENIED\"}", JsonCompareMode.STRICT));
    }

    @Test void stopsOnWrongScopeWrongDayOrMissingSourceWithoutDisclosure() throws Exception {
        var mvc = servlet();
        when(source.summarize(access,org,day)).thenReturn(new Summary(randomUUID(),period,day,1,0,1,0,digest))
                .thenReturn(new Summary(org,period,day.plusDays(1),1,0,1,0,digest)).thenReturn(null)
                .thenThrow(new IllegalStateException("private source"));
        for (int i=0; i<4; i++)
            mvc.perform(request()).andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Cache-Control","no-store"))
                    .andExpect(content().json("{\"code\":\"SETTLEMENT_PREVIEW_UNAVAILABLE\"}", JsonCompareMode.STRICT));
        assertThrows(IllegalArgumentException.class,() -> new Summary(org,period,day,1,0,1,1,digest));
        assertThrows(IllegalArgumentException.class,() -> new Summary(org,period,day,1,1,1,0,digest));
    }
}
