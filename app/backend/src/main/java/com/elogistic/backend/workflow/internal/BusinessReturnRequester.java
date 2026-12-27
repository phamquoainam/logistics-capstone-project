package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.customer.CustomerRecipientEligibility;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients;
import com.elogistic.backend.orders.api.ReturnHandoverReads.OriginalRequester;
import com.elogistic.backend.orders.api.ReturnHandoverReads.RequesterAccess;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Isolated T14 composition, not a login or role grant. Identity/Merchant retain owning locks. */
public final class BusinessReturnRequester implements RequesterAccess {
    private final DataSource source;
    private final CustomerRecipientEligibility identities;
    private final BusinessWorkspaces merchants;
    private final ShipmentNoticeRecipients owners;
    public BusinessReturnRequester(DataSource source,CustomerRecipientEligibility identities,
                                   BusinessWorkspaces merchants,ShipmentNoticeRecipients owners) {
        this.source=Objects.requireNonNull(source);this.identities=Objects.requireNonNull(identities);
        this.merchants=Objects.requireNonNull(merchants);this.owners=Objects.requireNonNull(owners);
    }
    @Override public void requireCurrent(Object resource,OriginalRequester requester) {
        requireAccount(resource,requester.accountId(),requester);
    }
    @Override public void requirePersonal(Object resource,
            com.elogistic.backend.orders.api.ReturnHandoverReads.Personal owner) {
        requireAccount(resource,owner.ownerId(),null);
    }
    private void requireAccount(Object resource, UUID accountId, OriginalRequester requester) {
        var thread=Thread.currentThread();
        Runnable bound=()->{
            if(resource==null || resource!=TransactionSynchronizationManager.getResource(source)
                    || thread!=Thread.currentThread() || !TransactionSynchronizationManager.isActualTransactionActive()
                    || !TransactionSynchronizationManager.isSynchronizationActive())throw unavailable();
        };
        bound.run();
        var owner=requester==null ? accountId : owners.initialOwnerReference(new ShipmentNoticeRecipients.Access() {
            public void requireCurrent(Object actual,UUID organization) {
                bound.run();if(actual!=resource || !requester.organizationId().equals(organization))throw unavailable();
            }
            public boolean eligibleAccount(UUID account){throw unavailable();}
        },requester.organizationId()).orElseThrow(BusinessReturnRequester::unavailable);
        var accounts=java.util.stream.Stream.of(accountId,owner).distinct().toList();
        identities.read(new CustomerRecipientEligibility.References() {
            public void requireCurrent(Object actual){bound.run();if(actual!=resource)throw unavailable();}
            public void requireReferenced(UUID account){if(!accounts.contains(account))throw unavailable();}
        },accounts,view->{
            view.requireCurrent(resource);
            var held=view.subjects().stream().filter(CustomerRecipientEligibility.Subject::eligible)
                    .map(CustomerRecipientEligibility.Subject::accountId).collect(java.util.stream.Collectors.toUnmodifiableSet());
            if(held.size()!=accounts.size() || !held.containsAll(accounts))throw unavailable();
            if (requester==null) return true; // Identity retains the account lock and recheck.
            var membership=membership(requester,owner,held,bound);
            // Identity keeps its private subject recheck. Never retain the public Identity view.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    bound.run();
                    if(readOnly || !membership.equals(membership(requester,owner,held,bound)))throw unavailable();
                }
            });
            return true;
        });
    }
    private BusinessWorkspaces.Context membership(OriginalRequester requester,UUID owner,Set<UUID> held,Runnable bound) {
        return merchants.inOrganization(new BusinessWorkspaces.Access() {
            public UUID accountId(){bound.run();return requester.accountId();}
            public void requireCurrent(){bound.run();}
            public boolean eligibleAccount(UUID account){bound.run();if(!owner.equals(account))throw unavailable();return held.contains(account);}
        },requester.organizationId(),scope->{
            scope.requireCurrent();scope.requireActiveFacility(requester.facilityId());
            if(!requester.organizationId().equals(scope.context().organizationId())
                    || !scope.permits("shipment.actions.manage",requester.facilityId()))throw unavailable();
            return scope.context();
        });
    }
    private static IllegalStateException unavailable(){return new IllegalStateException("RETURN_REQUESTER_UNAVAILABLE");}
}
