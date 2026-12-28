package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.staff.StaffRequestContext;

import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationReceivingScope;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.CashierShiftAccess.Action;
import com.elogistic.backend.workflow.internal.CashierShiftWorkflow;
import com.elogistic.backend.workflow.internal.StationCashierAssignmentWorkflow;
import java.util.function.BiFunction;
import java.util.function.Function;
import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess;
import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.IdentitySessionCommands.AccessGrant;
import com.elogistic.backend.identity.internal.application.port.CustomerAccessVerifier;
import com.elogistic.backend.identity.internal.application.port.IdentityRateLimiter;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import jakarta.servlet.http.Cookie;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** TEST transport only. The owning fixture has already logged in and revokes all six grants on exit. */
public final class RemittanceIssuerFixture {
    private RemittanceIssuerFixture() {}
    private static final String ORIGIN = "https://127.0.0.1";

    /** Server-selected routes for the existing isolated Finance browser host.
     * These adapters reuse the real filter's request/CSRF binding and the existing
     * finite Identity issuer; they create no duty, grant, transaction or session. */
    /** Bind the existing HTTP controller ports once for an explicit TEST host.
     * The caller supplies finite Identity issuers for each duty. This creates
     * neither a duty nor a session, and uses the filter's original request. */
    public record BrowserAdmissions(
            com.elogistic.backend.workflow.internal.web.ReconciliationReceiptHttp.ReadAdmission reads,
            com.elogistic.backend.workflow.internal.web.ReconciliationCloseHttp.CloseAdmission close,
            com.elogistic.backend.workflow.internal.web.SettlementPreviewHttp.ReadAdmission settlements,
            com.elogistic.backend.workflow.internal.web.SettlementPreparationHttp.Admission prepare,
            com.elogistic.backend.workflow.internal.web.SettlementApprovalHttp.Admission approve,
            com.elogistic.backend.workflow.internal.web.SettlementPayoutHttp.Admission payout) {}

    public static BrowserAdmissions browserAdmissions(
            com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition.Services services,
            IsolatedReconciliationIssuer reader, IsolatedReconciliationIssuer closer,
            IsolatedReconciliationIssuer preparer, IsolatedReconciliationIssuer approver,
            IsolatedReconciliationIssuer payer) {
        if(services==null || !(services.requests() instanceof ProductionStaffRequestAdmission requests))
            throw new SecurityException();
        for(var issuer:new IsolatedReconciliationIssuer[]{reader,closer,preparer,approver,payer})
            java.util.Objects.requireNonNull(issuer);
        var guard=java.util.Objects.requireNonNull(services.guard());
        var reads=new com.elogistic.backend.workflow.internal.web.ReconciliationReceiptHttp.ReadAdmission(){
            public <T> T read(com.elogistic.backend.identity.api.staff.StaffRequestContext.Request request,
                    UUID org,Function<CodReconciliationAccess,T> work){
                if(requests.current()!=request)throw new SecurityException();
                // Both controllers share this port. Select only the route already
                // pinned by the real HTTP filter, without trying a second issuer.
                var route=requests.matchesFinance(org,ProductionStaffRequestAdmission.FinanceAction.PREVIEW,null)
                        ?ReconciliationRoute.PREVIEW:ReconciliationRoute.READ;
                return browserReconciliation(guard,reader,request,route,org,null,work);
            }
        };
        com.elogistic.backend.workflow.internal.web.ReconciliationCloseHttp.CloseAdmission close=
                (request,org,key,work)->browserReconciliation(
                        guard,closer,request,ReconciliationRoute.CLOSE,org,key,work);
        var settlements=new com.elogistic.backend.workflow.internal.web.SettlementPreviewHttp.ReadAdmission(){
            public <T> T read(com.elogistic.backend.identity.api.staff.StaffRequestContext.Request request,
                    CodSettlementAccess.Operation operation,Function<CodSettlementAccess,T> work){
                return browserSettlement(guard,reader,request,SettlementRoute.PREVIEW,operation,work);
            }
        };
        var prepare=new com.elogistic.backend.workflow.internal.web.SettlementPreparationHttp.Admission(){
            public <T> T prepare(com.elogistic.backend.identity.api.staff.StaffRequestContext.Request request,
                    CodSettlementAccess.Operation operation,Function<CodSettlementAccess,T> work){
                return browserSettlement(guard,preparer,request,SettlementRoute.PREPARE,operation,work);
            }
        };
        var approve=new com.elogistic.backend.workflow.internal.web.SettlementApprovalHttp.Admission(){
            public <T> T approve(com.elogistic.backend.identity.api.staff.StaffRequestContext.Request request,
                    CodSettlementAccess.Operation operation,Function<CodSettlementAccess,T> work){
                return browserSettlement(guard,approver,request,SettlementRoute.APPROVE,operation,work);
            }
        };
        var payout=new com.elogistic.backend.workflow.internal.web.SettlementPayoutHttp.Admission(){
            public <T> T payout(com.elogistic.backend.identity.api.staff.StaffRequestContext.Request request,
                    CodSettlementAccess.Operation operation,Function<CodSettlementAccess,T> work){
                return browserSettlement(guard,payer,request,SettlementRoute.PAYOUT,operation,work);
            }
        };
        return new BrowserAdmissions(reads,close,settlements,prepare,approve,payout);
    }


    public record BrowserIssuers(IsolatedReconciliationIssuer reader, IsolatedReconciliationIssuer closer,
                                 IsolatedReconciliationIssuer preparer, IsolatedReconciliationIssuer approver,
                                 IsolatedReconciliationIssuer payer) {}

    /** For the three BL-501 commands only. Each receipt belongs to its original signed actor. */
    public record SettlementReceiptReaders(Map<UUID, IsolatedReconciliationIssuer> byKey, UUID payoutKey) {
        public SettlementReceiptReaders {
            byKey = Map.copyOf(byKey);
            if (!byKey.containsKey(payoutKey) || byKey.size() != 3 || java.util.Set.copyOf(byKey.values()).size() != 3)
                throw new SecurityException();
        }
        @Override public String toString() { return "SettlementReceiptReaders[redacted]"; }
    }

    /** Exact, preassigned record/recovery duties. A request cannot create or
     * repurpose an issuer. Each operation retains its original finite duty. */
    public record ControlIssuers(Map<CodCaseAccess.Binding,IsolatedReconciliationIssuer> duties) {
        public ControlIssuers {
            duties=Map.copyOf(duties);
            if(duties.isEmpty())throw new SecurityException();
            for(var binding:duties.keySet()) {
                if(binding.action()!=CodCaseAccess.Action.COD_CONTROL_RECORD
                        || binding.operation()==CodCaseAccess.Operation.PREVIEW)throw new SecurityException();
                var paired=new CodCaseAccess.Binding(binding.action(),
                    binding.operation()==CodCaseAccess.Operation.CONFIRM
                        ?CodCaseAccess.Operation.RECEIPT:CodCaseAccess.Operation.CONFIRM,
                    binding.scopeId(),binding.caseId(),binding.revision(),binding.originalKey());
                if(!duties.containsKey(paired) || duties.get(paired)==duties.get(binding))
                    throw new SecurityException();
            }
        }
    }

    public record ReviewIssuers(ControlIssuers paired) {
        public ReviewIssuers { java.util.Objects.requireNonNull(paired); }
    }
    public record FreightIssuers(Map<FreightAdjustmentAccess.Binding,IsolatedReconciliationIssuer> duties) {
        public FreightIssuers {
            duties=Map.copyOf(duties);
            if(duties.isEmpty())throw new SecurityException();
            for(var binding:duties.keySet()){
                if(binding.action()==FreightAdjustmentAccess.Action.PREVIEW)throw new SecurityException();
                var paired=new FreightAdjustmentAccess.Binding(binding.organization(),binding.shipment(),binding.obligation(),
                    binding.action()==FreightAdjustmentAccess.Action.APPROVE
                        ?FreightAdjustmentAccess.Action.RECEIPT:FreightAdjustmentAccess.Action.APPROVE,binding.originalKey());
                if(!duties.containsKey(paired) || duties.get(paired)==duties.get(binding))throw new SecurityException();
            }
        }
    }

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
    @org.springframework.context.annotation.Profile("test & !production & !prod & !demo & !migration")
    public static class FinanceBrowserConfiguration {
        @org.springframework.context.annotation.Bean
        @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name="finance.reconciliation.review-evidence.enabled",havingValue="true")
        com.elogistic.backend.workflow.internal.web.ReconciliationReviewEvidenceHttp.Admission eReviewAdmission(
                com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition.Services services,
                java.util.List<ReviewIssuers> candidates,org.springframework.core.env.Environment env){
            if(candidates.size()!=1 || !"TEST".equals(env.getProperty("shipping.pilot.environment"))
                    || !"TEST".equals(env.getProperty("identity.finance-charges.environment")))throw new SecurityException();
            var roster=candidates.getFirst().paired();
            return (request,binding,work)->{
                var issuer=roster.duties().get(binding);
                if(issuer==null)throw new SecurityException();
                return browserReview(services.guard(),issuer,request,binding,work);
            };
        }
        @org.springframework.context.annotation.Bean
        @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name="finance.freight.deduction-approval.enabled",havingValue="true")
        com.elogistic.backend.workflow.internal.web.FreightDeductionHttp.Admission eFreightAdmission(
                com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition.Services services,
                java.util.List<FreightIssuers> candidates,org.springframework.core.env.Environment env){
            if(candidates.size()!=1 || !"TEST".equals(env.getProperty("shipping.pilot.environment"))
                    || !"TEST".equals(env.getProperty("identity.finance-charges.environment")))throw new SecurityException();
            var roster=candidates.getFirst();
            return (request,obligation,action,key,work)->{
                var matches=roster.duties().entrySet().stream().filter(e->e.getKey().obligation().equals(obligation)
                    && e.getKey().action()==action && e.getKey().originalKey().equals(key)).toList();
                if(matches.size()!=1)throw new SecurityException();
                var selected=matches.getFirst();
                return browserFreight(services.guard(),selected.getValue(),request,selected.getKey(),
                    access->work.apply(access,selected.getKey()));
            };
        }
        @org.springframework.context.annotation.Bean
        @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name="finance.reconciliation.controls.enabled",havingValue="true")
        com.elogistic.backend.workflow.internal.web.ReconciliationControlHttp.Admission eControlAdmission(
                com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition.Services services,
                java.util.List<ControlIssuers> candidates,org.springframework.core.env.Environment env){
            if(candidates.size()!=1 || !"TEST".equals(env.getProperty("shipping.pilot.environment"))
                    || !"TEST".equals(env.getProperty("identity.finance-charges.environment")))
                throw new SecurityException();
            var roster=candidates.getFirst();
            return (request,binding,work)->{
                var issuer=roster.duties().get(binding);
                if(issuer==null)throw new SecurityException();
                return browserControl(services.guard(),issuer,request,binding,work);
            };
        }

        @org.springframework.context.annotation.Bean
        BrowserAdmissions eFinanceAdmissions(
                com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition.Services services,
                java.util.List<BrowserIssuers> candidates,org.springframework.core.env.Environment env){
            if(candidates.size()!=1 || !"TEST".equals(env.getProperty("shipping.pilot.environment"))
                    || !"TEST".equals(env.getProperty("identity.finance-charges.environment")))
                throw new SecurityException();
            var selected=candidates.getFirst();
            return browserAdmissions(services,selected.reader(),selected.closer(),selected.preparer(),
                    selected.approver(),selected.payer());
        }
        @org.springframework.context.annotation.Bean
        com.elogistic.backend.workflow.internal.web.ReconciliationReceiptHttp.ReadAdmission eReconciliationReads(BrowserAdmissions ports){
            return ports.reads();
        }
        @org.springframework.context.annotation.Bean
        com.elogistic.backend.workflow.internal.web.ReconciliationCloseHttp.CloseAdmission eReconciliationClose(BrowserAdmissions ports){
            return ports.close();
        }
        @org.springframework.context.annotation.Bean
        com.elogistic.backend.workflow.internal.web.SettlementPreviewHttp.ReadAdmission eSettlementReads(
                BrowserAdmissions ports,
                com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition.Services services,
                java.util.Optional<SettlementReceiptReaders> receipts,
                org.springframework.beans.factory.ObjectProvider<jakarta.servlet.http.HttpServletRequest> requests){
            if (receipts.isEmpty()) return ports.settlements();
            var readers = receipts.orElseThrow().byKey();
            return new com.elogistic.backend.workflow.internal.web.SettlementPreviewHttp.ReadAdmission() {
                public <T> T read(StaffRequestContext.Request session, CodSettlementAccess.Operation operation,
                                  Function<CodSettlementAccess,T> work) {
                    var http = requests.getObject();
                    var prefix = http.getContextPath() + "/api/v1/finance-operations/organizations/"
                            + operation.organization() + "/settlements/";
                    if (!"POST".equals(http.getMethod())) throw new SecurityException();
                    if (http.getRequestURI().equals(prefix + "preview") || http.getRequestURI().equals(prefix + "history"))
                        return ports.settlements().read(session, operation, work);
                    if (!http.getRequestURI().equals(prefix + "receipt")) throw new SecurityException();
                    // The canonical filter has bound the exact path and original key. The key only
                    // selects a finite READ issuer; both session and original actor are still checked.
                    var selected = readers.get(UUID.fromString(http.getHeader("Idempotency-Key")));
                    if (selected == null) throw new SecurityException();
                    return browserSettlement(services.guard(), selected, session, SettlementRoute.RECEIPT, operation, work);
                }
            };
        }
        @org.springframework.context.annotation.Bean
        com.elogistic.backend.workflow.internal.web.SettlementPreparationHttp.Admission eSettlementPrepare(BrowserAdmissions ports){
            return ports.prepare();
        }
        @org.springframework.context.annotation.Bean
        com.elogistic.backend.workflow.internal.web.SettlementApprovalHttp.Admission eSettlementApprove(BrowserAdmissions ports){
            return ports.approve();
        }
        @org.springframework.context.annotation.Bean
        com.elogistic.backend.workflow.internal.web.SettlementPayoutHttp.Admission eSettlementPayout(
                BrowserAdmissions ports, java.util.Optional<SettlementReceiptReaders> batch,
                org.springframework.context.ApplicationContext host){
            if(batch.isEmpty())return ports.payout();
            var once=new java.util.concurrent.atomic.AtomicBoolean();
            return new com.elogistic.backend.workflow.internal.web.SettlementPayoutHttp.Admission(){
                public <T> T payout(com.elogistic.backend.identity.api.staff.StaffRequestContext.Request request,
                        CodSettlementAccess.Operation operation,Function<CodSettlementAccess,T> work){
                    if(!batch.get().payoutKey().equals(operation.key()))throw new SecurityException();
                    var intent=ports.payout().payout(request,operation,work);
                    if(once.compareAndSet(false,true)){
                        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(host.getBean(javax.sql.DataSource.class));
                        com.elogistic.backend.finance.internal.infrastructure.BatchSettlementCredit.finish(
                            jdbc,host,operation,step->ports.payout().payout(request,operation,access->{
                                step.accept(access);
                                return Boolean.TRUE;
                            }));
                    }
                    return intent;
                }
            };
        }
    }

    public enum ReconciliationRoute { READ, PREVIEW, CLOSE }
    public enum SettlementRoute { PREVIEW, HISTORY, RECEIPT, PREPARE, APPROVE, PAYOUT }

    public static <T> T browserReconciliation(ProductionFinanceChargesGuard guard,
            IsolatedReconciliationIssuer issuer,
            com.elogistic.backend.identity.api.staff.StaffRequestContext.Request request,
            ReconciliationRoute route, UUID organization, UUID key,
            Function<CodReconciliationAccess,T> work) {
        java.util.Objects.requireNonNull(issuer);
        java.util.Objects.requireNonNull(work);
        if(route==null || (route==ReconciliationRoute.CLOSE)!=(key!=null))throw new SecurityException();
        var action=switch(route){
            case READ -> ProductionStaffRequestAdmission.FinanceAction.READ;
            case PREVIEW -> ProductionStaffRequestAdmission.FinanceAction.PREVIEW;
            case CLOSE -> ProductionStaffRequestAdmission.FinanceAction.CLOSE;
        };
        return java.util.Objects.requireNonNull(guard).organizationFinance(request,organization,action,key,
            session->issuer.issue(session,route==ReconciliationRoute.CLOSE?
                CodReconciliationAccess.Action.CLOSE:CodReconciliationAccess.Action.READ,organization,work));
    }

    public static <T> T browserSettlement(ProductionFinanceChargesGuard guard,
            IsolatedReconciliationIssuer issuer,
            com.elogistic.backend.identity.api.staff.StaffRequestContext.Request request,
            SettlementRoute route, CodSettlementAccess.Operation operation,
            Function<CodSettlementAccess,T> work) {
        java.util.Objects.requireNonNull(issuer);
        java.util.Objects.requireNonNull(work);
        if(route==null || operation==null)throw new SecurityException();
        var expected=switch(route){
            case PREVIEW,HISTORY,RECEIPT -> CodSettlementAccess.Action.READ;
            case PREPARE -> CodSettlementAccess.Action.PREPARE;
            case APPROVE -> CodSettlementAccess.Action.APPROVE;
            case PAYOUT -> CodSettlementAccess.Action.PAYOUT;
        };
        if(operation.action()!=expected)throw new SecurityException();
        var action=switch(route){
            // The guard normalizes these READ proofs, retaining the exact path,
            // route flag and original receipt HTTP key in its private recheck.
            case PREVIEW,HISTORY,RECEIPT -> ProductionStaffRequestAdmission.FinanceAction.SETTLEMENT;
            case PREPARE -> ProductionStaffRequestAdmission.FinanceAction.SETTLEMENT_PREPARE;
            case APPROVE -> ProductionStaffRequestAdmission.FinanceAction.SETTLEMENT_APPROVE;
            case PAYOUT -> ProductionStaffRequestAdmission.FinanceAction.SETTLEMENT_PAYOUT;
        };
        return java.util.Objects.requireNonNull(guard).organizationFinance(request,operation.organization(),action,
            operation.key(),session->issuer.issueSettlement(session,operation,work));
    }

    /** Test-only Finance transport. No Courier or Cashier scope. */
    public static Session reviewSession(DataSource source, AccessGrant reader) throws Exception {
        var clock=Clock.systemUTC();
        var tokens=tokens("FINANCE");
        var token=tokens.issue(reader);
        var browser=new JdbcIdentityBrowserState(source,IdentitySessionStorage.FINANCE);
        var staff=ProductionStaffRequestAdmission.finance(browser,ORIGIN);
        var challenge=browser.rebind(null,reader.sessionId());
        var finance=JdbcFinanceChargesAdmission.cashier(source,verifier(tokens),staff::authorizeCashier,clock);
        return new Session() {
            public DataSource source(){ return source; }
            public UUID courier(){ throw new SecurityException(); }
            public UUID cashier(){ throw new SecurityException(); }
            public UUID station(){ throw new SecurityException(); }
            public <V> V execute(RemittanceAccess.Action action,RemittanceWorkflow.Work<V> op){ throw new SecurityException(); }
            public <V> V freight(IsolatedReconciliationIssuer issuer,FreightAdjustmentAccess.Binding op,
                    Function<FreightAdjustmentAccess,V> work){ throw new SecurityException(); }
            public <V> V settle(IsolatedReconciliationIssuer issuer,CodSettlementAccess.Operation op,
                    Function<CodSettlementAccess,V> work){ throw new SecurityException(); }
            public <V> V reconcile(IsolatedReconciliationIssuer issuer,CodReconciliationAccess.Action action,
                    UUID org,Function<CodReconciliationAccess,V> work) throws Exception {
                if(action!=CodReconciliationAccess.Action.READ)throw new SecurityException();
                var request=UUID.randomUUID();
                var http=new MockHttpServletRequest("POST","");
                http.setSecure(true);
                http.addHeader("Authorization","Bearer "+token);
                http.addHeader("Origin",ORIGIN);
                http.setCookies(new Cookie("__Host-argopost.finance.csrf",challenge.cookie()));
                http.addHeader("X-CSRF-Token",challenge.token());
                try(var ignored=staff.enter(request,token,reader.sessionId(),http)){
                    return finance.execute(token,request,session->issuer.issue(session,action,org,work));
                }
            }
        };
    }

    public static <T> T signedControl(Session session, IsolatedReconciliationIssuer issuer,
            com.elogistic.backend.finance.api.CodCaseAccess.Assignment assigned, List<UUID> others,
            Function<com.elogistic.backend.finance.api.CodCaseAccess,T> record,
            boolean revoke) throws Exception {
        var op=assigned.binding();
        if(op.action()!=com.elogistic.backend.finance.api.CodCaseAccess.Action.COD_CONTROL_RECORD)
            throw new SecurityException();
        var realm=new org.springframework.jdbc.core.JdbcTemplate(session.source()).queryForObject(
                "SELECT identity.workforce_realm('TEST')",UUID.class);
        var start=java.time.Instant.now().minusSeconds(1);
        var until=start.plusSeconds(90);
        issuer.append(new IsolatedReconciliationIssuer.Duty(UUID.randomUUID(),1,realm,op.scopeId(),
                assigned.actorId(),start,until,java.util.Set.of(
                    IsolatedReconciliationIssuer.Permission.COD_RECONCILIATION_READ),false));
        issuer.assignCase(new IsolatedReconciliationIssuer.CaseDuty(
                realm,assigned,start,until,java.util.Set.copyOf(others)));
        return issuer.issueCase(session,op,access->{
            var result=record.apply(access);
            if(revoke)issuer.revokeCase(assigned.assignmentId(),assigned.version());
            return result;
        });
    }

    /** Isolated PG only. Uses the existing Finance login and no additional grant. */
    public static <T> void signedPreview(DataSource source, AccessGrant reader, UUID organization, UUID id,
            Function<CodReconciliationAccess,T> preview, T expected) throws Exception {
        var clock=Clock.systemUTC();
        var transport=reviewSession(source,reader);
        var realm=new org.springframework.jdbc.core.JdbcTemplate(source).queryForObject(
                "SELECT identity.workforce_realm('TEST')",UUID.class);
        var issuer=new IsolatedReconciliationIssuer(source,Map.of(reader.accountId(),UUID.randomUUID()));
        var start=clock.instant().minusSeconds(1);
        var permissions=java.util.Set.of(IsolatedReconciliationIssuer.Permission.COD_RECONCILIATION_READ);
        issuer.append(new IsolatedReconciliationIssuer.Duty(id,1,realm,organization,reader.accountId(),
                start,start.plusSeconds(90),permissions,false));
        class Signed {
            T read(UUID requestedOrg, boolean revoke) throws Exception {
                return transport.reconcile(issuer,CodReconciliationAccess.Action.READ,requestedOrg,access->{
                    var result=preview.apply(access);
                    org.junit.jupiter.api.Assertions.assertEquals(expected,result);
                    if(revoke)issuer.append(new IsolatedReconciliationIssuer.Duty(id,2,realm,organization,
                            reader.accountId(),start,start.plusSeconds(90),permissions,true));
                    return result;
                });
            }
        }
        var test=new Signed();
        org.junit.jupiter.api.Assertions.assertEquals(expected,test.read(organization,false));
        org.junit.jupiter.api.Assertions.assertThrows(SecurityException.class,()->test.read(UUID.randomUUID(),false));
        org.junit.jupiter.api.Assertions.assertEquals(expected,test.read(organization,false));
        org.junit.jupiter.api.Assertions.assertThrows(SecurityException.class,()->test.read(organization,true));
        org.junit.jupiter.api.Assertions.assertThrows(SecurityException.class,()->test.read(organization,false));
    }

    public interface Session {
        DataSource source();
        UUID courier();
        UUID cashier();
        UUID station();
        <T> T reconcile(IsolatedReconciliationIssuer issuer, CodReconciliationAccess.Action action,
                        UUID organization, Function<CodReconciliationAccess,T> work) throws Exception;
        <T> T freight(IsolatedReconciliationIssuer issuer, FreightAdjustmentAccess.Binding operation,
                      Function<FreightAdjustmentAccess,T> work) throws Exception;
        <T> T settle(IsolatedReconciliationIssuer issuer, CodSettlementAccess.Operation operation,
                     Function<CodSettlementAccess,T> work) throws Exception;
        <T> T execute(RemittanceAccess.Action operation, RemittanceWorkflow.Work<T> work) throws Exception;
    }

    public static <T> T browserControl(ProductionFinanceChargesGuard guard, IsolatedReconciliationIssuer issuer,
            com.elogistic.backend.identity.api.staff.StaffRequestContext.Request request,
            CodCaseAccess.Binding binding, Function<CodCaseAccess,T> work) {
        if (binding == null || binding.action() != CodCaseAccess.Action.COD_CONTROL_RECORD || work == null)
            throw new SecurityException();
        var route = switch (binding.operation()) {
            case CONFIRM -> ProductionStaffRequestAdmission.FinanceAction.CONTROL_RECORD;
            case RECEIPT -> ProductionStaffRequestAdmission.FinanceAction.CONTROL_RECEIPT;
            default -> throw new SecurityException();
        };
        return guard.organizationFinance(request, binding.scopeId(), route, binding.originalKey(),
                session -> issuer.issueCase(session, binding, work));
    }

    public static <T> T browserReview(ProductionFinanceChargesGuard guard, IsolatedReconciliationIssuer issuer,
            com.elogistic.backend.identity.api.staff.StaffRequestContext.Request request,
            CodCaseAccess.Binding binding,Function<CodCaseAccess,T> work){
        if(binding==null || binding.action()!=CodCaseAccess.Action.COD_CONTROL_RECORD || work==null)
            throw new SecurityException();
        var action=switch(binding.operation()){
            case CONFIRM -> ProductionStaffRequestAdmission.FinanceAction.REVIEW_RECORD;
            case RECEIPT -> ProductionStaffRequestAdmission.FinanceAction.REVIEW_RECEIPT;
            default -> throw new SecurityException();
        };
        return guard.organizationFinance(request,binding.scopeId(),action,binding.originalKey(),
            session->issuer.issueCase(session,binding,work));
    }

    public static <T> T browserFreight(ProductionFinanceChargesGuard guard,IsolatedReconciliationIssuer issuer,
            com.elogistic.backend.identity.api.staff.StaffRequestContext.Request request,
            FreightAdjustmentAccess.Binding binding,Function<FreightAdjustmentAccess,T> work){
        if(binding==null || work==null)throw new SecurityException();
        var action=switch(binding.action()){
            case APPROVE -> ProductionStaffRequestAdmission.FinanceAction.FREIGHT_APPROVE;
            case RECEIPT -> ProductionStaffRequestAdmission.FinanceAction.FREIGHT_RECEIPT;
            default -> throw new SecurityException();
        };
        return guard.freightFinance(request,binding.obligation(),action,binding.originalKey(),
            session->issuer.issueFreight(session,binding,work));
    }

    @FunctionalInterface
    public interface Scenario {
        void run(Session session) throws Exception;
    }

    public static void verify(DataSource source, AccessGrant courier, AccessGrant cashier,
                              UUID station, Scenario scenario) throws Exception {
        var clock = Clock.systemUTC();
        var nativeTokens = tokens("COURIER");
        var financeTokens = tokens("FINANCE");
        var nativeToken = nativeTokens.issue(courier);
        var financeToken = financeTokens.issue(cashier);
        var browser = new JdbcIdentityBrowserState(source, IdentitySessionStorage.FINANCE);
        var staff = ProductionStaffRequestAdmission.finance(browser, ORIGIN);
        var challenge = browser.rebind(null, cashier.sessionId());
        var mobile = new ProductionCourierRequestAdmission(new IdentityRateLimiter() {
            public Reservation reserve(List<Subject> subjects) { throw new AssertionError("No refresh in fixture"); }
            public int cleanup() { throw new AssertionError("No cleanup via request admission"); }
        });
        var finance = JdbcFinanceChargesAdmission.cashier(source, verifier(financeTokens), staff::authorizeCashier, clock);
        var workflow = new RemittanceWorkflow(
                new JdbcCourierAdmission(source, verifier(nativeTokens), mobile, clock),
                finance,
                JdbcStationReceivingScope.remittanceStations(source, () -> true));
        var owner = Thread.currentThread();
        class Bound implements Session {
            boolean active = true;
            public DataSource source() { return source; }
            public UUID courier() { return courier.accountId(); }
            public UUID cashier() { return cashier.accountId(); }
            public UUID station() { return station; }
            public <T> T reconcile(IsolatedReconciliationIssuer issuer, CodReconciliationAccess.Action action,
                                   UUID organization, Function<CodReconciliationAccess,T> work) throws Exception {
                return signed(session -> issuer.issue(session, action, organization, work));
            }
            public <T> T settle(IsolatedReconciliationIssuer issuer, CodSettlementAccess.Operation operation,
                                Function<CodSettlementAccess,T> work) throws Exception {
                return signed(session -> issuer.issueSettlement(session, operation, work));
            }
            public <T> T freight(IsolatedReconciliationIssuer issuer, FreightAdjustmentAccess.Binding operation,
                                 Function<FreightAdjustmentAccess,T> work) throws Exception {
                if (operation.action() == FreightAdjustmentAccess.Action.PREVIEW) {
                    var charges = new JdbcFinanceChargesAdmission(source, verifier(financeTokens),
                            staff::authorizeCashier, clock, "TEST");
                    return withRequest(request -> charges.execute(financeToken, request,
                            context -> issuer.previewFreight(charges, context, operation, work)));
                }
                return signed(session -> issuer.issueFreight(session, operation, work));
            }
            private <T> T signed(Function<CashierAdmission.Session,T> work) throws Exception {
                return withRequest(request -> finance.execute(financeToken, request, work));
            }
            private <T> T withRequest(Function<UUID,T> run) throws Exception {
                if (Thread.currentThread() != owner || !active || TransactionSynchronizationManager.isActualTransactionActive())
                    throw new IllegalStateException("REMITTANCE_FIXTURE_SCOPE");
                var request = UUID.randomUUID();
                var http = new MockHttpServletRequest("POST", "");
                http.setSecure(true);
                http.addHeader("Authorization", "Bearer " + financeToken);
                http.addHeader("Origin", ORIGIN);
                http.setCookies(new Cookie("__Host-argopost.finance.csrf", challenge.cookie()));
                http.addHeader("X-CSRF-Token", challenge.token());
                try (var ignored = staff.enter(request, financeToken, cashier.sessionId(), http)) {
                    return run.apply(request);
                }
            }
            public <T> T execute(RemittanceAccess.Action action, RemittanceWorkflow.Work<T> work) throws Exception {
                if (Thread.currentThread() != owner || !active || TransactionSynchronizationManager.isActualTransactionActive())
                    throw new IllegalStateException("REMITTANCE_FIXTURE_SCOPE");
                var request = UUID.randomUUID();
                var http = new MockHttpServletRequest();
                http.setSecure(true);
                http.setMethod(switch (action) {
                    case CASHIER_HISTORY, COURIER_HISTORY -> "GET";
                    case SUBMIT, COUNT, CLOSE -> "POST";
                });
                RemittanceWorkflow.Work<T> checked = (actor, proof) -> {
                    action.requireScope(TransactionSynchronizationManager.getResource(source), proof, actor, station);
                    return work.apply(actor, proof);
                };
                if (action == RemittanceAccess.Action.COURIER_HISTORY || action == RemittanceAccess.Action.SUBMIT) {
                    http.addHeader("Authorization", "Bearer " + nativeToken);
                    try (var ignored = mobile.enter(request, http, nativeToken, courier.sessionId())) {
                        return workflow.courier(nativeToken, request, station, action, checked);
                    }
                }
                http.addHeader("Authorization", "Bearer " + financeToken);
                http.addHeader("Origin", ORIGIN);
                http.setCookies(new Cookie("__Host-argopost.finance.csrf", challenge.cookie()));
                http.addHeader("X-CSRF-Token", challenge.token());
                try (var ignored = staff.enter(request, financeToken, cashier.sessionId(), http)) {
                    return workflow.cashier(financeToken, request, station, action, checked);
                }
            }
        }
        var bound = new Bound();
        try { scenario.run(bound); }
        finally { bound.active = false; }
    }

    public interface ShiftSession {
        <T> T directory(UUID station, java.util.function.Function<java.util.function.BiConsumer<Object, UUID>, T> work) throws Exception;
        java.util.List<com.elogistic.backend.identity.api.finance.CashierShiftPeople.Candidate> candidates(UUID site) throws Exception;
        UUID manager();
        UUID cashier();
        UUID station();
        <T> T execute(Action action, BiFunction<UUID, CashierShiftAccess, T> work) throws Exception;
        <T> T count(CashierShiftWorkflow.CountWork<T> work) throws Exception;
    }

    @FunctionalInterface
    public interface ShiftScenario {
        void run(ShiftSession session, IsolatedCashierShiftPeople people) throws Exception;
    }

    public static void verifyShift(DataSource source, AccessGrant manager, AccessGrant cashier,
                                   UUID station, ShiftScenario scenario) throws Exception {
        var clock = Clock.systemUTC();
        var users = new IsolatedCashierShiftPeople(source);
        var ops = new StaffTransport(source, manager, true);
        var finance = new StaffTransport(source, cashier, false);
        var cashiers = JdbcFinanceChargesAdmission.cashier(source, verifier(finance.keys),
                finance.requests::authorizeCashier, clock);
        var remit = new RemittanceWorkflow(new JdbcCourierAdmission(source, verifier(tokens("COURIER")),
                (request, session) -> { throw new SecurityException(); }, clock), cashiers,
                JdbcStationReceivingScope.remittanceStations(source, () -> true));
        var shifts = new CashierShiftWorkflow(
                new JdbcOperationalStaffAdmission(source, verifier(ops.keys), ops.requests, clock),
                cashiers, JdbcStationReceivingScope.cashierShiftStations(source, () -> true), users, remit);
        var assignments = new StationCashierAssignmentWorkflow(shifts);
        var thread = Thread.currentThread();
        class Bound implements ShiftSession {
            boolean active = true;
            public java.util.List<com.elogistic.backend.identity.api.finance.CashierShiftPeople.Candidate> candidates(UUID site) throws Exception {
                current();
                UUID request = UUID.randomUUID();
                try (var ignored = ops.enter(request)) {
                    return assignments.candidates(ops.token, request, site).stream()
                            .map(row -> new com.elogistic.backend.identity.api.finance.CashierShiftPeople.Candidate(
                                    row.accountId(), row.displayName())).toList();
                }
            }
            public <T> T directory(UUID site, java.util.function.Function<java.util.function.BiConsumer<Object, UUID>, T> work) throws Exception {
                current();
                UUID request = UUID.randomUUID();
                try (var ignored = ops.enter(request)) {
                    var path = "/api/v1/ops/sites/" + site + "/cashier-shifts/history";
                    ops.http.setRequestURI(path);
                    ops.http.setContentType("application/json");
                    ops.requests.bindCashierAssignment(path, () -> true);
                    return assignments.withDirectory(ops.token, request, site, proof -> work.apply(proof::requireManager));
                }
            }
            public UUID manager() { return manager.accountId(); }
            public UUID cashier() { return cashier.accountId(); }
            public UUID station() { return station; }
            private void current() {
                if (!active || Thread.currentThread() != thread || TransactionSynchronizationManager.isActualTransactionActive())
                    throw new IllegalStateException("SHIFT_FIXTURE_SCOPE");
            }
            public <T> T execute(Action action, BiFunction<UUID, CashierShiftAccess, T> work) throws Exception {
                current();
                var transport = action == Action.OPEN ? finance : ops;
                UUID request = UUID.randomUUID();
                try (var ignored = transport.enter(request)) {
                    return action == Action.OPEN
                            ? shifts.withCashier(transport.token, request, station, action, work)
                            : assignments.withAssignment(transport.token, request, station, cashier(), action, work);
                }
            }
            public <T> T count(CashierShiftWorkflow.CountWork<T> work) throws Exception {
                current();
                UUID request = UUID.randomUUID();
                try (var ignored = finance.enter(request)) {
                    return shifts.withCount(finance.token, request, station, work);
                }
            }
        }
        var bound = new Bound();
        try { scenario.run(bound, users); }
        finally { bound.active = false; }
    }

    private static final class StaffTransport {
        private final ProductionAccessTokens keys;
        private final String token;
        private final UUID session;
        private final ProductionStaffRequestAdmission requests;
        private final MockHttpServletRequest http = new MockHttpServletRequest();

        StaffTransport(DataSource source, AccessGrant grant, boolean ops) throws Exception {
            keys = tokens(ops ? "OPS" : "FINANCE");
            token = keys.issue(grant);
            session = grant.sessionId();
            var storage = ops ? IdentitySessionStorage.OPS : IdentitySessionStorage.FINANCE;
            var browser = new JdbcIdentityBrowserState(source, storage);
            requests = ops ? new ProductionStaffRequestAdmission(browser, ORIGIN, true)
                    : ProductionStaffRequestAdmission.finance(browser, ORIGIN);
            var challenge = browser.rebind(null, session);
            http.setSecure(true);
            http.setMethod("POST");
            http.addHeader("Authorization", "Bearer " + token);
            http.addHeader("Origin", ORIGIN);
            http.setCookies(new Cookie(ops ? "__Host-argopost.ops.csrf" : "__Host-argopost.finance.csrf",
                    challenge.cookie()));
            http.addHeader("X-CSRF-Token", challenge.token());
        }
        AutoCloseable enter(UUID request) { return requests.enter(request, token, session, http); }
    }

    private static CustomerAccessVerifier verifier(ProductionAccessTokens tokens) {
        return encoded -> {
            var c = tokens.verify(encoded);
            return new CustomerAccessVerifier.Claim(c.sessionId(), c.accountId(), c.authVersion(), c.issuedAt(), c.expiresAt());
        };
    }

    static ProductionAccessTokens tokens(String audience) throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(3072);
        var pair = generator.generateKeyPair();
        return new ProductionAccessTokens("isolated-fixture", audience, "test", (RSAPrivateKey) pair.getPrivate(),
                Map.of("test", (RSAPublicKey) pair.getPublic()), Clock.systemUTC());
    }
}
