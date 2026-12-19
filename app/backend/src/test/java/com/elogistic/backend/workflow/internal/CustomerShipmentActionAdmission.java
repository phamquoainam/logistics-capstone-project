package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.orders.api.CustomerReturnRequests;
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
