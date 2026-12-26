package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.ReturnHandovers;
import com.elogistic.backend.dispatch.api.ReturnHandovers.*;
import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit TEST composition. Recipient confirms first; independent Station completes later.
 * Identity owns admission, Orders owns approval/coverage, Dispatch owns exact custody/mandate/SoD.
 * Explicit default-off configuration requires a genuine Orders issuer. Receipt lookup precedes a write. */
public final class ReturnHandoverWorkflow {
    private final DataSource source;
    private final CustomerAdmission customers;
    private final OperationalStaffAdmission operations;
    private final ReturnHandoverReads.Approval approvals;
    private final ReturnHandovers handovers;
    public ReturnHandoverWorkflow(DataSource source,CustomerAdmission customers,OperationalStaffAdmission operations,
                                 ReturnHandoverReads.Approval approvals,ReturnHandovers handovers) {
        this.source=Objects.requireNonNull(source);this.customers=Objects.requireNonNull(customers);
        this.operations=Objects.requireNonNull(operations);this.approvals=Objects.requireNonNull(approvals);
        this.handovers=Objects.requireNonNull(handovers);
    }
    public Current recipientCurrent(CustomerRequestContext.Request request,Selection selected) {
        return customer(request,selected,a->handovers.current(a,selected));
    }
    /** Screen discovery uses the genuine request reference; clients never look up or guess Station IDs. */
    public Current recipientCurrent(CustomerRequestContext.Request request,UUID action,UUID shipment) {
        return customer(request,current->discovered(current,action,shipment,null));
    }
    public Receipt confirmRecipient(CustomerRequestContext.Request request,Command command) {
        if(command.confirmation()!=null)throw unavailable();
        return customer(request,command.selected(),a->{
            var prior=handovers.recipientReceipt(a,command);
            if(prior.isPresent())return prior.orElseThrow();
            return handovers.confirmRecipient(a,command);
        });
    }
    public Optional<Receipt> recipientReceipt(CustomerRequestContext.Request request,Command command) {
        if(command.confirmation()!=null)throw unavailable();
        return customer(request,command.selected(),a->handovers.recipientReceipt(a,command));
    }
    public Current stationCurrent(StaffRequestContext.Request request,Selection selected) {
        return station(request,selected,a->handovers.current(a,selected));
    }
    public Current stationCurrent(StaffRequestContext.Request request,UUID station,UUID action,UUID shipment) {
        return station(request,current->discovered(current,action,shipment,station));
    }
    public Receipt completeHandover(StaffRequestContext.Request request,Command command) {
        if(command.confirmation()==null)throw unavailable();
        return station(request,command.selected(),a->{
            var prior=handovers.handoverReceipt(a,command);
            if(prior.isPresent())return prior.orElseThrow();
            return handovers.completeHandover(a,command);
        });
    }
    public Optional<Receipt> handoverReceipt(StaffRequestContext.Request request,Command command) {
        if(command.confirmation()==null)throw unavailable();
        return station(request,command.selected(),a->handovers.handoverReceipt(a,command));
    }
    private <T> T customer(CustomerRequestContext.Request request,Selection selected,Function<Access,T> work) {
        return customer(request,current->admitted(selected,current,work));
    }
    private <T> T customer(CustomerRequestContext.Request request,Function<Supplier<Subject>,T> work) {
        return customers.execute(request.encodedAccess(),request.requestId(),Set.of(),context->{
            Supplier<Subject> current=()->{
                customers.requireCurrent(context);
                if(!context.actor().eligible())throw unavailable();
                return new Subject(context.actor().accountId(),context.sessionId(),context.actor().securityVersion());
            };
            return work.apply(current);
        });
    }
    private <T> T station(StaffRequestContext.Request request,Selection selected,Function<Access,T> work) {
        return station(request,current->admitted(selected,current,work));
    }
    private <T> T station(StaffRequestContext.Request request,Function<Supplier<Subject>,T> work) {
        return operations.execute(request.encodedAccess(),request.requestId(),context->{
            var resource=TransactionSynchronizationManager.getResource(source);
            return work.apply(()->{
                operations.requireCurrent(context,resource);
                return new Subject(context.actor().accountId(),context.sessionId(),context.actor().securityVersion());
            });
        });
    }
    private Current discovered(Supplier<Subject> current,UUID action,UUID shipment,UUID station) {
        current.get();var resource=TransactionSynchronizationManager.getResource(source);
        var revision=new Revision(action,2);
        var approved=approvals.approved(resource,revision,shipment);
        if(approved==null || !revision.equals(approved.authorization()) || !shipment.equals(approved.booking().shipmentId())
                || !(approved.booking().origin() instanceof ReturnHandoverReads.DropOff point)
                || station!=null && !station.equals(point.originalStation().id()))throw unavailable();
        var selected=new Selection(action,revision.version(),shipment,point.originalStation().id(),point.originalStation().version(),
                approved.parcels().stream().map(p->p.parcelId()).toList());
        current.get();
        return admitted(selected,current,a->handovers.current(a,selected));
    }
    private <T> T admitted(Selection selected,Supplier<Subject> current,Function<Access,T> work) {
        var resource=TransactionSynchronizationManager.getResource(source);
        if(resource==null)throw unavailable();
        var actor=current.get();var thread=Thread.currentThread();
        class Issued implements Access {
            boolean open=true;
            public Subject requireCurrent(Object actual,Selection expected) {
                if(!open || thread!=Thread.currentThread() || resource!=actual
                        || resource!=TransactionSynchronizationManager.getResource(source)
                        || !selected.equals(expected) || !actor.equals(current.get()))throw unavailable();
                return actor;
            }
            public void requireCurrentReturn(Object actual,Selection expected) {
                requireCurrent(actual,expected);
                approvals.requireApproved(actual,new Revision(selected.action(),selected.actionVersion()),
                        selected.shipment(),selected.parcels());
                requireCurrent(actual,expected);
            }
        }
        var access=new Issued();
        try {access.requireCurrent(resource,selected);var result=work.apply(access);
            access.requireCurrent(resource,selected);return result;}
        finally {access.open=false;}
    }
    private static IllegalStateException unavailable(){return new IllegalStateException("RETURN_HANDOVER_UNAVAILABLE");}
}
