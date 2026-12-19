package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementPreview;
import com.elogistic.backend.finance.api.CodSettlementHistory;
import com.elogistic.backend.finance.api.CodSettlementReceipts;
import com.elogistic.backend.finance.api.CodSettlementPreparation;
import com.elogistic.backend.finance.api.CodSettlementApproval;
import com.elogistic.backend.finance.api.CodSettlementPayout;
import com.elogistic.backend.finance.api.CodSettlementAccess.Action;
import com.elogistic.backend.finance.api.CodSettlementAccess.Operation;
import com.elogistic.backend.finance.api.MerchantCodStatement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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
    private final CodSettlementHistory history = mock(CodSettlementHistory.class);
    private final CodSettlementReceipts receipts=mock(CodSettlementReceipts.class);
    private final MockEnvironment env = new MockEnvironment()
            .withProperty("identity.finance-charges.environment", "TEST")
            .withProperty("identity.finance-charges.enabled", "true")
            .withProperty("shipping.pilot.environment", "TEST")
            .withProperty("customer.rollout", "SANDBOX")
            .withProperty("customer.security.origin",origin);
    private boolean revoke;

    private SettlementReadBinding readBinding() {
        return new SettlementReadBinding() {
            public <T> T readOrganization(StaffRequestContext.Request request, UUID organization,
                                          Function<CodSettlementAccess,T> work) {
                assertSame(session, request);
                assertEquals(org, organization);
                T result = work.apply(access);
                if (revoke) throw new SecurityException("private actor");
                return result;
            }
        };
    }

    @Test void isolatedSettlementReadCannotDowngradeAKeyedCommand() {
        SettlementPreviewHttp.ReadAdmission binding = readBinding();
        var read = new Operation(org, Action.READ, null);
        assertSame(access, binding.read(session, read, a -> a));
        for (var action : List.of(Action.PREPARE, Action.APPROVE, Action.PAYOUT)) {
            var write = new Operation(org, action, randomUUID());
            assertThrows(SecurityException.class, () -> binding.read(session, write, a -> fail()));
        }
        assertThrows(SecurityException.class, () -> binding.read(null, read, a -> fail()));
        assertThrows(SecurityException.class, () -> binding.read(session, null, a -> fail()));
        assertThrows(SecurityException.class, () -> binding.read(session, read, null));
        revoke = true;
        assertThrows(SecurityException.class, () -> binding.read(session, read, a -> a));
    }

    private MockMvc servlet() {
        var admission = readBinding();
        return MockMvcBuilders.standaloneSetup(new SettlementPreviewHttp(() -> session, admission, source, env),
                new SettlementHistoryHttp(() -> session, admission, history, env),
                new SettlementReceiptHttp(() -> session, admission, receipts, env)).build();
    }

    private MockHttpServletRequestBuilder request() {
        return request(path);
    }

    private MockHttpServletRequestBuilder request(String endpoint) {
        return post(endpoint).secure(true).contentType("application/json").header("Origin",origin)
                .header("X-CSRF-Token","test").header("Authorization","Bearer test-session")
                .content("{\"businessDate\":\"2026-12-17\"}");
    }

    private final String historyPath=path.replace("/preview","/history");
    private final UUID shipment=randomUUID(),settlement=randomUUID(),charge=randomUUID(),approval=randomUUID(),event=randomUUID();

    private CodSettlementHistory.History prepared(UUID owner, LocalDate date) {
        return new CodSettlementHistory.History(owner,period,settlement,date,
                List.of(new MerchantCodStatement.Shipment(shipment,53000)),
                List.of(new CodSettlementHistory.Deduction(charge,approval,1,1000)),53000,1000,52000,
                List.of(new CodSettlementHistory.Event(event,CodSettlementHistory.Stage.PREPARED,
                        Instant.parse("2026-12-18T03:00:00Z"),null)),digest);
    }

    private final String receiptPath=path.replace("/preview","/receipt");
    private final UUID key=randomUUID();
    private final String prepareBody="""
            {"action":"PREPARE","periodId":"%s","businessDate":"2026-12-17","sourceDigest":"%s"}
            """.formatted(period,digest);

    private MockHttpServletRequestBuilder lookup(String body) {
        return request(receiptPath).header("Idempotency-Key",key).content(body);
    }

    private final UUID prepareKey=randomUUID();
    private final String preparePath=path.replace("/preview","/prepare");
    private final String reservationBody="""
            {"periodId":"%s","businessDate":"2026-12-17","sourceDigest":"%s"}
            """.formatted(period,digest).strip();
    private final CodSettlementPreparation preparations=mock(CodSettlementPreparation.class);
    private final Operation prepareOperation=new Operation(org,Action.PREPARE,prepareKey);

    private MockMvc preparationMvc() {
        var admission=new SettlementPreparationHttp.Admission() {
            public <T> T prepare(StaffRequestContext.Request issuer,Operation operation,Function<CodSettlementAccess,T> work) {
                assertSame(session,issuer);
                assertEquals(prepareOperation,operation);
                var result=work.apply(access);
                if (revoke) throw new SecurityException("revoked");
                return result;
            }
        };
        return MockMvcBuilders.standaloneSetup(new SettlementPreparationHttp(() -> session,admission,preparations,env)).build();
    }

    private MockHttpServletRequestBuilder prepareRequest() {
        return request(preparePath).header("Idempotency-Key",prepareKey).content(reservationBody);
    }

    @Test void preparationUsesKeyedDutyAndReturnsOnlyBoundPreparedReceipt() throws Exception {
        var mvc=preparationMvc();
        var command=new CodSettlementReceipts.Original(prepareOperation,period,day,null,0,digest);
        var other=new CodSettlementReceipts.Original(prepareOperation,randomUUID(),day,null,0,digest);
        var row=new CodSettlementReceipts.Receipt(command,settlement,event,0,CodSettlementHistory.Stage.PREPARED,null);
        when(preparations.prepareReviewed(access,command)).thenReturn(row)
                .thenThrow(new CodSettlementPreparation.Conflict("private"))
                .thenReturn(new CodSettlementReceipts.Receipt(other,settlement,event,1,CodSettlementHistory.Stage.PREPARED,null))
                .thenReturn(row);
        mvc.perform(prepareRequest()).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().json("""
                    {"settlementId":"%s","receiptId":"%s","netVnd":"0","stage":"PREPARED","resultReceipt":null}
                    """.formatted(settlement,event),JsonCompareMode.STRICT));
        mvc.perform(prepareRequest()).andExpect(status().isConflict())
                .andExpect(content().json("{\"code\":\"SETTLEMENT_PREPARATION_CONFLICT\"}",JsonCompareMode.STRICT));
        mvc.perform(prepareRequest()).andExpect(status().isServiceUnavailable());
        revoke=true;
        mvc.perform(prepareRequest()).andExpect(status().isForbidden())
                .andExpect(content().json("{\"code\":\"ACCESS_DENIED\"}",JsonCompareMode.STRICT));
    }

    @Test void preparationRefusesClientTotalsAndInvalidKeysBeforeAdmission() throws Exception {
        var flag=SettlementPreparationHttp.class.getAnnotation(ConditionalOnProperty.class);
        assertArrayEquals(new String[]{"finance.settlement.prepare.enabled"},flag.name());
        assertFalse(flag.matchIfMissing());
        var mvc=preparationMvc();
        mvc.perform(request(preparePath).content(reservationBody)).andExpect(status().isBadRequest());
        mvc.perform(prepareRequest().header("Idempotency-Key",prepareKey)).andExpect(status().isBadRequest());
        mvc.perform(prepareRequest().queryParam("amount","1")).andExpect(status().isBadRequest());
        mvc.perform(prepareRequest().secure(false)).andExpect(status().isForbidden());
        for (var bad:List.of(reservationBody.replace("}",",\"netVnd\":\"1\"}"),reservationBody.replace(digest,"bad"),
                reservationBody.replace("12-17","02-30"),reservationBody.replace("periodId","settlementId"),
                reservationBody.replace("}",",\"periodId\":\""+period+"\"}")))
            mvc.perform(prepareRequest().content(bad)).andExpect(status().isBadRequest());
        verifyNoInteractions(preparations);
        env.setProperty("shipping.pilot.environment","PRODUCTION");
        assertThrows(IllegalStateException.class,this::preparationMvc);
    }

    private final CodSettlementApproval approvals=mock(CodSettlementApproval.class);
    private final String approvePath=path.replace("/preview","/approve");
    private final String approvalBody="""
            {"settlementId":"%s","previousId":"%s","revision":1,"sourceDigest":"%s"}
            """.formatted(settlement,event,digest).strip();
    private final Operation approvalOperation=new Operation(org,Action.APPROVE,key);

    private MockMvc approvalMvc() {
        var admission=new SettlementApprovalHttp.Admission() {
            public <T> T approve(StaffRequestContext.Request issuer,Operation operation,Function<CodSettlementAccess,T> work) {
                assertSame(session,issuer);
                assertEquals(approvalOperation,operation);
                var result=work.apply(access);
                if (revoke) throw new SecurityException("revoked");
                return result;
            }
        };
        return MockMvcBuilders.standaloneSetup(new SettlementApprovalHttp(() -> session,admission,approvals,env)).build();
    }

    private MockHttpServletRequestBuilder approveRequest() {
        return request(approvePath).header("Idempotency-Key",key).content(approvalBody);
    }

    @Test void approvalBindsPreparationAndReturnsNoPayoutOrActorDetails() throws Exception {
        var mvc=approvalMvc();
        var command=new CodSettlementReceipts.Original(approvalOperation,event,null,settlement,1,digest);
        var other=new CodSettlementReceipts.Original(approvalOperation,randomUUID(),null,settlement,1,digest);
        var row=new CodSettlementReceipts.Receipt(command,settlement,approval,0,CodSettlementHistory.Stage.APPROVED,null);
        when(approvals.approvePrepared(access,command)).thenReturn(row)
                .thenThrow(new CodSettlementApproval.Conflict("private"))
                .thenReturn(new CodSettlementReceipts.Receipt(other,settlement,approval,0,CodSettlementHistory.Stage.APPROVED,null))
                .thenReturn(row);
        mvc.perform(approveRequest()).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().json("""
                    {"settlementId":"%s","receiptId":"%s","netVnd":"0","stage":"APPROVED","resultReceipt":null}
                    """.formatted(settlement,approval),JsonCompareMode.STRICT));
        mvc.perform(approveRequest()).andExpect(status().isConflict())
                .andExpect(content().json("{\"code\":\"SETTLEMENT_APPROVAL_CONFLICT\"}",JsonCompareMode.STRICT));
        mvc.perform(approveRequest()).andExpect(status().isServiceUnavailable());
        revoke=true;
        mvc.perform(approveRequest()).andExpect(status().isForbidden())
                .andExpect(content().json("{\"code\":\"ACCESS_DENIED\"}",JsonCompareMode.STRICT));
    }

    @Test void approvalRejectsInjectedAuthorityMoneyAndInvalidPredecessors() throws Exception {
        var flag=SettlementApprovalHttp.class.getAnnotation(ConditionalOnProperty.class);
        assertArrayEquals(new String[]{"finance.settlement.approve.enabled"},flag.name());
        assertFalse(flag.matchIfMissing());
        var mvc=approvalMvc();
        mvc.perform(request(approvePath).content(approvalBody)).andExpect(status().isBadRequest());
        mvc.perform(approveRequest().header("Idempotency-Key",key)).andExpect(status().isBadRequest());
        mvc.perform(approveRequest().queryParam("amount","1")).andExpect(status().isBadRequest());
        mvc.perform(approveRequest().header("If-Match","1")).andExpect(status().isBadRequest());
        mvc.perform(approveRequest().secure(false)).andExpect(status().isForbidden());
        for (var bad:List.of(approvalBody.replace("}",",\"netVnd\":\"1\"}"),approvalBody.replace(digest,"bad"),
                approvalBody.replace("}",",\"revision\":1}"),approvalBody.replace(":1,",":2,"),
                approvalBody.replace("previousId","actorId"),approvalBody.replace(":1,",":null,"),reservationBody))
            mvc.perform(approveRequest().content(bad)).andExpect(status().isBadRequest());
        verifyNoInteractions(approvals);
        env.setProperty("shipping.pilot.environment","PRODUCTION");
        assertThrows(IllegalStateException.class,this::approvalMvc);
    }

    @Test void payoutRequiresApprovedPredecessorAndDoesNotConvertIntentToSuccess() throws Exception {
        var flag=SettlementPayoutHttp.class.getAnnotation(ConditionalOnProperty.class);
        assertArrayEquals(new String[]{"finance.settlement.payout.enabled"},flag.name());
        assertFalse(flag.matchIfMissing());
        var payouts=mock(CodSettlementPayout.class);
        var op=new Operation(org,Action.PAYOUT,key);
        var admission=new SettlementPayoutHttp.Admission() {
            public <T> T payout(StaffRequestContext.Request issuer,Operation operation,Function<CodSettlementAccess,T> work) {
                assertSame(session,issuer);
                assertEquals(op,operation);
                var result=work.apply(access);
                if (revoke) throw new SecurityException("private person");
                return result;
            }
        };
        var mvc=MockMvcBuilders.standaloneSetup(new SettlementPayoutHttp(() -> session,admission,payouts,env)).build();
        var endpoint=path.replace("/preview","/payout");
        var json=approvalBody.replace(event.toString(),approval.toString()).replace(":1,",":2,");
        var cmd=new CodSettlementReceipts.Original(op,approval,null,settlement,2,digest);
        var row=new CodSettlementReceipts.Receipt(cmd,settlement,event,52000,CodSettlementHistory.Stage.PAYOUT_REQUESTED,null);
        mvc.perform(request(endpoint).header("Idempotency-Key",key).content(approvalBody)).andExpect(status().isBadRequest());
        mvc.perform(request(endpoint).content(json)).andExpect(status().isBadRequest());
        verifyNoInteractions(payouts);
        when(payouts.requestApproved(access,cmd)).thenReturn(row)
                .thenThrow(new CodSettlementPayout.Conflict("private"))
                .thenThrow(new SecurityException("same person")).thenReturn(row);
        mvc.perform(request(endpoint).header("Idempotency-Key",key).content(json)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control","no-store")).andExpect(content().json("""
                    {"settlementId":"%s","receiptId":"%s","netVnd":"52000","stage":"PAYOUT_REQUESTED","resultReceipt":null}
                    """.formatted(settlement,event),JsonCompareMode.STRICT));
        mvc.perform(request(endpoint).header("Idempotency-Key",key).content(json)).andExpect(status().isConflict());
        mvc.perform(request(endpoint).header("Idempotency-Key",key).content(json)).andExpect(status().isForbidden());
        revoke=true;
        mvc.perform(request(endpoint).header("Idempotency-Key",key).content(json)).andExpect(status().isForbidden());
    }

    @Test void originalSettlementReceiptUsesReadAndNeverExposesCommandMaterial() throws Exception {
        var mvc=servlet();
        var original=new CodSettlementReceipts.Original(new Operation(org,Action.PREPARE,key),period,day,null,0,digest);
        var row=new CodSettlementReceipts.Receipt(original,settlement,event,52000,CodSettlementHistory.Stage.PREPARED,null);
        when(receipts.lookup(access,original)).thenReturn(Optional.of(row)).thenReturn(Optional.empty())
                .thenThrow(new CodSettlementReceipts.Conflict()).thenReturn(Optional.of(row));
        mvc.perform(lookup(prepareBody)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().json("""
                    {"settlementId":"%s","receiptId":"%s","netVnd":"52000","stage":"PREPARED","resultReceipt":null}
                    """.formatted(settlement,event),JsonCompareMode.STRICT));
        mvc.perform(lookup(prepareBody)).andExpect(status().isNoContent()).andExpect(content().string(""));
        mvc.perform(lookup(prepareBody)).andExpect(status().isConflict())
                .andExpect(content().json("{\"code\":\"SETTLEMENT_KEY_CONFLICT\"}",JsonCompareMode.STRICT));
        revoke=true;
        mvc.perform(lookup(prepareBody)).andExpect(status().isForbidden())
                .andExpect(content().json("{\"code\":\"ACCESS_DENIED\"}",JsonCompareMode.STRICT));
        verifyNoInteractions(source,history);
    }

    @Test void settlementReceiptRejectsUnboundCommandsAndForeignResults() throws Exception {
        var gate=SettlementReceiptHttp.class.getAnnotation(ConditionalOnProperty.class);
        assertArrayEquals(new String[]{"finance.settlement.receipt.enabled"},gate.name());
        assertFalse(gate.matchIfMissing());
        var mvc=servlet();
        var payout="""
            {"action":"PAYOUT","settlementId":"%s","previousId":"%s","revision":2,"sourceDigest":"%s"}
            """.formatted(settlement,approval,digest);
        mvc.perform(request(receiptPath).content(prepareBody)).andExpect(status().isBadRequest());
        mvc.perform(lookup(payout).header("Idempotency-Key",key)).andExpect(status().isBadRequest());
        mvc.perform(lookup(payout).queryParam("key","x")).andExpect(status().isBadRequest());
        mvc.perform(lookup(payout).secure(false)).andExpect(status().isForbidden());
        for (String bad:List.of(payout.replace(":2",":1"),payout.replace("PAYOUT","READ"),
                payout.replace("PAYOUT","APPROVE"),payout.replace("}",",\"netVnd\":1}"),
                payout.replace("}",",\"revision\":2}"),prepareBody.replace("periodId","previousId"),
                prepareBody.replace(digest,"00"),prepareBody+"{}"))
            mvc.perform(lookup(bad)).andExpect(status().isBadRequest());
        verifyNoInteractions(receipts);
        var original=new CodSettlementReceipts.Original(new Operation(org,Action.PAYOUT,key),approval,null,settlement,2,digest);
        var other=new CodSettlementReceipts.Original(new Operation(org,Action.PAYOUT,randomUUID()),approval,null,settlement,2,digest);
        when(receipts.lookup(access,original)).thenReturn(Optional.of(new CodSettlementReceipts.Receipt(
                other,settlement,event,52000,CodSettlementHistory.Stage.PAYOUT_REQUESTED,null)))
                .thenReturn(Optional.of(new CodSettlementReceipts.Receipt(
                        original,settlement,event,52000,CodSettlementHistory.Stage.PAYOUT_REQUESTED,null)));
        mvc.perform(lookup(payout)).andExpect(status().isServiceUnavailable())
                .andExpect(content().json("{\"code\":\"SETTLEMENT_RECEIPT_UNAVAILABLE\"}",JsonCompareMode.STRICT));
        mvc.perform(lookup(payout)).andExpect(status().isOk()).andExpect(jsonPath("$.stage").value("PAYOUT_REQUESTED"));
    }

    @Test void financeHistoryReturnsFrozenAllocationsAndReceiptReferencesOnly() throws Exception {
        var mvc=servlet();
        when(history.onDate(access,org,day)).thenReturn(Optional.of(prepared(org,day))).thenReturn(Optional.empty());
        mvc.perform(request(historyPath)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().json("""
                    {"periodId":"%s","settlementId":"%s","businessDate":"2026-12-17",
                    "shipments":[{"shipmentId":"%s","amountVnd":"53000"}],
                    "deductions":[{"chargeId":"%s","evidenceId":"%s","version":"1","amountVnd":"1000"}],
                    "grossVnd":"53000","deductionsVnd":"1000","netVnd":"52000",
                    "events":[{"reference":"%s","stage":"PREPARED","recordedAt":"2026-12-18T03:00:00Z","resultReceipt":null}],
                    "sourceDigest":"%s"}
                    """.formatted(period,settlement,shipment,charge,approval,event,digest),JsonCompareMode.STRICT));
        mvc.perform(request(historyPath)).andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control","no-store")).andExpect(content().string(""));
        verifyNoInteractions(source);
    }

    @Test void financeHistoryRequiresSeparateFlagStrictInputAndCurrentReadScope() throws Exception {
        var gate=SettlementHistoryHttp.class.getAnnotation(ConditionalOnProperty.class);
        assertArrayEquals(new String[]{"finance.settlement.history.enabled"},gate.name());
        assertFalse(gate.matchIfMissing());
        assertEquals("true",gate.havingValue());
        var mvc=servlet();
        mvc.perform(request(historyPath).secure(false)).andExpect(status().isForbidden());
        mvc.perform(request(historyPath).queryParam("day","1")).andExpect(status().isBadRequest());
        mvc.perform(request(historyPath).header("Idempotency-Key",randomUUID())).andExpect(status().isBadRequest());
        mvc.perform(request(historyPath).content("{\"businessDate\":\"2026-12-17\",\"netVnd\":\"1\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(history);
        when(history.onDate(access,org,day)).thenReturn(Optional.of(prepared(randomUUID(),day)))
                .thenReturn(Optional.of(prepared(org,day.plusDays(1))))
                .thenThrow(new IllegalStateException("private source")).thenReturn(Optional.of(prepared(org,day)));
        for (int n=0;n<3;n++) mvc.perform(request(historyPath)).andExpect(status().isServiceUnavailable())
                .andExpect(content().json("{\"code\":\"SETTLEMENT_HISTORY_UNAVAILABLE\"}", JsonCompareMode.STRICT));
        revoke=true;
        mvc.perform(request(historyPath)).andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().json("{\"code\":\"ACCESS_DENIED\"}",JsonCompareMode.STRICT));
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
