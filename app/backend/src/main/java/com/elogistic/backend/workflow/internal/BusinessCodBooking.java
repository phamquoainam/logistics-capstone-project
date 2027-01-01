package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.orders.api.BusinessShipments;
import com.elogistic.backend.pricing.api.BusinessQuotes;
import com.elogistic.backend.workflow.internal.BusinessCodQuotePolicy.Policy;
import java.time.Clock;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Business COD. Bind the original Quote to the newly inserted Booking receipt. */
public final class BusinessCodBooking {
    private final String environment;
    private final Supplier<Policy> policies;
    private final Clock clock;
    private final FreshDeliveryBaselineWorkflow baselines;
    private final BusinessObligations.CodBookings finance;
    private final BusinessQuotes.CodPolicy pricing;

    BusinessCodBooking(String environment, Supplier<Policy> policies, Clock clock,
                       FreshDeliveryBaselineWorkflow baselines, BusinessObligations.CodBookings finance,
                       BusinessQuotes.CodPolicy pricing) {
        this.environment = environment;
        this.policies = policies;
        this.clock = clock;
        this.baselines = baselines;
        this.finance = finance;
        this.pricing = pricing;
    }

    public long maximumVnd() {
        Policy policy = policies.get();
        if (!policy.applies(clock.instant())) throw unavailable();
        return policy.edition().maximumVnd;
    }

    public long quotedVnd(BusinessQuotes.Access access, BusinessQuotes.Quote quote) {
        pricing.requireReadable(access, quote);
        return BusinessCodQuotePolicy.selection(quote, environment).amount().minorUnits();
    }

    public void initialize(UUID key, BusinessQuotes.Quote consumed, BusinessShipments.Shipment booked,
                           BusinessObligations.Access access) {
        initialize(key,consumed,booked,access,null);
    }

    void initialize(UUID key, BusinessQuotes.Quote consumed, BusinessShipments.Shipment booked,
                    BusinessObligations.Access access, com.elogistic.backend.orders.api.TerminalDeliveryFacts.BookingView pickup) {
        if ((pickup != null) != (consumed.pickupSelection() != null)) throw unavailable();
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !consumed.equals(booked.quote())) throw unavailable();
        var selection = BusinessCodQuotePolicy.selection(consumed, environment);
        Runnable guard = () -> {
            var current = policies.get();
            if (!selection.policy().equals(current) || !current.applies(clock.instant())) throw unavailable();
        };
        guard.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw unavailable();
                guard.run();
            }
        });
        if (pickup == null) baselines.initializeFreshCod(key, booked, access, selection, environment, policies, clock, finance);
        else if (baselines.recordMerchantCod(key,booked,access,selection,environment,policies,clock,finance,pickup) == null)
            throw unavailable();
        guard.run();
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_FRESH_BOOKING_UNAVAILABLE");
    }
}
