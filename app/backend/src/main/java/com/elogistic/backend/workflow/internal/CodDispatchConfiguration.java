package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.PendingCodBookings;
import com.elogistic.backend.pricing.api.BusinessQuotes;
import com.elogistic.backend.workflow.internal.BusinessCodQuotePolicy.Edition;
import com.elogistic.backend.workflow.internal.BusinessCodQuotePolicy.Policy;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Shared COD policy. Recovery and collection each require explicit additional opt-in. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity")
@ConditionalOnProperty(name = "shipping.pilot.cod-dispatch-enabled", havingValue = "true")
class CodDispatchConfiguration {
    private static final String PREFIX = "shipping.pilot.";
    private final Environment settings;
    private final String environment;
    private final Clock clock;
    private final Policy policy;

    CodDispatchConfiguration(Environment settings, @Qualifier("identityHttpClock") Clock clock) {
        this.settings = settings;
        this.environment = settings.getRequiredProperty(PREFIX + "environment");
        this.clock = clock;
        this.policy = currentPolicy();
    }

    private boolean enabled(String key) {
        return settings.getProperty(PREFIX + key + "-enabled", Boolean.class, false);
    }

    private boolean approved(String key, String reference) {
        return enabled(key) && reference.equals(settings.getProperty(PREFIX + key + "-policy-reference"))
                && "1".equals(settings.getProperty(PREFIX + key + "-policy-version"));
    }

    private Policy currentPolicy() {
        if (!enabled("cod-dispatch") || !Set.of("LOCAL", "TEST").contains(environment)
                || !environment.equals(settings.getProperty(PREFIX + "environment"))
                || !"SANDBOX".equals(settings.getProperty("customer.rollout"))
                || settings.acceptsProfiles(Profiles.of("production", "prod"))
                || !approved("delivery-restrictions", "M3-OPS09A-LOCAL-20261204")
                || !approved("current-delivery-facts", "M4-CURRENT-DELIVERY-FACTS-20261206")
                || !Edition.BUSINESS_COD_CASH_V1.name().equals(settings.getProperty(PREFIX + "cod-policy-reference")))
            throw new IllegalStateException("COD_POLICY_UNAVAILABLE");
        var active = new Policy(Edition.BUSINESS_COD_CASH_V1,
                Instant.parse(settings.getRequiredProperty(PREFIX + "cod-policy-from")),
                Instant.parse(settings.getRequiredProperty(PREFIX + "cod-policy-until")));
        // Quote snapshots and PostgreSQL require exact microseconds. Rounding could change eligibility.
        if (active.from().getNano() % 1_000 != 0 || active.until().getNano() % 1_000 != 0)
            throw new IllegalStateException("COD_POLICY_PRECISION_INVALID");
        if (!active.applies(clock.instant())) throw new IllegalStateException("COD_POLICY_UNAVAILABLE");
        return active;
    }

    private boolean unified() {
        return "TEST".equals(environment) && enabled("unified-cod") && settings.acceptsProfiles(Profiles.of("test & !migration & !demo"));
    }

    private Policy personalPolicy() {
        if (!unified()) throw new IllegalStateException("PERSONAL_COD_DISABLED");
        var active = bookingPolicy();
        return new Policy(Edition.PERSONAL_COD_CASH_V1,active.from(),active.until());
    }

    @Bean
    @Profile("postgres & test & !prod & !production & !migration & !demo")
    @ConditionalOnProperty(name = {PREFIX + "cod-booking-enabled", PREFIX + "unified-cod-enabled"}, havingValue = "true")
    PersonalCodBooking personalCodBooking(FreshDeliveryBaselineWorkflow baselines, BusinessObligations.CodBookings finance) {
        personalPolicy();
        return new PersonalCodBooking(this::personalPolicy,clock,baselines,finance);
    }

    @Bean
    Function<BusinessQuotes.CodSelection, Optional<DeliveryRestrictionReads.Policy>> codRestrictionPolicy() {
        // Orders repeats this check on the pinned transaction, including before commit.
        var merchant = BusinessCodQuotePolicy.restrictions(environment,
                () -> policy.equals(currentPolicy()) ? policy : null, clock);
        var personal = BusinessCodQuotePolicy.restrictions(environment,this::personalPolicy,clock);
        return terms -> Edition.PERSONAL_COD_CASH_V1.name().equals(terms.policyVersion())
                ? personal.apply(terms) : merchant.apply(terms);
    }

    @Bean
    @Profile("postgres & test & !production & !prod & !migration & !demo")
    @ConditionalOnProperty(name = {PREFIX + "courier-remittance-history-enabled",
            PREFIX + "courier-remittance-submission-enabled"}, havingValue = "true")
    com.elogistic.backend.finance.api.RemittanceDeliveryEvidence remittanceDeliveryEvidence(
            com.elogistic.backend.orders.api.OriginalCodDeliveryReads.Remittance history) {
        return CourierCodDelivery.remittance(history);
    }

    @Bean
    CodDispatchChecks codDispatchChecks(PendingCodBookings.BeforeRelease orders, BusinessObligations.CodDispatch finance) {
        return new CodDispatchChecks(orders, finance, environment);
    }

    @Bean
    DeliveryAssignmentGroups deliveryAssignmentGroups(CodDispatchChecks checks) {
        return new DeliveryAssignmentGroups(checks::requiredGroup, checks::requireComplete);
    }

    @Bean
    @Profile("postgres & !prod & !production & !migration & !demo")
    @ConditionalOnProperty(name = PREFIX + "cod-recovery-enabled", havingValue = "true")
    CourierCodReceiptLookup courierCodReceiptLookup(
            com.elogistic.backend.dispatch.api.CourierSites.CodStations stations,
            com.elogistic.backend.finance.api.CourierCodCollections.OriginalReceipts receipts,
            com.elogistic.backend.orders.api.OriginalCodDeliveryReads history) {
        Runnable current = () -> {
            if (!enabled("cod-recovery") || !policy.equals(currentPolicy()))
                throw new IllegalStateException("COD_POLICY_UNAVAILABLE");
        };
        current.run();
        return new CourierCodReceiptLookup(history, new CourierCodRecovery(stations, receipts, history), current);
    }

    @Bean
    @Profile("postgres & !prod & !production & !migration & !demo")
    @ConditionalOnProperty(name = {PREFIX + "cod-recovery-enabled", PREFIX + "cod-collection-enabled"},
            havingValue = "true")
    CourierCodOperations courierCodOperations(
            com.elogistic.backend.dispatch.api.CourierSites.CodStations stations,
            com.elogistic.backend.dispatch.api.DeliveryAssignments assignments,
            com.elogistic.backend.orders.api.ReleasedCodLoads loads,
            CourierDeliveryCompletionCommands completions,
            PendingCodBookings bookings, PendingCodBookings.Modes modes,
            com.elogistic.backend.orders.api.CodDeliveryAttempts attempts,
            com.elogistic.backend.finance.api.CourierCodCollections.PendingReads pending,
            com.elogistic.backend.finance.api.CourierCodCollections collections,
            com.elogistic.backend.finance.api.CourierCodCollections.OriginalReceipts originals,
            com.elogistic.backend.orders.api.OriginalCodDeliveryReads history,
            CourierCodReceiptLookup receipts) {
        Runnable current = () -> {
            if (!enabled("cod-collection") || !enabled("cod-recovery") || !policy.equals(currentPolicy())
                    || !enabled("courier-delivery-completions") || !enabled("delivery-completed-source"))
                throw new IllegalStateException("COD_POLICY_UNAVAILABLE");
        };
        current.run();
        var recovery = new CourierCodRecovery(stations, originals, history);
        return new CourierCodOperations(new CourierCodLoad(loads, completions, assignments),
                new CourierCodPending(stations, bookings, pending, attempts),
                new CourierCodConfirmation(recovery, bookings, attempts, collections), receipts, current, modes);
    }

    private Policy bookingPolicy() {
        if (!enabled("cod-booking") || !policy.equals(currentPolicy()))
            throw new IllegalStateException("COD_POLICY_UNAVAILABLE");
        return policy;
    }

    @Bean
    @Profile("postgres & !prod & !production & !migration & !demo")
    @ConditionalOnProperty(name = PREFIX + "cod-booking-enabled", havingValue = "true")
    BusinessQuotes.CodPolicy businessCodQuotePolicy() {
        return BusinessCodQuotePolicy.pricing(environment, this::bookingPolicy,this::unified);
    }

    @Bean
    @Profile("postgres & !prod & !production & !migration & !demo")
    @ConditionalOnProperty(name = PREFIX + "cod-booking-enabled", havingValue = "true")
    BusinessCodBooking businessCodBooking(FreshDeliveryBaselineWorkflow baselines, BusinessObligations.CodBookings finance,
                                           BusinessQuotes.CodPolicy pricing) {
        return new BusinessCodBooking(environment, this::bookingPolicy, clock, baselines, finance, pricing);
    }
}
