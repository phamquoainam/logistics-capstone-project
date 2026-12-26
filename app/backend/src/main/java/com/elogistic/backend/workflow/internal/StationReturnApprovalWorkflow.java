package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.StationHandbackReads;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.RequestedReturns;
import com.elogistic.backend.orders.api.ReturnApprovals;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Handback;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit composition only: independent case duty, genuine Station receipts and owning eligibility.
 * No default bean, duty assignment or permission issuance; receipt misses never write. */
public final class StationReturnApprovalWorkflow {
    private final DataSource source;
    private final OperationalStaffAdmission operations;
    private final RequestedReturns orders;
    private final ReturnApprovals approvals;
    private final ReturnApprovals.Receipts receipts;
    private final ReturnApprovals.Eligibility eligibility;
    private final BiFunction<OpsAccess,UUID,StationHandbackReads> stationReads;

    public StationReturnApprovalWorkflow(DataSource source,OperationalStaffAdmission operations,RequestedReturns orders,
            ReturnApprovals approvals,ReturnApprovals.Eligibility eligibility,
            BiFunction<OpsAccess,UUID,StationHandbackReads> stationReads) {
        this.source=Objects.requireNonNull(source);this.operations=Objects.requireNonNull(operations);
        this.orders=Objects.requireNonNull(orders);this.approvals=Objects.requireNonNull(approvals);
        if(!(approvals instanceof ReturnApprovals.Receipts saved))throw unavailable();
        this.receipts=saved;this.eligibility=Objects.requireNonNull(eligibility);
        this.stationReads=Objects.requireNonNull(stationReads);
    }

    public ReturnApprovals.Receipt approve(StaffRequestContext.Request request,UUID station,ReturnApprovals.Command command) {
        return execute(request,station,command,true).orElseThrow();
    }
    public Optional<ReturnApprovals.Receipt> receipt(StaffRequestContext.Request request,UUID station,ReturnApprovals.Command command) {
        return execute(request,station,command,false);
    }
    public Optional<ReturnApprovals.Receipt> current(StaffRequestContext.Request request,UUID station,Revision action) {
        return review(request,station,action,issued->{
            var saved=orders.currentApproval(issued.access(),action);
            if(saved.isPresent())return saved;
            CurrentReturnEvidence.review(issued.resource(),action,issued.access(),orders,site->{
                if(!station.equals(site))throw unavailable();return issued.physical();
            },received->{
                issued.access().requireEligible(issued.resource(),action,received.stream()
                        .map(r->new Handback(r.parcel(),r.designation(),r.receiptId())).toList());
                return true;
            });
            return Optional.empty();
        });
    }
    private Optional<ReturnApprovals.Receipt> execute(StaffRequestContext.Request request,UUID station,
            ReturnApprovals.Command command,boolean write) {
        Objects.requireNonNull(station);Objects.requireNonNull(command);
        return review(request,station,command.request(),issued->{
            var access=issued.access();
            var saved=receipts.receipt((actual,original)->{
                if(!command.equals(original))throw unavailable();
                return access.requireDuty(actual,original.request());
            },command);
            if(saved.isPresent() || !write)return saved;
            return Optional.of(CurrentReturnEvidence.approve(issued.resource(),command,access,orders,site->{
                if(!station.equals(site))throw unavailable();return issued.physical();
            },approvals));
        });
    }
    private record Review(Object resource,ReturnApprovals.Access access,StationHandbackReads physical) {}
    private <T>T review(StaffRequestContext.Request request,UUID station,Revision action,Function<Review,T> work) {
        Objects.requireNonNull(station);Objects.requireNonNull(action);
        return operations.execute(request.encodedAccess(),request.requestId(),context->{
            var resource=TransactionSynchronizationManager.getResource(source);
            if(resource==null)throw unavailable();
            var actor=new OpsAccess() {
                public UUID accountId(){operations.requireCurrent(context);return context.actor().accountId();}
                public UUID sessionId(){operations.requireCurrent(context);return context.sessionId();}
                public long securityVersion(){operations.requireCurrent(context);return context.actor().securityVersion();}
                public UUID requestId(){operations.requireCurrent(context);return context.requestId();}
                public void requireCurrent(Object actual){if(actual!=resource)throw unavailable();operations.requireCurrent(context,actual);}
            };
            var physical=Objects.requireNonNull(stationReads.apply(actor,station));
            var access=new ReturnApprovals.Access() {
                public ReturnApprovals.Duty requireDuty(Object actual,Revision expected) {
                    actor.requireCurrent(actual);
                    if(!action.equals(expected))throw unavailable();
                    var duty=physical.requireDecisionDuty(actual,expected);
                    if(!duty.actor().equals(actor.accountId()) || !duty.session().equals(actor.sessionId())
                            || duty.authVersion()!=actor.securityVersion())throw unavailable();
                    return duty;
                }
                public void requireEligible(Object actual,Revision action,List<Handback> evidence) {
                    requireDuty(actual,action);eligibility.requireEligible(actual,action,evidence);
                }
            };
            if(!station.equals(orders.receiptStation(access,action)))throw unavailable();
            return work.apply(new Review(resource,access,physical));
        });
    }
    private static IllegalStateException unavailable(){return new IllegalStateException("RETURN_APPROVAL_UNAVAILABLE");}
}
