package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.orders.api.CustomerReturnRequests;
import com.elogistic.backend.orders.api.CustomerReturnRequests.Command;
import com.elogistic.backend.orders.api.CustomerReturnRequests.Receipt;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

/** T14 isolated driver. Identity issues the transaction, Merchant locks membership and
 * Orders verifies the claimed scope against Booking. No session or body-supplied actor override. */
public final class CustomerReturnWorkflow {
    private final CustomerShipmentActionAdmission actions;
    private final CustomerReturnRequests orders;

    public CustomerReturnWorkflow(DataSource source, CustomerAdmission admission, BusinessWorkspaces merchants,
                                  CustomerReturnRequests orders) {
        actions=new CustomerShipmentActionAdmission(source,admission,merchants);
        this.orders=Objects.requireNonNull(orders);
    }

    public Receipt request(CustomerRequestContext.Request session, UUID organization, UUID facility, Command command) {
        return execute(session,organization,facility,command,true).orElseThrow();
    }

    public Optional<Receipt> receipt(CustomerRequestContext.Request session, UUID organization, UUID facility,
                                     Command command) {
        return execute(session,organization,facility,command,false);
    }

    public Optional<CustomerReturnRequests.Submitted> history(CustomerRequestContext.Request session,
            UUID organization, UUID facility, UUID shipment) {
        if(!(orders instanceof CustomerReturnRequests.History history))throw new IllegalStateException("RETURN_HISTORY_UNAVAILABLE");
        return actions.execute(session,organization,facility,shipment,(access,activity)->history.latest(access,shipment));
    }

    public CustomerReturnRequests.Selection preview(CustomerRequestContext.Request session,UUID organization,
            UUID facility,CustomerReturnRequests.Selection selection) {
        if(!(orders instanceof CustomerReturnRequests.Preview preview))throw new IllegalStateException("RETURN_PREVIEW_UNAVAILABLE");
        return actions.execute(session,organization,facility,selection.shipment(),
                (access,activity)->preview.preview(access,selection));
    }

    private Optional<Receipt> execute(CustomerRequestContext.Request session, UUID organization, UUID facility,
                                       Command command, boolean create) {
        return actions.execute(session,organization,facility,command.shipment(),(access,recordActivity)->{
            // The lookup holds the same actor/key lock until the outer transaction commits.
            var saved=orders.receipt(access,command);
            if (create && saved.isEmpty()) {
                saved=Optional.of(orders.request(access,command));
                recordActivity.run();
            }
            return saved;
        });
    }
}
