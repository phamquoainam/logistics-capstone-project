package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.orders.api.CustomerReturnRequests;
import com.elogistic.backend.orders.api.CustomerReturnRequests.Command;
import com.elogistic.backend.orders.api.CustomerReturnRequests.Receipt;
import com.elogistic.backend.orders.api.CustomerReturnRequests.Requester;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** T14 isolated driver. Identity issues the transaction, Merchant locks membership and
 * Orders verifies the claimed scope against Booking. No session or body-supplied actor override. */
public final class CustomerReturnWorkflow {
    private final DataSource source;
    private final CustomerAdmission admission;
    private final BusinessWorkspaces merchants;
    private final CustomerReturnRequests orders;

    public CustomerReturnWorkflow(DataSource source, CustomerAdmission admission, BusinessWorkspaces merchants,
                                  CustomerReturnRequests orders) {
        this.source=Objects.requireNonNull(source);
        this.admission=Objects.requireNonNull(admission);
        this.merchants=Objects.requireNonNull(merchants);
        this.orders=Objects.requireNonNull(orders);
    }

    public Receipt request(CustomerRequestContext.Request session, UUID organization, UUID facility, Command command) {
        return execute(session,organization,facility,command,true).orElseThrow();
    }

    public Optional<Receipt> receipt(CustomerRequestContext.Request session, UUID organization, UUID facility,
                                     Command command) {
        return execute(session,organization,facility,command,false);
    }

    private Optional<Receipt> execute(CustomerRequestContext.Request session, UUID organization, UUID facility,
                                       Command command, boolean create) {
        if ((organization==null)!=(facility==null)) throw denied();
        if (organization==null)
            return admission.execute(session.encodedAccess(),session.requestId(),Set.of(),
                    context->invoke(context,null,null,null,command,create));
        var owners=admission.execute(session.encodedAccess(),session.requestId(),Set.of(),
                context->merchants.references(actor(context),organization));
        return admission.execute(session.encodedAccess(),session.requestId(),owners,context->
                merchants.inOrganization(actor(context),organization,
                        scope->invoke(context,organization,facility,scope,command,create)));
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

    private Optional<Receipt> invoke(CustomerAdmission.Context context, UUID organization, UUID facility,
                                     BusinessWorkspaces.Scope scope, Command command, boolean create) {
        admission.requireCurrent(context);
        var holder=TransactionSynchronizationManager.getResource(source);
        if (holder==null || !context.actor().eligible() || (organization!=null && scope==null)) throw denied();
        var who=new Requester(context.actor().accountId(),context.sessionId(),organization,facility);
        var membership=scope==null?null:scope.context();
        CustomerReturnRequests.Access access=(resource,shipment)->{
            admission.requireCurrent(context);
            if (resource!=holder || holder!=TransactionSynchronizationManager.getResource(source)
                    || !command.shipment().equals(shipment)) throw denied();
            if (scope!=null) {
                scope.requireCurrent();
                if (membership==null || !membership.equals(scope.context())
                        || !organization.equals(membership.organizationId())
                        || !scope.permits("shipment.actions.manage",facility)) throw denied();
                scope.requireActiveFacility(facility);
            }
            return who;
        };
        access.requireCurrent(holder,command.shipment());
        // The receipt lookup holds the same actor/key lock until the outer transaction commits.
        var saved=orders.receipt(access,command);
        if (create && saved.isEmpty()) {
            saved=Optional.of(orders.request(access,command));
            admission.meaningfulAction(context);
        }
        access.requireCurrent(holder,command.shipment());
        return saved;
    }

    private static SecurityException denied() { return new SecurityException("RETURN_REQUEST_DENIED"); }
}
