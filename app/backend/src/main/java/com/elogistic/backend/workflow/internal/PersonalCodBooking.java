package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.api.CourierCodCollections.BookedLoad;
import com.elogistic.backend.finance.api.CourierCodCollections.Money;
import com.elogistic.backend.finance.api.CourierCodCollections.Terms;
import com.elogistic.backend.orders.api.PilotShipments.Shipment;
import com.elogistic.backend.orders.api.ShippingDrafts;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts.BookingView;
import com.elogistic.backend.pricing.api.BusinessQuotes.CodSelection;
import com.elogistic.backend.pricing.api.PilotQuotes;
import com.elogistic.backend.workflow.internal.BusinessCodQuotePolicy.Edition;
import com.elogistic.backend.workflow.internal.BusinessCodQuotePolicy.Policy;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Personal COD always binds the current sender, original quote and complete booking receipt. */
public final class PersonalCodBooking implements PilotQuotes.CodPolicy {
    private final Supplier<Policy> policies;
    private final Clock clock;
    private final FreshDeliveryBaselineWorkflow delivery;
    private final BusinessObligations.CodBookings finance;

    PersonalCodBooking(Supplier<Policy> policies, Clock clock, FreshDeliveryBaselineWorkflow delivery,
                       BusinessObligations.CodBookings finance) {
        this.policies = policies;
        this.clock = clock;
        this.delivery = delivery;
        this.finance = finance;
    }

    @Override public long maximumVnd() {
        return active(clock.instant()).edition().maximumVnd;
    }

    private Policy active(Instant now) {
        var policy = policies.get();
        if (policy.edition() != Edition.PERSONAL_COD_CASH_V1 || !policy.applies(now)) throw unavailable();
        return policy;
    }

    @Override public CodSelection issue(long amountVnd, Instant now) {
        var policy = active(now);
        if (amountVnd < 1 || amountVnd > policy.edition().maximumVnd) throw unavailable();
        return new CodSelection(amountVnd, "VND", policy.edition().name(), "TEST", policy.from(), policy.until());
    }

    public void initialize(UUID key, Shipment booked, ShippingDrafts.Access sender) {
        if (booked.quote().pickupSelection() != null) throw unavailable();
        delivery.initializeFreshCod(booked.id(), key, receipt -> record(key,booked,sender,receipt));
    }

    Terms record(UUID key, Shipment booked, ShippingDrafts.Access sender, BookingView receipt) {
        var quote = booked.quote();
        var selected = quote.codSelection();
        if (selected == null || !key.equals(receipt.operationKey()) || !booked.id().equals(receipt.shipmentId())
                || !booked.id().equals(quote.consumedBy()) || !booked.accountId().equals(quote.accountId())
                || !booked.draftId().equals(quote.draftId()) || booked.draftVersion()!=quote.draftVersion()
                || !"CONFIRMED".equals(booked.bookingState()) || !"NOT_ACCEPTED".equals(booked.carrierState())
                || booked.totalVnd()!=quote.totalVnd() || booked.parcels().size()!=quote.parcels().size()
                || booked.parcels().size()!=receipt.bindings().size() || !booked.input().parcels().equals(
                        booked.parcels().stream().map(p -> p.facts()).toList())
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw unavailable();
        var ids = booked.parcels().stream().map(p -> p.id()).toList();
        if (!new HashSet<>(receipt.bindings()).equals(new HashSet<>(ids.stream()
                .map(id -> new Binding(id,booked.id())).toList()))) throw unavailable();
        Runnable guard = () -> {
            if (!selected.equals(issue(selected.amountVnd(),clock.instant()))
                    || quote.createdAt().isBefore(selected.validFrom())
                    || !quote.createdAt().isBefore(selected.validUntil())) throw unavailable();
        };
        guard.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw unavailable();
                guard.run();
            }
        });
        var terms = finance.recordFresh((resource, reference) -> {
            receipt.requireCurrent(resource);
            sender.requireCurrent();
            if (!booked.accountId().equals(sender.accountId())) throw unavailable();
            guard.run();
            return new BookedLoad(booked.id(),null,booked.accountId(),quote.id(),key,selected.environment(),
                    selected.policyVersion(),new Money(selected.amountVnd(),selected.currency()),ids);
        });
        if (terms == null || !terms.shipmentId().equals(booked.id()) || !terms.policyVersion().equals(selected.policyVersion())
                || terms.expected().minorUnits()!=selected.amountVnd() || !terms.bookedParcelIds().equals(ids.stream().sorted().toList()))
            throw unavailable();
        return terms;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PERSONAL_COD_UNAVAILABLE");
    }
}
