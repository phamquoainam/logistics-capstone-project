package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationReceipts;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Original;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Receipt;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Transport fixtures only. No financial events, real filter chain or browser acceptance. */
class ReconciliationReceiptHttpTests {
    private final UUID organization = randomUUID(), key = randomUUID();
    private final LocalDate day = LocalDate.of(2026,12,17);
    private final String digest = "ad".repeat(32);
    private final String body = "{\"businessDate\":\"" + day + "\",\"snapshotDigest\":\"" + digest + "\"}";
    private final String origin = "https://localhost";
    private final String path = "/api/v1/finance-operations/organizations/" + organization + "/reconciliation/receipt";
    private final StaffRequestContext.Request session = new StaffRequestContext.Request(randomUUID(), "session-test");
    private final CodReconciliationReceipts receipts = mock(CodReconciliationReceipts.class);
    private final CodReconciliationAccess access = mock(CodReconciliationAccess.class);
    private final Original original = new Original(organization, day, key, digest);
    private final MockEnvironment env = new MockEnvironment()
            .withProperty("identity.finance-charges.environment", "TEST")
            .withProperty("identity.finance-charges.enabled", "true")
            .withProperty("shipping.pilot.environment", "TEST")
            .withProperty("customer.rollout", "SANDBOX")
            .withProperty("customer.security.origin",origin);
    private boolean revoked;

    private ReconciliationReceiptHttp transport() {
        return new ReconciliationReceiptHttp(() -> session, (current, org, work) -> {
            assertSame(session, current);
            assertEquals(organization, org);
            var receipt = work.apply(access);
            if (revoked) throw new SecurityException("private");
            return receipt;
        }, receipts, env);
    }

    private MockHttpServletRequestBuilder request() {
        return post(path).secure(true).contentType("application/json").header("Origin",origin)
                .header("X-CSRF-Token","test").header("Authorization","Bearer session-test")
                .header("Idempotency-Key",key.toString()).content(body);
    }

    @Test void readsOriginalReceiptWithoutExposingAuthorityOrRoundingMoney() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(transport()).build();
        var period = randomUUID();
        when(receipts.lookup(access,original)).thenReturn(
                new Receipt(period,day,Instant.parse("2026-12-18T00:00:00Z"),12,Long.MAX_VALUE));
        mvc.perform(request()).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().json("""
                    {"periodId":"%s","businessDate":"2026-12-17","closedAt":"2026-12-18T00:00:00Z",
                    "lineCount":12,"matchedVnd":"9223372036854775807"}
                    """.formatted(period), org.springframework.test.json.JsonCompareMode.STRICT));
        verify(receipts).lookup(access,original);
    }

    @Test void blocksAmbiguousSelectorsAndCallerSuppliedAuthorityBeforeLookup() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(transport()).build();
        for (var invalid : new String[]{body + "{}", body.replace("12-17","02-31"),
                body.replace(digest,digest.toUpperCase(java.util.Locale.ROOT)),
                body.replace("{","{\"actor\":\"R24\","), body.replace("{","{\"businessDate\":null,"), "{}"})
            mvc.perform(request().content(invalid)).andExpect(status().isBadRequest());
        mvc.perform(request().queryParam("key","private")).andExpect(status().isBadRequest());
        mvc.perform(request().header("Idempotency-Key",randomUUID())).andExpect(status().isBadRequest());
        mvc.perform(request().secure(false)).andExpect(status().isForbidden());
        mvc.perform(request().header("X-CSRF-Token","other")).andExpect(status().isForbidden());
        mvc.perform(request().header("Origin","https://other.invalid")).andExpect(status().isForbidden());
        mvc.perform(request().header("Authorization","Bearer other")).andExpect(status().isForbidden());
        verifyNoInteractions(receipts);
    }

    @Test void discardsLateRevokedResultAndDistinguishesConflictFromUncertainty() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(transport()).build();
        when(receipts.lookup(access,original)).thenThrow(new CodReconciliationReceipts.Unavailable())
                .thenThrow(new CodReconciliationReceipts.Conflict())
                .thenReturn(new Receipt(randomUUID(),day.minusDays(1),Instant.now(),1,0))
                .thenReturn(new Receipt(randomUUID(),day,Instant.now(),1,0));
        for (int code : new int[]{503,409,503,403}) {
            revoked = code == 403;
            var json = mvc.perform(request()).andExpect(status().is(code))
                    .andExpect(header().string("Cache-Control","no-store"))
                    .andReturn().getResponse().getContentAsString();
            assertTrue(json.matches("[{]\"code\":\"[A-Z_]+\"[}]"));
        }
    }

    @Test void requiresExplicitOptInAndSandbox() {
        var gate = ReconciliationReceiptHttp.class.getAnnotation(
                org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class);
        assertFalse(gate.matchIfMissing());
        assertEquals("true",gate.havingValue());
        env.setProperty("identity.finance-charges.environment","OTHER");
        assertThrows(IllegalStateException.class,this::transport);
    }
}
