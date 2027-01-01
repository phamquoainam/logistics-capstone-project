package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.*;
import com.elogistic.backend.identity.api.finance.FinanceDutyAdmission;
import com.elogistic.backend.identity.api.finance.FinanceDutyAdmission.*;
import com.elogistic.backend.identity.api.staff.StaffRequestContext.Request;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Translate the exact signed request's TEST duty into callbacks, never into transferable credentials. */
@Configuration(proxyBeanMethods=false)
@org.springframework.context.annotation.Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="shipping.pilot.unified-cod-enabled", havingValue="true")
class UnifiedFinanceAdmissions implements ReconciliationReceiptHttp.ReadAdmission,
        ReconciliationCloseHttp.CloseAdmission, SettlementPreviewHttp.ReadAdmission,
        SettlementPreparationHttp.Admission, SettlementApprovalHttp.Admission, SettlementPayoutHttp.Admission {
    private final FinanceDutyAdmission issuer;
    private final CodBeneficiaryScope scopes;

    UnifiedFinanceAdmissions(FinanceDutyAdmission issuer, CodBeneficiaryScope scopes) {
        this.issuer=issuer;
        this.scopes=scopes;
    }

    private <T> T issue(Request request, Target target, Function<Proof,T> work) {
        return issuer.execute(request,target,proof->{
            var resource=proof.resource();
            var grant=proof.requireCurrent(resource);
            scopes.requireCurrent(resource,grant.beneficiary(),grant.kind()==Kind.PERSONAL);
            var result=work.apply(proof);
            if (!grant.equals(proof.requireCurrent(resource))) throw new SecurityException();
            return result;
        });
    }

    @Bean static CodBeneficiaryScope.PayoutPlan unifiedPayoutPlan(FinanceDutyAdmission issuer) {
        return (resource,beneficiary,reviewer,participants,payer,assignment,version) ->
                issuer.requirePayoutPlan(resource,beneficiary,reviewer,participants,payer,assignment,version)==Kind.PERSONAL;
    }

    @Override public <T> T read(Request request, UUID scope, Function<CodReconciliationAccess,T> work) {
        return reconciliation(request,scope,null,work);
    }
    @Override public CodReconciliationReceipts.Receipt close(Request request, UUID scope, UUID key,
            Function<CodReconciliationAccess,CodReconciliationReceipts.Receipt> work) {
        if (key==null) throw new SecurityException();
        return reconciliation(request,scope,key,work);
    }
    private <T> T reconciliation(Request request, UUID scope, UUID key, Function<CodReconciliationAccess,T> work) {
        var target=new Target(key==null ? Action.READ : Action.CLOSE,scope,key,null,0);
        return issue(request,target,proof->work.apply(new CodReconciliationAccess() {
            public Assignment requireCurrent(Object resource,UUID owner) {
                var d=proof.requireCurrent(resource);
                if (!d.beneficiary().equals(owner)) throw new SecurityException();
                return new Assignment(d.actor(),d.assignment(),d.version(),owner,key==null ? Action.READ : Action.CLOSE);
            }
            public void requireDistinct(Object resource,UUID owner,List<UUID> accounts) {
                if (requireCurrent(resource,owner).action()!=Action.CLOSE) throw new SecurityException();
                proof.requireDistinct(resource,accounts);
            }
        }));
    }

    @Bean DiscrepancyResolutionHttp.Admission unifiedResolutions() {
        return (request,binding,work)->{
            if (binding.action()!=CodCaseAccess.Action.COD_DISCREPANCY_RESOLVE) throw new SecurityException();
            var action=binding.operation()==CodCaseAccess.Operation.CONFIRM ? Action.RESOLVE : Action.RESOLUTION_RECEIPT;
            return issueCase(request,binding,action,work);
        };
    }
    @Bean ReconciliationControlHttp.Admission unifiedControls() {
        return (request,binding,work)->control(request,binding,false,work);
    }
    @Bean ReconciliationReviewEvidenceHttp.Admission unifiedReview() {
        return (request,binding,work)->control(request,binding,true,work);
    }
    private <T> T control(Request request,CodCaseAccess.Binding binding,boolean review,Function<CodCaseAccess,T> work) {
        if (binding.action()!=CodCaseAccess.Action.COD_CONTROL_RECORD) throw new SecurityException();
        boolean record=binding.operation()==CodCaseAccess.Operation.CONFIRM;
        var action=review ? (record ? Action.REVIEW_RECORD : Action.REVIEW_RECEIPT)
                          : (record ? Action.CONTROL_RECORD : Action.CONTROL_RECEIPT);
        return issueCase(request,binding,action,work);
    }

    private <T> T issueCase(Request request,CodCaseAccess.Binding binding,Action action,Function<CodCaseAccess,T> work) {
        var target=new Target(action,binding.scopeId(),binding.originalKey(),binding.caseId(),binding.revision());
        return issue(request,target,proof->work.apply(new CodCaseAccess() {
            public Assignment requireCurrent(Object resource,Binding expected) {
                if (!binding.equals(expected)) throw new SecurityException();
                var d=proof.requireCurrent(resource);
                return new Assignment(d.actor(),d.assignment(),d.version(),binding);
            }
            public void requireDistinct(Object resource,Binding expected,List<UUID> accounts) {
                requireCurrent(resource,expected);
                proof.requireDistinct(resource,accounts);
            }
        }));
    }

    @Bean FreightDeductionHttp.Admission unifiedFreight() {
        return (request,obligation,action,key,work)->{
            var route=switch(action) {
                case APPROVE -> Action.FREIGHT_APPROVE;
                case RECEIPT -> Action.FREIGHT_RECEIPT;
                default -> throw new SecurityException();
            };
            return issue(request,new Target(route,obligation,key,null,0),proof->{
                var d=proof.requireCurrent(proof.resource());
                var binding=new FreightAdjustmentAccess.Binding(d.beneficiary(),d.shipment(),obligation,action,key);
                return work.apply((resource,expected)->{
                    if (!binding.equals(expected) || !d.equals(proof.requireCurrent(resource))) throw new SecurityException();
                    return new FreightAdjustmentAccess.Assignment(d.actor(),d.assignment(),d.version(),binding);
                },binding);
            });
        };
    }

    @Override public <T> T read(Request request,CodSettlementAccess.Operation op,Function<CodSettlementAccess,T> work) {
        return settle(request,op,CodSettlementAccess.Action.READ,work);
    }
    @Override public <T> T prepare(Request request,CodSettlementAccess.Operation op,Function<CodSettlementAccess,T> work) {
        return settle(request,op,CodSettlementAccess.Action.PREPARE,work);
    }
    @Override public <T> T approve(Request request,CodSettlementAccess.Operation op,Function<CodSettlementAccess,T> work) {
        return settle(request,op,CodSettlementAccess.Action.APPROVE,work);
    }
    @Override public <T> T payout(Request request,CodSettlementAccess.Operation op,Function<CodSettlementAccess,T> work) {
        return settle(request,op,CodSettlementAccess.Action.PAYOUT,work);
    }
    private <T> T settle(Request request,CodSettlementAccess.Operation op,CodSettlementAccess.Action expected,
                         Function<CodSettlementAccess,T> work) {
        if (op.action()!=expected) throw new SecurityException();
        var action=switch(expected) {
            case READ -> Action.SETTLEMENT;
            case PREPARE -> Action.SETTLEMENT_PREPARE;
            case APPROVE -> Action.SETTLEMENT_APPROVE;
            case PAYOUT -> Action.SETTLEMENT_PAYOUT;
        };
        return issue(request,new Target(action,op.organization(),op.key(),null,0),proof->work.apply(new CodSettlementAccess() {
            public Assignment requireCurrent(Object resource,Operation actual) {
                if (!op.equals(actual)) throw new SecurityException();
                var d=proof.requireCurrent(resource);
                return new Assignment(d.actor(),d.assignment(),d.version(),op);
            }
            public void requireDistinct(Object resource,Operation actual,UUID approvalAccount) {
                if (requireCurrent(resource,actual).operation().action()!=Action.PAYOUT) throw new SecurityException();
                proof.requireDistinct(resource,List.of(approvalAccount));
            }
        }));
    }
}
