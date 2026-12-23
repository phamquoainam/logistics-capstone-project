package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.orders.api.CustomerReturnRequests;
import com.elogistic.backend.orders.api.CustomerCancellations;
import java.util.function.Function;
import com.elogistic.backend.orders.api.CustomerReturnRequests.Requester;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Isolated customer shipment actions. The proof is valid only in this admission and Merchant scope. */
public final class CustomerShipmentActionAdmission {
    private final DataSource source;
    private final CustomerAdmission admission;
    private final BusinessWorkspaces merchants;

    public CustomerShipmentActionAdmission(DataSource source, CustomerAdmission admission, BusinessWorkspaces merchants) {
        this.source=Objects.requireNonNull(source);
        this.admission=Objects.requireNonNull(admission);
        this.merchants=Objects.requireNonNull(merchants);
    }

    public <T> T execute(CustomerRequestContext.Request session, UUID organization, UUID facility, UUID shipmentId,
                         BiFunction<CustomerReturnRequests.Access,Runnable,T> work) {
        if ((organization==null)!=(facility==null)) throw denied();
        if (organization==null)
            return admission.execute(session.encodedAccess(),session.requestId(),Set.of(),
                    context->invoke(context,null,null,null,shipmentId,work));
        var owners=admission.execute(session.encodedAccess(),session.requestId(),Set.of(),
                context->merchants.references(actor(context),organization));
        return admission.execute(session.encodedAccess(),session.requestId(),owners,context->
                merchants.inOrganization(actor(context),organization,
                        scope->invoke(context,organization,facility,scope,shipmentId,work)));
    }

    private BusinessWorkspaces.Access actor(CustomerAdmission.Context context) {
        return new BusinessWorkspaces.Access() {
            public UUID accountId() { requireCurrent(); return context.actor().accountId(); }
            public void requireCurrent() { admission.requireCurrent(context); }
            public boolean eligibleAccount(UUID account) {
                requireCurrent();
                var subject=context.subjects().get(account);
                return subject!=null && subject.eligible();
            }
        };
    }

    public <T> T readCancellation(CustomerRequestContext.Request session, UUID organization, UUID shipment,
                                 Function<CustomerCancellations.StatusAccess,T> work) {
        if (organization==null)
            return admission.execute(session.encodedAccess(),session.requestId(),Set.of(),
                    context->readCancellation(context,null,null,shipment,work));
        var owners=admission.execute(session.encodedAccess(),session.requestId(),Set.of(),
                context->merchants.references(actor(context),organization));
        return admission.execute(session.encodedAccess(),session.requestId(),owners,context->
                merchants.inOrganization(actor(context),organization,
                        scope->readCancellation(context,organization,scope,shipment,work)));
    }

    private <T> T readCancellation(CustomerAdmission.Context context, UUID organization,
                                  BusinessWorkspaces.Scope scope, UUID shipment,
                                  Function<CustomerCancellations.StatusAccess,T> work) {
        var resource=TransactionSynchronizationManager.getResource(source);
        if (resource==null || !context.actor().eligible() || organization!=null && scope==null) throw denied();
        var membership=scope==null?null:scope.context();
        UUID[] resolved={null};
        CustomerCancellations.StatusAccess access=(candidate,id,facility)->{
            admission.requireCurrent(context);
            if(candidate!=resource || resource!=TransactionSynchronizationManager.getResource(source)
                    || !shipment.equals(id))throw denied();
            if(scope==null){if(facility!=null)throw denied();}
            else{
                scope.requireCurrent();
                if(!membership.equals(scope.context()) || !organization.equals(membership.organizationId()))throw denied();
                // Null is discovery only. Orders must resolve the immutable Booking Facility before returning data.
                if(facility!=null){
                    if(!scope.permits("shipment.actions.manage",facility))throw denied();
                    scope.requireActiveFacility(facility);resolved[0]=facility;
                }
            }
            return new CustomerCancellations.StatusIdentity(context.actor().accountId(),context.sessionId(),organization);
        };
        var result=work.apply(access);
        if(scope!=null && resolved[0]==null)throw denied();
        access.requireCurrent(resource,shipment,resolved[0]);
        return result;
    }

    private <T> T invoke(CustomerAdmission.Context context, UUID organization, UUID facility,
                         BusinessWorkspaces.Scope scope, UUID shipmentId,
                         BiFunction<CustomerReturnRequests.Access,Runnable,T> work) {
        admission.requireCurrent(context);
        var holder=TransactionSynchronizationManager.getResource(source);
        if (holder==null || !context.actor().eligible() || (organization!=null && scope==null)) throw denied();
        var who=new Requester(context.actor().accountId(),context.sessionId(),organization,facility);
        var membership=scope==null?null:scope.context();
        CustomerReturnRequests.Access access=(resource,shipment)->{
            admission.requireCurrent(context);
            if (resource!=holder || holder!=TransactionSynchronizationManager.getResource(source)
                    || !shipmentId.equals(shipment)) throw denied();
            if (scope!=null) {
                scope.requireCurrent();
                if (membership==null || !membership.equals(scope.context())
                        || !organization.equals(membership.organizationId())
                        || !scope.permits("shipment.actions.manage",facility)) throw denied();
                scope.requireActiveFacility(facility);
            }
            return who;
        };
        access.requireCurrent(holder,shipmentId);
        T result=work.apply(access,()->{
            access.requireCurrent(holder,shipmentId);
            admission.meaningfulAction(context);
        });
        access.requireCurrent(holder,shipmentId);
        return result;
    }

    private static SecurityException denied() { return new SecurityException("RETURN_REQUEST_DENIED"); }
}
