package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCorrections;
import com.elogistic.backend.finance.api.CodDiscrepancyResolutions;
import com.elogistic.backend.finance.api.CodControlRevisions;
import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationPreview;
import com.elogistic.backend.finance.api.CodReconciliationPreview.Summary;
import com.elogistic.backend.finance.api.CodReconciliationReceipts;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Original;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Receipt;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import com.elogistic.backend.finance.api.CodReconciliationHistory;
import com.elogistic.backend.finance.api.CodReconciliationHistory.*;
import java.util.List;
import java.util.function.Function;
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
    private final CodReconciliationHistory history = mock(CodReconciliationHistory.class);
    private boolean revoked;

    private final UUID caseId = randomUUID(), evidence = randomUUID();
    private final String controlBody = "{\"caseId\":\"" + caseId + "\",\"caseRevision\":3,"
            + "\"evidenceId\":\"" + evidence + "\",\"evidenceVersion\":4}";

    private MockHttpServletRequestBuilder correction(boolean mobile, String op, String body) {
        var portal = mobile ? "courier" : "finance-operations";
        var http = post("/api/v1/"+portal+"/sites/"+organization+"/remittances/corrections/"+op)
                .secure(true).contentType("application/json")
                .header("Authorization",mobile ? "Bearer mobile-test" : "Bearer session-test").content(body);
        if (!mobile) http.header("Origin",origin).header("X-CSRF-Token","csrf");
        if (!"preview".equals(op)) http.header("Idempotency-Key",key.toString());
        return http;
    }

    @Test void correctionBindsEachChannelToTheExactCaseStepAndRecovery() throws Exception {
        var flag = CodCorrectionHttp.class.getAnnotation(
                org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class);
        assertFalse(flag.matchIfMissing());
        assertArrayEquals(new String[]{"finance.reconciliation.corrections.enabled"},flag.name());
        var mobileSession = new StaffRequestContext.Request(randomUUID(),"mobile-test");
        var proof = mock(CodCaseAccess.class);
        for (var step : CodCorrections.Step.values()) {
            boolean mobile = step.permission==CodCaseAccess.Action.COD_CORRECTION_COURIER;
            var service = mock(CodCorrections.class);
            var item = new CodCorrections.Offer(caseId,1,evidence,6000,step);
            var receipt = new CodCorrections.Receipt(item,randomUUID(),Instant.parse("2026-12-18T11:00:00Z"));
            var admission = new CodCorrectionHttp.Admission() {
                public <T> T issue(StaffRequestContext.Request current, CodCaseAccess.Binding binding,
                                   Function<CodCaseAccess,T> run) {
                    assertSame(mobile ? mobileSession : session,current);
                    assertEquals(step.permission,binding.action());
                    assertEquals(organization,binding.scopeId());
                    if (revoked) throw new SecurityException();
                    return run.apply(proof);
                }
            };
            var mvc = MockMvcBuilders.standaloneSetup(
                    new CodCorrectionHttp(() -> mobileSession,() -> session,admission,service,env)).build();
            var summary = "{\"caseId\":\""+caseId+"\",\"caseRevision\":1}";
            var input = summary.replace("}",",\"collectionId\":\""+evidence+"\",\"differenceVnd\":6000,\"step\":\""+step+"\"}");
            for (var op : CodCaseAccess.Operation.values()) {
                boolean preview = op==CodCaseAccess.Operation.PREVIEW;
                var binding = new CodCaseAccess.Binding(step.permission,op,organization,caseId,1,preview ? null : key);
                var url = op.name().toLowerCase(java.util.Locale.ROOT);
                if (preview) when(service.preview(proof,binding)).thenReturn(item);
                else {
                    var command = new CodCorrections.Command(binding,item);
                    if (op==CodCaseAccess.Operation.CONFIRM) when(service.confirm(proof,command)).thenReturn(receipt);
                    else when(service.receipt(proof,command)).thenReturn(receipt);
                }
                var result = mvc.perform(correction(mobile,url,preview ? summary : input)).andExpect(status().isOk())
                        .andExpect(header().string("Cache-Control","no-store"));
                if (preview) {
                    verify(service).preview(proof,binding);
                    result.andExpect(jsonPath("$.length()").value(5)).andExpect(jsonPath("$.step").value(step.name()));
                } else {
                    var command = new CodCorrections.Command(binding,item);
                    if (op==CodCaseAccess.Operation.CONFIRM) verify(service).confirm(proof,command);
                    else verify(service).receipt(proof,command);
                    result.andExpect(jsonPath("$.length()").value(3)).andExpect(jsonPath("$.item.length()").value(5))
                            .andExpect(jsonPath("$.receiptId").value(receipt.receiptId().toString()))
                            .andExpect(jsonPath("$.item.differenceVnd").value(6000));
                }
                verifyNoMoreInteractions(service);
            }
            mvc.perform(correction(!mobile,"confirm",input)).andExpect(status().isBadRequest());
            revoked = true;
            mvc.perform(correction(mobile,"receipt",input)).andExpect(status().isForbidden())
                    .andExpect(header().string("Cache-Control","no-store"));
            revoked = false;
            verifyNoMoreInteractions(service);
        }
    }

    @Test void courierCanLocateByCollectionWithoutInventingOrDisclosingACase() throws Exception {
        var service = mock(CodCorrections.class);
        var proof = mock(CodCaseAccess.class);
        var binding = new CodCaseAccess.Binding(CodCaseAccess.Action.COD_CORRECTION_COURIER,
                CodCaseAccess.Operation.PREVIEW,organization,caseId,1,null);
        var mobile = new StaffRequestContext.Request(randomUUID(),"mobile-test");
        var admission = new CodCorrectionHttp.Admission() {
            public CodCaseAccess.Binding assignedPreview(StaffRequestContext.Request current,UUID station,UUID collection) {
                assertSame(mobile,current);
                assertEquals(organization,station);
                return evidence.equals(collection) ? binding : null;
            }
            public <T> T issue(StaffRequestContext.Request current, CodCaseAccess.Binding selected,
                               Function<CodCaseAccess,T> run) {
                assertSame(mobile,current);
                assertSame(binding,selected);
                if (revoked) throw new SecurityException();
                return run.apply(proof);
            }
        };
        var mvc = MockMvcBuilders.standaloneSetup(new CodCorrectionHttp(
                () -> mobile,() -> session,admission,service,env)).build();
        var input = "{\"collectionId\":\""+evidence+"\"}";
        var item = new CodCorrections.Offer(caseId,1,evidence,6000,CodCorrections.Step.SUBMIT_SHORTAGE);
        when(service.previewCollection(proof,binding,evidence)).thenReturn(item)
                .thenReturn(new CodCorrections.Offer(caseId,1,randomUUID(),6000,item.step()));
        mvc.perform(correction(true,"preview",input)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$.caseId").value(caseId.toString())).andExpect(jsonPath("$.caseRevision").value(1))
                .andExpect(jsonPath("$.collectionId").value(evidence.toString()));
        for (String unavailable : List.of(input,input.replace(evidence.toString(),randomUUID().toString())))
            mvc.perform(correction(true,"preview",unavailable)).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("RECONCILIATION_CORRECTION_UNAVAILABLE"))
                    .andExpect(jsonPath("$.caseId").doesNotExist());
        mvc.perform(correction(false,"preview",input)).andExpect(status().isBadRequest());
        mvc.perform(correction(true,"confirm",input)).andExpect(status().isBadRequest());
        mvc.perform(correction(true,"preview",input.replace("}",",\"caseId\":\""+caseId+"\",\"caseRevision\":1}")))
                .andExpect(status().isBadRequest());
        revoked=true;
        mvc.perform(correction(true,"preview",input)).andExpect(status().isForbidden());
        verify(service,times(2)).previewCollection(proof,binding,evidence);
        verifyNoMoreInteractions(service);
    }

    @Test void correctionRejectsUntrustedChannelsAndAmbiguousInputsBeforeIssuer() throws Exception {
        var service = mock(CodCorrections.class);
        var admission = mock(CodCorrectionHttp.Admission.class);
        var mvc = MockMvcBuilders.standaloneSetup(new CodCorrectionHttp(
                () -> new StaffRequestContext.Request(randomUUID(),"mobile-test"),() -> session,admission,service,env)).build();
        var summary = "{\"caseId\":\""+caseId+"\",\"caseRevision\":1}";
        for (boolean mobile : List.of(true,false)) {
            mvc.perform(correction(mobile,"preview",summary).queryParam("read","true")).andExpect(status().isBadRequest());
            mvc.perform(correction(mobile,"preview",summary).header("Idempotency-Key",key)).andExpect(status().isBadRequest());
            mvc.perform(correction(mobile,"preview",summary).secure(false)).andExpect(status().isForbidden());
            mvc.perform(correction(mobile,"preview",summary).header("Authorization","Bearer another"))
                    .andExpect(status().isForbidden());
            mvc.perform(correction(mobile,"confirm",summary)).andExpect(status().isBadRequest());
            mvc.perform(correction(mobile,"preview",summary.replace("}",",\"actor\":null}")))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(correction(false,"preview",summary).header("X-CSRF-Token","other")).andExpect(status().isForbidden());
        verifyNoInteractions(service,admission);
    }

    @Test void resolvingACaseUsesDedicatedAdmissionAndOnlyRecoversByOriginalKey() throws Exception {
        var service = mock(CodDiscrepancyResolutions.class);
        var proof = mock(CodCaseAccess.class);
        var http = new DiscrepancyResolutionHttp(() -> session,(current,binding,callback) -> {
            assertSame(session,current);
            if (revoked) throw new SecurityException();
            return callback.apply(proof);
        },service,env);
        var flag = http.getClass().getAnnotation(org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class);
        assertFalse(flag.matchIfMissing());
        assertArrayEquals(new String[]{"finance.reconciliation.resolution.enabled"},flag.name());
        var mvc = MockMvcBuilders.standaloneSetup(http).build();
        var data = "{\"caseId\":\""+caseId+"\",\"caseRevision\":1,\"correctingReceiptId\":\""+evidence+"\"}";
        var receipt = new CodDiscrepancyResolutions.Receipt(caseId,2,randomUUID(),Instant.parse("2026-12-18T11:00:00Z"));
        for (var op : List.of("resolve","receipt")) {
            var url = path.replace("/receipt","/exceptions/"+op);
            Function<String,MockHttpServletRequestBuilder> send = body -> post(url).secure(true)
                    .contentType("application/json").header("Authorization","Bearer session-test")
                    .header("Origin",origin).header("X-CSRF-Token","test").header("Idempotency-Key",key).content(body);
            var recovery = op.equals("receipt");
            var command = new CodDiscrepancyResolutions.Command(new CodCaseAccess.Binding(
                    CodCaseAccess.Action.COD_DISCREPANCY_RESOLVE,
                    recovery ? CodCaseAccess.Operation.RECEIPT : CodCaseAccess.Operation.CONFIRM,
                    organization,caseId,1,key),evidence);
            if (recovery) when(service.receipt(proof,command)).thenReturn(receipt);
            else when(service.resolve(proof,command)).thenReturn(receipt);
            mvc.perform(send.apply(data)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                    .andExpect(jsonPath("$.length()").value(4)).andExpect(jsonPath("$.caseId").value(caseId.toString()))
                    .andExpect(jsonPath("$.revision").value(2)).andExpect(jsonPath("$.receiptId").value(receipt.receiptId().toString()));
            if (recovery) verify(service).receipt(proof,command);
            else verify(service).resolve(proof,command);
            mvc.perform(send.apply(data.replace("}",",\"amountVnd\":1}"))).andExpect(status().isBadRequest());
            mvc.perform(send.apply(data.replace(":1",":2"))).andExpect(status().isBadRequest());
            mvc.perform(send.apply(data).queryParam("key","x")).andExpect(status().isBadRequest());
            mvc.perform(send.apply(data).secure(false)).andExpect(status().isForbidden());
            revoked = true;
            mvc.perform(send.apply(data)).andExpect(status().isForbidden()).andExpect(jsonPath("$.receiptId").doesNotExist());
            revoked = false;
            verifyNoMoreInteractions(service);
        }
    }

    private MockHttpServletRequestBuilder control(String op) {
        return post(path.replace("/receipt","/controls/" + op)).secure(true).contentType("application/json")
                .header("Origin",origin).header("Authorization","Bearer session-test")
                .header("X-CSRF-Token","test").header("Idempotency-Key",key.toString()).content(controlBody);
    }

    @Test void controlRecordAndRecoveryUseDifferentProofsAndNeverPublishCaseEvidence() throws Exception {
        var flag = ReconciliationControlHttp.class.getAnnotation(
                org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class);
        assertArrayEquals(new String[]{"finance.reconciliation.controls.enabled"},flag.name());
        assertFalse(flag.matchIfMissing());
        assertEquals("true",flag.havingValue());
        var controls = mock(CodControlRevisions.class);
        var proof = mock(CodCaseAccess.class);
        var receipt = new CodControlRevisions.Receipt(randomUUID(),2,Instant.parse("2026-12-18T11:11:00Z"),true);
        var controller = new ReconciliationControlHttp(() -> session,(current,binding,work) -> {
            assertSame(session,current);
            assertEquals(new CodCaseAccess.Binding(CodCaseAccess.Action.COD_CONTROL_RECORD,binding.operation(),
                    organization,caseId,3,key),binding);
            var result = work.apply(proof);
            if (revoked) throw new SecurityException("private");
            return result;
        },controls,env);
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        for (var op : List.of(CodCaseAccess.Operation.RECEIPT,CodCaseAccess.Operation.CONFIRM)) {
            var request = new CodControlRevisions.Command(new CodCaseAccess.Binding(
                    CodCaseAccess.Action.COD_CONTROL_RECORD,op,organization,caseId,3,key),evidence,4);
            boolean recovery = op == CodCaseAccess.Operation.RECEIPT;
            if (recovery) when(controls.receipt(proof,request)).thenReturn(receipt);
            else when(controls.record(proof,request)).thenReturn(receipt);
            var result = mvc.perform(control(recovery ? "receipt" : "record")).andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control","no-store"))
                    .andExpect(jsonPath("$.id").value(receipt.id().toString()))
                    .andExpect(jsonPath("$.revision").value(2)).andExpect(jsonPath("$.blocked").value(true))
                    .andExpect(jsonPath("$.recordedAt").exists()).andReturn().getResponse().getContentAsString();
            var json = new tools.jackson.databind.ObjectMapper().readTree(result);
            assertEquals(4,json.size());
            if (recovery) verify(controls).receipt(proof,request);
            else verify(controls).record(proof,request);
            verifyNoMoreInteractions(controls);
        }
        revoked = true;
        mvc.perform(control("receipt")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.id").doesNotExist()).andExpect(header().string("Cache-Control","no-store"));
    }

    @Test void controlTransportRejectsDecisionsScopeAndAmbiguousInputsBeforeIssuance() throws Exception {
        var controls = mock(CodControlRevisions.class);
        var admission = mock(ReconciliationControlHttp.Admission.class);
        var mvc = MockMvcBuilders.standaloneSetup(
                new ReconciliationControlHttp(() -> session,admission,controls,env)).build();
        for (String op : List.of("record","receipt")) {
            for (String raw : List.of(controlBody.replace("}",",\"held\":false}"),
                    controlBody.replace("}",",\"caseRevision\":3}"),controlBody.replace(":3",":0"),
                    controlBody.replace(":4",":4.2"),controlBody.replace(":4",":null"),
                    controlBody.replace(evidence.toString(),new UUID(0,0).toString())))
                mvc.perform(control(op).content(raw)).andExpect(status().isBadRequest());
            mvc.perform(control(op).queryParam("scope","private")).andExpect(status().isBadRequest());
            mvc.perform(control(op).header("Idempotency-Key",randomUUID().toString())).andExpect(status().isBadRequest());
            mvc.perform(control(op).secure(false)).andExpect(status().isForbidden());
        }
        verifyNoInteractions(admission,controls);
    }

    private ReconciliationReceiptHttp transport() {
        return new ReconciliationReceiptHttp(() -> session, admission(), receipts, history, env);
    }

    private ReconciliationReceiptHttp.ReadAdmission admission() {
        return new ReconciliationReceiptHttp.ReadAdmission() {
            public <T> T read(StaffRequestContext.Request current, UUID org, Function<CodReconciliationAccess,T> work) {
            assertSame(session, current);
            assertEquals(organization, org);
            var receipt = work.apply(access);
            if (revoked) throw new SecurityException("private");
            return receipt;
            }
        };
    }

    private MockHttpServletRequestBuilder request() {
        return post(path).secure(true).contentType("application/json").header("Origin",origin)
                .header("X-CSRF-Token","test").header("Authorization","Bearer session-test")
                .header("Idempotency-Key",key.toString()).content(body);
    }

    private final com.elogistic.backend.finance.api.CodReconciliationClose writer =
            mock(com.elogistic.backend.finance.api.CodReconciliationClose.class);

    private ReconciliationCloseHttp commandAdapter() {
        return new ReconciliationCloseHttp(() -> session,(request,org,originalKey,work) -> {
            assertSame(session,request);
            assertEquals(organization,org);
            assertEquals(key,originalKey);
            var value = work.apply(access);
            if (revoked) throw new SecurityException("private");
            return value;
        },writer,env);
    }

    private MockHttpServletRequestBuilder closeRequest() {
        return page("close").header("Idempotency-Key",key.toString()).content(body);
    }

    @Test void closeRequiresItsOwnGateAndReturnsOnlyTheBoundReceipt() throws Exception {
        var gate = ReconciliationCloseHttp.class.getAnnotation(
                org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class);
        assertFalse(gate.matchIfMissing());
        assertArrayEquals(new String[]{"finance.reconciliation.close.enabled"},gate.name());
        assertEquals("true",gate.havingValue());
        var mvc = MockMvcBuilders.standaloneSetup(commandAdapter()).build();
        var period = randomUUID();
        var stamp = Instant.parse("2026-12-17T17:00:00Z");
        when(writer.close(access,original)).thenReturn(new Receipt(period,day,stamp,2,53000));
        mvc.perform(closeRequest()).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().json("""
                    {"periodId":"%s","businessDate":"2026-12-17","closedAt":"2026-12-17T17:00:00Z",
                     "lineCount":2,"matchedVnd":"53000"}
                    """.formatted(period),org.springframework.test.json.JsonCompareMode.STRICT));
        verify(writer).close(access,original);
        verifyNoInteractions(receipts,history);
        env.setProperty("customer.rollout","OTHER");
        assertThrows(IllegalStateException.class,this::commandAdapter);
    }

    @Test void closeNeverAcceptsCallerTotalsDuplicateKeysQueryOrInvalidAuthorization() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(commandAdapter()).build();
        mvc.perform(closeRequest().content(body.replace("}",",\"matchedVnd\":\"1\"}"))).andExpect(status().isBadRequest());
        mvc.perform(closeRequest().header("Idempotency-Key",randomUUID().toString())).andExpect(status().isBadRequest());
        mvc.perform(page("close").content(body)).andExpect(status().isBadRequest());
        mvc.perform(closeRequest().queryParam("digest","private")).andExpect(status().isBadRequest());
        mvc.perform(closeRequest().secure(false)).andExpect(status().isForbidden());
        mvc.perform(closeRequest().header("Authorization","other")).andExpect(status().isForbidden());
        verifyNoInteractions(writer,receipts,history);
    }

    @Test void closeNeverReportsSuccessAfterRevocationFailureOrReceiptMismatch() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(commandAdapter()).build();
        var stamp = Instant.parse("2026-12-17T17:00:00Z");
        when(writer.close(access,original)).thenThrow(new CodReconciliationReceipts.Conflict())
                .thenThrow(new IllegalStateException("private " + key))
                .thenReturn(new Receipt(randomUUID(),day.minusDays(1),stamp,1,100))
                .thenReturn(new Receipt(randomUUID(),day,stamp,1,100));
        mvc.perform(closeRequest()).andExpect(status().isConflict())
                .andExpect(header().string("Cache-Control","no-store"));
        for (int i=0;i<2;i++) mvc.perform(closeRequest()).andExpect(status().isServiceUnavailable())
            .andExpect(content().json("{\"code\":\"RECONCILIATION_CLOSE_UNAVAILABLE\"}",
                    org.springframework.test.json.JsonCompareMode.STRICT));
        revoked=true;
        mvc.perform(closeRequest()).andExpect(status().isForbidden())
                .andExpect(content().json("{\"code\":\"ACCESS_DENIED\"}",org.springframework.test.json.JsonCompareMode.STRICT));
        verify(writer,times(4)).close(access,original);
        verifyNoInteractions(receipts,history);
    }

    private MockHttpServletRequestBuilder preview() {
        return page("preview").content("{\"businessDate\":\"2026-12-17\"}");
    }

    @Test void previewHasAnIndependentOptInAndOnlyDisclosesTheSelectedDaysSummary() throws Exception {
        var gate = ReconciliationPreviewHttp.class.getAnnotation(
                org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class);
        assertFalse(gate.matchIfMissing());
        assertArrayEquals(new String[]{"finance.reconciliation.preview.enabled"},gate.name());
        assertEquals("true",gate.havingValue());
        var source = mock(CodReconciliationPreview.class);
        var mvc = MockMvcBuilders.standaloneSetup(new ReconciliationPreviewHttp(() -> session,admission(),source,env)).build();
        when(source.preview(access,organization,day)).thenReturn(new Summary(organization,day,5,3,Long.MAX_VALUE,digest));
        mvc.perform(preview()).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().json("""
                    {"businessDate":"2026-12-17","lineCount":5,"matchedCount":3,
                     "matchedVnd":"9223372036854775807","snapshotDigest":"%s"}
                    """.formatted(digest),org.springframework.test.json.JsonCompareMode.STRICT));
        verifyNoInteractions(receipts,history);
        env.setProperty("shipping.pilot.environment","OTHER");
        assertThrows(IllegalStateException.class, () -> new ReconciliationPreviewHttp(() -> session,admission(),source,env));
    }

    @Test void previewOnlyDisclosesTheServerCutoffAndRejectsCallerSelectedTime() throws Exception {
        var source = mock(CodReconciliationPreview.class);
        var mvc = MockMvcBuilders.standaloneSetup(new ReconciliationPreviewHttp(() -> session,admission(),source,env)).build();
        var cutoff = java.time.Instant.parse("2026-12-17T15:08:22.036452Z");
        when(source.preview(access,organization,day)).thenReturn(new Summary(organization,day,2,2,100,digest,cutoff));
        mvc.perform(preview()).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().json("""
                    {"businessDate":"2026-12-17","lineCount":2,"matchedCount":2,
                     "matchedVnd":"100","snapshotDigest":"%s","demoCutoff":"%s"}
                    """.formatted(digest,cutoff),org.springframework.test.json.JsonCompareMode.STRICT));
        mvc.perform(preview().content("""
                {"businessDate":"2026-12-17","demoCutoff":"2026-12-17T15:08:22Z"}
                """)).andExpect(status().isBadRequest());
        verifyNoInteractions(receipts,history);
    }

    @Test void previewRejectsCallerEvidenceWrongScopeAndRevocationWithoutReturningData() throws Exception {
        var source = mock(CodReconciliationPreview.class);
        var mvc = MockMvcBuilders.standaloneSetup(new ReconciliationPreviewHttp(() -> session,admission(),source,env)).build();
        mvc.perform(preview().content(body)).andExpect(status().isBadRequest());
        mvc.perform(preview().content("{}")).andExpect(status().isBadRequest());
        mvc.perform(preview().queryParam("key","private")).andExpect(status().isBadRequest());
        mvc.perform(preview().header("Idempotency-Key",key.toString())).andExpect(status().isBadRequest());
        mvc.perform(preview().secure(false)).andExpect(status().isForbidden());
        mvc.perform(preview().header("Authorization","Bearer other")).andExpect(status().isForbidden());
        verifyNoInteractions(source);
        when(source.preview(access,organization,day))
                .thenReturn(new Summary(randomUUID(),day,2,1,100,digest))
                .thenReturn(new Summary(organization,day.plusDays(1),2,1,100,digest))
                .thenThrow(new CodReconciliationReceipts.Unavailable())
                .thenReturn(new Summary(organization,day,2,1,100,digest));
        for (int i=0;i<3;i++) mvc.perform(preview()).andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().json("{\"code\":\"RECONCILIATION_PREVIEW_UNAVAILABLE\"}",
                        org.springframework.test.json.JsonCompareMode.STRICT));
        revoked = true;
        mvc.perform(preview()).andExpect(status().isForbidden()).andExpect(jsonPath("$.snapshotDigest").doesNotExist());
        assertThrows(CodReconciliationReceipts.Unavailable.class, () -> new Summary(organization,day,1,0,1,digest));
        assertThrows(CodReconciliationReceipts.Unavailable.class, () -> new Summary(organization,day,1,2,100,digest));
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
    private MockHttpServletRequestBuilder page(String endpoint) {
        return post(path.replace("/receipt","/"+endpoint)).secure(true).contentType("application/json")
                .header("Origin",origin).header("X-CSRF-Token","test")
                .header("Authorization","Bearer session-test")
                .content("{\"businessDate\":\"2026-12-17\",\"limit\":1}");
    }

    private final Receipt summary = new Receipt(randomUUID(),day,Instant.parse("2026-12-18T00:00:00Z"),2,100);
    private final Line waiting = new Line(randomUUID(),200,null,null,null,null,Outcome.COLLECTION_PENDING);
    private final Line matched = new Line(randomUUID(),100,randomUUID(),100L,randomUUID(),100L,Outcome.MATCHED);

    @Test void historyReturnsOnlyScopedRowsAndPreservesMissingAmounts() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(transport()).build();
        var query = new Query(organization,day,Filter.ALL,null,1);
        when(history.history(access,query)).thenReturn(new Page(organization,summary,List.of(waiting),true));
        mvc.perform(page("history")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().json("""
                    {"period":{"periodId":"%s","businessDate":"2026-12-17","closedAt":"2026-12-18T00:00:00Z",
                    "lineCount":2,"matchedVnd":"100"},"lines":[{"shipmentId":"%s","expectedVnd":"200",
                    "collectionId":null,"collectedVnd":null,"countReceiptId":null,"acceptedVnd":null,
                    "outcome":"COLLECTION_PENDING"}],"nextShipment":"%s"}
                    """.formatted(summary.period(),waiting.shipment(),waiting.shipment()),
                        org.springframework.test.json.JsonCompareMode.STRICT));
        verifyNoInteractions(receipts);
    }

    @Test void refusesForeignOrMatchedExceptionsStaleCursorAndRevocation() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(transport()).build();
        var query = new Query(organization,day,Filter.EXCLUDED,null,1);
        when(history.history(access,query))
                .thenReturn(new Page(randomUUID(),summary,List.of(waiting),false))
                .thenReturn(new Page(organization,summary,List.of(matched),false))
                .thenReturn(new Page(organization,summary,List.of(),false));
        for (int code : new int[]{503,503,200,403}) {
            revoked = code == 403;
            mvc.perform(page("exceptions")).andExpect(status().is(code))
                    .andExpect(header().string("Cache-Control","no-store"));
        }
        var stale = new Query(organization,day,Filter.EXCLUDED,waiting.shipment(),1);
        assertThrows(CodReconciliationReceipts.Unavailable.class, () ->
                new Page(organization,summary,List.of(waiting),false).verify(stale));
        assertThrows(CodReconciliationReceipts.Unavailable.class, () ->
                new Line(randomUUID(),200,null,0L,null,null,Outcome.COLLECTION_PENDING));
    }

    @Test void rejectsContradictoryCashEvidenceAndPreservesActualZeroAndOverage(){
        var unavailable = CodReconciliationReceipts.Unavailable.class;
        assertThrows(unavailable, () -> new Line(randomUUID(),100,randomUUID(),100L,null,null,Outcome.COLLECTION_PENDING));
        for (var state : List.of(Outcome.SUBMISSION_PENDING,Outcome.COUNT_PENDING)) {
            assertThrows(unavailable, () -> new Line(randomUUID(),100,null,null,null,null,state));
            assertThrows(unavailable, () -> new Line(randomUUID(),100,randomUUID(),100L,randomUUID(),0L,state));
        }
        assertThrows(unavailable, () -> new Line(randomUUID(),100,randomUUID(),99L,null,null,Outcome.DISPUTE));
        assertThrows(unavailable, () -> new Line(randomUUID(),100,randomUUID(),100L,null,null,Outcome.DISCREPANCY));
        // A declaration or an excess can disagree even when the full amount was accepted.
        for (long accepted : new long[]{0,100}) {
            var line = new Line(randomUUID(),100,randomUUID(),100L,randomUUID(),accepted,Outcome.DISCREPANCY);
            assertEquals(accepted,line.acceptedVnd().longValue());
        }
    }

    @Test void rejectsUnbalancedTotalsAndEmptyContinuationWithoutLeakingRows() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(transport()).build();
        var query = new Query(organization,day,Filter.ALL,null,1);
        var wrong = new Receipt(summary.period(),day,summary.closedAt(),1,100);
        var tooSmall = new Receipt(summary.period(),day,summary.closedAt(),2,99);
        when(history.history(access,query))
                .thenReturn(new Page(organization,wrong,List.of(waiting),false))
                .thenReturn(new Page(organization,tooSmall,List.of(matched),true));
        for (int i=0; i<2; i++) {
            mvc.perform(page("history")).andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Cache-Control","no-store"))
                    .andExpect(content().json("{\"code\":\"RECONCILIATION_RECEIPT_UNAVAILABLE\"}",
                            org.springframework.test.json.JsonCompareMode.STRICT));
        }
        var after = new Query(organization,day,Filter.ALL,waiting.shipment(),1);
        assertThrows(CodReconciliationReceipts.Unavailable.class, () ->
                new Page(organization,summary,List.of(),false).verify(after));
    }

    @Test void blocksInvalidPageAndDisallowsSupplyingReceiptKeysToHistory() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(transport()).build();
        for (String limit : new String[]{"0","51","1.5","null","\"1\""})
            mvc.perform(page("history").content("{\"businessDate\":\"2026-12-17\",\"limit\":"+limit+"}"))
                    .andExpect(status().isBadRequest());
        mvc.perform(page("exceptions").queryParam("actor","x")).andExpect(status().isBadRequest());
        mvc.perform(page("history").header("Idempotency-Key",key)).andExpect(status().isBadRequest());
        mvc.perform(page("history").content(body)).andExpect(status().isBadRequest());
        verifyNoInteractions(receipts,history);
    }
}
