package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer;
import jakarta.servlet.http.Cookie;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Dispatch tests with the real browser request binder. Mock issuer results do
 * not establish genuine financial source, permission, HTTP or money acceptance. */
class FinanceBrowserIssuerTests {
    @Test void unifiedFinanceRejectsRetargetingAliasExpiredAndAmbiguousDuty() {
        var actor=UUID.randomUUID();
        var person=UUID.randomUUID();
        var alias=UUID.randomUUID();
        var scope=UUID.randomUUID();
        var key=UUID.randomUUID();
        var from=java.time.Instant.parse("2026-12-31T00:00:00Z");
        var action=com.elogistic.backend.identity.api.finance.FinanceDutyAdmission.Action.SETTLEMENT_PAYOUT;
        var kind=com.elogistic.backend.identity.api.finance.FinanceDutyAdmission.Kind.PERSONAL;
        var duty=new UnifiedFinanceIssuer.Duty(UUID.randomUUID(),1,actor,kind,scope,action,key,null,0,null,null,
                from,from.plusSeconds(60),Set.of(UnifiedFinanceIssuer.Permission.COD_SETTLEMENT_READ,
                UnifiedFinanceIssuer.Permission.COD_PAYOUT_EXECUTE),false);
        var roster=new UnifiedFinanceIssuer.Roster("argopost_admin_uat_0123456789ab",UUID.randomUUID(),
                Map.of(actor,person,alias,person),List.of(duty));
        var target=new com.elogistic.backend.identity.api.finance.FinanceDutyAdmission.Target(action,scope,key,null,0);
        assertEquals(duty,roster.select(actor,target,true));
        duty.check(from);
        assertThrows(SecurityException.class,()->duty.check(from.minusNanos(1)));
        assertThrows(SecurityException.class,()->duty.check(from.plusSeconds(60)));
        assertThrows(SecurityException.class,()->roster.select(actor,target,false));
        assertThrows(SecurityException.class,()->roster.select(alias,target,true));
        assertThrows(SecurityException.class,()->roster.distinct(actor,List.of(alias)));
        assertThrows(SecurityException.class,()->roster.distinct(actor,List.of(UUID.randomUUID())));
        assertThrows(SecurityException.class,()->roster.select(actor,
                new com.elogistic.backend.identity.api.finance.FinanceDutyAdmission.Target(action,scope,UUID.randomUUID(),null,0),true));
        var duplicates=new UnifiedFinanceIssuer.Roster(roster.database(),roster.realm(),roster.people(),List.of(duty,duty));
        assertThrows(SecurityException.class,()->duplicates.select(actor,target,true));
    }

    @SuppressWarnings({"rawtypes","unchecked"})
    @Test void reviewAndFreightKeepDifferentResourceKindsKeysAndOriginalRequest()throws Exception{
        var org=UUID.randomUUID();var obligation=UUID.randomUUID();var key=UUID.randomUUID();
        String origin="https://127.0.0.1";
        for(String suffix:List.of("review-evidence/record","review-evidence/receipt","freight/approve","freight/receipt")){
            boolean freight=suffix.startsWith("freight/");
            var requests=ProductionStaffRequestAdmission.finance(mock(IdentityBrowserState.class),origin);
            var signed=mock(CashierAdmission.Session.class);var admission=mock(CashierAdmission.class);
            doAnswer(call->((Function)call.getArgument(2)).apply(signed)).when(admission).execute(anyString(),any(),any());
            var issuer=mock(IsolatedReconciliationIssuer.class);
            when(issuer.issueCase(eq(signed),any(),any())).thenReturn("review");
            when(issuer.issueFreight(eq(signed),any(),any())).thenReturn("freight");
            var enabled=new java.util.concurrent.atomic.AtomicBoolean(true);
            java.util.function.BooleanSupplier on=enabled::get;
            var guard=new ProductionFinanceChargesGuard(mock(ProductionAccessTokens.class),requests,
                mock(FinanceChargesAdmission.class),mock(FinanceRequestAuthentication.class),
                mock(ProductionAuthenticationHttp.class),mock(StaffInvitationActivation.class),mock(IdentityBrowserState.class),
                mock(IdentityRateLimiter.class),origin,"TEST",on,on,null,null,null,null,null,admission,
                on,on,on,on,on,on,on,on,on,on,on,on);
            var route=freight?"/api/v1/finance-operations/freight/"+obligation+"/"+suffix.substring(8)
                :"/api/v1/finance-operations/organizations/"+org+"/reconciliation/"+suffix;
            var http=new MockHttpServletRequest("POST",route);
            http.setSecure(true);http.setContentType("application/json");
            http.addHeader("Authorization","Bearer access");http.addHeader("Origin",origin);
            http.addHeader("X-CSRF-Token","challenge");http.addHeader("Idempotency-Key",key.toString());
            http.setCookies(new Cookie("__Host-argopost.finance.csrf","cookie"));
            var switches=new EnumMap<ProductionStaffRequestAdmission.FinanceAction,java.util.function.BooleanSupplier>(
                ProductionStaffRequestAdmission.FinanceAction.class);
            for(var action:ProductionStaffRequestAdmission.FinanceAction.values())switches.put(action,on);
            try(var ignored=requests.enter(UUID.randomUUID(),"access",UUID.randomUUID(),http)){
                assertTrue(requests.bindFinance(route,switches));
                var request=requests.current();
                if(freight){
                    var action=suffix.endsWith("approve")?com.elogistic.backend.finance.api.FreightAdjustmentAccess.Action.APPROVE
                        :com.elogistic.backend.finance.api.FreightAdjustmentAccess.Action.RECEIPT;
                    var binding=new com.elogistic.backend.finance.api.FreightAdjustmentAccess.Binding(org,UUID.randomUUID(),obligation,action,key);
                    assertEquals("freight",RemittanceIssuerFixture.browserFreight(guard,issuer,request,binding,a->null));
                    clearInvocations(issuer);
                    assertFalse(requests.matchesFinance(obligation,action==com.elogistic.backend.finance.api.FreightAdjustmentAccess.Action.APPROVE
                        ?ProductionStaffRequestAdmission.FinanceAction.FREIGHT_APPROVE:ProductionStaffRequestAdmission.FinanceAction.FREIGHT_RECEIPT,key));
                    assertThrows(SecurityException.class,()->RemittanceIssuerFixture.browserFreight(guard,issuer,request,
                        new com.elogistic.backend.finance.api.FreightAdjustmentAccess.Binding(org,binding.shipment(),UUID.randomUUID(),action,key),a->null));
                    assertThrows(SecurityException.class,()->RemittanceIssuerFixture.browserFreight(guard,issuer,request,
                        new com.elogistic.backend.finance.api.FreightAdjustmentAccess.Binding(org,binding.shipment(),obligation,action,UUID.randomUUID()),a->null));
                    enabled.set(false);
                    assertThrows(RuntimeException.class,()->RemittanceIssuerFixture.browserFreight(guard,issuer,request,binding,a->null));
                }else{
                    var op=suffix.endsWith("record")?com.elogistic.backend.finance.api.CodCaseAccess.Operation.CONFIRM
                        :com.elogistic.backend.finance.api.CodCaseAccess.Operation.RECEIPT;
                    var binding=new com.elogistic.backend.finance.api.CodCaseAccess.Binding(
                        com.elogistic.backend.finance.api.CodCaseAccess.Action.COD_CONTROL_RECORD,op,org,UUID.randomUUID(),1,key);
                    assertEquals("review",RemittanceIssuerFixture.browserReview(guard,issuer,request,binding,a->null));
                    clearInvocations(issuer);
                    assertFalse(requests.matchesFreight(org,ProductionStaffRequestAdmission.FinanceAction.FREIGHT_APPROVE,key));
                    assertThrows(SecurityException.class,()->RemittanceIssuerFixture.browserReview(guard,issuer,request,
                        new com.elogistic.backend.finance.api.CodCaseAccess.Binding(binding.action(),op,UUID.randomUUID(),binding.caseId(),1,key),a->null));
                    assertThrows(SecurityException.class,()->RemittanceIssuerFixture.browserReview(guard,issuer,
                        new StaffRequestContext.Request(request.requestId(),request.encodedAccess()),binding,a->null));
                    enabled.set(false);
                    assertThrows(RuntimeException.class,()->RemittanceIssuerFixture.browserReview(guard,issuer,request,binding,a->null));
                }
                verifyNoInteractions(issuer);
            }
        }
    }

    @Test void controlsRequireSeparateFiniteRecordAndOriginalReceiptIssuers() {
        var org=UUID.randomUUID();var caseId=UUID.randomUUID();var key=UUID.randomUUID();
        var confirm=new com.elogistic.backend.finance.api.CodCaseAccess.Binding(
            com.elogistic.backend.finance.api.CodCaseAccess.Action.COD_CONTROL_RECORD,
            com.elogistic.backend.finance.api.CodCaseAccess.Operation.CONFIRM,org,caseId,1,key);
        var receipt=new com.elogistic.backend.finance.api.CodCaseAccess.Binding(confirm.action(),
            com.elogistic.backend.finance.api.CodCaseAccess.Operation.RECEIPT,org,caseId,1,key);
        var writer=mock(IsolatedReconciliationIssuer.class);
        var reader=mock(IsolatedReconciliationIssuer.class);
        assertThrows(SecurityException.class,()->new RemittanceIssuerFixture.ControlIssuers(Map.of(confirm,writer)));
        assertThrows(SecurityException.class,()->new RemittanceIssuerFixture.ControlIssuers(Map.of(confirm,writer,receipt,writer)));
        var duties=new HashMap<com.elogistic.backend.finance.api.CodCaseAccess.Binding,IsolatedReconciliationIssuer>();
        duties.put(confirm,writer);duties.put(receipt,reader);
        var roster=new RemittanceIssuerFixture.ControlIssuers(duties);
        duties.clear();
        assertEquals(2,roster.duties().size());
        assertSame(writer,roster.duties().get(confirm));
        assertSame(reader,roster.duties().get(receipt));
        assertNull(roster.duties().get(new com.elogistic.backend.finance.api.CodCaseAccess.Binding(
            confirm.action(),confirm.operation(),org,caseId,1,UUID.randomUUID())));
        assertNull(roster.duties().get(new com.elogistic.backend.finance.api.CodCaseAccess.Binding(
            receipt.action(),receipt.operation(),UUID.randomUUID(),caseId,1,key)));
        verifyNoInteractions(writer,reader);
    }

    @SuppressWarnings({"rawtypes","unchecked"})
    @Test void routesKeepOrganizationActionOriginalKeyAndCurrentBrowserRequest() throws Exception {
        // Explicit TEST-only wiring, no financial provider or automatic duty.
        try(var host=new org.springframework.context.annotation.AnnotationConfigApplicationContext()){
            var env=new org.springframework.mock.env.MockEnvironment()
                .withProperty("shipping.pilot.environment","TEST")
                .withProperty("identity.finance-charges.environment","TEST")
                .withProperty("finance.reconciliation.controls.enabled","true");
            env.setActiveProfiles("test");
            host.setEnvironment(env);
            var requests=ProductionStaffRequestAdmission.finance(mock(IdentityBrowserState.class),"https://127.0.0.1");
            host.registerBean(com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition.Services.class,
                ()->new com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition.Services(
                    mock(FinanceChargesAdmission.class),requests,mock(ProductionFinanceChargesGuard.class),null));
            host.registerBean(RemittanceIssuerFixture.BrowserIssuers.class,()->new RemittanceIssuerFixture.BrowserIssuers(
                mock(IsolatedReconciliationIssuer.class),mock(IsolatedReconciliationIssuer.class),
                mock(IsolatedReconciliationIssuer.class),mock(IsolatedReconciliationIssuer.class),
                mock(IsolatedReconciliationIssuer.class)));
            var command=new com.elogistic.backend.finance.api.CodCaseAccess.Binding(
                com.elogistic.backend.finance.api.CodCaseAccess.Action.COD_CONTROL_RECORD,
                com.elogistic.backend.finance.api.CodCaseAccess.Operation.CONFIRM,
                UUID.randomUUID(),UUID.randomUUID(),1,UUID.randomUUID());
            var recovery=new com.elogistic.backend.finance.api.CodCaseAccess.Binding(command.action(),
                com.elogistic.backend.finance.api.CodCaseAccess.Operation.RECEIPT,
                command.scopeId(),command.caseId(),command.revision(),command.originalKey());
            host.registerBean(RemittanceIssuerFixture.ControlIssuers.class,()->new RemittanceIssuerFixture.ControlIssuers(
                Map.of(command,mock(IsolatedReconciliationIssuer.class),recovery,mock(IsolatedReconciliationIssuer.class))));
            host.register(RemittanceIssuerFixture.FinanceBrowserConfiguration.class);
            host.refresh();
            var ports=host.getBean(RemittanceIssuerFixture.BrowserAdmissions.class);
            assertSame(ports.reads(),host.getBean(com.elogistic.backend.workflow.internal.web.ReconciliationReceiptHttp.ReadAdmission.class));
            assertSame(ports.close(),host.getBean(com.elogistic.backend.workflow.internal.web.ReconciliationCloseHttp.CloseAdmission.class));
            assertSame(ports.settlements(),host.getBean(com.elogistic.backend.workflow.internal.web.SettlementPreviewHttp.ReadAdmission.class));
            assertSame(ports.prepare(),host.getBean(com.elogistic.backend.workflow.internal.web.SettlementPreparationHttp.Admission.class));
            assertSame(ports.approve(),host.getBean(com.elogistic.backend.workflow.internal.web.SettlementApprovalHttp.Admission.class));
            assertSame(ports.payout(),host.getBean(com.elogistic.backend.workflow.internal.web.SettlementPayoutHttp.Admission.class));
            var control=host.getBean(com.elogistic.backend.workflow.internal.web.ReconciliationControlHttp.Admission.class);
            assertThrows(SecurityException.class,()->control.issue(null,
                new com.elogistic.backend.finance.api.CodCaseAccess.Binding(command.action(),command.operation(),
                    command.scopeId(),command.caseId(),command.revision(),UUID.randomUUID()),a->null));
        }
        var org=UUID.randomUUID();var key=UUID.randomUUID();
        String origin="https://127.0.0.1";
        for(String suffix:List.of("reconciliation/history","reconciliation/preview","reconciliation/close",
                "settlements/preview","settlements/history","settlements/receipt",
                "settlements/prepare","settlements/approve","settlements/payout")){
            var browser=mock(IdentityBrowserState.class);
            var requests=ProductionStaffRequestAdmission.finance(browser,origin);
            var signed=mock(CashierAdmission.Session.class);
            var admission=mock(CashierAdmission.class);
            doAnswer(call->((Function)call.getArgument(2)).apply(signed))
                .when(admission).execute(anyString(),any(),any());
            var issuer=mock(IsolatedReconciliationIssuer.class);
            when(issuer.issue(eq(signed),any(),eq(org),any())).thenReturn("reconciliation-issued");
            when(issuer.issueSettlement(eq(signed),any(),any())).thenReturn("settlement-issued");
            var enabled=new java.util.concurrent.atomic.AtomicBoolean(true);
            java.util.function.BooleanSupplier on=enabled::get;
            var guard=new ProductionFinanceChargesGuard(mock(ProductionAccessTokens.class),requests,
                mock(FinanceChargesAdmission.class),mock(FinanceRequestAuthentication.class),
                mock(ProductionAuthenticationHttp.class),mock(StaffInvitationActivation.class),
                browser,mock(IdentityRateLimiter.class),origin,"TEST",on,on,
                null,null,null,null,null,admission,on,on,on,on,on,on,on,on,on);
            var path="/api/v1/finance-operations/organizations/"+org+"/"+suffix;
            var http=new MockHttpServletRequest("POST",path);
            http.setSecure(true);http.setContentType("application/json");
            http.addHeader("Authorization","Bearer access");http.addHeader("Origin",origin);
            http.addHeader("X-CSRF-Token","challenge");
            http.setCookies(new Cookie("__Host-argopost.finance.csrf","cookie"));
            boolean write=suffix.endsWith("/close")||suffix.endsWith("/prepare")
                ||suffix.endsWith("/approve")||suffix.endsWith("/payout");
            if(write||suffix.endsWith("/receipt"))http.addHeader("Idempotency-Key",key.toString());
            var switches=new EnumMap<ProductionStaffRequestAdmission.FinanceAction,
                java.util.function.BooleanSupplier>(ProductionStaffRequestAdmission.FinanceAction.class);
            for(var action:ProductionStaffRequestAdmission.FinanceAction.values())switches.put(action,on);
            try(var ignored=requests.enter(UUID.randomUUID(),"access",UUID.randomUUID(),http)){
                assertTrue(requests.bindFinance(path,switches));
                var request=requests.current();
                var ports=RemittanceIssuerFixture.browserAdmissions(
                    new com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition.Services(
                        mock(FinanceChargesAdmission.class),requests,guard,null),issuer,issuer,issuer,issuer,issuer);
                if(suffix.startsWith("reconciliation/")){
                    var route=suffix.endsWith("/history")?RemittanceIssuerFixture.ReconciliationRoute.READ:
                        suffix.endsWith("/preview")?RemittanceIssuerFixture.ReconciliationRoute.PREVIEW:
                        RemittanceIssuerFixture.ReconciliationRoute.CLOSE;
                    UUID original=write?key:null;
                    if(write){
                        var receipt=new com.elogistic.backend.finance.api.CodReconciliationReceipts.Receipt(
                            UUID.randomUUID(),java.time.LocalDate.now(),java.time.Instant.now(),1,1);
                        when(issuer.issue(eq(signed),any(),eq(org),any())).thenReturn(receipt);
                        assertSame(receipt,ports.close().close(request,org,key,a->{throw new AssertionError("dispatch only");}));
                    }else assertEquals("reconciliation-issued",ports.reads().read(request,org,a->{
                        throw new AssertionError("dispatch only");
                    }));
                    clearInvocations(issuer);
                    assertThrows(SecurityException.class,()->RemittanceIssuerFixture.browserReconciliation(
                        guard,issuer,request,route,UUID.randomUUID(),original,a->null));
                    assertThrows(SecurityException.class,()->RemittanceIssuerFixture.browserReconciliation(
                        guard,issuer,request,route,org,write?UUID.randomUUID():key,a->null));
                    enabled.set(false);
                    assertThrows(RuntimeException.class,()->RemittanceIssuerFixture.browserReconciliation(
                        guard,issuer,request,route,org,original,a->null));
                    verifyNoInteractions(issuer);
                }else{
                    var route=RemittanceIssuerFixture.SettlementRoute.valueOf(
                        suffix.substring("settlements/".length()).toUpperCase(Locale.ROOT));
                    var action=write?CodSettlementAccess.Action.valueOf(route.name()):CodSettlementAccess.Action.READ;
                    var operation=new CodSettlementAccess.Operation(org,action,write?key:null);
                    String value=switch(route){
                        case PREVIEW,HISTORY,RECEIPT -> ports.settlements().read(request,operation,a->null);
                        case PREPARE -> ports.prepare().prepare(request,operation,a->null);
                        case APPROVE -> ports.approve().approve(request,operation,a->null);
                        case PAYOUT -> ports.payout().payout(request,operation,a->null);
                    };
                    assertEquals("settlement-issued",value);
                    clearInvocations(issuer);
                    var other=new CodSettlementAccess.Operation(UUID.randomUUID(),action,write?key:null);
                    assertThrows(SecurityException.class,()->RemittanceIssuerFixture.browserSettlement(
                        guard,issuer,request,route,other,a->null));
                    assertThrows(SecurityException.class,()->RemittanceIssuerFixture.browserSettlement(
                        guard,issuer,new StaffRequestContext.Request(request.requestId(),request.encodedAccess()),
                        route,operation,a->null));
                    var wrong=new CodSettlementAccess.Operation(org,
                        write?CodSettlementAccess.Action.READ:CodSettlementAccess.Action.PAYOUT,write?null:key);
                    assertThrows(SecurityException.class,()->RemittanceIssuerFixture.browserSettlement(
                        guard,issuer,request,route,wrong,a->null));
                    http.setRequestURI(path+"/");
                    assertThrows(IdentityCommandFailure.class,()->RemittanceIssuerFixture.browserSettlement(
                        guard,issuer,request,route,operation,a->null));
                    verifyNoInteractions(issuer);
                }
            }
        }
    }
}
