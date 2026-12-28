package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.merchant.api.OperationsCoverageReads.BookedService;
import com.elogistic.backend.orders.api.BusinessPreparations;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.ShippingDrafts;
import com.elogistic.backend.pricing.api.PickupSelection.Choice;
import com.elogistic.backend.pricing.api.PilotQuoteFailure;
import com.elogistic.backend.pricing.api.PilotQuotes.Route;
import java.sql.Connection;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Issued inside the customer admission callback from the scoped preparation and catalog route.
 * The owning Identity and Merchant transactions retain their locks after the callback closes. */
abstract class PickupSender implements PickupBookingWorkflow.Sender,
        com.elogistic.backend.merchant.api.OperationsCoverageReads.ScheduleAccess {
    private final Thread issuer = Thread.currentThread();
    private final DataSource source;
    private final ConnectionHolder holder;
    private final Connection connection;
    private final Ref draft;
    private final Route route;
    private final Choice choice;
    private final BookedService service;

    private PickupSender(DataSource source, Ref draft, String state, ShippingDrafts.Input input,
                         Route route, Choice choice, String serviceCode) {
        if (!"DRAFT".equals(state) || input == null || input.sender() == null || input.sender().address() == null
                || input.parcels() == null || input.parcels().isEmpty() || route == null
                || route.dropOffCode() != null
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder joined))
            throw denied();
        this.source = source;
        holder = joined;
        connection = holder.getConnection();
        this.draft = draft;
        this.route = route;
        this.choice = choice;
        service = new BookedService(route.datasetVersion(), serviceCode, route.originCode(), route.destinationCode());
    }

    abstract void currentActor();

    @Override public final void requireCurrent(Object resource) {
        if (issuer != Thread.currentThread() || holder != resource
                || TransactionSynchronizationManager.getResource(source) != holder
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || holder.isRollbackOnly() || holder.getConnection() != connection) throw denied();
        currentActor();
    }

    @Override public final void requireNetworkFacts() { requireCurrent(holder); }

    /** A discovery callback cannot authorize any specific slot for a write. */
    @Override public final void requireService(Object resource, BookedService actual) {
        requireCurrent(resource);
        if (choice != null || !service.equals(actual)) throw denied();
    }

    @Override public final void requireSlot(Object resource, BookedService actual, UUID slot, long version) {
        requireCurrent(resource);
        if (choice == null || !service.equals(actual) || !choice.slotId().equals(slot) || choice.slotVersion() != version) throw denied();
    }

    @Override public final BookedService requireRoute(Object resource, Ref preparation, Route actual) {
        requireCurrent(resource);
        if (!draft.equals(preparation) || !route.equals(actual)) throw denied();
        return service;
    }

    private static PilotQuoteFailure denied() {
        return new PilotQuoteFailure(PilotQuoteFailure.Code.RESOURCE_NOT_FOUND);
    }

    static final class Personal extends PickupSender implements PickupBookingWorkflow.Personal {
        private final ShippingDrafts.Access actor;
        private final UUID account;
        private final UUID request;

        Personal(DataSource source, ShippingDrafts.Access actor, ShippingDrafts.Draft draft, Route route, Choice choice, String serviceCode) {
            super(source, new Ref(draft.id(), draft.version()), draft.state(), draft.input(), route, choice, serviceCode);
            this.actor = actor;
            account = draft.accountId();
            request = actor.requestId();
            requireCurrent();
        }

        @Override void currentActor() {
            actor.requireCurrent();
            if (!account.equals(actor.accountId()) || !request.equals(actor.requestId())) throw denied();
        }
        @Override public void requireCurrent() { requireNetworkFacts(); }
        @Override public UUID accountId() { requireCurrent(); return account; }
        @Override public UUID requestId() { requireCurrent(); return request; }
        @Override public void meaningfulAction() { requireCurrent(); actor.meaningfulAction(); }
    }

    static final class Business extends PickupSender implements PickupBookingWorkflow.Business {
        private final BusinessPreparations.Access actor;
        private final UUID account;
        private final UUID request;
        private final UUID organization;
        private final UUID facility;
        private final boolean booking;

        Business(DataSource source, BusinessPreparations.Access actor, BusinessPreparations.Draft draft,
                 Route route, Choice choice, boolean booking, String serviceCode) {
            super(source, new Ref(draft.id(), draft.version()), draft.state(), draft.input(), route, choice, serviceCode);
            this.actor = actor;
            account = actor.actorAccountId();
            request = actor.requestId();
            organization = draft.organizationId();
            facility = draft.facilityId();
            this.booking = booking;
            requireCurrent();
            actor.scope().requireActiveFacility(facility);
        }

        @Override void currentActor() {
            actor.requireCurrent();
            var scope = actor.scope();
            scope.requireCurrent();
            if (!account.equals(actor.actorAccountId()) || !request.equals(actor.requestId())
                    || !organization.equals(scope.context().organizationId())
                    || !scope.permits("shipment.draft.read", facility) || !scope.permits("shipment.quote", facility)
                    || booking && !scope.permits("shipment.book", facility)) throw denied();

        }

        @Override public void requirePermission(String permission, UUID requested) {
            requireCurrent();
            if (!Objects.equals(facility, requested) || !actor.scope().permits(permission, requested)) throw denied();
        }
        @Override public void requireCurrent() { requireNetworkFacts(); }
        @Override public UUID actorAccountId() { requireCurrent(); return account; }
        @Override public UUID requestId() { requireCurrent(); return request; }
        @Override public UUID organizationId() { requireCurrent(); return organization; }
        @Override public BusinessPreparations.Access preparation() { requireCurrent(); return actor; }
    }
}
